"""Схема движка EffectEngine: поля эффектов, стадий, всех 35 примитивов, триггеров.

Это единый источник истины редактора. Формы строятся из этих описаний декларативно,
поэтому новый примитив в движке = ~10 строк здесь, а не новый экран.

Виды полей (Field.kind):
    text, int, float, expr, bool, color, id, choice, list_str, list_id, duration
duration — целые тики на диске; виджет умеет показывать секунды.
Канонический стиль ключей на диске — camelCase (движок принимает и snake_case;
io.canonicalize_behavior сливает snake-варианты в канонические при загрузке).
"""
from __future__ import annotations

from dataclasses import dataclass, field as _dc_field
from typing import Any


@dataclass(frozen=True)
class Field:
    key: str
    kind: str                       # text, int, float, expr, bool, color, id, choice,
                                    # list_str, list_id, duration
    default: Any = None
    required: bool = False
    title: str = ""
    help: str = ""
    options: tuple = ()             # для choice
    min_value: float | None = None
    max_value: float | None = None
    placeholder: str = ""

    @property
    def label(self) -> str:
        return self.title or self.key


def F(key, kind, default=None, required=False, **kw) -> Field:
    return Field(key, kind, default, required=required, **kw)


@dataclass(frozen=True)
class BehaviorSpec:
    type: str
    title: str
    group: str
    when: str                        # "тик", "моментал", "событие", "пока висит"
    doc: str
    fields: tuple = ()
    instant_ok: bool = False         # имеет смысл в on_enter/on_expire


G_DAMAGE = "Урон и здоровье"
G_CONTROL = "Контроль и перемещение"
G_ATTR = "Атрибуты и ваниль"
G_SHIELD = "Щиты и аггро"
G_WORLD = "Мир и каскады"
G_RES = "Ресурсы"
G_AV = "Аудио-визуал и экран"

# id с namespace: minecraft:zombie / effectengine:bleeding
ID_RE = r"[a-z0-9_.\-]+:[a-z0-9_./\-]+"

BEHAVIORS: dict[str, BehaviorSpec] = {}


def _b(spec: BehaviorSpec) -> None:
    BEHAVIORS[spec.type] = spec


_b(BehaviorSpec("periodic_damage", "Периодический урон", G_DAMAGE, "тик",
    "Периодический урон носителю. Отсутствующий damageType деградирует в generic с варном.",
    (F("intervalTicks", "duration", 20, title="Интервал", help="Период урона"),
     F("amount", "expr", 1.0, title="Размер", help="Ед. здоровья (0.5 = пол-сердца)"),
     F("damageType", "id", "effectengine:generic", title="Тип урона"),
     F("bypassArmor", "bool", True, title="Игнорировать броню"),
     F("bypassInvulnerability", "bool", True, title="Игнорировать 0.5с неуязвимости"),
     F("firstTickImmediate", "bool", False, title="Первый тик сразу"))))

_b(BehaviorSpec("periodic_heal", "Периодическое лечение", G_DAMAGE, "тик",
    "Лечит носителя по интервалу.",
    (F("intervalTicks", "duration", 20, title="Интервал"),
     F("amount", "expr", 1.0, title="Размер"),
     F("firstTickImmediate", "bool", False, title="Первый тик сразу"))))

_b(BehaviorSpec("damage_modifier", "Модификатор исходящего урона", G_DAMAGE, "событие",
    "Умножает урон, который носитель наносит.",
    (F("multiplier", "expr", 1.0, title="Множитель"),
     F("onlyMelee", "bool", False, title="Только ближний бой"),
     F("onlyRanged", "bool", False, title="Только дальний бой"))))

_b(BehaviorSpec("vulnerability_modifier", "Уязвимость к урону", G_DAMAGE, "событие",
    "Умножает входящий урон. Пустой список типов = любой урон.",
    (F("multiplier", "expr", 1.0, title="Множитель"),
     F("damageTypes", "list_id", [], title="Типы урона"))))

