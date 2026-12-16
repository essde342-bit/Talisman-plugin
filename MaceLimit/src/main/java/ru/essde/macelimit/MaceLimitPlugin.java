package ru.essde.macelimit;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class MaceLimitPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {

    private static final int MAX_CONFIGURED_LIMIT = 10_000;

    private NamespacedKey registrationKey;
    private File dataFile;
    private YamlConfiguration data;
    private int limit;
    private int craftedCount;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        registrationKey = new NamespacedKey(this, "registered_mace");
        loadData();
        readLimit();

        getServer().getPluginManager().registerEvents(this, this);

        PluginCommand command = getCommand("macelimit");
        if (command != null) {
            command.setExecutor(this);
            command.setTabCompleter(this);
        }

        getLogger().info("MaceLimit enabled: " + craftedCount + "/" + limit + " maces crafted.");
    }

    private void readLimit() {
        limit = Math.max(0, Math.min(MAX_CONFIGURED_LIMIT, getConfig().getInt("limit", 5)));
    }

    private void loadData() {
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            getLogger().severe("Could not create plugin data folder.");
        }

        dataFile = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        // The plugin is being installed after five maces were already crafted.
        // Seed the persistent counter on first launch so no sixth mace can be made.
        int initialCount = Math.max(0, getConfig().getInt("initial-crafted-count", 5));
        craftedCount = Math.max(0, data.getInt("crafted-count", initialCount));
        if (!data.contains("crafted-count")) {
            saveData();
        }
    }

    private boolean saveData() {
        data.set("crafted-count", craftedCount);
        try {
            data.save(dataFile);
            return true;
        } catch (IOException exception) {
            getLogger().severe("Could not save mace counter: " + exception.getMessage());
            return false;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMaceCraft(CraftItemEvent event) {
        ItemStack result = event.getCurrentItem();
        if (result == null || result.getType() != Material.MACE) {
            return;
        }

        if (!(event.getWhoClicked() instanceof Player crafter)) {
            event.setCancelled(true);
            return;
        }

        if (craftedCount >= limit) {
            event.setCancelled(true);
            sendMessage(crafter, "messages.limit-reached");
            return;
        }

        // Shift-crafting can repeat the recipe inside one inventory action.
        // Requiring a normal click guarantees one counter increment per crafted mace.
        if (event.isShiftClick()) {
            event.setCancelled(true);
            sendMessage(crafter, "messages.shift-click");
            return;
        }

        ItemStack registeredMace = result.clone();
        ItemMeta meta = registeredMace.getItemMeta();
        if (meta != null) {
            meta.getPersistentDataContainer().set(
                    registrationKey,
                    PersistentDataType.STRING,
                    UUID.randomUUID().toString()
            );
            registeredMace.setItemMeta(meta);
        }

        int previousCount = craftedCount;
        craftedCount++;

        // Persist before allowing the result to be taken. If storage fails,
        // cancel the craft rather than allowing a mace without a saved count.
        if (!saveData()) {
            craftedCount = previousCount;
            event.setCancelled(true);
            sendMessage(crafter, "messages.save-error");
            return;
        }

        event.setCurrentItem(registeredMace);
        sendMessage(crafter, "messages.crafted");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("status")) {
            sendMessage(sender, "messages.status");
            return true;
        }

        if (!sender.hasPermission("macelimit.admin")) {
            sendMessage(sender, "messages.no-permission");
            return true;
        }

        if (args[0].equalsIgnoreCase("set")) {
            if (args.length != 2) {
                sendMessage(sender, "messages.usage");
                return true;
            }

            try {
                int newLimit = Integer.parseInt(args[1]);
                if (newLimit < 0 || newLimit > MAX_CONFIGURED_LIMIT) {
                    sendMessage(sender, "messages.invalid-number");
                    return true;
                }

                limit = newLimit;
                getConfig().set("limit", newLimit);
                saveConfig();
                sendMessage(sender, "messages.updated");
            } catch (NumberFormatException exception) {
                sendMessage(sender, "messages.invalid-number");
            }
            return true;
        }

        if (args[0].equalsIgnoreCase("setcount")) {
            if (args.length != 2) {
                sendMessage(sender, "messages.usage");
                return true;
            }

            try {
                int newCount = Integer.parseInt(args[1]);
                if (newCount < 0 || newCount > MAX_CONFIGURED_LIMIT) {
                    sendMessage(sender, "messages.invalid-number");
                    return true;
                }

                int previousCount = craftedCount;
                craftedCount = newCount;
                if (!saveData()) {
                    craftedCount = previousCount;
                    sendMessage(sender, "messages.save-error");
                    return true;
                }

                sendMessage(sender, "messages.count-updated");
            } catch (NumberFormatException exception) {
                sendMessage(sender, "messages.invalid-number");
            }
            return true;
        }

        if (args[0].equalsIgnoreCase("reload")) {
            reloadConfig();
            readLimit();
            sendMessage(sender, "messages.reloaded");
            return true;
        }

        sendMessage(sender, "messages.usage");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> suggestions = new ArrayList<>();
        if (args.length == 1) {
            suggestions.add("status");
            if (sender.hasPermission("macelimit.admin")) {
                suggestions.add("set");
                suggestions.add("setcount");
                suggestions.add("reload");
            }
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("set")
                || args[0].equalsIgnoreCase("setcount"))
                && sender.hasPermission("macelimit.admin")) {
            suggestions.add("5");
            suggestions.add("10");
            suggestions.add("20");
        }
        return suggestions;
    }

    private void sendMessage(CommandSender recipient, String path) {
        String message = getConfig().getString(path, "");
        message = message
                .replace("%count%", String.valueOf(craftedCount))
                .replace("%limit%", String.valueOf(limit));
        recipient.sendMessage(ChatColor.translateAlternateColorCodes('&', message));
    }
}