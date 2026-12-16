package ru.essde.chat;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.cacheddata.CachedMetaData;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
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
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ChatPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private static final Pattern PLACEHOLDERS = Pattern.compile("\\{(prefix|name|player|suffix|message)\\}");

    private String adminPermission;
    private String hubWorldName;
    private LuckPerms luckPerms;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        hookLuckPerms();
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

        getLogger().info("Chat 1.1.0 enabled. LuckPerms integration: " + (luckPerms != null ? "active" : "not found; using fallback format"));
        getLogger().info("Local chat radius: " + getConfig().getDouble("chat.local-radius", 150.0) + " blocks.");
    }

    private void loadSettings() {
        adminPermission = getConfig().getString("chat.admin-permission", "chat.adc");
        if (adminPermission == null || adminPermission.isBlank()) adminPermission = "chat.adc";
        hubWorldName = getConfig().getString("chat.hub-world-name", "hub");
        if (hubWorldName == null || hubWorldName.isBlank()) hubWorldName = "hub";
    }

    private void hookLuckPerms() {
        luckPerms = null;
        if (!Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
            getLogger().info("LuckPerms not installed. Chat will use the default format.");
            return;
        }

        RegisteredServiceProvider<LuckPerms> provider =
                Bukkit.getServicesManager().getRegistration(LuckPerms.class);
        if (provider == null) {
            getLogger().warning("LuckPerms is installed, but its API service is unavailable. Using fallback chat format.");
            return;
        }
        luckPerms = provider.getProvider();
        getLogger().info("Connected to LuckPerms API.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        event.setCancelled(true);

        UUID senderId = event.getPlayer().getUniqueId();
        String rawMessage = PLAIN.serialize(event.message()).strip();
        if (rawMessage.isEmpty()) return;

        boolean global = rawMessage.startsWith("!");
        if (global) {
            rawMessage = rawMessage.substring(1).stripLeading();
            if (rawMessage.isEmpty()) return;
        }

        final Component messageComponent = global
                ? Component.text(rawMessage.substring(1).stripLeading())
                : event.message();
        final boolean globalMessage = global;

        // AsyncChatEvent may run off-thread. World, location and recipient access
        // are deliberately performed on the server thread.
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

            Component formatted = format(sender, messageComponent, globalMessage, false);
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

    private Component format(Player player, Component message, boolean global, boolean staff) {
        LuckPermsMeta meta = readLuckPermsMeta(player);

        String templatePath = staff ? "chat.format.staff" : (global ? "chat.format.global" : "chat.format.local");
        String fallback = staff
                ? "&8[&cADC&8] {prefix}{name}{suffix} &8» &f{message}"
                : (global
                    ? "&b[Глобал] {prefix}{name}{suffix} &8» &f{message}"
                    : "{prefix}{name}{suffix} &8» &f{message}");

        String template = getConfig().getString(templatePath, fallback);
        if (template == null || template.isBlank()) template = fallback;

        // A group/player can override the standard chat template with LuckPerms meta.
        if (!staff && meta.customFormat() != null && !meta.customFormat().isBlank()) {
            template = meta.customFormat();
        }

        String prefix = meta.prefix();
        String suffix = meta.suffix();
        if (prefix == null || prefix.isEmpty()) prefix = getConfig().getString("chat.fallback-prefix", "");
        if (suffix == null || suffix.isEmpty()) suffix = getConfig().getString("chat.fallback-suffix", "");

        Map<String, Component> replacements = new HashMap<>();
        replacements.put("prefix", parseMarkup(prefix));
        replacements.put("suffix", parseMarkup(suffix));
        replacements.put("name", styledText(player.getName(),
                meta.nameColor(), getConfig().getString("chat.default-name-color", "&7")));
        replacements.put("player", replacements.get("name"));
        replacements.put("message", styledText(message,
                meta.messageColor(), getConfig().getString("chat.default-message-color", "&f")));

        return renderTemplate(template, replacements);
    }

    private LuckPermsMeta readLuckPermsMeta(Player player) {
        if (luckPerms == null) return LuckPermsMeta.EMPTY;

        try {
            // PlayerAdapter returns cached metadata with the player's active context
            // (for example, world-specific group prefixes).
            CachedMetaData data = luckPerms.getPlayerAdapter(Player.class).getMetaData(player);

            boolean usePrefix = getConfig().getBoolean("chat.luckperms.use-prefix", true);
            boolean useSuffix = getConfig().getBoolean("chat.luckperms.use-suffix", true);
            String formatKey = getConfig().getString("chat.luckperms.format-meta-key", "chat-format");
            String nameColorKey = getConfig().getString("chat.luckperms.name-color-meta-key", "chat-name-color");
            String messageColorKey = getConfig().getString("chat.luckperms.message-color-meta-key", "chat-message-color");

            return new LuckPermsMeta(
                    usePrefix ? data.getPrefix() : null,
                    useSuffix ? data.getSuffix() : null,
                    getMetaValue(data, formatKey),
                    getMetaValue(data, nameColorKey),
                    getMetaValue(data, messageColorKey)
            );
        } catch (RuntimeException exception) {
            getLogger().warning("Could not read LuckPerms chat metadata for " + player.getName() + ": " + exception.getMessage());
            return LuckPermsMeta.EMPTY;
        }
    }

    private String getMetaValue(CachedMetaData data, String key) {
        if (key == null || key.isBlank()) return null;
        return data.getMetaValue(key);
    }

    private Component renderTemplate(String template, Map<String, Component> replacements) {
        Matcher matcher = PLACEHOLDERS.matcher(template);
        Component result = Component.empty();
        int lastEnd = 0;

        while (matcher.find()) {
            if (matcher.start() > lastEnd) {
                result = result.append(parseMarkup(template.substring(lastEnd, matcher.start())));
            }
            Component replacement = replacements.get(matcher.group(1));
            if (replacement != null) {
                result = result.append(replacement);
            } else {
                result = result.append(parseMarkup(matcher.group()));
            }
            lastEnd = matcher.end();
        }

        if (lastEnd < template.length()) {
            result = result.append(parseMarkup(template.substring(lastEnd)));
        }
        return result;
    }

    private Component styledText(String text, String preferredStyle, String defaultStyle) {
        return styledText(Component.text(text), preferredStyle, defaultStyle);
    }

    private Component styledText(Component component, String preferredStyle, String defaultStyle) {
        String styleText = preferredStyle == null || preferredStyle.isBlank() ? defaultStyle : preferredStyle;
        if (styleText == null || styleText.isBlank()) return component;
        // Fill in the configured LuckPerms/default color without replacing existing
        // click events, hover events, or styles carried by the original component.
        Style fallback = parseStyle(styleText);
        return component.style(component.style().merge(fallback, Style.Merge.Strategy.IF_ABSENT_ON_TARGET));
    }

    private Style parseStyle(String styleText) {
        // Appending a visible marker ensures a standalone legacy color code is parsed into a style.
        return LEGACY.deserialize(styleText.replace('§', '&') + "x").style();
    }

    private Component parseMarkup(String text) {
        if (text == null || text.isEmpty()) return Component.empty();
        return LEGACY.deserialize(text.replace('§', '&'));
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

        if (sender instanceof Player player) {
            Component formatted = format(player, Component.text(message), false, true);
            for (Player recipient : new ArrayList<>(Bukkit.getOnlinePlayers())) {
                if (canReceiveAdminChat(recipient)) recipient.sendMessage(formatted);
            }
            getLogger().fine("Admin chat message sent by " + player.getName() + ".");
        } else {
            Component formatted = Component.text("[ADC] CONSOLE » ", NamedTextColor.GOLD)
                    .append(Component.text(message, NamedTextColor.WHITE));
            for (Player recipient : new ArrayList<>(Bukkit.getOnlinePlayers())) {
                if (canReceiveAdminChat(recipient)) recipient.sendMessage(formatted);
            }
            sender.sendMessage(formatted);
        }
        return true;
    }

    private boolean canReceiveAdminChat(Player player) {
        return player.isOp() || player.hasPermission(adminPermission);
    }

    private boolean canBroadcast(Player player) {
        return player.isOp() || player.hasPermission("chat.broadcast");
    }

    private record LuckPermsMeta(String prefix, String suffix, String customFormat,
                                 String nameColor, String messageColor) {
        private static final LuckPermsMeta EMPTY = new LuckPermsMeta(null, null, null, null, null);
    }
}
