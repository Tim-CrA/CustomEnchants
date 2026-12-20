package dev.timca.customenchants.listener;

import dev.timca.customenchants.CustomEnchantsPlugin;
import dev.timca.customenchants.enchant.CustomEnchant;
import dev.timca.customenchants.util.Compat;
import dev.timca.customenchants.util.FoliaDispatch;
import dev.timca.customenchants.util.MiningUtils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Levelled;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Frost Walker for lava: moving near lava freezes a square patch (radius
 * configurable, default 3x3) one block under the feet into obsidian. Only
 * lava source blocks freeze — flowing lava is never touched.
 *
 * Everything is config-driven (lavawalker section):
 * - melts-back: false (default) keeps the crust permanently; true melts it
 *   back into lava after revert-seconds (Frost Walker style); setting it
 *   back to true and running /cenchant reload melts all tracked crust
 * - unbreakable: false (default) lets players mine the crust for obsidian;
 *   true makes the crust mine-proof, so the lava source is never consumed
 * - durability-per-step drains boots for each new column walked
 *
 * The set of frozen spots is persisted so permanent crust survives restarts.
 * Saving is deferred: the modifying thread only snapshots the keys, and a
 * single background writer (global scheduler on region-threaded cores, an
 * async Bukkit task elsewhere) flushes them at most once per second.
 */
public class LavaWalkerListener implements Listener {

    private static final Map<String, Boolean> FROZEN = new ConcurrentHashMap<>();

    // Spots with a melt already queued; the constructor, /cenchant reload,
    // WorldLoadEvent and postpone loops may race for the same spots, and
    // nothing should ever be planned twice.
    private static final Set<String> MELT_SCHEDULED = ConcurrentHashMap.newKeySet();

    /** Background saves run with this spacing — at most once per second. */
    private static final long SAVE_DELAY_TICKS = 20L;

    private final File spotsFile;
    private final AtomicBoolean saveQueued = new AtomicBoolean(false);
    private final Object saveLock = new Object();
    private volatile List<String> dirtySnapshot;
    private boolean enabled;
    private int radius;
    private int revertSeconds;
    private boolean meltsBack;
    private boolean unbreakable;
    private boolean stepDurability;
    private int stepDurabilityAmount;

    public LavaWalkerListener() {
        this.spotsFile = new File(CustomEnchantsPlugin.getInstance().getDataFolder(), "frozen_spots.yml");
        reload();
        loadSpots();
        // reload() above ran before the spots were read, so the constructor
        // schedules melts itself; worlds loaded later come via WorldLoadEvent
        schedulePendingMelts();
    }

    public void reload() {
        FileConfiguration config = CustomEnchantsPlugin.getInstance().getConfig();
        this.enabled = config.getBoolean("lavawalker.enabled", true);
        this.radius = Math.max(1, Math.min(3, config.getInt("lavawalker.radius", 1)));
        this.meltsBack = config.getBoolean("lavawalker.melts-back", false);
        this.revertSeconds = Math.max(1, config.getInt("lavawalker.revert-seconds", 15));
        this.unbreakable = config.getBoolean("lavawalker.unbreakable", false);
        this.stepDurability = config.getBoolean("lavawalker.durability-per-step", true);
        this.stepDurabilityAmount = Math.max(1, config.getInt("lavawalker.durability-per-step-amount", 1));
        if (meltsBack) schedulePendingMelts();
    }

    /**
     * Synchronous flush of a pending deferred save; must be called from
     * onDisable, when the background writer can no longer be relied upon.
     * Also drops the melt-planning marks — queued tasks die with the plugin.
     */
    public void shutdown() {
        List<String> snapshot;
        synchronized (saveLock) {
            snapshot = dirtySnapshot;
            dirtySnapshot = null;
            saveQueued.set(false);
            MELT_SCHEDULED.clear();
            if (snapshot != null) writeSpots(snapshot);
        }
    }

