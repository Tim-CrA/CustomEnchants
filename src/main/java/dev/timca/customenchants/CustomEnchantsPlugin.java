package dev.timca.customenchants;

import dev.timca.customenchants.command.CommandMapCommands;
import dev.timca.customenchants.command.GiveEnchantCommandLegacy;
import dev.timca.customenchants.command.PaperCommands;
import dev.timca.customenchants.enchant.CustomEnchant;
import dev.timca.customenchants.listener.*;
import dev.timca.customenchants.util.Compat;
import dev.timca.customenchants.util.DatapackInstaller;
import org.bukkit.command.PluginCommand;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.plugin.java.JavaPlugin;

public final class CustomEnchantsPlugin extends JavaPlugin {

    private static CustomEnchantsPlugin instance;

    private DrillListener drillListener;
    private MagnetListener magnetListener;
    private FarmerListener farmerListener;
    private HarpoonListener harpoonListener;
    private LootListener lootListener;
    private VeinMinerListener veinMinerListener;
    private LumberjackListener lumberjackListener;
    private ExcavatorListener excavatorListener;
    private InsightListener insightListener;
    private LavaWalkerListener lavaWalkerListener;
    private boolean allEnchantsRegistered;

    @Override
    public void onEnable() {
        instance = this;

        // Hard floor: Minecraft 1.17. The jar is Java 17 bytecode (1.16.5 servers
        // run older JVMs), BlockDropItemEvent (Magnet) only exists since 1.17 and
        // the listeners rely on 1.17+ materials, so bail out before any config,
        // listener or command is set up.
        if (!Compat.isAtLeastMinecraft(1, 17, 0)) {
            getLogger().severe("CustomEnchants requires Minecraft 1.17 or newer — found "
                    + Compat.minecraftVersionString() + ". Plugin disabled.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        saveDefaultConfig();

        getLogger().info("");
        getLogger().info("  CustomEnchants v" + getDescription().getVersion() + "  ");
        getLogger().info("  by TimCA  ");
        getLogger().info("");

        allEnchantsRegistered = true;
        for (CustomEnchant ce : CustomEnchant.values()) {
            Enchantment e = ce.getEnchantment();
            if (e == null) {
                allEnchantsRegistered = false;
                getLogger().warning(ce.getKey() + " is not registered yet");
            } else {
                getLogger().info(ce.getKey() + " registered: " + e.getKey());
            }
        }
        if (!allEnchantsRegistered) {
            // Paper registers via the bootstrapper; everyone else needs the bundled
            // datapack, and registry data only loads at server startup.
            if (!Compat.isAtLeastMinecraft(1, 21, 0)) {
                // Enchantment registry datapacks are only read by 1.21+ (data-driven
                // enchantments, snapshot 24w18a) — older cores can't read them at all,
                // so there is no point installing one; legacy storage keeps enchants
                // on the item.
                getLogger().info("Legacy storage mode is active on Minecraft "
                        + Compat.minecraftVersionString() + ": enchantments are stored on the "
                        + "item and can be given with '/cenchant apply'.");
            } else {
                boolean installed = DatapackInstaller.install(this);
                if (installed) {
                    getLogger().severe("Enchantment datapack was just installed into the world. "
                            + "RESTART the server once — the enchantments activate after the restart.");
                } else {
                    getLogger().severe("Enchantments are not registered. If this persists, check that "
                            + "the world datapack 'customenchants' is enabled.");
                }
            }
        }

        drillListener = new DrillListener();
        magnetListener = new MagnetListener();
        farmerListener = new FarmerListener();
        harpoonListener = new HarpoonListener();
        lootListener = new LootListener();
        veinMinerListener = new VeinMinerListener();
        lumberjackListener = new LumberjackListener();
        excavatorListener = new ExcavatorListener();
        insightListener = new InsightListener();
        lavaWalkerListener = new LavaWalkerListener();

        getServer().getPluginManager().registerEvents(drillListener, this);
        // BlockDropItemEvent exists since 1.17 — on older cores this listener must
        // never be class-loaded.
        if (Compat.hasBlockDropItemEvent()) {
            getServer().getPluginManager().registerEvents(magnetListener, this);
        }
        getServer().getPluginManager().registerEvents(farmerListener, this);
        getServer().getPluginManager().registerEvents(harpoonListener, this);
        getServer().getPluginManager().registerEvents(lootListener, this);
        getServer().getPluginManager().registerEvents(veinMinerListener, this);
        getServer().getPluginManager().registerEvents(lumberjackListener, this);
        getServer().getPluginManager().registerEvents(excavatorListener, this);
        getServer().getPluginManager().registerEvents(insightListener, this);
        getServer().getPluginManager().registerEvents(lavaWalkerListener, this);

        registerCommand("cenchant");

        // Optional integration — must never disable the whole plugin if the
        // expansion class cannot be loaded for any reason.
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            try {
                new dev.timca.customenchants.hook.CustomEnchantsExpansion(this).register();
                getLogger().info("PlaceholderAPI hook registered");
            } catch (Throwable t) {
                getLogger().warning("PlaceholderAPI found but the hook failed to load: " + t);
            }
        }

        dev.timca.customenchants.util.SmeltUtils.loadCustomRecipes(getConfig());

        getLogger().info("CustomEnchants v" + getDescription().getVersion() + " enabled");
    }

    private void registerCommand(String name) {
        // 1) Paper-family 1.20.6+: lifecycle Brigadier API. The helper class must
        //    only be class-loaded here — on Spigot and on older Paper cores the
        //    linkage error is the fallback signal.
        try {
            PaperCommands.register(this, name);
            return;
        } catch (Throwable notPaperLifecycle) {
            getLogger().info("Paper lifecycle command API unavailable — trying the server command map");
        }
        // 2) Paper-family cores reading paper-plugin.yml ignore the plugin.yml
        //    commands block, so getCommand() is null there even though the command
        //    exists in plugin.yml. On those (pre-1.20.6) register a plain command
        //    through the server command map.
        PluginCommand cmd = getCommand(name);
        if (cmd == null) {
            try {
                CommandMapCommands.register(this, name);
                return;
            } catch (Throwable noCommandMap) {
                getLogger().severe("Could not register '/" + name + "' through the server command map: " + noCommandMap);
                return;
            }
        }
        // 3) Classic Bukkit plugin (Spigot/CraftBukkit and the legacy jar): the
        //    command comes from plugin.yml, only the executor needs wiring.
        GiveEnchantCommandLegacy legacy = new GiveEnchantCommandLegacy();
        cmd.setExecutor(legacy);
        cmd.setTabCompleter(legacy);
    }

    public boolean isAllEnchantsRegistered() {
        return allEnchantsRegistered;
    }

    @Override
    public void onDisable() {
        // Null-safe: the plugin may disable itself before any listener was created
        // (version gate) or while they were never registered.
        if (lavaWalkerListener != null) {
            lavaWalkerListener.shutdown();
        }
        getLogger().info("CustomEnchants v" + getDescription().getVersion() + " disabled");
    }

    public static CustomEnchantsPlugin getInstance() {
        return instance;
    }

    public DrillListener getDrillListener() { return drillListener; }
    public MagnetListener getMagnetListener() { return magnetListener; }
    public FarmerListener getFarmerListener() { return farmerListener; }
    public HarpoonListener getHarpoonListener() { return harpoonListener; }
    public LootListener getLootListener() { return lootListener; }
    public VeinMinerListener getVeinMinerListener() { return veinMinerListener; }
    public LumberjackListener getLumberjackListener() { return lumberjackListener; }
    public ExcavatorListener getExcavatorListener() { return excavatorListener; }
    public InsightListener getInsightListener() { return insightListener; }
    public LavaWalkerListener getLavaWalkerListener() { return lavaWalkerListener; }
}