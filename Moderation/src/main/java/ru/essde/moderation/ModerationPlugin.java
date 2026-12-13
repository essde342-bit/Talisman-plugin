package ru.essde.moderation;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import io.papermc.paper.ban.BanListType;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ModerationPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    private static final Pattern DURATION_PART = Pattern.compile("(\\d+)([smhdw])", Pattern.CASE_INSENSITIVE);
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private final Map<UUID, MuteRecord> mutes = new ConcurrentHashMap<>();
    private final Map<String, String> knownIps = new HashMap<>();
    private File mutesFile;
    private File ipsFile;
    private BossBar restartBossBar;
    private BukkitTask restartTask;
    private long restartStartedAt;
    private long restartEndsAt;
    private long restartDurationMillis;
    private long lastRestartReminderIndex;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            getLogger().severe("Could not create plugin data folder.");
        }
        mutesFile = new File(getDataFolder(), "mutes.yml");
        ipsFile = new File(getDataFolder(), "known-ips.yml");
        loadMutes();
        loadKnownIps();
        Bukkit.getPluginManager().registerEvents(this, this);

        for (String commandName : List.of("ban", "unban", "mute", "kick", "banip", "inv", "gm", "trestart")) {
            if (getCommand(commandName) != null) {
                getCommand(commandName).setExecutor(this);
                getCommand(commandName).setTabCompleter(this);
            } else {
                getLogger().warning("Command missing from plugin.yml: " + commandName);
            }
        }
        getLogger().info("Moderation enabled. Loaded " + mutes.size() + " mute record(s).");
    }

    @Override
    public void onDisable() {
        stopRestartCountdown();
        saveMutes();
        saveKnownIps();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (player.getAddress() != null && player.getAddress().getAddress() != null) {
            knownIps.put(player.getName().toLowerCase(Locale.ROOT), player.getAddress().getAddress().getHostAddress());
            saveKnownIps();
        }
        if (restartBossBar != null) restartBossBar.addPlayer(player);
    }

    @EventHandler
    public void onChat(AsyncChatEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        MuteRecord record = mutes.get(uuid);
        if (record == null) return;

        if (!record.permanent && record.expiresAt <= System.currentTimeMillis()) {
            mutes.remove(uuid, record);
            Bukkit.getScheduler().runTask(this, this::saveMutes);
            return;
        }

        event.setCancelled(true);
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(this, () -> {
            MuteRecord current = mutes.get(uuid);
            if (current != null && player.isOnline()) {
                player.sendMessage(message("muted", Map.of("reason", current.reason)));
            }
        });
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "ban" -> handleBan(sender, args);
            case "unban" -> handleUnban(sender, args);
            case "mute" -> handleMute(sender, args);
            case "kick" -> handleKick(sender, args);
            case "banip" -> handleBanIp(sender, args);
            case "inv" -> handleInventory(sender, args);
            case "gm" -> handleGamemode(sender, args);
            case "trestart" -> handleRestart(sender, args);
            default -> false;
        };
    }

    private boolean handleBan(CommandSender sender, String[] args) {
        if (!hasPermission(sender, "moderation.ban")) return true;
        if (args.length < 3) {
            sender.sendMessage(color("&cИспользование: /ban <игрок> <10m|2h|7d|perm> <причина>"));
            return true;
        }
        String targetName = clean(args[0]);
        Duration duration = parseDuration(clean(args[1]));
        if (duration == null) {
            sender.sendMessage(message("invalid-duration"));
            return true;
        }
        String reason = joinTail(args, 2);
        Date expires = duration.permanent ? null : new Date(System.currentTimeMillis() + duration.millis);
        OfflinePlayer offlineTarget = Bukkit.getOfflinePlayer(targetName);
        Component banScreen = createBanScreen(targetName, sender.getName(), duration.label, reason);
        String storedBanScreen = LegacyComponentSerializer.legacySection().serialize(banScreen);
        offlineTarget.ban(storedBanScreen, expires, sender.getName());

        Player online = Bukkit.getPlayer(offlineTarget.getUniqueId());
        if (online != null) {
            online.kick(banScreen);
        }
        broadcastPunishment("ban", targetName, sender.getName(), duration.label, reason);
        return true;
    }

    private boolean handleUnban(CommandSender sender, String[] args) {
        if (!hasPermission(sender, "moderation.unban")) return true;
        if (args.length != 1) {
            sender.sendMessage(color("&cИспользование: /unban <игрок|IP>"));
            return true;
        }

        String targetName = clean(args[0]);
        boolean profileUnbanned = false;
        boolean ipUnbanned = false;

        // /ban stores a profile ban, while /banip stores an InetAddress ban.
        // Check both so /unban <player> also clears the player's remembered IP ban.
        if (!targetName.contains(".") && !targetName.contains(":")) {
            OfflinePlayer target = Bukkit.getOfflinePlayer(targetName);
            var profile = target.getPlayerProfile();
            var profileBans = Bukkit.getBanList(BanListType.PROFILE);
            if (profileBans.isBanned(profile)) {
                profileBans.pardon(profile);
                profileUnbanned = true;
            }
        }

        String ip = resolveIp(targetName);
        if (ip != null && isIpAddress(ip)) {
            try {
                InetAddress address = InetAddress.getByName(ip);
                var ipBans = Bukkit.getBanList(BanListType.IP);
                if (ipBans.isBanned(address)) {
                    ipBans.pardon(address);
                    ipUnbanned = true;
                }
            } catch (UnknownHostException exception) {
                getLogger().warning("Could not parse IP while unbanning '" + targetName + "': " + exception.getMessage());
            }
        }

        if (!profileUnbanned && !ipUnbanned) {
            sender.sendMessage(color("&eДля &f" + targetName + " &eне найдено активных банов."));
            return true;
        }

        List<String> removed = new ArrayList<>();
        if (profileUnbanned) removed.add("обычный бан");
        if (ipUnbanned) removed.add("IP-бан");
        sender.sendMessage(color("&aБлокировки для &f" + targetName + " &aсняты: &f" + String.join(", ", removed) + "&a."));
        return true;
    }

    private boolean handleMute(CommandSender sender, String[] args) {
        if (!hasPermission(sender, "moderation.mute")) return true;
        if (args.length < 3) {
            sender.sendMessage(color("&cИспользование: /mute <игрок> <10m|2h|7d|perm> <причина>"));
            return true;
        }
        String targetName = clean(args[0]);
        Duration duration = parseDuration(clean(args[1]));
        if (duration == null) {
            sender.sendMessage(message("invalid-duration"));
            return true;
        }
        String reason = joinTail(args, 2);
        OfflinePlayer offlineTarget = Bukkit.getOfflinePlayer(targetName);
        UUID uuid = offlineTarget.getUniqueId();
        MuteRecord record = new MuteRecord(
                duration.permanent ? 0L : System.currentTimeMillis() + duration.millis,
                duration.permanent,
                reason
        );
        mutes.put(uuid, record);
        saveMutes();

        broadcastPunishment("mute", targetName, sender.getName(), duration.label, reason);
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) {
            online.sendMessage(color("&cТебя замутили на &f" + duration.label + "&c. Причина: &f" + reason));
        }
        return true;
    }

    private boolean handleKick(CommandSender sender, String[] args) {
        if (!hasPermission(sender, "moderation.kick")) return true;
        if (args.length < 2) {
            sender.sendMessage(color("&cИспользование: /kick <игрок> <причина>"));
            return true;
        }
        String targetName = clean(args[0]);
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            sender.sendMessage(message("player-not-found"));
            return true;
        }
        String reason = joinTail(args, 1);
        broadcastPunishment("kick", targetName, sender.getName(), "", reason);
        target.kick(message("kick-screen", Map.of("reason", reason)));
        return true;
    }

    private boolean handleBanIp(CommandSender sender, String[] args) {
        if (!hasPermission(sender, "moderation.banip")) return true;
        if (args.length < 3) {
            sender.sendMessage(color("&cИспользование: /banip <игрок|IP> <10m|2h|7d|perm> <причина>"));
            return true;
        }
        String target = clean(args[0]);
        Duration duration = parseDuration(clean(args[1]));
        if (duration == null) {
            sender.sendMessage(message("invalid-duration"));
            return true;
        }
        String ip = resolveIp(target);
        if (ip == null) {
            sender.sendMessage(color("&cIP не найден. Игрок должен хотя бы один раз зайти на сервер, либо укажи IP напрямую."));
            return true;
        }
        if (!isIpAddress(ip)) {
            sender.sendMessage(color("&cНекорректный IP-адрес."));
            return true;
        }

        String reason = joinTail(args, 2);
        Date expires = duration.permanent ? null : new Date(System.currentTimeMillis() + duration.millis);
        Component banScreen = createBanScreen(target, sender.getName(), duration.label, reason);
        String storedBanScreen = LegacyComponentSerializer.legacySection().serialize(banScreen);
        try {
            InetAddress address = InetAddress.getByName(ip);
            Bukkit.getBanList(BanListType.IP).addBan(address, storedBanScreen, expires, sender.getName());
        } catch (UnknownHostException exception) {
            sender.sendMessage(color("&cНекорректный IP-адрес."));
            return true;
        }

        broadcastPunishment("banip", target, sender.getName(), duration.label, reason);
        for (Player online : new ArrayList<>(Bukkit.getOnlinePlayers())) {
            if (online.getAddress() != null && online.getAddress().getAddress() != null
                    && online.getAddress().getAddress().getHostAddress().equalsIgnoreCase(ip)) {
                online.kick(banScreen);
            }
        }
        return true;
    }

    private boolean handleInventory(CommandSender sender, String[] args) {
        if (!hasPermission(sender, "moderation.inv")) return true;
        if (!(sender instanceof Player viewer)) {
            sender.sendMessage(color("&cЭта команда доступна только игроку."));
            return true;
        }
        if (args.length != 1) {
            sender.sendMessage(color("&cИспользование: /inv <игрок>"));
            return true;
        }
        Player target = Bukkit.getPlayerExact(clean(args[0]));
        if (target == null) {
            sender.sendMessage(message("player-not-found"));
            return true;
        }
        Inventory targetInventory = target.getInventory();
        viewer.openInventory(targetInventory);
        viewer.sendMessage(color("&aОткрыт инвентарь игрока &f" + target.getName() + "&a. Изменения применяются сразу."));
        return true;
    }

    private boolean handleGamemode(CommandSender sender, String[] args) {
        if (!hasPermission(sender, "moderation.gm")) return true;
        if (args.length < 1 || args.length > 2) {
            sender.sendMessage(color("&cИспользование: /gm <0|1|2|3> [игрок]"));
            return true;
        }
        GameMode mode = switch (clean(args[0]).toLowerCase(Locale.ROOT)) {
            case "0", "s", "survival" -> GameMode.SURVIVAL;
            case "1", "c", "creative" -> GameMode.CREATIVE;
            case "2", "a", "adventure" -> GameMode.ADVENTURE;
            case "3", "sp", "spectator" -> GameMode.SPECTATOR;
            default -> null;
        };
        if (mode == null) {
            sender.sendMessage(color("&c0 — выживание, 1 — креатив, 2 — приключение, 3 — наблюдатель."));
            return true;
        }

        Player target;
        if (args.length == 2) {
            target = Bukkit.getPlayerExact(clean(args[1]));
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            sender.sendMessage(color("&cИз консоли используй: /gm <режим> <игрок>"));
            return true;
        }
        if (target == null) {
            sender.sendMessage(message("player-not-found"));
            return true;
        }

        target.setGameMode(mode);
        sender.sendMessage(color("&aРежим игрока &f" + target.getName() + " &aизменён на &f" + mode.name().toLowerCase(Locale.ROOT) + "&a."));
        if (!target.equals(sender)) {
            target.sendMessage(color("&aТвой режим игры изменён на &f" + mode.name().toLowerCase(Locale.ROOT) + "&a."));
        }
        return true;
    }


    private void broadcastPunishment(String type, String target, String admin, String duration, String reason) {
        String fallback = switch (type) {
            case "ban" -> "&c{admin} &7забанил игрока &f{target} &7на &e{duration}&7. Причина: &f{reason}";
            case "mute" -> "&c{admin} &7выдал мут игроку &f{target} &7на &e{duration}&7. Причина: &f{reason}";
            case "kick" -> "&c{admin} &7кикнул игрока &f{target}&7. Причина: &f{reason}";
            case "banip" -> "&c{admin} &7выдал IP-бан для &f{target} &7на &e{duration}&7. Причина: &f{reason}";
            default -> "&c{admin} &7выдал наказание игроку &f{target}&7. Причина: &f{reason}";
        };
        String text = getConfig().getString("announcements." + type, fallback)
                .replace("{admin}", admin)
                .replace("{target}", target)
                .replace("{duration}", duration)
                .replace("{reason}", reason);
        Bukkit.broadcast(color(text));
    }

    private boolean handleRestart(CommandSender sender, String[] args) {
        if (!hasPermission(sender, "moderation.restart")) return true;

        if (args.length == 1 && args[0].equalsIgnoreCase("cancel")) {
            if (restartTask == null) {
                sender.sendMessage(message("restart-not-running"));
                return true;
            }
            stopRestartCountdown();
            String text = getConfig().getString("restart.messages.cancelled", "&cАдминистратор {admin} отменил запланированный рестарт.");
            Bukkit.broadcast(color(text.replace("{admin}", sender.getName())));
            return true;
        }

        if (args.length != 1) {
            sender.sendMessage(color("&cИспользование: /trestart <время|cancel>. Примеры: 30s, 5m, 1h30m."));
            return true;
        }

        Duration duration = parseDuration(clean(args[0]));
        if (duration == null || duration.permanent || duration.millis < 1_000L || duration.millis > 604_800_000L) {
            sender.sendMessage(message("restart-invalid-time"));
            return true;
        }

        boolean replacing = restartTask != null;
        stopRestartCountdown();

        restartStartedAt = System.currentTimeMillis();
        restartDurationMillis = duration.millis;
        restartEndsAt = restartStartedAt + duration.millis;
        lastRestartReminderIndex = 0L;

        restartBossBar = Bukkit.createBossBar("", BarColor.RED, BarStyle.SOLID);
        restartBossBar.setVisible(true);
        for (Player online : Bukkit.getOnlinePlayers()) restartBossBar.addPlayer(online);
        updateRestartBossBar(duration.millis);

        restartTask = Bukkit.getScheduler().runTaskTimer(this, this::tickRestart, 0L, 20L);
        broadcastRestart(replacing ? "updated" : "started", formatRemaining(duration.millis), sender.getName());
        return true;
    }

    private void tickRestart() {
        long now = System.currentTimeMillis();
        long remaining = restartEndsAt - now;
        if (remaining <= 0L) {
            stopRestartCountdown();
            String text = getConfig().getString("restart.messages.now", "&cРестарт начинается прямо сейчас!");
            Bukkit.broadcast(color(text));
            Bukkit.getServer().restart();
            return;
        }

        updateRestartBossBar(remaining);

        long elapsedSeconds = Math.max(0L, (now - restartStartedAt) / 1_000L);
        long reminderIndex = elapsedSeconds / 15L;
        if (reminderIndex > lastRestartReminderIndex) {
            lastRestartReminderIndex = reminderIndex;
            broadcastRestart("reminder", formatRemaining(remaining), "");
        }
    }

    private void updateRestartBossBar(long remainingMillis) {
        if (restartBossBar == null) return;
        String time = formatRemaining(remainingMillis);
        String title = getConfig().getString("restart.bossbar-title", "&cРестарт сервера через &f{time}")
                .replace("{time}", time);
        restartBossBar.setTitle(LegacyComponentSerializer.legacySection().serialize(LEGACY.deserialize(title)));
        double progress = restartDurationMillis <= 0L ? 0.0D : remainingMillis / (double) restartDurationMillis;
        restartBossBar.setProgress(Math.max(0.0D, Math.min(1.0D, progress)));
    }

    private void broadcastRestart(String key, String time, String admin) {
        String fallback = switch (key) {
            case "started" -> "&c{admin} &7запланировал рестарт через &e{time}&7.";
            case "updated" -> "&c{admin} &7изменил время рестарта. До перезапуска: &e{time}&7.";
            default -> "&7Внимание! Сервер перезапустится через &e{time}&7.";
        };
        String text = getConfig().getString("restart.messages." + key, fallback)
                .replace("{time}", time)
                .replace("{admin}", admin == null ? "" : admin);
        Bukkit.broadcast(color(text));
    }

    private String formatRemaining(long millis) {
        long totalSeconds = Math.max(0L, (millis + 999L) / 1_000L);
        long days = totalSeconds / 86_400L;
        long hours = (totalSeconds % 86_400L) / 3_600L;
        long minutes = (totalSeconds % 3_600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (days > 0L) return String.format(Locale.ROOT, "%dд %02dч %02dм %02dс", days, hours, minutes, seconds);
        if (hours > 0L) return String.format(Locale.ROOT, "%dч %02dм %02dс", hours, minutes, seconds);
        if (minutes > 0L) return String.format(Locale.ROOT, "%dм %02dс", minutes, seconds);
        return seconds + "с";
    }

    private void stopRestartCountdown() {
        if (restartTask != null) {
            restartTask.cancel();
            restartTask = null;
        }
        if (restartBossBar != null) {
            restartBossBar.removeAll();
            restartBossBar.setVisible(false);
            restartBossBar = null;
        }
        restartStartedAt = 0L;
        restartEndsAt = 0L;
        restartDurationMillis = 0L;
        lastRestartReminderIndex = 0L;
    }

    private String resolveIp(String target) {
        if (target.contains(".") || target.contains(":")) return target;
        Player online = Bukkit.getPlayerExact(target);
        if (online != null && online.getAddress() != null && online.getAddress().getAddress() != null) {
            return online.getAddress().getAddress().getHostAddress();
        }
        return knownIps.get(target.toLowerCase(Locale.ROOT));
    }

    private boolean isIpAddress(String ip) {
        try {
            if (!ip.matches("[0-9a-fA-F:.]+")) return false;
            InetAddress.getByName(ip);
            return true;
        } catch (UnknownHostException exception) {
            return false;
        }
    }

    private Duration parseDuration(String input) {
        String value = input.toLowerCase(Locale.ROOT);
        if (List.of("perm", "permanent", "forever", "навсегда").contains(value)) {
            return new Duration(true, 0L, "навсегда");
        }
        Matcher matcher = DURATION_PART.matcher(value);
        long total = 0L;
        int end = 0;
        try {
            while (matcher.find()) {
                if (matcher.start() != end) return null;
                long amount = Long.parseLong(matcher.group(1));
                long multiplier = switch (matcher.group(2).toLowerCase(Locale.ROOT)) {
                    case "s" -> 1_000L;
                    case "m" -> 60_000L;
                    case "h" -> 3_600_000L;
                    case "d" -> 86_400_000L;
                    case "w" -> 604_800_000L;
                    default -> 0L;
                };
                total = Math.addExact(total, Math.multiplyExact(amount, multiplier));
                end = matcher.end();
            }
        } catch (ArithmeticException exception) {
            return null;
        }
        if (end != value.length() || total <= 0L) return null;
        return new Duration(false, total, value);
    }

    private String joinTail(String[] args, int start) {
        return clean(String.join(" ", java.util.Arrays.copyOfRange(args, start, args.length)));
    }

    private String clean(String input) {
        String result = input == null ? "" : input.trim();
        if (result.length() >= 2) {
            char first = result.charAt(0);
            char last = result.charAt(result.length() - 1);
            if ((first == 34 && last == 34) || (first == 39 && last == 39)) {
                result = result.substring(1, result.length() - 1).trim();
            }
        }
        return result;
    }

    private boolean hasPermission(CommandSender sender, String permission) {
        if (sender.hasPermission(permission) || sender.hasPermission("moderation.admin")) return true;
        sender.sendMessage(message("no-permission"));
        return false;
    }

    private Component createBanScreen(String target, String admin, String duration, String reason) {
        String text = """
                &8&m--------------------------------
                &c&l             VOID SMP
                &4&l          ДОСТУП ЗАКРЫТ
                &8&m--------------------------------

                &fИгрок: &b&l{target}
                &fАдминистратор: &e{admin}

                &fПричина блокировки:
                &c{reason}

                &fСрок блокировки: &6&l{duration}

                &fОбжалование и связь:
                &b&lTelegram: &f@VoidSMP0

                &8&m--------------------------------
                &7Если считаете блокировку ошибочной,
                &7свяжитесь с администрацией.
                &8&m--------------------------------
                """;
        text = text.replace("{target}", target)
                .replace("{admin}", admin)
                .replace("{duration}", duration)
                .replace("{reason}", reason);
        return color(text);
    }

    private Component message(String key) {
        return color(getConfig().getString("messages." + key, "&c" + key));
    }

    private Component message(String key, Map<String, String> placeholders) {
        String text = getConfig().getString("messages." + key, "&c" + key);
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            text = text.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return color(text);
    }

    private Component color(String input) {
        return LEGACY.deserialize(getConfig().getString("messages.prefix", "") + input);
    }

    private void loadMutes() {
        if (!mutesFile.exists()) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(mutesFile);
        for (String key : yaml.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(key);
                long expiresAt = yaml.getLong(key + ".expires-at");
                boolean permanent = yaml.getBoolean(key + ".permanent");
                String reason = yaml.getString(key + ".reason", "Не указана");
                if (!permanent && expiresAt <= System.currentTimeMillis()) continue;
                mutes.put(uuid, new MuteRecord(expiresAt, permanent, reason));
            } catch (IllegalArgumentException exception) {
                getLogger().warning("Skipping invalid mute entry: " + key);
            }
        }
    }

    private void saveMutes() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<UUID, MuteRecord> entry : mutes.entrySet()) {
            String key = entry.getKey().toString();
            MuteRecord record = entry.getValue();
            yaml.set(key + ".expires-at", record.expiresAt);
            yaml.set(key + ".permanent", record.permanent);
            yaml.set(key + ".reason", record.reason);
        }
        try {
            yaml.save(mutesFile);
        } catch (IOException exception) {
            getLogger().severe("Could not save mutes.yml: " + exception.getMessage());
        }
    }

    private void loadKnownIps() {
        if (!ipsFile.exists()) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(ipsFile);
        ConfigurationSection section = yaml.getConfigurationSection("players");
        if (section == null) return;
        for (String name : section.getKeys(false)) {
            String ip = section.getString(name);
            if (ip != null && !ip.isBlank()) knownIps.put(name.toLowerCase(Locale.ROOT), ip);
        }
    }

    private void saveKnownIps() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<String, String> entry : knownIps.entrySet()) {
            yaml.set("players." + entry.getKey(), entry.getValue());
        }
        try {
            yaml.save(ipsFile);
        } catch (IOException exception) {
            getLogger().severe("Could not save known-ips.yml: " + exception.getMessage());
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        if (name.equals("trestart") && args.length == 1) {
            return partial(List.of("cancel"), args[0]);
        }
        if (name.equals("gm") && args.length == 1) {
            return partial(List.of("0", "1", "2", "3"), args[0]);
        }
        if (List.of("ban", "unban", "mute", "kick", "banip", "inv").contains(name) && args.length == 1) {
            return partial(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[0]);
        }
        if (List.of("ban", "mute", "banip").contains(name) && args.length == 2) {
            return partial(List.of("10m", "1h", "1d", "7d", "perm"), args[1]);
        }
        if (name.equals("gm") && args.length == 2) {
            return partial(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
        }
        return List.of();
    }

    private List<String> partial(List<String> values, String token) {
        String lower = token.toLowerCase(Locale.ROOT);
        return values.stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(lower)).toList();
    }

    private record Duration(boolean permanent, long millis, String label) {}
    private record MuteRecord(long expiresAt, boolean permanent, String reason) {}
}
