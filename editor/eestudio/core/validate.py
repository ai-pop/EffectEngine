"""Валидация, зеркалящая правила движка. Не исполняет данные — только проверяет.
Выдаёт Issue(severity, where, message); severity: error | warn | info.
"""
from __future__ import annotations

import re
from dataclasses import dataclass
from pathlib import Path

from . import schema
from .io import Root, canonicalize_trigger, find_asset, stage_icon_location

ID_EFF_RE = re.compile(r"[a-z0-9_]+")
ID_NS_RE = re.compile(r"([a-z0-9_.\-]+:)?[a-z0-9_./\-]+")


@dataclass
class Issue:
    severity: str
    where: str
    message: str

    def __str__(self) -> str:
        return f"{self.where}: {self.message}"


def _check_behavior(raw: dict, where: str, out: list) -> None:
    if not isinstance(raw, dict):
        out.append(Issue("error", where, "примитив не объект"))
        return
    type_name = str(raw.get("type", "")).lower()
    spec = schema.BEHAVIORS.get(type_name)
    if spec is None:
        out.append(Issue("warn", where, f"неизвестный type \"{type_name}\" — движок пропустит"))
        return
    for fld in spec.fields:
        if fld.required:
            value = raw.get(fld.key)
            empty = value is None or value == "" or value == []
            if empty:
                out.append(Issue("error", f"{where}.{fld.key}",
                                 f"обязательное поле примитива «{spec.title}» пусто"))
        elif fld.kind in ("id", "list_id"):
            value = raw.get(fld.key)
            ids = value if isinstance(value, list) else ([value] if value else [])
            if isinstance(value, str) and fld.kind == "list_id":
                ids = [v.strip() for v in value.split(",") if v.strip()]
            for item in ids:
                if isinstance(item, str) and item and not ID_NS_RE.fullmatch(item.lower()):
                    out.append(Issue("warn", f"{where}.{fld.key}",
                                     f"\"{item}\" не похоже на namespace:path id"))


def validate_effect(entry, root: Root, out: list) -> None:
    data = entry.data
    where = entry.rel
    if data is None:
        out.append(Issue("error", where, "JSON не читается: " + entry.error))
        return
    eff_id = entry.id
    if not ID_EFF_RE.fullmatch(eff_id):
        out.append(Issue("error", where, f"id \"{eff_id}\" должен быть [a-z0-9_]+"))
    stages = data.get("stages")
    if not isinstance(stages, list) or not stages:
        out.append(Issue("error", where, "нужен хотя бы один stage"))
        return
    for i, stage in enumerate(stages):
        swhere = f"{where}.stages[{i}]"
        if not isinstance(stage, dict):
            out.append(Issue("error", swhere, "стадия не объект"))
            continue
        duration = stage.get("durationTicks", 200)
        if not isinstance(duration, (int, float)) or duration <= 0:
            out.append(Issue("warn", swhere, "durationTicks ≤ 0 — движок возьмёт 200"))
        for lst in ("behaviors", "onEnter", "onExpire"):
            for j, raw in enumerate(stage.get(lst, []) if isinstance(stage.get(lst, []), list) else []):
                _check_behavior(raw, f"{swhere}.{lst}[{j}]", out)
        # иконки стадии
        icon = stage.get("icon") or data.get("icon") or ""
        if icon:
            location = icon
        else:
            location = stage_icon_location(eff_id, str(data.get("icon", "")), i)
        if location and find_asset(root, location) is None:
            detail = "своя иконка стадии" if icon else "авто-иконка стадии"
            out.append(Issue("info", swhere,
                             f"{detail} не найдена в assets пакетов: {location}"))
    base_icon = data.get("icon")
    if base_icon and find_asset(root, str(base_icon)) is None:
        out.append(Issue("info", where, f"базовая иконка не найдена: {base_icon}"))


def validate_triggers(root: Root, out: list) -> None:
    if root.triggers_file is None:
        out.append(Issue("warn", "triggers.json", "нет файла — ни один эффект не наложится"))
        return
    if root.triggers is None:
        out.append(Issue("error", "triggers.json", "JSON не читается: " + root.triggers_error))
        return
    ids = set(root.effect_ids)
    known_ids = ids | {f"effectengine:{i}" for i in ids}
    seen_names = set()
    for idx, trig in enumerate(root.triggers.get("triggers", []) or []):
        where = f"triggers.json[{idx}]"
        if not isinstance(trig, dict):
            out.append(Issue("error", where, "правило не объект"))
            continue
        trig = canonicalize_trigger(trig)  # движок принимает snake_case — валидатор тоже
        name = str(trig.get("name", where))
        where = f'"{name}"'
        if name in seen_names:
            out.append(Issue("warn", where, "имя повторяется — в отчётах будет путаница"))
        seen_names.add(name)
        applies = str(trig.get("applies", ""))
        if not applies:
            out.append(Issue("error", where, "нет обязательного applies"))
        elif applies not in known_ids and applies.split(":")[-1] not in ids:
            out.append(Issue("error", where,
                             f"applies \"{applies}\" — такого эффекта нет в паке"))
        on = str(trig.get("on", "melee_hit")).lower()
        if on not in schema.TRIGGER_EVENTS:
            out.append(Issue("warn", where, f"событие \"{on}\" неизвестно"))
        chances = trig.get("chanceByArmor")
        if isinstance(chances, dict):
            for cls, value in chances.items():
                try:
                    v = float(value)
                    if v < 0 or v > 1:
                        out.append(Issue("warn", where, f"шанс {cls}={v} вне 0..1"))
                except (TypeError, ValueError):
                    out.append(Issue("warn", where, f"шанс {cls} не число"))
        if "chanceByArmor" not in trig and "chance" not in trig and "chanceFormula" not in trig:
            out.append(Issue("warn", where, "нет шанса вообще — правило никогда не сработает"))
        stage = trig.get("stage", 0)
        if isinstance(stage, int) and applies:
            eff = next((e for e in root.effects
                        if e.ok and (e.id == applies or e.id == applies.split(":")[-1])), None)
            if eff and isinstance(eff.data, dict):
                n = len(eff.data.get("stages", []) or [])
                if stage >= n:
                    out.append(Issue("error", where,
                                     f"stage {stage}, а у \"{applies}\" всего {n} стадий"))


def validate_root(root: Root) -> list:
    out: list = []
    seen: dict = {}
    for entry in root.effects:
        if entry.ok:
            if entry.id in seen:
                out.append(Issue("error", entry.rel,
                                 f"дубликат id \"{entry.id}\" (уже в {seen[entry.id]})"))
            else:
                seen[entry.id] = entry.rel
        validate_effect(entry, root, out)
    validate_triggers(root, out)
    order = {"error": 0, "warn": 1, "info": 2}
    out.sort(key=lambda i: (order.get(i.severity, 3), i.where))
    return out
