package ru.essde.vanish;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class VanishPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private final Set<UUID> vanishedPlayers = ConcurrentHashMap.newKeySet();

    private BossBar activeBossBar;
    private BukkitTask bossBarTask;

    @Override
    public void onEnable() {
        String[] commands = {"vanish", "vboss", "vtitle"};
        for (String commandName : commands) {
            if (getCommand(commandName) == null) {
                getLogger().severe("Command '" + commandName + "' is missing from plugin.yml.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
            getCommand(commandName).setExecutor(this);
        }

        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("Vanish enabled.");
    }

    @Override
    public void onDisable() {
        stopBossBar();

        // Restore visibility cleanly if the plugin is reloaded or disabled.
        for (UUID uuid : new HashSet<>(vanishedPlayers)) {
            Player vanished = Bukkit.getPlayer(uuid);
            if (vanished != null) {
                for (Player viewer : Bukkit.getOnlinePlayers()) {
                    if (!viewer.equals(vanished)) {
                        viewer.showPlayer(this, vanished);
                    }
                }
            }
        }
        vanishedPlayers.clear();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String commandName = command.getName().toLowerCase();

        if (commandName.equals("vboss")) {
            if (!sender.hasPermission("vanish.broadcast")) {
                sender.sendMessage("§cУ тебя нет прав на создание объявлений.");
                return true;
            }
            if (args.length != 2) {
                sender.sendMessage("§eИспользование: §f/vboss \"текст\" <секунды>");
                return true;
            }

            Double seconds = parseDuration(args[1], sender);
            if (seconds == null) return true;
            startBossBar(args[0], seconds);
            sender.sendMessage("§aБоссбар показан всем игрокам на " + formatSeconds(seconds) + " сек.");
            return true;
        }

        if (commandName.equals("vtitle")) {
            if (!sender.hasPermission("vanish.broadcast")) {
                sender.sendMessage("§cУ тебя нет прав на создание объявлений.");
                return true;
            }
            if (args.length != 2) {
                sender.sendMessage("§eИспользование: §f/vtitle \"текст\" <секунды>");
                return true;
            }

            Double seconds = parseDuration(args[1], sender);
            if (seconds == null) return true;
            showTitle(args[0], seconds);
            sender.sendMessage("§aНадпись показана всем игрокам на " + formatSeconds(seconds) + " сек.");
            return true;
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage("Эту команду может использовать только игрок.");
            return true;
        }

        if (!player.hasPermission("vanish.use")) {
            player.sendMessage(Component.text("У тебя нет прав на использование vanish.", NamedTextColor.RED));
            return true;
        }

        if (!vanishedPlayers.contains(player.getUniqueId())) {
            enableVanish(player);
        } else {
            disableVanish(player);
        }
        return true;
    }

    private Double parseDuration(String raw, CommandSender sender) {
        try {
            double seconds = Double.parseDouble(raw);
            if (!Double.isFinite(seconds) || seconds < 0.1 || seconds > 3600.0) {
                sender.sendMessage("§cУкажи время от 0.1 до 3600 секунд.");
                return null;
            }
            return seconds;
        } catch (NumberFormatException exception) {
            sender.sendMessage("§cВремя должно быть числом в секундах. Например: 10 или 2.5.");
            return null;
        }
    }

    private String formatSeconds(double seconds) {
        if (seconds == Math.rint(seconds)) {
            return Long.toString((long) seconds);
        }
        return String.format(java.util.Locale.US, "%.1f", seconds);
    }

    private String colorize(String text) {
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    private void startBossBar(String rawText, double seconds) {
        stopBossBar();

        String title = colorize(rawText);
        activeBossBar = Bukkit.createBossBar(title, BarColor.BLUE, BarStyle.SOLID);
        activeBossBar.setProgress(1.0);
        for (Player online : Bukkit.getOnlinePlayers()) {
            activeBossBar.addPlayer(online);
        }

        long totalTicks = Math.max(2L, (long) Math.ceil(seconds * 20.0));
        final long[] elapsedTicks = {0L};

        bossBarTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (activeBossBar == null) return;

            elapsedTicks[0]++;
            double progress = Math.max(0.0, 1.0 - (double) elapsedTicks[0] / totalTicks);
            activeBossBar.setProgress(progress);

            if (elapsedTicks[0] >= totalTicks) {
                stopBossBar();
            }
        }, 1L, 1L);
    }

    private void stopBossBar() {
        if (bossBarTask != null) {
            bossBarTask.cancel();
            bossBarTask = null;
        }
        if (activeBossBar != null) {
            activeBossBar.removeAll();
            activeBossBar = null;
        }
    }

    private void showTitle(String rawText, double seconds) {
        String title = colorize(rawText);
        int stayTicks = Math.max(2, (int) Math.ceil(seconds * 20.0));
        for (Player online : Bukkit.getOnlinePlayers()) {
            online.sendTitle(title, "", 0, stayTicks, 5);
        }
    }

    private void enableVanish(Player player) {
        UUID uuid = player.getUniqueId();
        vanishedPlayers.add(uuid);

        // Hide the entity and its equipment from ordinary players.
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer.equals(player)) {
                continue;
            }

            if (viewer.hasPermission("vanish.see")) {
                viewer.showPlayer(this, player);
            } else {
                hideVanishedPlayerFrom(viewer, player);
                viewer.sendMessage(Component.text(
                        player.getName() + " покинул игру",
                        NamedTextColor.YELLOW
                ));
            }
        }

        player.sendMessage(Component.text("Режим скрытности включён.", NamedTextColor.GREEN));
    }

    private void disableVanish(Player player) {
        vanishedPlayers.remove(player.getUniqueId());

        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer.equals(player)) {
                continue;
            }

            viewer.showPlayer(this, player);
            if (!viewer.hasPermission("vanish.see")) {
                viewer.sendMessage(Component.text(
                        player.getName() + " присоединился к игре",
                        NamedTextColor.YELLOW
                ));
            }
        }

        player.sendMessage(Component.text("Режим скрытности выключен.", NamedTextColor.GREEN));
    }

    private void hideVanishedPlayerFrom(Player viewer, Player vanished) {
        viewer.hidePlayer(this, vanished);

        // Also send fake empty hand equipment packets to this viewer.
        // This does not alter the vanished player's real inventory.
        viewer.sendEquipmentChange(vanished, EquipmentSlot.HAND, null);
        viewer.sendEquipmentChange(vanished, EquipmentSlot.OFF_HAND, null);
    }

    private void refreshHiddenEquipment(Player vanished) {
        if (!vanishedPlayers.contains(vanished.getUniqueId())) return;

        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer.equals(vanished) || viewer.hasPermission("vanish.see")) continue;
            viewer.sendEquipmentChange(vanished, EquipmentSlot.HAND, null);
            viewer.sendEquipmentChange(vanished, EquipmentSlot.OFF_HAND, null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player joining = event.getPlayer();

        for (UUID uuid : vanishedPlayers) {
            Player vanished = Bukkit.getPlayer(uuid);
            if (vanished == null || vanished.equals(joining)) {
                continue;
            }

            if (joining.hasPermission("vanish.see")) {
                joining.showPlayer(this, vanished);
            } else {
                hideVanishedPlayerFrom(joining, vanished);
            }
        }

        if (activeBossBar != null) {
            activeBossBar.addPlayer(joining);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHeldSlotChange(PlayerItemHeldEvent event) {
        if (vanishedPlayers.contains(event.getPlayer().getUniqueId())) {
            Bukkit.getScheduler().runTask(this, () -> refreshHiddenEquipment(event.getPlayer()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHandSwap(PlayerSwapHandItemsEvent event) {
        if (vanishedPlayers.contains(event.getPlayer().getUniqueId())) {
            Bukkit.getScheduler().runTask(this, () -> refreshHiddenEquipment(event.getPlayer()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onItemDrop(PlayerDropItemEvent event) {
        if (vanishedPlayers.contains(event.getPlayer().getUniqueId())) {
            Bukkit.getScheduler().runTask(this, () -> refreshHiddenEquipment(event.getPlayer()));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        if (vanishedPlayers.remove(uuid)) {
            event.quitMessage(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerDeath(PlayerDeathEvent event) {
        if (vanishedPlayers.contains(event.getEntity().getUniqueId())) {
            event.deathMessage(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVanishedPlayerChat(AsyncPlayerChatEvent event) {
        if (!vanishedPlayers.contains(event.getPlayer().getUniqueId())) {
            return;
        }

        event.getRecipients().removeIf(viewer -> !viewer.hasPermission("vanish.see"));
    }
}
