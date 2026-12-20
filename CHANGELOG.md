# Changelog

Each entry below is the exact text published on the corresponding version page
on Modrinth: https://modrinth.com/plugin/custom_enchants

## What's new in 2.2.1

### Fixed
- **`/cenchant` is back on Paper and Folia 1.20.5–1.21.3.** It was registered through an API that only exists on newer Paper builds, so on those versions the admin command never appeared. It now registers through the lifecycle command API on 1.20.6+ and through the server command map below that, with the `customenchants.admin` permission checked on every core — the command is hidden and refused without it
- **Native enchantment registration now works on Paper and Folia 1.21.0–1.21.5.** On these versions the enchantments used to fail to register natively, starting the server with a "not registered yet" warning for every enchantment
- **Harpoon works on older Folia versions (1.20.4–1.21.4).** Pulling, landing protection and the trident return now run on region schedulers; before, they hit scheduler calls Folia rejects, which broke the pull and could leave the pulled player protected forever
- **Harpoon no longer destroys the trident when the landing point is too far** — it is returned to your inventory and the cooldown is refunded (if you quit within the same second, it drops at the landing spot instead)
- **Harpoon cooldown starts with the throw and survives relogging** — it used to be charged only when the trident landed, so quitting at the right moment skipped it; quitting and rejoining no longer resets the remaining cooldown
- **Lava Walker freezes lava sources only.** Flowing lava is left as it is; before, streams and cascades turned into obsidian too, leaving floating crust behind where the lava had been
- **Lava Walker respects region protection.** Each frozen patch now passes a real block-place check, so region-protection plugins can veto it and build-denied areas stay lava
- **Lava Walker no longer writes to disk on every step.** The saved list of frozen spots is flushed in the background at most once per second instead of a file write per frozen block
- **Lava Walker is honest when disabled and melts reliably.** With the enchantment disabled, existing crust is no longer mine-proof or tracked; melt-back is now scheduled after a restart, after `/cenchant reload` and for worlds loaded later — setting `lavawalker.melts-back` back to `true` and running `/cenchant reload` melts all tracked crust
- **`magnet.enabled: false` now disables Magnet completely** — drops are no longer auto-collected on any tool path (regular breaking, Drill, Excavator, VeinMiner, Lumberjack, Farmer)
- **Insight no longer multiplies experience from killed players** — only mob experience is boosted, as described
- **Lumberjack fells exactly one tree — the whole tree, wherever you cut it.** At the base, halfway up the trunk or on a branch: every log of that one tree falls, down to the last log on the ground. Never a neighbouring trunk — not of another wood, and not one that only touches at a corner. Branches are followed to the end: acacia bends, drooping cherry branches, corner-attached branches of giant jungle and pale oak, the stubs hanging in a dark oak canopy
- **Lumberjack takes exactly the tree's own leaves.** Every leaf falls with the tree it lies nearest to: the felled tree's canopy goes whole, and a tree standing next to it keeps every leaf that is nearer to its own trunk — canopies grown together are split between their trunks, so the neighbour loses no part of its foliage and nothing of the felled tree is left hanging over it. Player-placed leaves are never touched
- **Lumberjack leaves wooden builds alone.** A log structure without a single leaf on its top is not a tree and is not felled, and a structure above `lumberjack.max-tree-size` is left completely alone instead of being cut halfway. New setting `lumberjack.require-leaves` (default on); `lumberjack.leaves-radius` now defaults to 6 — the vanilla decay range — so raise it from 5 in existing configs
- **Lumberjack plants a sapling where the trunk stood.** Every spot where the felled trunk met the ground is replanted from the tree's own drops — also when the tree was cut higher up: the sapling goes to the base, not into the hole you cut
- **Lumberjack fells nether trees too.** Crimson and warped fungi fall in one hit like any tree: the whole stem, including the rare 3×3 giant, and with it the cap of wart blocks and shroomlights. A fungus standing next to the one you cut keeps every block of its cap that is nearer to its own stem, stems you stacked yourself are not a tree, and nothing is replanted — a fungus has no sapling
- **Enchantment data now matches the documented behavior — identically on Paper's native registration and on the Spigot/CraftBukkit datapack:** Magnet covers every mining tool (pickaxe, axe, shovel, hoe, shears) instead of pickaxes only; Smelter no longer combines with Silk Touch; Harpoon no longer combines with Channeling or Riptide
- Smelter no longer turns mined smooth basalt back into basalt — that reverse recipe was never vanilla
- Disabled enchantments can no longer appear as enchanted books in structure loot chests
- Area enchantments no longer award experience for blocks the tool cannot actually harvest (for example a low-tier pickaxe mining diamond ore) — same as vanilla

