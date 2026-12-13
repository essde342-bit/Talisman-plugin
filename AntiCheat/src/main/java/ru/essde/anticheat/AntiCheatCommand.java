package ru.essde.anticheat;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class AntiCheatCommand implements CommandExecutor, TabCompleter {
    private final AntiCheatPlugin plugin;

    AntiCheatCommand(AntiCheatPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            help(sender);
            return true;
        }

        String sub = args[0].toLowerCase();
        if (sub.equals("alerts")) {
            if (!(sender instanceof Player player) || !sender.hasPermission("anticheat.alert")) {
                sender.sendMessage(color("&cЭта команда доступна игрокам с правом anticheat.alert."));
                return true;
            }
            boolean enabled = plugin.violations().toggleAlerts(player.getUniqueId());
            sender.sendMessage(color("&8[&cAC&8] &7Оповещения: " + (enabled ? "&aвключены" : "&cвыключены")));
            return true;
        }

        if (!sender.hasPermission("anticheat.admin")) {
            sender.sendMessage(color("&cНедостаточно прав."));
            return true;
        }

        switch (sub) {
            case "info" -> {
                if (args.length < 2) {
                    sender.sendMessage(color("&cИспользование: /ac info <игрок>"));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage(color("&cИгрок должен быть онлайн."));
                    return true;
                }
                Map<String, Double> data = plugin.violations().snapshot(target.getUniqueId());
                sender.sendMessage(color("&8[&cAC&8] &7Нарушения игрока &f" + target.getName() + "&7:"));
                if (data.isEmpty()) {
                    sender.sendMessage(color("&7Активных нарушений нет."));
                } else {
                    data.forEach((check, vl) -> sender.sendMessage(color("&8- &f" + check + "&7: &c"
                            + String.format(java.util.Locale.US, "%.1f", vl) + " VL")));
                }
            }
            case "reset" -> {
                if (args.length < 2) {
                    sender.sendMessage(color("&cИспользование: /ac reset <игрок>"));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage(color("&cИгрок должен быть онлайн."));
                    return true;
                }
                plugin.violations().reset(target.getUniqueId());
                sender.sendMessage(color("&aНарушения игрока " + target.getName() + " сброшены."));
            }
            case "checks" -> {
                sender.sendMessage(color("&8[&cAC&8] &7Активные группы проверок:"));
                sender.sendMessage(color("&8- &fMovementCheck &7(MOVEMENT_SPEED, MOVEMENT_FLY)"));
                sender.sendMessage(color("&8- &fCombatCheck &7(COMBAT_REACH, COMBAT_CPS)"));
            }
            case "reload" -> {
                plugin.reloadAntiCheat();
                sender.sendMessage(color("&aКонфигурация AntiCheat перезагружена."));
            }
            default -> help(sender);
        }
        return true;
    }

    private void help(CommandSender sender) {
        sender.sendMessage(color("&8[&cAntiCheat&8] &7Команды:"));
        sender.sendMessage(color("&f/ac alerts &7- включить или выключить оповещения"));
        if (sender.hasPermission("anticheat.admin")) {
            sender.sendMessage(color("&f/ac info <игрок> &7- посмотреть VL"));
            sender.sendMessage(color("&f/ac reset <игрок> &7- сбросить VL"));
            sender.sendMessage(color("&f/ac checks &7- список проверок"));
            sender.sendMessage(color("&f/ac reload &7- перезагрузить конфиг"));
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> options = new ArrayList<>(List.of("alerts", "info", "reset", "checks", "reload"));
            return options.stream().filter(s -> s.startsWith(args[0].toLowerCase())).toList();
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("info") || args[0].equalsIgnoreCase("reset"))) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                    .filter(name -> name.toLowerCase().startsWith(args[1].toLowerCase())).toList();
        }
        return List.of();
    }

    private String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text);
    }
}