_b(BehaviorSpec("lifesteal", "Вампиризм", G_DAMAGE, "событие",
    "Носитель-атакующий лечится долей нанесённого урона. reverse — крадёт лечение жертвы.",
    (F("fraction", "expr", 0.2, title="Доля"),
     F("reverse", "bool", False, title="Обратный (кража у цели)"))))

_b(BehaviorSpec("reflect_damage", "Отражение (шипы)", G_DAMAGE, "событие",
    "Возвращает атакующему долю полученного урона (тип thorns). Считается после щитов.",
    (F("fraction", "expr", 0.1, title="Доля"),)))

_b(BehaviorSpec("execute_bonus", "Добивание", G_DAMAGE, "событие",
    "На атакующем: множитель урона по цели с HP ниже доли.",
    (F("multiplier", "expr", 1.5, title="Множитель"),
     F("belowFraction", "float", 0.3, title="Порог HP (доля)", min_value=0.0, max_value=1.0))))

_b(BehaviorSpec("damage_immunity", "Иммунитет к урону", G_DAMAGE, "событие",
    "Полный иммунитет к типам урона (до брони). Пустой список = любой урон.",
    (F("damageTypes", "list_id", [], title="Типы урона (пусто = всё)"),)))

_b(BehaviorSpec("death_save", "Спасение от смерти", G_DAMAGE, "событие",
    "Летальный удар оставляет healthLeft HP. Кулдаун общий на сущность.",
    (F("healthLeft", "expr", 1.0, title="Оставить HP"),
     F("cooldownTicks", "duration", 2400, title="Кулдаун"),
     F("damageTypes", "list_id", [], title="Типы урона (пусто = всё)"))))

_b(BehaviorSpec("heal_modifier", "Модификатор лечения", G_DAMAGE, "событие",
    "Умножает любое лечение носителя.",
    (F("multiplier", "expr", 1.0, title="Множитель"),
     F("sources", "list_str", [], title="Источники (пусто = все)"),
     F("affectAbsorption", "bool", True, title="Влиять на абсорбцию"))))

_b(BehaviorSpec("ignite", "Поджог", G_DAMAGE, "моментал",
    "Поджигает носителя.",
    (F("seconds", "int", 3, title="Секунд"),), instant_ok=True))

_b(BehaviorSpec("immobilize", "Обездвиживание (стан)", G_CONTROL, "пока висит",
    "Клиентская блокировка управления + серверный enforce.",
    (F("allowCameraRotation", "bool", True, title="Камера разрешена"),
     F("allowAttack", "bool", False, title="Атака разрешена"),
     F("allowItemUse", "bool", False, title="Использование предметов разрешено"),
     F("cancelVelocity", "bool", True, title="Гасить импульсы (отбрасывание)"),
     F("dismount", "bool", False, title="Спешить"))))

_b(BehaviorSpec("deny_action", "Запрет действий", G_CONTROL, "пока висит",
    "Запреты с клиентским UX-пакетом и серверным принуждением.",
    (F("jump", "bool", False, title="Прыжок"), F("sprint", "bool", False, title="Спринт"),
     F("attack", "bool", False, title="Атака"), F("useItem", "bool", False, title="Предметы"),
     F("mount", "bool", False, title="Верхом"), F("elytra", "bool", False, title="Элитра"),
     F("swapHands", "bool", False, title="Смена рук"), F("drop", "bool", False, title="Выброс"))))

_b(BehaviorSpec("knockback", "Отбрасывание", G_CONTROL, "моментал",
    "Импульс от взгляда (awayFromAttacker) или по взгляду.",
    (F("strength", "expr", 0.4, title="Сила"),
     F("vertical", "expr", 0.1, title="Вертикаль"),
     F("awayFromAttacker", "bool", True, title="От себя")), instant_ok=True))

_b(BehaviorSpec("leap", "Рывок-прыжок", G_CONTROL, "моментал",
    "Горизонтальный импульс по взгляду + вертикаль. На игроках возможен rubber-band античита.",
    (F("forward", "float", 1.2, title="Вперёд", min_value=0.0),
     F("up", "float", 0.55, title="Вверх", min_value=0.0),), instant_ok=True))