### Changed
- **Two jars are published now:** the main `CustomEnchants-<version>.jar` for Paper, Purpur and Folia **1.21+** and for Spigot/CraftBukkit, and `CustomEnchants-<version>-legacy.jar` for Paper, Purpur and Folia **1.17–1.20.6**. Same features — the legacy jar simply skips the native registration path those cores cannot use
- **The minimum supported version is now Minecraft 1.17.** The plugin never actually worked on 1.16.5; instead of failing midway it now reports this clearly in the log and disables itself
- On cores below Minecraft 1.21 the plugin no longer installs a world datapack and asks you to restart — datapack-based enchantments only exist since 1.21. Such cores go straight to per-item storage, with a single clear log line instead of a misleading restart prompt
- The plugin jar no longer ships local tooling leftovers — only plugin resources

## What's new in 2.2.0

### New enchantment
- **Lava Walker** (boots, level I) — the Frost Walker analog for lava: moving near lava freezes a 3×3 patch under your feet into obsidian, so you can walk across lava lakes. Tuned for obsidian farming via config
- Frozen crust is **permanent by default** and survives server restarts; it can be mined for obsidian (configurable), or made melt-back/unbreakable via `lavawalker.melts-back` / `lavawalker.unbreakable`

### Added
- **`/cenchant remove <enchantment>`** — strip an enchantment from the item in your hand (works in both registry and legacy modes)
- Disabled enchantments now fully opt out: besides the effect being off, `/cenchant give` and `/cenchant apply` refuse to hand them out
- Every Lava Walker knob is configurable: `radius`, `melts-back`, `revert-seconds`, `unbreakable`, `durability-per-step`, `durability-per-step-amount`

### Fixed
- **Tool durability now follows vanilla rules exactly.** The vanilla damage path already applies Unbreaking internally; the plugin applied it again on top, so tools with Unbreaking III lost durability up to 4× slower than they should when breaking blocks with Drill, Excavator, VeinMiner or Lumberjack. Durability is now charged once, by the game itself
- **Lumberjack no longer fuses neighboring trees.** Tree detection now follows the trunk structure: logs connect orthogonally plus strictly upward diagonals (acacia branches still work), so two trunks standing next to each other fall separately
- **Lumberjack replants** — matching saplings from the tree's own drops are planted back on the ground-level spots after felling (`lumberjack.replant`)
- **VeinMiner no longer drills through deepslate.** Massive fill blocks (DEEPSLATE, CALCITE) were in the default vein materials — the 64-block vein search carved a ~4×4×4 cube per break, skipping ore veins. Removed from the defaults; also remove them from your `veinminer.allowed-materials` config if present
- **Farmer protects growing crops** — breaking a not-yet-mature crop with a Farmer hoe does nothing instead of destroying the plant, so you can click around the field freely. Sneak-break still clears them (`farmer.protect-young-crops`)

## What's new in 2.1.4

### Added
- **Farmer now protects growing crops** — breaking a not-yet-mature crop with a Farmer hoe does nothing instead of destroying the plant, so you can click around the field freely without losing freshly planted crops. Sneak-break still clears them deliberately (toggle: `farmer.protect-young-crops`, default on)

## What's new in 2.1.3

