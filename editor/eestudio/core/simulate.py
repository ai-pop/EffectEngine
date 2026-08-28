"""Тиковый симулятор поведения эффекта. Не эмулирует Minecraft — проигрывает правила
BehaviorRunner поверх JSON, чтобы автор видел, «что когда стрельнёт»: входы стадий,
моментальники on_enter/on_expire, периодики по интервалам, снятие состояний.

Детерминировано и без Qt — тестируется юнит-тестами.
"""
from __future__ import annotations

from dataclasses import dataclass, field

from . import schema


@dataclass
class SimRow:
    t: int
    stage: int
    kind: str          # enter | exit | periodic | instant | state | warn
    text: str
    tag: str           # тип примитива (для фильтров в UI)

    @property
    def seconds(self) -> float:
        return self.t / 20.0


@dataclass
class SimResult:
    rows: list = field(default_factory=list)
    events: int = 0
    total_damage: float = 0.0
    total_heal: float = 0.0
    total_xp: int = 0


def _num(value, default=0.0) -> float:
    try:
        return float(value)
    except (TypeError, ValueError):
        return default


def _fmt_amount(v) -> str:
    if isinstance(v, float) and v.is_integer():
        return str(int(v))
    return str(v)


def describe(b: dict) -> str:
    """Короткая подпись примитива для лога симуляции."""
    t = str(b.get("type", "?"))
    spec = schema.BEHAVIORS.get(t)
    title = spec.title if spec else t
    if t in ("periodic_damage",):
        return f"{title} {_fmt_amount(b.get('amount', 1))} ({b.get('damageType', 'effectengine:generic')})"
    if t == "periodic_heal":
        return f"{title} {_fmt_amount(b.get('amount', 1))}"
    if t == "particles":
        return f"{title} {b.get('particle', '?')} ×{b.get('count', 1)}"
    if t == "particle_trail":
        return f"{title} {b.get('particle', '?')} ({b.get('mode', 'feet')})"
    if t in ("sound", "sound_loop"):
        return f"{title} {b.get('event', '?')}"
    if t == "attribute_modifier":
        return f"{title} {b.get('attribute', '?')} {b.get('operation', '')} {_fmt_amount(b.get('amount', 0))}"
    if t in ("title_text",):
        return f"{title} [{b.get('mode', 'actionbar')}] «{b.get('text', '')}»"
    if t in ("spawn_entity", "spawn_projectile"):
        return f"{title} {b.get('entity', '?')}"
    if t == "apply_effect":
        return f"{title} {b.get('id', '?')} (шанс {b.get('chance', 1)})"
    if t == "vanilla_effect":
        return f"{title} {b.get('id', '?')}"
    if t == "item_cooldown":
        what = "снять" if b.get("clear") else f"на {_fmt_amount(b.get('cooldownTicks', 100))} тк"
        return f"{title} {', '.join(b.get('items', []) or [])} {what}"
    if t in ("damage_modifier", "heal_modifier", "vulnerability_modifier"):
        return f"{title} ×{_fmt_amount(b.get('multiplier', 1))}"
    if t in ("lifesteal", "reflect_damage"):
        return f"{title} {_fmt_amount(b.get('fraction', 0))}"
    if t == "shield_pool":
        return f"{title} {_fmt_amount(b.get('capacity', 0))} HP"
    if t == "food_modifier":
        return f"{title} food {b.get('food', 0)} sat {b.get('saturation', 0)} exh {b.get('exhaustion', 0)}"
    if t == "experience_modifier":
        return f"{title} xp {b.get('xp', 0)} orb ×{_fmt_amount(b.get('orbMultiplier', 1))} kill ×{_fmt_amount(b.get('killMultiplier', 1))}"
    if t == "durability":
        return f"{title} {b.get('target', 'all')} {_fmt_amount(b.get('amount', -1))}"
    if t == "deny_action":
        denied = [k for k in ("jump", "sprint", "attack", "useItem", "mount", "elytra",
                              "swapHands", "drop") if b.get(k)]
        return f"{title} [{', '.join(denied) or 'ничего'}]"
    if t == "teleport_blink":
        return f"{title} {_fmt_amount(b.get('distance', 6))} м"
    if t == "leap":
        return f"{title} +{_fmt_amount(b.get('forward', 1.2))} вперёд / +{_fmt_amount(b.get('up', 0.55))} вверх"
    if t == "ignite":
        return f"{title} {_fmt_amount(b.get('seconds', 3))} с"
    if t == "death_save":
        return f"{title} → {_fmt_amount(b.get('healthLeft', 1))} HP, КД {_fmt_amount(b.get('cooldownTicks', 2400))}"
    if t == "execute_bonus":
        return f"{title} ×{_fmt_amount(b.get('multiplier', 1.5))} ниже {_fmt_amount(b.get('belowFraction', 0.3))} HP"
    if t == "damage_immunity":
        kinds = b.get("damageTypes") or ["весь урон"]
        return f"{title} [{', '.join(kinds)}]"
    if t == "run_command":
        return f"{title} /{b.get('command', '')}"
    return title


