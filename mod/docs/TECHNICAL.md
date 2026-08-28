# EffectEngine — Technical Documentation

> Doc version: 2026-08-28 · covers jar build sha256 `C9E571AEA6A5CC95…` (schemaVersion 1)
> Platform: Minecraft 1.20.1, Forge 47.x, Java 17. Zero mod dependencies.

---

## 0. What it is — and the core idea

EffectEngine is an **empty status-effect engine**. The jar ships zero content: no effects,
icons, or strings. All content is declared as JSON in `config/` and belongs to the pack author.
One JSON file = one real `MobEffect` in the game registry (`effectengine:<id>`), assembled from
behavior primitives. Current arsenal: **35 primitives, 17 trigger events**.

Capabilities:
- declare any status effects with multi-stage behavior sets (per-stage behaviors, icons, durations);
- apply them on events (damage, kill, sprint-roll, starving, polling ticks…) with chance tables
  per target armor class, formula expressions, and rich conditions;
- 35 primitives: damage, shields, control, resources, spawning, audio-visual;
- ship content as self-contained **packs** (`packs/<name>/`) the engine mounts as real
  resource/data packs;
- hot-reload data on a running server (`/effectengine reload`).

Out of scope (by design):
- no world content (blocks, biomes, structures) — entities and players only;
- no custom client UI — client feedback is assembled from ready-made primitives
  (vignette, camera shake, titles, stage icons, HUD overlay).

---

## 1. Config layout

```
config/effectengine/
├── effects/                  ← flat effect JSONs (subfolders = human sorting only)
│   └── combat/bleeding.json
├── packs/                    ← self-contained packs (see §6)
│   └── <pack>/
│       ├── effects/          ← pack effects (nested folders allowed)
│       ├── assets/           ← client resources: textures, lang (auto-mounted!)
│       ├── data/             ← datapack assets: damage_type etc. (auto-mounted!)
│       └── pack.mcmeta       ← auto-written if missing
│   └── _auto/                ← generated damage_type placeholders (see §6.3)
├── triggers.json             ← “event → roll → apply” rules
├── armor_classes.json        ← armor classes (backing chanceByArmor)
├── weapon_classes.json       ← weapon classes + integration heuristics
├── weapon_tuning.json        ← per-item weapon stat tweaks
├── settings.json             ← engine toggles
├── hud.json                  ← HUD/overlays/shake
├── messages/ru_ru.json, en_us.json  ← in-game strings (action denials etc.)
├── metadata.json             ← schemaVersion/dataVersion/locales
└── examples/                 ← samples (not loaded)
```

Key loading facts:

- The config is read **in the mod constructor** (bootstrap), before registry events — otherwise a
  JSON-declared effect could never become a real `MobEffect`. Hence `config/`, not `world/serverconfig`.
- The effect id set enters the registry and **must match on client and server** (Forge registry
  sync enforces it). The set hash is logged at boot (`registry hash …`) and shown by `/effectengine data`.
- Files starting with `_` are skipped (a way to “disable” a file).
- Effect id = `"id"` field, or the filename without `.json`; must match `[a-z0-9_]+`.
- Ids are unique **across all folders and packs** — duplicates are errors naming both files.
- All JSON keys accept both `camelCase` and `snake_case` (`durationTicks` = `duration_ticks`).
- Time fields accept ticks (`durationTicks`) or seconds (`duration_seconds`,
  `interval_seconds`, `cooldown_seconds`…); 1 s = 20 ticks.

---

## 2. Anatomy of an effect file