### Fixed
- **Tool durability now follows vanilla rules exactly.** The vanilla damage path already applies Unbreaking internally; the plugin applied it again on top, so tools with Unbreaking III lost durability up to 4× slower than they should when breaking blocks with Drill, Excavator, VeinMiner or Lumberjack. Durability is now charged once, by the game itself
- **Lumberjack no longer fuses neighboring trees.** Tree detection now follows the trunk structure: logs connect orthogonally plus strictly upward diagonals (acacia branches still work), so two trunks standing next to each other fall separately
- **VeinMiner no longer drills through deepslate.** Massive fill blocks (DEEPSLATE, CALCITE) were in the default vein materials, so the 64-block vein search carved a ~4×4×4 cube per break, skipping ore veins. They are removed from the defaults — remove them from your `veinminer.allowed-materials` config if present

### Added
- **Lumberjack replanting** — after felling, matching saplings from the tree's own drops are planted back on the ground-level spots (toggle: `lumberjack.replant`, default on)
- Vanilla leaf durability for Lumberjack — broken leaves now cost durability exactly like manual chopping (toggle: `lumberjack.leaves-durability`, default on; set `false` for the old free-leaves behavior)
- Tree drops now emerge at the stump base instead of scattering across the whole tree

## What's new in 2.1.2

### Fixed
- **Critical:** the plugin no longer fails to enable on servers with a placeholder plugin installed. The placeholder hook is now loaded through a declared dependency (Paper `join-classpath`, Spigot `softdepend`), and even if that ever fails the plugin stays enabled — only the placeholder hook is skipped
- Declared the placeholder dependency in both plugin descriptors so every supported core joins the classpath correctly

## What's new in 2.1.1

### Compatibility
- **Folia support** — full support for Folia's regionized multithreading: entity schedulers, thread-safe state, and the `folia-supported` flag. Tested against Folia 1.21.11
- **Minecraft 26.3 support** — tested against stable Paper 26.3
- **Spigot and CraftBukkit support** — tested on Spigot 1.21.1: the world-datapack installation and enchantment registration work exactly as documented (CraftBukkit ships inside Spigot)
- Smarter platform detection — commands, schedulers, and enchantment storage automatically select the correct path for each server core (native Paper registration, world datapack, or per-item legacy storage)

## What's new in 2.1.0

### New
- **`/cenchant apply <enchantment> [level]`** — apply an enchantment straight to the item in your main hand (no book needed)
- **Placeholder support for placeholder-aware plugins**: `%customenchants_level_<enchantment>%`, `%customenchants_has_<enchantment>%` and `%customenchants_list%` — the levels of the enchantments on the item in your hand
- **Legacy server support (1.16.5–1.20.4)**: on cores without the custom-enchantment registry the levels are stored in each item's persistent data (shown as a lore line). Apply enchantments with `/cenchant apply`. Notes: Magnet requires 1.17+, the Harpoon cooldown fog requires Paper

## What's new in 2.0.0 — the global update

### One jar for every modern server
- Works on **Paper, Purpur, Spigot and forks** from **1.20.5 up to 26.2** (the latest release)
- On Paper the enchantments register natively; on Spigot and forks they install as a world datapack on first launch — restart the server once and they are live
- Same features on every core: no more Paper-only builds

### New enchantments
- **Lumberjack** — chops down a whole tree with one axe hit (leaves are broken along the way and drop saplings/apples via loot tables)
- **Excavator** — digs 3×3 areas with a shovel (level III digs 3 layers deep)
- **Insight** — mobs killed with an Insight sword drop more experience (multiplier per level, configurable)

### Fixes
- Structure loot chests now actually contain enchanted books — the loot config section was never read, so the feature was silently dead
- Harpoon tridents enchanted by players (enchanting table, anvil, books) now get the vanilla cooldown overlay too, not only tridents given via commands
- Every Harpoon trident now receives the cooldown automatically, so the fog works no matter where the trident came from
- Pulled players no longer take fall or wall-smash damage — protection now covers the landing as well
- Blocked Harpoon throws now show the remaining cooldown on the trident immediately (plus a soft sound) instead of failing silently
- Area enchantments (Drill, Excavator, VeinMiner, Lumberjack) now respect region protection: region-protection plugins can veto the extra blocks, and logging plugins see them
- No more free fall-damage immunity after Harpooning a mob — only the pulled player is protected
- Unbreaking now works on extra blocks broken by area enchantments
- Harpoon no longer leaks memory when a trident misses or a player logs out

