package ru.essde.legendaryweapons;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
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
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class LegendaryWeaponsPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private static final String ETERNUM_ID = "eternum";
    private static final long ABILITY_DURATION_TICKS = 200L;
    private static final long ABILITY_INTERVAL_TICKS = 6L;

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
    private final Map<UUID, ActiveAbility> activeAbilities = new HashMap<>();
    private NamespacedKey weaponKey;
    private NamespacedKey itemModelKey;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        enforceEternumInterval();
        weaponKey = new NamespacedKey(this, "legendary_weapon");
        itemModelKey = new NamespacedKey("legendaryweapons", "eternum");

        if (getCommand("eternum") != null) {
            getCommand("eternum").setExecutor(this);
        }

        getServer().getPluginManager().registerEvents(this, this);

        PoseidonWeapon poseidonWeapon = new PoseidonWeapon(this);
        getServer().getPluginManager().registerEvents(poseidonWeapon, this);
        if (getCommand("poseidon") != null) {
            getCommand("poseidon").setExecutor((sender, command, label, args) -> {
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
                ItemStack weapon = poseidonWeapon.createPoseidon();
                Map<Integer, ItemStack> overflow = target.getInventory().addItem(weapon);
                for (ItemStack item : overflow.values()) {
                    target.getWorld().dropItemNaturally(target.getLocation(), item);
                }
                sender.sendMessage("§bТрезубец Посейдона выдан игроку §f" + target.getName() + "§b.");
                target.sendMessage("§bТы получил легендарное оружие §lТрезубец Посейдона§b.");
                return true;
            });
        }

        getLogger().info("LegendaryWeapons enabled.");
    }

    private void enforceEternumInterval() {
        long configuredInterval = getConfig().getLong("eternum.ability.interval-ticks", -1L);
        if (configuredInterval != ABILITY_INTERVAL_TICKS) {
            // Обновляем и уже существующие config.yml, созданные в старых версиях.
            getConfig().set("eternum.ability.interval-ticks", ABILITY_INTERVAL_TICKS);
            saveConfig();
        }
    }

    @Override
    public void onDisable() {
        for (ActiveAbility ability : new HashSet<>(activeAbilities.values())) {
            ability.finish();
        }
        activeAbilities.clear();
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
                Component.text("ПКМ: платформа 3×3 под игроком", NamedTextColor.AQUA),
                Component.text("Появляется каждые 0,3 сек. · 10 сек.", NamedTextColor.AQUA),
                Component.text("Исчезает после окончания способности", NamedTextColor.GRAY)
        ));

        meta.setItemModel(itemModelKey);
        meta.getPersistentDataContainer().set(weaponKey, PersistentDataType.STRING, ETERNUM_ID);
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

        UUID playerId = player.getUniqueId();
        if (activeAbilities.containsKey(playerId)) {
            player.sendMessage("§eСпособность Этернума уже активна.");
            return;
        }

        long now = System.currentTimeMillis();
        long readyAt = abilityCooldowns.getOrDefault(playerId, 0L);
        if (readyAt > now) {
            long secondsLeft = Math.max(1L, (readyAt - now + 999L) / 1000L);
            player.sendMessage("§eЭтернум восстановится через " + secondsLeft + " сек.");
            return;
        }

        int cooldownSeconds = Math.max(0, getConfig().getInt("eternum.ability.cooldown-seconds", 120));
        abilityCooldowns.put(playerId, now + cooldownSeconds * 1000L);

        ActiveAbility ability = new ActiveAbility(player);
        activeAbilities.put(playerId, ability);
        ability.start();
        player.sendMessage("§bЭтернум активирован на 10 секунд.");
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        ActiveAbility ability = activeAbilities.get(event.getPlayer().getUniqueId());
        if (ability != null) {
            ability.finish();
        }
    }

    private boolean canReplace(Block block) {
        Material type = block.getType();
        if (type.isAir()) {
            return true;
        }

        if (block.isLiquid()) {
            return false;
        }

        BlockState state = block.getState();
        if (state instanceof TileState || state instanceof InventoryHolder) {
            return false;
        }

        return block.isPassable()
                || (type.isSolid()
                && type != Material.BEDROCK
                && type != Material.BARRIER
                && type != Material.END_PORTAL
                && type != Material.END_GATEWAY
                && type != Material.COMMAND_BLOCK
                && type != Material.CHAIN_COMMAND_BLOCK
                && type != Material.REPEATING_COMMAND_BLOCK
                && type != Material.STRUCTURE_BLOCK
                && type != Material.JIGSAW);
    }

    private record BlockPosition(UUID worldId, int x, int y, int z) {
    }

    private final class ActiveAbility {
        private final Player player;
        private final Map<BlockPosition, BlockData> originalBlocks = new HashMap<>();
        private BukkitTask pulseTask;
        private BukkitTask finishTask;
        private boolean finished;

        private ActiveAbility(Player player) {
            this.player = player;
        }

        private void start() {
            // First 3x3 platform appears immediately, then every 6 ticks (0.3 seconds).
            spawnPlatformUnderPlayer();
            long intervalTicks = Math.max(1L,
                    getConfig().getLong("eternum.ability.interval-ticks", ABILITY_INTERVAL_TICKS));
            long durationTicks = Math.max(1L,
                    getConfig().getLong("eternum.ability.duration-ticks", ABILITY_DURATION_TICKS));

            pulseTask = Bukkit.getScheduler().runTaskTimer(
                    LegendaryWeaponsPlugin.this,
                    this::spawnPlatformUnderPlayer,
                    intervalTicks,
                    intervalTicks
            );
            finishTask = Bukkit.getScheduler().runTaskLater(
                    LegendaryWeaponsPlugin.this,
                    this::finish,
                    durationTicks
            );
        }

        private void spawnPlatformUnderPlayer() {
            if (finished || !player.isOnline()) {
                finish();
                return;
            }

            World world = player.getWorld();
            int centerX = player.getLocation().getBlockX();
            int centerY = player.getLocation().getBlockY() - 1;
            int centerZ = player.getLocation().getBlockZ();

            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    int blockX = centerX + x;
                    int blockZ = centerZ + z;
                    if (!world.isChunkLoaded(blockX >> 4, blockZ >> 4)) {
                        continue;
                    }

                    Block block = world.getBlockAt(blockX, centerY, blockZ);
                    BlockPosition position = new BlockPosition(world.getUID(), blockX, centerY, blockZ);
                    if (originalBlocks.containsKey(position) || !canReplace(block)) {
                        continue;
                    }

                    originalBlocks.put(position, block.getBlockData().clone());
                    block.setType(Material.SMOOTH_QUARTZ, false);
                }
            }
        }

        private void finish() {
            if (finished) {
                return;
            }
            finished = true;

            if (pulseTask != null) {
                pulseTask.cancel();
            }
            if (finishTask != null) {
                finishTask.cancel();
            }

            for (Map.Entry<BlockPosition, BlockData> entry : originalBlocks.entrySet()) {
                BlockPosition position = entry.getKey();
                World world = Bukkit.getWorld(position.worldId());
                if (world == null) {
                    continue;
                }

                // Re-load the original chunk if it unloaded while the player moved away,
                // so no temporary quartz is left behind after the ability ends.
                world.getChunkAt(position.x() >> 4, position.z() >> 4);
                Block block = world.getBlockAt(position.x(), position.y(), position.z());
                // Restore only blocks that still contain our temporary quartz.
                // This avoids overwriting a block another plugin/player changed meanwhile.
                if (block.getType() == Material.SMOOTH_QUARTZ) {
                    block.setBlockData(entry.getValue(), false);
                }
            }

            originalBlocks.clear();
            activeAbilities.remove(player.getUniqueId(), this);
        }
    }
}
