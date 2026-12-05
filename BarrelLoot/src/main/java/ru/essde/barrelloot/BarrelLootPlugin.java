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
import org.bukkit.event.inventory.ClickType;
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
import java.util.*;

public final class BarrelLootPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private static final int GUI_SIZE = 54;
    private static final int ITEM_SLOTS = 45;
    private final Map<String, BarrelData> barrels = new LinkedHashMap<>();
    private final Map<UUID, Pending> pending = new HashMap<>();
    private final Random random = new Random();
    private File dataFile;

    @Override public void onEnable() {
        dataFile = new File(getDataFolder(), "barrels.yml");
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        loadData();
        Objects.requireNonNull(getCommand("barrelloot")).setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::refillDueBarrels, 20L, 20L);
        getLogger().info("BarrelLoot enabled. Loaded " + barrels.size() + " configured barrels.");
    }

    @Override public void onDisable() { saveData(); pending.clear(); }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("This command can only be used by a player.");
            return true;
        }
        if (!player.hasPermission("barrelloot.admin")) {
            player.sendMessage(msg("Недостаточно прав.", NamedTextColor.RED));
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("chance")) {
            applyPendingValue(player, args, false); return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("time")) {
            applyPendingValue(player, args, true); return true;
        }
        Block target = player.getTargetBlockExact(6);
        if (target == null || target.getType() != Material.BARREL) {
            player.sendMessage(msg("Смотри на бочку в пределах 6 блоков.", NamedTextColor.RED));
            return true;
        }
        String key = key(target);
        if (args.length > 0 && args[0].equalsIgnoreCase("remove")) {
            if (barrels.remove(key) == null) player.sendMessage(msg("Эта бочка не настроена.", NamedTextColor.RED));
            else { saveData(); player.sendMessage(msg("Настройки бочки удалены. Содержимое не затронуто.", NamedTextColor.GREEN)); }
            return true;
        }
        BarrelData data = barrels.computeIfAbsent(key, k -> new BarrelData(target.getWorld().getName(), target.getX(), target.getY(), target.getZ()));
        if (data.periodSeconds <= 0) data.periodSeconds = 3600;
        openEditor(player, data);
        return true;
    }

    private void openEditor(Player player, BarrelData data) {
        EditorHolder holder = new EditorHolder(data);
        Inventory inv = Bukkit.createInventory(holder, GUI_SIZE, Component.text("Настройка бочки"));
        holder.inventory = inv;
        for (int i = 0; i < Math.min(data.loot.size(), ITEM_SLOTS); i++) inv.setItem(i, display(data.loot.get(i)));
        inv.setItem(45, named(Material.CLOCK, "§eИнтервал обновления", List.of("§7Сейчас: §f" + duration(data.periodSeconds), "§7Нажми, чтобы изменить", "§8Обновление срабатывает даже на пустой бочке")));
        inv.setItem(49, named(Material.BOOK, "§bУправление лутом", List.of("§7Перетащи предмет на пустой слот", "§7SHIFT + ЛКМ по предмету — шанс", "§7ПКМ по предмету — удалить", "§7SHIFT + ЛКМ в инвентаре — добавить предмет", "§7Каждый предмет проверяется отдельно")));
        inv.setItem(53, named(Material.EMERALD_BLOCK, "§aСохранить", List.of("§7Настройки сохраняются автоматически")));
        player.openInventory(inv);
    }

    private ItemStack display(LootEntry entry) {
        ItemStack item = entry.item.clone();
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
            lore.add("§eШанс появления: " + entry.chance + "%");
            lore.add("§7SHIFT + ЛКМ — изменить шанс");
            lore.add("§7ПКМ — удалить");
            meta.setLore(lore); item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack named(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name); meta.setLore(lore); item.setItemMeta(meta);
        return item;
    }

    @EventHandler public void onInventoryClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof EditorHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() == null) return;
        if (event.getClickedInventory() == top) {
            int slot = event.getRawSlot();
            if (slot == 45) {
                pending.put(player.getUniqueId(), new Pending(holder.data, -1, true));
                player.closeInventory();
                player.sendMessage(msg("Введи /barrelloot time <секунды>. Например: /barrelloot time 3600", NamedTextColor.YELLOW));
                return;
            }
            if (slot >= 0 && slot < ITEM_SLOTS) {
                if (slot < holder.data.loot.size()) {
                    if (event.getClick() == ClickType.SHIFT_LEFT) {
                        pending.put(player.getUniqueId(), new Pending(holder.data, slot, false));
                        player.closeInventory();
                        player.sendMessage(msg("Введи /barrelloot chance <1-100>", NamedTextColor.YELLOW));
                    } else if (event.isRightClick()) {
                        holder.data.loot.remove(slot); saveData(); reopen(player, holder.data);
                    }
                } else {
                    ItemStack cursor = event.getCursor();
                    if (cursor != null && !cursor.getType().isAir()) {
                        if (holder.data.loot.size() >= ITEM_SLOTS) {
                            player.sendMessage(msg("Максимум 45 записей лута.", NamedTextColor.RED)); return;
                        }
                        holder.data.loot.add(new LootEntry(cursor.clone(), 100));
                        player.setItemOnCursor(null); saveData(); reopen(player, holder.data);
                    }
                }
            }
        } else if (event.getClickedInventory() == player.getInventory() && event.isShiftClick()) {
            ItemStack item = event.getCurrentItem();
            if (item == null || item.getType().isAir()) return;
            if (holder.data.loot.size() >= ITEM_SLOTS) {
                player.sendMessage(msg("Максимум 45 записей лута.", NamedTextColor.RED)); return;
            }
            holder.data.loot.add(new LootEntry(item.clone(), 100));
            player.getInventory().setItem(event.getSlot(), null);
            saveData(); reopen(player, holder.data);
        }
    }

    @EventHandler public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof EditorHolder) {
            for (int slot : event.getRawSlots()) if (slot < event.getView().getTopInventory().getSize()) {
                event.setCancelled(true); return;
            }
        }
    }

    private void reopen(Player player, BarrelData data) {
        Bukkit.getScheduler().runTask(this, () -> { if (player.isOnline()) openEditor(player, data); });
    }

    private void applyPendingValue(Player player, String[] args, boolean timer) {
        Pending p = pending.get(player.getUniqueId());
        if (p == null || p.timer != timer || args.length != 2) {
            player.sendMessage(msg(timer ? "Сначала нажми на часы в редакторе бочки." : "Сначала выбери предмет в редакторе.", NamedTextColor.RED)); return;
        }
        int value;
        try { value = Integer.parseInt(args[1]); } catch (NumberFormatException ex) {
            player.sendMessage(msg("Нужно указать целое число.", NamedTextColor.RED)); return;
        }
        if (timer) {
            if (value < 10 || value > 604800) { player.sendMessage(msg("Интервал: от 10 до 604800 секунд.", NamedTextColor.RED)); return; }
            p.data.periodSeconds = value;
            p.data.nextRefill = System.currentTimeMillis() + value * 1000L;
        } else {
            if (value < 1 || value > 100 || p.index < 0 || p.index >= p.data.loot.size()) {
                player.sendMessage(msg("Шанс должен быть от 1 до 100.", NamedTextColor.RED)); return;
            }
            p.data.loot.get(p.index).chance = value;
        }
        pending.remove(player.getUniqueId()); saveData();
        player.sendMessage(msg("Настройка сохранена.", NamedTextColor.GREEN));
        openEditor(player, p.data);
    }

    @EventHandler public void onBarrelUse(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) return;
        Block block = event.getClickedBlock();
        if (block.getType() != Material.BARREL) return;
        BarrelData data = barrels.get(key(block));
        if (data != null) refillIfDue(data);
    }

    @EventHandler public void onChunkLoad(ChunkLoadEvent event) {
        for (BarrelData data : barrels.values()) {
            if (!data.world.equals(event.getWorld().getName())) continue;
            if ((data.x >> 4) == event.getChunk().getX() && (data.z >> 4) == event.getChunk().getZ()) refillIfDue(data);
        }
    }

    @EventHandler public void onBreak(BlockBreakEvent event) {
        if (event.getBlock().getType() != Material.BARREL) return;
        if (barrels.remove(key(event.getBlock())) != null) saveData();
    }

    private void refillDueBarrels() {
        for (BarrelData data : barrels.values()) refillIfDue(data);
    }

    private void refillIfDue(BarrelData data) {
        if (data.nextRefill <= 0) {
            data.nextRefill = System.currentTimeMillis() + data.periodSeconds * 1000L;
            saveData(); return;
        }
        if (System.currentTimeMillis() < data.nextRefill) return;
        World world = Bukkit.getWorld(data.world);
        if (world == null) return;
        Block block = world.getBlockAt(data.x, data.y, data.z);
        if (block.getType() != Material.BARREL) { barrels.remove(key(data)); saveData(); return; }
        Barrel barrel = (Barrel) block.getState();
        Inventory inventory = barrel.getInventory();
        inventory.clear();
        List<ItemStack> rolled = new ArrayList<>();
        for (LootEntry entry : data.loot) {
            if (random.nextInt(100) < entry.chance) rolled.add(entry.item.clone());
        }
        Collections.shuffle(rolled, random);
        for (ItemStack item : rolled) {
            Map<Integer, ItemStack> leftovers = inventory.addItem(item);
            for (ItemStack extra : leftovers.values()) world.dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), extra);
        }
        data.nextRefill = System.currentTimeMillis() + data.periodSeconds * 1000L;
        saveData();
    }

    private String key(Block block) { return block.getWorld().getName() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ(); }
    private String key(BarrelData d) { return d.world + ":" + d.x + ":" + d.y + ":" + d.z; }
    private String duration(long seconds) {
        long h = seconds / 3600, m = (seconds % 3600) / 60, s = seconds % 60;
        if (h > 0) return h + " ч " + m + " мин";
        if (m > 0) return m + " мин " + s + " сек";
        return s + " сек";
    }
    private Component msg(String text, NamedTextColor color) { return Component.text(text, color); }

    private void loadData() {
        if (!dataFile.exists()) return;
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection section = cfg.getConfigurationSection("barrels");
        if (section == null) return;
        for (String id : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(id);
            if (s == null) continue;
            BarrelData d = new BarrelData(s.getString("world", "world"), s.getInt("x"), s.getInt("y"), s.getInt("z"));
            d.periodSeconds = s.getInt("period", 3600);
            d.nextRefill = s.getLong("next-refill", 0L);
            for (Object obj : s.getList("loot", Collections.emptyList())) {
                if (obj instanceof Map<?, ?> map) {
                    Object item = map.get("item");
                    int chance = map.get("chance") instanceof Number n ? n.intValue() : 100;
                    if (item instanceof ItemStack stack && !stack.getType().isAir()) d.loot.add(new LootEntry(stack, Math.max(1, Math.min(100, chance))));
                }
            }
            barrels.put(key(d), d);
        }
    }

    private void saveData() {
        YamlConfiguration cfg = new YamlConfiguration();
        for (BarrelData d : barrels.values()) {
            String id = UUID.nameUUIDFromBytes(key(d).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
            String base = "barrels." + id + ".";
            cfg.set(base + "world", d.world); cfg.set(base + "x", d.x); cfg.set(base + "y", d.y); cfg.set(base + "z", d.z);
            cfg.set(base + "period", d.periodSeconds); cfg.set(base + "next-refill", d.nextRefill);
            List<Map<String, Object>> loot = new ArrayList<>();
            for (LootEntry entry : d.loot) {
                Map<String, Object> row = new HashMap<>(); row.put("item", entry.item); row.put("chance", entry.chance); loot.add(row);
            }
            cfg.set(base + "loot", loot);
        }
        try { cfg.save(dataFile); } catch (IOException ex) { getLogger().severe("Could not save barrels.yml: " + ex.getMessage()); }
    }

    private static final class BarrelData {
        final String world; final int x, y, z;
        final List<LootEntry> loot = new ArrayList<>();
        int periodSeconds = 3600;
        long nextRefill;
        BarrelData(String world, int x, int y, int z) { this.world = world; this.x = x; this.y = y; this.z = z; }
    }
    private static final class LootEntry {
        final ItemStack item; int chance;
        LootEntry(ItemStack item, int chance) { this.item = item.clone(); this.chance = chance; }
    }
    private record Pending(BarrelData data, int index, boolean timer) {}
    private static final class EditorHolder implements InventoryHolder {
        final BarrelData data; Inventory inventory;
        EditorHolder(BarrelData data) { this.data = data; }
        @Override public Inventory getInventory() { return inventory; }
    }
}
