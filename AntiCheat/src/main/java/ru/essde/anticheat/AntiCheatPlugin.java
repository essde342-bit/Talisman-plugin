package ru.essde.anticheat;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.Objects;

public final class AntiCheatPlugin extends JavaPlugin {
    private ViolationManager violationManager;
    private MovementCheck movementCheck;
    private CombatCheck combatCheck;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        violationManager = new ViolationManager(this);
        movementCheck = new MovementCheck(this, violationManager);
        combatCheck = new CombatCheck(this, violationManager, movementCheck);
        getServer().getPluginManager().registerEvents(movementCheck, this);
        getServer().getPluginManager().registerEvents(combatCheck, this);
        PluginCommand command = Objects.requireNonNull(getCommand("ac"), "Command ac is missing from plugin.yml");
        AntiCheatCommand executor = new AntiCheatCommand(this);
        command.setExecutor(executor);
        command.setTabCompleter(executor);
        getServer().getScheduler().runTaskTimer(this, movementCheck::tick, 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, combatCheck::tick, 1L, 1L);
        getLogger().info("AntiCheat 2.0.0 enabled. Automatic punishments are disabled.");
    }

    @Override
    public void onDisable() {
        if (movementCheck != null) movementCheck.clear();
        if (violationManager != null) violationManager.close();
    }

    public ViolationManager violations() { return violationManager; }

    public void reloadAntiCheat() {
        reloadConfig();
        if (movementCheck != null) movementCheck.reload();
        if (combatCheck != null) combatCheck.reload();
    }
}