_b(BehaviorSpec("teleport_blink", "Блинк-телепорт", G_CONTROL, "моментал",
    "Перенос по взгляду; луч режется о блоки (сквозь стены нельзя), fall-дамаг обнуляется.",
    (F("distance", "float", 6.0, title="Дистанция", min_value=0.1),), instant_ok=True))

_b(BehaviorSpec("attribute_modifier", "Модификатор атрибута", G_ATTR, "пока висит",
    "Атрибут на время стадии; uuid детерминирован от (id, стадия).",
    (F("attribute", "id", "", True, title="Атрибут", placeholder="minecraft:generic.movement_speed"),
     F("operation", "choice", "MULTIPLY_TOTAL", title="Операция",
       options=("ADDITION", "ADD", "MULTIPLY_BASE", "MULTIPLY_TOTAL")),
     F("amount", "expr", 0.0, title="Значение"),
     F("uuid", "text", "", title="UUID (пусто = авто)"))))

_b(BehaviorSpec("vanilla_effect", "Ванильный эффект", G_ATTR, "тик",
    "Держит ванильный (или чужомодовый) эффект, пока жива стадия.",
    (F("id", "id", "", True, title="ID эффекта", placeholder="minecraft:strength"),
     F("amplifier", "int", 0, title="Уровень (0 = I)"),
     F("showParticles", "bool", False, title="Частицы"))))

_b(BehaviorSpec("glow", "Свечение (силуэт)", G_ATTR, "пока висит",
    "Силуэт сквозь стены на время стадии, без частиц.", (), False))

_b(BehaviorSpec("shield_pool", "Щит-пул", G_SHIELD, "пока висит + событие",
    "Пул поглощения урона: тратится после уязвимостей, перезаряжается после паузы без попаданий.",
    (F("capacity", "expr", 10.0, title="Ёмкость (HP)"),
     F("rechargeDelayTicks", "duration", 100, title="Пауза перезарядки"),
     F("rechargePerTick", "expr", 0.25, title="Заряд за тик"))))

_b(BehaviorSpec("aggro_control", "Контроль аггро", G_SHIELD, "событие/тик",
    "deter: мобы не целятся в носителя. taunt: безцельные мобы в радиусе 12 раз в секунду переключаются на носителя.",
    (F("mode", "choice", "deter", title="Режим", options=("deter", "taunt")),)))

_b(BehaviorSpec("spawn_entity", "Призыв существ", G_WORLD, "моментал",
    "Спавнит count существ рядом с носителем; nbt — SNBT-строка (позицию ставит движок).",
    (F("entity", "id", "", True, title="Сущность", placeholder="minecraft:zombie"),
     F("nbt", "text", "", title="SNBT (необязательно)", placeholder="{CustomName:'{\"text\":\"Прислужник\"}'}"),
     F("count", "int", 1, title="Кол-во", min_value=1),
     F("spread", "float", 1.5, title="Разброс", min_value=0.0),
     F("offsetY", "float", 0.0, title="Сдвиг по Y"),), instant_ok=True))

_b(BehaviorSpec("spawn_projectile", "Выстрел снаряда", G_WORLD, "моментал",
    "Снаряд из глаз по взгляду. Не-Projectile просто появится у глаз.",
    (F("entity", "id", "", True, title="Снаряд", placeholder="minecraft:arrow"),
     F("nbt", "text", "", title="SNBT (необязательно)"),
     F("speed", "float", 1.5, title="Скорость", min_value=0.0),
     F("inaccuracy", "float", 1.0, title="Разброс", min_value=0.0),), instant_ok=True))

