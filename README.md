# EffectEngine

Data-driven движок статус-эффектов для Minecraft Forge 1.20.1 плюс настольный
редактор пакетов (EffectEngine Studio). Jar не несёт собственного геймплейного
контента: все эффекты, правила оружия, иконки, локализации и damage_type живут
в `config/effectengine` как данные.

## Состав репозитория

| Путь | Содержимое |
|---|---|
| `mod/` | Исходники Forge-мода (Java 17) и Gradle-сбopка |
| `editor/` | EffectEngine Studio — настольный конструктор пакетов (PySide6) |
| `docs/` | Техническая документация: [ТЕХДОКУМЕНТАЦИЯ](docs/ТЕХДОКУМЕНТАЦИЯ.md) (RU), [TECHNICAL](docs/TECHNICAL.md) (EN) |
| `screenshots/` | Снимки интерфейса редактора (боевой exe, `--screenshot`-харнесс) |

## Мод (`mod/`)

### Сборка

```
gradle build        # Gradle 8.8 (bin), Java 17
# -> build/libs/effectengine-1.0.0.jar
```

Сетевой доступ нужен только на первый прогон (ForgeGradle/зависимости MDK).

### Модель контента

- `config/effectengine/effects/` — глобальный плоский слой эффектов (совместимость).
- `config/effectengine/packs/<name>/` — именованные пакеты: `effects/` + `assets/` (текстуры/lang) + `data/` (damage_type и прочий datapack-контент).
- Движок сканирует оба слоя (id глобально уникален), монтирует пакеты как resource/data паки уровня BOTTOM на старте, `pack.mcmeta` дописывается при отсутствии (pack_format 15).
- Для всех `effectengine:<x>` в `PeriodicDamage.damageType`, `DamageImmunity`, `VulnerabilityModifier`, `DeathSave` автоматически пишутся заглушки `packs/_auto/data/effectengine/damage_type/<x>.json` (zero-exhaustion, scaling never) — vanilla DataPackManager не падает на неизвестных типах урона.
- Команды: `/effectengine reload|validate|data|armor|explain`.

### Возможности движка

- **35 примитивов поведения**: урон/лечение периодики, модификаторы и иммунитеты урона, щит-пул, шипы, вампиризм, добивание, стан/запреты, блинк/рывок, спавн сущностей и снарядов, атрибуты, ванильные эффекты, голод/опыт/прочность/кулдауны предметов, частицы, звуки, виньетки/тряска, титры, свечение.
- **Триггерная система**: 17 событий (melee_hit, projectile_hit, critical_hit, fall, tick и др.), шансы по классам брони (`chanceByArmor`), формульный шанс (`chanceFormula` с экспрешн-движком Expr: min/max/avg/abs/sqrt, clamp, if, кусочно-линейные curve/step), кулдауны, приоритеты, 22 условия и фильтры attacker/target.
- **Конвейер урона**: damage_immunity/death_save (HIGHEST) → vulnerability_modifier → shield_pool → reflect_damage. Несколько щит-пулов стакаются по правилам очереди файлов.
- **Стадии эффектов** с отдельными иконками, повторное наложение (ignore/refresh/escalate/stack), окна иммунитета.

Полная спецификация полей, дефолтов и семантики — в `docs/`.

## Редактор (`editor/`) — EffectEngine Studio

Настольное приложение (PySide6, тёмная IDE-тема), self-contained exe для раздачи.

Страницы: Главная (здоровье корня конфига) · Визарды (рецепты эффектов) ·
Редактор эффектов (все 35 примитивов, каталог с докой, стадии, превью иконок,
живой JSON) · Редактор триггеров (chanceByArmor, фильтры, 22 условия с
три-стейтом дефолтов движка) · Симулятор тиков (проигрыш правил BehaviorRunner
поверх JSON: входы/периодики/итоги урона) · Менеджер пакетов (экспорт в zip
для сервера) · Валидация, зеркалящая правила движка.

### Запуск из исходников

```
cd editor
run_dev.bat         # сам поставит PySide6
# или: python -m pip install PySide6 && python -m eestudio
```

### Сборка exe

```
cd editor
python build.py     # PyInstaller onefile+windowed -> dist/EffectEngineStudio.exe
```

### Харнессы (без GUI)

```
python -m eestudio --selftest                     # 14 юнит-тестов ядра
python -m eestudio --screenshot shots --size 1360x830 --root "<config>/effectengine"
```

## Релизные артефакты

- `effectengine-1.0.0.jar` — мод (Forge 1.20.1, клиент+сервер).
- `EffectEngineStudio.exe` — редактор (Windows x64, standalone, Python не требуется).

Пакет контента для боевого сервера собирается в Studio: вкладка «Пакеты» →
«Экспорт в zip…» (кладётся на сервер в `config/effectengine/packs/`; jar на
сервере меняется только при обновлении версии движка).

## Интерфейс

| Главная | Редактор эффектов | Симулятор |
|---|---|---|
| ![](screenshots/01_home.png) | ![](screenshots/03_effects_editor.png) | ![](screenshots/05_simulator.png) |

| Визарды | Триггеры | Пакеты / Валидация |
|---|---|---|
| ![](screenshots/02_wizards.png) | ![](screenshots/04_trigger_inspector.png) | ![](screenshots/06_packs.png) |

## Требования

| Компонент | Версия |
|---|---|
| Minecraft | 1.20.1 |
| Forge | 47.x |
| Java | 17+ |
| Studio: Python (только для исходников) | 3.11+ |
| Studio: PySide6 | 6.11+ |
| Studio: PyInstaller (для сборки exe) | 6.x |
