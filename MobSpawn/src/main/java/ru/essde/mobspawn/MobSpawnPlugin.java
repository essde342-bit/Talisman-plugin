package ru.essde.mobspawn;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class MobSpawnPlugin extends JavaPlugin implements Listener, TabCompleter {

    private final Map<String, SpawnZone> zones = new LinkedHashMap<>();
    private final Map<UUID, Selection> selections = new LinkedHashMap<>();
    private NamespacedKey wandKey;
    private File zonesFile;
    private BukkitTask ticker;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        wandKey = new NamespacedKey(this, "mobzone_wand");
        zonesFile = new File(getDataFolder(), "zones.yml");
        loadZones();

        getServer().getPluginManager().registerEvents(this, this);
        if (getCommand("mobzone") != null) {
            getCommand("mobzone").setExecutor(this);
            getCommand("mobzone").setTabCompleter(this);
        }

        ticker = Bukkit.getScheduler().runTaskTimer(this, this::tickZones, 20L, 20L);
        getLogger().info("MobSpawn 1.0.0 enabled. Loaded zones: " + zones.size());
    }

    @Override
    public void onDisable() {
        if (ticker != null) ticker.cancel();
        saveZones();
        selections.clear();
    }

    private void loadZones() {
        zones.clear();
        if (!zonesFile.exists()) return;

        YamlConfiguration data = YamlConfiguration.loadConfiguration(zonesFile);
        var section = data.getConfigurationSection("zones");
        if (section == null) return;

        for (String id : section.getKeys(false)) {
            String path = "zones." + id + ".";
            try {
                UUID worldId = UUID.fromString(data.getString(path + "world-uuid", ""));
                String worldName = data.getString(path + "world-name", "world");
                EntityType mob = EntityType.valueOf(data.getString(path + "mob", "ZOMBIE").toUpperCase(Locale.ROOT));
                if (!isAllowedMob(mob)) {
                    getLogger().warning("Skipping zone '" + id + "': invalid mob type " + mob);
                    continue;
                }

                SpawnZone zone = new SpawnZone(
                        id,
                        worldId,
                        worldName,
                        data.getInt(path + "min-x"),
                        data.getInt(path + "min-y"),
                        data.getInt(path + "min-z"),
                        data.getInt(path + "max-x"),
                        data.getInt(path + "max-y"),
                        data.getInt(path + "max-z"),
                        mob,
                        Math.max(1, data.getInt(path + "count", 3)),
                        Math.max(1L, data.getLong(path + "cooldown-seconds", 300L)),
                        Math.max(0L, data.getLong(path + "next-spawn-at", 0L))
                );
                // Не допускаем мгновенный спавн после загрузки, если сохранённый таймер уже истёк.
                if (zone.nextSpawnAt <= System.currentTimeMillis()) {
                    zone.nextSpawnAt = System.currentTimeMillis() + zone.cooldownSeconds * 1000L;
                }
                zones.put(id.toLowerCase(Locale.ROOT), zone);
            } catch (IllegalArgumentException ex) {
                getLogger().warning("Skipping invalid mob spawn zone '" + id + "': " + ex.getMessage());
            }
        }
    }

    private void saveZones() {
        if (zonesFile == null) return;
        YamlConfiguration data = new YamlConfiguration();
        for (SpawnZone zone : zones.values()) {
            String path = "zones." + zone.id + ".";
            data.set(path + "world-uuid", zone.worldId.toString());
            data.set(path + "world-name", zone.worldName);
            data.set(path + "min-x", zone.minX);
            data.set(path + "min-y", zone.minY);
            data.set(path + "min-z", zone.minZ);
            data.set(path + "max-x", zone.maxX);
            data.set(path + "max-y", zone.maxY);
            data.set(path + "max-z", zone.maxZ);
            data.set(path + "mob", zone.mobType.name());
            data.set(path + "count", zone.count);
            data.set(path + "cooldown-seconds", zone.cooldownSeconds);
            data.set(path + "next-spawn-at", zone.nextSpawnAt);
        }
        try {
            if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
                getLogger().warning("Could not create plugin data folder.");
            }
            data.save(zonesFile);
        } catch (IOException ex) {
            getLogger().severe("Could not save zones.yml: " + ex.getMessage());
        }
    }

    private void tickZones() {
        long now = System.currentTimeMillis();
        boolean changed = false;

        for (SpawnZone zone : zones.values()) {
            if (now < zone.nextSpawnAt) continue;

            World world = Bukkit.getWorld(zone.worldId);
            if (world == null) continue;

            int spawned = spawnPack(zone);
            zone.nextSpawnAt = now + zone.cooldownSeconds * 1000L;
            changed = true;

            if (spawned < zone.count) {
                getLogger().warning("Zone '" + zone.id + "' spawned " + spawned + "/" + zone.count
                        + " mobs. No more safe positions were found.");
            }
        }

        if (changed) saveZones();
    }

    private int spawnPack(SpawnZone zone) {
        World world = Bukkit.getWorld(zone.worldId);
        if (world == null) return 0;

        int spawned = 0;
        int attemptsPerMob = Math.max(5, getConfig().getInt("settings.random-position-attempts", 40));

        for (int i = 0; i < zone.count; i++) {
            Location location = findSafeLocation(zone, world, attemptsPerMob);
            if (location == null) continue;

            try {
                Entity entity = world.spawnEntity(location, zone.mobType);
                if (entity instanceof Mob mob) {
                    mob.setRemoveWhenFarAway(true);
                }
                spawned++;
            } catch (IllegalArgumentException ex) {
                getLogger().warning("Could not spawn " + zone.mobType + " in zone '" + zone.id
                        + "': " + ex.getMessage());
            }
        }

        return spawned;
    }

    private Location findSafeLocation(SpawnZone zone, World world, int attempts) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int highestAllowedY = Math.min(zone.maxY, world.getMaxHeight() - 3);
        int lowestAllowedY = Math.max(zone.minY, world.getMinHeight());

        if (highestAllowedY < lowestAllowedY) return null;

        for (int attempt = 0; attempt < attempts; attempt++) {
            int x = random.nextInt(zone.minX, zone.maxX + 1);
            int z = random.nextInt(zone.minZ, zone.maxZ + 1);

            for (int y = highestAllowedY; y >= lowestAllowedY; y--) {
                Block floor = world.getBlockAt(x, y, z);
                Block feet = world.getBlockAt(x, y + 1, z);
                Block head = world.getBlockAt(x, y + 2, z);

                if (!floor.getType().isSolid() || floor.isLiquid()) continue;
                if (!feet.isPassable() || feet.isLiquid()) continue;
                if (!head.isPassable() || head.isLiquid()) continue;

                return new Location(world, x + 0.5, y + 1.0, z + 0.5,
                        random.nextFloat() * 360.0f, 0.0f);
            }
        }
        return null;
    }

    private boolean isAllowedMob(EntityType type) {
        if (type == null) return false;
        Class<? extends Entity> entityClass = type.getEntityClass();
        return entityClass != null && Mob.class.isAssignableFrom(entityClass);
    }

    private EntityType parseMob(String input) {
        try {
            EntityType type = EntityType.valueOf(input.toUpperCase(Locale.ROOT));
            return isAllowedMob(type) ? type : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private ItemStack createWand() {
        ItemStack item = new ItemStack(Material.WOODEN_AXE);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(ChatColor.AQUA + "" + ChatColor.BOLD + "Mob Zone Wand");
        meta.setLore(List.of(
                ChatColor.GRAY + "ЛКМ по блоку — первая точка",
                ChatColor.GRAY + "ПКМ по блоку — вторая точка",
                ChatColor.DARK_GRAY + "Используй /mobzone create"
        ));
        meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isWand(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onWandUse(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.LEFT_CLICK_BLOCK && action != Action.RIGHT_CLICK_BLOCK) return;
        if (!isWand(event.getItem())) return;

        event.setCancelled(true);
        Player player = event.getPlayer();
        Block block = event.getClickedBlock();
        if (block == null) return;

        Selection selection = selections.computeIfAbsent(player.getUniqueId(), ignored -> new Selection());
        if (action == Action.LEFT_CLICK_BLOCK) {
            selection.pos1 = block.getLocation();
            player.sendMessage(ChatColor.AQUA + "Первая точка: " + format(block.getLocation()));
        } else {
            selection.pos2 = block.getLocation();
            player.sendMessage(ChatColor.AQUA + "Вторая точка: " + format(block.getLocation()));
        }

        if (selection.pos1 != null && selection.pos2 != null) {
            if (!selection.pos1.getWorld().equals(selection.pos2.getWorld())) {
                player.sendMessage(ChatColor.RED + "Точки должны находиться в одном мире.");
            } else {
                player.sendMessage(ChatColor.GREEN + "Область выделена. Теперь создай зону: "
                        + ChatColor.YELLOW + "/mobzone create <название> <моб> <количество> <кулдаун_сек>");
            }
        }
    }

    private String format(Location loc) {
        return loc.getWorld().getName() + " " + loc.getBlockX() + ", "
                + loc.getBlockY() + ", " + loc.getBlockZ();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("mobspawn.admin")) {
            sender.sendMessage(ChatColor.RED + "У тебя нет прав.");
            return true;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            sendHelp(sender, label);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "wand" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(ChatColor.RED + "Эта команда доступна только игроку.");
                    return true;
                }
                player.getInventory().addItem(createWand()).values()
                        .forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));
                player.sendMessage(ChatColor.GREEN + "Выдан топор выделения. ЛКМ — точка 1, ПКМ — точка 2.");
            }
            case "create" -> createZone(sender, args);
            case "setmob" -> setMob(sender, args);
            case "setcount" -> setCount(sender, args);
            case "setcooldown" -> setCooldown(sender, args);
            case "spawn" -> spawnNow(sender, args);
            case "list" -> listZones(sender);
            case "info" -> showInfo(sender, args);
            case "remove" -> removeZone(sender, args);
            default -> sendHelp(sender, label);
        }
        return true;
    }

    private void createZone(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Создать зону можно только из игры.");
            return;
        }
        if (args.length < 5) {
            sender.sendMessage(ChatColor.RED + "Использование: /mobzone create <название> <моб> <количество> <кулдаун_сек>");
            return;
        }

        String id = args[1].toLowerCase(Locale.ROOT);
        if (!id.matches("[a-z0-9_-]{1,32}")) {
            sender.sendMessage(ChatColor.RED + "Название: только латинские буквы, цифры, _ и -, до 32 символов.");
            return;
        }
        if (zones.containsKey(id)) {
            sender.sendMessage(ChatColor.RED + "Зона с таким названием уже существует.");
            return;
        }

        Selection selection = selections.get(player.getUniqueId());
        if (selection == null || selection.pos1 == null || selection.pos2 == null) {
            sender.sendMessage(ChatColor.RED + "Сначала выдели две точки: /mobzone wand");
            return;
        }
        if (!selection.pos1.getWorld().equals(selection.pos2.getWorld())) {
            sender.sendMessage(ChatColor.RED + "Точки должны быть в одном мире.");
            return;
        }

        EntityType type = parseMob(args[2]);
        if (type == null) {
            sender.sendMessage(ChatColor.RED + "Неизвестный тип моба или этот тип нельзя использовать для спавна.");
            sender.sendMessage(ChatColor.GRAY + "Пример: ZOMBIE, SKELETON, CREEPER, SPIDER, PIG.");
            return;
        }

        int count;
        long cooldown;
        try {
            count = Integer.parseInt(args[3]);
            cooldown = Long.parseLong(args[4]);
        } catch (NumberFormatException ex) {
            sender.sendMessage(ChatColor.RED + "Количество и кулдаун должны быть числами.");
            return;
        }

        int maxCount = Math.max(1, getConfig().getInt("settings.max-mobs-per-pack", 100));
        long maxCooldown = Math.max(1L, getConfig().getLong("settings.max-cooldown-seconds", 604800L));
        if (count < 1 || count > maxCount) {
            sender.sendMessage(ChatColor.RED + "Количество должно быть от 1 до " + maxCount + ".");
            return;
        }
        if (cooldown < 1 || cooldown > maxCooldown) {
            sender.sendMessage(ChatColor.RED + "Кулдаун должен быть от 1 до " + maxCooldown + " секунд.");
            return;
        }

        Location a = selection.pos1;
        Location b = selection.pos2;
        SpawnZone zone = new SpawnZone(
                id,
                a.getWorld().getUID(),
                a.getWorld().getName(),
                Math.min(a.getBlockX(), b.getBlockX()),
                Math.min(a.getBlockY(), b.getBlockY()),
                Math.min(a.getBlockZ(), b.getBlockZ()),
                Math.max(a.getBlockX(), b.getBlockX()),
                Math.max(a.getBlockY(), b.getBlockY()),
                Math.max(a.getBlockZ(), b.getBlockZ()),
                type,
                count,
                cooldown,
                System.currentTimeMillis() + cooldown * 1000L
        );

        zones.put(id, zone);
        saveZones();
        sender.sendMessage(ChatColor.GREEN + "Зона '" + id + "' создана.");
        sender.sendMessage(ChatColor.GRAY + "Моб: " + type.name() + " | пачка: " + count
                + " | кулдаун: " + formatDuration(cooldown) + ".");
        sender.sendMessage(ChatColor.GRAY + "Первая пачка появится через "
                + formatDuration(cooldown) + ".");
    }

    private void setMob(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(ChatColor.RED + "Использование: /mobzone setmob <зона> <моб>");
            return;
        }
        SpawnZone zone = zones.get(args[1].toLowerCase(Locale.ROOT));
        if (zone == null) {
            sender.sendMessage(ChatColor.RED + "Зона не найдена.");
            return;
        }
        EntityType type = parseMob(args[2]);
        if (type == null) {
            sender.sendMessage(ChatColor.RED + "Недопустимый тип моба.");
            return;
        }
        zone.mobType = type;
        saveZones();
        sender.sendMessage(ChatColor.GREEN + "В зоне '" + zone.id + "' теперь спавнится " + type.name() + ".");
    }

    private void setCount(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(ChatColor.RED + "Использование: /mobzone setcount <зона> <количество>");
            return;
        }
        SpawnZone zone = zones.get(args[1].toLowerCase(Locale.ROOT));
        if (zone == null) {
            sender.sendMessage(ChatColor.RED + "Зона не найдена.");
            return;
        }
        try {
            int count = Integer.parseInt(args[2]);
            int max = Math.max(1, getConfig().getInt("settings.max-mobs-per-pack", 100));
            if (count < 1 || count > max) {
                sender.sendMessage(ChatColor.RED + "Количество должно быть от 1 до " + max + ".");
                return;
            }
            zone.count = count;
            saveZones();
            sender.sendMessage(ChatColor.GREEN + "Размер пачки зоны '" + zone.id + "' установлен: " + count + ".");
        } catch (NumberFormatException ex) {
            sender.sendMessage(ChatColor.RED + "Количество должно быть числом.");
        }
    }

    private void setCooldown(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(ChatColor.RED + "Использование: /mobzone setcooldown <зона> <секунды>");
            return;
        }
        SpawnZone zone = zones.get(args[1].toLowerCase(Locale.ROOT));
        if (zone == null) {
            sender.sendMessage(ChatColor.RED + "Зона не найдена.");
            return;
        }
        try {
            long seconds = Long.parseLong(args[2]);
            long max = Math.max(1L, getConfig().getLong("settings.max-cooldown-seconds", 604800L));
            if (seconds < 1 || seconds > max) {
                sender.sendMessage(ChatColor.RED + "Кулдаун должен быть от 1 до " + max + " секунд.");
                return;
            }
            zone.cooldownSeconds = seconds;
            zone.nextSpawnAt = System.currentTimeMillis() + seconds * 1000L;
            saveZones();
            sender.sendMessage(ChatColor.GREEN + "Кулдаун зоны '" + zone.id + "' установлен: "
                    + formatDuration(seconds) + ". Отсчёт начался заново.");
        } catch (NumberFormatException ex) {
            sender.sendMessage(ChatColor.RED + "Кулдаун должен быть числом в секундах.");
        }
    }

    private void spawnNow(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(ChatColor.RED + "Использование: /mobzone spawn <зона>");
            return;
        }
        SpawnZone zone = zones.get(args[1].toLowerCase(Locale.ROOT));
        if (zone == null) {
            sender.sendMessage(ChatColor.RED + "Зона не найдена.");
            return;
        }
        int spawned = spawnPack(zone);
        zone.nextSpawnAt = System.currentTimeMillis() + zone.cooldownSeconds * 1000L;
        saveZones();
        sender.sendMessage(ChatColor.GREEN + "Создано мобов: " + spawned + "/" + zone.count
                + ". Кулдаун перезапущен.");
    }

    private void listZones(CommandSender sender) {
        if (zones.isEmpty()) {
            sender.sendMessage(ChatColor.YELLOW + "Зон спавна пока нет.");
            return;
        }
        sender.sendMessage(ChatColor.AQUA + "Зоны спавна (" + zones.size() + "):");
        for (SpawnZone zone : zones.values()) {
            long seconds = Math.max(0L, (zone.nextSpawnAt - System.currentTimeMillis()) / 1000L);
            sender.sendMessage(ChatColor.GRAY + "• " + ChatColor.WHITE + zone.id + ChatColor.GRAY
                    + " — " + zone.mobType.name() + " x" + zone.count
                    + ", следующий спавн через " + formatDuration(seconds));
        }
    }

    private void showInfo(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(ChatColor.RED + "Использование: /mobzone info <зона>");
            return;
        }
        SpawnZone zone = zones.get(args[1].toLowerCase(Locale.ROOT));
        if (zone == null) {
            sender.sendMessage(ChatColor.RED + "Зона не найдена.");
            return;
        }
        long remaining = Math.max(0L, (zone.nextSpawnAt - System.currentTimeMillis()) / 1000L);
        sender.sendMessage(ChatColor.AQUA + "Зона: " + zone.id);
        sender.sendMessage(ChatColor.GRAY + "Мир: " + zone.worldName);
        sender.sendMessage(ChatColor.GRAY + "Моб: " + zone.mobType.name());
        sender.sendMessage(ChatColor.GRAY + "Пачка: " + zone.count);
        sender.sendMessage(ChatColor.GRAY + "Кулдаун: " + formatDuration(zone.cooldownSeconds));
        sender.sendMessage(ChatColor.GRAY + "До следующей пачки: " + formatDuration(remaining));
        sender.sendMessage(ChatColor.GRAY + "Координаты: X " + zone.minX + ".." + zone.maxX
                + ", Y " + zone.minY + ".." + zone.maxY
                + ", Z " + zone.minZ + ".." + zone.maxZ);
    }

    private void removeZone(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(ChatColor.RED + "Использование: /mobzone remove <зона>");
            return;
        }
        SpawnZone removed = zones.remove(args[1].toLowerCase(Locale.ROOT));
        if (removed == null) {
            sender.sendMessage(ChatColor.RED + "Зона не найдена.");
            return;
        }
        saveZones();
        sender.sendMessage(ChatColor.GREEN + "Зона '" + removed.id + "' удалена. Уже появившиеся мобы останутся.");
    }

    private void sendHelp(CommandSender sender, String label) {
        sender.sendMessage(ChatColor.AQUA + "MobSpawn — команды:");
        sender.sendMessage(ChatColor.YELLOW + "/" + label + " wand" + ChatColor.GRAY + " — получить топор выделения");
        sender.sendMessage(ChatColor.YELLOW + "/" + label + " create <id> <моб> <кол-во> <сек>" + ChatColor.GRAY + " — создать зону");
        sender.sendMessage(ChatColor.YELLOW + "/" + label + " setmob <id> <моб>" + ChatColor.GRAY + " — сменить моба");
        sender.sendMessage(ChatColor.YELLOW + "/" + label + " setcount <id> <кол-во>" + ChatColor.GRAY + " — размер пачки");
        sender.sendMessage(ChatColor.YELLOW + "/" + label + " setcooldown <id> <сек>" + ChatColor.GRAY + " — кулдаун");
        sender.sendMessage(ChatColor.YELLOW + "/" + label + " spawn <id>" + ChatColor.GRAY + " — вызвать пачку сейчас");
        sender.sendMessage(ChatColor.YELLOW + "/" + label + " list | info <id> | remove <id>");
        sender.sendMessage(ChatColor.DARK_GRAY + "Алиас команды: /mz");
    }

    private String formatDuration(long seconds) {
        if (seconds < 60) return seconds + " сек.";
        if (seconds < 3600) return (seconds / 60) + " мин. " + (seconds % 60) + " сек.";
        if (seconds < 86400) return (seconds / 3600) + " ч. " + ((seconds % 3600) / 60) + " мин.";
        return (seconds / 86400) + " д. " + ((seconds % 86400) / 3600) + " ч.";
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("mobspawn.admin")) return List.of();

        if (args.length == 1) {
            return filter(List.of("wand", "create", "setmob", "setcount", "setcooldown",
                    "spawn", "list", "info", "remove", "help"), args[0]);
        }
        if (args.length == 2 && !args[0].equalsIgnoreCase("create")
                && !args[0].equalsIgnoreCase("wand") && !args[0].equalsIgnoreCase("help")) {
            return filter(new ArrayList<>(zones.keySet()), args[1]);
        }
        if ((args.length == 3 && args[0].equalsIgnoreCase("create"))
                || (args.length == 3 && args[0].equalsIgnoreCase("setmob"))) {
            return filter(allowedMobNames(), args[2]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("setcount")) return List.of("1", "3", "5", "10", "20");
        if (args.length == 4 && args[0].equalsIgnoreCase("create")) return List.of("5", "10", "20");
        return List.of();
    }

    private List<String> allowedMobNames() {
        List<String> names = new ArrayList<>();
        for (EntityType type : EntityType.values()) {
            if (isAllowedMob(type)) names.add(type.name());
        }
        return names;
    }

    private List<String> filter(List<String> values, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        return values.stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(lower)).toList();
    }

    private static final class Selection {
        private Location pos1;
        private Location pos2;
    }

    private static final class SpawnZone {
        private final String id;
        private final UUID worldId;
        private final String worldName;
        private final int minX;
        private final int minY;
        private final int minZ;
        private final int maxX;
        private final int maxY;
        private final int maxZ;
        private EntityType mobType;
        private int count;
        private long cooldownSeconds;
        private long nextSpawnAt;

        private SpawnZone(String id, UUID worldId, String worldName,
                          int minX, int minY, int minZ,
                          int maxX, int maxY, int maxZ,
                          EntityType mobType, int count,
                          long cooldownSeconds, long nextSpawnAt) {
            this.id = id;
            this.worldId = worldId;
            this.worldName = worldName;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
            this.mobType = mobType;
            this.count = count;
            this.cooldownSeconds = cooldownSeconds;
            this.nextSpawnAt = nextSpawnAt;
        }
    }
}