# периодики: тип -> (поле интервала, дефолт, включать ли t=0)
_PERIODICS = {
    "particles": ("intervalTicks", 10, True),
    "particle_trail": ("intervalTicks", 2, True),
    "sound_loop": ("intervalTicks", 60, True),
    "food_modifier": ("intervalTicks", 40, False),
    "durability": ("intervalTicks", 20, False),
    "title_text": ("intervalTicks", 60, False),
    "vanilla_effect": (None, 10, True),
    "glow": (None, 10, True),
}
_STATE_MARKS = {
    "attribute_modifier", "immobilize", "deny_action", "screen_effect", "shield_pool",
    "damage_modifier", "heal_modifier", "vulnerability_modifier", "lifesteal",
    "reflect_damage", "execute_bonus", "damage_immunity", "death_save", "aggro_control",
    "experience_modifier",
}


def _stage_rows(effect: dict, stage_index: int, t0: int, res: SimResult) -> int:
    stages = effect.get("stages", []) or []
    stage = stages[stage_index]
    name = stage.get("name", f"stage_{stage_index}")
    duration = int(_num(stage.get("durationTicks", 200), 200))
    if duration <= 0:
        duration = 200
    rows: list = res.rows
    rows.append(SimRow(t0, stage_index, "enter",
                       f"Стадия {stage_index} «{name}» началась (таймер {_fmt_amount(duration)} тк = {duration/20:g} с)",
                       "stage"))
    instants = [b for b in stage.get("onEnter", []) if isinstance(b, dict)]
    for b in instants:
        t = str(b.get("type", ""))
        if t in schema.INSTANT_TYPES or t in ("particles", "sound", "vanilla_effect", "apply_effect"):
            res.events += 1
            rows.append(SimRow(t0, stage_index, "instant", "on_enter → " + describe(b), t))
            _accumulate(b, res)
        elif t:
            rows.append(SimRow(t0, stage_index, "warn",
                               f"on_enter → {t}: примитив не моментальный, движок его тут НЕ выполнит", t))
    behaviors = [b for b in stage.get("behaviors", []) if isinstance(b, dict)]
    for b in behaviors:
        t = str(b.get("type", ""))
        if t in _STATE_MARKS:
            rows.append(SimRow(t0, stage_index, "state", "висит → " + describe(b), t))
    due_marks: dict = {}
    for b in behaviors:
        t = str(b.get("type", ""))
        if t == "aggro_control" and b.get("mode") == "taunt":
            due_marks.setdefault(20, []).append(("periodic", b))
        elif t == "screen_effect" and _num(b.get("shake", 0)) > 0:
            due_marks.setdefault(20, []).append(("periodic", b))
        elif t == "ignite":
            rows.append(SimRow(t0, stage_index, "instant", "воспламенение при наложении → " + describe(b), t))
            res.events += 1
        elif t in ("periodic_damage", "periodic_heal"):
            key = int(_num(b.get("intervalTicks", 20), 20)) or 20
            due_marks.setdefault(key, []).append(("immediate" if b.get("firstTickImmediate") else "periodic", b))
        elif t == "experience_modifier" and _num(b.get("xp", 0)) != 0:
            key = int(_num(b.get("intervalTicks", 100), 100)) or 100
            due_marks.setdefault(key, []).append(("periodic", b))
        elif t in _PERIODICS:
            fld, default, at_zero = _PERIODICS[t]
            key = int(_num(b.get(fld, default) if fld else default, default)) or default
            due_marks.setdefault(key, []).append(("periodic_zero" if at_zero else "periodic", b))

    for t in range(0, duration + 1):
        for interval, items in due_marks.items():
            if interval <= 0 or t % interval != 0:
                continue
            if t == 0:
                items = [(mode, b) for mode, b in items if mode in ("periodic_zero", "immediate")]
            for mode, b in items:
                tt = str(b.get("type", ""))
                if t == 0 and mode == "periodic":
                    continue
                res.events += 1
                kind = "periodic"
                rows.append(SimRow(t0 + t, stage_index, kind, describe(b), tt))
                _accumulate(b, res)

    t_end = t0 + duration
    expires = stage_index >= len(stages) - 1
    for b in [x for x in stage.get("onExpire", []) if isinstance(x, dict)]:
        tt = str(b.get("type", ""))
        if tt in schema.INSTANT_TYPES or tt in ("particles", "sound", "vanilla_effect"):
            res.events += 1
            rows.append(SimRow(t_end, stage_index, "instant", "on_expire → " + describe(b), tt))
        elif tt:
            rows.append(SimRow(t_end, stage_index, "warn",
                               f"on_expire → {tt}: примитив не моментальный, движок его тут НЕ выполнит", tt))
    if any(str(b.get("type")) == "shield_pool" for b in behaviors):
        rows.append(SimRow(t_end, stage_index, "exit", "щит-пул(ы) эффекта сгорели", "shield_pool"))
    if any(str(b.get("type")) == "sound_loop" for b in behaviors):
        rows.append(SimRow(t_end, stage_index, "exit", "stop-sound: петли заглушены", "sound_loop"))
    rows.append(SimRow(t_end, stage_index, "exit",
                       f"Стадия {stage_index} «{name}» закончилась", "stage"))
    return duration


