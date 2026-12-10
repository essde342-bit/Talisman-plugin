package ru.essde.dimensions;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DimensionsPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {

    private static final Pattern DURATION_PART = Pattern.compile(
            "(\\d+)(сек|с|мин|м|час(?:а|ов)?|ч|seconds?|sec|s|minutes?|min|m|hours?|hr|h)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final long MAX_DURATION_MILLIS = 365L * 24 * 60 * 60 * 1000;

    private final boolean[] openStates = new boolean[Dimension.values().length];

    @Override
    public void onEnable() {
        saveDefaultConfig();

        Objects.requireNonNull(getCommand("dimensions")).setExecutor(this);
        Objects.requireNonNull(getCommand("dimensions")).setTabCompleter(this);
        getServer().getPluginManager().registerEvents(this, this);

        refreshAll(false);
        Bukkit.getScheduler().runTaskTimer(this, () -> refreshAll(true), 20L, 20L);

        getLogger().info("Dimensions enabled. Nether: " + stateName(isOpen(Dimension.NETHER))
                + ", End: " + stateName(isOpen(Dimension.END)));
    }

    private boolean isOpen(Dimension dimension) {
        return openStates[dimension.ordinal()];
    }

    private void refreshAll(boolean announceChanges) {
        for (Dimension dimension : Dimension.values()) {
            boolean previous = openStates[dimension.ordinal()];
            boolean current = calculateOpen(dimension);
            openStates[dimension.ordinal()] = current;

            if (announceChanges && previous != current
                    && getConfig().getBoolean("settings.broadcast-changes", true)) {
                String path = current ? "messages.dimension-opened" : "messages.dimension-closed";
                Bukkit.broadcastMessage(color(getConfig().getString(path,
                                current ? "&a{dimension} открыт." : "&c{dimension} закрыт."))
                        .replace("{dimension}", dimension.displayName));
            }
        }
    }

    private boolean calculateOpen(Dimension dimension) {
        String base = dimension.configPath;
        long reopenAt = getConfig().getLong(base + ".reopen-at", 0L);
        if (reopenAt > 0L) {
            if (System.currentTimeMillis() < reopenAt) {
                return false;
            }

            // The temporary closure expired. Persist the automatically reopened state.
            getConfig().set(base + ".reopen-at", 0L);
            getConfig().set(base + ".open", true);
            saveConfig();
            return true;
        }
        return getConfig().getBoolean(base + ".open", false);
    }

    private long parseDurationMillis(String input) {
        Matcher matcher = DURATION_PART.matcher(input);
        int position = 0;
        long total = 0L;
        try {
            while (matcher.find()) {
                if (matcher.start() != position) {
                    return -1L;
                }
                long amount = Long.parseLong(matcher.group(1));
                if (amount <= 0L) {
                    return -1L;
                }
                String unit = matcher.group(2).toLowerCase(Locale.ROOT);
                long multiplier = switch (unit) {
                    case "с", "сек", "s", "sec", "second", "seconds" -> 1_000L;
                    case "м", "мин", "m", "min", "minute", "minutes" -> 60_000L;
                    case "ч", "час", "часа", "часов", "h", "hr", "hour", "hours" -> 3_600_000L;
                    default -> -1L;
                };
                total = Math.addExact(total, Math.multiplyExact(amount, multiplier));
                position = matcher.end();
            }
        } catch (ArithmeticException | NumberFormatException exception) {
            return -1L;
        }

        if (position != input.length() || position == 0 || total <= 0L
                || total > MAX_DURATION_MILLIS) {
            return -1L;
        }
        return total;
    }

    private String formatRemaining(long millis) {
        long seconds = Math.max(1L, (millis + 999L) / 1_000L);
        long hours = seconds / 3_600L;
        long minutes = (seconds % 3_600L) / 60L;
        long remainingSeconds = seconds % 60L;
        List<String> parts = new ArrayList<>();
        if (hours > 0L) parts.add(hours + "ч");
        if (minutes > 0L) parts.add(minutes + "м");
        if (remainingSeconds > 0L || parts.isEmpty()) parts.add(remainingSeconds + "с");
        return String.join(" ", parts);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerTeleport(PlayerTeleportEvent event) {
        Player player = event.getPlayer();
        if (player.hasPermission("dimensions.bypass")) {
            return;
        }

        if (event.getTo() == null || event.getTo().getWorld() == null) {
            return;
        }

        Dimension target = findDimension(event.getTo().getWorld());
        if (target == null || isOpen(target)) {
            return;
        }

        event.setCancelled(true);
        String message = getConfig().getString("messages.dimension-closed",
                "&c{dimension} сейчас закрыт.");
        player.sendMessage(color(message).replace("{dimension}", target.displayName));
    }

    private Dimension findDimension(World world) {
        String worldName = world.getName();
        for (Dimension dimension : Dimension.values()) {
            String configuredName = getConfig().getString(dimension.configPath + ".world",
                    dimension.defaultWorld);
            if (configuredName != null && configuredName.equalsIgnoreCase(worldName)) {
                return dimension;
            }
        }
        return null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("status")) {
            sendStatus(sender);
            return true;
        }

        if (!sender.hasPermission("dimensions.admin")) {
            sender.sendMessage("§cУ тебя нет прав. Требуется dimensions.admin.");
            return true;
        }

        if (args[0].equalsIgnoreCase("reload")) {
            reloadConfig();
            refreshAll(true);
            sender.sendMessage("§aКонфигурация Dimensions перезагружена.");
            return true;
        }

        Dimension dimension = parseDimension(args[0]);
        if (dimension == null) {
            sendUsage(sender);
            return true;
        }

        if (args.length < 2) {
            refreshAll(false);
            sendDimensionStatus(sender, dimension);
            return true;
        }

        String action = args[1].toLowerCase(Locale.ROOT);
        String base = dimension.configPath;

        switch (action) {
            case "open", "открыть" -> {
                getConfig().set(base + ".reopen-at", 0L);
                getConfig().set(base + ".open", true);
                saveConfig();
                refreshAll(true);
                sender.sendMessage("§a" + dimension.displayName + " открыт вручную.");
            }
            case "close", "закрыть" -> {
                long duration = -1L;
                if (args.length >= 3) {
                    if (args.length != 3) {
                        sender.sendMessage("§eИспользование: /dim " + dimension.commandName
                                + " close <время>, например 30s, 15m, 2h, 30сек или 1ч30м.");
                        return true;
                    }
                    duration = parseDurationMillis(args[2]);
                    if (duration <= 0L) {
                        sender.sendMessage("§cНеверное время. Примеры: 30s, 15m, 2h, 30сек, 15мин, 2ч, 1h30m. Максимум — 365 дней.");
                        return true;
                    }
                }

                getConfig().set(base + ".open", false);
                if (duration > 0L) {
                    long reopenAt = System.currentTimeMillis() + duration;
                    getConfig().set(base + ".reopen-at", reopenAt);
                    saveConfig();
                    refreshAll(true);
                    sender.sendMessage("§c" + dimension.displayName + " закрыт на §e"
                            + formatRemaining(duration) + "§c. Он откроется автоматически.");
                } else {
                    getConfig().set(base + ".reopen-at", 0L);
                    saveConfig();
                    refreshAll(true);
                    sender.sendMessage("§c" + dimension.displayName
                            + " закрыт бессрочно. Открыть можно командой /dim "
                            + dimension.commandName + " open.");
                }
            }
            default -> sendUsage(sender);
        }
        return true;
    }

    private void sendStatus(CommandSender sender) {
        refreshAll(false);
        sender.sendMessage(color(getConfig().getString("messages.status-title", "&6&lСтатус измерений:")));
        for (Dimension dimension : Dimension.values()) {
            sendDimensionStatus(sender, dimension);
        }
    }

    private void sendDimensionStatus(CommandSender sender, Dimension dimension) {
        String base = dimension.configPath;
        long reopenAt = getConfig().getLong(base + ".reopen-at", 0L);
        String status = isOpen(dimension) ? "§aОТКРЫТ" : "§cЗАКРЫТ";
        if (!isOpen(dimension) && reopenAt > 0L) {
            sender.sendMessage("§e" + dimension.displayName + "§7: " + status
                    + " §8(откроется через " + formatRemaining(reopenAt - System.currentTimeMillis()) + ")");
        } else {
            sender.sendMessage("§e" + dimension.displayName + "§7: " + status
                    + " §8(" + (isOpen(dimension) ? "открыт вручную" : "закрыт до ручного открытия") + ")");
        }
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage("§eКоманды Dimensions:");
        sender.sendMessage("§7/dim status");
        sender.sendMessage("§7/dim <end|nether> open");
        sender.sendMessage("§7/dim <end|nether> close [время]");
        sender.sendMessage("§8Время: 30s, 15m, 2h, 30сек, 15мин, 2ч");
        sender.sendMessage("§7/dim reload");
    }

    private Dimension parseDimension(String input) {
        String value = input.toLowerCase(Locale.ROOT);
        return switch (value) {
            case "nether", "ад", "незер", "hell" -> Dimension.NETHER;
            case "end", "энд", "ender" -> Dimension.END;
            default -> null;
        };
    }

    private String stateName(boolean open) {
        return open ? "open" : "closed";
    }

    private String color(String message) {
        return ChatColor.translateAlternateColorCodes('&', message == null ? "" : message);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("dimensions.admin")) {
            return Collections.emptyList();
        }

        if (args.length == 1) {
            return filter(List.of("status", "end", "nether", "reload"), args[0]);
        }
        if (args.length == 2 && parseDimension(args[0]) != null) {
            return filter(List.of("open", "close"), args[1]);
        }
        if (args.length == 3 && parseDimension(args[0]) != null
                && (args[1].equalsIgnoreCase("close") || args[1].equalsIgnoreCase("закрыть"))) {
            return filter(List.of("30s", "5m", "15m", "1h", "2h", "1h30m"), args[2]);
        }
        return Collections.emptyList();
    }

    private List<String> filter(List<String> values, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        for (String value : values) {
            if (value.startsWith(lower)) {
                result.add(value);
            }
        }
        return result;
    }

    private enum Dimension {
        NETHER("nether", "Ад", "world_nether", "nether"),
        END("end", "Энд", "world_the_end", "end");

        private final String commandName;
        private final String displayName;
        private final String defaultWorld;
        private final String configPath;

        Dimension(String commandName, String displayName, String defaultWorld, String configPath) {
            this.commandName = commandName;
            this.displayName = displayName;
            this.defaultWorld = defaultWorld;
            this.configPath = "dimensions." + configPath;
        }
    }
}
