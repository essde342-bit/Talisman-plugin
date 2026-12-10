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

import java.time.DateTimeException;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class DimensionsPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {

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
        if (!getConfig().getBoolean(base + ".schedule.enabled", false)) {
            return getConfig().getBoolean(base + ".open", false);
        }

        LocalTime from = readTime(base + ".schedule.open-from", "18:00");
        LocalTime until = readTime(base + ".schedule.open-until", "22:00");
        if (from.equals(until)) {
            return false;
        }

        ZoneId zone;
        try {
            zone = ZoneId.of(getConfig().getString("settings.timezone", "Europe/Berlin"));
        } catch (DateTimeException exception) {
            zone = ZoneId.systemDefault();
            getLogger().warning("Invalid settings.timezone. Using server timezone: " + zone);
        }

        LocalTime now = ZonedDateTime.now(zone).toLocalTime();
        if (from.isBefore(until)) {
            return !now.isBefore(from) && now.isBefore(until);
        }
        return !now.isBefore(from) || now.isBefore(until);
    }

    private LocalTime readTime(String path, String fallback) {
        String value = getConfig().getString(path, fallback);
        try {
            return LocalTime.parse(value);
        } catch (DateTimeParseException exception) {
            getLogger().warning("Invalid time at " + path + ": " + value + ". Using " + fallback + ".");
            return LocalTime.parse(fallback);
        }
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
            sendDimensionStatus(sender, dimension);
            return true;
        }

        String action = args[1].toLowerCase(Locale.ROOT);
        String base = dimension.configPath;

        switch (action) {
            case "open", "открыть" -> {
                getConfig().set(base + ".schedule.enabled", false);
                getConfig().set(base + ".open", true);
                saveConfig();
                refreshAll(true);
                sender.sendMessage("§a" + dimension.displayName + " открыт вручную.");
            }
            case "close", "закрыть" -> {
                getConfig().set(base + ".schedule.enabled", false);
                getConfig().set(base + ".open", false);
                saveConfig();
                refreshAll(true);
                sender.sendMessage("§c" + dimension.displayName + " закрыт до следующего ручного открытия.");
            }
            case "schedule", "расписание" -> {
                if (args.length >= 3 && (args[2].equalsIgnoreCase("set")
                        || args[2].equalsIgnoreCase("установить"))) {
                    if (args.length != 5) {
                        sender.sendMessage("§eИспользование: /dim " + dimension.commandName
                                + " schedule set <ЧЧ:ММ> <ЧЧ:ММ>");
                        return true;
                    }
                    try {
                        LocalTime from = LocalTime.parse(args[3]);
                        LocalTime until = LocalTime.parse(args[4]);
                        if (from.equals(until)) {
                            sender.sendMessage("§cВремя открытия и закрытия не должно совпадать.");
                            return true;
                        }
                        getConfig().set(base + ".schedule.open-from", from.toString().length() == 5
                                ? from.toString() : String.format("%02d:%02d", from.getHour(), from.getMinute()));
                        getConfig().set(base + ".schedule.open-until", until.toString().length() == 5
                                ? until.toString() : String.format("%02d:%02d", until.getHour(), until.getMinute()));
                        getConfig().set(base + ".schedule.enabled", true);
                        saveConfig();
                        refreshAll(true);
                        sender.sendMessage("§aРасписание для " + dimension.displayName + " обновлено: §e"
                                + getConfig().getString(base + ".schedule.open-from") + "–"
                                + getConfig().getString(base + ".schedule.open-until"));
                    } catch (DateTimeParseException exception) {
                        sender.sendMessage("§cНеверный формат времени. Используй ЧЧ:ММ, например 18:00.");
                    }
                    return true;
                }

                if (args.length < 3 || (!args[2].equalsIgnoreCase("on")
                        && !args[2].equalsIgnoreCase("off")
                        && !args[2].equalsIgnoreCase("вкл")
                        && !args[2].equalsIgnoreCase("выкл"))) {
                    sender.sendMessage("§eИспользование: /dim " + dimension.commandName
                            + " schedule <set <ЧЧ:ММ> <ЧЧ:ММ>|on|off>");
                    return true;
                }

                boolean enable = args[2].equalsIgnoreCase("on") || args[2].equalsIgnoreCase("вкл");
                if (!enable) {
                    getConfig().set(base + ".open", isOpen(dimension));
                }
                getConfig().set(base + ".schedule.enabled", enable);
                saveConfig();
                refreshAll(true);

                if (enable) {
                    String from = getConfig().getString(base + ".schedule.open-from", "18:00");
                    String until = getConfig().getString(base + ".schedule.open-until", "22:00");
                    sender.sendMessage("§aРасписание для " + dimension.displayName
                            + " включено: §e" + from + "–" + until);
                } else {
                    sender.sendMessage("§eРасписание для " + dimension.displayName
                            + " выключено. Текущее состояние сохранено.");
                }
            }
            default -> sendUsage(sender);
        }
        return true;
    }

    private void sendStatus(CommandSender sender) {
        sender.sendMessage(color(getConfig().getString("messages.status-title", "&6&lСтатус измерений:")));
        for (Dimension dimension : Dimension.values()) {
            sendDimensionStatus(sender, dimension);
        }
    }

    private void sendDimensionStatus(CommandSender sender, Dimension dimension) {
        String base = dimension.configPath;
        boolean scheduled = getConfig().getBoolean(base + ".schedule.enabled", false);
        String status = isOpen(dimension) ? "§aОТКРЫТ" : "§cЗАКРЫТ";
        if (scheduled) {
            String from = getConfig().getString(base + ".schedule.open-from", "18:00");
            String until = getConfig().getString(base + ".schedule.open-until", "22:00");
            sender.sendMessage("§e" + dimension.displayName + "§7: " + status
                    + " §8(расписание " + from + "–" + until + ")");
        } else {
            sender.sendMessage("§e" + dimension.displayName + "§7: " + status + " §8(ручной режим)");
        }
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage("§eКоманды Dimensions:");
        sender.sendMessage("§7/dimensions status");
        sender.sendMessage("§7/dimensions <end|nether> <open|close>");
        sender.sendMessage("§7/dimensions <end|nether> schedule set <ЧЧ:ММ> <ЧЧ:ММ>");
        sender.sendMessage("§7/dimensions <end|nether> schedule <on|off>");
        sender.sendMessage("§7/dimensions reload");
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
            return filter(List.of("open", "close", "schedule"), args[1]);
        }
        if (args.length == 3 && parseDimension(args[0]) != null
                && (args[1].equalsIgnoreCase("schedule") || args[1].equalsIgnoreCase("расписание"))) {
            return filter(List.of("set", "on", "off"), args[2]);
        }
        if (args.length == 4 && parseDimension(args[0]) != null
                && (args[1].equalsIgnoreCase("schedule") || args[1].equalsIgnoreCase("расписание"))
                && args[2].equalsIgnoreCase("set")) {
            return List.of("18:00", "20:00", "22:00");
        }
        if (args.length == 5 && parseDimension(args[0]) != null
                && (args[1].equalsIgnoreCase("schedule") || args[1].equalsIgnoreCase("расписание"))
                && args[2].equalsIgnoreCase("set")) {
            return List.of("22:00", "23:00", "00:00");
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
