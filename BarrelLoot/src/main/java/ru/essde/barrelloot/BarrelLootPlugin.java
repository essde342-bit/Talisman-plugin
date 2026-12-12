package ru.essde.barrelloot;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Barrel;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;

public final class BarrelLootPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private static final int LOOT_SLOTS = 45;
    private static final int DEFAULT_PERIOD_SECONDS = 3600;

    private final Map<String, BarrelData> barrels = new LinkedHashMap<>();
    private final Random random = new Random();
    private File dataFile;

    @Override
    public void onEnable() {
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            getLogger().severe("Could not create plugin data folder.");
        }
        dataFile = new File(getDataFolder(), "barrels.yml");
        loadData();

        Objects.requireNonNull(getCommand("barrelloot"), "barrelloot command missing").setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::refillDueBarrels, 20L, 20L);
        getLogger().info("BarrelLoot enabled. Loaded " + barrels.size() + " configured barrels.");
    }

    @Override
    public void onDisable() {
        saveData();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("This command can only be used by a player.");
            return true;
        }
        if (!player.hasPermission("barrelloot.admin")) {
            player.sendMessage(msg("Недостаточно прав.", NamedTextColor.RED));
            return true;
        }

        Block target = player.getTargetBlockExact(6);
        if (target == null || target.getType() != Material.BARREL) {
            player.sendMessage(msg("Посмотри на бочку в пределах 6 блоков и снова введи /barrelloot.", NamedTextColor.RED));
            return true;
        }

        String key = key(target);
        BarrelData data = barrels.get(key);
        if (data == null) {
            data = new BarrelData(target.getWorld().getName(), target.getX(), target.getY(), target.getZ());
            barrels.put(key, data);
            saveData();
        }

        openMainMenu(player, data);
        return true;
    }

    // Главная панель конкретной бочки.
    private void openMainMenu(Player player, BarrelData data) {
        MainMenuHolder holder = new MainMenuHolder(data);
        Inventory inventory = Bukkit.createInventory(holder, 27, Component.text("Настройка бочки"));
        holder.inventory = inventory;

        inventory.setItem(10, named(Material.CHEST, "§aСодержимое бочки", List.of(
                "§7Добавить предметы и настроить их шансы.",
                "§eНажми, чтобы открыть редактор."
        )));
        inventory.setItem(13, named(Material.CLOCK, "§eИнтервал обновления", List.of(
                "§7Сейчас: §f" + duration(data.periodSeconds),
                "§7Выбрать готовый интервал или",
                "§7настроить его кнопками."
        )));
        inventory.setItem(16, named(Material.EMERALD_BLOCK, "§aОбновить содержимое сейчас", List.of(
                "§7Немедленно сгенерировать новый лут.",
                "§7Следующее обновление будет по таймеру."
        )));
        inventory.setItem(22, named(Material.BARRIER, "§cУдалить настройки бочки", List.of(
                "§7Отключить систему лута для этой бочки.",
                "§7Сам блок и его текущее содержимое не удаляются."
        )));

        player.openInventory(inventory);
    }

    // Редактор предметов: предметы можно копировать из инвентаря shift-кликом
    // либо положить курсорный предмет на пустой слот.
    private void openLootEditor(Player player, BarrelData data) {
        LootEditorHolder holder = new LootEditorHolder(data);
        Inventory inventory = Bukkit.createInventory(holder, 54, Component.text("Лут бочки"));
        holder.inventory = inventory;

        for (int i = 0; i < Math.min(data.loot.size(), LOOT_SLOTS); i++) {
            inventory.setItem(i, display(data.loot.get(i)));
        }

        inventory.setItem(45, named(Material.ARROW, "§eНазад", List.of("§7Вернуться к настройкам бочки.")));
        inventory.setItem(49, named(Material.BOOK, "§bКак добавить предмет", List.of(
                "§7SHIFT + ЛКМ по предмету в своём инвентаре — добавить копию.",
                "§7Или возьми предмет на курсор и нажми пустой слот сверху.",
                "§7ЛКМ по добавленному предмету — настроить шанс.",
                "§7Предмет из твоего инвентаря не пропадает."
        )));
        inventory.setItem(53, named(Material.LIME_DYE, "§aГотово", List.of("§7Изменения сохраняются автоматически.")));

        player.openInventory(inventory);
    }

    private void openChanceMenu(Player player, BarrelData data, int index) {
        if (index < 0 || index >= data.loot.size()) {
            openLootEditor(player, data);
            return;
        }

        ChanceHolder holder = new ChanceHolder(data, index);
        Inventory inventory = Bukkit.createInventory(holder, 27, Component.text("Шанс предмета"));
        holder.inventory = inventory;

        inventory.setItem(4, display(data.loot.get(index)));
        inventory.setItem(10, named(Material.RED_DYE, "§c−10%", List.of("§7Уменьшить шанс на 10.")));
        inventory.setItem(11, named(Material.REDSTONE, "§c−1%", List.of("§7Уменьшить шанс на 1.")));
        inventory.setItem(15, named(Material.LIME_DYE, "§a+1%", List.of("§7Увеличить шанс на 1.")));
        inventory.setItem(16, named(Material.EMERALD, "§a+10%", List.of("§7Увеличить шанс на 10.")));

        inventory.setItem(19, named(Material.PAPER, "§fУстановить 25%", List.of("§7Быстрая настройка.")));
        inventory.setItem(20, named(Material.PAPER, "§fУстановить 50%", List.of("§7Быстрая настройка.")));
        inventory.setItem(21, named(Material.PAPER, "§fУстановить 75%", List.of("§7Быстрая настройка.")));
        inventory.setItem(23, named(Material.PAPER, "§fУстановить 100%", List.of("§7Предмет будет выпадать всегда.")));
        inventory.setItem(18, named(Material.ARROW, "§eНазад к луту", List.of()));
        inventory.setItem(22, named(Material.BARRIER, "§cУдалить этот предмет", List.of("§7Убрать предмет из таблицы лута.")));

        player.openInventory(inventory);
    }

    private void openTimerMenu(Player player, BarrelData data) {
        TimerHolder holder = new TimerHolder(data);
        Inventory inventory = Bukkit.createInventory(holder, 36, Component.text("Таймер бочки"));
        holder.inventory = inventory;

        inventory.setItem(4, named(Material.CLOCK, "§eТекущий интервал: " + duration(data.periodSeconds), List.of(
                "§7До следующего обновления: " + remaining(data.nextRefill)
        )));

        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22};
        int[] seconds = {60, 300, 600, 900, 1800, 3600, 7200, 10800, 21600, 43200, 86400};
        for (int i = 0; i < slots.length; i++) {
            inventory.setItem(slots[i], named(Material.CLOCK, "§f" + duration(seconds[i]),
                    List.of("§7Установить интервал обновления.")));
        }

        inventory.setItem(27, named(Material.RED_DYE, "§c−10 минут", List.of("§7Изменить текущий интервал.")));
        inventory.setItem(28, named(Material.REDSTONE, "§c−1 минута", List.of("§7Изменить текущий интервал.")));
        inventory.setItem(31, named(Material.ARROW, "§eНазад", List.of("§7Вернуться к настройкам бочки.")));
        inventory.setItem(32, named(Material.LIME_DYE, "§a+1 минута", List.of("§7Изменить текущий интервал.")));
        inventory.setItem(33, named(Material.EMERALD, "§a+10 минут", List.of("§7Изменить текущий интервал.")));

        player.openInventory(inventory);
    }

    private ItemStack display(LootEntry entry) {
        ItemStack item = entry.item.clone();
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
            lore.add("§8");
            lore.add("§eШанс появления: §f" + entry.chance + "%");
            item.setItemMeta(meta);
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack named(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private void setChance(Player player, ChanceHolder holder, int value) {
        if (holder.index < 0 || holder.index >= holder.data.loot.size()) {
            openLootEditor(player, holder.data);
            return;
        }
        holder.data.loot.get(holder.index).chance = Math.max(1, Math.min(100, value));
        saveData();
        openChanceMenu(player, holder.data, holder.index);
    }

    private void setPeriod(Player player, BarrelData data, int seconds) {
        data.periodSeconds = Math.max(10, Math.min(604800, seconds));
        data.nextRefill = System.currentTimeMillis() + data.periodSeconds * 1000L;
        saveData();
        openTimerMenu(player, data);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        InventoryHolder holder = top.getHolder();
        if (!(holder instanceof MainMenuHolder)
                && !(holder instanceof LootEditorHolder)
                && !(holder instanceof ChanceHolder)
                && !(holder instanceof TimerHolder)) {
            return;
        }

        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() == null) {
            return;
        }

        if (holder instanceof MainMenuHolder menu) {
            if (event.getClickedInventory() != top) return;
            switch (event.getRawSlot()) {
                case 10 -> openLootEditor(player, menu.data);
                case 13 -> openTimerMenu(player, menu.data);
                case 16 -> {
                    if (menu.data.loot.isEmpty()) {
                        player.sendMessage(msg("Сначала добавь предметы в редактор лута.", NamedTextColor.RED));
                    } else {
                        fillBarrel(menu.data);
                        player.sendMessage(msg("Содержимое бочки обновлено.", NamedTextColor.GREEN));
                    }
                    openMainMenu(player, menu.data);
                }
                case 22 -> {
                    barrels.remove(key(menu.data));
                    saveData();
                    player.closeInventory();
                    player.sendMessage(msg("Настройки бочки удалены. Сам блок не затронут.", NamedTextColor.GREEN));
                }
                default -> { }
            }
            return;
        }

        if (holder instanceof LootEditorHolder editor) {
            if (event.getClickedInventory() == top) {
                int slot = event.getRawSlot();
                if (slot == 45) {
                    openMainMenu(player, editor.data);
                    return;
                }
                if (slot == 53) {
                    player.closeInventory();
                    player.sendMessage(msg("Редактор закрыт. Все изменения сохранены.", NamedTextColor.GREEN));
                    return;
                }
                if (slot < 0 || slot >= LOOT_SLOTS) return;

                if (slot < editor.data.loot.size()) {
                    openChanceMenu(player, editor.data, slot);
                } else {
                    ItemStack cursor = event.getCursor();
                    if (cursor != null && !cursor.getType().isAir()) {
                        if (editor.data.loot.size() >= LOOT_SLOTS) {
                            player.sendMessage(msg("Достигнут лимит в 45 предметов.", NamedTextColor.RED));
                            return;
                        }
                        editor.data.loot.add(new LootEntry(cursor.clone(), 100));
                        saveData();
                        openLootEditor(player, editor.data);
                    }
                }
            } else if (event.getClickedInventory() == player.getInventory() && event.isShiftClick()) {
                ItemStack selected = event.getCurrentItem();
                if (selected == null || selected.getType().isAir()) return;
                if (editor.data.loot.size() >= LOOT_SLOTS) {
                    player.sendMessage(msg("Достигнут лимит в 45 предметов.", NamedTextColor.RED));
                    return;
                }
                editor.data.loot.add(new LootEntry(selected.clone(), 100));
                saveData();
                openLootEditor(player, editor.data);
            }
            return;
        }

        if (holder instanceof ChanceHolder chance) {
            if (event.getClickedInventory() != top) return;
            switch (event.getRawSlot()) {
                case 10 -> setChance(player, chance, chance.data.loot.get(chance.index).chance - 10);
                case 11 -> setChance(player, chance, chance.data.loot.get(chance.index).chance - 1);
                case 15 -> setChance(player, chance, chance.data.loot.get(chance.index).chance + 1);
                case 16 -> setChance(player, chance, chance.data.loot.get(chance.index).chance + 10);
                case 18 -> openLootEditor(player, chance.data);
                case 19 -> setChance(player, chance, 25);
                case 20 -> setChance(player, chance, 50);
                case 21 -> setChance(player, chance, 75);
                case 22 -> {
                    if (chance.index >= 0 && chance.index < chance.data.loot.size()) {
                        chance.data.loot.remove(chance.index);
                        saveData();
                    }
                    openLootEditor(player, chance.data);
                }
                case 23 -> setChance(player, chance, 100);
                default -> { }
            }
            return;
        }

        if (holder instanceof TimerHolder timer) {
            if (event.getClickedInventory() != top) return;
            int slot = event.getRawSlot();
            int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22};
            int[] seconds = {60, 300, 600, 900, 1800, 3600, 7200, 10800, 21600, 43200, 86400};
            for (int i = 0; i < slots.length; i++) {
                if (slot == slots[i]) {
                    setPeriod(player, timer.data, seconds[i]);
                    return;
                }
            }
            switch (slot) {
                case 27 -> setPeriod(player, timer.data, timer.data.periodSeconds - 600);
                case 28 -> setPeriod(player, timer.data, timer.data.periodSeconds - 60);
                case 31 -> openMainMenu(player, timer.data);
                case 32 -> setPeriod(player, timer.data, timer.data.periodSeconds + 60);
                case 33 -> setPeriod(player, timer.data, timer.data.periodSeconds + 600);
                default -> { }
            }
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (!(holder instanceof MainMenuHolder)
                && !(holder instanceof LootEditorHolder)
                && !(holder instanceof ChanceHolder)
                && !(holder instanceof TimerHolder)) {
            return;
        }
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot < event.getView().getTopInventory().getSize()) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler
    public void onBarrelUse(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) return;
        Block block = event.getClickedBlock();
        if (block.getType() != Material.BARREL) return;
        BarrelData data = barrels.get(key(block));
        if (data != null) refillIfDue(data);
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        for (BarrelData data : new ArrayList<>(barrels.values())) {
            if (!data.world.equals(event.getWorld().getName())) continue;
            if ((data.x >> 4) == event.getChunk().getX() && (data.z >> 4) == event.getChunk().getZ()) {
                refillIfDue(data);
            }
        }
    }

    @EventHandler
    public void onBreak(BlockBreakEvent event) {
        if (event.getBlock().getType() != Material.BARREL) return;
        if (barrels.remove(key(event.getBlock())) != null) saveData();
    }

    private void refillDueBarrels() {
        for (BarrelData data : new ArrayList<>(barrels.values())) {
            refillIfDue(data);
        }
    }

    private void refillIfDue(BarrelData data) {
        if (data.loot.isEmpty()) return;
        if (data.nextRefill <= 0 || System.currentTimeMillis() >= data.nextRefill) {
            fillBarrel(data);
        }
    }

    private void fillBarrel(BarrelData data) {
        if (data.loot.isEmpty()) return;
        World world = Bukkit.getWorld(data.world);
        if (world == null || !world.isChunkLoaded(data.x >> 4, data.z >> 4)) return;

        Block block = world.getBlockAt(data.x, data.y, data.z);
        if (block.getType() != Material.BARREL) {
            barrels.remove(key(data));
            saveData();
            return;
        }

        Barrel barrel = (Barrel) block.getState();
        Inventory inventory = barrel.getInventory();
        inventory.clear();

        List<ItemStack> rolled = new ArrayList<>();
        for (LootEntry entry : data.loot) {
            if (random.nextInt(100) < entry.chance) {
                rolled.add(entry.item.clone());
            }
        }
        Collections.shuffle(rolled, random);
        for (ItemStack item : rolled) {
            Map<Integer, ItemStack> leftovers = inventory.addItem(item);
            for (ItemStack extra : leftovers.values()) {
                world.dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), extra);
            }
        }

        data.nextRefill = System.currentTimeMillis() + data.periodSeconds * 1000L;
        saveData();
    }

    private String key(Block block) {
        return block.getWorld().getName() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ();
    }

    private String key(BarrelData data) {
        return data.world + ":" + data.x + ":" + data.y + ":" + data.z;
    }

    private String duration(long seconds) {
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long remaining = seconds % 60;
        if (hours > 0) return hours + " ч " + minutes + " мин";
        if (minutes > 0) return minutes + " мин " + remaining + " сек";
        return remaining + " сек";
    }

    private String remaining(long timestamp) {
        if (timestamp <= 0) return "§aожидает первого заполнения";
        long seconds = Math.max(0, (timestamp - System.currentTimeMillis()) / 1000L);
        return duration(seconds);
    }

    private Component msg(String text, NamedTextColor color) {
        return Component.text(text, color);
    }

    private void loadData() {
        if (!dataFile.exists()) return;
        YamlConfiguration config = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection section = config.getConfigurationSection("barrels");
        if (section == null) return;

        for (String id : section.getKeys(false)) {
            ConfigurationSection stored = section.getConfigurationSection(id);
            if (stored == null) continue;

            BarrelData data = new BarrelData(
                    stored.getString("world", "world"),
                    stored.getInt("x"),
                    stored.getInt("y"),
                    stored.getInt("z")
            );
            data.periodSeconds = Math.max(10, Math.min(604800, stored.getInt("period", DEFAULT_PERIOD_SECONDS)));
            data.nextRefill = stored.getLong("next-refill", 0L);

            for (Object object : stored.getList("loot", Collections.emptyList())) {
                if (!(object instanceof Map<?, ?> map)) continue;
                Object itemObject = map.get("item");
                int chance = map.get("chance") instanceof Number number ? number.intValue() : 100;
                if (itemObject instanceof ItemStack item && !item.getType().isAir()) {
                    data.loot.add(new LootEntry(item, Math.max(1, Math.min(100, chance))));
                }
            }
            barrels.put(key(data), data);
        }
    }

    private void saveData() {
        YamlConfiguration config = new YamlConfiguration();
        for (BarrelData data : barrels.values()) {
            String id = UUID.nameUUIDFromBytes(key(data).getBytes(StandardCharsets.UTF_8)).toString();
            String base = "barrels." + id + ".";
            config.set(base + "world", data.world);
            config.set(base + "x", data.x);
            config.set(base + "y", data.y);
            config.set(base + "z", data.z);
            config.set(base + "period", data.periodSeconds);
            config.set(base + "next-refill", data.nextRefill);

            List<Map<String, Object>> loot = new ArrayList<>();
            for (LootEntry entry : data.loot) {
                Map<String, Object> row = new HashMap<>();
                row.put("item", entry.item);
                row.put("chance", entry.chance);
                loot.add(row);
            }
            config.set(base + "loot", loot);
        }

        try {
            config.save(dataFile);
        } catch (IOException exception) {
            getLogger().severe("Could not save barrels.yml: " + exception.getMessage());
        }
    }

    private static final class BarrelData {
        private final String world;
        private final int x;
        private final int y;
        private final int z;
        private final List<LootEntry> loot = new ArrayList<>();
        private int periodSeconds = DEFAULT_PERIOD_SECONDS;
        private long nextRefill;

        private BarrelData(String world, int x, int y, int z) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    private static final class LootEntry {
        private final ItemStack item;
        private int chance;

        private LootEntry(ItemStack item, int chance) {
            this.item = item.clone();
            this.chance = Math.max(1, Math.min(100, chance));
        }
    }

    private static final class MainMenuHolder implements InventoryHolder {
        private final BarrelData data;
        private Inventory inventory;

        private MainMenuHolder(BarrelData data) {
            this.data = data;
        }

        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class LootEditorHolder implements InventoryHolder {
        private final BarrelData data;
        private Inventory inventory;

        private LootEditorHolder(BarrelData data) {
            this.data = data;
        }

        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class ChanceHolder implements InventoryHolder {
        private final BarrelData data;
        private final int index;
        private Inventory inventory;

        private ChanceHolder(BarrelData data, int index) {
            this.data = data;
            this.index = index;
        }

        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class TimerHolder implements InventoryHolder {
        private final BarrelData data;
        private Inventory inventory;

        private TimerHolder(BarrelData data) {
            this.data = data;
        }

        @Override public Inventory getInventory() { return inventory; }
    }
}
