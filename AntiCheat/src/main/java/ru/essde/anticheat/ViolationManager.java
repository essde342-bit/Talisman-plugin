package ru.essde.anticheat;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

final class ViolationManager {
    private final AntiCheatPlugin plugin;
    private final Map<UUID, Map<String, Entry>> levels = new HashMap<>();
    private final Map<UUID, Boolean> alerts = new HashMap<>();
    private final Path logFile;

    ViolationManager(AntiCheatPlugin plugin) {
        this.plugin = plugin;
        this.logFile = plugin.getDataFolder().toPath().resolve("violations.log");
        try {
            Files.createDirectories(plugin.getDataFolder().toPath());
        } catch (IOException exception) {
            plugin.getLogger().warning("Could not create AntiCheat data folder: " + exception.getMessage());
        }
    }

    synchronized void addViolation(Player player, String checkId, String detail) {
        long now = System.currentTimeMillis();
        Entry entry = levels.computeIfAbsent(player.getUniqueId(), ignored -> new HashMap<>())
                .computeIfAbsent(checkId, ignored -> new Entry(now));
        decay(entry, now);

        double before = entry.level;
        entry.level += 1.0;

        long cooldown = Math.max(0L, plugin.getConfig().getLong("violations.flag-cooldown-ms", 1800L));
        if (now - entry.lastMessageAt < cooldown) return;
        entry.lastMessageAt = now;

        String line = Instant.now() + " player=" + player.getName()
                + " uuid=" + player.getUniqueId()
                + " check=" + checkId
                + " vl=" + String.format(java.util.Locale.US, "%.1f", entry.level)
                + " detail=" + detail;
        plugin.getLogger().warning(line);
        appendLog(line);

        int threshold = Math.max(1, plugin.getConfig().getInt("violations.alert-threshold", 3));
        if ((int) Math.floor(before / threshold) < (int) Math.floor(entry.level / threshold)) {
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

    synchronized void reset(UUID playerId) {
        levels.remove(playerId);
    }

    synchronized boolean toggleAlerts(UUID playerId) {
        boolean next = !alertsEnabled(playerId);
        alerts.put(playerId, next);
        return next;
    }

    private boolean alertsEnabled(UUID playerId) {
        return alerts.getOrDefault(playerId, true);
    }

    private void decay(Entry entry, long now) {
        long interval = Math.max(1L, plugin.getConfig().getLong("violations.decay-seconds", 45L)) * 1000L;
        long elapsed = now - entry.lastDecayAt;
        if (elapsed < interval) return;

        long steps = elapsed / interval;
        entry.level = Math.max(0.0, entry.level - steps);
        entry.lastDecayAt += steps * interval;
    }

    private void sendStaffAlert(Player player, String checkId, double vl, String detail) {
        String format = plugin.getConfig().getString(
                "messages.alert",
                "&c{player} &7подозрение: &f{check} &8| &7VL: &c{vl} &8| &7{detail}"
        );
        String message = color(format
                .replace("{player}", player.getName())
                .replace("{check}", checkId)
                .replace("{vl}", String.format(java.util.Locale.US, "%.1f", vl))
                .replace("{detail}", detail));
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.hasPermission("anticheat.alert") && alertsEnabled(staff.getUniqueId())) {
                staff.sendMessage(message);
            }
        }
    }

    private void appendLog(String line) {
        try {
            Files.writeString(logFile, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException exception) {
            plugin.getLogger().warning("Could not write violations.log: " + exception.getMessage());
        }
    }

    static String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    private static final class Entry {
        private double level;
        private long lastDecayAt;
        private long lastMessageAt;

        private Entry(long now) {
            this.lastDecayAt = now;
        }
    }
}