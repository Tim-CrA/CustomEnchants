package dev.timca.customenchants.listener;

import dev.timca.customenchants.CustomEnchantsPlugin;
import dev.timca.customenchants.enchant.CustomEnchant;
import dev.timca.customenchants.util.Compat;
import dev.timca.customenchants.util.FoliaDispatch;
import dev.timca.customenchants.util.MiningUtils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

public class HarpoonListener implements Listener {

    // The Harpoon cooldown lives in its own cooldown group: the client draws the
    // overlay only on items with this cooldown_group (see ensureHarpoonCooldownGroup),
    // so regular tridents stay unblocked and throwable. The Paper-only driver lives
    // in HarpoonFog (lazily class-loaded; never touched on Spigot).
    private static final boolean FOG = Compat.harpoonFogSupported();

    private record Origin(Location loc, long created) {}

    // PDC stamp of the last throw, so the cooldown survives relog and server restarts.
    // Same "customenchants:" namespace convention as CustomEnchant#pdcKey().
    private static final NamespacedKey LAST_THROW_KEY =
            NamespacedKey.fromString("customenchants:last_harpoon_throw");

    // volatile: reload() runs on the command/main thread while hit handlers run on
    // Folia region threads
    private volatile boolean enabled;
    // ConcurrentHashMap: touched from global + region scheduler threads on Folia
    private final Map<UUID, Long> cooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Origin> tridentOrigins = new ConcurrentHashMap<>();
    // Pulled-player fall protection: value = epoch ms until which FALL and
    // FLY_INTO_WALL damage stays cancelled for that player
    private final Map<UUID, Long> pullingPlayers = new ConcurrentHashMap<>();
    private volatile Map<Integer, Integer> cooldownSeconds;
    private volatile double maxDistance = 80;
    private static final double PULL_SPEED = 0.5;
    private static final long MAX_PULL_TICKS = 80;
    private static final long ORIGIN_TTL_MS = 300_000;
    // Keep fall protection for 5s after the pull ends so the landing impact is covered
    private static final long FALL_GRACE_TICKS = 100;
    // Hard lifetime of one protection entry (a full pull + the grace): even if every
    // release path failed, the entry expires on its own instead of protecting forever
    private static final long FALL_PROTECTION_CAP_MS = (MAX_PULL_TICKS + FALL_GRACE_TICKS) * 50L;

    public HarpoonListener() {
        reload();
        // Safety net: stamp EVERY harpoon trident in every inventory each second, so
        // the cooldown fog is uniform no matter how the trident was obtained
        // (enchanting table, anvil, loot, pickup, another plugin's command...).
        // Global tick re-dispatches per player, so it is Folia-safe.
        if (FOG) {
            if (Compat.regionScheduler()) {
                FoliaDispatch.runGlobalFixedRate(CustomEnchantsPlugin.getInstance(),
                        this::stampAllHeldTridents, 40L, 20L);
            } else {
                // Unreachable today: the fog needs the Key cooldown API (Paper 1.21.5+),
                // and every such core also has the regional schedulers. Kept for honesty —
                // a regional core must NEVER fall through to the classic scheduler,
                // which throws UnsupportedOperationException on Folia.
                Bukkit.getScheduler().runTaskTimer(CustomEnchantsPlugin.getInstance(),
                        this::stampAllHeldTridents, 40L, 20L);
            }
        }
    }

    public void reload() {
        FileConfiguration config = CustomEnchantsPlugin.getInstance().getConfig();
        this.enabled = config.getBoolean("harpoon.enabled", true);
        this.maxDistance = config.getDouble("harpoon.max-distance", 80);
        this.cooldownSeconds = new ConcurrentHashMap<>();
        if (config.isConfigurationSection("harpoon.cooldown-seconds")) {
            for (String key : config.getConfigurationSection("harpoon.cooldown-seconds").getKeys(false)) {
                try {
                    cooldownSeconds.put(Integer.parseInt(key), config.getInt("harpoon.cooldown-seconds." + key));
                } catch (NumberFormatException ignored) {}
            }
        }
        if (!cooldownSeconds.containsKey(1)) cooldownSeconds.put(1, 180);
        if (!cooldownSeconds.containsKey(2)) cooldownSeconds.put(2, 120);
        if (!cooldownSeconds.containsKey(3)) cooldownSeconds.put(3, 60);
    }