    private static String key(Block b) {
        return b.getWorld().getUID() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!enabled) return;
        Player player = event.getPlayer();
        if (!player.isOnGround()) return;
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) return;
        if (from.getBlockX() == to.getBlockX() && from.getBlockZ() == to.getBlockZ()
                && from.getBlockY() == to.getBlockY()) return;

        ItemStack boots = player.getEquipment() == null ? null : player.getEquipment().getBoots();
        if (boots == null || boots.getType().isAir()) return;
        if (CustomEnchant.getLevel(boots, CustomEnchant.LAVAWALKER) < 1) return;

        Block below = to.getBlock().getRelative(BlockFace.DOWN);

        // Walking across the frozen crust drains boot durability per new column
        if (stepDurability && below.getType() == Material.OBSIDIAN && FROZEN.containsKey(key(below))) {
            short before = boots.getDurability();
            MiningUtils.damageTool(boots, stepDurabilityAmount, player);
            if (boots.getAmount() == 0) {
                player.getInventory().setBoots(null);
            } else if (boots.getDurability() != before) {
                player.getInventory().setBoots(boots);
            }
        }

        // Only the layer right under the feet freezes, exactly like Frost Walker
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                Block target = below.getRelative(dx, 0, dz);
                if (target.getType() != Material.LAVA) continue;
                // Only lava source blocks freeze (level 0); flowing lava is
                // left alone — freezing a stream would just litter obsidian
                if (!(target.getBlockData() instanceof Levelled lava) || lava.getLevel() != 0) continue;
                if (!ownedByCurrentRegion(target)) continue;
                // Protection plugins veto through a real BlockPlaceEvent: the
                // player places obsidian from the boots (hand = FEET). Honor
                // both the cancellation and the canBuild flag like a real
                // placement would.
                BlockPlaceEvent place = new BlockPlaceEvent(target, target.getState(),
                        below, boots, player, true, EquipmentSlot.FEET);
                Bukkit.getPluginManager().callEvent(place);
                if (place.isCancelled() || !place.canBuild()) continue;
                target.setType(Material.OBSIDIAN);
                FROZEN.put(key(target), Boolean.TRUE);
                if (meltsBack) scheduleRevert(target);
                requestSave();
            }
        }
    }

    /**
     * Worlds loaded after the plugin get their tracked melts scheduled here;
     * worlds already up at startup are covered by the constructor.
     */
    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        if (!meltsBack) return;
        scheduleMeltsForWorld(event.getWorld());
    }

    /**
     * The frozen crust can be made mine-proof — breaking the spot would delete
     * the lava source beneath it. With unbreakable: false players may mine it
     * for obsidian, and the spot simply leaves the tracked set. With the
     * enchantment disabled nothing is protected and nothing is tracked.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreakFrozen(BlockBreakEvent event) {
        if (!enabled) return;
        Block b = event.getBlock();
        if (b.getType() != Material.OBSIDIAN || !FROZEN.containsKey(key(b))) return;
        if (unbreakable) {
            event.setCancelled(true);
            return;
        }
        FROZEN.remove(key(b));
        requestSave();
    }

    private void scheduleRevert(Block block) {
        String spot = key(block);
        if (!MELT_SCHEDULED.add(spot)) return; // already queued — never plan twice
        long delayTicks = revertSeconds * 20L;
        Runnable revert = () -> {
            // free the mark first so a postponed melt can queue itself again
            MELT_SCHEDULED.remove(spot);
            revertToLava(block);
        };
        if (Compat.regionScheduler()) {
            try {
                FoliaDispatch.runAtLocationDelayed(CustomEnchantsPlugin.getInstance(),
                        block.getLocation(), revert, delayTicks);
                return;
            } catch (Throwable t) {
                MELT_SCHEDULED.remove(spot); // fall through to the classic scheduler
            }
        }
        Bukkit.getScheduler().runTaskLater(CustomEnchantsPlugin.getInstance(), revert, delayTicks);
    }

    private void revertToLava(Block block) {
        if (FROZEN.remove(key(block)) == null) return;
        if (block.getType() != Material.OBSIDIAN) return;
        if (!ownedByCurrentRegion(block)) {
            // leave the write to the region thread that owns the block
            FROZEN.put(key(block), Boolean.TRUE);
            scheduleRevert(block);
            return;
        }
        if (isPlayerNear(block)) {
            // Someone is still walking here — postpone the melt until they leave
            FROZEN.put(key(block), Boolean.TRUE);
            scheduleRevert(block);
            return;
        }
        block.setType(Material.LAVA);
        requestSave();
    }

    private boolean isPlayerNear(Block block) {
        Block above = block.getRelative(BlockFace.UP);
        for (Player p : Bukkit.getOnlinePlayers()) {
            // On region-threaded cores read only positions this thread owns
            if (Compat.regionScheduler() && !ownsPlayer(p)) continue;
            if (!p.getWorld().equals(block.getWorld())) continue;
            Location l = p.getLocation();
            if (Math.abs(l.getBlockX() - above.getX()) > radius + 1) continue;
            if (Math.abs(l.getBlockZ() - above.getZ()) > radius + 1) continue;
            if (Math.abs(l.getBlockY() - above.getY()) > 2) continue;
            return true;
        }
        return false;
    }

    /**
     * Region-threaded cores may only write blocks owned by the calling
     * region; patches crossing a region border are simply skipped.
     */
    private boolean ownedByCurrentRegion(Block block) {
        if (!Compat.regionScheduler()) return true;
        try {
            return FoliaDispatch.isOwnedByCurrentRegion(block);
        } catch (Throwable t) {
            return false; // never write a block from a foreign region thread
        }
    }

    /** Region-ownership probe for players; any failure degrades to "foreign". */
    private boolean ownsPlayer(Player p) {
        try {
            return FoliaDispatch.isOwnedByCurrentRegion(p);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Marks the spot set dirty; the calling (game or region) thread only
     * snapshots the keys, and a single background writer flushes them.
     */
    private void requestSave() {
        dirtySnapshot = new ArrayList<>(FROZEN.keySet());
        queueSave();
    }

    private void queueSave() {
        if (!saveQueued.compareAndSet(false, true)) return; // a writer is queued already
        Runnable save = this::backgroundSave;
        if (Compat.regionScheduler()) {
            try {
                // global scheduler: off the game and the region threads
                FoliaDispatch.runGlobalDelayed(CustomEnchantsPlugin.getInstance(), save, SAVE_DELAY_TICKS);
                return;
            } catch (Throwable t) {
                // fall through to the classic scheduler
            }
        }
        Bukkit.getScheduler().runTaskLaterAsynchronously(
                CustomEnchantsPlugin.getInstance(), save, SAVE_DELAY_TICKS);
    }

    /**
     * Sole writer for frozen_spots.yml, never on a game or region thread.
     * Snapshot read + write are serialized with shutdown, so whichever flush
     * runs last also holds the latest keys.
     */
    private void backgroundSave() {
        List<String> snapshot;
        synchronized (saveLock) {
            snapshot = dirtySnapshot;
            dirtySnapshot = null;
            saveQueued.set(false);
            if (snapshot != null) writeSpots(snapshot);
        }
        // changes that arrived during the write keep the throttle chain going
        if (dirtySnapshot != null) queueSave();
    }

    /** Serializes a key snapshot into frozen_spots.yml (spots.<i> entries). */
    private void writeSpots(List<String> snapshot) {
        YamlConfiguration yml = new YamlConfiguration();
        for (int i = 0; i < snapshot.size(); i++) {
            yml.set("spots." + i, snapshot.get(i));
        }
        try {
            yml.save(spotsFile);
        } catch (IOException e) {
            CustomEnchantsPlugin.getInstance().getLogger()
                    .warning("Could not save frozen spots: " + e.getMessage());
        }
    }

    private void loadSpots() {
        if (!spotsFile.isFile()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(spotsFile);
        ConfigurationSection section = yml.getConfigurationSection("spots");
        if (section == null) return;
        for (String key : section.getKeys(false)) {
            String spot = section.getString(key);
            if (spot == null || !spot.contains(";")) continue;
            FROZEN.put(spot, Boolean.TRUE);
        }
    }

    /** Queues melts for tracked spots in already loaded worlds (melts-back: true). */
    private void schedulePendingMelts() {
        if (!meltsBack) return;
        for (String spot : FROZEN.keySet()) {
            String[] parts = spot.split(";");
            try {
                World world = Bukkit.getWorld(UUID.fromString(parts[0]));
                if (world == null) continue; // worlds loaded later come via WorldLoadEvent
                Block b = world.getBlockAt(Integer.parseInt(parts[1]),
                        Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
                scheduleRevert(b);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    /** Queues melts for the tracked spots of a single (just loaded) world. */
    private void scheduleMeltsForWorld(World world) {
        String prefix = world.getUID() + ";";
        for (String spot : FROZEN.keySet()) {
            if (!spot.startsWith(prefix)) continue;
            String[] parts = spot.split(";");
            try {
                Block b = world.getBlockAt(Integer.parseInt(parts[1]),
                        Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
                scheduleRevert(b);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }
}
