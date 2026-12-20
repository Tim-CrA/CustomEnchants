package dev.timca.customenchants.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

/**
 * Paper-family command registration through the lifecycle Brigadier API
 * (Paper/Purpur/Folia 1.20.6+; LifecycleEvents.COMMANDS and the
 * Commands registrar were verified against the 1.20.6, 1.21.1 and 1.21.11
 * paper-api jars). Referenced exclusively inside a try/catch(Throwable) from
 * {@code CustomEnchantsPlugin#registerCommand}: on Spigot
 * {@code Plugin#getLifecycleManager} is missing and on older Paper cores the
 * COMMANDS lifecycle event is missing, so running this class fails with a
 * linkage error — the caller's fallback signal. On Spigot this class (and its
 * Paper API references) never loads.
 * <p>
 * The node is built by hand instead of registering a {@code BasicCommand}:
 * {@code BasicCommand#canUse} only exists since 1.21.1, so the built-in
 * BasicCommand wrapper would leave the command ungated on 1.20.6. The
 * {@code requires(...)} predicate below enforces the
 * {@code customenchants.admin} permission on every supported version.
 */
@SuppressWarnings("UnstableApiUsage")
public final class PaperCommands {

    private PaperCommands() {
    }

    public static void register(JavaPlugin plugin, String name) {
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register(node(name), "CustomEnchants admin command", List.of()));
    }

    /** "/cenchant" plus one greedy free-form argument routed into {@link GiveEnchantLogic}. */
    private static LiteralCommandNode<CommandSourceStack> node(String name) {
        return Commands.literal(name)
                // Brigadier-level gate: hides and refuses the command without the permission.
                .requires(source -> source.getSender().hasPermission("customenchants.admin"))
                .executes(context -> {
                    GiveEnchantLogic.execute(context.getSource().getSender(), new String[0]);
                    return Command.SINGLE_SUCCESS;
                })
                .then(Commands.argument("args", StringArgumentType.greedyString())
                        .suggests((context, builder) -> {
                            GiveEnchantLogic.suggest(args(context.getInput())).forEach(builder::suggest);
                            return builder.buildFuture();
                        })
                        .executes(context -> {
                            GiveEnchantLogic.execute(context.getSource().getSender(),
                                    StringArgumentType.getString(context, "args").split(" "));
                            return Command.SINGLE_SUCCESS;
                        }))
                .build();
    }

    /**
     * Splits the raw Brigadier input ("cenchant give " or the namespaced
     * "customenchants:cenchant give diamo") into Bukkit-style args with trailing
     * empties kept, so {@link GiveEnchantLogic#suggest} sees the same shape as
     * from a classic command executor.
     */
    private static String[] args(String input) {
        int space = input.indexOf(' ');
        return space < 0 ? new String[]{""} : input.substring(space + 1).split(" ", -1);
    }
}