```json
{
  "id": "bleeding",                        // [a-z0-9_]+, defaults to filename
  "displayNameKey": "effect.effectengine.bleeding",
  "descriptionKey": "effect.effectengine.bleeding.desc",
  "category": "harmful",                   // harmful | beneficial | neutral
  "color": "#8B0000",
  "icon": "effectengine:textures/mob_effect/bleeding.png",
  "curableByMilk": true,
  "persistsThroughDeath": false,
  "showParticles": false,
  "visibleInInventory": true,
  "reapply": {
    "policy": "ignore",                    // ignore | refresh | escalate | stack
    "refreshTimerOn": "stage_change",      // stage_change | always | never
    "maxStacks": 1
  },
  "immunity": {
    "afterExpireTicks": 0,
    "afterRemovalTicks": "…",              // defaults to afterExpire
    "sharedGroup": ""
  },
  "stages": [ {…}, {…} ],                  // ≥ 1; stage index = vanilla amplifier
  "tags": ["combat", "dot"]
}
```

### Stage

```json
{
  "name": "heavy",
  "durationTicks": 400,                    // or "duration_seconds": 20 → 400
  "icon": "…bleeding_3.png",               // per-stage icon; auto-fallback <id>_<n>.png
  "behaviors":  [ …“while active” + periodic primitives… ],
  "on_enter":   [ …instant primitives on stage entry… ],
  "on_expire":  [ …instant primitives on stage exit… ]
}
```

Stage semantics:

- Vanilla `MobEffectInstance.amplifier` = stage index (0-based). The instance lasts
  `durationTicks` of the current stage.
- There is **no automatic stage progression on a timer**: stages change on reapplication
  (trigger, `apply_effect`, `/effect`).
- `escalate`: stage +1 (up to `maxStacks`/last stage), timer reset to the new stage’s duration if
  `refreshTimerOn = stage_change|always`; `never` keeps the old timer.
- `stack`: escalates per reapplication up to `maxStacks`.
- `refresh`: same stage, timer reset. `ignore`: no-op.
- Stage icon: stage `icon` → else auto-pick `<base-icon-minus-.png>_<stage>.png`
  (`bleeding_1.png`…) → else the base icon.

---

## 3. Primitive reference (35)

“When”: **tick** — runs on the engine’s server-side stage tick (per-effect counter starting at
reapply; `t=0` is the application tick; unmarked periodics run at `t % interval == 0 && t > 0`);
**instant** — meant for `on_enter`/`on_expire` (executed immediately there);
**event** — reacts to a game event while the effect is active.

General rules:

- Unknown `type` → warning in the report, primitive skipped (the pack still loads).
- Unknown entity/item/sound/attribute ids → runtime warning, primitive skipped.
- Where “formula” is noted, see §5. Primitives evaluate formulas as constants — only trigger
  `chanceFormula` receives variables.

### 3.1 Damage, health, survival

| type | Fields (default) | When | Semantics |
|---|---|---|---|
| `periodic_damage` | `interval` (20), `amount` (1.0, formula), `damageType` (`effectengine:generic`), `bypassArmor` (true), `bypassInvulnerability` (true), `firstTickImmediate` (false) | tick | Recurring damage. The damage type must exist in the datapack registry; unknown → warn + `generic` fallback |
| `periodic_heal` | `interval` (20), `amount` (1.0, formula), `firstTickImmediate` (false) | tick | Recurring heal |
| `damage_modifier` | `multiplier` (1.0, formula), `onlyMelee`, `onlyRanged` (false) | event | Outgoing-damage multiplier of the carrier |
| `vulnerability_modifier` | `multiplier` (1.0, formula), `damageTypes` […] | event | Incoming-damage multiplier; empty list = any type |
| `lifesteal` | `fraction` (0.2, formula), `reverse` (false) | event | Attacker heals for a damage fraction; `reverse` steals from the victim |
| `reflect_damage` | `fraction` (0.1, formula) | event | Thorns-style reflect of a taken-damage fraction, applied after shields |
| `execute_bonus` | `multiplier` (1.5, formula), `belowFraction` (0.3) | event | On the attacker: damage bonus vs targets below the HP fraction |
| `damage_immunity` | `damageTypes` […] | event | Full immunity to listed damage types (earliest pipeline point, pre-armor) |
| `death_save` | `healthLeft` (1.0, formula), `cooldown` (2400), `damageTypes` […] | event | Survives a lethal hit with `healthLeft` HP; cooldown is per-entity |
| `heal_modifier` | `multiplier` (1.0, formula), `sources` […], `affectAbsorption` (true) | event | Multiplier on any healing the carrier receives |
| `ignite` | `seconds` (3) | tick (t=0) / instant | Sets the carrier on fire |

