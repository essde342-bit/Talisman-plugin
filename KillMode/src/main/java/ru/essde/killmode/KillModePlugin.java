package ru.essde.killmode;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.Particle;
import org.bukkit.Sound;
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
    private final Set<UUID> jumpModeEnabled = new HashSet<>();
    private final Set<UUID> airborne = new HashSet<>();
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
        jumpModeEnabled.clear();
        airborne.clear();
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
        String name = command.getName().toLowerCase();
        if (name.equals("killon")) {
            if (enabled.add(id)) {
                player.sendMessage(ChatColor.GREEN + "KillMode включён. Прыжок + ЛКМ для обычного удара.");
            } else {
                player.sendMessage(ChatColor.YELLOW + "KillMode уже включён.");
            }
            return true;
        }
        if (name.equals("killjump")) {
            if (jumpModeEnabled.add(id)) {
                player.sendMessage(ChatColor.GREEN + "KillJump включён. Каждый прыжок наносит критический удар ближайшему игроку в радиусе 4 блоков.");
            } else {
                jumpModeEnabled.remove(id);
                airborne.remove(id);
                player.sendMessage(ChatColor.YELLOW + "KillJump выключен.");
            }
            return true;
        }
        if (name.equals("killoff")) {
            boolean wasEnabled = enabled.remove(id) | jumpModeEnabled.remove(id);
            lastJump.remove(id);
            lastSwing.remove(id);
            lastHit.remove(id);
            airborne.remove(id);
            player.sendMessage(wasEnabled
                    ? ChatColor.RED + "Все режимы KillMode выключены."
                    : ChatColor.YELLOW + "Режимы KillMode уже выключены.");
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
        if (event.getTo() == null) return;

        Location from = event.getFrom();
        Location to = event.getTo();
        if (from.getWorld() != to.getWorld()) {
            lastJump.remove(id);
            lastSwing.remove(id);
            airborne.remove(id);
            return;
        }

        // Track take-off edges. Holding jump repeats naturally after each landing,
        // while the airborne set prevents multiple hits during the same jump.
        if (jumpModeEnabled.contains(id)) {
            if (player.isOnGround()) {
                airborne.remove(id);
            } else if (player.getVelocity().getY() > 0.10 && airborne.add(id)) {
                performCriticalJumpHit(player);
            }
        }

        if (!enabled.contains(id)) return;
        if (to.getY() - from.getY() > 0.05 && player.getVelocity().getY() > 0.10) {
            long now = System.currentTimeMillis();
            lastJump.put(id, now);
            Long swing = lastSwing.get(id);
            if (swing != null && now - swing <= getConfig().getLong("combo-window-ms", 450L)) {
                performHit(player, now);
            }
        }
    }

    private void performCriticalJumpHit(Player attacker) {
        double radius = 4.0;
        Player nearest = null;
        double nearestDistanceSquared = radius * radius;
        Location origin = attacker.getLocation();
        World world = attacker.getWorld();

        for (Player candidate : world.getPlayers()) {
            if (candidate.equals(attacker) || candidate.isDead() || !candidate.isOnline()) continue;
            double distance = candidate.getLocation().distanceSquared(origin);
            if (distance <= nearestDistanceSquared) {
                nearestDistanceSquared = distance;
                nearest = candidate;
            }
        }
        if (nearest == null) return;

        AttributeInstance attackAttribute = attacker.getAttribute(Attribute.ATTACK_DAMAGE);
        double baseDamage = attackAttribute == null ? 1.0 : attackAttribute.getValue();
        double criticalDamage = Math.max(0.5, baseDamage * 1.5);

        // A jump is the trigger: reset vanilla hurt frames so every new jump can register.
        nearest.setNoDamageTicks(0);
        nearest.damage(criticalDamage, attacker);

        Location effectLocation = nearest.getLocation().add(0.0, 1.0, 0.0);
        world.spawnParticle(Particle.CRIT, effectLocation, 12, 0.35, 0.45, 0.35, 0.15);
        world.playSound(nearest.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.0f);
        attacker.sendMessage(ChatColor.GRAY + "Критический удар по " + ChatColor.WHITE + nearest.getName());
    }

    private void performHit(Player attacker, long now) {
        UUID id = attacker.getUniqueId();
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
        jumpModeEnabled.remove(id);
        airborne.remove(id);
        lastJump.remove(id);
        lastSwing.remove(id);
        lastHit.remove(id);
    }
}
