package ru.essde.legendaryweapons;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class PoseidonWeapon implements Listener, CommandExecutor {
    private static final String POSEIDON_ID = "poseidon";
    private final LegendaryWeaponsPlugin plugin;
    private final NamespacedKey weaponKey;
    private final NamespacedKey itemModelKey;
    private final NamespacedKey attackSpeedKey;
    private final Map<UUID, Long> activeRiptideUntil = new HashMap<>();
    private final Map<UUID, Long> dashCooldownUntil = new HashMap<>();

    public PoseidonWeapon(LegendaryWeaponsPlugin plugin) {
        this.plugin = plugin;
        this.weaponKey = new NamespacedKey(plugin, "legendary_weapon");
        this.itemModelKey = new NamespacedKey("legendaryweapons", "poseidon");
        this.attackSpeedKey = new NamespacedKey(plugin, "poseidon_attack_speed");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length != 2 || !args[0].equalsIgnoreCase("give")) {
            sender.sendMessage("§eИспользование: §f/poseidon give <игрок>");
            return true;
        }
        if (!sender.hasPermission("legendaryweapons.admin")) {
            sender.sendMessage("§cУ тебя нет прав на выдачу легендарного оружия.");
            return true;
        }

        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            sender.sendMessage("§cИгрок не найден или не находится онлайн.");
            return true;
        }

        ItemStack weapon = createPoseidon();
        Map<Integer, ItemStack> overflow = target.getInventory().addItem(weapon);
        for (ItemStack item : overflow.values()) {
            target.getWorld().dropItemNaturally(target.getLocation(), item);
        }
        sender.sendMessage("§bТрезубец Посейдона выдан игроку §f" + target.getName() + "§b.");
        target.sendMessage("§bТы получил легендарное оружие §lТрезубец Посейдона§b.");
        return true;
    }

    private ItemStack createPoseidon() {
        ItemStack item = new ItemStack(Material.TRIDENT);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(net.kyori.adventure.text.Component.text("Трезубец Посейдона",
                net.kyori.adventure.text.format.NamedTextColor.AQUA)
                .decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true));
        meta.lore(java.util.List.of(
                net.kyori.adventure.text.Component.text("Легендарное оружие", net.kyori.adventure.text.format.NamedTextColor.GRAY),
                net.kyori.adventure.text.Component.text("Урон: 8", net.kyori.adventure.text.format.NamedTextColor.WHITE),
                net.kyori.adventure.text.Component.text("Тягун III", net.kyori.adventure.text.format.NamedTextColor.AQUA),
                net.kyori.adventure.text.Component.text("Тягун работает даже вне воды", net.kyori.adventure.text.format.NamedTextColor.GRAY),
                net.kyori.adventure.text.Component.empty(),
                net.kyori.adventure.text.Component.text("ПКМ: водный рывок", net.kyori.adventure.text.format.NamedTextColor.AQUA),
                net.kyori.adventure.text.Component.text("Во время рывка: 25% шанс молниеносного взрыва", net.kyori.adventure.text.format.NamedTextColor.WHITE),
                net.kyori.adventure.text.Component.text("Радиус поражения: 15 блоков", net.kyori.adventure.text.format.NamedTextColor.WHITE)
        ));
        meta.setItemModel(itemModelKey);
        meta.getPersistentDataContainer().set(weaponKey, PersistentDataType.STRING, POSEIDON_ID);
        meta.addEnchant(Enchantment.RIPTIDE, 3, true);

        // Replace the default trident attack-speed modifier with axe-like speed (1 hit/second).
        meta.removeAttributeModifier(Attribute.ATTACK_SPEED);
        meta.addAttributeModifier(Attribute.ATTACK_SPEED,
                new AttributeModifier(attackSpeedKey, -3.0,
                        AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.MAINHAND));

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

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPoseidonRightClick(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        Player player = event.getPlayer();
        if (!isPoseidon(player.getInventory().getItemInMainHand())) {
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
        long cooldownMillis = (long) (cooldownSeconds * 1000.0);
        dashCooldownUntil.put(player.getUniqueId(), now + cooldownMillis);

        double speed = Math.max(0.1, plugin.getConfig().getDouble("poseidon.dash.speed", 1.65));
        long activeTicks = Math.max(1L, plugin.getConfig().getLong("poseidon.dash.active-ticks", 40L));
        long activeUntil = now + activeTicks * 50L;
        UUID playerId = player.getUniqueId();
        activeRiptideUntil.put(playerId, activeUntil);
        Bukkit.getScheduler().runTaskLater(plugin,
                () -> activeRiptideUntil.remove(playerId, activeUntil), activeTicks);

        Vector direction = player.getLocation().getDirection().normalize();
        player.setVelocity(direction.multiply(speed));
        player.setFallDistance(0.0F);
        World world = player.getWorld();
        world.playSound(player.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_3, 1.0F, 1.0F);
        world.spawnParticle(Particle.SPLASH, player.getLocation(), 22, 0.35, 0.35, 0.35, 0.12);
        world.spawnParticle(Particle.ELECTRIC_SPARK, player.getLocation(), 12, 0.25, 0.25, 0.25, 0.08);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPoseidonHit(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)
                || !isPoseidon(attacker.getInventory().getItemInMainHand())) {
            return;
        }

        event.setDamage(plugin.getConfig().getDouble("poseidon.damage", 8.0));

        // The lightning proc is deliberately restricted to hits made during the custom
        // Riptide III dash. Ordinary melee hits never roll for the explosion.
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        long activeUntil = activeRiptideUntil.getOrDefault(attacker.getUniqueId(), 0L);
        if (activeUntil < System.currentTimeMillis()
                || attacker.getInventory().getItemInMainHand().getEnchantmentLevel(Enchantment.RIPTIDE) < 3) {
            return;
        }

        double chance = plugin.getConfig().getDouble("poseidon.lightning.chance", 0.25);
        chance = Math.max(0.0, Math.min(1.0, chance));
        if (ThreadLocalRandom.current().nextDouble() < chance) {
            triggerLightningBurst(attacker, event.getEntity().getLocation());
        }
    }

    private void triggerLightningBurst(Player attacker, Location center) {
        World world = center.getWorld();
        if (world == null) {
            return;
        }

        double radius = Math.max(1.0, plugin.getConfig().getDouble("poseidon.lightning.radius", 15.0));
        double damage = Math.max(0.0, plugin.getConfig().getDouble("poseidon.lightning.damage", 6.0));
        double radiusSquared = radius * radius;

        world.strikeLightningEffect(center);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 1, 0.0, 0.0, 0.0, 0.0);
        world.spawnParticle(Particle.ELECTRIC_SPARK, center, 90, 2.4, 1.2, 2.4, 0.18);
        world.playSound(center, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 2.0F, 0.85F);
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.6F, 0.9F);

        // The burst is an entity-only explosion: it affects living entities in 15 blocks
        // without breaking the terrain or lighting nearby blocks on fire.
        for (Entity entity : world.getNearbyEntities(center, radius, radius, radius)) {
            if (!(entity instanceof LivingEntity victim)
                    || victim.getUniqueId().equals(attacker.getUniqueId())) {
                continue;
            }
            if (victim.getLocation().distanceSquared(center) > radiusSquared) {
                continue;
            }

            victim.damage(damage, attacker);
            world.strikeLightningEffect(victim.getLocation());
            world.spawnParticle(Particle.ELECTRIC_SPARK,
                    victim.getLocation().add(0.0, 1.0, 0.0), 18, 0.35, 0.5, 0.35, 0.08);

            Vector push = victim.getLocation().toVector().subtract(center.toVector());
            if (push.lengthSquared() > 0.0001) {
                push.normalize().multiply(0.75).setY(0.32);
                victim.setVelocity(victim.getVelocity().add(push));
            } else {
                victim.setVelocity(victim.getVelocity().add(new Vector(0.0, 0.35, 0.0)));
            }
        }
    }

    @EventHandler
    public void onPoseidonQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        activeRiptideUntil.remove(id);
        dashCooldownUntil.remove(id);
    }
}
