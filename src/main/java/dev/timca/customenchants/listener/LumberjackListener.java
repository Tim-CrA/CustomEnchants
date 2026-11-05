package dev.timca.customenchants.listener;

import dev.timca.customenchants.CustomEnchantsPlugin;
import dev.timca.customenchants.enchant.CustomEnchant;
import dev.timca.customenchants.util.MiningUtils;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * FallingTree-style feller: the tree is the set of logs connected to the broken
 * one (orthogonal links plus strictly upward diagonals, so acacia branches work
 * while neighboring trunks stay separate). Leaves are cleared around the trunk,
 * matching saplings are replanted on the stump spots, and durability is charged
 * exactly like vanilla manual chopping (logs and leaves alike).
 */
public class LumberjackListener implements Listener {

    private static final Set<Material> SOIL = buildSoil();
    private static final Map<Material, Material> SAPLINGS = buildSaplings();

    private boolean enabled;
    private boolean sneakBypass;
    private boolean breakLeaves;
    private boolean replant;
    private boolean leavesDurability;
    private int leavesRadius;
    private int maxTreeSize;

    public LumberjackListener() {
        reload();
    }

    public void reload() {
        FileConfiguration config = CustomEnchantsPlugin.getInstance().getConfig();
        this.enabled = config.getBoolean("lumberjack.enabled", true);
        this.sneakBypass = config.getBoolean("lumberjack.sneak-bypass", true);
        this.breakLeaves = config.getBoolean("lumberjack.break-leaves", true);
        this.replant = config.getBoolean("lumberjack.replant", true);
        this.leavesDurability = config.getBoolean("lumberjack.leaves-durability", true);
        this.leavesRadius = config.getInt("lumberjack.leaves-radius", 5);
        this.maxTreeSize = config.getInt("lumberjack.max-tree-size", 256);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (!enabled || MiningUtils.isSyntheticBreak()) return;
        Player player = event.getPlayer();
        if (player.getGameMode() != GameMode.SURVIVAL) return;
        if (sneakBypass && player.isSneaking()) return;
        ItemStack item = player.getInventory().getItemInMainHand();
        if (item == null || item.getType().isAir() || !item.getType().name().endsWith("_AXE")) return;
        if (!CustomEnchant.hasEnchant(item, CustomEnchant.LUMBERJACK)) return;

        Block origin = event.getBlock();
        if (!isLog(origin.getType())) return;

        boolean hasMagnet = CustomEnchant.hasEnchant(item, CustomEnchant.MAGNET);

        List<Block> logs = findTree(origin);
        Set<Block> leaves = breakLeaves ? findLeaves(logs) : Set.of();

        List<ItemStack> drops = new ArrayList<>();
        List<Block> stumpSpots = new ArrayList<>();
        List<Material> stumpTypes = new ArrayList<>();
        int logsBroken = 0;
        int leavesBroken = 0;

        for (Block b : logs) {
            if (b.equals(origin)) continue;
            if (!isLog(b.getType())) continue;
            if (!MiningUtils.canBreakExtra(b, player)) continue;
            // Remember ground-level positions for replanting before they become air
            if (replant && SOIL.contains(b.getRelative(BlockFace.DOWN).getType())) {
                stumpSpots.add(b);
                stumpTypes.add(b.getType());
            }
            drops.addAll(b.getDrops(item));
            b.setType(Material.AIR);
            logsBroken++;
        }
        for (Block b : leaves) {
            if (b.getType().isAir()) continue;
            if (!MiningUtils.canBreakExtra(b, player)) continue;
            // Leaves don't drop themselves without shears, but their loot table
            // yields saplings and apples
            drops.addAll(b.getDrops(item));
            b.setType(Material.AIR);
            leavesBroken++;
        }

        if (replant) plantSaplings(stumpSpots, stumpTypes, drops);

        // Vanilla-style accounting: every broken block with hardness > 0 costs
        // 1 durability, leaves included (toggleable for the old behavior).
        int cost = logsBroken + (leavesDurability ? leavesBroken : 0);
        if (cost > 0) MiningUtils.damageTool(item, cost, player);

        // The tree "falls to the base": drops emerge at the broken stump
        if (!drops.isEmpty() && (logsBroken > 0 || leavesBroken > 0)) {
            for (ItemStack d : drops) {
                if (hasMagnet) MiningUtils.addToInventory(player, d);
                else player.getWorld().dropItemNaturally(origin.getLocation().add(0.5, 0.5, 0.5), d);
            }
        }
    }

    private boolean isLog(Material type) {
        String name = type.name();
        return name.endsWith("_LOG") || name.endsWith("_WOOD");
    }

    private boolean isLeaves(Material type) {
        return type.name().endsWith("_LEAVES");
    }

