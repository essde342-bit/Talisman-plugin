package ru.essde.anticheat;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;

abstract class Check {
    protected final AntiCheatPlugin plugin;
    protected final ViolationManager violations;

    protected Check(AntiCheatPlugin plugin, ViolationManager violations) {
        this.plugin = plugin;
        this.violations = violations;
    }

    protected boolean isBypassed(Player player) {
        return !player.isOnline()
                || player.hasPermission("anticheat.bypass")
                || player.getGameMode() == GameMode.CREATIVE
                || player.getGameMode() == GameMode.SPECTATOR;
    }

    protected void flag(Player player, String checkId, String detail) {
        violations.addViolation(player, checkId, detail);
    }
}