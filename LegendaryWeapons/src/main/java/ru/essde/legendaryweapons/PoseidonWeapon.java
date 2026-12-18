package ru.essde.legendaryweapons;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Custom Poseidon trident.
 *
 * The Riptide III dash is implemented manually so it works in air as well as in water.
 * The lightning proc is evaluated only for a player hit during that custom dash.
 */
public final class PoseidonWeapon implements Listener {
    private static final String POSEIDON_ID = "poseidon";

    private final JavaPlugin plugin;
    private final NamespacedKey weaponKey;
    private final NamespacedKey itemModelKey;
    private final NamespacedKey attackSpeedKey;

    private final Map<UUID, Long> activeRiptideUntil = new HashMap<>();
    private final Map<UUID, Long> dashCooldownUntil = new HashMap<>();
    private final Set<UUID> secondaryDamageInProgress = new HashSet<>();

    public PoseidonWeapon(JavaPlugin plugin) {
        this.plugin = plugin;
        this.weaponKey = new NamespacedKey(plugin, "legendary_weapon");
        this.itemModelKey = new NamespacedKey("legendaryweapons", "poseidon");
        this.attackSpeedKey = new NamespacedKey(plugin, "poseidon_attack_speed");
    }

    public ItemStack createPoseidon() {
        ItemStack item = new ItemStack(Material.TRIDENT);
        ItemMeta meta = item.getItemMeta();

        meta.displayName(Component.text("Трезубец Посейдона", NamedTextColor.AQUA)
                .decoration(TextDecoration.BOLD, true));
        meta.lore(List.of(
                Component.text("Легендарное оружие", NamedTextColor.GRAY),
                Component.text("Урон: 8", NamedTextColor.WHITE),
                Component.text("Тягун III", NamedTextColor.AQUA),
                Component.text("Тягун III работает на суше и в воде", NamedTextColor.GRAY),
                Component.text("Скорость атаки: как у топора", NamedTextColor.WHITE),
                Component.empty(),
                Component.text("ПКМ (по воздуху или блоку): рывок", NamedTextColor.AQUA),
                Component.text("25% шанс молниеносного взрыва", NamedTextColor.WHITE),
                Component.text("Только при попадании во время Тягуна III", NamedTextColor.GRAY),
                Component.text("Радиус: 15 блоков", NamedTextColor.WHITE)
        ));

        meta.setItemModel(itemModelKey);
        meta.getPersistentDataContainer().set(weaponKey, PersistentDataType.STRING, POSEIDON_ID);
        meta.addEnchant(Enchantment.RIPTIDE, 3, true);

        // Axe-like attack speed: base player speed 4.0 - 3.1 = 0.9 attacks/second.
        meta.removeAttributeModifier(Attribute.ATTACK_SPEED);
        meta.addAttributeModifier(Attribute.ATTACK_SPEED,
                new AttributeModifier(
                        attackSpeedKey,
                        -3.1,
                        AttributeModifier.Operation.ADD_NUMBER,
                        EquipmentSlotGroup.MAINHAND
                )
        );

        item.setItemMeta(meta);
        return item;
    }

    private boolean isPoseidon(ItemStack item) {
        if (item == null || item.getType() != Material.TRIDENT || !item.hasItemMeta()) {
            return false;
        }
        String id = item.getItemMeta().getPersistentDataContainer()
                .get(weaponKey, PersistentDataType.STRING);
        return POSEIDON_ID.equals(id);
    }

