package dev.timca.customenchants.listener;

import dev.timca.customenchants.CustomEnchantsPlugin;
import dev.timca.customenchants.enchant.CustomEnchant;
import dev.timca.customenchants.util.Compat;
import dev.timca.customenchants.util.FoliaDispatch;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Frost Walker for lava, built for obsidian farming: moving near lava freezes
 * a square patch (radius configurable, default 3x3) one block under the feet
 * into obsidian. The obsidian melts back into lava after a configurable delay —
 * but only once no player is mining nearby, so a farmer standing in the patch
 * can work through all of it before it melts. Melting prevents permanently
 * sealing lava lakes or farming obsidian by walking alone.
 */
public class LavaWalkerListener implements Listener {

    private boolean enabled;
    private int radius;
    private int revertSeconds;

    public LavaWalkerListener() {
        reload();
    }

    public void reload() {
        FileConfiguration config = CustomEnchantsPlugin.getInstance().getConfig();
        this.enabled = config.getBoolean("lavawalker.enabled", true);
        this.radius = Math.max(1, Math.min(3, config.getInt("lavawalker.radius", 1)));
        this.revertSeconds = Math.max(1, config.getInt("lavawalker.revert-seconds", 15));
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

        Block ground = to.getBlock().getRelative(BlockFace.DOWN);
        // Only the layer right under the feet freezes, exactly like Frost Walker
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                Block target = ground.getRelative(dx, 0, dz);
                if (target.getType() != Material.LAVA) continue;
                target.setType(Material.OBSIDIAN);
                scheduleRevert(target);
            }
        }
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
        if (block.getType() != Material.OBSIDIAN) return;
        if (isPlayerNear(block)) {
            // A farmer is still working here — postpone the melt until they leave
            scheduleRevert(block);
            return;
        }
        block.setType(Material.LAVA);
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
}
