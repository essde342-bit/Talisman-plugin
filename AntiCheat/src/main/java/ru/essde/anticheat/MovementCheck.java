package ru.essde.anticheat;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.AbstractWindCharge;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Движение. Опирается только на позиции, которые видит сервер:
 * клиентский флаг onGround читы подделывают, поэтому он не используется.
 */
final class MovementCheck extends Check implements Listener {
    private static final int WINDOW = 10;            // тиков для средней скорости
    private static final int JOIN_GRACE = 40;        // вход, телепорт, смена мира
    private static final double SPIKE_DISTANCE = 1.5; // скачок за один тик

    private final Map<UUID, MovementState> states = new HashMap<>();
    private long currentTick;

    MovementCheck(AntiCheatPlugin plugin, ViolationManager violations) { super(plugin, violations); }

    void tick() {
        currentTick++;
        for (Player player : plugin.getServer().getOnlinePlayers()) sample(player);
    }
    void reload() { states.clear(); }
    void clear() { states.clear(); }

    void grace(Player player, int ticks) {
        MovementState state = state(player);
        state.graceUntil = Math.max(state.graceUntil, currentTick + ticks);
    }

    private MovementState state(Player player) {
        return states.computeIfAbsent(player.getUniqueId(), ignored -> {
            MovementState created = new MovementState();
            created.graceUntil = currentTick + JOIN_GRACE;
            return created;
        });
    }

    private void sample(Player player) {
        Location current = player.getLocation();
        MovementState state = state(player);
        Location previous = state.lastLocation;
        state.lastLocation = current;
        if (previous == null || !previous.getWorld().equals(current.getWorld())) { state.resetBuffers(); return; }

        if (isBypassed(player)) { state.resetBuffers(); return; }
        if (movementEnvironmentExempt(player) || nearBouncyOrSlippery(player)) {
            state.resetBuffers();
            // инерция после воды, элитр, льда и слизи не должна считаться читом
            state.graceUntil = Math.max(state.graceUntil, currentTick + 20);
            return;
        }
        if (currentTick < state.graceUntil) { state.resetBuffers(); return; }

        double dx = current.getX() - previous.getX(), dz = current.getZ() - previous.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz), dy = current.getY() - previous.getY();
        boolean grounded = isSupported(player);

