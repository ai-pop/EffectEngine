"""Рецепты визардов: несколько ответов → готовый эффект (и, опционально, триггер).
Чистые функции без Qt: UI визарда только собирает параметры.
"""
from __future__ import annotations


RECIPES = ("dot", "dash", "shield", "aura_food", "blank")

RECIPE_TITLES = {
    "dot": "Яд/кровотечение (DoT) от оружия",
    "dash": "Бафф рывка с кулдауном",
    "shield": "Регенерирующий щит",
    "aura_food": "Аура сытости (tic-триггер)",
    "blank": "Пустая болванка",
}


def make_dot(effect_id: str, name_ru: str, damage: float, interval_s: float,
             duration_s: float, color: str, with_trigger: bool = True,
             weapon_class: str = "sword", chance: float = 0.25,
             damage_type: str = "effectengine:generic") -> tuple:
    eff = {
        "id": effect_id,
        "category": "harmful",
        "color": color,
        "stages": [{
            "name": "main",
            "durationTicks": int(round(duration_s * 20)),
            "behaviors": [
                {"type": "periodic_damage", "intervalTicks": int(round(interval_s * 20)),
                 "amount": damage, "damageType": damage_type},
                {"type": "particles", "particle": "minecraft:dust", "color": color,
                 "count": 4, "intervalTicks": 20, "spread": 0.3},
                {"type": "screen_effect", "overlay": "vignette", "color": color,
                 "intensity": 0.25, "pulse": False},
            ],
            "onEnter": [{"type": "sound", "event": "minecraft:entity.player.hurt",
                          "volume": 0.6, "pitch": 0.9}],
        }],
        "tags": ["dot"],
    }
    trig = None
    if with_trigger:
        trig = {
            "name": f"{effect_id}_from_{weapon_class or 'any'}",
            "on": "melee_hit",
            "weaponClass": weapon_class,
            "applies": effect_id,
            "chance": chance,
            "conditions": {"requireDirectHit": True},
        }
    return eff, trig


def make_dash(effect_id: str, forward: float, up: float, color: str,
              trail: bool = True, cooldown_item: str = "minecraft:ender_pearl",
              cooldown_s: float = 30.0, title: str = "&bРывок!") -> tuple:
    behaviors = [{"type": "glow"}]
    if trail:
        behaviors.append({"type": "particle_trail", "particle": "minecraft:dust",
                          "color": color, "count": 2, "intervalTicks": 2,
                          "spread": 0.1, "mode": "feet", "onlyMoving": True})
    eff = {
        "id": effect_id,
        "category": "beneficial",
        "color": color,
        "stages": [{
            "name": "dash",
            "durationTicks": 100,
            "behaviors": behaviors,
            "onEnter": [
                {"type": "leap", "forward": forward, "up": up},
                {"type": "title_text", "mode": "actionbar", "text": title},
            ] + ([{"type": "item_cooldown", "items": [cooldown_item],
                   "cooldownTicks": int(round(cooldown_s * 20))}] if cooldown_item else []),
        }],
        "tags": ["mobility"],
    }
    return eff, None


def make_shield(effect_id: str, capacity: float, recharge_delay_s: float,
                recharge_per_tick: float, color: str, title: str = "&9Щит активен") -> tuple:
    eff = {
        "id": effect_id,
        "category": "beneficial",
        "color": color,
        "stages": [{
            "name": "main",
            "durationTicks": 2400,
            "behaviors": [
                {"type": "shield_pool", "capacity": capacity,
                 "rechargeDelayTicks": int(round(recharge_delay_s * 20)),
                 "rechargePerTick": recharge_per_tick},
            ],
            "onEnter": [
                {"type": "sound", "event": "minecraft:item.shield.block",
                 "volume": 0.8, "pitch": 1.0},
                {"type": "title_text", "mode": "actionbar", "text": title},
            ],
        }],
        "tags": ["shield"],
    }
    return eff, None


def make_aura_food(effect_id: str, interval_s: float, color: str) -> tuple:
    eff = {
        "id": effect_id,
        "category": "beneficial",
        "color": color,
        "stages": [{
            "name": "main",
            "durationTicks": 1200,
            "behaviors": [
                {"type": "food_modifier", "intervalTicks": int(round(interval_s * 20)),
                 "food": 1, "saturation": 0.5},
                {"type": "title_text", "mode": "actionbar",
                 "text": "&6Аура сытости", "intervalTicks": 100},
            ],
        }],
        "tags": ["aura"],
    }
    trig = {
        "name": f"{effect_id}_aura",
        "on": "tick",
        "applies": effect_id,
        "chance": 1.0,
        "conditions": {"pollTicks": 100},
    }
    return eff, trig


def make(effect: str, **kwargs) -> tuple:
    if effect == "dot":
        return make_dot(**kwargs)
    if effect == "dash":
        return make_dash(**kwargs)
    if effect == "shield":
        return make_shield(**kwargs)
    if effect == "aura_food":
        return make_aura_food(**kwargs)
    from .io import new_effect_scaffold
    return new_effect_scaffold(kwargs.get("effect_id", "new_effect")), None