Combat pipeline order (matters!): `damage_immunity`/`death_save` (HIGHEST, pre-everything)
→ vulnerabilities → **shield pools** → `reflect_damage`.

### 3.2 Control & movement

| type | Fields (default) | When | Semantics |
|---|---|---|---|
| `immobilize` | `allowCameraRotation` (true), `allowAttack` (false), `allowItemUse` (false), `cancelVelocity` (true), `dismount` (false) | tick | Stun: client-side input lock + server enforce (cancelVelocity kills knockback drift) |
| `deny_action` | `jump/sprint/attack/useItem/mount/elytra/swapHands/drop` (all false) | tick | Action denial: client packet (UX) + server enforcement |
| `knockback` | `strength` (0.4, formula), `vertical` (0.1, formula), `awayFromAttacker` (true) | instant / t=0 | Impulse along (or against) look direction |
| `leap` | `forward` (1.2), `up` (0.55) | instant | Leap forward along horizontal look. Vanilla anti-cheat may rubber-band players slightly |
| `teleport_blink` | `distance` (6.0) | instant | Blink along look; rayclips at the first block (no wall-phasing), fall damage reset |

### 3.3 Attributes & vanilla effects

| type | Fields (default) | When | Semantics |
|---|---|---|---|
| `attribute_modifier` | `attribute` (required), `operation` (MULTIPLY_TOTAL / ADD / MULTIPLY_BASE), `amount` (0.0, formula), `uuid` (auto) | while active | Stage-scoped attribute modifier; deterministic UUID from (id, stage), swapped on stage change |
| `vanilla_effect` | `id` (required, `minecraft:` default), `amplifier` (0), `showParticles` (false) | tick | Keeps a vanilla (or other-mod) effect alive for the stage |
| `glow` | — | tick | Outline-through-walls while the stage lasts (sugar over vanilla glowing, no particles) |

### 3.4 Shields & aggro

| type | Fields (default) | When | Semantics |
|---|---|---|---|
| `shield_pool` | `capacity` (10.0, formula), `rechargeDelay` (100), `rechargePerTick` (0.25, formula) | tick/event | Damage soak pool: drains after vulnerabilities, persists across stages, burns on effect expiry; recharge pauses after every absorbed hit. Remainder shows in `/effectengine explain`. Pools of different effects drain in pack-file order |
| `aggro_control` | `mode` (deter / taunt) | event/tick | deter: mobs never pick the carrier as target; taunt: once per second, target-less mobs within 12 blocks switch to the carrier |

### 3.5 World, entities, cascades

| type | Fields (default) | When | Semantics |
|---|---|---|---|
| `spawn_entity` | `entity` (required, `ns:path`), `nbt` («»), `count` (1), `spread` (1.5), `offsetY` (0) | instant | Spawn entities nearby; `nbt` = SNBT string (applied pre-spawn; position is engine-set) |
| `spawn_projectile` | `entity` (required), `nbt` («»), `speed` (1.5), `inaccuracy` (1.0) | instant | Launch a projectile from the eyes along look (arrows, fireballs, potions…); non-Projectiles just appear |
| `apply_effect` | `id` (required), `chance` (1.0), `stage` (0) | instant | Cascade: apply another pack effect |
| `run_command` | `command` (required), `on` (apply), `chance` (1.0) | instant | Run a server command from the carrier’s position |
| `sound` | `event` (entity.player.hurt), `volume` (0.7), `pitch` (1.0), `on` (apply) | instant | Play a sound at the carrier |

