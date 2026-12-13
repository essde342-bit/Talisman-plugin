package ru.essde.anticheat;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageAbortEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class CombatCheck extends Check implements Listener {
    private static final int HISTORY = 20;
    private final MovementCheck movement;
    private final Map<UUID, SwingState> swings = new HashMap<>();
    private final Map<UUID, Deque<Snapshot>> history = new HashMap<>();
    private final Set<UUID> digging = new HashSet<>();

    CombatCheck(AntiCheatPlugin plugin, ViolationManager violations, MovementCheck movement) {
        super(plugin, violations);
        this.movement = movement;
    }

    void reload() { swings.clear(); history.clear(); digging.clear(); }

    /** Запоминает хитбоксы игроков, чтобы учитывать задержку атакующего. */
    void tick() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            Deque<Snapshot> deque = history.computeIfAbsent(player.getUniqueId(), ignored -> new ArrayDeque<>());
            deque.addFirst(new Snapshot(player.getWorld(), player.getBoundingBox()));
            if (deque.size() > HISTORY) deque.removeLast();
        }
    }

    // Событие приходит только на настоящий удар клиента: не на размашистый удар,
    // шипы или урон, который наносят другие плагины (например, оружие).
    @EventHandler(priority = EventPriority.MONITOR)
    public void onAttack(PrePlayerAttackEntityEvent event) {
        Player attacker = event.getPlayer();
        digging.remove(attacker.getUniqueId());
        if (attacker.getInventory().getItemInMainHand().getType() == Material.MACE) movement.grace(attacker, 60);
        if (!(event.getAttacked() instanceof LivingEntity target) || isBypassed(attacker)) return;
        if (!plugin.getConfig().getBoolean("checks.combat.reach.enabled", true) || attacker.getWorld() != target.getWorld()) return;

        int ping = Math.max(0, attacker.getPing());
        Vector eye = attacker.getEyeLocation().toVector();
        double distance = distanceToBox(eye, target.getBoundingBox());
        Deque<Snapshot> past = history.get(target.getUniqueId());
        if (past != null) {
            int lookback = Math.min(HISTORY, ping / 50 + 3);
            for (Snapshot snapshot : past) {
                if (lookback-- <= 0) break;
                if (snapshot.world() == attacker.getWorld()) distance = Math.min(distance, distanceToBox(eye, snapshot.box()));
            }
        }

        double max = plugin.getConfig().getDouble("checks.combat.reach.max-distance", 3.45);
        AttributeInstance range = attacker.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        if (range != null) max += Math.max(0.0, range.getValue() - 3.0);
        max += Math.min(0.3, ping / 1000.0);
        if (distance > max)
            flag(attacker, "COMBAT_REACH", String.format(Locale.US, "distance=%.2f limit=%.2f ping=%dms", distance, max, ping));
    }

    @EventHandler
    public void onAnimation(PlayerAnimationEvent event) {
        Player player = event.getPlayer();
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING || isBypassed(player)
                || digging.contains(player.getUniqueId())
                || !plugin.getConfig().getBoolean("checks.combat.cps.enabled", true)) return;
        long now = System.currentTimeMillis();
        SwingState state = swings.computeIfAbsent(player.getUniqueId(), ignored -> new SwingState());
        state.times.addLast(now);
        // среднее за 2 секунды: пачка пакетов после лага не даёт ложный флаг
        while (!state.times.isEmpty() && now - state.times.peekFirst() > 2000L) state.times.removeFirst();
        int maxCps = Math.max(10, plugin.getConfig().getInt("checks.combat.cps.max-cps", 26));
        if (state.times.size() > maxCps * 2 && now - state.lastFlagAt >= 2000L) {
            state.lastFlagAt = now;
            flag(player, "COMBAT_CPS", "swings-per-second=" + state.times.size() / 2 + " limit=" + maxCps);
        }
    }

    // копание тоже машет рукой, его в CPS не считаем
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDigStart(BlockDamageEvent event) { digging.add(event.getPlayer().getUniqueId()); }
    @EventHandler public void onDigAbort(BlockDamageAbortEvent event) { digging.remove(event.getPlayer().getUniqueId()); }
    @EventHandler public void onDigEnd(BlockBreakEvent event) { digging.remove(event.getPlayer().getUniqueId()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) { history.remove(event.getPlayer().getUniqueId()); }

    @EventHandler public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        swings.remove(id); history.remove(id); digging.remove(id);
    }

    private double distanceToBox(Vector point, BoundingBox box) {
        double x = clamp(point.getX(), box.getMinX(), box.getMaxX());
        double y = clamp(point.getY(), box.getMinY(), box.getMaxY());
        double z = clamp(point.getZ(), box.getMinZ(), box.getMaxZ());
        return point.distance(new Vector(x, y, z));
    }
    private double clamp(double value, double min, double max) { return Math.max(min, Math.min(max, value)); }

    private record Snapshot(World world, BoundingBox box) {}

    private static final class SwingState {
        private final Deque<Long> times = new ArrayDeque<>();
        private long lastFlagAt;
    }
}