    private void stampAllHeldTridents() {
        if (!enabled || !FOG) return;
        for (Player p : org.bukkit.Bukkit.getOnlinePlayers()) {
            FoliaDispatch.runAtEntityLater(CustomEnchantsPlugin.getInstance(), p, () -> stampPlayer(p), 0);
        }
    }

    private void stampPlayer(Player player) {
        if (!enabled || !FOG) return;
        for (ItemStack it : player.getInventory().getContents()) {
            if (it == null || it.getType() != Material.TRIDENT) continue;
            if (CustomEnchant.getLevel(it, CustomEnchant.HARPOON) < 1) continue;
            ensureHarpoonCooldownGroup(it);
        }
    }

    /**
     * Sets the use_cooldown component with a dedicated cooldown group on the trident
     * so the vanilla cooldown overlay only shows on Harpoon tridents (Paper only).
     * The codec requires seconds > 0, so we use a minimal positive value:
     * ticks() == 0 and auto-applying the component on throw has no effect.
     */
    public static void ensureHarpoonCooldownGroup(ItemStack item) {
        if (!FOG) return;
        HarpoonFog.ensure(item);
    }

    /**
     * The component must be on the inventory item BEFORE the throw (at launch the
     * item is already consumed), so we stamp it on every right click with a
     * Harpoon trident in hand — this also covers self-enchanted tridents.
     */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (!enabled || !FOG) return;
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack hand = event.getPlayer().getInventory().getItemInMainHand();
        if (hand.getType() != Material.TRIDENT) return;
        if (CustomEnchant.getLevel(hand, CustomEnchant.HARPOON) < 1) return;
        HarpoonFog.ensure(hand);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        // Cache only — the PDC stamp keeps the cooldown across the relog
        cooldowns.remove(uuid);
        pullingPlayers.remove(uuid);
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        if (!enabled) return;
        if (!(event.getEntity() instanceof Trident trident)) return;
        if (!(trident.getShooter() instanceof Player player)) return;
        ItemStack item = trident.getItem();
        if (item == null) return;
        int level = CustomEnchant.getLevel(item, CustomEnchant.HARPOON);
        if (level < 1) return;
        // Keep the cooldown group on the flying entity's item so the trident
        // still has it when picked back up
        ensureHarpoonCooldownGroup(item);
        trident.setItem(item);

