package dev.timca.customenchants.listener;

import dev.timca.customenchants.CustomEnchantsPlugin;
import dev.timca.customenchants.enchant.CustomEnchant;
import dev.timca.customenchants.util.Compat;
import dev.timca.customenchants.util.FoliaDispatch;
import dev.timca.customenchants.util.MiningUtils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Frost Walker for lava: moving near lava freezes a square patch (radius
 * configurable, default 3x3) one block under the feet into obsidian.
 *
 * Everything is config-driven (lavawalker section):
 * - melts-back: false (default) keeps the crust permanently; true melts it
 *   back into lava after revert-seconds (Frost Walker style)
 * - unbreakable: true (default) makes the crust mine-proof, so the lava
 *   source is never consumed; false lets players mine it for obsidian
 * - durability-per-step drains boots for each new column walked
 *
 * The set of frozen spots is persisted so permanent crust survives restarts.
 */
public class LavaWalkerListener implements Listener {

    private static final Map<String, Boolean> FROZEN = new ConcurrentHashMap<>();

    private final File spotsFile;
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
                target.setType(Material.OBSIDIAN);
                FROZEN.put(key(target), Boolean.TRUE);
                if (meltsBack) scheduleRevert(target);
                saveSpots();
            }
        }
    }

    /**
     * The frozen crust can be made mine-proof — breaking the spot would delete
     * the lava source beneath it. With unbreakable: false players may mine it
     * for obsidian, and the spot simply leaves the tracked set.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreakFrozen(BlockBreakEvent event) {
        Block b = event.getBlock();
        if (b.getType() != Material.OBSIDIAN || !FROZEN.containsKey(key(b))) return;
        if (unbreakable) {
            event.setCancelled(true);
            return;
        }
        FROZEN.remove(key(b));
        saveSpots();
    }

    private void scheduleRevert(Block block) {
        long delayTicks = revertSeconds * 20L;
        Runnable revert = () -> revertToLava(block);
        if (Compat.regionScheduler()) {
            try {
                FoliaDispatch.runAtLocationDelayed(CustomEnchantsPlugin.getInstance(),
                        block.getLocation(), revert, delayTicks);
                return;
            } catch (Throwable t) {
                // fall through to the classic scheduler
            }
        }
        Bukkit.getScheduler().runTaskLater(CustomEnchantsPlugin.getInstance(), revert, delayTicks);
    }

    private void revertToLava(Block block) {
        if (FROZEN.remove(key(block)) == null) return;
        if (block.getType() != Material.OBSIDIAN) return;
        if (isPlayerNear(block)) {
            // Someone is still walking here — postpone the melt until they leave
            FROZEN.put(key(block), Boolean.TRUE);
            scheduleRevert(block);
            return;
        }
        block.setType(Material.LAVA);
        saveSpots();
    }

    private boolean isPlayerNear(Block block) {
        Block above = block.getRelative(BlockFace.UP);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.getWorld().equals(block.getWorld())) continue;
            Location l = p.getLocation();
            if (Math.abs(l.getBlockX() - above.getX()) > radius + 1) continue;
            if (Math.abs(l.getBlockZ() - above.getZ()) > radius + 1) continue;
            if (Math.abs(l.getBlockY() - above.getY()) > 2) continue;
            return true;
        }
        return false;
    }

    /** Persists the frozen-spot set so permanent crust survives restarts. */
    private void saveSpots() {
        YamlConfiguration yml = new YamlConfiguration();
        int i = 0;
        for (String key : FROZEN.keySet()) {
            yml.set("spots." + i, key);
            i++;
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
            if (meltsBack) {
                String[] parts = spot.split(";");
                try {
                    org.bukkit.World world = Bukkit.getWorld(UUID.fromString(parts[0]));
                    if (world != null) {
                        Block b = world.getBlockAt(Integer.parseInt(parts[1]),
                                Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
                        scheduleRevert(b);
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
    }
}