    private List<Block> findTree(Block origin) {
        List<Block> tree = new ArrayList<>();
        Queue<Block> queue = new ArrayDeque<>();
        Set<Block> visited = new HashSet<>();
        queue.add(origin);
        visited.add(origin);

        // +1: the origin is broken by the regular event
        while (!queue.isEmpty() && tree.size() < maxTreeSize + 1) {
            Block current = queue.poll();
            tree.add(current);
            for (int x = -1; x <= 1; x++) {
                for (int y = -1; y <= 1; y++) {
                    for (int z = -1; z <= 1; z++) {
                        if (x == 0 && y == 0 && z == 0) continue;
                        // Corner links count only while going UP: acacia branches
                        // connect diagonally upward, but same-height diagonals
                        // would fuse adjacent trunks into one tree
                        if (x != 0 && z != 0 && y != 1) continue;
                        Block neighbor = current.getRelative(x, y, z);
                        if (visited.contains(neighbor)) continue;
                        if (isLog(neighbor.getType())) {
                            visited.add(neighbor);
                            queue.add(neighbor);
                        }
                    }
                }
            }
        }
        return tree;
    }

    private Set<Block> findLeaves(List<Block> logs) {
        Set<Block> leaves = new HashSet<>();
        // BFS over leaves starting from the logs, but no further than leavesRadius steps from the trunk
        Queue<Block> queue = new ArrayDeque<>(logs);
        Set<Block> visited = new HashSet<>(logs);
        Map<Block, Integer> dist = new HashMap<>();
        for (Block log : logs) dist.put(log, 0);

        while (!queue.isEmpty() && leaves.size() < maxTreeSize * 2) {
            Block current = queue.poll();
            int d = dist.getOrDefault(current, 0);
            if (d >= leavesRadius) continue;
            for (int x = -1; x <= 1; x++) {
                for (int y = -1; y <= 1; y++) {
                    for (int z = -1; z <= 1; z++) {
                        if (x == 0 && y == 0 && z == 0) continue;
                        Block neighbor = current.getRelative(x, y, z);
                        if (visited.contains(neighbor)) continue;
                        if (!isLeaves(neighbor.getType())) continue;
                        visited.add(neighbor);
                        dist.put(neighbor, d + 1);
                        leaves.add(neighbor);
                        queue.add(neighbor);
                    }
                }
            }
        }
        return leaves;
    }

    private void plantSaplings(List<Block> spots, List<Material> types, List<ItemStack> drops) {
        for (int i = 0; i < spots.size(); i++) {
            Block spot = spots.get(i);
            if (spot.getType() != Material.AIR) continue;
            Material sapling = SAPLINGS.get(types.get(i));
            if (sapling == null) continue;
            if (!takeFromDrops(drops, sapling)) continue;
            spot.setType(sapling);
        }
    }

    private boolean takeFromDrops(List<ItemStack> drops, Material material) {
        for (ItemStack d : drops) {
            if (d.getType() == material && d.getAmount() > 0) {
                d.setAmount(d.getAmount() - 1);
                if (d.getAmount() == 0) drops.remove(d);
                return true;
            }
        }
        return false;
    }

    private static Set<Material> buildSoil() {
        return buildMaterials("DIRT", "GRASS_BLOCK", "PODZOL", "COARSE_DIRT",
                "ROOTED_DIRT", "MYCELIUM", "MOSS_BLOCK", "MUD");
    }

    private static Map<Material, Material> buildSaplings() {
        Map<Material, Material> map = new HashMap<>();
        put(map, "OAK", "OAK");
        put(map, "SPRUCE", "SPRUCE");
        put(map, "BIRCH", "BIRCH");
        put(map, "JUNGLE", "JUNGLE");
        put(map, "ACACIA", "ACACIA");
        put(map, "DARK_OAK", "DARK_OAK");
        put(map, "CHERRY", "CHERRY");
        put(map, "PALE_OAK", "PALE_OAK");
        // Mangrove propagule instead of a sapling
        Material mangroveLog = Material.matchMaterial("MANGROVE_LOG");
        Material propagule = Material.matchMaterial("MANGROVE_PROPAGULE");
        if (mangroveLog != null && propagule != null) map.put(mangroveLog, propagule);
        return map;
    }

    private static void put(Map<Material, Material> map, String kind, String saplingKind) {
        for (String suffix : new String[]{"_LOG", "_WOOD"}) {
            Material log = Material.matchMaterial(kind + suffix);
            Material sapling = Material.matchMaterial(saplingKind + "_SAPLING");
            if (log != null && sapling != null) map.put(log, sapling);
        }
    }

    private static Set<Material> buildMaterials(String... names) {
        Set<Material> set = new HashSet<>();
        for (String name : names) {
            Material m = Material.matchMaterial(name);
            if (m != null) set.add(m);
        }
        return set;
    }
}