_b(BehaviorSpec("apply_effect", "Каскад: другой эффект", G_WORLD, "моментал",
    "Накладывает другой эффект этого же пакета с шансом.",
    (F("id", "id", "", True, title="ID эффекта", placeholder="effectengine:deep_wound"),
     F("chance", "float", 1.0, title="Шанс", min_value=0.0, max_value=1.0),
     F("stage", "int", 0, title="Стадия", min_value=0),), instant_ok=True))

_b(BehaviorSpec("run_command", "Команда от сервера", G_WORLD, "моментал",
    "Выполняет команду с позиции носителя.",
    (F("command", "text", "", True, title="Команда", placeholder="playsound …"),
     F("on", "choice", "apply", title="Когда", options=("apply",)),
     F("chance", "float", 1.0, title="Шанс", min_value=0.0, max_value=1.0),), instant_ok=True))

_b(BehaviorSpec("sound", "Звук (одноразовый)", G_AV, "моментал",
    "Проигрывает звук в позиции носителя.",
    (F("event", "id", "minecraft:entity.player.hurt", title="Звук"),
     F("volume", "float", 0.7, title="Громкость", min_value=0.0),
     F("pitch", "float", 1.0, title="Тон", min_value=0.0),
     F("on", "choice", "apply", title="Когда", options=("apply",)),), instant_ok=True))

_b(BehaviorSpec("food_modifier", "Голод и насыщение", G_RES, "тик",
    "Прямые правки голода/насыщения; exhaustion — ванильный слив. Для мобов тихий no-op.",
    (F("intervalTicks", "duration", 40, title="Интервал"),
     F("food", "int", 0, title="Еда (±пол-ножки)"),
     F("saturation", "float", 0.0, title="Насыщение (±)"),
     F("exhaustion", "float", 0.0, title="Истощение (+ = слив)"))))

_b(BehaviorSpec("experience_modifier", "Опыт", G_RES, "тик + событие",
    "Грант/дрен XP; orbMultiplier — сферы (≤0 игнор), killMultiplier — дроп с убитых (0 = без XP). Только игроки.",
    (F("intervalTicks", "duration", 100, title="Интервал"),
     F("xp", "int", 0, title="XP за интервал (±)"),
     F("orbMultiplier", "expr", 1.0, title="Множитель сфер"),
     F("killMultiplier", "expr", 1.0, title="Множитель добычи"))))

_b(BehaviorSpec("durability", "Прочность предметов", G_RES, "тик",
    "Лом/починка предметов носителя (через hurtAndBreak уважает Unbreaking).",
    (F("target", "choice", "all", title="Цель",
       options=("main_hand", "off_hand", "hands", "armor", "all")),
     F("intervalTicks", "duration", 20, title="Интервал"),
     F("amount", "int", -1, title="Размер (− ломает / + чинит)"))))

_b(BehaviorSpec("item_cooldown", "Кулдаун предмета", G_RES, "моментал",
    "Ставит или снимает ванильный кулдаун предметов. Только игроки.",
    (F("items", "list_id", [], True, title="Предметы"),
     F("cooldownTicks", "duration", 100, title="Кулдаун"),
     F("clear", "bool", False, title="Снять кулдаун вместо установки"),), instant_ok=True))

_b(BehaviorSpec("particles", "Частицы (всплески)", G_AV, "тик",
    "Периодический всплеск частиц у тела носителя. dust красится color.",
    (F("particle", "id", "minecraft:dust", title="Частица"),
     F("color", "color", "#8B0000", title="Цвет (для dust)"),
     F("count", "int", 4, title="Кол-во", min_value=1),
     F("intervalTicks", "duration", 10, title="Интервал"),
     F("spread", "float", 0.2, title="Разброс", min_value=0.0))))

_b(BehaviorSpec("particle_trail", "След частиц", G_AV, "тик",
    "Дорожка в движении: feet/body/eye; onlyMoving глушит стоячего.",
    (F("particle", "id", "minecraft:dust", title="Частица"),
     F("color", "color", "#FFFFFF", title="Цвет (для dust)"),
     F("count", "int", 1, title="Кол-во", min_value=1),
     F("intervalTicks", "duration", 2, title="Интервал"),
     F("spread", "float", 0.15, title="Разброс", min_value=0.0),
     F("mode", "choice", "feet", title="Высота", options=("feet", "body", "eye")),
     F("onlyMoving", "bool", False, title="Только в движении"))))

