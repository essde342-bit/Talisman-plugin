package ru.essde.barrelloot;

import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Barrel;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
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
import java.util.*;

public final class BarrelLootPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private static final int SIZE = 27;
    private static final int MAX_PERIOD = 604800;
    private final Map<String, BarrelData> byName = new LinkedHashMap<>();
    private final Map<String, BarrelData> byLocation = new HashMap<>();
    private final Map<String, ArmorStand> holograms = new HashMap<>();
    private final Random random = new Random();
    private File dataFile;

    @Override
    public void onEnable() {
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            getLogger().severe("Could not create BarrelLoot data directory.");
        }
        dataFile = new File(getDataFolder(), "barrels.yml");
        loadData();
        Objects.requireNonNull(getCommand("barrelloot")).setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        removeOldHolograms();
        for (BarrelData data : byName.values()) {
            refreshHologram(data);
        }
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 20L, 20L);
        getLogger().info("BarrelLoot 1.2.0 loaded: " + byName.size() + " barrels.");
    }

    @Override
    public void onDisable() {
        saveData();
        for (ArmorStand stand : holograms.values()) {
            if (stand != null && stand.isValid()) stand.remove();
        }
        holograms.clear();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("This command can only be used by a player.");
            return true;
        }
        if (!player.hasPermission("barrelloot.admin")) {
            player.sendMessage("§cНедостаточно прав.");
            return true;
        }

        if (args.length == 0) {
            Block target = player.getTargetBlockExact(6);
            if (target == null || target.getType() != Material.BARREL) {
                help(player);
                return true;
            }
            BarrelData data = byLocation.get(key(target));
            if (data == null) {
                player.sendMessage("§eЭта бочка ещё не зарегистрирована. Используй §f/barrelloot create <название>");
            } else {
                openMain(player, data);
            }
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "create" -> {
                if (args.length < 2) {
                    player.sendMessage("§cИспользование: /barrelloot create <название>");
                    return true;
                }
                createBarrel(player, args[1]);
            }
            case "edit" -> {
                if (args.length < 2) {
                    player.sendMessage("§cИспользование: /barrelloot edit <название>");
                    return true;
                }
                BarrelData data = byName.get(args[1]);
                if (data == null) player.sendMessage("§cБочка не найдена.");
                else openMain(player, data);
            }
            case "list" -> {
                if (byName.isEmpty()) player.sendMessage("§7Зарегистрированных бочек пока нет.");
                else {
                    player.sendMessage("§6Бочки (" + byName.size() + "):");
                    for (BarrelData data : byName.values()) {
                        player.sendMessage("§e" + data.name + " §7— " + data.world + " " + data.x + " " + data.y + " " + data.z);
                    }
                }
            }
            case "remove", "delete" -> {
                if (args.length < 2) {
                    player.sendMessage("§cИспользование: /barrelloot remove <название>");
                    return true;
                }
                BarrelData data = byName.get(args[1]);
                if (data == null) player.sendMessage("§cБочка не найдена.");
                else {
                    unregister(data);
                    player.sendMessage("§aНастройки бочки удалены. Сам блок не затронут.");
                }
            }
            case "respawn" -> {
                if (args.length < 2) {
                    player.sendMessage("§cИспользование: /barrelloot respawn <название>");
                    return true;
                }
                BarrelData data = byName.get(args[1]);
                if (data == null) player.sendMessage("§cБочка не найдена.");
                else if (spawnLoot(data, true)) player.sendMessage("§aЛут бочки обновлён.");
                else player.sendMessage("§cНе удалось обновить бочку: мир или чанк не загружен.");
            }
            case "respawnall" -> {
                int count = 0;
                for (BarrelData data : byName.values()) if (spawnLoot(data, true)) count++;
                player.sendMessage("§aОбновлено бочек: " + count);
            }
            case "settime" -> {
                if (args.length < 3) {
                    player.sendMessage("§cИспользование: /barrelloot settime <название> <секунды>");
                    return true;
                }
                BarrelData data = byName.get(args[1]);
                try {
                    int seconds = Integer.parseInt(args[2]);
                    if (data == null) player.sendMessage("§cБочка не найдена.");
                    else {
                        setPeriod(data, seconds);
                        player.sendMessage("§aИнтервал обновления: " + duration(data.periodSeconds));
                    }
                } catch (NumberFormatException ex) {
                    player.sendMessage("§cУкажи число секунд. -1 отключает автообновление.");
                }
            }
            case "setholo" -> {
                if (args.length < 2) {
                    player.sendMessage("§cИспользование: /barrelloot setholo <название> <текст|off>");
                    return true;
                }
                BarrelData data = byName.get(args[1]);
                if (data == null) {
                    player.sendMessage("§cБочка не найдена.");
                } else {
                    String value = args.length > 2 ? String.join(" ", Arrays.copyOfRange(args, 2, args.length)) : "off";
                    if (value.equalsIgnoreCase("off") || value.equalsIgnoreCase("none")) {
                        data.hologramEnabled = false;
                    } else {
                        data.holoText = value.replace('&', '§');
                        data.hologramEnabled = true;
                    }
                    saveData();
                    refreshHologram(data);
                    player.sendMessage("§aГолограмма обновлена.");
                }
            }
            case "tp" -> {
                if (args.length < 2) {
                    player.sendMessage("§cИспользование: /barrelloot tp <название>");
                    return true;
                }
                BarrelData data = byName.get(args[1]);
                World world = data == null ? null : Bukkit.getWorld(data.world);
                if (data == null || world == null) player.sendMessage("§cБочка или мир не найдены.");
                else player.teleport(new Location(world, data.x + 0.5, data.y + 1.0, data.z + 0.5));
            }
            case "help" -> help(player);
            default -> help(player);
        }
        return true;
    }

    private void help(Player player) {
        player.sendMessage("§6BarrelLoot — команды:");
        player.sendMessage("§e/barrelloot create <название> §7— создать лут-бочку из содержимого выбранной бочки");
        player.sendMessage("§e/barrelloot edit <название> §7— открыть редактор");
        player.sendMessage("§e/barrelloot list §7— список бочек");
        player.sendMessage("§e/barrelloot respawn <название> §7— обновить лут");
        player.sendMessage("§e/barrelloot respawnall §7— обновить все бочки");
        player.sendMessage("§e/barrelloot remove <название> §7— удалить регистрацию");
        player.sendMessage("§e/barrelloot tp <название> §7— телепортироваться к бочке");
    }

    private void createBarrel(Player player, String name) {
        Block block = player.getTargetBlockExact(6);
        if (block == null || block.getType() != Material.BARREL) {
            player.sendMessage("§cПосмотри на обычную бочку в пределах 6 блоков.");
            return;
        }
        if (byName.containsKey(name)) {
            player.sendMessage("§cБочка с таким названием уже существует.");
            return;
        }
        if (byLocation.containsKey(key(block))) {
            player.sendMessage("§cЭта бочка уже зарегистрирована.");
            return;
        }

        Barrel barrel = (Barrel) block.getState();
        Inventory inventory = barrel.getInventory();
        if (isEmpty(inventory)) {
            player.sendMessage("§cСначала положи предметы в бочку — они станут шаблоном лута.");
            return;
        }

        BarrelData data = new BarrelData(name, block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        for (int i = 0; i < SIZE; i++) {
            ItemStack item = inventory.getItem(i);
            if (item != null && !item.getType().isAir()) {
                data.template[i] = item.clone();
                data.chances[i] = 100;
            }
        }
        data.holoText = name;
        byName.put(name, data);
        byLocation.put(key(data), data);
        spawnLoot(data, false);
        saveData();
        refreshHologram(data);
        player.sendMessage("§aЛут-бочка §f" + name + " §aсоздана. Настрой её в меню.");
        openMain(player, data);
    }

    private void openMain(Player player, BarrelData data) {
        MainHolder holder = new MainHolder(data);
        Inventory inv = Bukkit.createInventory(holder, 27, Component.text("LootChest: " + data.name));
        holder.inventory = inv;
        inv.setItem(10, named(Material.CHEST, "§aСодержимое", "§7Редактировать шаблон предметов."));
        inv.setItem(12, named(Material.DIAMOND, "§bШансы предметов", "§7Настроить вероятность каждого слота."));
        inv.setItem(14, named(Material.CLOCK, "§eВремя обновления", "§7Сейчас: §f" + duration(data.periodSeconds)));
        inv.setItem(16, named(Material.BLAZE_POWDER, "§6Эффекты частиц", "§7Сейчас: §f" + data.particle));
        inv.setItem(18, named(data.hologramEnabled ? Material.NAME_TAG : Material.PAPER,
                data.hologramEnabled ? "§aГолограмма: включена" : "§cГолограмма: выключена",
                "§7Нажми, чтобы переключить."));
        inv.setItem(19, named(data.notifyRespawn ? Material.EMERALD : Material.REDSTONE,
                data.notifyRespawn ? "§aОповещение о возрождении: да" : "§cОповещение о возрождении: нет",
                "§7Объявление при обновлении лута."));
        inv.setItem(20, named(data.notifyTake ? Material.EMERALD : Material.REDSTONE,
                data.notifyTake ? "§aОповещение об обыске: да" : "§cОповещение об обыске: нет",
                "§7Объявление, когда бочку полностью обыскали."));
        inv.setItem(21, named(data.removeWhenEmpty ? Material.LIME_CONCRETE : Material.GRAY_CONCRETE,
                data.removeWhenEmpty ? "§aУбирать пустую бочку: да" : "§cУбирать пустую бочку: нет",
                "§7Пустой блок исчезнет до следующего обновления."));
        inv.setItem(22, named(Material.HOPPER, "§bЛимит предметов: " + (data.maxFilledSlots <= 0 ? "без лимита" : data.maxFilledSlots),
                "§7Нажми, чтобы переключить лимит."));
        inv.setItem(23, named(Material.ENDER_CHEST, "§dКопировать настройки", "§7Скопировать настройки другой бочки."));
        inv.setItem(25, named(Material.BARRIER, "§cУдалить лут-бочку", "§7Удалить настройки, не ломая блок."));
        player.openInventory(inv);
    }

    private void openEditor(Player player, BarrelData data) {
        EditorHolder holder = new EditorHolder(data);
        Inventory inv = Bukkit.createInventory(holder, SIZE, Component.text("Лут: " + data.name));
        holder.inventory = inv;
        for (int i = 0; i < SIZE; i++) {
            if (data.template[i] != null) inv.setItem(i, data.template[i].clone());
        }
        player.openInventory(inv);
    }

    private void openChances(Player player, BarrelData data) {
        ChanceHolder holder = new ChanceHolder(data);
        Inventory inv = Bukkit.createInventory(holder, SIZE, Component.text("Шансы: " + data.name));
        holder.inventory = inv;
        for (int i = 0; i < SIZE; i++) {
            ItemStack source = data.template[i];
            if (source == null || source.getType().isAir()) continue;
            ItemStack display = source.clone();
            ItemMeta meta = display.getItemMeta();
            List<String> lore = meta.hasLore() && meta.getLore() != null ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
            lore.add("§8 ");
            lore.add("§eШанс выпадения: §f" + data.chances[i] + "%");
            lore.add("§7ЛКМ +1% · ПКМ -1%");
            lore.add("§7Shift+ЛКМ +10% · Shift+ПКМ -10%");
            lore.add("§7Колесо мыши — 50%");
            meta.setLore(lore);
            display.setItemMeta(meta);
            inv.setItem(i, display);
        }
        player.openInventory(inv);
    }

    private void openTime(Player player, BarrelData data) {
        TimeHolder holder = new TimeHolder(data);
        Inventory inv = Bukkit.createInventory(holder, 36, Component.text("Таймер: " + data.name));
        holder.inventory = inv;
        inv.setItem(4, named(Material.CLOCK, "§e" + duration(data.periodSeconds),
                data.periodSeconds < 0 ? "§cАвтообновление выключено" : "§7Отсчёт до следующего обновления."));
        inv.setItem(10, named(Material.RED_DYE, "§c-1 день", "§7ЛКМ уменьшает интервал."));
        inv.setItem(11, named(Material.LIME_DYE, "§a+1 день", "§7Увеличить интервал."));
        inv.setItem(12, named(Material.REDSTONE, "§c-1 час", "§7Уменьшить интервал."));
        inv.setItem(13, named(Material.EMERALD, "§a+1 час", "§7Увеличить интервал."));
        inv.setItem(14, named(Material.RED_DYE, "§c-10 минут", "§7Уменьшить интервал."));
        inv.setItem(15, named(Material.REDSTONE, "§c-1 минута", "§7Уменьшить интервал."));
        inv.setItem(16, named(Material.LIME_DYE, "§a+1 минута", "§7Увеличить интервал."));
        inv.setItem(17, named(Material.EMERALD, "§a+10 минут", "§7Увеличить интервал."));
        inv.setItem(22, named(data.periodSeconds < 0 ? Material.LIME_CONCRETE : Material.BARRIER,
                data.periodSeconds < 0 ? "§aВключить автообновление" : "§cВыключить автообновление",
                "§7Нажми для переключения."));
        inv.setItem(31, named(Material.ARROW, "§eНазад", "§7Вернуться в главное меню."));
        player.openInventory(inv);
    }

    private void openParticles(Player player, BarrelData data) {
        ParticleHolder holder = new ParticleHolder(data);
        Inventory inv = Bukkit.createInventory(holder, 27, Component.text("Частицы: " + data.name));
        holder.inventory = inv;
        String[] names = {"NONE", "FLAME", "SOUL", "END_ROD", "PORTAL", "CRIT", "CLOUD", "HAPPY_VILLAGER", "HEART"};
        Material[] icons = {Material.BARRIER, Material.BLAZE_POWDER, Material.SOUL_TORCH, Material.END_ROD,
                Material.ENDER_EYE, Material.IRON_SWORD, Material.WHITE_DYE, Material.EMERALD, Material.RED_DYE};
        for (int i = 0; i < names.length; i++) {
            inv.setItem(i + 9, named(icons[i], (data.particle.equals(names[i]) ? "§a✓ " : "§f") + names[i],
                    "§7Выбрать этот эффект."));
        }
        inv.setItem(22, named(Material.ARROW, "§eНазад", "§7Вернуться в главное меню."));
        player.openInventory(inv);
    }

    private void openCopy(Player player, BarrelData target, int page) {
        CopyHolder holder = new CopyHolder(target, page);
        Inventory inv = Bukkit.createInventory(holder, 54, Component.text("Копировать настройки"));
        holder.inventory = inv;
        List<BarrelData> others = byName.values().stream()
                .filter(d -> !d.name.equals(target.name))
                .sorted(Comparator.comparing(d -> d.name.toLowerCase(Locale.ROOT)))
                .toList();
        int start = page * 45;
        for (int i = 0; i < 45 && start + i < others.size(); i++) {
            BarrelData other = others.get(start + i);
            inv.setItem(i, named(Material.BARREL, "§e" + other.name,
                    "§7Интервал: §f" + duration(other.periodSeconds),
                    "§7Частицы: §f" + other.particle,
                    "§7Нажми, чтобы скопировать настройки."));
        }
        if (page > 0) inv.setItem(45, named(Material.ARROW, "§eПредыдущая страница"));
        inv.setItem(49, named(Material.BARRIER, "§cНазад"));
        if (start + 45 < others.size()) inv.setItem(53, named(Material.ARROW, "§eСледующая страница"));
        player.openInventory(inv);
    }

    @EventHandler
    public void onMenuClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        InventoryHolder rawHolder = top.getHolder();
        if (!(rawHolder instanceof MenuHolder holder)) return;

        if (holder instanceof EditorHolder) {
            // This is the actual editable template inventory; ordinary item movement is intentional.
            return;
        }

        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() != top) return;
        int slot = event.getRawSlot();

        if (holder instanceof MainHolder main) {
            switch (slot) {
                case 10 -> openEditor(player, main.data);
                case 12 -> openChances(player, main.data);
                case 14 -> openTime(player, main.data);
                case 16 -> openParticles(player, main.data);
                case 18 -> {
                    main.data.hologramEnabled = !main.data.hologramEnabled;
                    saveData();
                    refreshHologram(main.data);
                    openMain(player, main.data);
                }
                case 19 -> {
                    main.data.notifyRespawn = !main.data.notifyRespawn;
                    saveData();
                    openMain(player, main.data);
                }
                case 20 -> {
                    main.data.notifyTake = !main.data.notifyTake;
                    saveData();
                    openMain(player, main.data);
                }
                case 21 -> {
                    main.data.removeWhenEmpty = !main.data.removeWhenEmpty;
                    saveData();
                    openMain(player, main.data);
                }
                case 22 -> {
                    int[] limits = {0, 3, 5, 9, 18, 27};
                    int next = 0;
                    for (int i = 0; i < limits.length; i++) {
                        if (limits[i] == main.data.maxFilledSlots) {
                            next = limits[(i + 1) % limits.length];
                            break;
                        }
                    }
                    main.data.maxFilledSlots = next;
                    saveData();
                    openMain(player, main.data);
                }
                case 23 -> openCopy(player, main.data, 0);
                case 25 -> {
                    unregister(main.data);
                    player.closeInventory();
                    player.sendMessage("§aЛут-бочка удалена.");
                }
                default -> { }
            }
            return;
        }

        if (holder instanceof ChanceHolder chance) {
            if (slot < 0 || slot >= SIZE || chance.data.template[slot] == null) return;
            int value = chance.data.chances[slot];
            switch (event.getClick()) {
                case LEFT -> value += 1;
                case RIGHT -> value -= 1;
                case SHIFT_LEFT -> value += 10;
                case SHIFT_RIGHT -> value -= 10;
                case MIDDLE -> value = 50;
                default -> { return; }
            }
            chance.data.chances[slot] = Math.max(1, Math.min(100, value));
            saveData();
            openChances(player, chance.data);
            return;
        }

        if (holder instanceof TimeHolder timer) {
            int delta = switch (slot) {
                case 10 -> -86400;
                case 11 -> 86400;
                case 12 -> -3600;
                case 13 -> 3600;
                case 14 -> -600;
                case 15 -> -60;
                case 16 -> 60;
                case 17 -> 600;
                default -> 0;
            };
            if (slot == 22) {
                setPeriod(timer.data, timer.data.periodSeconds < 0 ? 3600 : -1);
                openTime(player, timer.data);
            } else if (slot == 31) {
                openMain(player, timer.data);
            } else if (delta != 0) {
                int current = timer.data.periodSeconds < 0 ? 3600 : timer.data.periodSeconds;
                setPeriod(timer.data, current + delta);
                openTime(player, timer.data);
            }
            return;
        }

        if (holder instanceof ParticleHolder particles) {
            if (slot == 22) {
                openMain(player, particles.data);
                return;
            }
            String[] names = {"NONE", "FLAME", "SOUL", "END_ROD", "PORTAL", "CRIT", "CLOUD", "HAPPY_VILLAGER", "HEART"};
            int index = slot - 9;
            if (index >= 0 && index < names.length) {
                particles.data.particle = names[index];
                saveData();
                openParticles(player, particles.data);
            }
            return;
        }

        if (holder instanceof CopyHolder copy) {
            if (slot == 49) {
                openMain(player, copy.data);
                return;
            }
            if (slot == 45 && copy.page > 0) {
                openCopy(player, copy.data, copy.page - 1);
                return;
            }
            if (slot == 53) {
                openCopy(player, copy.data, copy.page + 1);
                return;
            }
            if (slot >= 0 && slot < 45) {
                List<BarrelData> others = byName.values().stream()
                        .filter(d -> !d.name.equals(copy.data.name))
                        .sorted(Comparator.comparing(d -> d.name.toLowerCase(Locale.ROOT)))
                        .toList();
                int index = copy.page * 45 + slot;
                if (index < others.size()) {
                    copySettings(others.get(index), copy.data);
                    player.sendMessage("§aНастройки скопированы из §f" + others.get(index).name);
                    openMain(player, copy.data);
                }
            }
        }
    }

    @EventHandler
    public void onEditorClose(InventoryCloseEvent event) {
        InventoryHolder rawHolder = event.getInventory().getHolder();
        if (!(rawHolder instanceof EditorHolder editor)) return;
        for (int i = 0; i < SIZE; i++) {
            ItemStack item = event.getInventory().getItem(i);
            editor.data.template[i] = item == null || item.getType().isAir() ? null : item.clone();
            if (editor.data.template[i] == null) editor.data.chances[i] = 0;
            else if (editor.data.chances[i] <= 0) editor.data.chances[i] = 100;
        }
        saveData();
        Player player = (Player) event.getPlayer();
        Bukkit.getScheduler().runTask(this, () -> {
            if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder() == null) {
                openMain(player, editor.data);
            }
        });
    }

    @EventHandler
    public void onMenuDrag(InventoryDragEvent event) {
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof MenuHolder && !(holder instanceof EditorHolder)) event.setCancelled(true);
    }

    @EventHandler
    public void onBarrelOpen(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) return;
        Block block = event.getClickedBlock();
        if (block.getType() != Material.BARREL) return;
        BarrelData data = byLocation.get(key(block));
        if (data == null) return;
        if (!data.active) {
            event.setCancelled(true);
            long remaining = Math.max(0, (data.nextRefill - System.currentTimeMillis()) / 1000L);
            event.getPlayer().sendMessage("§eЭта бочка ещё восстанавливается: §f" + duration(remaining));
        }
    }

    @EventHandler
    public void onBarrelClose(InventoryCloseEvent event) {
        InventoryHolder rawHolder = event.getInventory().getHolder();
        if (!(rawHolder instanceof Barrel barrel)) return;
        Block block = barrel.getBlock();
        BarrelData data = byLocation.get(key(block));
        if (data == null) return;
        Bukkit.getScheduler().runTask(this, () -> {
            if (!block.getChunk().isLoaded() || block.getType() != Material.BARREL) return;
            Barrel current = (Barrel) block.getState();
            if (!current.getInventory().getViewers().isEmpty()) return;
            if (isEmpty(current.getInventory())) {
                if (data.removeWhenEmpty) block.setType(Material.AIR, false);
                data.active = false;
                if (data.notifyTake) broadcast("§6Лут-бочка §e" + data.name + " §6была полностью обыскана.");
                saveData();
                refreshHologram(data);
            }
        });
    }

    @EventHandler
    public void onBarrelBreak(BlockBreakEvent event) {
        BarrelData data = byLocation.get(key(event.getBlock()));
        if (data == null) return;
        if (!event.getPlayer().hasPermission("barrelloot.admin")) {
            event.setCancelled(true);
            event.getPlayer().sendMessage("§cЭту лут-бочку нельзя сломать.");
            return;
        }
        unregister(data);
    }

    @EventHandler
    public void onExplosion(EntityExplodeEvent event) {
        event.blockList().removeIf(block -> byLocation.containsKey(key(block)));
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        for (BarrelData data : byName.values()) {
            if (!data.world.equals(event.getWorld().getName())) continue;
            if ((data.x >> 4) == event.getChunk().getX() && (data.z >> 4) == event.getChunk().getZ()) {
                if (data.nextRefill > 0 && System.currentTimeMillis() >= data.nextRefill) {
                    Bukkit.getScheduler().runTask(this, () -> spawnLoot(data, true));
                }
                refreshHologram(data);
            }
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (BarrelData data : byName.values()) {
            World world = Bukkit.getWorld(data.world);
            if (world == null || !world.isChunkLoaded(data.x >> 4, data.z >> 4)) continue;
            if (data.nextRefill > 0 && now >= data.nextRefill) spawnLoot(data, true);
            tickParticle(data, world);
            tickHologram(data, world);
        }
    }

    private boolean spawnLoot(BarrelData data, boolean announce) {
        boolean hasTemplateItems = false;
        for (ItemStack item : data.template) {
            if (item != null && !item.getType().isAir()) {
                hasTemplateItems = true;
                break;
            }
        }
        if (!hasTemplateItems) {
            data.active = false;
            data.nextRefill = 0L;
            saveData();
            return false;
        }
        World world = Bukkit.getWorld(data.world);
        if (world == null || !world.isChunkLoaded(data.x >> 4, data.z >> 4)) return false;
        Block block = world.getBlockAt(data.x, data.y, data.z);
        if (block.getType() != Material.BARREL) block.setType(Material.BARREL, false);
        if (block.getType() == Material.BARREL) {
            Barrel existing = (Barrel) block.getState();
            if (!existing.getInventory().getViewers().isEmpty()) {
                data.nextRefill = System.currentTimeMillis() + 30000L;
                saveData();
                return false;
            }
        }
        Barrel barrel = (Barrel) block.getState();
        Inventory inventory = barrel.getInventory();
        inventory.clear();

        int filled = 0;
        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < SIZE; i++) {
            ItemStack item = data.template[i];
            if (item == null || item.getType().isAir()) continue;
            if (random.nextInt(100) < Math.max(0, Math.min(100, data.chances[i]))) {
                inventory.setItem(i, item.clone());
                candidates.add(i);
                filled++;
            }
        }
        if (data.maxFilledSlots > 0 && filled > data.maxFilledSlots) {
            Collections.shuffle(candidates, random);
            for (int i = data.maxFilledSlots; i < candidates.size(); i++) inventory.setItem(candidates.get(i), null);
        }

        data.active = true;
        data.nextRefill = data.periodSeconds < 0 ? 0L : System.currentTimeMillis() + data.periodSeconds * 1000L;
        saveData();
        refreshHologram(data);
        if (announce && data.notifyRespawn) broadcast("§6Лут-бочка §e" + data.name + " §6обновилась!");
        return true;
    }

    private void setPeriod(BarrelData data, int seconds) {
        if (seconds < 0) {
            data.periodSeconds = -1;
            data.nextRefill = 0;
        } else {
            data.periodSeconds = Math.max(60, Math.min(MAX_PERIOD, seconds));
            data.nextRefill = System.currentTimeMillis() + data.periodSeconds * 1000L;
        }
        saveData();
        refreshHologram(data);
    }

    private void copySettings(BarrelData source, BarrelData target) {
        for (int i = 0; i < SIZE; i++) {
            target.template[i] = source.template[i] == null ? null : source.template[i].clone();
            target.chances[i] = source.chances[i];
        }
        target.periodSeconds = source.periodSeconds;
        target.particle = source.particle;
        target.hologramEnabled = source.hologramEnabled;
        target.holoText = source.holoText;
        target.notifyRespawn = source.notifyRespawn;
        target.notifyTake = source.notifyTake;
        target.removeWhenEmpty = source.removeWhenEmpty;
        target.maxFilledSlots = source.maxFilledSlots;
        target.nextRefill = target.periodSeconds < 0 ? 0 : System.currentTimeMillis() + target.periodSeconds * 1000L;
        saveData();
        spawnLoot(target, true);
        refreshHologram(target);
    }

    private void unregister(BarrelData data) {
        byName.remove(data.name);
        byLocation.remove(key(data));
        ArmorStand stand = holograms.remove(data.name);
        if (stand != null && stand.isValid()) stand.remove();
        saveData();
    }

    private void tickParticle(BarrelData data, World world) {
        if (!data.active || "NONE".equalsIgnoreCase(data.particle)) return;
        if (world.getBlockAt(data.x, data.y, data.z).getType() != Material.BARREL) return;
        Particle particle;
        try {
            particle = Particle.valueOf(data.particle);
        } catch (IllegalArgumentException ex) {
            particle = Particle.FLAME;
        }
        world.spawnParticle(particle, new Location(world, data.x + 0.5, data.y + 1.05, data.z + 0.5),
                3, 0.28, 0.25, 0.28, 0.01);
    }

    private void tickHologram(BarrelData data, World world) {
        if (!data.hologramEnabled) return;
        ArmorStand stand = holograms.get(data.name);
        if (stand == null || !stand.isValid()) {
            refreshHologram(data);
            stand = holograms.get(data.name);
        }
        if (stand == null || !stand.isValid()) return;
        String text = data.holoText == null || data.holoText.isBlank() ? data.name : data.holoText;
        if (data.nextRefill > 0) {
            text += " §7(" + duration(Math.max(0, (data.nextRefill - System.currentTimeMillis()) / 1000L)) + ")";
        }
        stand.setCustomName(text.replace('&', '§'));
    }

    private void refreshHologram(BarrelData data) {
        ArmorStand old = holograms.remove(data.name);
        if (old != null && old.isValid()) old.remove();
        if (!data.hologramEnabled) return;
        World world = Bukkit.getWorld(data.world);
        if (world == null || !world.isChunkLoaded(data.x >> 4, data.z >> 4)) return;
        Location location = new Location(world, data.x + 0.5, data.y + 1.25, data.z + 0.5);
        ArmorStand stand = world.spawn(location, ArmorStand.class, entity -> {
            entity.setInvisible(true);
            entity.setMarker(true);
            entity.setGravity(false);
            entity.setInvulnerable(true);
            entity.setPersistent(false);
            entity.setCustomNameVisible(true);
            entity.addScoreboardTag("barrelloot_hologram");
            entity.addScoreboardTag(hologramTag(data));
        });
        holograms.put(data.name, stand);
        tickHologram(data, world);
    }

    private void removeOldHolograms() {
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (entity.getScoreboardTags().contains("barrelloot_hologram")) entity.remove();
            }
        }
    }

    private String hologramTag(BarrelData data) {
        return "barrelloot_holo_" + UUID.nameUUIDFromBytes(key(data).getBytes(StandardCharsets.UTF_8)).toString().replace("-", "");
    }

    private void broadcast(String message) {
        for (Player player : Bukkit.getOnlinePlayers()) player.sendMessage(message);
    }

    private boolean isEmpty(Inventory inventory) {
        for (ItemStack item : inventory.getContents()) {
            if (item != null && !item.getType().isAir()) return false;
        }
        return true;
    }

    private ItemStack named(Material material, String name, String... loreLines) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        if (loreLines.length > 0) meta.setLore(Arrays.asList(loreLines));
        item.setItemMeta(meta);
        return item;
    }

    private String duration(long seconds) {
        if (seconds < 0) return "выключено";
        long days = seconds / 86400;
        long hours = (seconds % 86400) / 3600;
        long minutes = (seconds % 3600) / 60;
        long secs = seconds % 60;
        if (days > 0) return days + " д " + hours + " ч " + minutes + " мин";
        if (hours > 0) return hours + " ч " + minutes + " мин";
        if (minutes > 0) return minutes + " мин " + secs + " сек";
        return secs + " сек";
    }

    private String key(Block block) {
        return block.getWorld().getName() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ();
    }

    private String key(BarrelData data) {
        return data.world + ":" + data.x + ":" + data.y + ":" + data.z;
    }

    private void loadData() {
        if (!dataFile.exists()) return;
        YamlConfiguration config = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection section = config.getConfigurationSection("barrels");
        if (section == null) return;

        for (String id : section.getKeys(false)) {
            ConfigurationSection stored = section.getConfigurationSection(id);
            if (stored == null) continue;
            String world = stored.getString("world", "world");
            int x = stored.getInt("x");
            int y = stored.getInt("y");
            int z = stored.getInt("z");
            String name = stored.getString("name", "legacy_" + id.substring(0, Math.min(8, id.length())));
            if (byName.containsKey(name)) name = name + "_" + byName.size();

            BarrelData data = new BarrelData(name, world, x, y, z);
            data.periodSeconds = stored.getInt("period", 3600);
            data.nextRefill = stored.getLong("next-refill", 0L);
            data.particle = stored.getString("particle", "FLAME");
            data.hologramEnabled = stored.getBoolean("hologram-enabled", true);
            data.holoText = stored.getString("holo", name);
            data.notifyRespawn = stored.getBoolean("notify-respawn", false);
            data.notifyTake = stored.getBoolean("notify-take", false);
            data.removeWhenEmpty = stored.getBoolean("remove-when-empty", true);
            data.maxFilledSlots = stored.getInt("max-filled-slots", 0);
            World loadedWorld = Bukkit.getWorld(world);
            data.active = stored.getBoolean("active", loadedWorld == null
                    || loadedWorld.getBlockAt(x, y, z).getType() == Material.BARREL);

            ConfigurationSection template = stored.getConfigurationSection("template");
            if (template != null) {
                for (int i = 0; i < SIZE; i++) {
                    data.template[i] = template.getItemStack(String.valueOf(i));
                    data.chances[i] = stored.getInt("chance." + i, data.template[i] == null ? 0 : 100);
                }
            } else {
                List<?> oldLoot = stored.getList("loot", Collections.emptyList());
                int slot = 0;
                for (Object object : oldLoot) {
                    if (slot >= SIZE) break;
                    if (!(object instanceof Map<?, ?> map)) continue;
                    Object itemObject = map.get("item");
                    int chance = map.get("chance") instanceof Number number ? number.intValue() : 100;
                    if (itemObject instanceof ItemStack item && !item.getType().isAir()) {
                        data.template[slot] = item.clone();
                        data.chances[slot] = Math.max(1, Math.min(100, chance));
                        slot++;
                    }
                }
            }
            byName.put(name, data);
            byLocation.put(key(data), data);
        }
    }

    private void saveData() {
        if (dataFile == null) return;
        YamlConfiguration config = new YamlConfiguration();
        for (BarrelData data : byName.values()) {
            String id = UUID.nameUUIDFromBytes(key(data).getBytes(StandardCharsets.UTF_8)).toString();
            String base = "barrels." + id + ".";
            config.set(base + "name", data.name);
            config.set(base + "world", data.world);
            config.set(base + "x", data.x);
            config.set(base + "y", data.y);
            config.set(base + "z", data.z);
            config.set(base + "period", data.periodSeconds);
            config.set(base + "next-refill", data.nextRefill);
            config.set(base + "particle", data.particle);
            config.set(base + "hologram-enabled", data.hologramEnabled);
            config.set(base + "holo", data.holoText);
            config.set(base + "notify-respawn", data.notifyRespawn);
            config.set(base + "notify-take", data.notifyTake);
            config.set(base + "remove-when-empty", data.removeWhenEmpty);
            config.set(base + "max-filled-slots", data.maxFilledSlots);
            config.set(base + "active", data.active);
            for (int i = 0; i < SIZE; i++) {
                if (data.template[i] != null && !data.template[i].getType().isAir()) {
                    config.set(base + "template." + i, data.template[i]);
                    config.set(base + "chance." + i, data.chances[i]);
                }
            }
        }
        try {
            config.save(dataFile);
        } catch (IOException ex) {
            getLogger().severe("Could not save barrels.yml: " + ex.getMessage());
        }
    }

    private static final class BarrelData {
        private final String name;
        private final String world;
        private final int x, y, z;
        private final ItemStack[] template = new ItemStack[SIZE];
        private final int[] chances = new int[SIZE];
        private int periodSeconds = 3600;
        private long nextRefill;
        private String particle = "FLAME";
        private boolean hologramEnabled = true;
        private String holoText;
        private boolean notifyRespawn;
        private boolean notifyTake;
        private boolean removeWhenEmpty = true;
        private int maxFilledSlots;
        private boolean active = true;

        private BarrelData(String name, String world, int x, int y, int z) {
            this.name = name;
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            Arrays.fill(chances, 100);
        }
    }

    private abstract static class MenuHolder implements InventoryHolder {
        final BarrelData data;
        Inventory inventory;
        MenuHolder(BarrelData data) { this.data = data; }
        @Override public Inventory getInventory() { return inventory; }
    }
    private static final class MainHolder extends MenuHolder { MainHolder(BarrelData d) { super(d); } }
    private static final class EditorHolder extends MenuHolder { EditorHolder(BarrelData d) { super(d); } }
    private static final class ChanceHolder extends MenuHolder { ChanceHolder(BarrelData d) { super(d); } }
    private static final class TimeHolder extends MenuHolder { TimeHolder(BarrelData d) { super(d); } }
    private static final class ParticleHolder extends MenuHolder { ParticleHolder(BarrelData d) { super(d); } }
    private static final class CopyHolder extends MenuHolder {
        final int page;
        CopyHolder(BarrelData d, int page) { super(d); this.page = page; }
    }
}
