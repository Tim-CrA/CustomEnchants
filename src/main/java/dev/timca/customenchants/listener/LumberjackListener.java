package dev.timca.customenchants.listener;

import dev.timca.customenchants.CustomEnchantsPlugin;
import dev.timca.customenchants.enchant.CustomEnchant;
import dev.timca.customenchants.util.Compat;
import dev.timca.customenchants.util.FoliaDispatch;
import dev.timca.customenchants.util.MiningUtils;
import dev.timca.customenchants.util.TreeDetector;
import dev.timca.customenchants.util.TreeDetector.BlockSource;
import dev.timca.customenchants.util.TreeDetector.Pos;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tree feller: the whole tree the broken log belongs to (see {@link TreeDetector}),
 * wherever on it the cut landed — down to the last log on the ground — and never
 * a neighbouring tree. The leaves go with the tree they lie nearest to, so
 * grown-together canopies are split between their trunks, matching saplings are
 * replanted where the trunk met the ground, and durability is charged exactly
 * like vanilla manual chopping (logs and leaves alike).
 */
public class LumberjackListener implements Listener {

    private static final Set<Material> SOIL = buildSoil();
    private static final Map<Material, Material> SAPLINGS = buildSaplings();

    private boolean enabled;
    private boolean sneakBypass;
    private boolean breakLeaves;
    private boolean replant;
    private boolean leavesDurability;
    private boolean requireLeaves;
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
        this.requireLeaves = config.getBoolean("lumberjack.require-leaves", true);
        this.leavesRadius = config.getInt("lumberjack.leaves-radius", TreeDetector.LEAF_RANGE);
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
        World world = origin.getWorld();
        Material trunk = origin.getType();
        BlockSource source = source(world);
        List<Pos> logs = TreeDetector.findTree(source, origin.getX(), origin.getY(), origin.getZ(),
                maxTreeSize, requireLeaves);
        if (logs == null) return; // a lone log or a wooden build: vanilla breaks just this block

        boolean hasMagnet = MiningUtils.hasMagnet(item);

        List<Pos> cut = new ArrayList<>(logs.size());
        List<ItemStack> drops = new ArrayList<>();
        List<Block> stumpSpots = new ArrayList<>();
        List<Material> stumpTypes = new ArrayList<>();
        int logsBroken = 0;

        for (Pos pos : logs) {
            Block b = world.getBlockAt(pos.x(), pos.y(), pos.z());
            // The origin is broken by the regular event after this handler
            if (b.equals(origin)) continue;
            // A protected log stays where it is — its leaves stay with it
            if (!MiningUtils.canBreakExtra(b, player)) continue;
            // Remember ground-level positions for replanting before they become air
            if (replant && SOIL.contains(b.getRelative(BlockFace.DOWN).getType())) {
                stumpSpots.add(b);
                stumpTypes.add(b.getType());
            }
            drops.addAll(b.getDrops(item));
            b.setType(Material.AIR);
            cut.add(pos);
            logsBroken++;
        }
        cut.add(new Pos(origin.getX(), origin.getY(), origin.getZ()));

        int leavesBroken = 0;
        // The crown of the tree: leaves, or the wart cap of a nether fungus
        for (Pos pos : TreeDetector.felledLeaves(source, cut, trunk, breakLeaves ? leavesRadius : 0)) {
            Block b = world.getBlockAt(pos.x(), pos.y(), pos.z());
            if (b.getType().isAir()) continue;
            if (!MiningUtils.canBreakExtra(b, player)) continue;
            // Leaves don't drop themselves without shears, but their loot table
            // yields saplings and apples
            drops.addAll(b.getDrops(item));
            b.setType(Material.AIR);
            leavesBroken++;
        }

        if (replant) plantSaplings(stumpSpots, stumpTypes, drops);

        // The origin is skipped by the in-loop replant (vanilla breaks it after
        // the event). It only carries a sapling when it is the foot of the trunk:
        // cut higher up, the logs below are gone by now and the sapling belongs to
        // the real base, which the loop above has already planted. Reserve one
        // before the drops are handed out, plant it next tick.
        Material originSapling = null;
        Material originMatch = SAPLINGS.get(trunk);
        if (replant && originMatch != null && SOIL.contains(origin.getRelative(BlockFace.DOWN).getType())
                && takeFromDrops(drops, originMatch)) {
            originSapling = originMatch;
        }

        // Vanilla-style accounting: every broken block with hardness > 0 costs
        // 1 durability, leaves included (toggleable for the old behavior).
        int cost = logsBroken + (leavesDurability ? leavesBroken : 0);
        if (cost > 0) MiningUtils.damageTool(item, cost, player);

        // The tree "falls to the base": drops emerge at the broken stump
        if (!drops.isEmpty() && (logsBroken > 0 || leavesBroken > 0)) {
            for (ItemStack d : drops) {
                if (hasMagnet) MiningUtils.addToInventory(player, d);
                else world.dropItemNaturally(origin.getLocation().add(0.5, 0.5, 0.5), d);
            }
        }

        if (originSapling != null) scheduleOriginReplant(origin, originSapling);
    }

    /**
     * Block reads for the detector. Anything outside the world or beyond this
     * thread's reach (region-threaded cores) reads as air, so a tree is simply
     * never followed there.
     */
    private static BlockSource source(World world) {
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight();
        return new BlockSource() {
            @Override
            public Material type(int x, int y, int z) {
                if (y < minY || y >= maxY) return Material.AIR;
                try {
                    return world.getBlockAt(x, y, z).getType();
                } catch (Throwable t) {
                    return Material.AIR;
                }
            }

            @Override
            public boolean isPersistentLeaf(int x, int y, int z) {
                try {
                    return world.getBlockAt(x, y, z).getBlockData() instanceof Leaves leaves
                            && leaves.isPersistent();
                } catch (Throwable t) {
                    return true; // unknown means "leave it alone"
                }
            }
        };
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

    /**
     * Plants the reserved sapling on the player-broken stump one tick after the
     * event, once vanilla has cleared the block — thread-correct on Folia via
     * the region scheduler, classic scheduler elsewhere.
     */
    private void scheduleOriginReplant(Block origin, Material sapling) {
        Runnable plant = () -> plantIfEmpty(origin, sapling);
        if (Compat.regionScheduler()) {
            try {
                FoliaDispatch.runAtLocationDelayed(CustomEnchantsPlugin.getInstance(),
                        origin.getLocation(), plant, 1L);
                return;
            } catch (Throwable t) {
                // fall through to the classic scheduler
            }
        }
        Bukkit.getScheduler().runTaskLater(CustomEnchantsPlugin.getInstance(), plant, 1L);
    }

    /** Plants only into still-empty ground with valid soil — nothing is forced. */
    private void plantIfEmpty(Block origin, Material sapling) {
        if (origin.getType() != Material.AIR) return;
        if (!SOIL.contains(origin.getRelative(BlockFace.DOWN).getType())) return;
        origin.setType(sapling);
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