def _accumulate(b: dict, res: SimResult) -> None:
    t = str(b.get("type"))
    if t == "periodic_damage":
        amount = b.get("amount")
        if isinstance(amount, (int, float)):
            res.total_damage += float(amount)
    elif t == "periodic_heal":
        amount = b.get("amount")
        if isinstance(amount, (int, float)):
            res.total_heal += float(amount)
    elif t == "experience_modifier":
        xp = b.get("xp")
        if isinstance(xp, int):
            res.total_xp += xp


def simulate(effect: dict, start_stage: int = 0, chain: bool = True,
             max_ticks: int = 200_000) -> SimResult:
    """Проигрывает стадии подряд. chain=False — только выбранная стадия (реальная семантика:
    эффект просто спадает). chain=True — «а что если escalate поднимал стадии подряд»."""
    res = SimResult()
    stages = effect.get("stages", []) or []
    if not stages:
        res.rows.append(SimRow(0, 0, "warn", "у эффекта нет стадий", "stage"))
        return res
    t = 0
    idx = min(max(0, start_stage), len(stages) - 1)
    while True:
        spent = _stage_rows(effect, idx, t, res)
        t += spent
        if t > max_ticks:
            res.rows.append(SimRow(t, idx, "warn", f"стоп: симуляция длиннее {max_ticks} тиков", "stage"))
            break
        if not chain or idx >= len(stages) - 1:
            break
        idx += 1
        res.rows.append(SimRow(t, idx, "enter", f"повторное наложение (escalate) → стадия {idx}", "stage"))
    eff_id = effect.get("id", "?")
    immunity = effect.get("immunity") or {}
    window = immunity.get("afterExpireTicks")
    if isinstance(window, (int, float)) and window > 0:
        res.rows.append(SimRow(t, len(stages) - 1, "exit",
                               f"окно иммунитета к повторному наложению «{eff_id}»: {_fmt_amount(window)} тк", "immunity"))
    res.rows.sort(key=lambda r: (r.t, r.kind != "enter"))
    return res
