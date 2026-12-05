package ru.essde.killmode;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class KillModePlugin extends JavaPlugin implements Listener {
    private final Set<UUID> enabled = new HashSet<>();
    private final Map<UUID, Long> lastJump = new HashMap<>();
    private final Map<UUID, Long> lastSwing = new HashMap<>();
    private final Map<UUID, Long> lastHit = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("KillMode enabled.");
    }

    @Override
    public void onDisable() {
        enabled.clear();
        lastJump.clear();
        lastSwing.clear();
        lastHit.clear();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Эта команда доступна только игроку.");
            return true;
        }
        if (!player.isOp() && !player.hasPermission("killmode.use")) {
            player.sendMessage(ChatColor.RED + "Недостаточно прав.");
            return true;
        }

        UUID id = player.getUniqueId();
        if (command.getName().equalsIgnoreCase("killon")) {
            if (enabled.add(id)) {
                player.sendMessage(ChatColor.GREEN + "KillMode включён. Прыжок + ЛКМ для удара по ближайшему игроку.");
            } else {
                player.sendMessage(ChatColor.YELLOW + "KillMode уже включён.");
            }
            return true;
        }
        if (command.getName().equalsIgnoreCase("killoff")) {
            if (enabled.remove(id)) {
                lastJump.remove(id);
                lastSwing.remove(id);
                player.sendMessage(ChatColor.RED + "KillMode выключен.");
            } else {
                player.sendMessage(ChatColor.YELLOW + "KillMode уже выключен.");
            }
            return true;
        }
        return false;
    }

    @EventHandler
    public void onSwing(PlayerAnimationEvent event) {
        Player player = event.getPlayer();
        if (!enabled.contains(player.getUniqueId())) return;
        long now = System.currentTimeMillis();
        lastSwing.put(player.getUniqueId(), now);
        Long jump = lastJump.get(player.getUniqueId());
        if (jump != null && now - jump <= getConfig().getLong("combo-window-ms", 450L)) {
            performHit(player, now);
        }
    }

    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        if (!enabled.contains(id) || event.getTo() == null) return;

        Location from = event.getFrom();
        Location to = event.getTo();
        if (from.getWorld() != to.getWorld()) {
            lastJump.remove(id);
            lastSwing.remove(id);
            return;
        }

        // A rising movement packet while the player is leaving the ground indicates a jump.
        if (to.getY() - from.getY() > 0.05 && player.getVelocity().getY() > 0.10) {
            long now = System.currentTimeMillis();
            lastJump.put(id, now);
            Long swing = lastSwing.get(id);
            if (swing != null && now - swing <= getConfig().getLong("combo-window-ms", 450L)) {
                performHit(player, now);
            }
        }
    }

    private void performHit(Player attacker, long now) {
        UUID id = attacker.getUniqueId();
        // Consume this jump/swing pair so one jump cannot trigger repeated hits.
        lastJump.remove(id);
        lastSwing.remove(id);
        long cooldown = getConfig().getLong("cooldown-ms", 500L);
        Long previous = lastHit.get(id);
        if (previous != null && now - previous < cooldown) return;

        double radius = Math.max(0.5, getConfig().getDouble("radius", 4.0));
        World world = attacker.getWorld();
        Player nearest = null;
        double nearestDistanceSquared = radius * radius;
        Location origin = attacker.getLocation();

        for (Player candidate : world.getPlayers()) {
            if (candidate.equals(attacker) || candidate.isDead() || !candidate.isOnline()) continue;
            double distance = candidate.getLocation().distanceSquared(origin);
            if (distance <= nearestDistanceSquared) {
                nearestDistanceSquared = distance;
                nearest = candidate;
            }
        }

        if (nearest == null) return;
        lastHit.put(id, now);
        double damage = Math.max(0.5, getConfig().getDouble("damage", 4.0));
        nearest.damage(damage, attacker);
        attacker.sendMessage(ChatColor.GRAY + "Удар по " + ChatColor.WHITE + nearest.getName());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        enabled.remove(id);
        lastJump.remove(id);
        lastSwing.remove(id);
        lastHit.remove(id);
    }
}
