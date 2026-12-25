package ru.essde.hub;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.type.Leaves;

import java.util.Objects;

/**
 * Строит постоянный VOID-хаб на острове в отдельном мире плагина.
 * Палитра: тёмный камень + циановая подсветка.
 *
 * ВАЖНО: метод build() должен вызываться только из главного потока сервера,
 * иначе Bukkit API выбросит исключение или приведёт к порче мира.
 */
final class HubStructureBuilder {
    // Horizontal scaling expands the layout by 50% while preserving a solid floor.
    private static final double HORIZONTAL_SCALE = 1.5;
    private static final double VERTICAL_SCALE = 1.25;
    private static final int ISLAND_RADIUS = 28;
    private static final int TOWER_DISTANCE = 39;
    private static final int CHUNK_LOAD_RANGE = 76;
    private static final int LEGACY_CLEAR_RANGE = 48;
    private static final int BEACON_OFFSET_X = 0;
    private static final int BEACON_OFFSET_Z = -18;

    private final World world;
    private final int centerX;
    private final int centerZ;
    private final int baseY;

    private HubStructureBuilder(World world, int centerX, int centerZ, int baseY) {
        this.world = world;
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.baseY = baseY;
    }

    static void clearPreviousStructure(World world, int centerX, int centerZ, int baseY) {
        Objects.requireNonNull(world, "world");
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("HubStructureBuilder.clearPreviousStructure must run on the main server thread");
        }

