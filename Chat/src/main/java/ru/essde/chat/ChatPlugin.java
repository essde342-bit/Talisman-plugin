package ru.essde.chat;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class ChatPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private String adminPermission;
    private String hubWorldName;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        adminPermission = getConfig().getString("chat.admin-permission", "chat.adc");
        hubWorldName = getConfig().getString("chat.hub-world-name", "hub");
        if (hubWorldName == null || hubWorldName.isBlank()) hubWorldName = "hub";
        Bukkit.getPluginManager().registerEvents(this, this);

        if (getCommand("adc") != null) {
            getCommand("adc").setExecutor(this);
        } else {
            getLogger().severe("Command /adc is missing from plugin.yml");
        }
        if (getCommand("bc") != null) {
            getCommand("bc").setExecutor(this);
        } else {
            getLogger().severe("Command /bc is missing from plugin.yml");
        }
        getLogger().info("Chat enabled. Local radius: " + getConfig().getDouble("chat.local-radius", 150.0) + " blocks.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        event.setCancelled(true);

        UUID senderId = event.getPlayer().getUniqueId();
        String senderName = event.getPlayer().getName();
        String rawMessage = PLAIN.serialize(event.message()).strip();
        if (rawMessage.isEmpty()) return;

        boolean global = rawMessage.startsWith("!");
        if (global) {
            rawMessage = rawMessage.substring(1).stripLeading();
            if (rawMessage.isEmpty()) return;
        }

        final String messageText = rawMessage;
        final boolean globalMessage = global;

        // Entity/world access is deferred to the main thread because AsyncChatEvent
        // is commonly fired asynchronously.
        Bukkit.getScheduler().runTask(this, () -> {
            Player sender = Bukkit.getPlayer(senderId);
            if (sender == null || !sender.isOnline()) return;

            if (sender.getWorld().getName().equalsIgnoreCase(hubWorldName)
                    && !sender.isOp()
                    && !sender.hasPermission("hub.chat")
                    && !sender.hasPermission("hub.admin")) {
                sender.sendMessage(Component.text("В хабе чат доступен только администраторам.", NamedTextColor.RED));
                return;
            }

            Component formatted = format(senderName, messageText, globalMessage);
            if (globalMessage) {
                for (Player recipient : new ArrayList<>(Bukkit.getOnlinePlayers())) {
                    recipient.sendMessage(formatted);
                }
                return;
            }

            World world = sender.getWorld();
            Location origin = sender.getLocation();
            double radius = Math.max(0.0, getConfig().getDouble("chat.local-radius", 150.0));
            double radiusSquared = radius * radius;

            for (Player recipient : new ArrayList<>(Bukkit.getOnlinePlayers())) {
                if (recipient.getWorld().equals(world)
                        && recipient.getLocation().distanceSquared(origin) <= radiusSquared) {
                    recipient.sendMessage(formatted);
                }
            }
        });
    }

    private Component format(String senderName, String message, boolean global) {
        Component prefix = global
                ? Component.text("! ", NamedTextColor.AQUA)
                : Component.empty();

        return prefix
                .append(Component.text(senderName, NamedTextColor.GRAY))
                .append(Component.text(" » ", NamedTextColor.DARK_GRAY))
                .append(Component.text(message, NamedTextColor.WHITE));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("bc")) {
            if (sender instanceof Player player && !canBroadcast(player)) {
                player.sendMessage(Component.text("Нет доступа к объявлениям.", NamedTextColor.RED));
                return true;
            }
            if (args.length == 0) {
                sender.sendMessage(Component.text("Использование: /bc <сообщение>", NamedTextColor.GRAY));
                return true;
            }

            String announcement = String.join(" ", args).strip();
            if (announcement.isEmpty()) {
                sender.sendMessage(Component.text("Объявление не может быть пустым.", NamedTextColor.RED));
                return true;
            }

            Component formatted = Component.text("[Объявление] ", NamedTextColor.GOLD)
                    .append(Component.text(announcement, NamedTextColor.WHITE));
            for (Player recipient : new ArrayList<>(Bukkit.getOnlinePlayers())) {
                recipient.sendMessage(formatted);
            }
            sender.sendMessage(Component.text("Объявление отправлено.", NamedTextColor.GREEN));
            return true;
        }

        if (args.length == 0) {
            sender.sendMessage(Component.text("Использование: /adc <сообщение>", NamedTextColor.GRAY));
            return true;
        }

        if (sender instanceof Player player && !canReceiveAdminChat(player)) {
            player.sendMessage(Component.text("Нет доступа к административному чату.", NamedTextColor.RED));
            return true;
        }

        String message = String.join(" ", args).strip();
        if (message.isEmpty()) {
            sender.sendMessage(Component.text("Сообщение не может быть пустым.", NamedTextColor.RED));
            return true;
        }

        String senderName = sender instanceof Player player ? player.getName() : "CONSOLE";
        Component formatted = Component.text("[ADC] ", NamedTextColor.GOLD)
                .append(Component.text(senderName, NamedTextColor.GRAY))
                .append(Component.text(" » ", NamedTextColor.DARK_GRAY))
                .append(Component.text(message, NamedTextColor.WHITE));

        int delivered = 0;
        for (Player recipient : new ArrayList<>(Bukkit.getOnlinePlayers())) {
            if (canReceiveAdminChat(recipient)) {
                recipient.sendMessage(formatted);
                delivered++;
            }
        }
        if (!(sender instanceof Player player) || !canReceiveAdminChat(player)) {
            sender.sendMessage(formatted);
        }
        getLogger().fine("Admin chat message delivered to " + delivered + " staff member(s).");
        return true;
    }

    private boolean canReceiveAdminChat(Player player) {
        return player.isOp() || player.hasPermission(adminPermission);
    }

    private boolean canBroadcast(Player player) {
        return player.isOp() || player.hasPermission("chat.broadcast");
    }
}
