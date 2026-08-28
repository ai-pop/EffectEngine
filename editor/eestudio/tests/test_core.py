"""Юнит-тесты чистого ядра (без Qt). Запуск: python -m pytest tests/ или python tests/test_core.py."""
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from core import io, recipes, simulate, validate, schema  # noqa: E402


class TestCanonicalize(unittest.TestCase):
    def test_snake_to_camel_and_seconds(self):
        raw = {"type": "periodic_damage", "interval_seconds": 5, "bypass_armor": False,
               "damage_type": "effectengine:bleeding", "_comment": "keep me"}
        out = io.canonicalize_behavior(raw)
        self.assertEqual(out["intervalTicks"], 100)
        self.assertNotIn("interval_seconds", out)
        self.assertFalse(out["bypassArmor"])
        self.assertEqual(out["damageType"], "effectengine:bleeding")
        self.assertEqual(out["_comment"], "keep me")

    def test_unknown_type_passthrough(self):
        raw = {"type": "alien_thing", "foo_bar": 1}
        self.assertEqual(io.canonicalize_behavior(raw), {"type": "alien_thing", "foo_bar": 1})

    def test_stage_lists_nested(self):
        raw = {"duration_seconds": 20, "on_enter": [{"type": "leap", "forward": 1.0}]}
        out = io.canonicalize_stage(raw)
        self.assertEqual(out["durationTicks"], 400)
        self.assertIn("onEnter", out)
        self.assertEqual(out["onEnter"][0]["type"], "leap")


class TestSimulate(unittest.TestCase):
    def _dot(self):
        return {"id": "t", "stages": [
            {"name": "main", "durationTicks": 100,
             "behaviors": [{"type": "periodic_damage", "intervalTicks": 20, "amount": 1.5}]}]}

    def test_periodic_ticks(self):
        res = simulate.simulate(self._dot(), chain=False)
        fires = [r for r in res.rows if r.kind == "periodic"]
        # t=20,40,60,80,100 → 5 срабатываний; t=0 не считается
        self.assertEqual(len(fires), 5)
        self.assertAlmostEqual(res.total_damage, 7.5)

    def test_first_tick_immediate(self):
        data = self._dot()
        data["stages"][0]["behaviors"][0]["firstTickImmediate"] = True
        res = simulate.simulate(data, chain=False)
        fires = [r for r in res.rows if r.kind == "periodic"]
        self.assertEqual(len(fires), 6)
        self.assertEqual(fires[0].t, 0)

    def test_enter_exit_and_warn_for_noninstant(self):
        data = {"id": "t", "stages": [
            {"name": "a", "durationTicks": 40,
             "onEnter": [{"type": "leap"}, {"type": "shield_pool"}],
             "behaviors": []}]}
        res = simulate.simulate(data, chain=False)
        kinds = [r.kind for r in res.rows]
        self.assertIn("enter", kinds)
        self.assertIn("exit", kinds)
        self.assertTrue(any(r.kind == "warn" for r in res.rows))  # shield_pool не моментален
        self.assertTrue(any(r.tag == "leap" for r in res.rows if r.kind == "instant"))

    def test_chain_escalate(self):
        data = {"id": "t", "stages": [
            {"name": "a", "durationTicks": 40, "behaviors": []},
            {"name": "b", "durationTicks": 40, "behaviors": []}]}
        res = simulate.simulate(data, chain=True)
        enters = [r for r in res.rows if r.kind == "enter" and r.stage == 1]
        self.assertTrue(enters)
        res2 = simulate.simulate(data, chain=False)
        self.assertFalse([r for r in res2.rows if r.kind == "enter" and r.stage == 1])


