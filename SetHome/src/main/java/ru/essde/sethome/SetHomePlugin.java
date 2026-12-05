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
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class SetHomePlugin extends JavaPlugin implements Listener, CommandExecutor {
    private static final int TELEPORT_SECONDS = 7;

    private final Map<UUID, Home> homes = new HashMap<>();
    private final Map<UUID, PendingTeleport> pendingTeleports = new HashMap<>();
    private File homesFile;

    @Override
    public void onEnable() {
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            getLogger().severe("Could not create plugin data folder.");
        }

        homesFile = new File(getDataFolder(), "homes.yml");
        loadHomes();

        Objects.requireNonNull(getCommand("sethome")).setExecutor(this);
        Objects.requireNonNull(getCommand("home")).setExecutor(this);
        Objects.requireNonNull(getCommand("delhome")).setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);

        getLogger().info("SetHome enabled. Loaded " + homes.size() + " homes.");
    }

    @Override
    public void onDisable() {
        for (PendingTeleport pending : pendingTeleports.values()) {
            pending.stop();
        }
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

        switch (command.getName().toLowerCase()) {
            case "sethome" -> setHome(player);
            case "home" -> teleportHome(player);
            case "delhome" -> deleteHome(player);
            default -> {
                return false;
            }
        }
        return true;
    }

    private void setHome(Player player) {
        Location location = player.getLocation();
        homes.put(player.getUniqueId(), Home.from(location));
        saveHomes();
        player.sendMessage("§aТочка дома установлена.");
    }

    private void teleportHome(Player player) {
        if (pendingTeleports.containsKey(player.getUniqueId())) {
            player.sendMessage("§eТы уже ожидаешь телепортацию.");
            return;
        }

        Home home = homes.get(player.getUniqueId());
        if (home == null) {
            player.sendMessage("§cУ тебя ещё нет дома. Создай его командой §e/sethome§c.");
            return;
        }

        World world = Bukkit.getWorld(home.worldName());
        if (world == null) {
            player.sendMessage("§cМир, в котором находится твой дом, сейчас недоступен.");
            return;
        }

        Location destination = home.toLocation(world);
        Location lockedAt = player.getLocation().clone();

        BossBar bossBar = Bukkit.createBossBar(
                "Телепортация через " + TELEPORT_SECONDS + " сек.",
                BarColor.BLUE,
                BarStyle.SOLID
        );
        bossBar.setProgress(1.0);
        bossBar.addPlayer(player);

        PendingTeleport pending = new PendingTeleport(player, destination, lockedAt, bossBar);
        pendingTeleports.put(player.getUniqueId(), pending);
        pending.task = Bukkit.getScheduler().runTaskTimer(this, pending, 20L, 20L);
    }

    private void deleteHome(Player player) {
        Home removed = homes.remove(player.getUniqueId());
        if (removed == null) {
            player.sendMessage("§cУ тебя нет установленного дома.");
            return;
        }

        saveHomes();
        player.sendMessage("§aТочка дома удалена.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        PendingTeleport pending = pendingTeleports.get(event.getPlayer().getUniqueId());
        if (pending == null) return;

        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) return;

        boolean movedPosition = from.getWorld() != to.getWorld()
                || from.getX() != to.getX()
                || from.getY() != to.getY()
                || from.getZ() != to.getZ();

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
        cancelTeleport(event.getPlayer().getUniqueId());
    }

    private void cancelTeleport(UUID playerId) {
        PendingTeleport pending = pendingTeleports.remove(playerId);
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
                ConfigurationSection homeSection = section.getConfigurationSection(id);
                if (homeSection == null) continue;

                String world = homeSection.getString("world");
                if (world == null || world.isBlank()) continue;

                homes.put(uuid, new Home(
                        world,
                        homeSection.getDouble("x"),
                        homeSection.getDouble("y"),
                        homeSection.getDouble("z"),
                        (float) homeSection.getDouble("yaw"),
                        (float) homeSection.getDouble("pitch")
                ));
            } catch (IllegalArgumentException exception) {
                getLogger().warning("Skipped invalid home entry: " + id);
            }
        }
    }

    private void saveHomes() {
        YamlConfiguration config = new YamlConfiguration();

        for (Map.Entry<UUID, Home> entry : homes.entrySet()) {
            String path = "homes." + entry.getKey();
            Home home = entry.getValue();

            config.set(path + ".world", home.worldName());
            config.set(path + ".x", home.x());
            config.set(path + ".y", home.y());
            config.set(path + ".z", home.z());
            config.set(path + ".yaw", home.yaw());
            config.set(path + ".pitch", home.pitch());
        }

        try {
            config.save(homesFile);
        } catch (IOException exception) {
            getLogger().severe("Could not save homes.yml: " + exception.getMessage());
        }
    }

    private record Home(String worldName, double x, double y, double z, float yaw, float pitch) {
        static Home from(Location location) {
            return new Home(
                    Objects.requireNonNull(location.getWorld()).getName(),
                    location.getX(),
                    location.getY(),
                    location.getZ(),
                    location.getYaw(),
                    location.getPitch()
            );
        }

        Location toLocation(World world) {
            return new Location(world, x, y, z, yaw, pitch);
        }
    }

    private final class PendingTeleport implements Runnable {
        private final Player player;
        private final Location destination;
        private final Location lockedAt;
        private final BossBar bossBar;
        private int secondsLeft = TELEPORT_SECONDS;
        private BukkitTask task;

        private PendingTeleport(Player player, Location destination, Location lockedAt, BossBar bossBar) {
            this.player = player;
            this.destination = destination;
            this.lockedAt = lockedAt;
            this.bossBar = bossBar;
        }

        @Override
        public void run() {
            if (!player.isOnline()) {
                finish(false);
                return;
            }

            secondsLeft--;
            if (secondsLeft <= 0) {
                finish(true);
                return;
            }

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
