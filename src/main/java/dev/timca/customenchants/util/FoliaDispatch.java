package dev.timca.customenchants.util;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

import java.util.function.BooleanSupplier;

/**
 * Paper-only scheduler dispatch. Referenced exclusively after
 * Compat#regionScheduler() or Compat#cooldownKeyApi() (both true on Paper-family
 * cores only), so on Spigot this class never loads and its Paper scheduler
 * types are harmless.
 */
public final class FoliaDispatch {

    private FoliaDispatch() {
    }

    /** Global fixed-rate tick; the task re-dispatches per player itself if needed. */
    public static void runGlobalFixedRate(Plugin plugin, Runnable task, long initialDelayTicks, long periodTicks) {
        Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin,
                t -> task.run(), initialDelayTicks, periodTicks);
    }

    /** Delayed task on the global region scheduler — off all region threads (Folia). */
    public static void runGlobalDelayed(Plugin plugin, Runnable task, long delayTicks) {
        Bukkit.getGlobalRegionScheduler().runDelayed(plugin, t -> task.run(), delayTicks);
    }

    /** Delayed task bound to an entity (player) — safe on Folia region threads. */
    public static void runAtEntityLater(Plugin plugin, Entity entity, Runnable task, long delayTicks) {
        entity.getScheduler().execute(plugin, task, null, delayTicks);
    }

    /** Delayed task bound to the region owning a block position — thread-correct on Folia. */
    public static void runAtLocationDelayed(Plugin plugin, Location location, Runnable task, long delayTicks) {
        Bukkit.getRegionScheduler().runDelayed(plugin, location, t -> task.run(), delayTicks);
    }

    /**
     * Fixed-rate task bound to an entity; the task returns false to stop itself.
     * The returned Runnable cancels nothing — cancellation happens via the
     * scheduler task handle inside this method.
     */
    public static void runAtEntityFixedRate(Plugin plugin, Entity entity, BooleanSupplier task,
                                            long initialDelayTicks, long periodTicks) {
        entity.getScheduler().runAtFixedRate(plugin,
                t -> { if (!task.getAsBoolean()) t.cancel(); }, null, initialDelayTicks, periodTicks);
    }

    /** True when the calling thread owns the region tick covering this block (Folia). */
    public static boolean isOwnedByCurrentRegion(Block block) {
        return Bukkit.isOwnedByCurrentRegion(block);
    }

    /** True when the calling thread owns the region tick owning this entity (Folia). */
    public static boolean isOwnedByCurrentRegion(Entity entity) {
        return Bukkit.isOwnedByCurrentRegion(entity);
    }
}
