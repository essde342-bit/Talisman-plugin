package ru.essde.legendaryweapons;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class LegendaryWeaponsPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private static final String ETERNUM_ID = "eternum";
    private static final Set<Material> TERRAIN_BLOCKS = Set.of(
            Material.GRASS_BLOCK,
            Material.DIRT,
            Material.COARSE_DIRT,
            Material.ROOTED_DIRT,
            Material.PODZOL,
            Material.MYCELIUM,
            Material.STONE,
            Material.COBBLESTONE,
            Material.MOSSY_COBBLESTONE,
            Material.DEEPSLATE,
            Material.COBBLED_DEEPSLATE,
            Material.TUFF,
            Material.CALCITE,
            Material.ANDESITE,
            Material.DIORITE,
            Material.GRANITE,
            Material.GRAVEL,
            Material.SAND,
            Material.RED_SAND,
            Material.CLAY,
            Material.MUD,
            Material.NETHERRACK,
            Material.CRIMSON_NYLIUM,
            Material.WARPED_NYLIUM,
            Material.BASALT,
            Material.BLACKSTONE,
            Material.SOUL_SAND,
            Material.SOUL_SOIL,
            Material.END_STONE,
            Material.SNOW_BLOCK
    );

    private final Map<UUID, Long> abilityCooldowns = new HashMap<>();
    private NamespacedKey weaponKey;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        weaponKey = new NamespacedKey(this, "legendary_weapon");

        if (getCommand("eternum") != null) {
            getCommand("eternum").setExecutor(this);
        }

        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("LegendaryWeapons enabled.");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("eternum")) {
            return false;
        }

        if (args.length != 2 || !args[0].equalsIgnoreCase("give")) {
            sender.sendMessage("§eИспользование: §f/eternum give <игрок>");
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

        ItemStack weapon = createEternum();
        Map<Integer, ItemStack> overflow = target.getInventory().addItem(weapon);
        for (ItemStack item : overflow.values()) {
            target.getWorld().dropItemNaturally(target.getLocation(), item);
        }

        sender.sendMessage("§aЭтернум выдан игроку §f" + target.getName() + "§a.");
        target.sendMessage("§bТы получил легендарное оружие §lЭтернум§b.");
        return true;
    }

    private ItemStack createEternum() {
        ItemStack item = new ItemStack(Material.NETHERITE_SWORD);
        ItemMeta meta = item.getItemMeta();

        meta.displayName(Component.text("Этернум", NamedTextColor.AQUA)
                .decoration(TextDecoration.BOLD, true));
        meta.lore(List.of(
                Component.text("Легендарное оружие", NamedTextColor.GRAY),
                Component.text("Урон: 10", NamedTextColor.WHITE),
                Component.text("Критический урон: 14", NamedTextColor.WHITE),
                Component.text("Прочность V", NamedTextColor.GREEN),
                Component.empty(),
                Component.text("ПКМ: создать площадку 3×3", NamedTextColor.AQUA),
                Component.text("из гладкого кварца", NamedTextColor.AQUA)
        ));

        meta.setItemModel(new NamespacedKey("legendaryweapons", "eternum"));
        meta.getPersistentDataContainer().set(weaponKey, PersistentDataType.STRING, ETERNUM_ID);
        meta.setItemModel(new NamespacedKey(this, "eternum"));
        meta.addEnchant(Enchantment.UNBREAKING, 5, true);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isEternum(ItemStack item) {
        if (item == null || item.getType() != Material.NETHERITE_SWORD || !item.hasItemMeta()) {
            return false;
        }

        String id = item.getItemMeta().getPersistentDataContainer()
                .get(weaponKey, PersistentDataType.STRING);
        return ETERNUM_ID.equals(id);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEternumDamage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) {
            return;
        }

        if (!isEternum(attacker.getInventory().getItemInMainHand())) {
            return;
        }

        event.setDamage(isCriticalHit(attacker) ? 14.0 : 10.0);
    }

    private boolean isCriticalHit(Player player) {
        return !player.isOnGround()
                && player.getFallDistance() > 0.0F
                && !player.isSprinting()
                && !player.isSwimming()
                && !player.isClimbing()
                && !player.isInWater()
                && !player.isInsideVehicle()
                && !player.hasPotionEffect(org.bukkit.potion.PotionEffectType.BLINDNESS);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEternumRightClick(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }

        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        Player player = event.getPlayer();
        if (!isEternum(player.getInventory().getItemInMainHand())) {
            return;
        }

        event.setCancelled(true);

        if (!player.hasPermission("legendaryweapons.use")) {
            player.sendMessage("§cУ тебя нет прав на использование этой способности.");
            return;
        }

        long now = System.currentTimeMillis();
        long readyAt = abilityCooldowns.getOrDefault(player.getUniqueId(), 0L);
        if (readyAt > now) {
            long secondsLeft = Math.max(1L, (readyAt - now + 999L) / 1000L);
            player.sendMessage("§eЭтернум восстановится через " + secondsLeft + " сек.");
            return;
        }

        int placed = createQuartzPlatform(player);
        if (placed != 9) {
            player.sendMessage("§cНе удалось создать площадку: место занято или недоступно.");
            return;
        }

        int cooldownSeconds = Math.max(0, getConfig().getInt("eternum.ability.cooldown-seconds", 10));
        if (cooldownSeconds > 0) {
            abilityCooldowns.put(player.getUniqueId(), now + cooldownSeconds * 1000L);
        }

        player.sendMessage("§bЭтернум создал площадку из гладкого кварца.");
    }

    private int createQuartzPlatform(Player player) {
        Location playerLocation = player.getLocation();
        World world = player.getWorld();

        org.bukkit.util.Vector direction = playerLocation.getDirection().setY(0);
        if (direction.lengthSquared() < 0.0001) {
            direction = new org.bukkit.util.Vector(0, 0, 1);
        } else {
            direction.normalize();
        }

        int distance = Math.max(1, getConfig().getInt("eternum.ability.forward-distance", 3));
        int centerX = (int) Math.floor(playerLocation.getX() + direction.getX() * distance);
        int centerZ = (int) Math.floor(playerLocation.getZ() + direction.getZ() * distance);
        int platformY = playerLocation.getBlockY() - 1;

        Set<Block> blocks = new HashSet<>();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                Block block = world.getBlockAt(centerX + x, platformY, centerZ + z);
                if (!world.isChunkLoaded(block.getChunk())) {
                    return 0;
                }
                if (!canReplace(block)) {
                    return 0;
                }
                blocks.add(block);
            }
        }

        for (Block block : blocks) {
            block.setType(Material.SMOOTH_QUARTZ, false);
        }
        return blocks.size();
    }

    private boolean canReplace(Block block) {
        Material type = block.getType();
        if (type.isAir()) {
            return true;
        }

        if (block.isLiquid()) {
            return false;
        }

        if (block.getState() instanceof TileState || block.getState() instanceof InventoryHolder) {
            return false;
        }

        return block.isPassable() || TERRAIN_BLOCKS.contains(type);
    }
}