package ru.essde.vanish;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class VanishPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private final Set<UUID> vanishedPlayers = ConcurrentHashMap.newKeySet();

    // A viewer can have one active bossbar announcement. Announcements to other
    // viewers continue independently if one viewer receives a newer message.
    private final Map<UUID, BossBarSession> bossBarsByViewer = new HashMap<>();
    private final Set<BossBarSession> activeBossBarSessions = new HashSet<>();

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
        for (BossBarSession session : new HashSet<>(activeBossBarSessions)) {
            session.stop();
        }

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

        if (commandName.equals("vboss") || commandName.equals("vtitle")) {
            if (!sender.hasPermission("vanish.broadcast")) {
                sender.sendMessage("§cУ тебя нет прав на создание объявлений.");
                return true;
            }

            if (args.length != 3) {
                sender.sendMessage("§eИспользование: §f/" + commandName + " <all|ник> \"текст\" <секунды>");
                return true;
            }

            List<Player> recipients = resolveRecipients(args[0], sender);
            if (recipients == null) return true;

            Double seconds = parseDuration(args[2], sender);
            if (seconds == null) return true;

            if (recipients.isEmpty()) {
                sender.sendMessage("§cНет игроков, которым можно показать объявление.");
                return true;
            }

            if (commandName.equals("vboss")) {
                startBossBar(recipients, args[1], seconds);
            } else {
                showTitle(recipients, args[1], seconds);
            }

            String destination = args[0].equalsIgnoreCase("all")
                    ? "всем онлайн-игрокам"
                    : "игроку " + recipients.get(0).getName();
            sender.sendMessage("§aОбъявление отправлено " + destination + " на "
                    + formatSeconds(seconds) + " сек.");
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

    private List<Player> resolveRecipients(String target, CommandSender sender) {
        if (target.equalsIgnoreCase("all")) {
            return new ArrayList<>(Bukkit.getOnlinePlayers());
        }

        Player player = Bukkit.getPlayerExact(target);
        if (player == null) {
            sender.sendMessage("§cИгрок §f" + target + " §cне найден или не находится онлайн.");
            return null;
        }

        List<Player> single = new ArrayList<>();
        single.add(player);
        return single;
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

    private void startBossBar(List<Player> recipients, String rawText, double seconds) {
        BossBarSession session = new BossBarSession(colorize(rawText), recipients);

        for (Player recipient : recipients) {
            BossBarSession previous = bossBarsByViewer.get(recipient.getUniqueId());
            if (previous != null) {
                previous.removeViewer(recipient);
            }

            session.addViewer(recipient);
        }

        if (session.hasViewers()) {
            activeBossBarSessions.add(session);
            session.start(seconds);
        }
    }

    private void showTitle(List<Player> recipients, String rawText, double seconds) {
        String title = colorize(rawText);
        int stayTicks = Math.max(2, (int) Math.ceil(seconds * 20.0));

        for (Player recipient : recipients) {
            recipient.sendTitle(title, "", 0, stayTicks, 5);
        }
    }

    private final class BossBarSession {
        private final BossBar bossBar;
        private final Set<UUID> viewers = new HashSet<>();
        private BukkitTask task;

        private BossBarSession(String title, List<Player> initialRecipients) {
            this.bossBar = Bukkit.createBossBar(title, BarColor.BLUE, BarStyle.SOLID);
            this.bossBar.setProgress(1.0);
        }

        private void addViewer(Player player) {
            viewers.add(player.getUniqueId());
            bossBarsByViewer.put(player.getUniqueId(), this);
            bossBar.addPlayer(player);
        }

        private void removeViewer(Player player) {
            UUID uuid = player.getUniqueId();
            if (!viewers.remove(uuid)) return;

            bossBarsByViewer.remove(uuid, this);
            bossBar.removePlayer(player);

            if (viewers.isEmpty()) {
                stop();
            }
        }

        private boolean hasViewers() {
            return !viewers.isEmpty();
        }

        private void start(double seconds) {
            long totalTicks = Math.max(2L, (long) Math.ceil(seconds * 20.0));
            final long[] elapsedTicks = {0L};

            task = Bukkit.getScheduler().runTaskTimer(VanishPlugin.this, () -> {
                if (viewers.isEmpty()) {
                    stop();
                    return;
                }

                elapsedTicks[0]++;
                double progress = Math.max(0.0, 1.0 - (double) elapsedTicks[0] / totalTicks);
                bossBar.setProgress(progress);

                if (elapsedTicks[0] >= totalTicks) {
                    stop();
                }
            }, 1L, 1L);
        }

        private void stop() {
            if (task != null) {
                task.cancel();
                task = null;
            }

            for (UUID uuid : new HashSet<>(viewers)) {
                bossBarsByViewer.remove(uuid, this);
            }
            viewers.clear();
            bossBar.removeAll();
            activeBossBarSessions.remove(this);
        }
    }

    private void enableVanish(Player player) {
        UUID uuid = player.getUniqueId();
        vanishedPlayers.add(uuid);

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

        BossBarSession session = bossBarsByViewer.get(uuid);
        if (session != null) {
            session.removeViewer(event.getPlayer());
        }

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
