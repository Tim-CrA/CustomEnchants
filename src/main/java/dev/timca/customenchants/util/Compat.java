package dev.timca.customenchants.util;

import java.lang.reflect.Method;

/**
 * Runtime capability detection so a single jar runs on Paper, Spigot and forks.
 * Paper-only classes must never be referenced outside guards based on these flags.
 */
public final class Compat {

    private static final boolean COOLDOWN_KEY_API;
    private static final boolean REGION_SCHEDULER;
    private static final String MC_VERSION;
    private static final int[] MC_VERSION_PARTS;

    static {
        boolean cooldownKey = false;
        try {
            for (Method m : org.bukkit.entity.HumanEntity.class.getMethods()) {
                Class<?>[] params = m.getParameterTypes();
                if (m.getName().equals("setCooldown") && params.length == 2
                        && params[0].getName().equals("net.kyori.adventure.key.Key")) {
                    cooldownKey = true;
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
        COOLDOWN_KEY_API = cooldownKey;
        REGION_SCHEDULER = hasMethod(org.bukkit.Bukkit.getServer().getClass(), "getRegionScheduler");
        MC_VERSION = stripBuildSuffix(org.bukkit.Bukkit.getBukkitVersion());
        MC_VERSION_PARTS = parseMinecraftVersion(MC_VERSION);
    }

    private static boolean hasMethod(Class<?> type, String name) {
        try {
            for (Method m : type.getMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == 0) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private Compat() {
    }

    /** Per-key player cooldown API is present (Paper-family cores only). */
    public static boolean cooldownKeyApi() {
        return COOLDOWN_KEY_API;
    }

    /** Region/entity scheduler API is present (Paper-family cores only). */
    public static boolean regionScheduler() {
        return REGION_SCHEDULER;
    }

    /** The Harpoon vanilla cooldown overlay can be driven from this server. */
    public static boolean harpoonFogSupported() {
        return COOLDOWN_KEY_API;
    }

    /**
     * Running Minecraft version as a plain "1.21.11" / "26.3" string,
     * with the "-R0.1-SNAPSHOT" build suffix stripped off.
     */
    public static String minecraftVersionString() {
        return MC_VERSION;
    }

    /**
     * Version floor checks, aware of both versioning schemes: the classic 1.x line
     * and the new date-based 26.x majors (a 26.x server counts as newer than any 1.x).
     */
    public static boolean isAtLeastMinecraft(int major, int minor, int patch) {
        int[] v = MC_VERSION_PARTS;
        if (v[0] != major) return v[0] > major;
        if (v[1] != minor) return v[1] > minor;
        return v[2] >= patch;
    }

    /**
     * BlockDropItemEvent exists since Minecraft 1.17 — older cores never see it.
     * Parsed from Bukkit.getBukkitVersion() (e.g. "1.21.11-R0.1-SNAPSHOT").
     */
    public static boolean hasBlockDropItemEvent() {
        return isAtLeastMinecraft(1, 17, 0);
    }

    /** Strips the "-R0.1-SNAPSHOT" build suffix, leaving the bare version. */
    private static String stripBuildSuffix(String bukkitVersion) {
        String base = bukkitVersion == null ? "" : bukkitVersion.split("-")[0].trim();
        return base.isEmpty() ? "unknown" : base;
    }

    /**
     * Parses "1.21.11" / "26.3" into {major, minor, patch}. Unparseable input falls
     * back to a huge 1.x patch level — assume modern rather than disabling the plugin.
     */
    private static int[] parseMinecraftVersion(String version) {
        String[] parts = version.split("\\.");
        try {
            int major = Integer.parseInt(parts[0]);
            int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            int patch = parts.length > 2 ? Integer.parseInt(parts[2]) : 0;
            return new int[]{major, minor, patch};
        } catch (Exception e) {
            return new int[]{1, Integer.MAX_VALUE, Integer.MAX_VALUE};
        }
    }
}