    /**
     * Right-click in air starts the custom Riptide III dash even when the player is dry.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPoseidonRightClick(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND
                || (event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_AIR
                && event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK)) {
            return;
        }

        Player player = event.getPlayer();
        ItemStack held = player.getInventory().getItemInMainHand();
        if (!isPoseidon(held)) {
            return;
        }

        event.setCancelled(true);

        if (!player.hasPermission("legendaryweapons.use")) {
            player.sendMessage("§cУ тебя нет прав на использование Тягуна.");
            return;
        }

        long now = System.currentTimeMillis();
        long readyAt = dashCooldownUntil.getOrDefault(player.getUniqueId(), 0L);
        if (readyAt > now) {
            long left = Math.max(1L, (readyAt - now + 999L) / 1000L);
            player.sendMessage("§bТягун восстановится через §f" + left + "§b сек.");
            return;
        }

        double cooldownSeconds = Math.max(0.1,
                plugin.getConfig().getDouble("poseidon.dash.cooldown-seconds", 2.0));
        dashCooldownUntil.put(player.getUniqueId(), now + (long) (cooldownSeconds * 1000.0));

        double dashSpeed = Math.max(0.1,
                plugin.getConfig().getDouble("poseidon.dash.speed", 1.65));
        long activeTicks = Math.max(1L,
                plugin.getConfig().getLong("poseidon.dash.active-ticks", 40L));

        UUID playerId = player.getUniqueId();
        long activeUntil = now + activeTicks * 50L;
        activeRiptideUntil.put(playerId, activeUntil);
        Bukkit.getScheduler().runTaskLater(plugin,
                () -> activeRiptideUntil.remove(playerId, activeUntil), activeTicks);

        World worldForDash = player.getWorld();
        // Полностью ручной рывок: не вызываем ванильный Riptide и не проверяем воду/дождь.
        // Поэтому эффект одинаково запускается на суше, в воде и под дождём.
        Vector direction = player.getLocation().getDirection();
        if (direction.lengthSquared() < 0.0001) {
            direction = new Vector(0, 0, 1);
        }
        Vector launchVelocity = direction.normalize().multiply(dashSpeed);

        player.setVelocity(launchVelocity);
        player.setFallDistance(0.0F);

        // Повторно фиксируем импульс на следующем тике, чтобы его не съела обработка взаимодействия.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline() && player.getWorld().equals(worldForDash)) {
                player.setVelocity(launchVelocity);
                player.setFallDistance(0.0F);
            }
        }, 1L);

        World world = player.getWorld();
        world.playSound(player.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_3, 1.0F, 1.0F);
        world.spawnParticle(Particle.SPLASH, player.getLocation(), 24, 0.35, 0.35, 0.35, 0.12);
        world.spawnParticle(Particle.ELECTRIC_SPARK, player.getLocation(), 12, 0.25, 0.25, 0.25, 0.08);
    }

    /**
     * Damage is always 8.0. Lightning is rolled only when the victim is a player and
     * the hit takes place before the active custom Riptide III dash window expires.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPoseidonHit(EntityDamageByEntityEvent event) {
        UUID victimId = event.getEntity().getUniqueId();
        if (secondaryDamageInProgress.contains(victimId)) {
            return;
        }

        if (!(event.getDamager() instanceof Player attacker)
                || !isPoseidon(attacker.getInventory().getItemInMainHand())) {
            return;
        }

        event.setDamage(plugin.getConfig().getDouble("poseidon.damage", 8.0));

        // No lightning proc against mobs, on ordinary melee hits, or outside the dash.
        if (!(event.getEntity() instanceof Player)) {
            return;
        }

        long activeUntil = activeRiptideUntil.getOrDefault(attacker.getUniqueId(), 0L);
        if (activeUntil < System.currentTimeMillis()
                || attacker.getInventory().getItemInMainHand()
                    .getEnchantmentLevel(Enchantment.RIPTIDE) < 3) {
            return;
        }

        double chance = plugin.getConfig().getDouble("poseidon.lightning.chance", 0.25);
        chance = Math.max(0.0, Math.min(1.0, chance));
        if (ThreadLocalRandom.current().nextDouble() < chance) {
            triggerLightningBurst(attacker, event.getEntity().getLocation());
        }
    }

    /**
     * A no-block-damage lightning explosion: every living entity in the configured
     * spherical radius receives the configured bonus damage and lightning visuals.
     */
    private void triggerLightningBurst(Player attacker, Location center) {
        World world = center.getWorld();
        if (world == null) {
            return;
        }

        double radius = Math.max(1.0,
                plugin.getConfig().getDouble("poseidon.lightning.radius", 15.0));
        double bonusDamage = Math.max(0.0,
                plugin.getConfig().getDouble("poseidon.lightning.damage", 6.0));
        double radiusSquared = radius * radius;

        world.strikeLightningEffect(center);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 1, 0.0, 0.0, 0.0, 0.0);
        world.spawnParticle(Particle.ELECTRIC_SPARK, center, 100, 2.4, 1.2, 2.4, 0.18);
        world.playSound(center, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 2.0F, 0.85F);
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.6F, 0.9F);

        for (Entity entity : world.getNearbyEntities(center, radius, radius, radius)) {
            if (!(entity instanceof LivingEntity victim)
                    || victim.getLocation().distanceSquared(center) > radiusSquared) {
                continue;
            }

            UUID victimId = victim.getUniqueId();
            secondaryDamageInProgress.add(victimId);
            try {
                victim.damage(bonusDamage, attacker);
            } finally {
                secondaryDamageInProgress.remove(victimId);
            }

            world.strikeLightningEffect(victim.getLocation());
            world.spawnParticle(Particle.ELECTRIC_SPARK,
                    victim.getLocation().add(0.0, 1.0, 0.0), 18, 0.35, 0.5, 0.35, 0.08);

            Vector push = victim.getLocation().toVector().subtract(center.toVector());
            if (push.lengthSquared() > 0.0001) {
                push.normalize().multiply(0.75).setY(0.32);
            } else {
                push = new Vector(0.0, 0.35, 0.0);
            }
            victim.setVelocity(victim.getVelocity().add(push));
        }

        attacker.sendMessage("§b⚡ Молниеносный взрыв Посейдона!");
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        activeRiptideUntil.remove(playerId);
        dashCooldownUntil.remove(playerId);
    }
}