### Improvements
- Drill and Excavator now only break blocks mineable with their tool (a shovel can no longer break stone)
- Drill and VeinMiner now drop proper experience for mined ores
- Magnet now works on all mining tools (axe, shovel, hoe, shears) and no longer pulls items into armor slots
- Farmer now supports sweet berries (right-click harvest, like vanilla) and cocoa; replanting keeps cocoa facing
- Farmer drops can be collected by Magnet on the same tool
- Drill, Excavator and VeinMiner now share one mining pipeline (consistent drops, XP, smelting and durability)
- Sneaking (Shift) temporarily disables any area enchantment (Drill, Excavator, VeinMiner, Lumberjack)
- Enchantments can appear in structure loot chests (configurable)
- Everything is configurable via `config.yml`, `/cenchant reload` applies changes immediately

## What's new in 1.2.1

### Fixes
- Structure loot chests now actually contain enchanted books — the loot config section was never read, so the feature was silently dead
- Harpoon tridents enchanted by players (enchanting table, anvil, books) now get the vanilla cooldown overlay too, not only tridents given via commands
- Area enchantments (Drill, Excavator, VeinMiner, Lumberjack) now respect region protection: region-protection plugins can veto the extra blocks, and logging plugins see them
- No more free fall-damage immunity after Harpooning a mob — only the pulled player is protected
- Unbreaking now works on extra blocks broken by area enchantments
- Harpoon no longer leaks memory when a trident misses or a player logs out

### Improvements
- Farmer now supports sweet berries and cocoa; replanting keeps cocoa facing
- Farmer drops can be collected by Magnet on the same tool
- Drill, Excavator and VeinMiner now share one mining pipeline (consistent drops, XP, smelting and durability)

## What's new in 1.2.0

### New enchantments
- **Lumberjack** — chops down a whole tree with one axe hit (leaves are broken along the way and drop saplings/apples via loot tables)
- **Excavator** — digs 3×3 areas with a shovel (level III digs 3 layers deep)
- **Insight** — mobs killed with an Insight sword drop more experience (multiplier per level, configurable)

### Improvements
- Harpoon cooldown now shows as the vanilla cooldown overlay **only on the enchanted trident** — regular tridents are no longer affected and stay throwable
- Drill and Excavator now only break blocks mineable with their tool (a shovel can no longer break stone)
- Drill and VeinMiner now drop proper experience for mined ores
- Magnet now works on all mining tools (axe, shovel, hoe, shears)
- Sneaking (Shift) temporarily disables any area enchantment (Drill, Excavator, VeinMiner, Lumberjack)

### Config
- New sections: `lumberjack`, `excavator`, `insight`
- Harpoon cooldown per level via `harpoon.cooldown-seconds`

### Bug fixes
- Fixed enchantment tags so all enchants appear in the enchanting table and villager trades
- Fixed dead loot table reference (`mineshaft` → `abandoned_mineshaft`)
- Fixed VeinMiner vein size limit (off-by-one)
- Fixed `/cenchant reload` not reloading every enchantment listener

## What's new in 1.1.0

### New enchantments
- **Smelter** — automatically smelts ores on mining (iron, gold, copper, ancient debris)
- **Farmer** — auto-replants crops when harvesting with a hoe
- **Harpoon** — launches you toward your trident's landing point; pulls entities toward you

### Improvements
- Magnet now works on axe, shovel, and hoe in addition to pickaxe
- Drill now integrates with Magnet and Smelter
- Enchantments can now be found in structure loot chests (configurable chances)

### Config
- All enchantments are fully configurable via `config.yml`
- Loot table entries configurable per structure

## 1.0.0

Initial release: Drill, Magnet, VeinMiner.
