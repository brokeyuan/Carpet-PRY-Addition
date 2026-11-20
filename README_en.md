# Carpet-PRY-Addition

[![License](https://img.shields.io/badge/license-LGPL--3.0-blue)](https://choosealicense.com/licenses/lgpl-3.0/)
[![Modrinth](https://img.shields.io/modrinth/dt/carpet-pry-addition?color=00AF5C&label=Modrinth%20downloads&logo=modrinth)](https://modrinth.com/mod/carpet-pry-addition)
[![CurseForge](https://img.shields.io/curseforge/dt/1619008?logo=curseforge&label=CurseForge%20downloads&color=f16436)](https://www.curseforge.com/minecraft/mc-mods/carpet-pry-addition)
[![MC Versions](https://img.shields.io/badge/MC-1.21%20~%2026.3-blue)](https://github.com/brokeyuan/Carpet-PRY-Addition)
[![Github](https://img.shields.io/github/downloads/brokeyuan/Carpet-PRY-Addition/total?color=161616&label=Github%20downloads&logo=github)](https://github.com/brokeyuan/Carpet-PRY-Addition/releases)
[![QQGroup](https://img.shields.io/badge/Chat-QQGroup-12B7F5?style=flat&logo=qq&logoColor=white)](https://qm.qq.com/q/Ez582Z5P0c)

[中文](README.md) | **English**

## Introduction

**Carpet-PRY-Addition** is a server-side Fabric extension for [Fabric Carpet](https://github.com/gnembon/fabric-carpet), developed for the **Primaryuan Server**; it also enhances the experience when installed client-side. It adds **43** main Carpet rules (plus 2 companion rules) and **22** root commands (plus the /fg alias and /player subcommands), covering fake player enhancements, player scaling, server management, mod compatibility fixes, ported features, player interactions, and survival gameplay expansion.

Server features are off by default. The client-side `ridingPlayersClientInteract` option defaults to on. Enable `pryPanel` to open the dashboard with `/pry`. Use `/timer` and `/magicbrush` to open their own panels.

## Documentation

- [Rules](docs/rules_en.md) | [规则](docs/rules.md)
- [Commands](docs/commands_en.md) | [命令](docs/commands.md)

## Download

- [GitHub Release](https://github.com/brokeyuan/Carpet-PRY-Addition/releases/latest)
- [Modrinth](https://modrinth.com/mod/carpet-pry-addition)
- [CurseForge](https://www.curseforge.com/minecraft/mc-mods/carpet-pry-addition)

## Installation

1. Ensure **Fabric Loader >= 0.16.0** is installed on the server
2. Install required dependencies: **[Fabric Carpet](https://modrinth.com/mod/carpet)** + **[Fabric API](https://fabricmc.net/)**
3. Optional: [skinrestorer](https://modrinth.com/mod/skinrestorer) (only needed for fake player skin features)
4. Place the mod JAR in the server's `mods/` folder
5. This is a **server-side** mod — players do not need it installed. Optional client install provides two client-side features: `ridingPlayersClientInteract` (keep interacting while carrying a passenger) and the player-scaling FOV compensation
6. Enable server features through `/carpet` and set command access on the same feature rule.

## Configuration Storage

- Rule values are stored per world in `<world>/carpet.conf` (native carpet) (including command access)
- `/tppset` stations, the `/pvp` peaceful list and `/patnod` preferences live in `<world>/carpet-pry-addition/`; legacy `config/carpet-pry-*.json` files are auto-migrated on first boot
- The `serverTransfer` server list follows the server and lives in `config/carpet-pry-addition/tpto.json`
- Data files carry a version envelope; running an older mod version will not corrupt newer-format files

## Dependencies

| Name | Type | Links |
|------|------|-------|
| Carpet | Required | [Modrinth](https://modrinth.com/mod/carpet) · [MC百科](https://www.mcmod.cn/class/2361.html) |
| Fabric API | Required | [Official](https://fabricmc.net/) · [MC百科](https://www.mcmod.cn/class/3124.html) |
| skinrestorer | Optional | [Modrinth](https://modrinth.com/mod/skinrestorer) |

## Version Support

| Game Version | Development Status |
|--------------|--------------------|
| 1.21 | Maintained |
| 1.21.1 | Maintained |
| 1.21.3 | Maintained |
| 1.21.4 | Maintained |
| 1.21.5 | Maintained |
| 1.21.8 | Maintained |
| 1.21.10 | Maintained |
| 1.21.11 (Main) | Maintained |
| 26.1.2 | Maintained |
| 26.2 | Maintained |
| 26.3 | Maintained |

## Key Features

### Bugfixes

- `fixXaeroLib`: fixes fake player data loss when Xaero's maps are used with LuckPerms
- `fixBlueMap`: fixes fake players not triggering Fabric API connection events, allowing BlueMap and similar mods to track bots properly
- `fixEndCrystalSync`: fixes client-side position desync when end crystals are pushed by pistons
- `fixStandingOnAir`: fixes incorrect support-block resends and suppresses the standing-on-air INFO log (26.3 only)

### Ported Rules

- `fakePlayerNameSuggestions`: customize autocomplete suggestions for the `/player` command (ported from Ivan-Carpet-Addition)
- `unicodeArgumentsSupport`: allow non-ASCII characters in command arguments, enabling fake players with CJK names (ported from YACA)

### Fake Player Enhancements

- `fakePlayerTpp`: fake player pearl teleport stations with `/tpp` / `/tppset`; internal-name prefixes complete to display names
- `fakePlayerSkinMode` / `fakePlayerSkinSet`: fake player skin mode (default / summon / same skin) and the shared skin player name; applied before spawn when available, with a possible brief default skin during lookup; real players are unaffected
- `fakePlayerDropAll`: paced `/player dropall` dropping of the fake player's inventory
- `fakePlayerSendto`: `/player sendto` one-way inventory item flow between fake players

- `fakePlayerBrain`: `/player <name> brain` injects 24 vanilla-mob-style AI modes into fake players (zombie/skeleton/piglin/wolf/enderman/villager-farmer/allay/fox/witch/copper-golem/...), pure server-side with zero extra entities; supports CJK names, `keep` across rejoins within the current server run and colored name suffixes; `brain team` adds cross-mode combat teams
- `fakePlayerClones`: same-UUID fake player clones — multiple real Carpet fakes share one identity and skin online at once, with independent positions/entity IDs, a slot-level shared inventory (in-place consumption never duplicates) and genuine chunk loading; incremental spawn / group kill / rejoin across restarts, protected from real-player logins

- `playerReplay`: record yourself or invited players with `/playerrecord` and summon phantoms with `/playereplay` on one shared timeline; preparation-page participant selection, admin direct recording, public/private access and independent viewer instances; packet-only phantoms never touch the world; normal shutdown saves and ends, crash recovery is checkpoint-only
- `fakePlayerScript`: select one participant from a recording and let an auto-spawned Carpet fake player replay their operations (no result copying, no pathfinding, no in-round correction); offline gaps are concatenated and segment boundaries rebuild baselines; auto-offline, count/infinite rounds, inter-round return-to-start; 1.21/1.21.1 captures riding input only and needs force

### Player Scaling

- `playerScale`: registers `minecraft:scale` for players, adjusts size via `/scale set|reset|info`, FOV compensation included (requires client install)
- `playerScaleMin` / `playerScaleMax`: soft bounds for `/scale set`
- `playerScalePhysics`: physics scale with size (gentle / gentle + small-size floors / strictly proportional), gravity √scale
- `playerScaleLinkedEntities`: entities spawned by a player using an item inherit the player's size

### Player Interaction

- `ridingPlayers` / `pickupPlayers`: right-click another player with a Totem of Undying — head = ride on top, legs = pick them up onto your head (torso does nothing; fake players excluded)
- `ridingPlayersStackLimit`: shared player stack size limit for riding and pickup
- `ridingPlayersAutoDismount`: passengers auto-dismount on game mode change
- `ridingPlayersClientInteract`: keep interacting while carrying a passenger (requires client install)
- `peacefulPlayers`: per-player `/pvp` toggles, `@a` as a server-wide switch
- `patPatPlayers`: right-click another real player’s head for hearts, sound and a brief crouch (`true` freely, `sneak` while sneaking); opt out with `/patnod off`
- `whoCalledMe`: notify named players by sound and title, including self-mentions; `mention` limits matching to @names. `whoCalledMeSound` and `whoCalledMeHighlight` control sound and color
- `chatPunishment`: `/chatpunish` chat punishment — eight modes (mute/tape/cat/idiot/censor/villager/stutter/reverse, one per player, optional duration), persisted by UUID on real time; only the public chat display is rewritten, commands and private messages unaffected
- `clickThrough`: right-click wall signs/item frames/paintings to open containers mounted directly behind them (sneak keeps vanilla interaction)

### Survival Features

- `sleepingDuringTheDay`: sleep during daytime, wake to night
- `textAnimation`: `/text @a|player <message>` plays MiSide-style subtitles on vanilla clients; the first 12 recipients get entity subtitles and the rest get an actionbar typewriter
- `countdown`: `/timer down 60s` counts down, `/timer up` counts up, sharing pause/resume/stop controls with four display positions and three effect tiers; legacy /countdown syntax kept for compatibility, off by default
- `fakeGames`: 16 `/fg` mini games (grass is lava, red light green light, tag, hot potato, shooting, elytra, snake and more), pure server-side virtual judgement; losing is only a virtual totem elimination with no world or inventory changes; create/adjust/start permissions are separate with optional admin online takeover, the lobby and start share one validation set, and the result panel can start another session; only the host or an admin can set `/fg goal` inside the game area
- `magicBrush`: `/magicbrush on|off|pen|color|width|depth|smooth|undo|redo|clear` draws 3D strokes that rest on the first colliding block surface, cross brick gaps on one plane and auto-resume when leaving the wall; a non-empty offhand item (otherwise the main hand) decides the look (dyes set color, blocks become that block, items leave streaks); walk and look around freely; F starts/stops a stroke; sneak+F/scroll tunes parameters while the pen is up; admins clear per player/dimension/globally via `admin clear`; strokes persist; collinear fixed segments merge in the display layer; display cache capped at 4096 and recycled by distance
- `playerHat`: `/hat` or main-hand air use swaps whole hat stacks; the shortcut excludes tools, usable items and a nonempty offhand, and is blocked while the head holds a helmet, turtle shell or totem of undying (`/hat` unaffected); head-slot totems retain death protection
- `playerHeadSkin`: real and fake players wear a player head to use its full skin; removing it restores the original skin, server-side
- `betterSnowball`: snowballs deal knockback and damage to players
- `invisibleInTallGrass`: auto-invisibility when head is inside tall grass
- `moreEndCrystalTypes`: allows placing end crystals on crying obsidian (`invulnerable` places an invulnerable one)

### Server Management

- `serverTransfer`: `/tpto` completes addresses, display names, aliases and pinyin prefixes, and clicking a display name transfers you as yourself; `/tptoset` is address-keyed, with `display` for the display name and `alias`/`unalias` for multiple aliases; the target server needs `accepts-transfers=true`

## Credits

- **BlueMap fix** — referenced from [fabric-carpet PR #2142](https://github.com/gnembon/fabric-carpet/pull/2142)
- **XaeroLib fix** — thanks to [Wzp-2008](https://github.com/Wzp-2008) for the patch provided in [LuckPerms #4232](https://github.com/LuckPerms/LuckPerms/issues/4232)
- **Fake Player Name Suggestions (fakePlayerNameSuggestions)** — ported from [Ivan-Carpet-Addition](https://github.com/Ivan-1F/Ivan-Carpet-Addition)
- **Daydreaming (sleepingDuringTheDay)** — referenced from [plusls-carpet-addition](https://github.com/Nyan-Work/plusls-carpet-addition) (PCA)
- **Unicode Argument Support (unicodeArgumentsSupport)** — ported from [YetAnotherCarpetAddition](https://github.com/hotpad100c/yetanothercarpetaddition) (YACA)
- Thanks to [Liuyue_awa](https://github.com/liuyuexiaoyu1) and [Carpet-Igny-Addition](https://github.com/liuyuexiaoyu1/Carpet-Igny-Addition)
- **Cross-server pinyin completion** — uses [pinyin4j](https://github.com/belerweb/pinyin4j) (BSD)
- Built on top of [fabric-carpet](https://github.com/gnembon/fabric-carpet)
