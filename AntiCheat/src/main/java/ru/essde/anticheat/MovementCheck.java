package ru.essde.anticheat;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class MovementCheck extends Check implements Listener {
    private final Map<UUID, MovementState> states = new HashMap<>();

    MovementCheck(AntiCheatPlugin plugin, ViolationManager violations) {
        super(plugin, violations);
    }

    void tick() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            sample(player);
        }
    }

    void reload() {
        states.clear();
    }

    void clear() {
        states.clear();
    }

    private void sample(Player player) {
        Location current = player.getLocation();
        MovementState state = states.computeIfAbsent(player.getUniqueId(), ignored -> new MovementState());

        if (state.lastLocation == null || !state.lastLocation.getWorld().equals(current.getWorld())) {
            state.lastLocation = current.clone();
            state.lastGround = player.isOnGround();
            state.hoverTicks = 0;
            return;
        }

        if (isBypassed(player) || movementEnvironmentExempt(player)) {
            resetSample(state, current, player);
            return;
        }

        Location previous = state.lastLocation;
        double dx = current.getX() - previous.getX();
        double dz = current.getZ() - previous.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        double dy = current.getY() - previous.getY();

        if (plugin.getConfig().getBoolean("checks.movement.speed.enabled", true)
                && state.lastGround && player.isOnGround()
                && player.getVelocity().length() < 0.55
                && !isSlipperyOrSpecialSurface(player)) {
            checkSpeed(player, state, horizontal);
        } else {
            state.speedBuffer = Math.max(0.0, state.speedBuffer - 0.15);
        }

        if (plugin.getConfig().getBoolean("checks.movement.fly.enabled", true)) {
            checkHover(player, state, horizontal, dy);
        }

        state.lastLocation = current.clone();
        state.lastGround = player.isOnGround();
    }

    private void checkSpeed(Player player, MovementState state, double horizontal) {
        double max = plugin.getConfig().getDouble(
                "checks.movement.speed.max-ground-speed-per-tick", 0.36);
        if (player.isSprinting()) max += 0.015;

        var speed = player.getPotionEffect(PotionEffectType.SPEED);
        if (speed != null) max *= 1.0 + (0.20 * (speed.getAmplifier() + 1));

        if (horizontal > max) {
            state.speedBuffer += Math.min(1.5, (horizontal - max) * 12.0) + 0.2;
            double required = plugin.getConfig().getDouble("checks.movement.speed.buffer-to-flag", 3.0);
            if (state.speedBuffer >= required) {
                flag(player, "MOVEMENT_SPEED",
                        String.format(java.util.Locale.US, "horizontal=%.3f limit=%.3f", horizontal, max));
                state.speedBuffer = required * 0.45;
            }
        } else {
            state.speedBuffer = Math.max(0.0, state.speedBuffer - 0.35);
        }
    }

    private void checkHover(Player player, MovementState state, double horizontal, double dy) {
        Vector velocity = player.getVelocity();
        boolean stableAir = !player.isOnGround()
                && Math.abs(dy) < 0.003
                && Math.abs(velocity.getY()) < 0.02
                && horizontal < 0.25;

        state.hoverTicks = stableAir ? state.hoverTicks + 1 : 0;
        int limit = Math.max(5, plugin.getConfig().getInt("checks.movement.fly.hover-ticks", 12));
        if (state.hoverTicks >= limit) {
            flag(player, "MOVEMENT_FLY", "stable-air-ticks=" + state.hoverTicks);
            state.hoverTicks = limit / 2;
        }
    }

    private boolean movementEnvironmentExempt(Player player) {
        if (player.getAllowFlight() || player.isFlying() || player.isGliding()
                || player.isInsideVehicle() || player.isSwimming()) return true;

        if (player.hasPotionEffect(PotionEffectType.LEVITATION)
                || player.hasPotionEffect(PotionEffectType.SLOW_FALLING)
                || player.hasPotionEffect(PotionEffectType.JUMP_BOOST)) return true;

        Location location = player.getLocation();
        if (location.getBlock().isLiquid() || location.clone().add(0, 1, 0).getBlock().isLiquid()) {
            return true;
        }

        Material feet = location.getBlock().getType();
        String feetName = feet.name();
        return feetName.contains("LADDER") || feetName.contains("VINE")
                || feetName.contains("SCAFFOLDING") || feetName.contains("COBWEB")
                || feetName.contains("POWDER_SNOW");
    }

    private boolean isSlipperyOrSpecialSurface(Player player) {
        Block below = player.getLocation().clone().subtract(0, 0.1, 0).getBlock();
        String name = below.getType().name();
        return name.contains("ICE") || name.contains("SLIME") || name.contains("HONEY")
                || name.contains("SOUL_SAND") || name.contains("SOUL_SOIL")
                || name.contains("BUBBLE_COLUMN");
    }

    private void resetSample(MovementState state, Location current, Player player) {
        state.lastLocation = current.clone();
        state.lastGround = player.isOnGround();
        state.hoverTicks = 0;
        state.speedBuffer = 0.0;
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent event) {
        reset(event.getPlayer());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        reset(event.getPlayer());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        reset(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        states.remove(event.getPlayer().getUniqueId());
    }

    private void reset(Player player) {
        states.remove(player.getUniqueId());
    }

    private static final class MovementState {
        private Location lastLocation;
        private boolean lastGround;
        private int hoverTicks;
        private double speedBuffer;
    }
}