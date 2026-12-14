package ru.essde.playercheck;

import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PlayerCheckPlugin extends JavaPlugin implements Listener {

    private static final String USE_PERMISSION = "playercheck.use";
    private static final String CONTACT_COMMAND = "contact";
    private static final Pattern DURATION_PATTERN = Pattern.compile(
            "(?i)^\\+?(\\d+)\\s*(s|sec|secs|сек(?:унд[аы]?)?|m|min|mins|мин(?:ут[аы]?)?|h|hr|hrs|ч|час(?:а|ов)?)$"
    );

    private final Map<UUID, CheckSession> sessions = new HashMap<>();
    private final Map<UUID, Integer> titleTasks = new HashMap<>();
    private File historyFile;
    private int timerTask = -1;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        historyFile = new File(getDataFolder(), "history.yml");

        registerCommand("check", new CheckCommand());
        registerCommand("uncheck", new UncheckCommand());
        registerCommand("checktime", new CheckTimeCommand());
        registerCommand("contact", new ContactCommand());
        registerCommand("checklist", new CheckListCommand());

        getServer().getPluginManager().registerEvents(this, this);
        timerTask = Bukkit.getScheduler().scheduleSyncRepeatingTask(this, this::updateTimers, 20L, 20L);
        getLogger().info("PlayerCheck 1.0.0 enabled.");
    }

    @Override
    public void onDisable() {
        if (timerTask != -1) {
            Bukkit.getScheduler().cancelTask(timerTask);
        }
        for (Integer taskId : titleTasks.values()) {
            Bukkit.getScheduler().cancelTask(taskId);
        }
        titleTasks.clear();
        for (CheckSession session : sessions.values()) {
            session.bossBar.removeAll();
        }
        sessions.clear();
    }

    private void registerCommand(String name, TabExecutor executor) {
        var command = getCommand(name);
        if (command == null) {
            throw new IllegalStateException("Command missing from plugin.yml: " + name);
        }
        command.setExecutor(executor);
        command.setTabCompleter(executor);
    }

    private String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text);
    }

    private String prefix() {
        return color(getConfig().getString("messages.prefix", "&8[&6Проверка&8] "));
    }

    private void message(CommandSender recipient, String key) {
        recipient.sendMessage(prefix() + color(getConfig().getString("messages." + key, "&cMissing message: " + key)));
    }

    private void message(CommandSender recipient, String key, Map<String, String> replacements) {
        String text = getConfig().getString("messages." + key, "&cMissing message: " + key);
        for (Map.Entry<String, String> entry : replacements.entrySet()) {
            text = text.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        recipient.sendMessage(prefix() + color(text));
    }

    private boolean hasUsePermission(CommandSender sender) {
        if (sender.hasPermission(USE_PERMISSION)) {
            return true;
        }
        message(sender, "no-permission");
        return false;
    }

    private Player findOnlinePlayer(String name) {
        return Bukkit.getPlayerExact(name);
    }

    private CheckSession getSession(Player player) {
        return sessions.get(player.getUniqueId());
    }

    private boolean isChecking(Player player) {
        return sessions.containsKey(player.getUniqueId());
    }

    private boolean startCheck(CommandSender staff, Player target, String reason) {
        if (isChecking(target)) {
            message(staff, "already-checking");
            return false;
        }

        long now = System.currentTimeMillis();
        long duration = Math.max(30L, getConfig().getLong("check-duration-seconds", 180L)) * 1000L;
        BossBar bossBar = Bukkit.createBossBar(
                color(getConfig().getString("messages.bossbar", "&cПроверка на читы: &f{time}")
                        .replace("{time}", formatTime(duration))),
                BarColor.RED,
                BarStyle.SOLID
        );

        CheckSession session = new CheckSession(
                target.getUniqueId(),
                target.getName(),
                staff.getName(),
                staff instanceof Player player ? player.getUniqueId() : null,
                reason,
                now,
                now + duration,
                bossBar
        );
        sessions.put(target.getUniqueId(), session);

        bossBar.addPlayer(target);
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.hasPermission(USE_PERMISSION) && !online.getUniqueId().equals(target.getUniqueId())) {
                bossBar.addPlayer(online);
            }
        }

        String title = color(getConfig().getString(
                "messages.title",
                "&cВас вызвали на проверку читов."
        ));
        String subtitle = color(getConfig().getString(
                "messages.subtitle",
                "&7Подробности в чате"
        ));
        target.sendTitle(title, subtitle, 5, 100, 10);

        message(target, "called", Map.of(
                "time", formatDurationWords(duration),
                "staff", staff.getName(),
                "reason", reason
        ));

        String discord = getConfig().getString("discord-link", "");
        String telegram = getConfig().getString("telegram-link", "");
        if (discord != null && !discord.isBlank()) {
            target.sendMessage(prefix() + color("&7Discord: &b" + discord));
        }
        if (telegram != null && !telegram.isBlank()) {
            target.sendMessage(prefix() + color("&7Telegram: &b" + telegram));
        }

        message(staff, "started", Map.of("player", target.getName(), "reason", reason));
        staffLog("&e" + staff.getName() + " &7вызвал на проверку игрока &f" + target.getName()
                + "&7. Причина: &f" + reason);
        updateBossBar(session, now);
        return true;
    }

    private void finishCheck(CommandSender staff, Player target, String result) {
        CheckSession session = sessions.remove(target.getUniqueId());
        if (session == null) {
            message(staff, "not-checking");
            return;
        }

        session.bossBar.removeAll();
        Integer titleTaskId = titleTasks.remove(target.getUniqueId());
        if (titleTaskId != null) {
            Bukkit.getScheduler().cancelTask(titleTaskId);
        }

        message(target, "released");
        message(staff, "finished", Map.of(
                "player", target.getName(),
                "result", result
        ));
        staffLog("&aПроверка игрока &f" + target.getName() + " &aзавершена. Результат: &f" + result);
        saveHistory(session, "finished", result);
    }

    private void extendCheck(CommandSender staff, Player target, String durationText) {
        CheckSession session = getSession(target);
        if (session == null) {
            message(staff, "not-checking");
            return;
        }

        long amount;
        try {
            amount = parseDuration(durationText);
        } catch (IllegalArgumentException exception) {
            message(staff, "invalid-time");
            return;
        }

        long now = System.currentTimeMillis();
        session.expiresAt = Math.max(now, session.expiresAt) + amount;
        session.expiryAnnounced = false;
        session.bossBar.setColor(BarColor.RED);
        message(staff, "time-added", Map.of(
                "player", target.getName(),
                "time", formatTime(amount),
                "remaining", formatTime(session.expiresAt - now)
        ));
        message(target, "time-extended", Map.of("time", formatTime(session.expiresAt - now)));
        updateBossBar(session, now);
    }

    private long parseDuration(String input) {
        Matcher matcher = DURATION_PATTERN.matcher(input.trim());
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Invalid time format");
        }

        long amount;
        try {
            amount = Long.parseLong(matcher.group(1));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Invalid time value");
        }
        if (amount < 1) {
            throw new IllegalArgumentException("Time must be positive");
        }

        String unit = matcher.group(2).toLowerCase(Locale.ROOT);
        long multiplier;
        if (unit.startsWith("s") || unit.startsWith("сек")) {
            multiplier = 1_000L;
        } else if (unit.startsWith("m") || unit.startsWith("мин")) {
            multiplier = 60_000L;
        } else {
            multiplier = 3_600_000L;
        }

        try {
            long result = Math.multiplyExact(amount, multiplier);
            if (result > 7L * 24L * 60L * 60L * 1000L) {
                throw new IllegalArgumentException("Time cannot exceed seven days");
            }
            return result;
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("Time is too large");
        }
    }

    private void updateTimers() {
        long now = System.currentTimeMillis();
        for (CheckSession session : new ArrayList<>(sessions.values())) {
            updateBossBar(session, now);
            if (now >= session.expiresAt && !session.expiryAnnounced) {
                session.expiryAnnounced = true;
                session.bossBar.setColor(BarColor.PURPLE);
                session.bossBar.setTitle(color("&cВремя проверки истекло — ожидай решения модератора"));
                staffLog("&cВремя проверки игрока &f" + session.playerName + "&c истекло.");
            }
        }
    }

    private void updateBossBar(CheckSession session, long now) {
        long remaining = Math.max(0L, session.expiresAt - now);
        long total = Math.max(1L, session.expiresAt - session.startedAt);
        session.bossBar.setProgress(Math.max(0.0, Math.min(1.0, (double) remaining / total)));
        if (!session.expiryAnnounced) {
            session.bossBar.setTitle(color(getConfig().getString(
                    "messages.bossbar",
                    "&cПроверка на читы: &f{time}"
            ).replace("{time}", formatTime(remaining))));
        }
    }

    private String formatTime(long millis) {
        long seconds = Math.max(0L, (millis + 999L) / 1000L);
        long hours = seconds / 3600L;
        long minutes = (seconds % 3600L) / 60L;
        long secs = seconds % 60L;
        if (hours > 0) {
            return String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, secs);
        }
        return String.format(Locale.ROOT, "%02d:%02d", minutes, secs);
    }

    private String formatDurationWords(long millis) {
        long seconds = Math.max(1L, (millis + 999L) / 1000L);
        if (seconds % 3600L == 0) {
            long hours = seconds / 3600L;
            return hours + " " + russianWord(hours, "час", "часа", "часов");
        }
        if (seconds % 60L == 0) {
            long minutes = seconds / 60L;
            return minutes + " " + russianWord(minutes, "минута", "минуты", "минут");
        }
        return seconds + " " + russianWord(seconds, "секунда", "секунды", "секунд");
    }

    private String russianWord(long value, String one, String few, String many) {
        long lastTwo = value % 100L;
        long last = value % 10L;
        if (lastTwo >= 11L && lastTwo <= 14L) return many;
        if (last == 1L) return one;
        if (last >= 2L && last <= 4L) return few;
        return many;
    }

    private void contactStaff(Player target, String content) {
        CheckSession session = getSession(target);
        if (session == null) {
            message(target, "contact-not-checking");
            return;
        }

        String formatted = color("&8[&bКонтакт&8] &f" + target.getName() + "&7: &f" + content);
        boolean sentToOwner = false;
        if (session.staffId != null) {
            Player owner = Bukkit.getPlayer(session.staffId);
            if (owner != null) {
                owner.sendMessage(formatted);
                sentToOwner = true;
            }
        }

        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.hasPermission(USE_PERMISSION)
                    && !online.getUniqueId().equals(target.getUniqueId())
                    && (!sentToOwner || !online.getUniqueId().equals(session.staffId))) {
                online.sendMessage(formatted);
            }
        }

        getLogger().info("[CONTACT] " + target.getName() + ": " + content);
        message(target, "contact-sent");
    }

    private void staffLog(String message) {
        String formatted = prefix() + color(message);
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.hasPermission(USE_PERMISSION)) {
                online.sendMessage(formatted);
            }
        }
        getLogger().info(ChatColor.stripColor(formatted));
    }

    private void saveHistory(CheckSession session, String status, String result) {
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            getLogger().warning("Could not create plugin data folder.");
            return;
        }

        YamlConfiguration history = YamlConfiguration.loadConfiguration(historyFile);
        String key = "records." + session.startedAt + "-" + session.playerId;
        history.set(key + ".player", session.playerName);
        history.set(key + ".player-uuid", session.playerId.toString());
        history.set(key + ".staff", session.staffName);
        history.set(key + ".staff-uuid", session.staffId == null ? "CONSOLE" : session.staffId.toString());
        history.set(key + ".reason", session.reason);
        history.set(key + ".status", status);
        history.set(key + ".result", result);
        history.set(key + ".started-at", Instant.ofEpochMilli(session.startedAt).toString());
        history.set(key + ".ended-at", Instant.now().toString());

        try {
            history.save(historyFile);
        } catch (IOException exception) {
            getLogger().severe("Could not save check history: " + exception.getMessage());
        }
    }

    private List<String> onlineNames() {
        return Bukkit.getOnlinePlayers().stream().map(Player::getName).sorted().toList();
    }

    private boolean isFrozenCommandAllowed(String commandText) {
        String trimmed = commandText.trim();
        if (!trimmed.startsWith("/")) {
            return false;
        }
        String command = trimmed.substring(1).split("\\s+", 2)[0];
        int namespace = command.indexOf(':');
        if (namespace >= 0) {
            command = command.substring(namespace + 1);
        }
        return command.equalsIgnoreCase(CONTACT_COMMAND);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMove(PlayerMoveEvent event) {
        if (!isChecking(event.getPlayer()) || event.getTo() == null) {
            return;
        }
        var from = event.getFrom();
        var to = event.getTo();
        if (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ()) {
            event.setTo(from.clone().setDirection(to.getDirection()));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (isChecking(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent event) {
        if (isChecking(event.getPlayer())) {
            event.setCancelled(true);
            event.setVelocity(new Vector(0, 0, 0));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && isChecking(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        if (damager instanceof Player player && isChecking(player)) {
            event.setCancelled(true);
            return;
        }
        if (damager instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof Player player && isChecking(player)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (isChecking(event.getPlayer()) && !isFrozenCommandAllowed(event.getMessage())) {
            event.setCancelled(true);
            message(event.getPlayer(), "only-contact");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (isChecking(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (isChecking(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (isChecking(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (isChecking(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (isChecking(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && isChecking(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && isChecking(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && isChecking(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player && isChecking(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onItemConsume(PlayerItemConsumeEvent event) {
        if (isChecking(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onItemHeld(PlayerItemHeldEvent event) {
        if (isChecking(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        if (isChecking(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        CheckSession session = sessions.remove(player.getUniqueId());
        if (session == null) {
            return;
        }

        session.bossBar.removeAll();
        String reason = getConfig().getString("quit-ban-reason", "Выход во время проверки читов");
        if (getConfig().getBoolean("quit-ban-enabled", true)) {
            Bukkit.getBanList(BanList.Type.NAME).addBan(session.playerName, reason, null, session.staffName);
            staffLog("&cИгрок &f" + session.playerName + " &cвышел во время проверки и получил бан.");
            saveHistory(session, "quit-ban", reason);
        } else {
            staffLog("&cИгрок &f" + session.playerName + " &cвышел во время проверки.");
            saveHistory(session, "quit", "Выход во время проверки");
        }
    }

    private final class CheckCommand implements TabExecutor {
        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!hasUsePermission(sender)) return true;
            if (args.length < 1) {
                sender.sendMessage(prefix() + color("&cИспользование: /check <игрок> [причина]"));
                return true;
            }
            Player target = findOnlinePlayer(args[0]);
            if (target == null) {
                message(sender, "player-not-found");
                return true;
            }
            String reason = args.length > 1
                    ? String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length))
                    : "Подозрение в использовании читов";
            startCheck(sender, target, reason);
            return true;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            return args.length == 1 ? onlineNames() : List.of();
        }
    }

    private final class UncheckCommand implements TabExecutor {
        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!hasUsePermission(sender)) return true;
            if (args.length < 1) {
                sender.sendMessage(prefix() + color("&cИспользование: /uncheck <игрок> [результат]"));
                return true;
            }
            Player target = findOnlinePlayer(args[0]);
            if (target == null) {
                message(sender, "player-not-found");
                return true;
            }
            String result = args.length > 1
                    ? String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length))
                    : "Проверка завершена";
            finishCheck(sender, target, result);
            return true;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            return args.length == 1 ? onlineNames() : List.of();
        }
    }

    private final class CheckTimeCommand implements TabExecutor {
        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!hasUsePermission(sender)) return true;
            if (args.length < 2) {
                sender.sendMessage(prefix() + color("&cИспользование: /checktime <игрок> <время> &7(30s, 5m, 1h)"));
                return true;
            }
            Player target = findOnlinePlayer(args[0]);
            if (target == null) {
                message(sender, "player-not-found");
                return true;
            }
            extendCheck(sender, target, String.join("", java.util.Arrays.copyOfRange(args, 1, args.length)));
            return true;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            return args.length == 1 ? onlineNames() : List.of("30s", "5m", "1h");
        }
    }

    private final class ContactCommand implements TabExecutor {
        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("Эту команду может использовать только игрок.");
                return true;
            }
            if (!isChecking(player)) {
                message(player, "contact-not-checking");
                return true;
            }
            if (args.length == 0) {
                sender.sendMessage(prefix() + color("&cИспользование: /contact <сообщение>"));
                return true;
            }
            String content = String.join(" ", args).trim();
            if (content.length() >= 2 && content.startsWith("\"") && content.endsWith("\"")) {
                content = content.substring(1, content.length() - 1);
            }
            contactStaff(player, content);
            return true;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            return List.of();
        }
    }

    private final class CheckListCommand implements TabExecutor {
        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!hasUsePermission(sender)) return true;
            if (sessions.isEmpty()) {
                message(sender, "list-empty");
                return true;
            }
            sender.sendMessage(prefix() + color("&eАктивные проверки:"));
            for (CheckSession session : sessions.values()) {
                sender.sendMessage(color("&7- &f" + session.playerName + " &7| осталось: &e"
                        + formatTime(session.expiresAt - System.currentTimeMillis())
                        + " &7| модератор: &f" + session.staffName));
            }
            return true;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            return List.of();
        }
    }

    private static final class CheckSession {
        private final UUID playerId;
        private final String playerName;
        private final String staffName;
        private final UUID staffId;
        private final String reason;
        private final long startedAt;
        private long expiresAt;
        private final BossBar bossBar;
        private boolean expiryAnnounced;

        private CheckSession(
                UUID playerId,
                String playerName,
                String staffName,
                UUID staffId,
                String reason,
                long startedAt,
                long expiresAt,
                BossBar bossBar
        ) {
            this.playerId = playerId;
            this.playerName = playerName;
            this.staffName = staffName;
            this.staffId = staffId;
            this.reason = reason;
            this.startedAt = startedAt;
            this.expiresAt = expiresAt;
            this.bossBar = bossBar;
        }
    }
}
