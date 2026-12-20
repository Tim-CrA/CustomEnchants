package dev.timca.customenchants.util;

import dev.timca.customenchants.CustomEnchantsPlugin;
import dev.timca.customenchants.enchant.CustomEnchant;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

/** Shared logic for block-breaking and drop-collecting enchantments. */
public final class MiningUtils {

    /** XP ranges for breaking blocks (vanilla values, no fortune). */
    private static final Map<Material, int[]> BLOCK_XP = new HashMap<>();

    static {
        // Resolved by name, not by Material constants: DEEPSLATE_* materials only
        // exist since 1.17, and a direct constant reference would crash this class
        // initializer on older cores (NoSuchFieldError in clinit).
        putXp("COAL_ORE", 0, 2);
        putXp("DEEPSLATE_COAL_ORE", 0, 2);
        putXp("DIAMOND_ORE", 3, 7);
        putXp("DEEPSLATE_DIAMOND_ORE", 3, 7);
        putXp("EMERALD_ORE", 3, 7);
        putXp("DEEPSLATE_EMERALD_ORE", 3, 7);
        putXp("LAPIS_ORE", 2, 5);
        putXp("DEEPSLATE_LAPIS_ORE", 2, 5);
        putXp("REDSTONE_ORE", 1, 5);
        putXp("DEEPSLATE_REDSTONE_ORE", 1, 5);
        putXp("NETHER_QUARTZ_ORE", 2, 5);
        putXp("NETHER_GOLD_ORE", 0, 1);
        putXp("SPAWNER", 15, 43);
    }

    /** XP table entry resolved by name — names unknown to the core are skipped. */
    private static void putXp(String material, int min, int max) {
        Material m = Material.matchMaterial(material);
        if (m != null) BLOCK_XP.put(m, new int[]{min, max});
    }

    private MiningUtils() {
    }

    // Resolved by name: the constant was renamed DURABILITY → UNBREAKING in 1.20.5,
    // referencing either constant directly crashes the other side.
    private static final Enchantment UNBREAKING = resolveEnchantment("UNBREAKING", "DURABILITY");

    private static Enchantment resolveEnchantment(String... names) {
        for (String name : names) {
            Enchantment e = Enchantment.getByName(name);
            if (e != null) return e;
        }
        return null;
    }

    /** Tools that can receive Magnet (enchantable/mining tag). */
    public static boolean isMiningTool(Material type) {
        String name = type.name();
        return name.endsWith("_PICKAXE") || name.endsWith("_AXE")
                || name.endsWith("_SHOVEL") || name.endsWith("_HOE")
                || type == Material.SHEARS;
    }

