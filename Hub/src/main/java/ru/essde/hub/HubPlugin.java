package ru.essde.hub;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.generator.BlockPopulator;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

// Hub 1.5.3: cozy winter village, mountain ring and safe spawn.
public final class HubPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    private World hubWorld;
    private World authWorld;
    private String worldName;
    private String authWorldName;
    private int platformY;
    private int maxExpandRadius;
    private Material platformMaterial;
    private boolean structureBuilding;
    private boolean hubWorldFresh;

    private File inventoryFile;
    private YamlConfiguration inventoryData;
    private File locationFile;
    private YamlConfiguration locationData;
    private File structureFile;
    private YamlConfiguration structureData;
    private static final String MENU_TITLE = "§8Выбор сервера";
    private static final int COMPASS_SLOT = 4;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        loadInventoryData();
        loadLastLocationData();
        loadStructureData();

        World existing = Bukkit.getWorld(worldName);
        hubWorldFresh = existing == null
                && !new File(Bukkit.getWorldContainer(), worldName).exists();
        if (existing == null) {
            WorldCreator creator = new WorldCreator(worldName)
                    .environment(World.Environment.NORMAL)
                    .type(WorldType.NORMAL)
                    .generator(new VoidGenerator());
            existing = Bukkit.createWorld(creator);
        }

        if (existing == null) {
            getLogger().severe("Не удалось создать или загрузить мир хаба: " + worldName);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        hubWorld = existing;
        normalizePlatformHeight();
        prepareWorld();

        World existingAuthWorld = Bukkit.getWorld(authWorldName);
        if (existingAuthWorld == null) {
            WorldCreator authCreator = new WorldCreator(authWorldName)
                    .environment(World.Environment.NORMAL)
                    .type(WorldType.NORMAL)
                    .generator(new VoidGenerator());
            existingAuthWorld = Bukkit.createWorld(authCreator);
        }

        if (existingAuthWorld == null) {
            getLogger().severe("Не удалось создать или загрузить мир авторизации: " + authWorldName);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        authWorld = existingAuthWorld;
        prepareAuthWorld();

        if (getCommand("hub") != null) {
            getCommand("hub").setExecutor(this);
            getCommand("hub").setTabCompleter(this);
        }

        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("Hub включён. Мир: " + worldName + ", стартовая платформа: 1 блок.");
    }

    private void loadSettings() {
        worldName = getConfig().getString("world-name", "hub");
        if (worldName == null || worldName.isBlank()) {
            worldName = "hub";
        }

        authWorldName = getConfig().getString("auth-world-name", "auth");
        if (authWorldName == null || authWorldName.isBlank()) {
            authWorldName = "auth";
        }
        if (authWorldName.equalsIgnoreCase(worldName)) {
            authWorldName = worldName + "_auth";
            getLogger().warning("Мир авторизации не может совпадать с хабом. Используется " + authWorldName + ".");
        }

        platformY = Math.max(getConfig().getInt("platform-y", 64),
                getServer().getWorlds().get(0).getMinHeight());
        maxExpandRadius = Math.max(1, Math.min(getConfig().getInt("max-expand-radius", 100), 500));

        Material configured = Material.matchMaterial(getConfig().getString("platform-block", "STONE"));
        platformMaterial = configured != null && configured.isBlock() && !configured.isAir()
                ? configured
                : Material.STONE;
    }

    private void loadInventoryData() {
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            getLogger().warning("Не удалось создать папку для сохранения инвентарей.");
        }
        inventoryFile = new File(getDataFolder(), "inventories.yml");
        inventoryData = YamlConfiguration.loadConfiguration(inventoryFile);
    }

    private void loadLastLocationData() {
        locationFile = new File(getDataFolder(), "last-locations.yml");
        locationData = YamlConfiguration.loadConfiguration(locationFile);
    }

    private void loadStructureData() {
        structureFile = new File(getDataFolder(), "structure.yml");
        structureData = YamlConfiguration.loadConfiguration(structureFile);
    }

    private void saveStructureData() {
        try {
            structureData.save(structureFile);
        } catch (IOException exception) {
            getLogger().severe("Не удалось сохранить состояние постройки хаба: " + exception.getMessage());
        }
    }

    private void saveLastLocation(Player player) {
        saveLastLocation(player, player.getLocation());
    }

    private void saveLastLocation(Player player, Location location) {
        World world = location.getWorld();
        if (world == null || isAuthWorld(world) || isHub(world)) {
            return;
        }

        // Храним отдельную точку для каждого режима (мира), а не одну общую точку игрока.
        String path = player.getUniqueId() + "." + world.getUID();
        locationData.set(path + ".world", world.getName());
        locationData.set(path + ".world-uuid", world.getUID().toString());
        locationData.set(path + ".x", location.getX());
        locationData.set(path + ".y", location.getY());
        locationData.set(path + ".z", location.getZ());
        locationData.set(path + ".yaw", location.getYaw());
        locationData.set(path + ".pitch", location.getPitch());
        saveLastLocationData();
    }

    private Location getLastLocation(Player player, World modeWorld) {
        if (modeWorld == null || isHub(modeWorld) || isAuthWorld(modeWorld)) {
            return null;
        }

        String path = player.getUniqueId() + "." + modeWorld.getUID();
        if (!locationData.contains(path + ".world")) {
            // Совместимость с координатами, сохранёнными старой версией Hub 1.2.0.
            String legacyPath = player.getUniqueId().toString();
            String legacyWorld = locationData.getString(legacyPath + ".world", "");
            if (!modeWorld.getName().equalsIgnoreCase(legacyWorld)) {
                return null;
            }
            path = legacyPath;
        }

        String savedWorldId = locationData.getString(path + ".world-uuid", "");
        if (savedWorldId != null && !savedWorldId.isBlank()
                && !modeWorld.getUID().toString().equalsIgnoreCase(savedWorldId)) {
            return null;
        }

        double x = locationData.getDouble(path + ".x");
        double y = locationData.getDouble(path + ".y");
        double z = locationData.getDouble(path + ".z");
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || y < modeWorld.getMinHeight() || y >= modeWorld.getMaxHeight()) {
            return null;
        }

        return new Location(modeWorld, x, y, z,
                (float) locationData.getDouble(path + ".yaw"),
                (float) locationData.getDouble(path + ".pitch"));
    }

    private void saveLastLocationData() {
        try {
            locationData.save(locationFile);
        } catch (IOException exception) {
            getLogger().severe("Не удалось сохранить последние координаты игроков: " + exception.getMessage());
        }
    }

    @Override
    public void onDisable() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (isAuthWorld(player.getWorld())) {
                continue;
            }
            saveLastLocation(player);
            if (isHub(player.getWorld())) {
                saveInventory(player, "hub");
            } else {
                saveInventory(player, "survival");
            }
        }
    }

    private void normalizePlatformHeight() {
        int min = hubWorld.getMinHeight() + 13;
        int max = hubWorld.getMaxHeight() - 81;
        if (min > max) {
            throw new IllegalStateException("Высота мира не подходит для генерации хаба.");
        }
        int adjusted = Math.max(min, Math.min(platformY, max));
        if (adjusted != platformY) {
            getLogger().warning("Высота платформы изменена с " + platformY + " на " + adjusted
                    + ", чтобы вся постройка помещалась в высоту мира.");
            platformY = adjusted;
            getConfig().set("platform-y", platformY);
            saveConfig();
        }
    }

    private void prepareWorld() {
        hubWorld.setDifficulty(Difficulty.PEACEFUL);
        hubWorld.setPVP(false);
        hubWorld.setStorm(false);
        hubWorld.setThundering(false);
        hubWorld.setTime(6000L);
        hubWorld.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        hubWorld.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        hubWorld.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        hubWorld.setGameRule(GameRule.DO_FIRE_TICK, false);

        Location spawn = getHubSpawn();
        int centerX = (int) Math.floor(spawn.getX());
        int centerZ = (int) Math.floor(spawn.getZ());

        boolean oldStructureGenerated = structureData.getBoolean("void-hub-v1.generated", false)
                || structureData.getBoolean("void-hub-v2.generated", false)
                || structureData.getBoolean("void-hub-v3.generated", false);
        boolean oldStructureWasBuilding = structureData.getBoolean("void-hub-v1.building", false)
                || structureData.getBoolean("void-hub-v2.building", false)
                || structureData.getBoolean("void-hub-v3.building", false);
        boolean winterStructureGenerated = structureData.getBoolean("void-hub-v4.generated", false);
        boolean winterStructureWasBuilding = structureData.getBoolean("void-hub-v4.building", false);
        boolean replacePreviousStructure = oldStructureGenerated || oldStructureWasBuilding
                || winterStructureWasBuilding;

        if (getConfig().getBoolean("structure.enabled", true) && !winterStructureGenerated) {
            try {
                if (replacePreviousStructure || hubWorldFresh
                        || isHubStructureAreaAvailable(centerX, centerZ)) {
                    structureData.set("void-hub-v4.building", true);
                    saveStructureData();

                    getLogger().info("Начато строительство новогодней деревни VOID: домики, ярмарка, "
                            + "ёлка и объёмные горы высотой до 60 блоков.");

                    structureBuilding = true;
                    prepareTemporarySpawnPad(centerX, centerZ);
                    HubStructureBuilder.build(this, hubWorld, centerX, centerZ, platformY,
                            replacePreviousStructure, () -> {
                                structureBuilding = false;
                                structureData.set("void-hub-v4.building", false);
                                structureData.set("void-hub-v4.generated", true);
                                saveStructureData();
                                ensureSpawnSupport(getHubSpawn());
                                hubWorld.setSpawnLocation(getHubSpawn());
                                getLogger().info("Новогодний хаб построен. Спавн проверен.");
                            });
                } else {
                    getLogger().warning("Новогодний хаб не заменён: в зоне спавна найдены существующие блоки. "
                            + "Сделайте резервную копию мира или очистите площадку хаба.");
                }
            } catch (RuntimeException exception) {
                structureBuilding = false;
                structureData.set("void-hub-v4.building", false);
                saveStructureData();
                getLogger().severe("Не удалось запустить строительство новогоднего хаба: "
                        + exception.getMessage());
                exception.printStackTrace();
            }
        }

        Chunk spawnChunk = hubWorld.getChunkAt(spawn);
        spawnChunk.load(true);

        if (structureBuilding) {
            prepareTemporarySpawnPad(centerX, centerZ);
        } else {
            ensureSpawnSupport(getHubSpawn());
        }
        hubWorld.setSpawnLocation(getHubSpawn());
    }

    private void prepareTemporarySpawnPad(int centerX, int centerZ) {
        // Clear the spawn column and lay a temporary solid pad while the village is generated.
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                if (x * x + z * z > 25) {
                    continue;
                }
                hubWorld.getBlockAt(centerX + x, platformY, centerZ + z)
                        .setType(Material.SMOOTH_QUARTZ, false);
                for (int y = platformY + 1; y <= platformY + 4; y++) {
                    hubWorld.getBlockAt(centerX + x, y, centerZ + z)
                            .setType(Material.AIR, false);
                }
            }
        }
        ensureSpawnSupport(getHubSpawn());
    }

    private void ensureSpawnSupport(Location spawn) {
        if (spawn == null || spawn.getWorld() != hubWorld) {
            return;
        }
        int x = spawn.getBlockX();
        int y = spawn.getBlockY() - 1;
        int z = spawn.getBlockZ();
        if (y < hubWorld.getMinHeight() || y >= hubWorld.getMaxHeight()) {
            return;
        }
        if (hubWorld.getBlockAt(x, y, z).getType().isAir()) {
            hubWorld.getBlockAt(x, y, z).setType(platformMaterial, false);
        }
    }

    private boolean isHubStructureAreaAvailable(int centerX, int centerZ) {
        int minY = Math.max(hubWorld.getMinHeight(), platformY - 13);
        int maxY = Math.min(hubWorld.getMaxHeight() - 1, platformY + 80);
        int minChunkX = Math.floorDiv(centerX - 100, 16);
        int maxChunkX = Math.floorDiv(centerX + 100, 16);
        int minChunkZ = Math.floorDiv(centerZ - 100, 16);
        int maxChunkZ = Math.floorDiv(centerZ + 100, 16);

        // Проверяем всю область, которую генератор действительно изменит, включая горы.
        // Снимки чанков уменьшают накладные расходы по сравнению с миллионами getBlockAt().
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                Chunk chunk = hubWorld.getChunkAt(chunkX, chunkZ);
                chunk.load(true);
                ChunkSnapshot snapshot = chunk.getChunkSnapshot(false, false, false);
                int chunkBaseX = chunkX << 4;
                int chunkBaseZ = chunkZ << 4;

                for (int localX = 0; localX < 16; localX++) {
                    int dx = chunkBaseX + localX - centerX;
                    for (int localZ = 0; localZ < 16; localZ++) {
                        int dz = chunkBaseZ + localZ - centerZ;
                        if (dx * dx + dz * dz > 100 * 100) {
                            continue;
                        }
                        for (int y = minY; y <= maxY; y++) {
                            Material type = snapshot.getBlockType(localX, y, localZ);
                            if (type.isAir()) {
                                continue;
                            }
                            if (y == platformY && Math.abs(dx) <= 5 && Math.abs(dz) <= 5
                                    && (type == platformMaterial || type == Material.SMOOTH_QUARTZ)) {
                                continue;
                            }
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    private Location getHubSpawn() {
        double x = getConfig().getDouble("spawn.x", 0.5);
        double y = getConfig().getDouble("spawn.y", platformY + 1.0);
        double z = getConfig().getDouble("spawn.z", 0.5);
        float yaw = (float) getConfig().getDouble("spawn.yaw", 0.0);
        float pitch = (float) getConfig().getDouble("spawn.pitch", 0.0);
        Location configured = new Location(hubWorld, x, y, z, yaw, pitch);
        if (isSafeHubSpawn(configured)) {
            return configured;
        }

        // Если сохранённая точка стала небезопасной, ищем свободное место рядом с ней.
        boolean validCoordinates = Double.isFinite(x) && Double.isFinite(z)
                && Math.abs(x) <= 29_999_984 && Math.abs(z) <= 29_999_984;
        double anchorX = validCoordinates ? Math.floor(x) + 0.5 : 0.5;
        double anchorZ = validCoordinates ? Math.floor(z) + 0.5 : 0.5;
        Location anchor = new Location(hubWorld, anchorX, platformY + 1.0, anchorZ, yaw, pitch);
        if (isSafeHubSpawn(anchor)) {
            return anchor;
        }
        for (int radius = 1; radius <= 8; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                        continue;
                    }
                    Location candidate = new Location(hubWorld, anchorX + dx, platformY + 1.0,
                            anchorZ + dz, yaw, pitch);
                    if (isSafeHubSpawn(candidate)) {
                        return candidate;
                    }
                }
            }
        }
        return anchor;
    }

    private boolean isSafeHubSpawn(Location location) {
        if (location == null || location.getWorld() != hubWorld
                || !Double.isFinite(location.getX()) || !Double.isFinite(location.getY())
                || !Double.isFinite(location.getZ())) {
            return false;
        }
        int y = location.getBlockY();
        if (y <= hubWorld.getMinHeight() || y >= hubWorld.getMaxHeight() - 1) {
            return false;
        }

        Material support = hubWorld.getBlockAt(location.getBlockX(), y - 1, location.getBlockZ()).getType();
        if (!support.isSolid() || support == Material.MAGMA_BLOCK || support == Material.CAMPFIRE
                || support == Material.SOUL_CAMPFIRE || support == Material.FIRE
                || support == Material.SOUL_FIRE || support == Material.LAVA
                || support == Material.CACTUS || support == Material.WITHER_ROSE) {
            return false;
        }

        return hubWorld.getBlockAt(location.getBlockX(), y, location.getBlockZ()).isPassable()
                && hubWorld.getBlockAt(location.getBlockX(), y + 1, location.getBlockZ()).isPassable();
    }

    private void prepareAuthWorld() {
        authWorld.setDifficulty(Difficulty.PEACEFUL);
        authWorld.setPVP(false);
        authWorld.setStorm(false);
        authWorld.setThundering(false);
        authWorld.setTime(6000L);
        authWorld.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        authWorld.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        authWorld.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        authWorld.setGameRule(GameRule.DO_FIRE_TICK, false);
        authWorld.getChunkAt(0, 0).load(true);
        // Твёрдая точка появления: игрок больше не падает в пустоту при авторизации.
        if (authWorld.getBlockAt(0, platformY, 0).getType().isAir()) {
            authWorld.getBlockAt(0, platformY, 0).setType(platformMaterial, false);
        }
        authWorld.setSpawnLocation(getAuthSpawn());
    }

    private Location getAuthSpawn() {
        return new Location(authWorld, 0.5, platformY + 1.0, 0.5, 0.0f, 0.0f);
    }

    private boolean isHub(World world) {
        return world != null && world.getName().equalsIgnoreCase(worldName);
    }

    private boolean isAuthWorld(World world) {
        return world != null && world.getName().equalsIgnoreCase(authWorldName);
    }

    private boolean isAuthMeAuthenticated(Player player) throws ReflectiveOperationException {
        Class<?> apiClass = Class.forName("fr.xephi.authme.api.v3.AuthMeApi");
        Object api = apiClass.getMethod("getInstance").invoke(null);
        return api != null && (boolean) apiClass
                .getMethod("isAuthenticated", Player.class).invoke(api, player);
    }

    private boolean isPlayerAuthenticated(Player player) {
        if (!Bukkit.getPluginManager().isPluginEnabled("AuthMe")) {
            return true;
        }
        try {
            return isAuthMeAuthenticated(player);
        } catch (ReflectiveOperationException exception) {
            return false;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();

        // For players from older Hub versions, capture the vanilla saved position
        // before AuthMe or this plugin moves them to the authentication world.
        if (player.hasPlayedBefore() && !isAuthWorld(player.getWorld())) {
            saveLastLocation(player);
        }

        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!player.isOnline()) {
                return;
            }

            // Сохраняем исходный инвентарь, затем оставляем игроку пустой инвентарь на экране авторизации.
            if (isHub(player.getWorld())) {
                saveInventory(player, "hub");
            } else if (!isAuthWorld(player.getWorld())) {
                saveInventory(player, "survival");
            }
            clearPlayerInventory(player);
            player.teleport(getAuthSpawn());

            if (!Bukkit.getPluginManager().isPluginEnabled("AuthMe")) {
                sendToHub(player);
                return;
            }

            final BukkitTask[] task = new BukkitTask[1];
            task[0] = Bukkit.getScheduler().runTaskTimer(this, () -> {
                if (!player.isOnline()) {
                    task[0].cancel();
                    return;
                }
                try {
                    if (isAuthMeAuthenticated(player)) {
                        task[0].cancel();
                        sendToHub(player);
                    }
                } catch (ReflectiveOperationException exception) {
                    task[0].cancel();
                    getLogger().severe("Не удалось подключиться к AuthMe API. Игрок останется в мире авторизации.");
                    getLogger().severe(exception.getMessage());
                }
            }, 1L, 10L);
        }, 1L);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onUnauthenticatedTeleport(PlayerTeleportEvent event) {
        if (!Bukkit.getPluginManager().isPluginEnabled("AuthMe")) {
            return;
        }
        if (event.getTo() == null || event.getTo().getWorld() == null) {
            return;
        }
        if (!isPlayerAuthenticated(event.getPlayer())
                && !isAuthWorld(event.getTo().getWorld())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage("§cСначала пройди авторизацию.");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onModeWorldExit(PlayerTeleportEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null || from.getWorld() == null || to.getWorld() == null
                || from.getWorld().equals(to.getWorld())
                || isHub(from.getWorld()) || isAuthWorld(from.getWorld())) {
            return;
        }

        // Сохраняем координаты режима, если игрок покидает его телепортацией (например, /hub).
        saveLastLocation(event.getPlayer(), from);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (isAuthWorld(player.getWorld())) {
            return;
        }

        saveLastLocation(player);
        if (isHub(player.getWorld())) {
            saveInventory(player, "hub");
        } else {
            saveInventory(player, "survival");
        }
    }

    private void sendToHub(Player player) {
        if (!player.isOnline() || hubWorld == null || isHub(player.getWorld())) return;
        player.teleport(getHubSpawn());
        giveSelectorCompass(player);
        player.sendMessage("§aАвторизация пройдена. Добро пожаловать в хаб!");
    }

    private void giveSelectorCompass(Player player) {
        ItemStack compass = new ItemStack(Material.COMPASS);
        ItemMeta meta = compass.getItemMeta();
        if (meta != null) {
            meta.setDisplayName("§b§lВыбор сервера");
            meta.setLore(List.of("§7Нажми ПКМ или ЛКМ", "§7чтобы открыть меню режимов."));
            compass.setItemMeta(meta);
        }
        player.getInventory().setItem(COMPASS_SLOT, compass);
    }

    private void openServerMenu(Player player) {
        Inventory menu = Bukkit.createInventory(null, 27, MENU_TITLE);
        World survival = getSurvivalWorld();
        if (survival != null) {
            ItemStack item = new ItemStack(Material.GRASS_BLOCK);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName("§a§lОбычный мир");
                meta.setLore(List.of("§7Перейти в основной мир", "§eНажми, чтобы отправиться."));
                item.setItemMeta(meta);
            }
            menu.setItem(13, item);
        }
        player.openInventory(menu);
    }

    private World getSurvivalWorld() {
        String configured = getConfig().getString("survival-world", "");
        if (configured != null && !configured.isBlank()) {
            World selected = Bukkit.getWorld(configured);
            if (selected != null && !isHub(selected) && !isAuthWorld(selected)) return selected;
        }
        World namedWorld = Bukkit.getWorld("world");
        if (namedWorld != null && !isHub(namedWorld) && !isAuthWorld(namedWorld)) return namedWorld;
        return Bukkit.getWorlds().stream()
                .filter(world -> !isHub(world) && !isAuthWorld(world))
                .findFirst().orElse(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHubChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (!isHub(player.getWorld()) || player.hasPermission("hub.chat")
                || player.hasPermission("hub.admin")) {
            return;
        }

        event.setCancelled(true);
        Bukkit.getScheduler().runTask(this, () -> {
            if (player.isOnline()) {
                player.sendMessage("§cВ хабе чат доступен только администраторам.");
            }
        });
    }

    // В хабе разрешаем только ПКМ компасом для открытия меню серверов.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onHubInteraction(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (!isHub(player.getWorld())) {
            return;
        }
        boolean compassMenu = event.getItem() != null
                && event.getItem().getType() == Material.COMPASS
                && (event.getAction() == Action.RIGHT_CLICK_AIR
                || event.getAction() == Action.RIGHT_CLICK_BLOCK);
        if (!compassMenu) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHubEntityInteraction(PlayerInteractEntityEvent event) {
        if (isHub(event.getPlayer().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHubInventoryOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player && isHub(player.getWorld())
                && !MENU_TITLE.equals(event.getView().getTitle())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onCompassUse(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (!isHub(player.getWorld()) || event.getItem() == null
                || event.getItem().getType() != Material.COMPASS) return;
        Action action = event.getAction();
        if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK
                || action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) {
            event.setCancelled(true);
            openServerMenu(player);
        }
    }

    @EventHandler
    public void onMenuClick(InventoryClickEvent event) {
        if (MENU_TITLE.equals(event.getView().getTitle())) {
            event.setCancelled(true);
            if (!(event.getWhoClicked() instanceof Player player)) return;
            if (event.getRawSlot() == 13) {
                World destination = getSurvivalWorld();
                if (destination == null) {
                    player.sendMessage("§cОсновной мир не найден. Проверьте настройку survival-world.");
                    player.closeInventory();
                    return;
                }
                player.closeInventory();
                Location lastModeLocation = getLastLocation(player, destination);
                Location target = lastModeLocation != null
                        ? lastModeLocation
                        : destination.getSpawnLocation();
                if (!player.teleport(target)) {
                    player.sendMessage("§cНе удалось перейти в выбранный режим.");
                    return;
                }
                if (lastModeLocation != null) {
                    player.sendMessage("§aТы возвращён на последнее место выхода в этом режиме.");
                } else {
                    player.sendMessage("§aТы перемещён в обычный мир.");
                }
            }
            return;
        }
        if (event.getWhoClicked() instanceof Player player && isHub(player.getWorld())
                && event.getClickedInventory() == player.getInventory()
                && event.getSlot() == COMPASS_SLOT) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onMenuDrag(InventoryDragEvent event) {
        if (MENU_TITLE.equals(event.getView().getTitle())) event.setCancelled(true);
        else if (event.getWhoClicked() instanceof Player player && isHub(player.getWorld())
                && event.getRawSlots().contains(COMPASS_SLOT)) event.setCancelled(true);
    }

    @EventHandler
    public void onCompassDrop(PlayerDropItemEvent event) {
        if (isHub(event.getPlayer().getWorld())
                && event.getItemDrop().getItemStack().getType() == Material.COMPASS) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onCompassSwap(PlayerSwapHandItemsEvent event) {
        if (isHub(event.getPlayer().getWorld())
                && (event.getMainHandItem().getType() == Material.COMPASS
                || event.getOffHandItem().getType() == Material.COMPASS)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        boolean wasInHub = isHub(event.getFrom());
        boolean isNowInHub = isHub(player.getWorld());

        if (wasInHub == isNowInHub) {
            return;
        }

        if (isNowInHub) {
            // Переход из auth не должен перезаписывать сохранённый инвентарь выживания.
            if (!isAuthWorld(event.getFrom())) {
                saveInventory(player, "survival");
            }
            restoreInventory(player, "hub");
            giveSelectorCompass(player);
            player.setFoodLevel(20);
            player.setSaturation(20.0f);
        } else {
            saveInventory(player, "hub");
            if (!isAuthWorld(player.getWorld())) {
                restoreInventory(player, "survival");
            }
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        if (isHub(event.getPlayer().getWorld())) {
            event.setRespawnLocation(getHubSpawn());
        } else if (isAuthWorld(event.getPlayer().getWorld())) {
            event.setRespawnLocation(getAuthSpawn());
        }
    }

    private void clearPlayerInventory(Player player) {
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        inventory.setArmorContents(new ItemStack[inventory.getArmorContents().length]);
        inventory.setItemInOffHand(new ItemStack(Material.AIR));
        player.setTotalExperience(0);
        player.setLevel(0);
        player.setExp(0.0f);
    }

    private void saveInventory(Player player, String storageName) {
        String path = player.getUniqueId() + "." + storageName;
        PlayerInventory inventory = player.getInventory();

        inventoryData.set(path + ".storage", inventory.getStorageContents());
        inventoryData.set(path + ".armor", inventory.getArmorContents());
        inventoryData.set(path + ".offhand", inventory.getItemInOffHand());
        inventoryData.set(path + ".level", player.getLevel());
        inventoryData.set(path + ".experience", player.getExp());
        inventoryData.set(path + ".total-experience", player.getTotalExperience());

        saveInventoryData();
    }

    private void restoreInventory(Player player, String storageName) {
        String path = player.getUniqueId() + "." + storageName;
        PlayerInventory inventory = player.getInventory();

        inventory.clear();
        inventory.setStorageContents(readItemArray(path + ".storage", inventory.getStorageContents().length));
        inventory.setArmorContents(readItemArray(path + ".armor", inventory.getArmorContents().length));

        Object offhand = inventoryData.get(path + ".offhand");
        inventory.setItemInOffHand(offhand instanceof ItemStack item ? item : new ItemStack(Material.AIR));

        if (!inventoryData.contains(path + ".storage")) {
            player.setTotalExperience(0);
            player.setLevel(0);
            player.setExp(0.0f);
            return;
        }

        player.setTotalExperience(inventoryData.getInt(path + ".total-experience"));
        player.setLevel(inventoryData.getInt(path + ".level"));
        player.setExp((float) Math.max(0.0, Math.min(1.0, inventoryData.getDouble(path + ".experience"))));
    }

    private ItemStack[] readItemArray(String path, int expectedSize) {
        ItemStack[] result = new ItemStack[expectedSize];
        Object stored = inventoryData.get(path);

        if (stored instanceof ItemStack[] items) {
            System.arraycopy(items, 0, result, 0, Math.min(items.length, result.length));
        } else if (stored instanceof List<?> list) {
            for (int i = 0; i < Math.min(list.size(), result.length); i++) {
                if (list.get(i) instanceof ItemStack item) {
                    result[i] = item;
                }
            }
        }

        return result;
    }

    private void saveInventoryData() {
        try {
            inventoryData.save(inventoryFile);
        } catch (IOException exception) {
            getLogger().severe("Не удалось сохранить инвентари: " + exception.getMessage());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (isAuthWorld(event.getBlock().getWorld())) {
            event.setCancelled(true);
            return;
        }
        if (isHub(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (isAuthWorld(event.getBlock().getWorld())) {
            event.setCancelled(true);
            return;
        }
        if (isHub(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (isAuthWorld(event.getBlock().getWorld())) {
            event.setCancelled(true);
            return;
        }
        if (isHub(event.getBlock().getWorld()) && !event.getPlayer().hasPermission("hub.build")) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (isAuthWorld(event.getBlock().getWorld())) {
            event.setCancelled(true);
            return;
        }
        if (isHub(event.getBlock().getWorld()) && !event.getPlayer().hasPermission("hub.build")) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onBlockIgnite(BlockIgniteEvent event) {
        if (isHub(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onBlockBurn(BlockBurnEvent event) {
        if (isHub(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onEntityExplode(EntityExplodeEvent event) {
        if (isHub(event.getLocation().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onBlockExplode(BlockExplodeEvent event) {
        if (isHub(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (isHub(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        if (isHub(event.getLocation().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPlayerDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player
                && (isHub(player.getWorld()) || isAuthWorld(player.getWorld()))) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onFoodChange(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player
                && (isHub(player.getWorld()) || isAuthWorld(player.getWorld()))) {
            event.setCancelled(true);
            player.setFoodLevel(20);
            player.setSaturation(20.0f);
        }
    }

    @EventHandler
    public void onWeatherChange(WeatherChangeEvent event) {
        if (isHub(event.getWorld()) || isAuthWorld(event.getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        if (event.getTo() == null) {
            return;
        }

        if (isAuthWorld(event.getPlayer().getWorld())) {
            // До авторизации игрок может осматриваться, но не может уйти с единственного блока.
            Location from = event.getFrom();
            Location to = event.getTo();
            if (from.getWorld() == to.getWorld()
                    && (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ())) {
                event.setTo(new Location(from.getWorld(), from.getX(), from.getY(), from.getZ(),
                        to.getYaw(), to.getPitch()));
            }
            return;
        }

        if (!isHub(event.getPlayer().getWorld())) {
            return;
        }

        if (structureBuilding) {
            Location from = event.getFrom();
            Location to = event.getTo();
            if (from.getWorld() == to.getWorld()
                    && (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ())) {
                event.setTo(new Location(from.getWorld(), from.getX(), from.getY(), from.getZ(),
                        to.getYaw(), to.getPitch()));
            }
            return;
        }

        if (event.getTo().getY() < 0.0) {
            Location safe = getHubSpawn();
            safe.setYaw(event.getTo().getYaw());
            safe.setPitch(event.getTo().getPitch());
            event.setTo(safe);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("Эту команду может использовать только игрок: /hub");
                return true;
            }
            if (!player.hasPermission("hub.use")) {
                player.sendMessage("§cУ тебя нет прав на использование этой команды.");
                return true;
            }
            if (!isPlayerAuthenticated(player)) {
                player.sendMessage("§cСначала пройди авторизацию.");
                return true;
            }
            player.teleport(getHubSpawn());
            player.sendMessage("§aТы телепортирован в хаб.");
            return true;
        }

        if (args[0].equalsIgnoreCase("expand")) {
            if (!sender.hasPermission("hub.expand")) {
                sender.sendMessage("§cНедостаточно прав. Нужно разрешение hub.expand.");
                return true;
            }
            if (args.length != 2) {
                sender.sendMessage("§eИспользование: /hub expand <радиус>");
                return true;
            }

            int radius;
            try {
                radius = Integer.parseInt(args[1]);
            } catch (NumberFormatException exception) {
                sender.sendMessage("§cРадиус должен быть целым числом.");
                return true;
            }

            if (radius < 1 || radius > maxExpandRadius) {
                sender.sendMessage("§cДопустимый радиус: от 1 до " + maxExpandRadius + ".");
                return true;
            }

            expandPlatform(radius);
            sender.sendMessage("§aПлатформа расширена до размера " + (radius * 2 + 1) + "x" + (radius * 2 + 1) + ".");
            return true;
        }

        if (args[0].equalsIgnoreCase("setspawn")) {
            if (!sender.hasPermission("hub.admin")) {
                sender.sendMessage("§cНедостаточно прав. Нужно разрешение hub.admin.");
                return true;
            }
            if (!(sender instanceof Player player) || !isHub(player.getWorld())) {
                sender.sendMessage("§cЭту команду нужно выполнить игроком, находясь в мире хаба.");
                return true;
            }

            Location location = player.getLocation();
            if (!isSafeHubSpawn(location)) {
                sender.sendMessage("§cЗдесь небезопасно ставить спавн. Встань на твёрдый блок с двумя свободными блоками над ним.");
                return true;
            }
            getConfig().set("spawn.x", location.getX());
            getConfig().set("spawn.y", location.getY());
            getConfig().set("spawn.z", location.getZ());
            getConfig().set("spawn.yaw", location.getYaw());
            getConfig().set("spawn.pitch", location.getPitch());
            saveConfig();
            hubWorld.setSpawnLocation(location);
            player.sendMessage("§aТочка появления хаба сохранена.");
            return true;
        }

        sender.sendMessage("§eКоманды хаба:");
        sender.sendMessage("§7/hub §f— телепортироваться в хаб");
        sender.sendMessage("§7/hub expand <радиус> §f— расширить платформу");
        sender.sendMessage("§7/hub setspawn §f— установить точку появления (админ)");
        return true;
    }

    private void expandPlatform(int radius) {
        int minChunk = Math.floorDiv(-radius, 16);
        int maxChunk = Math.floorDiv(radius, 16);
        for (int chunkX = minChunk; chunkX <= maxChunk; chunkX++) {
            for (int chunkZ = minChunk; chunkZ <= maxChunk; chunkZ++) {
                hubWorld.getChunkAt(chunkX, chunkZ).load(true);
            }
        }

        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                hubWorld.getBlockAt(x, platformY, z).setType(platformMaterial, false);
            }
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("expand", "setspawn").stream()
                    .filter(option -> option.startsWith(args[0].toLowerCase()))
                    .toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("expand")) {
            return List.of("5", "10", "20", "50")
                    .stream()
                    .filter(value -> value.startsWith(args[1]))
                    .toList();
        }
        return Collections.emptyList();
    }

    private static final class VoidGenerator extends ChunkGenerator {
        @Override
        public ChunkData generateChunkData(World world, Random random, int chunkX, int chunkZ, BiomeGrid biome) {
            return createChunkData(world);
        }

        @Override
        public List<BlockPopulator> getDefaultPopulators(World world) {
            return Collections.emptyList();
        }

        @Override public boolean shouldGenerateNoise() { return false; }
        @Override public boolean shouldGenerateSurface() { return false; }
        @Override public boolean shouldGenerateBedrock() { return false; }
        @Override public boolean shouldGenerateCaves() { return false; }
        @Override public boolean shouldGenerateDecorations() { return false; }
        @Override public boolean shouldGenerateMobs() { return false; }
        @Override public boolean shouldGenerateStructures() { return false; }
    }
}