package ru.essde.anticheat;

import org.bukkit.Bukkit;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class CombatCheck extends Check implements Listener {
    private final Map<UUID, SwingState> swings = new HashMap<>();

    CombatCheck(AntiCheatPlugin plugin, ViolationManager violations) {
        super(plugin, violations);
    }

    void reload() {
        swings.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)
                || !(event.getEntity() instanceof LivingEntity target)
                || isBypassed(attacker)) return;

        if (!plugin.getConfig().getBoolean("checks.combat.reach.enabled", true)) return;
        if (attacker.getWorld() != target.getWorld()) return;

        double distance = distanceToBox(attacker.getEyeLocation().toVector(), target.getBoundingBox());
        double max = plugin.getConfig().getDouble("checks.combat.reach.max-distance", 3.45);
        int ping = Math.max(0, attacker.getPing());
        double pingAllowance = Math.min(0.45, ping / 1000.0 * 1.5);

        if (distance > max + pingAllowance) {
            flag(attacker, "COMBAT_REACH",
                    String.format(java.util.Locale.US, "distance=%.2f limit=%.2f ping=%dms",
                            distance, max + pingAllowance, ping));
        }
    }

    @EventHandler
    public void onAnimation(PlayerAnimationEvent event) {
        Player player = event.getPlayer();
        if (isBypassed(player) || !plugin.getConfig().getBoolean("checks.combat.cps.enabled", true)) return;

        long now = System.currentTimeMillis();
        SwingState state = swings.computeIfAbsent(player.getUniqueId(), ignored -> new SwingState());
        state.times.addLast(now);

        while (!state.times.isEmpty() && now - state.times.peekFirst() > 1000L) {
            state.times.removeFirst();
        }

        int maxCps = Math.max(10, plugin.getConfig().getInt("checks.combat.cps.max-cps", 26));
        if (state.times.size() > maxCps && now - state.lastFlagAt >= 2000L) {
            state.lastFlagAt = now;
            flag(player, "COMBAT_CPS", "swings-per-second=" + state.times.size() + " limit=" + maxCps);
        }
    }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        swings.remove(event.getPlayer().getUniqueId());
    }

    private double distanceToBox(Vector point, BoundingBox box) {
        double x = clamp(point.getX(), box.getMinX(), box.getMaxX());
        double y = clamp(point.getY(), box.getMinY(), box.getMaxY());
        double z = clamp(point.getZ(), box.getMinZ(), box.getMaxZ());
        return point.distance(new Vector(x, y, z));
    }

    private double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static final class SwingState {
        private final Deque<Long> times = new ArrayDeque<>();
        private long lastFlagAt;
    }
}