        int minChunkX = (centerX - LEGACY_CLEAR_RANGE) >> 4;
        int maxChunkX = (centerX + LEGACY_CLEAR_RANGE) >> 4;
        int minChunkZ = (centerZ - LEGACY_CLEAR_RANGE) >> 4;
        int maxChunkZ = (centerZ + LEGACY_CLEAR_RANGE) >> 4;
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                world.getChunkAt(chunkX, chunkZ);
            }
        }

        // The v1 generator occupied only this bounded area. Clear it before placing v2.
        int minY = Math.max(world.getMinHeight(), baseY - 7);
        int maxY = Math.min(world.getMaxHeight() - 1, baseY + 22);
        for (int x = -LEGACY_CLEAR_RANGE; x <= LEGACY_CLEAR_RANGE; x++) {
            for (int z = -LEGACY_CLEAR_RANGE; z <= LEGACY_CLEAR_RANGE; z++) {
                for (int y = minY; y <= maxY; y++) {
                    world.getBlockAt(centerX + x, y, centerZ + z).setType(Material.AIR, false);
                }
            }
        }
    }

    static void build(World world, int centerX, int centerZ, int baseY) {
        Objects.requireNonNull(world, "world");
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("HubStructureBuilder.build must run on the main server thread");
        }
        HubStructureBuilder builder = new HubStructureBuilder(world, centerX, centerZ, baseY);
        builder.loadBuildChunks();
        builder.buildMainIsland();
        builder.buildCentralBeacon();
        builder.buildBridgesAndTowers();
        builder.buildGardens();
        builder.buildFloatingRing();
        builder.buildCornerIslands();
    }

    private void loadBuildChunks() {
        int minChunkX = (centerX - CHUNK_LOAD_RANGE) >> 4;
        int maxChunkX = (centerX + CHUNK_LOAD_RANGE) >> 4;
        int minChunkZ = (centerZ - CHUNK_LOAD_RANGE) >> 4;
        int maxChunkZ = (centerZ + CHUNK_LOAD_RANGE) >> 4;

        // getChunkAt() already loads the chunk synchronously, so no extra load() call is needed.
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                world.getChunkAt(chunkX, chunkZ);
            }
        }
    }

    private void buildMainIsland() {
        for (int x = -ISLAND_RADIUS; x <= ISLAND_RADIUS; x++) {
            for (int z = -ISLAND_RADIUS; z <= ISLAND_RADIUS; z++) {
                int distanceSquared = x * x + z * z;
                if (distanceSquared > ISLAND_RADIUS * ISLAND_RADIUS) continue;

                Material floor;
                if (distanceSquared >= 25 * 25) {
                    floor = ((x + z) & 1) == 0 ? Material.POLISHED_BLACKSTONE_BRICKS : Material.POLISHED_BASALT;
                } else if (distanceSquared >= 22 * 22 && ((x - z) & 3) == 0) {
                    floor = Material.CYAN_TERRACOTTA;
                } else if (distanceSquared >= 9 * 9 && distanceSquared <= 10 * 10) {
                    floor = Material.DARK_PRISMARINE;
                } else if (((x + z) & 3) == 0) {
                    floor = Material.POLISHED_BASALT;
                } else {
                    floor = Material.DEEPSLATE_TILES;
                }

                set(x, baseY, z, floor);
                set(x, baseY - 1, z, Material.POLISHED_BLACKSTONE_BRICKS);
            }
        }

        // Подводная часть острова: каждый слой меньше предыдущего, поэтому остров выглядит «сужающимся вниз».
        Material[] underside = {
                Material.BLACKSTONE, Material.DEEPSLATE_BRICKS, Material.POLISHED_BLACKSTONE,
                Material.COBBLED_DEEPSLATE, Material.BLACKSTONE
        };
        for (int layer = 1; layer <= underside.length; layer++) {
            fillCircle(layer, ISLAND_RADIUS - layer * 3, underside[layer - 1]);
        }

        // Ограждение по краю острова (кроме въездов на мосты).
        for (int x = -ISLAND_RADIUS; x <= ISLAND_RADIUS; x++) {
            for (int z = -ISLAND_RADIUS; z <= ISLAND_RADIUS; z++) {
                int distanceSquared = x * x + z * z;
                if (distanceSquared < 26 * 26 || distanceSquared > ISLAND_RADIUS * ISLAND_RADIUS) continue;
                if (isBridgeOpening(x, z)) continue;
                Material rail = ((x + z) & 3) == 0 ? Material.SEA_LANTERN : Material.POLISHED_BLACKSTONE_BRICKS;
                set(x, baseY + 1, z, rail);
            }
        }

        // Циановая «стрелка» к южной части острова.
        for (int step = 0; step <= 7; step++) {
            int side = 7 - step;
            set(-side, baseY, -4 + step, Material.CYAN_CONCRETE);
            set(side, baseY, -4 + step, Material.CYAN_CONCRETE);
        }
        set(0, baseY, 4, Material.SEA_LANTERN);
        set(0, baseY, 5, Material.CYAN_CONCRETE);
    }

    /**
     * Центральный маяк: небольшой постамент с фонарём наверху.
     * Стоит в центре острова и служит ориентиром, виден с мостов и башен.
     */
    private void buildCentralBeacon() {
        // Move the decorative beacon away from the exact spawn block (center of the island).
        int x = BEACON_OFFSET_X;
        int z = BEACON_OFFSET_Z;
        set(x, baseY, z, Material.CYAN_CONCRETE);
        for (int height = 1; height <= 3; height++) {
            set(x, baseY + height, z, Material.POLISHED_BLACKSTONE_BRICKS);
        }
        set(x, baseY + 4, z, Material.SEA_LANTERN);
        set(x, baseY + 5, z, Material.CYAN_STAINED_GLASS);
    }

    private boolean isBridgeOpening(int x, int z) {
        return (Math.abs(x) <= 4 && Math.abs(z) >= 25)
                || (Math.abs(z) <= 4 && Math.abs(x) >= 25);
    }

    private void buildBridgesAndTowers() {
        buildBridge(0, -1);
        buildBridge(0, 1);
        buildBridge(-1, 0);
        buildBridge(1, 0);
        buildTower(0, -TOWER_DISTANCE, 0, 1);
        buildTower(0, TOWER_DISTANCE, 0, -1);
        buildTower(-TOWER_DISTANCE, 0, 1, 0);
        buildTower(TOWER_DISTANCE, 0, -1, 0);
    }

    private void buildBridge(int directionX, int directionZ) {
        for (int distance = 25; distance <= 34; distance++) {
            for (int width = -4; width <= 4; width++) {
                int x = directionX != 0 ? directionX * distance : width;
                int z = directionZ != 0 ? directionZ * distance : width;
                Material path = Math.abs(width) == 0 ? Material.POLISHED_DEEPSLATE
                        : ((distance + width) & 3) == 0 ? Material.CYAN_TERRACOTTA : Material.DEEPSLATE_TILES;
                set(x, baseY, z, path);
                if (Math.abs(width) == 4) {
                    set(x, baseY + 1, z, Material.POLISHED_BLACKSTONE_BRICKS);
                    if (distance % 4 == 1) set(x, baseY + 2, z, Material.SEA_LANTERN);
                }
            }
            if (distance % 4 == 1) {
                int lampX = directionX != 0 ? directionX * distance : 0;
                int lampZ = directionZ != 0 ? directionZ * distance : 0;
                set(lampX, baseY + 1, lampZ, Material.SEA_LANTERN);
            }
        }
    }

    private void buildTower(int towerX, int towerZ, int inwardX, int inwardZ) {
        // Нижний ярус: стены высотой 8 с дверью и окнами.
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                set(towerX + x, baseY, towerZ + z, Material.POLISHED_BLACKSTONE_BRICKS);
                boolean edge = Math.abs(x) == 5 || Math.abs(z) == 5;
                if (!edge) continue;
                for (int height = 1; height <= 8; height++) {
                    boolean corner = Math.abs(x) == 5 && Math.abs(z) == 5;
                    boolean doorway = isTowerDoor(x, z, inwardX, inwardZ) && height <= 3;
                    if (doorway) continue;
                    boolean window = !corner && height >= 3 && height <= 6
                            && ((x == 0 && Math.abs(z) == 5) || (z == 0 && Math.abs(x) == 5));
                    Material wall = corner ? Material.POLISHED_BLACKSTONE
                            : window ? Material.LIGHT_BLUE_STAINED_GLASS : Material.POLISHED_BLACKSTONE_BRICKS;
                    set(towerX + x, baseY + height, towerZ + z, wall);
                }
            }
        }

        // Верхний ярус.
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                if (Math.abs(x) == 4 || Math.abs(z) == 4) {
                    set(towerX + x, baseY + 9, towerZ + z, Material.POLISHED_BLACKSTONE);
                    for (int height = 10; height <= 14; height++) {
                        boolean window = height >= 11 && height <= 13
                                && ((x == 0 && Math.abs(z) == 4) || (z == 0 && Math.abs(x) == 4));
                        set(towerX + x, baseY + height, towerZ + z,
                                window ? Material.CYAN_STAINED_GLASS : Material.DEEPSLATE_BRICKS);
                    }
                }
            }
        }

        // Кольцевая крыша в несколько слоёв.
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                if (Math.max(Math.abs(x), Math.abs(z)) == 5)
                    set(towerX + x, baseY + 15, towerZ + z, Material.POLISHED_BLACKSTONE_BRICKS);
                if (Math.max(Math.abs(x), Math.abs(z)) == 3)
                    set(towerX + x, baseY + 16, towerZ + z, Material.BLACKSTONE);
                if (Math.max(Math.abs(x), Math.abs(z)) == 2)
                    set(towerX + x, baseY + 17, towerZ + z, Material.POLISHED_BLACKSTONE);
            }
        }

        // Угловые колонны-шпили.
        for (int height = 15; height <= 19; height++) {
            for (int cornerX : new int[]{-5, 5}) {
                for (int cornerZ : new int[]{-5, 5}) {
                    set(towerX + cornerX, baseY + height, towerZ + cornerZ,
                            height == 18 ? Material.SEA_LANTERN : Material.POLISHED_BLACKSTONE_BRICKS);
                }
            }
        }

        // Центральная опора от земли до кристалла: без неё кристалл висел в воздухе.
        for (int height = 1; height <= 17; height++) {
            set(towerX, baseY + height, towerZ, Material.POLISHED_BLACKSTONE_BRICKS);
        }
        set(towerX, baseY + 18, towerZ, Material.SEA_LANTERN);
        set(towerX, baseY + 19, towerZ, Material.CYAN_STAINED_GLASS);
    }

    private boolean isTowerDoor(int x, int z, int inwardX, int inwardZ) {
        return (inwardX != 0 && x == inwardX * 5 && z == 0)
                || (inwardZ != 0 && z == inwardZ * 5 && x == 0);
    }

    private void buildGardens() {
        buildGarden(-15, -15);
        buildGarden(15, -15);
        buildGarden(-15, 15);
        buildGarden(15, 15);
        buildBench(-11, 0);
        buildBench(11, 0);
        buildBench(0, -11);
        buildBench(0, 11);
    }

    private void buildGarden(int x, int z) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                boolean edge = Math.abs(dx) == 4 || Math.abs(dz) == 4;
                set(x + dx, baseY, z + dz, edge ? Material.POLISHED_BLACKSTONE_BRICKS : Material.MOSS_BLOCK);
            }
        }
        for (int height = 1; height <= 6; height++) set(x, baseY + height, z, Material.DARK_OAK_LOG);
        for (int height = 4; height <= 8; height++) {
            int radius = height >= 7 ? 2 : 3;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx * dx + dz * dz > radius * radius + 1) continue;
                    // Не перекрываем ствол листвой, иначе он виден только до 3-го блока.
                    boolean trunk = dx == 0 && dz == 0 && height <= 6;
                    if (!trunk) setLeaves(x + dx, baseY + height, z + dz);
                }
            }
        }
        set(x + 3, baseY + 1, z + 3, Material.SEA_LANTERN);
        set(x - 3, baseY + 1, z - 3, Material.SEA_LANTERN);
    }

    private void buildBench(int x, int z) {
        set(x, baseY + 1, z, Material.DARK_OAK_SLAB);
        set(x - 1, baseY + 1, z, Material.DARK_OAK_SLAB);
        set(x + 1, baseY + 1, z, Material.DARK_OAK_SLAB);
        set(x - 2, baseY + 1, z, Material.POLISHED_BLACKSTONE_BRICKS);
        set(x + 2, baseY + 1, z, Material.POLISHED_BLACKSTONE_BRICKS);
    }

    private void buildFloatingRing() {
        int ringY = baseY + 16;
        for (int x = -11; x <= 11; x++) {
            for (int z = -11; z <= 11; z++) {
                int distanceSquared = x * x + z * z;
                // Стеклянная «вода» между радиусами 8 и 10, раньше был пустой зазор на 9–10.
                if (distanceSquared >= 8 * 8 && distanceSquared < 10 * 10) {
                    set(x, ringY, z, Material.CYAN_STAINED_GLASS);
                } else if (distanceSquared >= 10 * 10 && distanceSquared <= 11 * 11) {
                    set(x, ringY, z, ((x + z) & 3) == 0
                            ? Material.SEA_LANTERN : Material.POLISHED_BLACKSTONE_BRICKS);
                }
            }
        }
        for (int[] point : new int[][]{{0, -10}, {0, 10}, {-10, 0}, {10, 0}}) {
            for (int height = 3; height < 16; height++) {
                set(point[0], baseY + height, point[1],
                        height % 4 == 0 ? Material.SEA_LANTERN : Material.CHAIN);
            }
        }
    }

    private void buildCornerIslands() {
        buildCornerIsland(-42, -42);
        buildCornerIsland(42, -42);
        buildCornerIsland(-42, 42);
        buildCornerIsland(42, 42);
    }

    private void buildCornerIsland(int x, int z) {
        int islandY = baseY + 10;
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                if (dx * dx + dz * dz <= 16) {
                    set(x + dx, islandY, z + dz, Material.MOSS_BLOCK);
                    if (dx * dx + dz * dz >= 10) set(x + dx, islandY - 1, z + dz, Material.BLACKSTONE);
                }
            }
        }
        for (int height = 1; height <= 4; height++) set(x, islandY + height, z, Material.DARK_OAK_LOG);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx * dx + dz * dz <= 5) {
                    // Ствол на уровне +4 не перекрываем листвой.
                    if (!(dx == 0 && dz == 0)) setLeaves(x + dx, islandY + 4, z + dz);
                    setLeaves(x + dx, islandY + 5, z + dz);
                }
            }
        }
        set(x, islandY + 6, z, Material.SEA_LANTERN);
    }

    private void fillCircle(int layer, int radius, Material material) {
        int y = baseY - layer - 1;
        int radiusSquared = radius * radius;
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                if (x * x + z * z <= radiusSquared) set(x, y, z, material);
            }
        }
    }

    private void set(int relativeX, int y, int relativeZ, Material material) {
        // Rasterize each original block into a contiguous scaled cuboid. This keeps the
        // enlarged island and bridges solid instead of leaving gaps between scaled points.
        int minX = (int) Math.floor(relativeX * HORIZONTAL_SCALE);
        int maxX = (int) Math.floor((relativeX + 1) * HORIZONTAL_SCALE) - 1;
        int minZ = (int) Math.floor(relativeZ * HORIZONTAL_SCALE);
        int maxZ = (int) Math.floor((relativeZ + 1) * HORIZONTAL_SCALE) - 1;

        int relativeY = y - baseY;
        int minY = baseY + (int) Math.floor(relativeY * VERTICAL_SCALE);
        int maxY = baseY + (int) Math.floor((relativeY + 1) * VERTICAL_SCALE) - 1;

        for (int blockX = minX; blockX <= maxX; blockX++) {
            for (int blockY = minY; blockY <= maxY; blockY++) {
                for (int blockZ = minZ; blockZ <= maxZ; blockZ++) {
                    world.getBlockAt(centerX + blockX, blockY, centerZ + blockZ).setType(material, false);
                }
            }
        }
    }

    /**
     * Листва с persistent=true: иначе без бревна рядом она опадает через случайные тики.
     */
    private void setLeaves(int relativeX, int y, int relativeZ) {
        int minX = (int) Math.floor(relativeX * HORIZONTAL_SCALE);
        int maxX = (int) Math.floor((relativeX + 1) * HORIZONTAL_SCALE) - 1;
        int minZ = (int) Math.floor(relativeZ * HORIZONTAL_SCALE);
        int maxZ = (int) Math.floor((relativeZ + 1) * HORIZONTAL_SCALE) - 1;
        int relativeY = y - baseY;
        int minY = baseY + (int) Math.floor(relativeY * VERTICAL_SCALE);
        int maxY = baseY + (int) Math.floor((relativeY + 1) * VERTICAL_SCALE) - 1;

        for (int blockX = minX; blockX <= maxX; blockX++) {
            for (int blockY = minY; blockY <= maxY; blockY++) {
                for (int blockZ = minZ; blockZ <= maxZ; blockZ++) {
                    Leaves leaves = (Leaves) Material.DARK_OAK_LEAVES.createBlockData();
                    leaves.setPersistent(true);
                    world.getBlockAt(centerX + blockX, blockY, centerZ + blockZ).setBlockData(leaves, false);
                }
            }
        }
    }
}