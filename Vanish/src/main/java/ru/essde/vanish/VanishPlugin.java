package ru.essde.vanish;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class VanishPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private final Set<UUID> vanishedPlayers = ConcurrentHashMap.newKeySet();

    @Override
    public void onEnable() {
        if (getCommand("vanish") == null) {
            getLogger().severe("Command 'vanish' is missing from plugin.yml.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        getCommand("vanish").setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("Vanish enabled.");
    }

    @Override
    public void onDisable() {
        // Restore visibility cleanly if the plugin is reloaded or disabled.
        for (UUID uuid : new HashSet<>(vanishedPlayers)) {
            Player vanished = Bukkit.getPlayer(uuid);
            if (vanished != null) {
                for (Player viewer : Bukkit.getOnlinePlayers()) {
                    if (!viewer.equals(vanished)) {
                        viewer.showPlayer(this, vanished);
                    }
                }
            }
        }
        vanishedPlayers.clear();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Эту команду может использовать только игрок.");
            return true;
        }

        if (!player.hasPermission("vanish.use")) {
            player.sendMessage(Component.text("У тебя нет прав на использование vanish.", NamedTextColor.RED));
            return true;
        }

        if (!vanishedPlayers.contains(player.getUniqueId())) {
            enableVanish(player);
        } else {
            disableVanish(player);
        }
        return true;
    }

    private void enableVanish(Player player) {
        UUID uuid = player.getUniqueId();
        vanishedPlayers.add(uuid);

        // Hide the entity and remove it from the tab list for ordinary players.
        // Staff with vanish.see continue to see the player normally.
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer.equals(player)) {
                continue;
            }

            if (viewer.hasPermission("vanish.see")) {
                viewer.showPlayer(this, player);
            } else {
                viewer.hidePlayer(this, player);
                viewer.sendMessage(Component.text(
                        player.getName() + " покинул игру",
                        NamedTextColor.YELLOW
                ));
            }
        }

        player.sendMessage(Component.text("Режим скрытности включён.", NamedTextColor.GREEN));
    }

    private void disableVanish(Player player) {
        vanishedPlayers.remove(player.getUniqueId());

        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer.equals(player)) {
                continue;
            }

            viewer.showPlayer(this, player);
            if (!viewer.hasPermission("vanish.see")) {
                viewer.sendMessage(Component.text(
                        player.getName() + " присоединился к игре",
                        NamedTextColor.YELLOW
                ));
            }
        }

        player.sendMessage(Component.text("Режим скрытности выключен.", NamedTextColor.GREEN));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player joining = event.getPlayer();

        // Apply vanish to every player who joins after a staff member vanished.
        for (UUID uuid : vanishedPlayers) {
            Player vanished = Bukkit.getPlayer(uuid);
            if (vanished == null || vanished.equals(joining)) {
                continue;
            }

            if (joining.hasPermission("vanish.see")) {
                joining.showPlayer(this, vanished);
            } else {
                joining.hidePlayer(this, vanished);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        if (vanishedPlayers.remove(uuid)) {
            // The fake quit message was already sent when vanish was enabled.
            event.quitMessage(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerDeath(PlayerDeathEvent event) {
        if (vanishedPlayers.contains(event.getEntity().getUniqueId())) {
            event.deathMessage(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVanishedPlayerChat(AsyncPlayerChatEvent event) {
        if (!vanishedPlayers.contains(event.getPlayer().getUniqueId())) {
            return;
        }

        // Do not leak the hidden staff member through public chat.
        event.getRecipients().removeIf(viewer -> !viewer.hasPermission("vanish.see"));
    }
}