    /**
     * Mining area blocks: level 3x3 layers starting at origin along the facing direction.
     * Used by Drill (pickaxe) and Excavator (shovel).
     */
    public static List<Block> getAreaBlocks(Block origin, BlockFace face, int level) {
        List<Block> list = new ArrayList<>();
        for (int i = 0; i < level; i++) {
            Block layer = origin.getRelative(face, i);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    Block relative;
                    if (face == BlockFace.UP || face == BlockFace.DOWN) relative = layer.getRelative(dx, 0, dy);
                    else if (face == BlockFace.NORTH || face == BlockFace.SOUTH) relative = layer.getRelative(dx, dy, 0);
                    else relative = layer.getRelative(0, dy, dx);
                    if (!list.contains(relative)) list.add(relative);
                }
            }
        }
        return list;
    }

    /** Player facing direction, rounded to a block face. */
    public static BlockFace getFacing(Player player) {
        float pitch = player.getLocation().getPitch();
        if (pitch > 45) return BlockFace.DOWN;
        if (pitch < -45) return BlockFace.UP;
        return player.getFacing();
    }

    /**
     * Whether the block is mineable with this tool according to the vanilla
     * minecraft:mineable/* tags. Blocks outside the tag (stone for a shovel, etc.)
     * must not be broken by Drill/Excavator.
     */
    public static boolean isMineableWith(Material block, String mineableTagName) {
        Tag<Material> tag = Bukkit.getTag(Tag.REGISTRY_BLOCKS,
                NamespacedKey.minecraft(mineableTagName), Material.class);
        return tag != null && tag.isTagged(block);
    }

    // Marks the thread while a synthetic BlockBreakEvent is being dispatched,
    // so our own listeners skip it and don't recurse.
    private static final ThreadLocal<Boolean> SYNTHETIC = ThreadLocal.withInitial(() -> false);

    /** True while a plugin-fired synthetic BlockBreakEvent is being dispatched. */
    public static boolean isSyntheticBreak() {
        return SYNTHETIC.get();
    }

    /**
     * Fires a nested BlockBreakEvent so region-protection plugins can veto and
     * logging plugins can see extra blocks broken by area enchantments.
     */
    public static boolean canBreakExtra(Block block, Player player) {
        BlockBreakEvent nested = new BlockBreakEvent(block, player);
        SYNTHETIC.set(true);
        try {
            Bukkit.getPluginManager().callEvent(nested);
        } finally {
            SYNTHETIC.set(false);
        }
        return !nested.isCancelled();
    }

    /**
     * Charges tool durability the vanilla way. Paper's ItemStack#damage already
     * runs the full vanilla damage path (Unbreaking roll, PlayerItemDamageEvent,
     * break handling) — so no manual Unbreaking here, it would be applied twice.
     * On legacy cores without the damage method, fall back to a manual roll.
     */
    public static void damageTool(ItemStack tool, int amount, Player player) {
        if (amount <= 0) return;
        try {
            tool.damage(amount, player);
            return;
        } catch (Throwable legacyCore) {
            // fall through to the legacy path
        }
        int unbreaking = UNBREAKING == null ? 0 : tool.getEnchantmentLevel(UNBREAKING);
        int toApply = 0;
        for (int i = 0; i < amount; i++) {
            if (ThreadLocalRandom.current().nextInt(unbreaking + 1) == 0) toApply++;
        }
        if (toApply <= 0) return;
        short maxDur = tool.getType().getMaxDurability();
        short newDur = (short) (tool.getDurability() + toApply);
        if (newDur >= maxDur) {
            tool.setAmount(0);
        } else {
            tool.setDurability(newDur);
        }
    }

    /**
     * Whether Magnet pickup applies: the enchantment must be on the tool AND the
     * magnet feature must be enabled in the config. Every auto-collect path
     * (regular breaking, Drill, Excavator, VeinMiner, Lumberjack, Farmer) gates
     * through this method, so magnet.enabled: false stops all of them.
     */
    public static boolean hasMagnet(ItemStack item) {
        if (!CustomEnchant.hasEnchant(item, CustomEnchant.MAGNET)) return false;
        return CustomEnchantsPlugin.getInstance().getConfig()
                .getBoolean("magnet.enabled", true);
    }

    /**
     * Shared pipeline for extra blocks broken by area enchantments (Drill, Excavator,
     * VeinMiner): filter → region-protection check → drops (smelted if requested) →
     * XP → air → magnet pickup or natural drop → tool durability.
     */
    public static int breakExtraBlocks(Player player, ItemStack tool, List<Block> blocks,
                                       Set<Material> blacklist, Predicate<Material> filter,
                                       boolean smelt, boolean magnet) {
        int broken = 0;
        for (Block b : blocks) {
            Material type = b.getType();
            if (type.isAir() || blacklist.contains(type) || !filter.test(type)) continue;
            if (!canBreakExtra(b, player)) continue;

            ItemStack dropsTool = tool.clone();
            if (smelt) dropsTool.removeEnchantment(Enchantment.SILK_TOUCH);
            Collection<ItemStack> drops = b.getDrops(dropsTool);
            if (smelt) drops = smelt(drops);
            dropExperience(b, player, smelt);
            b.setType(Material.AIR);
            broken++;
            for (ItemStack d : drops) {
                if (magnet) addToInventory(player, d);
                else player.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.5, 0.5), d);
            }
        }
        if (broken > 0) damageTool(tool, broken, player);
        return broken;
    }

    /** Smelts drops via SmeltUtils, honoring the blacklist and custom recipes. */
    public static Collection<ItemStack> smelt(Collection<ItemStack> drops) {
        List<ItemStack> result = new ArrayList<>();
        for (ItemStack d : drops) {
            Material smelted = SmeltUtils.getSmelted(d.getType());
            if (smelted != null) result.add(new ItemStack(smelted, d.getAmount()));
            else result.add(d);
        }
        return result;
    }

    /** Puts an item into the player's inventory, dropping any excess nearby. */
    public static void addToInventory(Player player, ItemStack stack) {
        player.getInventory().addItem(stack).values().forEach(extra ->
                player.getWorld().dropItemNaturally(player.getLocation(), extra));
    }

    /**
     * Spawns XP for a block broken outside of BlockBreakEvent.
     * No XP for smelted drops, with Silk Touch, or when the tool cannot actually
     * harvest the block (empty drops, e.g. a low-tier pickaxe on an ore) — same
     * as vanilla.
     */
    public static void dropExperience(Block block, Player player, boolean smelted) {
        if (smelted) return;
        int[] range = BLOCK_XP.get(block.getType());
        if (range == null) return;
        ItemStack tool = player.getInventory().getItemInMainHand();
        if (tool.containsEnchantment(Enchantment.SILK_TOUCH)) return;
        if (block.getDrops(tool).isEmpty()) return;
        int xp = range[0] == range[1]
                ? range[0]
                : range[0] + ThreadLocalRandom.current().nextInt(range[1] - range[0] + 1);
        if (xp <= 0) return;
        block.getWorld().spawn(block.getLocation().add(0.5, 0.5, 0.5), ExperienceOrb.class,
                orb -> orb.setExperience(xp));
    }
}
