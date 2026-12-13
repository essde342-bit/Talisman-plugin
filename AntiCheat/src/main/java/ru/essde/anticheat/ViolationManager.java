package ru.essde.anticheat;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

final class ViolationManager {
    private final AntiCheatPlugin plugin;
    private final Map<UUID, Map<String, Entry>> levels = new HashMap<>();
    private final Map<UUID, Boolean> alerts = new HashMap<>();
    private final Path logFile;
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private static final long MAX_LOG_BYTES = 5L * 1024 * 1024;

    ViolationManager(AntiCheatPlugin plugin) {
        this.plugin = plugin;
        logFile = plugin.getDataFolder().toPath().resolve("violations.log");
        try { Files.createDirectories(plugin.getDataFolder().toPath()); }
        catch (IOException exception) { plugin.getLogger().warning("Could not create AntiCheat data folder: " + exception.getMessage()); }
    }

    synchronized void addViolation(Player player, String checkId, String detail) {
        long now = System.currentTimeMillis();
        Entry entry = levels.computeIfAbsent(player.getUniqueId(), ignored -> new HashMap<>())
                .computeIfAbsent(checkId, ignored -> new Entry(now));
        decay(entry, now);
        if (entry.level <= 0.0) entry.lastDecayAt = now; // отсчёт спада заново
        int threshold = Math.max(1, plugin.getConfig().getInt("violations.alert-threshold", 3));
        entry.alertedBand = Math.min(entry.alertedBand, (int) (entry.level / threshold));
        entry.level += 1.0;
        int band = (int) (entry.level / threshold);
        boolean alert = band > entry.alertedBand;
        long cooldown = Math.max(0L, plugin.getConfig().getLong("violations.flag-cooldown-ms", 1800L));
        // кулдаун режет только спам в логе, оповещение о пороге он не съедает
        if (!alert && now - entry.lastMessageAt < cooldown) return;
        entry.lastMessageAt = now;
        String line = Instant.now() + " player=" + player.getName() + " uuid=" + player.getUniqueId()
                + " check=" + checkId + " vl=" + String.format(java.util.Locale.US, "%.1f", entry.level)
                + " detail=" + detail;
        plugin.getLogger().warning(line);
        appendLog(line);
        if (alert) {
            entry.alertedBand = band;
            sendStaffAlert(player, checkId, entry.level, detail);
        }
    }

    synchronized Map<String, Double> snapshot(UUID playerId) {
        Map<String, Double> result = new LinkedHashMap<>();
        Map<String, Entry> playerLevels = levels.get(playerId);
        if (playerLevels == null) return result;
        long now = System.currentTimeMillis();
        playerLevels.entrySet().removeIf(entry -> {
            decay(entry.getValue(), now);
            if (entry.getValue().level <= 0.0) return true;
            result.put(entry.getKey(), entry.getValue().level);
            return false;
        });
        if (playerLevels.isEmpty()) levels.remove(playerId);
        return result;
    }

    synchronized void reset(UUID playerId) { levels.remove(playerId); }

    synchronized boolean toggleAlerts(UUID playerId) {
        boolean next = !alertsEnabled(playerId);
        alerts.put(playerId, next);
        return next;
    }

    private boolean alertsEnabled(UUID playerId) { return alerts.getOrDefault(playerId, true); }

    private void decay(Entry entry, long now) {
        long interval = Math.max(1L, plugin.getConfig().getLong("violations.decay-seconds", 45L)) * 1000L;
        long elapsed = now - entry.lastDecayAt;
        if (elapsed < interval) return;
        long steps = elapsed / interval;
        entry.level = Math.max(0.0, entry.level - steps);
        entry.lastDecayAt += steps * interval;
    }

    private void sendStaffAlert(Player player, String checkId, double vl, String detail) {
        String format = plugin.getConfig().getString("messages.alert",
                "&c{player} &7подозрение: &f{check} &8| &7VL: &c{vl} &8| &7{detail}");
        String message = color(format.replace("{player}", player.getName()).replace("{check}", checkId)
                .replace("{vl}", String.format(java.util.Locale.US, "%.1f", vl)).replace("{detail}", detail));
        for (Player staff : Bukkit.getOnlinePlayers())
            if (staff.hasPermission("anticheat.alert") && alertsEnabled(staff.getUniqueId())) staff.sendMessage(message);
    }

    /** Диск пишется в отдельном потоке, чтобы флаги не тормозили тик. */
    private void appendLog(String line) {
        writer.execute(() -> write(line));
    }

    private void write(String line) {
        try {
            if (Files.exists(logFile) && Files.size(logFile) > MAX_LOG_BYTES)
                Files.move(logFile, logFile.resolveSibling("violations.log.1"), StandardCopyOption.REPLACE_EXISTING);
            Files.writeString(logFile, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException exception) {
            plugin.getLogger().warning("Could not write violations.log: " + exception.getMessage());
        }
    }

    void close() {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(3, TimeUnit.SECONDS)) plugin.getLogger().warning("violations.log was not fully written");
        } catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
    }

    static String color(String text) { return ChatColor.translateAlternateColorCodes('&', text); }

    private static final class Entry {
        private double level;
        private long lastDecayAt;
        private long lastMessageAt;
        private int alertedBand;
        private Entry(long now) { lastDecayAt = now; }
    }
}