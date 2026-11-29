package ru.essde.hazmatsuit;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.EquippableComponent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class HazmatSuitPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    private NamespacedKey hazmatKey;
    private NamespacedKey visualPieceKey;
    private NamespacedKey equipmentAssetKey;
    private final Map<UUID, ArmorBackup> backups = new HashMap<>();
    private File backupFile;
    private YamlConfiguration backupData;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        hazmatKey = new NamespacedKey(this, "hazmat_suit");
        visualPieceKey = new NamespacedKey(this, "hazmat_visual_piece");
        equipmentAssetKey = new NamespacedKey("rustweapons", "hazmat");

        loadBackups();
        Bukkit.getPluginManager().registerEvents(this, this);

        if (getCommand("hazmat") != null) {
            getCommand("hazmat").setExecutor(this);
            getCommand("hazmat").setTabCompleter(this);
        }

        // Keep the visual helper pieces synchronized with the single chest-slot suit.
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                synchronizeSuit(player);
            }
        }, 1L, 2L);

        getLogger().info("HazmatSuit visual equipment enabled for Paper 1.21.4.");
    }

    @Override
    public void onDisable() {
        saveBackupData();
    }

    public ItemStack createHazmatSuit() {
        ItemStack item = new ItemStack(Material.LEATHER_CHESTPLATE);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text("Антирадиационный костюм", NamedTextColor.GOLD)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("ХАЗМАТ", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false),
                Component.text("Полный внешний вид при надевании", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Надень в слот нагрудника", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)
        ));
        meta.setItemModel(equipmentAssetKey);
        meta.setUnbreakable(true);
        meta.getPersistentDataContainer().set(hazmatKey, PersistentDataType.BYTE, (byte) 1);
        applyEquipmentModel(meta, EquipmentSlot.CHEST);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createVisualPiece(Material material, EquipmentSlot slot) {
        ItemStack piece = new ItemStack(material);
        ItemMeta meta = piece.getItemMeta();
        meta.displayName(Component.text("Хазмат", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        meta.setItemModel(equipmentAssetKey);
        meta.setUnbreakable(true);
        meta.getPersistentDataContainer().set(visualPieceKey, PersistentDataType.BYTE, (byte) 1);
        applyEquipmentModel(meta, slot);
        piece.setItemMeta(meta);
        return piece;
    }

    private void applyEquipmentModel(ItemMeta meta, EquipmentSlot slot) {
        EquippableComponent equippable = meta.getEquippable();
        equippable.setSlot(slot);
        equippable.setModel(equipmentAssetKey);
        equippable.setSwappable(slot == EquipmentSlot.CHEST);
        equippable.setDispensable(false);
        equippable.setDamageOnHurt(false);
        meta.setEquippable(equippable);
    }

    public boolean isWearingHazmat(Player player) {
        return isHazmatItem(player.getInventory().getChestplate());
    }

    private boolean isHazmatItem(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        Byte marker = item.getItemMeta().getPersistentDataContainer().get(hazmatKey, PersistentDataType.BYTE);
        return marker != null && marker == (byte) 1;
    }

    private boolean isVisualPiece(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        Byte marker = item.getItemMeta().getPersistentDataContainer().get(visualPieceKey, PersistentDataType.BYTE);
        return marker != null && marker == (byte) 1;
    }

    /**
     * API for a future radiation plugin. A player wearing the suit receives zero
     * calculated radiation damage; this plugin does not create radiation itself.
     */
    public double getRadiationDamageAfterProtection(Player player, double incomingDamage) {
        if (incomingDamage <= 0) return incomingDamage;
        return isWearingHazmat(player) && getConfig().getBoolean("radiation.protection-enabled", true) ? 0.0 : incomingDamage;
    }

    private void synchronizeSuit(Player player) {
        UUID id = player.getUniqueId();
        PlayerInventory inventory = player.getInventory();

        if (isWearingHazmat(player)) {
            ArmorBackup backup = backups.get(id);
            if (backup == null) {
                backup = new ArmorBackup(
                        cloneOrNull(inventory.getHelmet()),
                        cloneOrNull(inventory.getLeggings()),
                        cloneOrNull(inventory.getBoots())
                );
                backups.put(id, backup);
                persistBackup(id, backup);
            }

            ensureVisualPiece(player, EquipmentSlot.HEAD, Material.LEATHER_HELMET);
            ensureVisualPiece(player, EquipmentSlot.LEGS, Material.LEATHER_LEGGINGS);
            ensureVisualPiece(player, EquipmentSlot.FEET, Material.LEATHER_BOOTS);
        } else {
            ArmorBackup backup = backups.remove(id);
            if (backup != null) {
                restoreSlot(player, EquipmentSlot.HEAD, backup.helmet);
                restoreSlot(player, EquipmentSlot.LEGS, backup.leggings);
                restoreSlot(player, EquipmentSlot.FEET, backup.boots);
                removeBackup(id);
            }
        }
    }

    private void ensureVisualPiece(Player player, EquipmentSlot slot, Material material) {
        ItemStack current = getSlot(player.getInventory(), slot);
        if (isVisualPiece(current)) return;

        if (current != null && !current.getType().isAir()) {
            giveOrDrop(player, current.clone());
        }
        setSlot(player.getInventory(), slot, createVisualPiece(material, slot));
    }

    private void restoreSlot(Player player, EquipmentSlot slot, ItemStack original) {
        ItemStack current = getSlot(player.getInventory(), slot);
        if (isVisualPiece(current) || current == null || current.getType().isAir()) {
            setSlot(player.getInventory(), slot, cloneOrNull(original));
        } else if (original != null && !original.getType().isAir()) {
            // Preserve anything the player somehow placed there while the suit was active.
            giveOrDrop(player, original.clone());
        }
    }

    private ItemStack getSlot(PlayerInventory inventory, EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> inventory.getHelmet();
            case LEGS -> inventory.getLeggings();
            case FEET -> inventory.getBoots();
            default -> null;
        };
    }

    private void setSlot(PlayerInventory inventory, EquipmentSlot slot, ItemStack item) {
        switch (slot) {
            case HEAD -> inventory.setHelmet(item);
            case LEGS -> inventory.setLeggings(item);
            case FEET -> inventory.setBoots(item);
            default -> { }
        }
    }

    private ItemStack cloneOrNull(ItemStack item) {
        return item == null || item.getType().isAir() ? null : item.clone();
    }

    private void giveOrDrop(Player player, ItemStack item) {
        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(item);
        for (ItemStack leftover : leftovers.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), leftover);
        }
    }

    private void loadBackups() {
        backupFile = new File(getDataFolder(), "armor-backups.yml");
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            getLogger().warning("Could not create plugin data folder.");
        }
        backupData = YamlConfiguration.loadConfiguration(backupFile);
        ConfigurationSection section = backupData.getConfigurationSection("players");
        if (section == null) return;

        for (String key : section.getKeys(false)) {
            try {
                UUID id = UUID.fromString(key);
                String path = "players." + key + ".";
                if (!backupData.getBoolean(path + "active", false)) continue;
                backups.put(id, new ArmorBackup(
                        cloneOrNull(backupData.getItemStack(path + "helmet")),
                        cloneOrNull(backupData.getItemStack(path + "leggings")),
                        cloneOrNull(backupData.getItemStack(path + "boots"))
                ));
            } catch (IllegalArgumentException ex) {
                getLogger().warning("Skipping invalid armor backup UUID: " + key);
            }
        }
    }

    private void persistBackup(UUID id, ArmorBackup backup) {
        String path = "players." + id + ".";
        backupData.set(path + "active", true);
        backupData.set(path + "helmet", cloneOrNull(backup.helmet));
        backupData.set(path + "leggings", cloneOrNull(backup.leggings));
        backupData.set(path + "boots", cloneOrNull(backup.boots));
        saveBackupData();
    }

    private void removeBackup(UUID id) {
        backupData.set("players." + id, null);
        saveBackupData();
    }

    private void saveBackupData() {
        if (backupData == null || backupFile == null) return;
        try {
            backupData.save(backupFile);
        } catch (IOException ex) {
            getLogger().severe("Could not save armor backups: " + ex.getMessage());
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (isVisualPiece(event.getCurrentItem()) || isVisualPiece(event.getCursor())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (isVisualPiece(event.getOldCursor())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Bukkit.getScheduler().runTask(this, () -> {
            if (event.getPlayer().isOnline()) synchronizeSuit(event.getPlayer());
        });
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        // Helper pieces are visual only and must not drop as separate loot items.
        event.getDrops().removeIf(this::isVisualPiece);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length < 2 || !args[0].equalsIgnoreCase("give")) {
            sender.sendMessage(Component.text("Использование: /hazmat give <игрок> [количество]", NamedTextColor.YELLOW));
            return true;
        }
        if (!sender.hasPermission("hazmatsuit.admin")) {
            sender.sendMessage(Component.text("Недостаточно прав.", NamedTextColor.RED));
            return true;
        }

        Player target = Bukkit.getPlayerExact(args[1]);
        int amount = 1;
        if (args.length >= 3) {
            try {
                amount = Integer.parseInt(args[2]);
            } catch (NumberFormatException ignored) {
                amount = -1;
            }
        }
        if (target == null || amount < 1 || amount > 64) {
            sender.sendMessage(Component.text("Игрок не найден или количество должно быть от 1 до 64.", NamedTextColor.RED));
            return true;
        }

        ItemStack suit = createHazmatSuit();
        suit.setAmount(amount);
        giveOrDrop(target, suit);
        sender.sendMessage(Component.text("Выдан хазмат игроку " + target.getName() + ".", NamedTextColor.GREEN));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("give");
        if (args.length == 2 && args[0].equalsIgnoreCase("give")) {
            String prefix = args[1].toLowerCase();
            return Bukkit.getOnlinePlayers().stream()
                    .map(Player::getName)
                    .filter(name -> name.toLowerCase().startsWith(prefix))
                    .toList();
        }
        return List.of();
    }

    private record ArmorBackup(ItemStack helmet, ItemStack leggings, ItemStack boots) { }
}