        // Launch fires on the shooter's own region thread, so reading the PDC
        // stamp here is thread-correct
        long now = System.currentTimeMillis();
        tridentOrigins.values().removeIf(o -> now - o.created() > ORIGIN_TTL_MS);
        int cd = cooldownSeconds.getOrDefault(level, 10);
        long last = lastThrow(player);
        if (now - last < cd * 1000L) {
            event.setCancelled(true);
            // Show the remaining cooldown on the trident right away — otherwise the
            // fog only appears after a landed hit and a blocked throw feels silent.
            if (FOG) {
                long remaining = (last + cd * 1000L - now) / 50L;
                HarpoonFog.apply(player, (int) Math.max(1, remaining));
            }
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.5f);
            return;
        }
        tridentOrigins.put(trident.getUniqueId(), new Origin(player.getLocation(), now));
        // The cooldown is charged by the throw itself, here on the shooter's own
        // thread: the stamp is always written, even if the player leaves before the
        // trident lands. A refused ("too far") landing gives it back.
        rememberThrow(player, now);
        if (FOG) HarpoonFog.apply(player, cd * 20);
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onProjectileHit(ProjectileHitEvent event) {
        if (!enabled) return;
        if (!(event.getEntity() instanceof Trident trident)) return;
        if (!(trident.getShooter() instanceof Player player)) return;
        ItemStack item = trident.getItem();
        if (item == null) return;
        int level = CustomEnchant.getLevel(item, CustomEnchant.HARPOON);
        if (level < 1) return;

        // On Folia this handler runs on the trident's region thread — possibly in a
        // different region than the shooter. Everything below reads only event-owned
        // data; every access to the player (inventory, position, velocity, PDC, chat)
        // is deferred to the player's own thread at the end of this method.
        Origin origin = tridentOrigins.remove(trident.getUniqueId());
        // Cache-only peek: a second trident still in the air from before the last
        // throw lands while that throw's cooldown is running — its pull is swallowed.
        // The launch handler is the real cooldown gate.
        Long lastThrowAt = cooldowns.get(player.getUniqueId());
        if (origin != null && lastThrowAt != null && origin.created() < lastThrowAt) return;

        Entity hitEntity = event.getHitEntity();
        Block hitBlock = event.getHitBlock();
        BlockFace face = event.getHitBlockFace();
        Location hitLoc = null;
        if (hitEntity != null) hitLoc = hitEntity.getLocation();
        else if (hitBlock != null) hitLoc = hitBlock.getLocation();
        else return;

        if (origin != null && origin.loc().distance(hitLoc) > maxDistance) {
            // The trident entity is destroyed on this thread — it belongs to this
            // region. The return is handed to the player on their own thread; a
            // delayed check on the hit region is the safety net: if the player quit
            // before the return ran (entity retired, task silently dropped), the
            // trident drops at the hit point instead of vanishing. The atomic flag
            // makes the two paths mutually exclusive, so the trident is never both
            // returned and dropped.
            trident.remove();
            AtomicBoolean handedOff = new AtomicBoolean(false);
            runOnPlayerThread(player, () -> {
                if (!handedOff.compareAndSet(false, true)) return;
                // A refused throw gets its cooldown back
                forgetThrow(player);
                if (FOG) HarpoonFog.apply(player, 0);
                // Overflow drops next to the player instead of being lost
                MiningUtils.addToInventory(player, item);
                player.sendMessage("\u00a7cToo far! Max " + (int) maxDistance + " blocks");
            });
            if (Compat.regionScheduler()) {
                final Location dropAt = hitLoc;
                FoliaDispatch.runAtLocationDelayed(CustomEnchantsPlugin.getInstance(), hitLoc,
                        () -> {
                            if (handedOff.compareAndSet(false, true)) {
                                dropAt.getWorld().dropItemNaturally(dropAt, item);
                            }
                        }, 20L);
            }
            return;
        }

        boolean pullEntity = hitEntity != null && !hitEntity.equals(player);
        Location pullTarget = null;
        if (hitEntity == null && hitBlock != null) {
            pullTarget = hitLoc.clone().add(0.5, 0.5, 0.5);
            if (face != null) pullTarget.add(face.getDirection().multiply(0.5));
            // The riptide sound belongs to the hit point — this region's thread owns it
            trident.getWorld().playSound(pullTarget, Sound.ITEM_TRIDENT_RIPTIDE_3, 1, 1);
        }
        final boolean pullTheEntity = pullEntity;
        final Location theTarget = pullTarget;

        runOnPlayerThread(player, () -> {
            if (pullTheEntity) {
                pullEntityToPlayer(player, hitEntity);
            } else if (theTarget != null) {
                pullPlayerToLocation(player, theTarget);
            }
        });
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPlayerDamage(org.bukkit.event.entity.EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        Long until = pullingPlayers.get(player.getUniqueId());
        if (until == null || System.currentTimeMillis() >= until) return;
        org.bukkit.event.entity.EntityDamageEvent.DamageCause cause = event.getCause();
        // Pulled players smash into ground (FALL) or walls (FLY_INTO_WALL)
        if (cause == org.bukkit.event.entity.EntityDamageEvent.DamageCause.FALL
                || cause == org.bukkit.event.entity.EntityDamageEvent.DamageCause.FLY_INTO_WALL) {
            event.setCancelled(true);
        }
    }

    /**
     * Last Harpoon throw as epoch ms. The in-memory map is only a per-session cache;
     * the authoritative stamp lives in the player's PersistentDataContainer, so a
     * relog no longer resets the cooldown. Player's own thread only — the PDC belongs
     * to it.
     */
    private long lastThrow(Player player) {
        UUID uuid = player.getUniqueId();
        Long cached = cooldowns.get(uuid);
        if (cached != null) return cached;
        Long stored = player.getPersistentDataContainer().get(LAST_THROW_KEY, PersistentDataType.LONG);
        if (stored == null) return 0L;
        cooldowns.put(uuid, stored);
        return stored;
    }

    /** Stamps the throw in both the cache and the player's PDC. Player's own thread. */
    private void rememberThrow(Player player, long when) {
        cooldowns.put(player.getUniqueId(), when);
        player.getPersistentDataContainer().set(LAST_THROW_KEY, PersistentDataType.LONG, when);
    }

    /** Withdraws the cooldown of a refused ("too far") throw. Player's own thread. */
    private void forgetThrow(Player player) {
        cooldowns.remove(player.getUniqueId());
        player.getPersistentDataContainer().remove(LAST_THROW_KEY);
    }

    /**
     * Runs player-related work on the player's own thread. On regional cores the
     * ProjectileHitEvent fires on the trident's region thread, so the work is
     * dispatched to the player's entity scheduler; on classic single-threaded
     * cores it simply runs inline, exactly as before.
     */
    private void runOnPlayerThread(Player player, Runnable task) {
        if (Compat.regionScheduler()) {
            FoliaDispatch.runAtEntityLater(CustomEnchantsPlugin.getInstance(), player, task, 0L);
        } else {
            task.run();
        }
    }

    /**
     * Arms the pull protection with a hard cap: a pull lasts at most MAX_PULL_TICKS
     * and the grace after it FALL_GRACE_TICKS, so the entry can never outlive the
     * pull even if a release path failed.
     */
    private void armFallProtection(Player pulled) {
        pullingPlayers.put(pulled.getUniqueId(),
                System.currentTimeMillis() + FALL_PROTECTION_CAP_MS);
    }

    /**
     * Ends fall protection after a grace period: the landing impact registers a few
     * ticks AFTER the pull task finishes, so removing the flag immediately let the
     * fall damage through. The delayed cleanup removes the entry only if this pull's
     * timestamp is still current, so a relog-and-repull in between keeps its own state.
     */
    private void releaseFallProtection(Player pulled) {
        UUID uuid = pulled.getUniqueId();
        long until = System.currentTimeMillis() + FALL_GRACE_TICKS * 50L;
        pullingPlayers.put(uuid, until);
        Runnable clear = () -> pullingPlayers.remove(uuid, until);
        if (Compat.regionScheduler()) {
            FoliaDispatch.runAtEntityLater(CustomEnchantsPlugin.getInstance(), pulled, clear, FALL_GRACE_TICKS);
        } else {
            Bukkit.getScheduler().runTaskLater(CustomEnchantsPlugin.getInstance(), clear, FALL_GRACE_TICKS);
        }
    }

    /**
     * Schedules a repeating pull task bound to the pulled entity's own scheduler.
     * On cores with a regional scheduler the classic scheduler is NEVER touched —
     * Bukkit.getScheduler() throws UnsupportedOperationException on Folia, so the
     * pull is skipped instead. Returns false when the task could not be scheduled
     * at all; the caller then knows the pull never started and must not arm any
     * protection state.
     */
    private boolean schedulePull(Entity pulled, BooleanSupplier pullTask) {
        if (Compat.regionScheduler()) {
            try {
                FoliaDispatch.runAtEntityFixedRate(CustomEnchantsPlugin.getInstance(),
                        pulled, pullTask, 0L, 1L);
                return true;
            } catch (Throwable t) {
                // No classic-scheduler fallback here: on a regional core it would throw
                CustomEnchantsPlugin.getInstance().getLogger()
                        .warning("Could not schedule Harpoon pull: " + t);
                return false;
            }
        }
        final org.bukkit.scheduler.BukkitTask[] holder = new org.bukkit.scheduler.BukkitTask[1];
        holder[0] = Bukkit.getScheduler().runTaskTimer(CustomEnchantsPlugin.getInstance(), () -> {
            if (!pullTask.getAsBoolean() && holder[0] != null) holder[0].cancel();
        }, 0L, 1L);
        return true;
    }

    private void pullEntityToPlayer(Player player, Entity entity) {
        // Only the PULLED player gets fall-damage protection — adding the shooter
        // here would grant them a few seconds of fall-damage immunity per throw.
        final Player pulledPlayer = entity instanceof Player pulled ? pulled : null;
        Location origin = player.getLocation();
        // The task returns false to stop itself
        BooleanSupplier pullTask = new BooleanSupplier() {
            private long ticks = 0;

            @Override
            public boolean getAsBoolean() {
                boolean finished = true;
                try {
                    finished = pullStep();
                } catch (Throwable stepFailed) {
                    // Any error ends the pull — finally lifts the protection either way
                    finished = true;
                } finally {
                    // The protection is always lifted, even if the step throws
                    if (finished && pulledPlayer != null) releaseFallProtection(pulledPlayer);
                }
                return !finished;
            }

            /** One pull step; true when the pull is over. */
            private boolean pullStep() {
                if (!entity.isValid() || ++ticks > MAX_PULL_TICKS) return true;
                try {
                    if (entity.getLocation().distance(origin) < 1.5) return true;
                } catch (IllegalArgumentException differentWorlds) {
                    return true; // the entity teleported to another world mid-pull
                }
                Vector dir = origin.toVector().subtract(entity.getLocation().toVector());
                double dist = dir.length();
                if (dist < 1.5) return true;
                entity.setVelocity(dir.normalize().multiply(Math.min(dist * PULL_SPEED, 2.0)));
                return false;
            }
        };
        // Arm only once the task is actually scheduled; on failure nothing was armed
        // here, so no unrelated protection is stripped either
        if (!schedulePull(entity, pullTask)) return;
        if (pulledPlayer != null) armFallProtection(pulledPlayer);
        player.getWorld().playSound(player.getLocation(), Sound.ITEM_TRIDENT_HIT, 1, 1);
    }

    private void pullPlayerToLocation(Player player, Location target) {
        BooleanSupplier pullTask = new BooleanSupplier() {
            private long ticks = 0;

            @Override
            public boolean getAsBoolean() {
                boolean finished = true;
                try {
                    finished = pullStep();
                } catch (Throwable stepFailed) {
                    // Any error ends the pull — finally lifts the protection either way
                    finished = true;
                } finally {
                    // The protection is always lifted, even if the step throws
                    if (finished) releaseFallProtection(player);
                }
                return !finished;
            }

            /** One pull step; true when the pull is over. */
            private boolean pullStep() {
                if (!player.isOnline() || ++ticks > MAX_PULL_TICKS) return true;
                try {
                    if (player.getLocation().distance(target) < 1.5) return true;
                } catch (IllegalArgumentException differentWorlds) {
                    return true; // the player teleported to another world mid-pull
                }
                Vector dir = target.toVector().subtract(player.getLocation().toVector());
                double dist = dir.length();
                if (dist < 1.5) return true;
                player.setVelocity(dir.normalize().multiply(Math.min(dist * PULL_SPEED, 2.0)));
                return false;
            }
        };
        // Arm only once the task is actually scheduled; on failure nothing was armed
        // here, so no unrelated protection is stripped either
        if (!schedulePull(player, pullTask)) return;
        armFallProtection(player);
    }
}