class TestValidate(unittest.TestCase):
    def _mkroot(self, effects: dict, triggers: dict | None = None) -> io.Root:
        tmp = Path(tempfile.mkdtemp())
        eff_dir = tmp / "effects"
        eff_dir.mkdir(parents=True, exist_ok=True)
        for name, data in effects.items():
            io.save_json(eff_dir / f"{name}.json", data)
        if triggers is not None:
            io.save_json(tmp / "triggers.json", triggers)
        return io.scan_root(tmp)

    def test_duplicate_id_and_unknown_behavior(self):
        eff = {"id": "dup", "stages": [{"durationTicks": 20,
                "behaviors": [{"type": "nonsense"}]}]}
        root = self._mkroot({"a": eff, "b": dict(eff)})
        issues = validate.validate_root(root)
        texts = "\n".join(str(i) for i in issues)
        self.assertIn("дубликат", texts)
        self.assertIn("неизвестный type", texts)

    def test_trigger_unknown_effect(self):
        eff = {"id": "ok", "stages": [{"durationTicks": 20, "behaviors": []}]}
        root = self._mkroot({"ok": eff}, {"triggers": [
            {"on": "melee_hit", "applies": "missing", "chance": 0.5}]})
        issues = validate.validate_root(root)
        self.assertTrue(any("нет в паке" in str(i) for i in issues))

    def test_clean_passes_without_errors(self):
        eff, trig = recipes.make_dot("wound", "Рана", 1.5, 2, 20, "#8B0000")
        root = self._mkroot({"wound": eff}, {"triggers": [trig]})
        issues = validate.validate_root(root)
        errors = [i for i in issues if i.severity == "error"]
        self.assertEqual(errors, [])


class TestScanAndAssets(unittest.TestCase):
    def test_scan_pack_layout_and_find_asset(self):
        tmp = Path(tempfile.mkdtemp())
        pack_assets = tmp / "packs" / "combat" / "assets" / "effectengine" / "textures" / "mob_effect"
        pack_assets.mkdir(parents=True, exist_ok=True)
        (pack_assets / "bleeding.png").write_bytes(b"\x89PNG")
        io.save_json(tmp / "packs" / "combat" / "effects" / "bleeding.json",
                     {"id": "bleeding", "stages": [{"durationTicks": 20, "behaviors": []}]})
        io.save_json(tmp / "packs" / "combat" / "effects" / "_skipped.json", {"id": "no"})
        root = io.scan_root(tmp)
        self.assertEqual(len(root.packs), 1)
        self.assertEqual(root.effect_ids, ["bleeding"])
        found = io.find_asset(root, "effectengine:textures/mob_effect/bleeding.png")
        self.assertIsNotNone(found)
        self.assertTrue(str(found).endswith("bleeding.png"))

    def test_export_zip(self):
        import zipfile
        tmp = Path(tempfile.mkdtemp())
        io.save_json(tmp / "packs" / "p" / "effects" / "x.json",
                     {"id": "x", "stages": [{"durationTicks": 20, "behaviors": []}]})
        root = io.scan_root(tmp)
        dest = tmp / "out.zip"
        n = io.export_pack_zip(root.packs[0], dest)
        self.assertEqual(n, 1)
        with zipfile.ZipFile(dest) as z:
            self.assertIn("packs/p/effects/x.json", z.namelist())


class TestRecipes(unittest.TestCase):
    def test_dot(self):
        eff, trig = recipes.make_dot("wound", "Рана", 1.5, 2, 20, "#8B0000")
        b = eff["stages"][0]["behaviors"][0]
        self.assertEqual(b["intervalTicks"], 40)
        self.assertEqual(eff["stages"][0]["durationTicks"], 400)
        self.assertEqual(trig["applies"], "wound")
        res = simulate.simulate(eff, chain=False)
        fires = [r for r in res.rows if r.kind == "periodic" and r.tag == "periodic_damage"]
        self.assertEqual(len(fires), 10)  # 400 тиков / 40

    def test_schema_has_all_35(self):
        self.assertEqual(len(schema.BEHAVIORS), 35)


if __name__ == "__main__":
    unittest.main(verbosity=2)
