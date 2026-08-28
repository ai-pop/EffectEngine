"""Чтение/запись конфиг-дерева EffectEngine. Терпимо к ошибкам: битый файл не роняет скан,
а возвращается в списке проблем. Запись — атомарная (tmp + replace), UTF-8 без BOM.
"""
from __future__ import annotations

import json
import os
import re
import shutil
import zipfile
from dataclasses import dataclass, field
from pathlib import Path

from . import schema

ROOT_NAME = "effectengine"

# ----------------------------------------------------------------------------- json


def load_json(path: Path):
    """dict/list или None (ошибка вернётся вызывающему через json_error())."""
    try:
        with open(path, "r", encoding="utf-8") as fh:
            return json.load(fh)
    except Exception:
        return None


def json_error(path: Path) -> str:
    try:
        with open(path, "r", encoding="utf-8") as fh:
            json.load(fh)
        return ""
    except Exception as e:  # noqa: BLE001 - сообщаем автору как есть
        return str(e)


def save_json(path: Path, data) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    text = json.dumps(data, ensure_ascii=False, indent=2) + "\n"
    with open(tmp, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(text)
    os.replace(tmp, path)

# ----------------------------------------------------------------------------- канонизация ключей


def _snake(key: str) -> str:
    return re.sub(r"(?<!^)(?=[A-Z])", "_", key).lower()


def canonicalize_behavior(raw: dict) -> dict:
    """Сливает snake_case-варианты известных ключей в camelCase-канонические и
    сворачивает *_seconds-алиасы времени в тики. Неизвестные ключи (_comment и пр.)
    проходят как есть. Порядок: известные ключи по схеме, потом прочие в исходном
    порядке — чтобы при сохранении файл оставался читаемым человеком."""
    if not isinstance(raw, dict):
        return raw
    type_name = str(raw.get("type", "")).lower()
    spec = schema.BEHAVIORS.get(type_name)
    if spec is None:
        return dict(raw)
    out: dict = {}
    rest_items = []
    consumed = set()
    for fld in spec.fields:
        key = fld.key
        snake = _snake(key)
        value = None
        found = False
        for candidate in (key, snake):
            if candidate in raw:
                value = raw[candidate]
                consumed.add(candidate)
                found = True
                break
        if fld.kind == "duration":
            base = re.sub(r"Ticks$", "", key)
            for candidate in (base.lower() + "_seconds", _snake(base) + "_seconds"):
                if candidate in raw and not found:
                    found = True
                    consumed.add(candidate)
                    try:
                        value = int(round(float(raw[candidate]) * 20))
                    except (TypeError, ValueError):
                        value = fld.default
                elif candidate in raw:
                    consumed.add(candidate)
        if found:
            out[key] = value
    for k, v in raw.items():
        if k not in consumed and k not in out:
            rest_items.append((k, v))
    # type — первым всегда
    merged = {"type": type_name}
    merged.update(out)
    for k, v in rest_items:
        if k != "type":
            merged[k] = v
    return merged


def canonicalize_stage(raw: dict) -> dict:
    if not isinstance(raw, dict):
        return raw
    out = dict(raw)
    for key in ("durationTicks",):
        if key not in out:
            for candidate in ("duration_ticks",):
                if candidate in out:
                    out[key] = out.pop(candidate)
                    break
    if "durationTicks" not in out:
        for candidate in ("duration_seconds", "durationSeconds"):
            if candidate in out:
                try:
                    out["durationTicks"] = int(round(float(out.pop(candidate)) * 20))
                except (TypeError, ValueError):
                    out.pop(candidate)
                    out["durationTicks"] = 200
                break
    for lst in ("behaviors", "onEnter", "onExpire"):
        snake = _snake(lst)
        if lst not in out and snake in out:
            out[lst] = out.pop(snake)
        if isinstance(out.get(lst), list):
            out[lst] = [canonicalize_behavior(b) if isinstance(b, dict) else b
                        for b in out[lst]]
    return out


def canonicalize_trigger(raw: dict) -> dict:
    if not isinstance(raw, dict):
        return raw
    out = dict(raw)
    for pair in (("weaponClass", "weapon_class"), ("chanceFormula", "chance_formula"),
                 ("cooldownTicks", "cooldown_ticks"), ("chanceByArmor", "chance_by_armor"),
                 ("attackerFilter", "attacker_filter"), ("targetFilter", "target_filter"),
                 ("pollTicks", "poll_ticks")):
        camel, snake = pair
        if camel not in out and snake in out:
            out[camel] = out.pop(snake)
    if "cooldownTicks" not in out and "cooldown_seconds" in out:
        try:
            out["cooldownTicks"] = int(round(float(out.pop("cooldown_seconds")) * 20))
        except (TypeError, ValueError):
            out.pop("cooldown_seconds")
    return out

# ----------------------------------------------------------------------------- скан корня


@dataclass
class EffectEntry:
    file: Path
    rel: str                     # относительный путь от корня конфига (для отчётов)
    pack: str                    # "" для плоского effects/, иначе имя пакета
    data: dict | None
    error: str = ""

    @property
    def id(self) -> str:
        if isinstance(self.data, dict):
            rid = str(self.data.get("id", "")).strip().lower()
            if rid:
                return rid
        return Path(self.file).stem.lower()

    @property
    def ok(self) -> bool:
        return self.data is not None and not self.error


@dataclass
class PackInfo:
    name: str
    path: Path
    has_effects: bool = False
    has_assets: bool = False
    has_data: bool = False
    files: list = field(default_factory=list)


@dataclass
class Root:
    path: Path
    effects: list = field(default_factory=list)          # list[EffectEntry]
    triggers: dict | None = None
    triggers_file: Path | None = None
    triggers_error: str = ""
    packs: list = field(default_factory=list)            # list[PackInfo]
    files: list = field(default_factory=list)            # прочие файлы корня

    @property
    def effect_ids(self) -> list:
        return [e.id for e in self.effects if e.ok]


def _scan_effects_dir(base: Path, root_path: Path, pack_name: str, out: list) -> None:
    if not base.is_dir():
        return
    for file in sorted(base.rglob("*.json")):
        if file.name.startswith("_"):
            continue
        rel = file.relative_to(root_path).as_posix()
        data = load_json(file)
        entry = EffectEntry(file=file, rel=rel, pack=pack_name,
                            data=data if isinstance(data, dict) else None,
                            error="" if isinstance(data, dict) else json_error(file))
        out.append(entry)


def scan_root(path: Path) -> Root:
    path = Path(path)
    root = Root(path=path)
    if not path.is_dir():
        return root
    _scan_effects_dir(path / "effects", path, "", root.effects)
    packs_dir = path / "packs"
    if packs_dir.is_dir():
        for pack_dir in sorted(p for p in packs_dir.iterdir() if p.is_dir()):
            info = PackInfo(name=pack_dir.name, path=pack_dir,
                            has_effects=(pack_dir / "effects").is_dir(),
                            has_assets=(pack_dir / "assets").is_dir(),
                            has_data=(pack_dir / "data").is_dir())
            try:
                info.files = [p.relative_to(pack_dir).as_posix()
                              for p in sorted(pack_dir.rglob("*")) if p.is_file()]
            except OSError:
                pass
            root.packs.append(info)
            before = len(root.effects)
            _scan_effects_dir(pack_dir / "effects", path, pack_dir.name, root.effects)
            info.has_effects = len(root.effects) > before or info.has_effects
    triggers_file = path / "triggers.json"
    if triggers_file.exists():
        root.triggers_file = triggers_file
        data = load_json(triggers_file)
        if isinstance(data, dict):
            root.triggers = data
        else:
            root.triggers_error = json_error(triggers_file)
    for extra in ("settings.json", "hud.json", "armor_classes.json", "weapon_classes.json",
                  "weapon_tuning.json", "metadata.json"):
        f = path / extra
        if f.exists():
            root.files.append(f)
    messages = path / "messages"
    if messages.is_dir():
        root.files.extend(sorted(messages.glob("*.json")))
    return root

# ----------------------------------------------------------------------------- assets


def find_asset(root: Root, resource_location: str) -> Path | None:
    """effectengine:textures/mob_effect/x.png -> packs/*/assets/effectengine/textures/... (+ корень)."""
    if ":" not in resource_location:
        return None
    namespace, rel = resource_location.split(":", 1)
    candidates = [p.path / "assets" / namespace / rel for p in root.packs
                  if (p.path / "assets").is_dir()]
    candidates.insert(0, root.path / "assets" / namespace / rel)
    for candidate in candidates:
        if candidate.exists():
            return candidate
    return None


def stage_icon_location(effect_id: str, icon: str, stage_index: int) -> str:
    """Авто-подбор иконки стадии: <иконка без .png>_<номер стадии от 1>.png."""
    if icon:
        if icon.endswith(".png"):
            stem = icon[:-4]
        else:
            stem = icon
    else:
        stem = f"effectengine:textures/mob_effect/{effect_id}"
    return f"{stem}_{stage_index + 1}.png"

# ----------------------------------------------------------------------------- экс/импорт пакетов


def export_pack_zip(pack: PackInfo, destination: Path) -> int:
    """packs/<name>/... в zip. Возвращает число файлов."""
    count = 0
    with zipfile.ZipFile(destination, "w", zipfile.ZIP_DEFLATED) as z:
        for file in sorted(pack.path.rglob("*")):
            if file.is_file():
                z.write(file, f"packs/{pack.name}/{file.relative_to(pack.path).as_posix()}")
                count += 1
    return count


def new_effect_scaffold(effect_id: str) -> dict:
    return {
        "_comment": "Создано в EffectEngine Studio. _comment-ключи движком игнорируются.",
        "id": effect_id,
        "category": "neutral",
        "color": "#FFFFFF",
        "stages": [
            {"name": "main", "durationTicks": 400, "behaviors": []}
        ],
    }