        if (plugin.getConfig().getBoolean("checks.movement.speed.enabled", true))
            checkSpeed(player, state, horizontal, grounded);
        if (plugin.getConfig().getBoolean("checks.movement.fly.enabled", true))
            checkFly(player, state, dy, grounded);
    }

    private void checkSpeed(Player player, MovementState state, double horizontal, boolean grounded) {
        if (horizontal > SPIKE_DISTANCE) {
            // одиночный скачок обычно лаг, серия скачков уже нет
            if (currentTick - state.firstSpikeAt > 40) { state.firstSpikeAt = currentTick; state.spikes = 0; }
            if (++state.spikes >= 5) {
                flag(player, "MOVEMENT_SPEED", String.format(Locale.US, "position-jumps=%d last=%.2f", state.spikes, horizontal));
                state.spikes = 0;
            }
            state.distances.clear(); state.airFlags.clear();
            return;
        }
        state.distances.addLast(horizontal);
        state.airFlags.addLast(!grounded);
        if (state.distances.size() > WINDOW) { state.distances.removeFirst(); state.airFlags.removeFirst(); }
        if (state.distances.size() < WINDOW) return;

        double average = 0.0;
        for (double value : state.distances) average += value;
        average /= WINDOW;

        boolean airborne = state.airFlags.contains(true);
        double max = airborne
                ? plugin.getConfig().getDouble("checks.movement.speed.max-air-speed-per-tick", 0.42)
                : plugin.getConfig().getDouble("checks.movement.speed.max-ground-speed-per-tick", 0.36);
        if (player.isSprinting()) max += 0.015;
        max *= speedFactor(player);
        if (hasLowCeiling(player)) max *= 1.35; // спринт-прыжки под потолком быстрее

        if (average > max) {
            state.speedBuffer += 1.0;
            double required = plugin.getConfig().getDouble("checks.movement.speed.buffer-to-flag", 3.0);
            if (state.speedBuffer >= required) {
                flag(player, "MOVEMENT_SPEED", String.format(Locale.US, "average=%.3f limit=%.3f air=%s", average, max, airborne));
                state.speedBuffer = 0.0;
                state.distances.clear(); state.airFlags.clear();
            }
        } else state.speedBuffer = Math.max(0.0, state.speedBuffer - 0.25);
    }

    /** Учитывает зелья, предметы и плагины, меняющие скорость (талисманы и т.п.). */
    private double speedFactor(Player player) {
        AttributeInstance attribute = player.getAttribute(Attribute.MOVEMENT_SPEED);
        double value = attribute == null ? 0.1 : attribute.getValue();
        if (player.isSprinting()) value /= 1.3;
        return Math.max(1.0, value / 0.1) * Math.max(1.0, player.getWalkSpeed() / 0.2);
    }

    /** После пика прыжка игрок обязан падать. Зависание, планирование и подъём считаются полётом. */
    private void checkFly(Player player, MovementState state, double dy, boolean grounded) {
        if (grounded || player.hasPotionEffect(PotionEffectType.JUMP_BOOST)) {
            state.airTicks = 0; state.hoverTicks = 0;
            return;
        }
        state.airTicks++;
        if (state.airTicks <= 8) return;
        state.hoverTicks = dy > -0.08 ? state.hoverTicks + 1 : Math.max(0, state.hoverTicks - 2);
        int limit = Math.max(5, plugin.getConfig().getInt("checks.movement.fly.hover-ticks", 12));
        int pingTicks = Math.min(10, Math.max(0, player.getPing()) / 50);
        if (state.hoverTicks >= limit + pingTicks) {
            flag(player, "MOVEMENT_FLY", String.format(Locale.US, "air-ticks=%d dy=%.3f", state.airTicks, dy));
            state.hoverTicks = limit / 2;
        }
    }

    /** Есть ли под ногами твёрдый блок, лодка или шалкер. */
    private boolean isSupported(Player player) {
        BoundingBox box = player.getBoundingBox();
        World world = player.getWorld();
        for (int x = floor(box.getMinX() - 0.05); x <= floor(box.getMaxX() + 0.05); x++)
            for (int y = floor(box.getMinY() - 0.6); y <= floor(box.getMinY() + 0.05); y++)
                for (int z = floor(box.getMinZ() - 0.05); z <= floor(box.getMaxZ() + 0.05); z++)
                    if (!world.getBlockAt(x, y, z).isPassable()) return true;
        for (Entity entity : player.getNearbyEntities(0.5, 1.0, 0.5))
            if (entity instanceof Boat || entity instanceof Shulker) return true;
        return false;
    }

    private boolean hasLowCeiling(Player player) {
        BoundingBox box = player.getBoundingBox();
        Location location = player.getLocation();
        return !player.getWorld().getBlockAt(location.getBlockX(), floor(box.getMaxY() + 0.5), location.getBlockZ()).isPassable();
    }

    private boolean movementEnvironmentExempt(Player player) {
        if (player.isDead() || player.getAllowFlight() || player.isFlying() || player.isGliding() || player.isRiptiding()
                || player.isInsideVehicle() || player.isSwimming() || player.isInWater()) return true;
        if (player.hasPotionEffect(PotionEffectType.LEVITATION) || player.hasPotionEffect(PotionEffectType.SLOW_FALLING)) return true;
        Location location = player.getLocation();
        return special(location.getBlock()) || special(location.clone().add(0, 1, 0).getBlock());
    }

    private boolean special(Block block) {
        Material type = block.getType();
        return block.isLiquid() || Tag.CLIMBABLE.isTagged(type)
                || type == Material.COBWEB || type == Material.POWDER_SNOW;
    }

    private boolean nearBouncyOrSlippery(Player player) {
        BoundingBox box = player.getBoundingBox();
        World world = player.getWorld();
        int y = floor(box.getMinY() - 0.1);
        for (int x = floor(box.getMinX()); x <= floor(box.getMaxX()); x++)
            for (int z = floor(box.getMinZ()); z <= floor(box.getMaxZ()); z++) {
                String name = world.getBlockAt(x, y, z).getType().name();
                if (name.endsWith("ICE") || name.endsWith("_BED") || name.startsWith("SLIME") || name.startsWith("HONEY_BLOCK")
                        || name.startsWith("SOUL_S") || name.startsWith("BUBBLE_COLUMN")) return true;
            }
        return false;
    }

    private static int floor(double value) { return (int) Math.floor(value); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent event) {
        grace(event.getPlayer(), Math.min(60, 10 + (int) (event.getVelocity().length() * 20)));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExplosionDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        EntityDamageEvent.DamageCause cause = event.getCause();
        if (cause == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                || cause == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION) grace(player, 40);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWindCharge(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof AbstractWindCharge charge)) return;
        for (Entity entity : charge.getNearbyEntities(5, 5, 5))
            if (entity instanceof Player player) grace(player, 60);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) { reset(event.getPlayer()); }
    @EventHandler public void onWorldChange(PlayerChangedWorldEvent event) { reset(event.getPlayer()); }
    @EventHandler public void onRespawn(PlayerRespawnEvent event) { reset(event.getPlayer()); }
    @EventHandler public void onQuit(PlayerQuitEvent event) { reset(event.getPlayer()); }
    private void reset(Player player) { states.remove(player.getUniqueId()); }

    private static final class MovementState {
        private final Deque<Double> distances = new ArrayDeque<>();
        private final Deque<Boolean> airFlags = new ArrayDeque<>();
        private Location lastLocation;
        private long graceUntil;
        private long firstSpikeAt;
        private int spikes;
        private int airTicks;
        private int hoverTicks;
        private double speedBuffer;

        private void resetBuffers() {
            distances.clear(); airFlags.clear();
            airTicks = 0; hoverTicks = 0; speedBuffer = 0.0;
        }
    }
}