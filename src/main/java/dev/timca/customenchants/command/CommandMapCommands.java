package dev.timca.customenchants.command;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.util.List;

/**
 * Command registration through the server command map, for cores that read a
 * paper-plugin.yml (so the plugin.yml commands block is ignored) but lack the
 * Brigadier lifecycle API — Paper-family 1.20.0–1.20.5. Uses only stable Bukkit
 * API plus a reflective lookup of the server implementation's command map,
 * following the same method-scan approach as {@code Compat}.
 * <p>
 * This class must only be class-loaded inside a try/catch(Throwable): the
 * reflective lookup failing is the caller's signal that no command map exists.
 */
public final class CommandMapCommands {

    private CommandMapCommands() {
    }

    public static void register(JavaPlugin plugin, String name) {
        Command command = new Command(name, "CustomEnchants admin command",
                "/cenchant <give|apply|remove|list|reload> [enchantment] [level]", List.of()) {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                if (!testPermission(sender)) return true;
                GiveEnchantLogic.execute(sender, args);
                return true;
            }

            @Override
            public List<String> tabComplete(CommandSender sender, String label, String[] args) {
                if (!testPermissionSilent(sender)) return List.of();
                return GiveEnchantLogic.suggest(args);
            }
        };
        command.setPermission("customenchants.admin");
        commandMap(Bukkit.getServer()).register(name, "customenchants", command);
    }

    /**
     * Server#getCommandMap() is implementation API, not on the Bukkit interface —
     * resolved by scanning the live server class, no hard references.
     */
    private static CommandMap commandMap(Server server) {
        try {
            for (Method m : server.getClass().getMethods()) {
                if (m.getName().equals("getCommandMap") && m.getParameterCount() == 0
                        && CommandMap.class.isAssignableFrom(m.getReturnType())) {
                    return (CommandMap) m.invoke(server);
                }
            }
        } catch (Throwable t) {
            throw new IllegalStateException("Server does not expose a command map", t);
        }
        throw new IllegalStateException("Server does not expose a command map");
    }
}
