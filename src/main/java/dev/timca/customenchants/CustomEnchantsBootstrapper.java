package dev.timca.customenchants;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEventType;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.TypedKey;
import io.papermc.paper.registry.data.EnchantmentRegistryEntry;
import io.papermc.paper.registry.event.RegistryEvents;
import io.papermc.paper.registry.event.WritableRegistry;
import io.papermc.paper.registry.keys.tags.EnchantmentTagKeys;
import io.papermc.paper.registry.keys.tags.ItemTypeTagKeys;
import io.papermc.paper.registry.set.RegistrySet;
import io.papermc.paper.registry.tag.Tag;
import io.papermc.paper.registry.tag.TagKey;
import io.papermc.paper.tag.PostFlattenTagRegistrar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemType;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class CustomEnchantsBootstrapper implements PluginBootstrap {

    @Override
    public void bootstrap(BootstrapContext context) {
        // Paper-family cores below 1.21 already read paper-plugin.yml but have no
        // enchantment registry event API yet. Fail soft there: the plugin must keep
        // loading as a plain Bukkit plugin in legacy storage mode instead of killing
        // server startup.
        try {
            registerEnchantments(context);
        } catch (Throwable noRegistryApi) {
            context.getLogger().warn("Enchantment registry API is not available on this server "
                    + "(needs Paper-family 1.21+). Continuing in legacy storage mode — "
                    + "enchantments stay on the item and are given with '/cenchant apply'. Cause: "
                    + noRegistryApi);
        }
    }

    private void registerEnchantments(BootstrapContext context) {
        var manager = context.getLifecycleManager();

        // The registry event provider accessor was renamed across Paper releases:
        // cores before 1.21.6 expose freeze(), 1.21.6–1.21.8 expose both, newer
        // cores only compose(). Neither call site resolves on the other side, so
        // old cores take the reflective fallback below. Everything behind the
        // event object — the writable registry and the entry builder — is
        // binary-identical on both API shapes, so the same registration body runs.
        try {
            manager.registerEventHandler(RegistryEvents.ENCHANTMENT.compose().newHandler(event ->
                    registerAllEnchantments(event.registry(), event::getOrCreateTag)));
        } catch (Throwable noComposeApi) {
            registerViaFreezeEvent(manager);
        }

        var allEnchants = List.of(enchKey("drill"), enchKey("magnet"), enchKey("smelter"),
                enchKey("farmer"), enchKey("harpoon"), enchKey("veinminer"),
                enchKey("lumberjack"), enchKey("excavator"), enchKey("insight"), enchKey("lavawalker"));
        // Optional tag enrichment — the TAGS lifecycle event also needs Paper 1.21+.
        // Skipped separately so older cores keep the enchantment registration above
        // and only lose the non-treasure/tradeable tag entries.
        try {
            manager.registerEventHandler(
                    LifecycleEvents.TAGS.postFlatten(RegistryKey.ENCHANTMENT).newHandler(event -> {
                        if (!(event instanceof PostFlattenTagRegistrar<?> registrar)) return;
                        @SuppressWarnings("unchecked")
                        var enchRegistrar = (PostFlattenTagRegistrar<Enchantment>) registrar;
                        enchRegistrar.addToTag(EnchantmentTagKeys.NON_TREASURE, allEnchants);
                        enchRegistrar.addToTag(EnchantmentTagKeys.TRADEABLE, allEnchants);
                    })
            );
        } catch (Throwable noTagsApi) {
            context.getLogger().info("Enchantment tag lifecycle API is not available — "
                    + "skipping the non-treasure/tradeable tag registration.");
        }
    }

    private void registerAllEnchantments(WritableRegistry<Enchantment, EnchantmentRegistryEntry.Builder> registry,
                                         ItemTagSource tags) {
        var silkTouchKey = TypedKey.create(RegistryKey.ENCHANTMENT, Key.key("minecraft:silk_touch"));
        var channelingKey = TypedKey.create(RegistryKey.ENCHANTMENT, Key.key("minecraft:channeling"));
        var riptideKey = TypedKey.create(RegistryKey.ENCHANTMENT, Key.key("minecraft:riptide"));

        registry.register(enchKey("drill"), builder -> {
            builder.description(Component.text("Drill"));
            builder.supportedItems(tags.forItems(ItemTypeTagKeys.PICKAXES));
            builder.weight(1);
            builder.maxLevel(3);
            builder.minimumCost(EnchantmentRegistryEntry.EnchantmentCost.of(20, 10));
            builder.maximumCost(EnchantmentRegistryEntry.EnchantmentCost.of(60, 20));
            builder.anvilCost(1);
            builder.activeSlots(EquipmentSlotGroup.MAINHAND);
        });

        registry.register(enchKey("magnet"), builder -> {
            builder.description(Component.text("Magnet"));
            builder.supportedItems(tags.forItems(ItemTypeTagKeys.ENCHANTABLE_MINING));
            builder.weight(1);
            builder.maxLevel(1);
            builder.minimumCost(EnchantmentRegistryEntry.EnchantmentCost.of(15, 0));
            builder.maximumCost(EnchantmentRegistryEntry.EnchantmentCost.of(65, 0));
            builder.anvilCost(1);
            builder.activeSlots(EquipmentSlotGroup.MAINHAND);
        });

        registry.register(enchKey("smelter"), builder -> {
            builder.description(Component.text("Smelter"));
            builder.supportedItems(tags.forItems(ItemTypeTagKeys.PICKAXES));
            builder.weight(1);
            builder.maxLevel(1);
            builder.minimumCost(EnchantmentRegistryEntry.EnchantmentCost.of(15, 0));
            builder.maximumCost(EnchantmentRegistryEntry.EnchantmentCost.of(65, 0));
            builder.anvilCost(1);
            builder.activeSlots(EquipmentSlotGroup.MAINHAND);
            builder.exclusiveWith(RegistrySet.keySet(RegistryKey.ENCHANTMENT, silkTouchKey));
        });

        registry.register(enchKey("farmer"), builder -> {
            builder.description(Component.text("Farmer"));
            builder.supportedItems(tags.forItems(ItemTypeTagKeys.HOES));
            builder.weight(1);
            builder.maxLevel(1);
            builder.minimumCost(EnchantmentRegistryEntry.EnchantmentCost.of(10, 0));
            builder.maximumCost(EnchantmentRegistryEntry.EnchantmentCost.of(50, 0));
            builder.anvilCost(1);
            builder.activeSlots(EquipmentSlotGroup.MAINHAND);
        });

        registry.register(enchKey("harpoon"), builder -> {
            builder.description(Component.text("Harpoon"));
            builder.supportedItems(tags.forItems(ItemTypeTagKeys.ENCHANTABLE_TRIDENT));
            builder.weight(1);
            builder.maxLevel(3);
            builder.minimumCost(EnchantmentRegistryEntry.EnchantmentCost.of(10, 10));
            builder.maximumCost(EnchantmentRegistryEntry.EnchantmentCost.of(30, 20));
            builder.anvilCost(1);
            builder.activeSlots(EquipmentSlotGroup.MAINHAND);
            builder.exclusiveWith(RegistrySet.keySet(RegistryKey.ENCHANTMENT, channelingKey, riptideKey));
        });

        registry.register(enchKey("veinminer"), builder -> {
            builder.description(Component.text("Veinminer"));
            builder.supportedItems(tags.forItems(ItemTypeTagKeys.PICKAXES));
            builder.weight(1);
            builder.maxLevel(1);
            builder.minimumCost(EnchantmentRegistryEntry.EnchantmentCost.of(15, 0));
            builder.maximumCost(EnchantmentRegistryEntry.EnchantmentCost.of(65, 0));
            builder.anvilCost(1);
            builder.activeSlots(EquipmentSlotGroup.MAINHAND);
        });

        registry.register(enchKey("lumberjack"), builder -> {
            builder.description(Component.text("Lumberjack"));
            builder.supportedItems(tags.forItems(ItemTypeTagKeys.AXES));
            builder.weight(1);
            builder.maxLevel(1);
            builder.minimumCost(EnchantmentRegistryEntry.EnchantmentCost.of(15, 0));
            builder.maximumCost(EnchantmentRegistryEntry.EnchantmentCost.of(65, 0));
            builder.anvilCost(1);
            builder.activeSlots(EquipmentSlotGroup.MAINHAND);
        });

        registry.register(enchKey("excavator"), builder -> {
            builder.description(Component.text("Excavator"));
            builder.supportedItems(tags.forItems(ItemTypeTagKeys.SHOVELS));
            builder.weight(1);
            builder.maxLevel(3);
            builder.minimumCost(EnchantmentRegistryEntry.EnchantmentCost.of(15, 10));
            builder.maximumCost(EnchantmentRegistryEntry.EnchantmentCost.of(55, 20));
            builder.anvilCost(1);
            builder.activeSlots(EquipmentSlotGroup.MAINHAND);
        });

        registry.register(enchKey("insight"), builder -> {
            builder.description(Component.text("Insight"));
            builder.supportedItems(tags.forItems(ItemTypeTagKeys.SWORDS));
            builder.weight(1);
            builder.maxLevel(2);
            builder.minimumCost(EnchantmentRegistryEntry.EnchantmentCost.of(10, 10));
            builder.maximumCost(EnchantmentRegistryEntry.EnchantmentCost.of(40, 20));
            builder.anvilCost(1);
            builder.activeSlots(EquipmentSlotGroup.MAINHAND);
        });

        registry.register(enchKey("lavawalker"), builder -> {
            builder.description(Component.text("Lava Walker"));
            builder.supportedItems(tags.forItems(ItemTypeTagKeys.ENCHANTABLE_FOOT_ARMOR));
            builder.weight(1);
            builder.maxLevel(1);
            builder.minimumCost(EnchantmentRegistryEntry.EnchantmentCost.of(20, 0));
            builder.maximumCost(EnchantmentRegistryEntry.EnchantmentCost.of(60, 0));
            builder.anvilCost(2);
            builder.activeSlots(EquipmentSlotGroup.FEET);
        });
    }

    /**
     * Fallback for cores whose registry event provider still exposes freeze()
     * instead of compose() and hands handlers a RegistryFreezeEvent. Neither type
     * ships in this compile-time API, so the event boundary stays reflective while
     * the writable registry and the entry builder behind it keep the exact same
     * interfaces on both API shapes.
     */
    @SuppressWarnings("unchecked")
    private void registerViaFreezeEvent(LifecycleEventManager<BootstrapContext> manager) {
        requireItemTagKeys();
        Method freeze = findPublicMethod(RegistryEvents.ENCHANTMENT.getClass(), "freeze", 0);
        var freezeType = (LifecycleEventType.Prioritizable<BootstrapContext, ?>)
                invokeMethod(freeze, RegistryEvents.ENCHANTMENT);
        manager.registerEventHandler(freezeType.newHandler(event -> {
            var registry = (WritableRegistry<Enchantment, EnchantmentRegistryEntry.Builder>)
                    invokeMethod(findPublicMethod(event.getClass(), "registry", 0), event);
            registerAllEnchantments(registry, tagKey ->
                    (Tag<ItemType>) invokeMethod(findPublicMethod(event.getClass(), "getOrCreateTag", 1), event, tagKey));
        }));
    }

    /**
     * The builders reference the 1.21 item tag keys (the enchantable/* family among
     * them). On a core that predates them a registered registry handler would blow
     * up mid-registration and take down server startup, so gate the fallback on
     * their presence instead.
     */
    private static void requireItemTagKeys() {
        Set<String> present = new HashSet<>();
        for (Field field : ItemTypeTagKeys.class.getFields()) {
            present.add(field.getName());
        }
        for (String required : List.of("PICKAXES", "HOES", "AXES", "SHOVELS", "SWORDS",
                "ENCHANTABLE_MINING", "ENCHANTABLE_TRIDENT", "ENCHANTABLE_FOOT_ARMOR")) {
            if (!present.contains(required)) {
                throw new IllegalStateException("ItemTypeTagKeys." + required + " is not available on this server");
            }
        }
    }

    /**
     * Finds a public method by name, preferring a declaration rooted in a public
     * type. Runtime implementations behind Paper API types are often package-private,
     * and a reflective call rooted in a package-private class is rejected by the JVM
     * access check even though the API method itself is public.
     */
    private static Method findPublicMethod(Class<?> start, String name, int paramCount) {
        Deque<Class<?>> queue = new ArrayDeque<>(List.of(start));
        Set<Class<?>> visited = new HashSet<>();
        Method fallback = null;
        while (!queue.isEmpty()) {
            Class<?> current = queue.poll();
            if (!visited.add(current)) continue;
            boolean publiclyOwned = Modifier.isPublic(current.getModifiers());
            for (Method candidate : current.getMethods()) {
                if (!candidate.getName().equals(name) || candidate.getParameterCount() != paramCount) continue;
                if (publiclyOwned) return candidate;
                fallback = candidate;
            }
            queue.addAll(List.of(current.getInterfaces()));
            if (current.getSuperclass() != null) queue.add(current.getSuperclass());
        }
        throw new IllegalStateException("No public method " + name + "/" + paramCount + " found on " + start.getName());
    }

    /** Reflective invocation that reports both checked failure modes as unchecked. */
    private static Object invokeMethod(Method method, Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException("Cannot call " + method.getName() + " reflectively", failure);
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            throw new IllegalStateException(cause.getMessage(), cause);
        }
    }

    /** Typed key for one of this plugin's custom enchantments. */
    private static TypedKey<Enchantment> enchKey(String name) {
        return TypedKey.create(RegistryKey.ENCHANTMENT, Key.key("customenchants:" + name));
    }

    /** Item tag lookup used by the entry builders, shared by both event shapes. */
    @FunctionalInterface
    private interface ItemTagSource {
        Tag<ItemType> forItems(TagKey<ItemType> tagKey);
    }
}
