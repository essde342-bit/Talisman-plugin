package ru.essde.sethome;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.*;

public final class SetHomePlugin extends JavaPlugin implements Listener, CommandExecutor {
    private static final int TELEPORT_SECONDS = 7;
    private static final int MAX_PERMISSION_LIMIT = 100;

    private final Map<UUID, Map<String, Home>> homes = new HashMap<>();
    private final Map<UUID, PendingTeleport> pendingTeleports = new HashMap<>();
    private File homesFile;

    @Override
    public void onEnable() {
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            getLogger().severe("Could not create plugin data folder.");
        }
        homesFile = new File(getDataFolder(), "homes.yml");
        loadHomes();
        for (String commandName : List.of("sethome", "home", "delhome", "homes")) {
            Objects.requireNonNull(getCommand(commandName), "Missing command " + commandName).setExecutor(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("SetHome enabled. Loaded " + homes.values().stream().mapToInt(Map::size).sum() + " homes.");
    }

    @Override
    public void onDisable() {
        for (PendingTeleport pending : pendingTeleports.values()) pending.stop();
        pendingTeleports.clear();
        saveHomes();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Эту команду может использовать только игрок.");
            return true;
        }
        if (!player.hasPermission("sethome.use")) {
            player.sendMessage("§cУ тебя нет прав на использование этой команды.");
            return true;
        }

        String name = args.length == 0 ? "home" : normalizeName(args[0]);
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "sethome" -> setHome(player, name);
            case "home" -> teleportHome(player, name);
            case "delhome" -> deleteHome(player, name);
            case "homes" -> listHomes(player);
            default -> { return false; }
        }
        return true;
    }

    private void setHome(Player player, String name) {
        Map<String, Home> playerHomes = homes.computeIfAbsent(player.getUniqueId(), ignored -> new HashMap<>());
        int limit = getHomeLimit(player);
        if (!playerHomes.containsKey(name) && playerHomes.size() >= limit) {
            player.sendMessage("§cДостигнут лимит домов: §e" + playerHomes.size() + "/" + limit
                    + "§c. Удали один через §e/delhome <название>§c или получи больше прав.");
            return;
        }
        playerHomes.put(name, Home.from(player.getLocation()));
        saveHomes();
        player.sendMessage("§aТочка дома §e" + name + " §aустановлена. §7(" + playerHomes.size() + "/" + limit + ")");
    }

    private void teleportHome(Player player, String name) {
        if (pendingTeleports.containsKey(player.getUniqueId())) {
            player.sendMessage("§eТы уже ожидаешь телепортацию.");
            return;
        }
        Home home = homes.getOrDefault(player.getUniqueId(), Collections.emptyMap()).get(name);
        if (home == null) {
            player.sendMessage("§cДом §e" + name + " §cне найден. Используй §e/homes§c.");
            return;
        }
        World world = Bukkit.getWorld(home.worldName());
        if (world == null) {
            player.sendMessage("§cМир, в котором находится этот дом, сейчас недоступен.");
            return;
        }
        Location destination = home.toLocation(world);
        Location lockedAt = player.getLocation().clone();
        BossBar bossBar = Bukkit.createBossBar("Телепортация через " + TELEPORT_SECONDS + " сек.",
                BarColor.BLUE, BarStyle.SOLID);
        bossBar.setProgress(1.0);
        bossBar.addPlayer(player);
        PendingTeleport pending = new PendingTeleport(player, destination, lockedAt, bossBar);
        pendingTeleports.put(player.getUniqueId(), pending);
        pending.task = Bukkit.getScheduler().runTaskTimer(this, pending, 20L, 20L);
    }

    private void deleteHome(Player player, String name) {
        Map<String, Home> playerHomes = homes.get(player.getUniqueId());
        if (playerHomes == null || playerHomes.remove(name) == null) {
            player.sendMessage("§cДом §e" + name + " §cне найден.");
            return;
        }
        if (playerHomes.isEmpty()) homes.remove(player.getUniqueId());
        saveHomes();
        player.sendMessage("§aДом §e" + name + " §aудалён.");
    }

    private void listHomes(Player player) {
        Map<String, Home> playerHomes = homes.getOrDefault(player.getUniqueId(), Collections.emptyMap());
        int limit = getHomeLimit(player);
        if (playerHomes.isEmpty()) {
            player.sendMessage("§cУ тебя пока нет домов. Создай: §e/sethome <название>");
            return;
        }
        player.sendMessage("§6Твои дома §7(" + playerHomes.size() + "/" + limit + "): §e"
                + String.join("§7, §e", new TreeSet<>(playerHomes.keySet())));
    }

    private int getHomeLimit(Player player) {
        int limit = 1;
        for (int i = 1; i <= MAX_PERMISSION_LIMIT; i++) {
            if (player.hasPermission("sethome.limit." + i)) limit = i;
        }
        return limit;
    }

    private String normalizeName(String input) {
        String name = input.toLowerCase(Locale.ROOT);
        if (!name.matches("[a-z0-9_\\-]{1,16}")) return "home";
        return name;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        PendingTeleport pending = pendingTeleports.get(event.getPlayer().getUniqueId());
        if (pending == null) return;
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) return;
        boolean movedPosition = from.getWorld() != to.getWorld()
                || from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ();
        if (movedPosition) {
            Location locked = pending.lockedAt.clone();
            locked.setYaw(to.getYaw());
            locked.setPitch(to.getPitch());
            event.setTo(locked);
            event.getPlayer().setVelocity(new Vector(0, 0, 0));
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        PendingTeleport pending = pendingTeleports.remove(event.getPlayer().getUniqueId());
        if (pending != null) pending.stop();
    }

    private void loadHomes() {
        if (!homesFile.exists()) return;
        YamlConfiguration config = YamlConfiguration.loadConfiguration(homesFile);
        ConfigurationSection section = config.getConfigurationSection("homes");
        if (section == null) return;
        for (String id : section.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(id);
                ConfigurationSection playerSection = section.getConfigurationSection(id);
                if (playerSection == null) continue;
                Map<String, Home> playerHomes = new HashMap<>();
                // Migrate old single-home format (homes.UUID.world) into homes.UUID.home.
                if (playerSection.isString("world")) {
                    Home legacy = readHome(playerSection);
                    if (legacy != null) playerHomes.put("home", legacy);
                } else {
                    for (String homeName : playerSection.getKeys(false)) {
                        ConfigurationSection homeSection = playerSection.getConfigurationSection(homeName);
                        if (homeSection == null) continue;
                        Home home = readHome(homeSection);
                        if (home != null) playerHomes.put(normalizeName(homeName), home);
                    }
                }
                if (!playerHomes.isEmpty()) homes.put(uuid, playerHomes);
            } catch (IllegalArgumentException exception) {
                getLogger().warning("Skipped invalid home entry: " + id);
            }
        }
        saveHomes();
    }

    private Home readHome(ConfigurationSection section) {
        String world = section.getString("world");
        if (world == null || world.isBlank()) return null;
        return new Home(world, section.getDouble("x"), section.getDouble("y"), section.getDouble("z"),
                (float) section.getDouble("yaw"), (float) section.getDouble("pitch"));
    }

    private void saveHomes() {
        YamlConfiguration config = new YamlConfiguration();
        for (Map.Entry<UUID, Map<String, Home>> playerEntry : homes.entrySet()) {
            for (Map.Entry<String, Home> homeEntry : playerEntry.getValue().entrySet()) {
                String path = "homes." + playerEntry.getKey() + "." + homeEntry.getKey();
                Home home = homeEntry.getValue();
                config.set(path + ".world", home.worldName());
                config.set(path + ".x", home.x());
                config.set(path + ".y", home.y());
                config.set(path + ".z", home.z());
                config.set(path + ".yaw", home.yaw());
                config.set(path + ".pitch", home.pitch());
            }
        }
        try {
            config.save(homesFile);
        } catch (IOException exception) {
            getLogger().severe("Could not save homes.yml: " + exception.getMessage());
        }
    }

    private record Home(String worldName, double x, double y, double z, float yaw, float pitch) {
        static Home from(Location location) {
            return new Home(Objects.requireNonNull(location.getWorld()).getName(), location.getX(),
                    location.getY(), location.getZ(), location.getYaw(), location.getPitch());
        }
        Location toLocation(World world) { return new Location(world, x, y, z, yaw, pitch); }
    }

    private final class PendingTeleport implements Runnable {
        private final Player player;
        private final Location destination;
        private final Location lockedAt;
        private final BossBar bossBar;
        private int secondsLeft = TELEPORT_SECONDS;
        private BukkitTask task;

        private PendingTeleport(Player player, Location destination, Location lockedAt, BossBar bossBar) {
            this.player = player; this.destination = destination; this.lockedAt = lockedAt; this.bossBar = bossBar;
        }
        @Override public void run() {
            if (!player.isOnline()) { finish(false); return; }
            secondsLeft--;
            if (secondsLeft <= 0) { finish(true); return; }
            bossBar.setTitle("Телепортация через " + secondsLeft + " сек.");
            bossBar.setProgress((double) secondsLeft / TELEPORT_SECONDS);
        }
        private void finish(boolean teleport) {
            pendingTeleports.remove(player.getUniqueId(), this);
            stop();
            if (teleport && player.isOnline()) {
                player.teleport(destination);
                player.sendMessage("§aТы телепортирован домой.");
            }
        }
        private void stop() {
            if (task != null) task.cancel();
            bossBar.removeAll();
        }
    }
}