### 3.6 Resources (food, xp, items)

| type | Fields (default) | When | Semantics |
|---|---|---|---|
| `food_modifier` | `interval` (40), `food` (0, ±half-drumsticks), `saturation` (0, ±), `exhaustion` (0) | tick | Hunger/saturation of the carrier; `exhaustion` = vanilla drain path. Mobs: silent no-op |
| `experience_modifier` | `interval` (100), `xp` (0, ±), `orbMultiplier` (1.0), `killMultiplier` (1.0) | tick/event | XP grant/drain; orb pickup multiplier (≤ 0 ignored — anti-grief); drop multiplier of your kills (0 = no XP). Multipliers across effects compound |
| `durability` | `target` (all: main_hand/off_hand/hands/armor), `interval` (20), `amount` (−1) | tick | Wears/repairs items: wear goes through hurtAndBreak (Unbreaking-aware, break sound), repair capped at max |
| `item_cooldown` | `items` [ids] (required), `cooldown` (100) / `clear` (false) | instant | Set/clear vanilla item cooldowns. Players only |

### 3.7 Audio-visual & screen

| type | Fields (default) | When | Semantics |
|---|---|---|---|
| `particles` | `particle` (dust), `color` (#8B0000), `count` (4), `interval` (10), `spread` (0.2) | tick | Periodic particle burst at the body; `dust` tinted by `color` |
| `particle_trail` | `particle`, `color` (#FFFFFF), `count` (1), `interval` (2), `spread` (0.15), `mode` (feet/body/eye), `onlyMoving` (false) | tick | True motion trail; anchor: feet/body/eyes |
| `screen_effect` | `overlay` (vignette), `color` (#8B0000), `intensity` (0.4, formula), `pulse` (false), `shake` (0.0) | while active | Colored vignette and/or camera shake (client packets), cleared on expiry |
| `sound_loop` | `event` (required), `volume` (1), `pitch` (1), `interval` (60) | tick | Looping sound anchored to the carrier (first play at t=0); stop-sound packet on stage expiry |
| `title_text` | `mode` (actionbar/title/subtitle), `text` (required), `fadeIn` (10), `stay` (70), `fadeOut` (20), `interval` (60) | tick/instant | Titles/subtitle/actionbar to the player. Instant = one-shot; in behaviors = re-sent every `interval`. `&6&l` ampersand codes → §-format |

---

## 4. Triggers (`triggers.json`)

Rule shape: **event + filters + conditions → chance roll → apply the effect** to the target
(or the subject for `kill`/`death`/`consume_item`-style events).

```json
{
  "triggers": [
    {
      "name": "sword_bleed",
      "on": "melee_hit",
      "weaponClass": "sword",
      "applies": "bleeding",
      "stage": 0,
      "chanceByArmor": { "unarmored": 0.35, "light": 0.25, "heavy": 0.12 },
      "chance": 0.0,
      "chanceFormula": "clamp(base_chance + 0.20*((damage-6)/6), 0, 0.9)",
      "cooldown": "5s",
      "enabled": true,
      "priority": 0,
      "attackerFilter": {"players": true, "mobs": true, "npcs": true},
      "targetFilter":   {"players": true, "mobs": true, "npcs": false},
      "conditions": { … }
    }
  ]
}
```

### 4.1 Events (17)

| `on` | Fires on |
|---|---|
| `melee_hit` | Melee hit |
| `projectile_hit` | Projectile hit (arrow, trident, snowball) |
| `spell_hit` | Magic damage, incl. Iron's Spells |
| `explosion` | Explosion damage |
| `any_damage` | Any damage (in addition to the specific kind) |
| `critical_hit` | Critical hit (evaluated pre-damage) |
| `shield_block` | Damage blocked by a shield |
| `fall` | Fall damage |
| `fire` | Fire / lava / dragon breath |
| `drown` | Drowning / suffocation |
| `starve` | Starvation |
| `kill` | The subject killed another entity |
| `death` | The subject died (pre-keepInventory) |
| `low_health` | Target HP dropped below `targetHealthBelow` |
| `block_start` | The subject started shield-blocking |
| `consume_item` | The subject ate/drank an item |
| `sprint_start` | Sprint burst (incl. combatroll) |
| `tick` | Periodic poll every `pollTicks` — auras, surroundings |

Damage classification is done by the engine from the source type/tags (`isProjectile`,
`isExplosion`, magic-type registry and known mods). The attacker’s held item maps to
`weaponClass` via `weapon_classes.json` (§4.4).

### 4.2 Conditions

| Field (default) | Meaning |
|---|---|
| `minDamage` (0), `maxDamage` (∞) | Damage window of the event |
| `requireDirectHit` (true) | Direct hits only, no splash/blast |
| `requireCritical` (false) | Critical hits only |
| `targetHasEffect` («»), `targetEffectStage` (−1) | Cascade requirement: effect already on target; stage ≥ N or stage name |
| `targetLacksEffect` («») | Silent if this effect is present |
| `requireDamageTypes` […] / `excludeDamageTypes` […] | Allow/deny damage-type lists |
| `requireTargetAlive` (true) | Target alive |
| `targetHealthBelow` (∞), `targetHealthAbove` (−1) | Target HP window |
| `attackerHealthBelow` (∞) | Attacker HP below threshold |
| `requireTargetOnGround/Sprinting/InWater/OnFire` (false) | Target states |
| `requireAttackerSprinting` (false) | Attacker sprinting |
| `requireBackstab` (false) | Behind-the-back hits |
| `attackerHeldItems` […] | Exact item in attacker’s hand (not a class) |
| `dimensions` […] | Dimension allow-list |
| `pollTicks` / `poll` (20) | Poll period for `tick` events |

### 4.3 Chance

Lookup: target armor class (`armor_classes.json`) → `chanceByArmor` value (missing class → `chance`)
→ if `chanceFormula` exists, that value is handed to it as `base_chance`. One roll per event;
failures are silent (see the target’s roll log via `/effectengine explain`).

### 4.4 Classes and tuning

- **weapon_classes.json** — class → item recognition rules (item lists, tags, integration
  heuristics: Simply Swords / Magistu Armory etc.). Unknown class = trigger never fires;
  `/effectengine armor` shows live coverage.
- **armor_classes.json** — class → armor-value ranges/items.
- **weapon_tuning.json** — per-item vanilla weapon tweaks (speed/damage/reach), applied by
  `WeaponTuningService` post-registry; rules matching zero items are logged as warnings.

---

## 5. Formula expressions (Expr)

Number or formula string: `"amount": 1.5` ≡ `"amount": "1.5"`, `"chanceFormula": "…"`.

- Operators: `+ - * / % ^` (power), unary minus; comparisons `== != < <= > >=` (0/1 result);
  logic `&& || !`.
- Constants: `true`(1), `false`(0), `pi`, `e`.
- Functions:
  - `min max avg(a,…)` — variadic;
  - `abs sqrt exp log (=ln) log10 floor ceil round trunc sign`;
  - `clamp(v, lo, hi)`;
  - `if(cond, then[, else=0])`;
  - `not(x)`;
  - `percentof(a, b)` = `a*100/b` (0 when b=0);
  - `curve(x, x1,y1, x2,y2, …)` — piecewise-linear interpolation, clamped at the ends;
  - `step(x, x1,y1, x2,y2, …)` — piecewise constant: `y_i` of the greatest point with `x > x_i` (else 0);
  - aliases: `average`, `lerp` (=curve), `piecewise` (=step).
- Robustness: division by zero → 0, NaN/∞ → 0, unknown variable → 0 (collected for validation).
- **Variables are only injected into trigger `chanceFormula`**:
  `base_chance`, `damage`, `target_health`, `target_max_health`, `target_armor`, `attacker_health`.
  Primitive amounts evaluate as constants — variables there yield 0, don’t use them.

---

## 6. The pack system

### 6.1 A self-contained pack

```
packs/combat/
├── effects/           ← effects (scanned by the Loader, same as flat effects/)
├── assets/            ← client resources, vanilla namespace layout
│   └── effectengine/
│       ├── textures/mob_effect/*.png
│       └── lang/ru_ru.json · en_us.json
├── data/              ← datapack content, vanilla layout
│   └── effectengine/damage_type/*.json
└── pack.mcmeta        ← auto-generated if absent
```

Every `packs/<x>` containing `assets/` or `data/` is mounted by the engine via
`AddPackFindersEvent` as a **required** (always-on) resource and/or data pack at BOTTOM priority
(player/admin packs can override). Log proof: `Конфиг-пакет смонтирован (…)` and vanilla
`Found new data pack effectengine_pack_<x>, loading it automatically`.

The `config/effectengine/` root itself is also mounted if it contains `assets/` or `data/`
(quick no-pack mode for admins).

Mechanics limits:
- New packs are discovered on client start / world load. `/effectengine reload` does **not**
  mount new packs (resource/data repositories are built earlier) — it only re-reads effect JSONs.
- Textures/lang must exist on the client too: resources do not sync over the network.
- Stage icons `<id>_<n>.png` are picked up by the client automatically from pack `assets`.

### 6.2 Localization and names

`displayNameKey`/`descriptionKey` are lang keys resolved from vanilla-style lang files.
The engine jar ships nearly none (2 engine strings), so packs carry their own
`assets/<ns>/lang/*.json`. Damage-type death messages (`death.attack.<message_id>`) live there too.

### 6.3 Auto-declared damage_type placeholders

Whenever a primitive references an `effectengine:<x>` damage type, the engine **declares a
placeholder itself** (`exhaustion 0, scaling never, message_id effectengine_<x>`) into
`packs/_auto/data/…` if the file doesn’t exist yet, warning with the full list. A real
declaration from any pack overrides the placeholder silently. Net effect: your typed damage
never degrades silently to `generic`.

### 6.4 Distribution

A pack = a folder. Handing it to players/servers = “extract into `config/effectengine/packs/`”.
If the server keeps effects flat in `effects/`, ship the pack without its `effects/` folder
(assets+data are enough) — no id duplicates.

---

## 7. Execution model (what the author should know)

- **The server is authoritative.** Damage, healing, spawning, cooldowns, food, XP — server-side.
  Clients get UX packets: denials (DenyPacket), stun (ControlPacket), shake (ShakePacket),
  HUD stages (StatePacket), titles and stop-sound (vanilla packets).
- The **tick counter** starts per stage application (`t=0` = apply/transition). Stage changes
  reset the counter — periodic phases never drift across stages.
- Periodics without `firstTickImmediate` first fire after a full interval (t>0 && t % interval == 0).
  Exceptions: `sound_loop` (starts instantly), `vanilla_effect`/`deny_action`/`screen_effect`
  (refresh every 10/10/20 ticks), `aggro_control` taunt (once a second),
  `attribute_modifier`/`shield_pool`/… — “while active” state.
- **on_enter** runs on application and stage transitions; **on_expire** on effect expiry and
  before transitions. Instant primitives available there: sound, particles, knockback, ignite,
  run_command, vanilla_effect, apply_effect, teleport_blink, leap, spawn_entity, spawn_projectile,
  item_cooldown, title_text.
- On stage exit the engine immediately clears: stage attributes, input locks, denials, shake,
  sound loops; shield pools of the effect burn; `immunity` window starts.
- `pvpOnly`/`affectMobs`/`clearOnDeath`/`maxEffectsPerEntity` — see `settings.json`.
- XP: `orbMultiplier` works by intercepting orb pickup (cancel + custom grant + sound);
  `killMultiplier` alters kill drops.
- `immobilize`/denials have **server-side enforcement** — client cheats don’t bypass them.

---

## 8. settings.json & hud.json

```json
// settings.json
{
  "enabled": true,
  "pvpOnly": false,
  "affectMobs": true,
  "clearOnDeath": true,
  "pauseWhileDowned": true,
  "debugLog": false,
  "maxEffectsPerEntity": 16,
  "announceRegistryHash": true
}

// hud.json
{
  "showStageNumerals": true,
  "showTimer": true,
  "overlaysEnabled": true,
  "overlayIntensity": 1.0,
  "screenShake": true,
  "stageIndicator": "roman"
}
```

`messages/<locale>.json` — in-game strings (“action unavailable”, etc.); locale selection in
`metadata.json` (`defaultLocale`, `fallbackLocale`).

---

## 9. Commands

| Command | What it does |
|---|---|
| `/effectengine reload` | Re-reads JSON (effects/triggers/classes/tuning) without restart: brand-new MobEffect registrations cannot appear at runtime (registries are frozen), but contents of existing effects and all rules update; new packs need a restart |
| `/effectengine validate` | Full validation report (errors/warnings/sources), no side effects |
| `/effectengine data` | Summary: effect/rule counts, client-server registry hash |
| `/effectengine armor` | Live coverage of armor/weapon classes against the item registry |
| `/effectengine explain [<player>]` | The target’s recent trigger rolls: what applied/failed and why (chance, conditions); shield-pool remainders |

---

## 10. Compatibility & limits

- **Client and server must carry identical effect id sets** (same config). Forge enforces
  registry sync on join; a mismatch rejects the join, like any registry content.
- No external mod dependencies. Integrations (Iron's Spells → spell_hit, combatroll →
  sprint_start, Magistu/SimplySwords in weapon classes) are soft: absent mod = absent event.
- Carrier death clears engine tracking tables; `clearOnDeath` removes engine effects.
- `leap`/`knockback` on players may trip vanilla “moved too quickly” corrections; mobs are free.
- Performance: low-`pollTicks` `tick` triggers and high-`count` particles are the priciest items;
  the tick loop only visits entities actively carrying engine effects.
- Attribute UUIDs are deterministic on (id, stage) — no collisions with foreign mods.
- Migration from `combateffects/` (the mod’s old name): one-time copy into `effectengine/`
  with no overwrites; the old folder stays as a backup.

---

## 11. Quick recipes

**Escalating poison with a final particle burst:**
```json
"stages": [
  {"name":"t1","duration_seconds":20,"behaviors":[{"type":"periodic_damage","interval_seconds":2,"amount":1.0}]},
  {"name":"t2","duration_seconds":10,"behaviors":[{"type":"periodic_damage","interval_seconds":1,"amount":2.0}],
    "on_expire":[{"type":"particles","particle":"minecraft:poof","count":30,"spread":0.6}]}
],
"reapply": {"policy":"escalate","refreshTimerOn":"stage_change","maxStacks":2}
```

**Leap buff with pearl cooldown and a trail:**
```json
"behaviors":[{"type":"particle_trail","color":"#33CCFF","onlyMoving":true},
             {"type":"glow"}],
"on_enter":[{"type":"leap","forward":1.4,"up":0.4},
            {"type":"item_cooldown","items":["minecraft:ender_pearl"],"cooldown_seconds":30},
            {"type":"title_text","mode":"actionbar","text":"&bDash!"}]
```

**Regenerating shield pool (phase shield):**
```json
"behaviors":[{"type":"shield_pool","capacity":20,"rechargeDelay":"5s","rechargePerTick":0.2}]
```

---

*The engine is empty. The content is yours. A pack author answers only for their JSON and pack assets.*
