package ru.essde.talisman;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class TalismanPlugin extends JavaPlugin implements Listener {

    private static final long EGG_RETRY_MILLIS = 3L * 60L * 60L * 1000L;
    private static final long PEARL_COOLDOWN_MILLIS = 120L * 1000L;
    private static final double DRAGON_EGG_CHANCE = 0.30D;
    private static final PlainTextComponentSerializer PLAIN =
            PlainTextComponentSerializer.plainText();

    private NamespacedKey talismanTypeKey;
    private final Map<UUID, Long> eggRetryAt = new HashMap<>();
    private final Map<UUID, Long> pearlReadyAt = new HashMap<>();
    private File cooldownsFile;

    @Override
    public void onEnable() {
        talismanTypeKey = new NamespacedKey(this, "talisman_type");
        cooldownsFile = new File(getDataFolder(), "cooldowns.yml");
        loadCooldowns();

        Objects.requireNonNull(getCommand("talisman"), "Command 'talisman' is missing from plugin.yml")
                .setExecutor(new TalismanCommand());

        getServer().getPluginManager().registerEvents(this, this);

        // Keep the personal cooldown tooltip on carried dragon-egg items current.
        getServer().getScheduler().runTaskTimer(this, () ->
                getServer().getOnlinePlayers().forEach(this::updateDragonEggLore), 20L, 100L);

        getLogger().info("TalismanPlugin enabled. Fury and Dragon talismans are ready.");
    }

    @Override
    public void onDisable() {
        saveCooldowns();
    }

    private ItemStack createFuryTalisman() {
        ItemStack item = new ItemStack(Material.TOTEM_OF_UNDYING);
        ItemMeta meta = Objects.requireNonNull(item.getItemMeta());

        meta.displayName(
                Component.text("Талисман Ярости", NamedTextColor.RED)
                        .decorate(TextDecoration.BOLD)
                        .decoration(TextDecoration.ITALIC, false)
        );

        meta.lore(List.of(
                Component.text("Древний тотем, наполненный яростью.", NamedTextColor.DARK_GRAY)
                        .decoration(TextDecoration.ITALIC, false),
                Component.empty(),
                Component.text("Эффекты в левой руке:", NamedTextColor.GRAY)
                        .decoration(TextDecoration.ITALIC, false),
                Component.text("+3 к урону", NamedTextColor.RED)
                        .decoration(TextDecoration.ITALIC, false),
                Component.text("+15% к скорости атаки", NamedTextColor.GOLD)
                        .decoration(TextDecoration.ITALIC, false),
                Component.text("-1 сердечко максимального здоровья", NamedTextColor.RED)
                        .decoration(TextDecoration.ITALIC, false),
                Component.empty(),
                Component.text("Работает только в левой руке", NamedTextColor.DARK_PURPLE)
                        .decoration(TextDecoration.ITALIC, false)
        ));

        meta.addEnchant(Enchantment.UNBREAKING, 1, true);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        meta.getPersistentDataContainer().set(talismanTypeKey, PersistentDataType.STRING, "fury");

        meta.addAttributeModifier(
                Attribute.ATTACK_DAMAGE,
                new AttributeModifier(
                        new NamespacedKey(this, "fury_attack_damage"),
                        3.0,
                        AttributeModifier.Operation.ADD_NUMBER,
                        EquipmentSlotGroup.OFFHAND
                )
        );
        meta.addAttributeModifier(
                Attribute.ATTACK_SPEED,
                new AttributeModifier(
                        new NamespacedKey(this, "fury_attack_speed"),
                        0.15,
                        AttributeModifier.Operation.MULTIPLY_SCALAR_1,
                        EquipmentSlotGroup.OFFHAND
                )
        );
        meta.addAttributeModifier(
                Attribute.MAX_HEALTH,
                new AttributeModifier(
                        new NamespacedKey(this, "fury_max_health"),
                        -2.0,
                        AttributeModifier.Operation.ADD_NUMBER,
                        EquipmentSlotGroup.OFFHAND
                )
        );

        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createDragonTalisman() {
        ItemStack item = new ItemStack(Material.TOTEM_OF_UNDYING);
        ItemMeta meta = Objects.requireNonNull(item.getItemMeta());

        meta.displayName(
                Component.text("Драконий талисман", NamedTextColor.GOLD)
                        .decorate(TextDecoration.BOLD)
                        .decoration(TextDecoration.ITALIC, false)
        );
        meta.lore(List.of(
                Component.text("Сила древнего Эндер-дракона.", NamedTextColor.DARK_GRAY)
                        .decoration(TextDecoration.ITALIC, false),
                Component.empty(),
                Component.text("Эффекты в левой руке:", NamedTextColor.GRAY)
                        .decoration(TextDecoration.ITALIC, false),
                Component.text("+4 к урону", NamedTextColor.RED)
                        .decoration(TextDecoration.ITALIC, false),
                Component.text("+4 HP", NamedTextColor.GREEN)
                        .decoration(TextDecoration.ITALIC, false),
                Component.text("+2 к стойкости брони", NamedTextColor.BLUE)
                        .decoration(TextDecoration.ITALIC, false),
                Component.text("+15% к скорости передвижения", NamedTextColor.AQUA)
                        .decoration(TextDecoration.ITALIC, false),
                Component.empty(),
                Component.text("ПКМ — бросок жемчуга Края", NamedTextColor.YELLOW)
                        .decoration(TextDecoration.ITALIC, false),
                Component.text("Перезарядка способности: 120 секунд", NamedTextColor.GRAY)
                        .decoration(TextDecoration.ITALIC, false),
                Component.empty(),
                Component.text("Работает только в левой руке", NamedTextColor.DARK_PURPLE)
                        .decoration(TextDecoration.ITALIC, false)
        ));

        meta.addEnchant(Enchantment.UNBREAKING, 1, true);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        meta.getPersistentDataContainer().set(talismanTypeKey, PersistentDataType.STRING, "dragon");

        meta.addAttributeModifier(
                Attribute.ATTACK_DAMAGE,
                new AttributeModifier(
                        new NamespacedKey(this, "dragon_attack_damage"),
                        4.0,
                        AttributeModifier.Operation.ADD_NUMBER,
                        EquipmentSlotGroup.OFFHAND
                )
        );
        meta.addAttributeModifier(
                Attribute.MAX_HEALTH,
                new AttributeModifier(
                        new NamespacedKey(this, "dragon_max_health"),
                        4.0,
                        AttributeModifier.Operation.ADD_NUMBER,
                        EquipmentSlotGroup.OFFHAND
                )
        );
        meta.addAttributeModifier(
                Attribute.ARMOR_TOUGHNESS,
                new AttributeModifier(
                        new NamespacedKey(this, "dragon_armor_toughness"),
                        2.0,
                        AttributeModifier.Operation.ADD_NUMBER,
                        EquipmentSlotGroup.OFFHAND
                )
        );
        meta.addAttributeModifier(
                Attribute.MOVEMENT_SPEED,
                new AttributeModifier(
                        new NamespacedKey(this, "dragon_movement_speed"),
                        0.15,
                        AttributeModifier.Operation.MULTIPLY_SCALAR_1,
                        EquipmentSlotGroup.OFFHAND
                )
        );

        item.setItemMeta(meta);
        return item;
    }

    private boolean isTalisman(ItemStack item, String expectedType) {
        if (item == null || item.getType() != Material.TOTEM_OF_UNDYING || !item.hasItemMeta()) {
            return false;
        }
        String type = item.getItemMeta().getPersistentDataContainer()
                .get(talismanTypeKey, PersistentDataType.STRING);
        return expectedType.equals(type);
    }

    private boolean isDragonTalisman(ItemStack item) {
        return isTalisman(item, "dragon");
    }

    private boolean hasDragonTalisman(Player player) {
        if (isDragonTalisman(player.getInventory().getItemInOffHand())
                || isDragonTalisman(player.getInventory().getItemInMainHand())) {
            return true;
        }
        for (ItemStack item : player.getInventory().getContents()) {
            if (isDragonTalisman(item)) {
                return true;
            }
        }
        return false;
    }

    private void giveTalisman(Player target, String type) {
        ItemStack talisman = "dragon".equalsIgnoreCase(type)
                ? createDragonTalisman()
                : createFuryTalisman();

        Map<Integer, ItemStack> overflow = target.getInventory().addItem(talisman);
        overflow.values().forEach(leftover ->
                target.getWorld().dropItemNaturally(target.getLocation(), leftover)
        );
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }

        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        Player player = event.getPlayer();
        Block clicked = event.getClickedBlock();

        // The dragon egg appears after the Ender Dragon has been defeated.
        // Cancel vanilla egg teleportation so the player can make the attempt.
        if (clicked != null && clicked.getType() == Material.DRAGON_EGG) {
            event.setCancelled(true);
            tryObtainDragonTalisman(player);
            return;
        }

        // Also support a dragon-egg item in the player's hand.
        ItemStack usedItem = event.getItem();
        if (usedItem != null && usedItem.getType() == Material.DRAGON_EGG) {
            event.setCancelled(true);
            tryObtainDragonTalisman(player);
            return;
        }

        // Dragon Talisman's active ability is available while it is in the offhand.
        if (isDragonTalisman(player.getInventory().getItemInOffHand())) {
            event.setCancelled(true);
            throwDragonPearl(player);
        }
    }

    private void tryObtainDragonTalisman(Player player) {
        if (hasDragonTalisman(player)) {
            player.sendMessage(Component.text(
                    "У тебя уже есть Драконий талисман.",
                    NamedTextColor.YELLOW
            ));
            return;
        }

        long now = System.currentTimeMillis();
        long retryAt = eggRetryAt.getOrDefault(player.getUniqueId(), 0L);
        if (retryAt > now) {
            String remaining = formatRemaining(retryAt - now);
            player.sendMessage(Component.text(
                    "Следующая попытка получить Драконий талисман через " + remaining + ".",
                    NamedTextColor.RED
            ));
            player.sendActionBar(Component.text(
                    "До следующей попытки: " + remaining,
                    NamedTextColor.GOLD
            ));
            updateDragonEggLore(player);
            return;
        }

        if (ThreadLocalRandom.current().nextDouble() < DRAGON_EGG_CHANCE) {
            giveTalisman(player, "dragon");
            player.sendMessage(Component.text(
                    "Невероятно! Ты получил Драконий талисман!",
                    NamedTextColor.GOLD
            ));
            player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8f, 1.3f);
            updateDragonEggLore(player);
            return;
        }

        long nextAttempt = now + EGG_RETRY_MILLIS;
        eggRetryAt.put(player.getUniqueId(), nextAttempt);
        saveCooldowns();
        player.sendMessage(Component.text(
                "Яйцо не откликнулось. Шанс получения — 30%. Следующая попытка через 3 часа.",
                NamedTextColor.RED
        ));
        player.sendActionBar(Component.text(
                "Повторная попытка через 3ч 00м 00с",
                NamedTextColor.GOLD
        ));
        updateDragonEggLore(player);
    }

    private void throwDragonPearl(Player player) {
        long now = System.currentTimeMillis();
        long readyAt = pearlReadyAt.getOrDefault(player.getUniqueId(), 0L);
        if (readyAt > now) {
            player.sendActionBar(Component.text(
                    "Драконий талисман перезаряжается: " + formatRemaining(readyAt - now),
                    NamedTextColor.GOLD
            ));
            return;
        }

        EnderPearl pearl = player.launchProjectile(EnderPearl.class);
        pearl.setVelocity(player.getEyeLocation().getDirection().normalize().multiply(1.5));

        pearlReadyAt.put(player.getUniqueId(), now + PEARL_COOLDOWN_MILLIS);
        saveCooldowns();
        player.sendActionBar(Component.text(
                "Драконий жемчуг использован. Перезарядка: 120 секунд.",
                NamedTextColor.AQUA
        ));
    }

    private void updateDragonEggLore(Player player) {
        long retryAt = eggRetryAt.getOrDefault(player.getUniqueId(), 0L);
        long now = System.currentTimeMillis();
        String retryText = retryAt > now
                ? "Повторная попытка через: " + formatRemaining(retryAt - now)
                : "Повторная попытка: доступна";

        for (ItemStack item : player.getInventory().getContents()) {
            if (item == null || item.getType() != Material.DRAGON_EGG) {
                continue;
            }

            ItemMeta meta = item.getItemMeta();
            List<Component> lore = meta.lore() == null
                    ? new ArrayList<>()
                    : new ArrayList<>(meta.lore());

            lore.removeIf(line -> {
                String plain = PLAIN.serialize(line);
                return plain.startsWith("Шанс получить Драконий талисман:")
                        || plain.startsWith("Повторная попытка");
            });

            if (!lore.isEmpty()) {
                lore.add(Component.empty());
            }
            lore.add(Component.text("Шанс получить Драконий талисман: 30%", NamedTextColor.GOLD)
                    .decoration(TextDecoration.ITALIC, false));
            lore.add(Component.text(retryText, retryAt > now ? NamedTextColor.RED : NamedTextColor.GREEN)
                    .decoration(TextDecoration.ITALIC, false));

            if (!Objects.equals(meta.lore(), lore)) {
                meta.lore(lore);
                item.setItemMeta(meta);
            }
        }
    }

    private String formatRemaining(long millis) {
        long totalSeconds = Math.max(0L, (millis + 999L) / 1000L);
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;

        if (hours > 0) {
            return hours + "ч " + minutes + "м " + seconds + "с";
        }
        if (minutes > 0) {
            return minutes + "м " + seconds + "с";
        }
        return seconds + "с";
    }

    private void loadCooldowns() {
        if (!cooldownsFile.exists()) {
            return;
        }

        YamlConfiguration data = YamlConfiguration.loadConfiguration(cooldownsFile);
        loadUuidTimes(data.getConfigurationSection("egg-retry"), eggRetryAt);
        loadUuidTimes(data.getConfigurationSection("pearl-ready"), pearlReadyAt);
    }

    private void loadUuidTimes(ConfigurationSection section, Map<UUID, Long> destination) {
        if (section == null) {
            return;
        }

        for (String key : section.getKeys(false)) {
            try {
                long timestamp = section.getLong(key);
                if (timestamp > 0L) {
                    destination.put(UUID.fromString(key), timestamp);
                }
            } catch (IllegalArgumentException exception) {
                getLogger().warning("Ignoring invalid player UUID in cooldowns.yml: " + key);
            }
        }
    }

    private void saveCooldowns() {
        if (cooldownsFile == null) {
            return;
        }

        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            getLogger().warning("Could not create plugin data folder to save cooldowns.");
            return;
        }

        YamlConfiguration data = new YamlConfiguration();
        eggRetryAt.forEach((uuid, timestamp) -> data.set("egg-retry." + uuid, timestamp));
        pearlReadyAt.forEach((uuid, timestamp) -> data.set("pearl-ready." + uuid, timestamp));

        try {
            data.save(cooldownsFile);
        } catch (IOException exception) {
            getLogger().severe("Could not save cooldowns.yml: " + exception.getMessage());
        }
    }

    private final class TalismanCommand implements TabExecutor {

        @Override
        public boolean onCommand(
                CommandSender sender,
                Command command,
                String label,
                String[] args
        ) {
            if (args.length == 0 || (args.length == 1 && args[0].equalsIgnoreCase("fury"))) {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text(
                            "Из консоли используй: /talisman give <игрок> [fury|dragon]",
                            NamedTextColor.RED
                    ));
                    return true;
                }

                giveTalisman(player, "fury");
                player.sendMessage(Component.text(
                        "Ты получил Талисман Ярости! Возьми его в левую руку.",
                        NamedTextColor.GREEN
                ));
                return true;
            }

            if (args[0].equalsIgnoreCase("give")) {
                if (!sender.hasPermission("talisman.admin")) {
                    sender.sendMessage(Component.text("Недостаточно прав.", NamedTextColor.RED));
                    return true;
                }

                if (args.length < 2 || args.length > 3) {
                    sender.sendMessage(Component.text(
                            "Использование: /talisman give <игрок> [fury|dragon]",
                            NamedTextColor.RED
                    ));
                    return true;
                }

                String type = args.length == 3 ? args[2].toLowerCase() : "fury";
                if (!type.equals("fury") && !type.equals("dragon")) {
                    sender.sendMessage(Component.text(
                            "Тип талисмана должен быть fury или dragon.",
                            NamedTextColor.RED
                    ));
                    return true;
                }

                Player target = getServer().getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage(Component.text("Игрок должен быть онлайн.", NamedTextColor.RED));
                    return true;
                }

                giveTalisman(target, type);
                String displayName = type.equals("dragon") ? "Драконий талисман" : "Талисман Ярости";
                target.sendMessage(Component.text(
                        "Ты получил " + displayName + "! Возьми его в левую руку.",
                        NamedTextColor.GREEN
                ));
                sender.sendMessage(Component.text(
                        displayName + " выдан игроку " + target.getName() + ".",
                        NamedTextColor.GREEN
                ));
                return true;
            }

            sender.sendMessage(Component.text(
                    "Использование: /talisman [fury] или /talisman give <игрок> [fury|dragon]",
                    NamedTextColor.RED
            ));
            return true;
        }

        @Override
        public List<String> onTabComplete(
                CommandSender sender,
                Command command,
                String alias,
                String[] args
        ) {
            List<String> suggestions = new ArrayList<>();

            if (args.length == 1) {
                suggestions.add("fury");
                if (sender.hasPermission("talisman.admin")) {
                    suggestions.add("give");
                }
            } else if (args.length == 2 && args[0].equalsIgnoreCase("give")
                    && sender.hasPermission("talisman.admin")) {
                getServer().getOnlinePlayers().stream()
                        .map(Player::getName)
                        .forEach(suggestions::add);
            } else if (args.length == 3 && args[0].equalsIgnoreCase("give")
                    && sender.hasPermission("talisman.admin")) {
                suggestions.add("fury");
                suggestions.add("dragon");
            }

            String prefix = args[args.length - 1].toLowerCase();
            return suggestions.stream()
                    .filter(value -> value.toLowerCase().startsWith(prefix))
                    .toList();
        }
    }
}
