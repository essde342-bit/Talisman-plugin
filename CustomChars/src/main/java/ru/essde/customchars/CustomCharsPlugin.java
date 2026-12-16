package ru.essde.customchars;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class CustomCharsPlugin extends JavaPlugin implements Listener {
    private NamespacedKey bookTypeKey;
    private NamespacedKey bookLevelKey;
    private NamespacedKey bulldozerLevelKey;
    private final Set<UUID> processingBreak = new HashSet<>();

    private static final String GUI_TITLE = ChatColor.DARK_AQUA + "Кастомные чары";
    private static final int LEFT_INPUT = 11;
    private static final int RIGHT_INPUT = 15;
    private static final int OUTPUT = 13;

    @Override
    public void onEnable() {
        bookTypeKey = new NamespacedKey(this, "book_type");
        bookLevelKey = new NamespacedKey(this, "book_level");
        bulldozerLevelKey = new NamespacedKey(this, "bulldozer_level");

        getServer().getPluginManager().registerEvents(this, this);
        if (getCommand("customchars") != null) {
            getCommand("customchars").setExecutor((sender, command, label, args) -> {
                if (args.length == 0 || args[0].equalsIgnoreCase("combine")) {
                    if (!(sender instanceof Player player)) {
                        sender.sendMessage("Эту команду может открыть только игрок.");
                        return true;
                    }
                    openCombineMenu(player);
                    return true;
                }

                if (args[0].equalsIgnoreCase("help")) {
                    sendHelp(sender);
                    return true;
                }

                if (args[0].equalsIgnoreCase("give")) {
                    if (!sender.hasPermission("customchars.admin")) {
                        sender.sendMessage("§cНедостаточно прав.");
                        return true;
                    }
                    if (args.length < 3 || args.length > 4) {
                        sender.sendMessage("§eИспользование: /customchars give <игрок> <чары> [уровень]");
                        return true;
                    }
                    Player target = Bukkit.getPlayerExact(args[1]);
                    if (target == null) {
                        sender.sendMessage("§cИгрок не найден или не в сети.");
                        return true;
                    }

                    String type = normalizeType(args[2]);
                    int level = defaultLevel(type);
                    if (type == null) {
                        sender.sendMessage("§cНеизвестные чары. Используй /customchars help.");
                        return true;
                    }
                    if (args.length == 4) {
                        try {
                            level = Integer.parseInt(args[3]);
                        } catch (NumberFormatException exception) {
                            sender.sendMessage("§cУровень должен быть числом.");
                            return true;
                        }
                    }
                    if (!validLevel(type, level)) {
                        sender.sendMessage("§cНедопустимый уровень для этих чар.");
                        return true;
                    }

                    ItemStack book = createBook(type, level);
                    Map<Integer, ItemStack> overflow = target.getInventory().addItem(book);
                    for (ItemStack item : overflow.values()) {
                        target.getWorld().dropItemNaturally(target.getLocation(), item);
                    }
                    sender.sendMessage("§aКнига " + displayName(type, level) + " выдана игроку §f" + target.getName());
                    target.sendMessage("§bТы получил книгу: " + displayName(type, level));
                    return true;
                }

                sendHelp(sender);
                return true;
            });
        }
        getLogger().info("CustomChars enabled.");
    }

    private void sendHelp(org.bukkit.command.CommandSender sender) {
        sender.sendMessage("§b§lCustomChars §7— команды");
        sender.sendMessage("§f/customchars §7— открыть объединение книг");
        sender.sendMessage("§f/customchars combine §7— открыть объединение книг");
        sender.sendMessage("§f/customchars give <игрок> bulldozer §7— Бульдозер 3x3");
        sender.sendMessage("§f/customchars give <игрок> bulldozer2 §7— Бульдозер II 6x6");
        sender.sendMessage("§f/customchars give <игрок> sharpness <1-7>");
        sender.sendMessage("§f/customchars give <игрок> unbreaking <1-5>");
        sender.sendMessage("§f/customchars give <игрок> protection <1-5>");
    }

    private String normalizeType(String input) {
        return switch (input.toLowerCase()) {
            case "bulldozer", "бульдозер" -> "bulldozer";
            case "bulldozer2", "bulldozer_2", "бульдозер2" -> "bulldozer2";
            case "sharpness", "острота" -> "sharpness";
            case "unbreaking", "durability", "прочность" -> "unbreaking";
            case "protection", "защита" -> "protection";
            default -> null;
        };
    }

    private int defaultLevel(String type) {
        if (type == null) return 1;
        return switch (type) {
            case "sharpness" -> 7;
            case "unbreaking", "protection" -> 5;
            case "bulldozer2" -> 2;
            default -> 1;
        };
    }

    private boolean validLevel(String type, int level) {
        return switch (type) {
            case "bulldozer" -> level == 1;
            case "bulldozer2" -> level == 2;
            case "sharpness" -> level >= 1 && level <= 7;
            case "unbreaking", "protection" -> level >= 1 && level <= 5;
            default -> false;
        };
    }

    private String displayName(String type, int level) {
        return switch (type) {
            case "bulldozer" -> "§6Бульдозер";
            case "bulldozer2" -> "§6Бульдозер II";
            case "sharpness" -> "§cОстрота " + roman(level);
            case "unbreaking" -> "§bПрочность " + roman(level);
            case "protection" -> "§aЗащита " + roman(level);
            default -> "§fКастомные чары";
        };
    }

    private String roman(int number) {
        return switch (number) {
            case 1 -> "I"; case 2 -> "II"; case 3 -> "III"; case 4 -> "IV";
            case 5 -> "V"; case 6 -> "VI"; case 7 -> "VII";
            default -> Integer.toString(number);
        };
    }

    private ItemStack createBook(String type, int level) {
        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK);
        ItemMeta meta = book.getItemMeta();
        meta.setDisplayName(ChatColor.translateAlternateColorCodes('&',
                displayName(type, level) + " &7(Кастомная книга)"));
        List<String> lore = new ArrayList<>();
        lore.add("§8CustomChars:" + type + ":" + level);
        lore.add("§7Используй на наковальне, чтобы применить чары.");
        if (type.equals("bulldozer")) lore.add("§7Копает область 3x3.");
        if (type.equals("bulldozer2")) lore.add("§7Копает область 6x6.");
        meta.setLore(lore);
        meta.getPersistentDataContainer().set(bookTypeKey, PersistentDataType.STRING, type);
        meta.getPersistentDataContainer().set(bookLevelKey, PersistentDataType.INTEGER, level);
        book.setItemMeta(meta);
        return book;
    }

    private BookData getBookData(ItemStack item) {
        if (item == null || item.getType() != Material.ENCHANTED_BOOK || !item.hasItemMeta()) return null;
        ItemMeta meta = item.getItemMeta();
        String type = meta.getPersistentDataContainer().get(bookTypeKey, PersistentDataType.STRING);
        Integer level = meta.getPersistentDataContainer().get(bookLevelKey, PersistentDataType.INTEGER);
        if (type == null || level == null || !validLevel(type, level)) return null;
        return new BookData(type, level);
    }

    private void openCombineMenu(Player player) {
        CombineHolder holder = new CombineHolder();
        Inventory inventory = Bukkit.createInventory(holder, 27, GUI_TITLE);
        holder.setInventory(inventory);

        ItemStack pane = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta paneMeta = pane.getItemMeta();
        paneMeta.setDisplayName(" ");
        pane.setItemMeta(paneMeta);
        for (int slot = 0; slot < 27; slot++) inventory.setItem(slot, pane);

        inventory.setItem(LEFT_INPUT, null);
        inventory.setItem(RIGHT_INPUT, null);
        inventory.setItem(OUTPUT, new ItemStack(Material.AIR));
        inventory.setItem(4, namedItem(Material.BOOK, "§bПоложи две одинаковые книги"));
        inventory.setItem(22, namedItem(Material.LIME_STAINED_GLASS_PANE, "§aНажми на результат, чтобы забрать"));
        player.openInventory(inventory);
    }

    private ItemStack namedItem(Material material, String name) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler
    public void onCombineClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof CombineHolder holder)) return;

        int raw = event.getRawSlot();
        if (raw >= top.getSize()) {
            if (event.isShiftClick()) event.setCancelled(true);
            return;
        }

        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;

        if (raw == LEFT_INPUT || raw == RIGHT_INPUT) {
            ItemStack cursor = event.getCursor();
            ItemStack existing = top.getItem(raw);
            if (!isEmpty(cursor) && getBookData(cursor) == null) {
                player.sendMessage("§cСюда можно класть только книги CustomChars.");
                return;
            }
            top.setItem(raw, isEmpty(cursor) ? null : cursor.clone());
            event.setCursor(isEmpty(existing) ? null : existing.clone());
            refreshCombineResult(top);
            return;
        }

        if (raw == OUTPUT) {
            ItemStack result = createCombinedBook(top.getItem(LEFT_INPUT), top.getItem(RIGHT_INPUT));
            if (result == null) {
                player.sendMessage("§cЭти книги нельзя объединить. Бульдозер не объединяется.");
                return;
            }
            takeOne(top, LEFT_INPUT);
            takeOne(top, RIGHT_INPUT);
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(result);
            for (ItemStack item : overflow.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), item);
            }
            refreshCombineResult(top);
        }
    }

    @EventHandler
    public void onCombineDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof CombineHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onCombineClose(InventoryCloseEvent event) {
        Inventory top = event.getInventory();
        if (!(top.getHolder() instanceof CombineHolder)) return;
        if (!(event.getPlayer() instanceof Player player)) return;

        for (int slot : new int[]{LEFT_INPUT, RIGHT_INPUT}) {
            ItemStack item = top.getItem(slot);
            if (isEmpty(item)) continue;
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(item);
            for (ItemStack leftover : overflow.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), leftover);
            }
            top.setItem(slot, null);
        }
    }

    private void refreshCombineResult(Inventory inventory) {
        ItemStack result = createCombinedBook(inventory.getItem(LEFT_INPUT), inventory.getItem(RIGHT_INPUT));
        inventory.setItem(OUTPUT, result == null ? new ItemStack(Material.AIR) : result);
    }

    private ItemStack createCombinedBook(ItemStack first, ItemStack second) {
        BookData a = getBookData(first);
        BookData b = getBookData(second);
        if (a == null || b == null || !a.type().equals(b.type())) return null;
        if (a.type().equals("bulldozer") || a.type().equals("bulldozer2")) return null;

        int max = a.type().equals("sharpness") ? 7 : 5;
        int level = a.level() == b.level() ? Math.min(max, a.level() + 1) : Math.max(a.level(), b.level());
        if (a.level() == max && b.level() == max) return null;
        return createBook(a.type(), level);
    }

    private void takeOne(Inventory inventory, int slot) {
        ItemStack item = inventory.getItem(slot);
        if (isEmpty(item)) return;
        if (item.getAmount() <= 1) inventory.setItem(slot, null);
        else item.setAmount(item.getAmount() - 1);
    }

    private boolean isEmpty(ItemStack item) {
        return item == null || item.getType().isAir();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        AnvilInventory inventory = event.getInventory();
        ItemStack base = inventory.getItem(0);
        ItemStack second = inventory.getItem(1);
        if (isEmpty(base) || isEmpty(second)) return;

        // Existing custom book application remains unchanged.
        BookData data = getBookData(second);
        if (data != null) {
            if (!canApply(base, data.type())) return;
            ItemStack result = applyBook(base, data);
            if (result != null) {
                event.setResult(result);
                inventory.setRepairCost(1);
            }
            return;
        }

        // Two matching armor pieces can now merge their existing enchantments.
        if (!isArmorItem(base.getType()) || base.getType() != second.getType()) return;
        ItemStack result = combineArmorEnchantments(base, second);
        if (result != null) {
            event.setResult(result);
            inventory.setRepairCost(1);
        }
    }

    private boolean isArmorItem(Material material) {
        String name = material.name();
        return name.endsWith("_HELMET") || name.endsWith("_CHESTPLATE")
                || name.endsWith("_LEGGINGS") || name.endsWith("_BOOTS")
                || material == Material.TURTLE_HELMET;
    }

    private ItemStack combineArmorEnchantments(ItemStack first, ItemStack second) {
        if (!isArmorItem(first.getType()) || first.getType() != second.getType()) return null;

        ItemStack result = first.clone();
        ItemMeta meta = result.getItemMeta();
        if (meta == null) return null;

        boolean changed = false;
        for (Map.Entry<Enchantment, Integer> entry : second.getEnchantments().entrySet()) {
            Enchantment enchantment = entry.getKey();
            int incomingLevel = entry.getValue();
            int currentLevel = meta.getEnchants().getOrDefault(enchantment, 0);

            // Do not introduce enchantments that cannot normally apply to this armor,
            // or enchantments that conflict with an enchantment already on the item.
            if (currentLevel <= 0 && !enchantment.canEnchantItem(first)) continue;
            if (hasEnchantmentConflict(meta, enchantment)) continue;

            int mergedLevel;
            if (currentLevel == incomingLevel && currentLevel > 0) {
                mergedLevel = Math.min(getCustomMergeLimit(enchantment), currentLevel + 1);
            } else {
                mergedLevel = Math.max(currentLevel, incomingLevel);
            }

            if (mergedLevel <= currentLevel) continue;
            meta.addEnchant(enchantment, mergedLevel, true);
            changed = true;
        }

        if (!changed) return null;
        updateArmorCustomLore(meta);
        result.setItemMeta(meta);
        return result;
    }

    private boolean hasEnchantmentConflict(ItemMeta meta, Enchantment incoming) {
        for (Enchantment existing : meta.getEnchants().keySet()) {
            if (!existing.equals(incoming) && existing.conflictsWith(incoming)) return true;
        }
        return false;
    }

    private int getCustomMergeLimit(Enchantment enchantment) {
        if (enchantment.equals(Enchantment.PROTECTION)
                || enchantment.equals(Enchantment.UNBREAKING)) return 5;
        if (enchantment.equals(Enchantment.SHARPNESS)) return 7;
        return enchantment.getMaxLevel();
    }

    private void updateArmorCustomLore(ItemMeta meta) {
        Map<Enchantment, Integer> enchantments = meta.getEnchants();
        List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
        lore.removeIf(line -> line.startsWith("§bCustomChars:")
                && (line.contains("Защита") || line.contains("Прочность")));

        int protection = enchantments.getOrDefault(Enchantment.PROTECTION, 0);
        if (protection > Enchantment.PROTECTION.getMaxLevel()) {
            lore.add("§bCustomChars: §aЗащита " + roman(protection));
        }

        int unbreaking = enchantments.getOrDefault(Enchantment.UNBREAKING, 0);
        if (unbreaking > Enchantment.UNBREAKING.getMaxLevel()) {
            lore.add("§bCustomChars: §bПрочность " + roman(unbreaking));
        }
        meta.setLore(lore);
    }

    private boolean canApply(ItemStack item, String type) {
        String name = item.getType().name();
        return switch (type) {
            case "bulldozer", "bulldozer2" -> name.endsWith("_PICKAXE");
            case "sharpness" -> name.endsWith("_SWORD") || name.endsWith("_AXE");
            case "unbreaking" -> item.getType().getMaxDurability() > 0;
            case "protection" -> name.endsWith("_HELMET") || name.endsWith("_CHESTPLATE")
                    || name.endsWith("_LEGGINGS") || name.endsWith("_BOOTS")
                    || item.getType() == Material.TURTLE_HELMET;
            default -> false;
        };
    }

    private ItemStack applyBook(ItemStack base, BookData data) {
        ItemStack result = base.clone();
        ItemMeta meta = result.getItemMeta();
        switch (data.type()) {
            case "bulldozer", "bulldozer2" -> {
                int level = data.type().equals("bulldozer2") ? 2 : 1;
                Integer old = meta.getPersistentDataContainer().get(bulldozerLevelKey, PersistentDataType.INTEGER);
                if (old != null && old >= level) return null;
                meta.getPersistentDataContainer().set(bulldozerLevelKey, PersistentDataType.INTEGER, level);
                addCustomLore(meta, "§bCustomChars: §6" + (level == 2 ? "Бульдозер II (6x6)" : "Бульдозер (3x3)"));
            }
            case "sharpness" -> {
                int old = result.getEnchantmentLevel(Enchantment.SHARPNESS);
                int level = mergedLevel(old, data.level(), 7);
                meta.removeEnchant(Enchantment.SHARPNESS);
                meta.addEnchant(Enchantment.SHARPNESS, level, true);
                addCustomLore(meta, "§bCustomChars: §cОстрота " + roman(level));
            }
            case "unbreaking" -> {
                int old = result.getEnchantmentLevel(Enchantment.UNBREAKING);
                int level = mergedLevel(old, data.level(), 5);
                meta.removeEnchant(Enchantment.UNBREAKING);
                meta.addEnchant(Enchantment.UNBREAKING, level, true);
                addCustomLore(meta, "§bCustomChars: §bПрочность " + roman(level));
            }
            case "protection" -> {
                int old = result.getEnchantmentLevel(Enchantment.PROTECTION);
                int level = mergedLevel(old, data.level(), 5);
                meta.removeEnchant(Enchantment.PROTECTION);
                meta.addEnchant(Enchantment.PROTECTION, level, true);
                addCustomLore(meta, "§bCustomChars: §aЗащита " + roman(level));
            }
            default -> { return null; }
        }
        result.setItemMeta(meta);
        return result;
    }

    private int mergedLevel(int oldLevel, int bookLevel, int max) {
        if (oldLevel <= 0) return bookLevel;
        int merged = oldLevel == bookLevel ? oldLevel + 1 : Math.max(oldLevel, bookLevel);
        return Math.min(max, merged);
    }

    private void addCustomLore(ItemMeta meta, String line) {
        List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
        lore.removeIf(existing -> existing.startsWith("§bCustomChars:"));
        lore.add(line);
        meta.setLore(lore);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBulldozerBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        if (processingBreak.contains(uuid)) return;

        ItemStack tool = player.getInventory().getItemInMainHand();
        if (!tool.getType().name().endsWith("_PICKAXE") || !tool.hasItemMeta()) return;

        Integer level = tool.getItemMeta().getPersistentDataContainer()
                .get(bulldozerLevelKey, PersistentDataType.INTEGER);
        if (level == null || level < 1) return;

        int size = level >= 2 ? 6 : 3;
        Block origin = event.getBlock();
        float yaw = player.getLocation().getYaw();
        float pitch = player.getLocation().getPitch();

        int absX = Math.abs((int) Math.round(-Math.sin(Math.toRadians(yaw)) * Math.cos(Math.toRadians(pitch)) * 100));
        int absY = Math.abs((int) Math.round(-Math.sin(Math.toRadians(pitch)) * 100));
        int absZ = Math.abs((int) Math.round(Math.cos(Math.toRadians(yaw)) * Math.cos(Math.toRadians(pitch)) * 100));

        processingBreak.add(uuid);
        try {
            int min = -(size / 2);
            int max = min + size - 1;
            for (int a = min; a <= max; a++) {
                for (int b = min; b <= max; b++) {
                    if (a == 0 && b == 0) continue;

                    int dx = 0, dy = 0, dz = 0;
                    if (absY >= absX && absY >= absZ) {
                        dx = a; dz = b;          // Looking mostly up/down: horizontal XZ plane.
                    } else if (absX >= absZ) {
                        dy = a; dz = b;          // Looking mostly east/west: YZ plane.
                    } else {
                        dx = a; dy = b;          // Looking mostly north/south: XY plane.
                    }

                    Block target = origin.getRelative(dx, dy, dz);
                    if (target.getY() < target.getWorld().getMinHeight()
                            || target.getY() >= target.getWorld().getMaxHeight()
                            || target.getType().isAir()
                            || target.isLiquid()
                            || target.getType().getHardness() < 0
                            || target.getState() instanceof TileState) {
                        continue;
                    }

                    BlockBreakEvent extra = new BlockBreakEvent(target, player);
                    Bukkit.getPluginManager().callEvent(extra);
                    if (extra.isCancelled()) continue;

                    ItemStack currentTool = player.getInventory().getItemInMainHand();
                    if (currentTool.getType().isAir()) break;
                    boolean broken = target.breakNaturally(currentTool);
                    if (broken && player.getGameMode() != org.bukkit.GameMode.CREATIVE) {
                        damageToolOnce(player, currentTool);
                    }
                }
            }
        } finally {
            processingBreak.remove(uuid);
        }
    }

    private void damageToolOnce(Player player, ItemStack tool) {
        if (tool.getType().getMaxDurability() <= 0 || !tool.hasItemMeta()) return;
        int unbreaking = tool.getEnchantmentLevel(Enchantment.UNBREAKING);
        if (unbreaking > 0 && ThreadLocalRandom.current().nextInt(unbreaking + 1) != 0) return;

        ItemMeta meta = tool.getItemMeta();
        if (!(meta instanceof Damageable damageable)) return;
        int newDamage = damageable.getDamage() + 1;
        if (newDamage >= tool.getType().getMaxDurability()) {
            player.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
            player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_ITEM_BREAK, 1.0f, 1.0f);
            return;
        }
        damageable.setDamage(newDamage);
        tool.setItemMeta(meta);
    }

    private static final class BookData {
        private final String type;
        private final int level;
        private BookData(String type, int level) {
            this.type = type;
            this.level = level;
        }
        String type() { return type; }
        int level() { return level; }
    }

    private static final class CombineHolder implements InventoryHolder {
        private Inventory inventory;
        void setInventory(Inventory inventory) { this.inventory = inventory; }
        @Override public Inventory getInventory() { return inventory; }
    }
}