_b(BehaviorSpec("screen_effect", "Экранный эффект", G_AV, "пока висит",
    "Виньетка цвета и/или тряска камеры; снимается при спаде.",
    (F("overlay", "choice", "vignette", title="Оверлей", options=("vignette",)),
     F("color", "color", "#8B0000", title="Цвет"),
     F("intensity", "expr", 0.4, title="Интенсивность", min_value=0.0, max_value=1.0),
     F("pulse", "bool", False, title="Пульсация"),
     F("shake", "float", 0.0, title="Тряска (0 = нет)", min_value=0.0))))

_b(BehaviorSpec("sound_loop", "Звуковая петля", G_AV, "тик",
    "Петля на время стадии (первый прогон сразу); при спаде — stop-sound.",
    (F("event", "id", "", True, title="Звук", placeholder="minecraft:entity.phantom.ambient"),
     F("volume", "float", 1.0, title="Громкость", min_value=0.0),
     F("pitch", "float", 1.0, title="Тон", min_value=0.0),
     F("intervalTicks", "duration", 60, title="Интервал (≈ длина дорожки)"))))

_b(BehaviorSpec("title_text", "Текст на экран", G_AV, "моментал/тик",
    "Титры/сабтитр/экшенбар игроку. Амперсанд-коды &6&l → §-формат. В behaviors — переотправка по интервалу.",
    (F("mode", "choice", "actionbar", title="Режим", options=("actionbar", "title", "subtitle")),
     F("text", "text", "", True, title="Текст", placeholder="&6&lВнимание!"),
     F("fadeIn", "int", 10, title="Появление (тики)"),
     F("stay", "int", 70, title="Удержание (тики)"),
     F("fadeOut", "int", 20, title="Затухание (тики)"),
     F("intervalTicks", "duration", 60, title="Интервал (для behaviors)"),), instant_ok=True))

GROUPS = (G_DAMAGE, G_CONTROL, G_ATTR, G_SHIELD, G_WORLD, G_RES, G_AV)

# Примитивы, исполняемые в on_enter/on_expire (из BehaviorRunner.instant):
INSTANT_TYPES = frozenset(t for t, s in BEHAVIORS.items() if s.instant_ok)

# --------------------------------------------------------------------------- эффект целиком

EFFECT_FIELDS: tuple = (
    F("id", "text", "", True, title="ID эффекта", placeholder="bleeding",
      help="[a-z0-9_]+ — станет effectengine:<id>"),
    F("displayNameKey", "text", "", title="Ключ имени", placeholder="effect.effectengine.my_effect"),
    F("descriptionKey", "text", "", title="Ключ описания"),
    F("category", "choice", "harmful", title="Категория",
      options=("harmful", "beneficial", "neutral")),
    F("color", "color", "#FFFFFF", title="Цвет частиц"),
    F("icon", "text", "", title="Иконка",
      placeholder="effectengine:textures/mob_effect/<id>.png"),
    F("curableByMilk", "bool", True, title="Лечится молоком"),
    F("persistsThroughDeath", "bool", False, title="Переживает смерть"),
    F("showParticles", "bool", False, title="Ванильные частицы"),
    F("visibleInInventory", "bool", True, title="Виден в инвентаре"),
    F("tags", "list_str", [], title="Теги"),
)

REAPPLY_FIELDS: tuple = (
    F("policy", "choice", "ignore", title="Политика", options=("ignore", "refresh", "escalate", "stack")),
    F("refreshTimerOn", "choice", "stage_change", title="Обновление таймера",
      options=("stage_change", "always", "never")),
    F("maxStacks", "int", 1, title="Макс. стадий", min_value=1),
)

