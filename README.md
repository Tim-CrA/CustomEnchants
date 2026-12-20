# Custom Enchants

Custom Enchants is a Minecraft plugin that adds new enchantments beyond what vanilla Minecraft offers. Each enchantment is natively integrated — it works just like a built-in one, available through enchanting tables, anvils, and enchanted books.

The plugin is actively developed. New enchantments are added with each update.

## Compatibility

- Works on **Paper, Purpur, Spigot, CraftBukkit, Folia and forks** from **1.17** up to the latest release (26.3)
- Two jars are published: the main `CustomEnchants-<version>.jar` for **Paper, Purpur and Folia 1.21+** and for **Spigot/CraftBukkit**; the `CustomEnchants-<version>-legacy.jar` for **Paper, Purpur and Folia 1.17–1.20.6** (same features, without the native registration path)
- On Paper-family cores **1.21+** the enchantments register natively; on Spigot and CraftBukkit **1.21+** they install as a world datapack on first launch — restart the server once and they are live
- On cores below **1.21** the enchantments are stored per-item instead of the registry: apply them with `/cenchant apply` (no enchanting table), shown as a lore line. The Harpoon cooldown overlay needs Paper 1.21.5+; elsewhere the cooldown still works without it
- **Folia** is fully supported — regionized multithreading is handled automatically
- Requires Java 21+ on modern cores (Minecraft 1.20.5+ already needs it); legacy cores (1.17–1.20.4) need Java 17+

## Features

- New enchantments that feel native to the game
- Works with enchanting tables, anvils, and books
- Configurable via `config.yml`
- Admin command for giving enchanted items
- Enchantments can appear in structure loot chests (configurable)
- Sneak (Shift) to temporarily disable any area enchantment and break a single block
- Regularly updated with new enchantments

## Enchantments

| Enchantment | Applies to | Max level | Description |
|-------------|------------|-----------|-------------|
| Drill | Pickaxe | III | Mines a 3×3 area (level III digs 3 layers deep) |
| Magnet | Pickaxe, Axe, Shovel, Hoe, Shears | I | Automatically collects drops into your inventory |
| Smelter | Pickaxe | I | Automatically smelts ores on mining (custom recipes supported) |
| Farmer | Hoe | I | Auto-replants crops on harvest (from the seeds the harvest drops) |
| Harpoon | Trident | III | Launches you toward the landing point, or pulls the hit entity to you; cooldown shows only on the enchanted trident |
| VeinMiner | Pickaxe | I | Mines an entire ore vein in one hit |
| Lumberjack | Axe | I | Fells the whole tree in one hit, wherever you cut it — overworld trees and nether fungi alike; neighbouring trees and wooden builds stay intact; the leaves fall with it, dropping saplings and apples |
| Excavator | Shovel | III | Digs a 3×3 area (level III digs 3 layers deep) |
| Insight | Sword | II | Mobs killed with this sword drop more experience |
| Lava Walker | Boots | I | The Frost Walker analog for lava: freezes lava sources under your feet into a 3×3 obsidian patch (flowing lava is left alone; region-protection plugins can veto it); built for obsidian farming, fully configurable |

## Commands

- `/cenchant give <enchantment> [level]` — give an enchanted book
- `/cenchant apply <enchantment> [level]` — apply an enchantment straight to the item in your hand
- `/cenchant remove <enchantment>` — strip an enchantment from the item in your hand
- `/cenchant list` — list all available enchantments
- `/cenchant reload` — reload the config

> Permission: `customenchants.admin` (default: op)

## Installation

1. Pick the jar for your core (see Compatibility): the main jar for Paper/Purpur/Folia 1.21+ and Spigot/CraftBukkit, the `-legacy` jar for Paper/Purpur/Folia 1.17–1.20.6
2. Drop the `.jar` into your `plugins/` folder
3. Restart the server
4. On Spigot and CraftBukkit 1.21+, restart once more after the first launch (the enchantments install as a world datapack)
5. All enchantments are available immediately

## Requirements

- Paper, Purpur, Spigot, CraftBukkit, Folia or any fork — **1.17+**
- Modern cores (1.20.5+): Java 21+ · legacy cores (1.17–1.20.4): Java 17+