IMMUNITY_FIELDS: tuple = (
    F("afterExpireTicks", "duration", 0, title="Окно после спада"),
    F("afterRemovalTicks", "duration", -1, title="Окно после снятия (−1 = как после спада)"),
    F("sharedGroup", "text", "", title="Общая группа"),
)

# --------------------------------------------------------------------------- триггеры

TRIGGER_EVENTS = (
    "melee_hit", "projectile_hit", "spell_hit", "explosion", "any_damage",
    "critical_hit", "shield_block", "fall", "fire", "drown", "starve",
    "kill", "death", "low_health", "block_start", "consume_item",
    "sprint_start", "tick",
)

TRIGGER_FIELDS: tuple = (
    F("name", "text", "", True, title="Имя правила", placeholder="sword_bleed"),
    F("on", "choice", "melee_hit", title="Событие", options=TRIGGER_EVENTS),
    F("applies", "id", "", True, title="Накладывает эффект", placeholder="effectengine:bleeding"),
    F("weaponClass", "text", "", title="Класс оружия (пусто = любое)"),
    F("stage", "int", 0, title="Стадия", min_value=0),
    F("chance", "float", 0.0, title="Шанс по умолчанию (0..1)", min_value=0.0, max_value=1.0),
    F("chanceFormula", "expr", "", title="Формула шанса",
      help="base_chance, damage, target_health, target_max_health, target_armor, attacker_health"),
    F("cooldownTicks", "duration", 0, title="Кулдаун правила (0 = нет)"),
    F("enabled", "bool", True, title="Включено"),
    F("priority", "int", 0, title="Приоритет"),
)

CONDITION_FIELDS: tuple = (
    F("minDamage", "float", 0.0, title="Мин. урон"), F("maxDamage", "float", None, title="Макс. урон"),
    F("requireDirectHit", "bool", None, title="Только прямое попадание"),
    F("requireCritical", "bool", None, title="Только крит"),
    F("targetHasEffect", "id", "", title="На цели есть эффект"),
    F("targetEffectStage", "int", -1, title="Его стадия ≥ (−1 = любая)"),
    F("targetLacksEffect", "id", "", title="На цели НЕТ эффекта"),
    F("requireDamageTypes", "list_id", [], title="Только типы урона"),
    F("excludeDamageTypes", "list_id", [], title="Исключить типы урона"),
    F("requireTargetAlive", "bool", None, title="Цель жива"),
    F("targetHealthBelow", "float", None, title="HP цели ниже"),
    F("targetHealthAbove", "float", None, title="HP цели выше"),
    F("attackerHealthBelow", "float", None, title="HP атакующего ниже"),
    F("requireTargetOnGround", "bool", None, title="Цель на земле"),
    F("requireTargetSprinting", "bool", None, title="Цель спринтует"),
    F("requireAttackerSprinting", "bool", None, title="Атакующий спринтует"),
    F("requireTargetInWater", "bool", None, title="Цель в воде"),
    F("requireTargetOnFire", "bool", None, title="Цель горит"),
    F("requireBackstab", "bool", None, title="В спину"),
    F("attackerHeldItems", "list_id", [], title="Предмет атакующего"),
    F("dimensions", "list_id", [], title="Измерения"),
    F("pollTicks", "duration", None, title="Период опроса (tick-события)"),
)

FILTER_FIELDS: tuple = (
    F("players", "bool", True, title="Игроки"),
    F("mobs", "bool", True, title="Мобы"),
    F("npcs", "bool", True, title="NPC"),
)

# Переменные, доступные в chanceFormula (из TriggerEngine):
FORMULA_VARIABLES = ("base_chance", "damage", "target_health", "target_max_health",
                     "target_armor", "attacker_health")
FORMULA_FUNCTIONS = ("min", "max", "avg", "average", "abs", "sqrt", "exp", "log", "ln",
                     "log10", "floor", "ceil", "round", "trunc", "sign", "clamp", "if",
                     "curve", "lerp", "step", "piecewise", "percentof", "not")
FORMULA_CONSTANTS = ("true", "false", "pi", "e")
