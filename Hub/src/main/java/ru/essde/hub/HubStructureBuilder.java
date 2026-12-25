package ru.essde.hub;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.function.IntConsumer;

/**
 * VOID-хаб огромного размера.
 * Главный остров радиусом 500 блоков с парапетом, четыре закрытых моста-галереи,
 * четыре башни, висячая платформа, сады и угловые острова.
 *
 * Строительство идёт порциями по тикам (BLOCKS_PER_TICK), чтобы сервер не зависал.
 * Полный хаб это несколько миллионов блоков, поэтому на сборку уходит несколько минут.
 *
 * ВАЖНО: build() вызывать из главного потока сервера.
 */
final class HubStructureBuilder {
    // Главный остров
    private static final int ISLAND_RADIUS = 500;
    private static final int PARAPET_INNER = 494;
    private static final int PARAPET_OUTER = 498;
    private static final int GATE_HALF = 6;
    private static final int UNDERSIDE_LAYERS = 10;
    private static final int UNDERSIDE_STEP = 20;

    // Башни и мосты
    private static final int TOWER_DISTANCE = 640;
    private static final int TOWER_HALF = 7;
    private static final int BRIDGE_START = 480;
    private static final int BRIDGE_END = TOWER_DISTANCE - TOWER_HALF;

    // Сады и скамейки
    private static final int GARDEN_DISTANCE = 340;
    private static final int GARDEN_HALF = 10;
    private static final int BENCH_DISTANCE = 300;

    // Висячая платформа
    private static final int DISC_OFFSET = 60;
    private static final int DISC_RADIUS = 150;
    private static final int PILLAR_RADIUS = 110;

    // Угловые острова
    private static final int CORNER_DISTANCE = 820;
    private static final int CORNER_RADIUS = 30;

    // Скорость строительства: сколько операций setType за один тик
    private static final int BLOCKS_PER_TICK = 6000;

    // Маяк вынесен из центральной точки появления игрока.
    private static final int BEACON_OFFSET_X = 0;
    private static final int BEACON_OFFSET_Z = -28;

    private static final Material[] UNDERSIDE = {
            Material.BLACKSTONE, Material.DEEPSLATE_BRICKS,
            Material.POLISHED_BLACKSTONE, Material.COBBLED_DEEPSLATE
    };

    private final World world;
    private final int centerX;
    private final int centerZ;
    private final int baseY;
    private final Deque<Runnable> tasks = new ArrayDeque<>();
    private int opsThisTick;

    private HubStructureBuilder(World world, int centerX, int centerZ, int baseY) {
        this.world = world;
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.baseY = baseY;
    }

    /**
     * Запускает строительство. Метод возвращается сразу, блоки ставятся по тикам.
     * По окончании вызывается onDone (в главном потоке).
     */
    static void build(JavaPlugin plugin, World world, int centerX, int centerZ, int baseY, Runnable onDone) {
        build(plugin, world, centerX, centerZ, baseY, false, onDone);
    }

    static void build(JavaPlugin plugin, World world, int centerX, int centerZ, int baseY,
                      boolean clearPreviousStructure, Runnable onDone) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(onDone, "onDone");
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("HubStructureBuilder.build must run on the main server thread");
        }
        HubStructureBuilder builder = new HubStructureBuilder(world, centerX, centerZ, baseY);
        if (clearPreviousStructure) {
            builder.planPreviousStructureClear();
        }
        builder.planAll();
        builder.start(plugin, onDone);
    }

    /**
     * Очищает область прежнего автоматически созданного VOID-хаба.
     * Задачи выполняются тем же ограничителем операций по тикам.
     */
    private void planPreviousStructureClear() {
        final int horizontalRange = 72;
        final int minY = Math.max(world.getMinHeight(), baseY - 10);
        final int maxY = Math.min(world.getMaxHeight() - 1, baseY + 28);
        rows(-horizontalRange, horizontalRange, x -> {
            for (int z = -horizontalRange; z <= horizontalRange; z++) {
                for (int y = minY; y <= maxY; y++) {
                    world.getBlockAt(centerX + x, y, centerZ + z).setType(Material.AIR, false);
                    opsThisTick++;
                }
            }
        });
    }

    // ------------------------------------------------------------------
    // Планирование задач
    // ------------------------------------------------------------------

    private void planAll() {
        planMainIsland();
        planBridgesAndTowers();
        planGardens();
        planFloatingDisc();
        planCornerIslands();
    }

    /** Ставит по одной задаче на каждую строку (значение x), чтобы не блокировать тик. */
    private void rows(int from, int to, IntConsumer row) {
        for (int i = from; i <= to; i++) {
            final int value = i;
            tasks.add(() -> row.accept(value));
        }
    }

    private void start(JavaPlugin plugin, Runnable onDone) {
        new BukkitRunnable() {
            @Override
            public void run() {
                opsThisTick = 0;
                while (!tasks.isEmpty() && opsThisTick < BLOCKS_PER_TICK) {
                    tasks.poll().run();
                }
                if (tasks.isEmpty()) {
                    cancel();
                    onDone.run();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    // ------------------------------------------------------------------
    // Главный остров
    // ------------------------------------------------------------------

    private void planMainIsland() {
        final int r = ISLAND_RADIUS;
        rows(-r, r, x -> {
            for (int z = -r; z <= r; z++) {
                int d = x * x + z * z;
                if (d > r * r) continue;
                set(x, baseY, z, floorAt(x, z, d));
                set(x, baseY - 1, z, Material.POLISHED_BLACKSTONE_BRICKS);
            }
        });

        for (int layer = 1; layer <= UNDERSIDE_LAYERS; layer++) {
            planUnderLayer(layer);
        }

        planParapet();
        tasks.add(this::buildCentralPlaza);
    }

    private Material floorAt(int x, int z, int d) {
        if (d >= 460 * 460) {
            return ((x + z) & 1) == 0 ? Material.POLISHED_BLACKSTONE_BRICKS : Material.POLISHED_BASALT;
        }
        if (d >= 440 * 440 && ((x - z) & 3) == 0) {
            return Material.CYAN_TERRACOTTA;
        }
        if (d >= 90 * 90 && d <= 100 * 100) {
            return Material.DARK_PRISMARINE;
        }
        if (((x + z) & 3) == 0) {
            return Material.POLISHED_BASALT;
        }
        return Material.DEEPSLATE_TILES;
    }

    /** Сплошная подводная часть слоями, чтобы под островом не было пустоты. */
    private void planUnderLayer(int layer) {
        final int radius = ISLAND_RADIUS - layer * UNDERSIDE_STEP;
        final int r2 = radius * radius;
        final int y = baseY - layer - 1;
        final Material material = UNDERSIDE[(layer - 1) % UNDERSIDE.length];
        rows(-radius, radius, x -> {
            for (int z = -radius; z <= radius; z++) {
                if (x * x + z * z <= r2) set(x, y, z, material);
            }
        });
    }

    /** Сплошной парапет высотой 4 по краю острова, разрыв только у въездов на мосты. */
    private void planParapet() {
        final int inner = PARAPET_INNER * PARAPET_INNER;
        final int outer = PARAPET_OUTER * PARAPET_OUTER;
        rows(-PARAPET_OUTER, PARAPET_OUTER, x -> {
            for (int z = -PARAPET_OUTER; z <= PARAPET_OUTER; z++) {
                int d = x * x + z * z;
                if (d < inner || d > outer || isGate(x, z)) continue;
                for (int h = 1; h <= 3; h++) {
                    set(x, baseY + h, z, Material.POLISHED_BLACKSTONE_BRICKS);
                }
                Material top = Math.floorMod(x + z, 8) == 0 ? Material.SEA_LANTERN : Material.POLISHED_BLACKSTONE_BRICKS;
                set(x, baseY + 4, z, top);
            }
        });
    }

    /** Въезд на мост: полоса шириной 13 блоков, где парапета нет. */
    private boolean isGate(int x, int z) {
        return Math.min(Math.abs(x), Math.abs(z)) <= GATE_HALF;
    }

    /** Центральная площадь: стрелка из циана и маяк в центре. */
    private void buildCentralPlaza() {
        for (int step = 0; step <= 7; step++) {
            int side = 7 - step;
            set(-side, baseY, -4 + step, Material.CYAN_CONCRETE);
            set(side, baseY, -4 + step, Material.CYAN_CONCRETE);
        }
        set(0, baseY, 4, Material.SEA_LANTERN);
        set(0, baseY, 5, Material.CYAN_CONCRETE);

        set(BEACON_OFFSET_X, baseY, BEACON_OFFSET_Z, Material.CYAN_CONCRETE);
        for (int height = 1; height <= 3; height++) {
            set(BEACON_OFFSET_X, baseY + height, BEACON_OFFSET_Z, Material.POLISHED_BLACKSTONE_BRICKS);
        }
        set(BEACON_OFFSET_X, baseY + 4, BEACON_OFFSET_Z, Material.SEA_LANTERN);
        set(BEACON_OFFSET_X, baseY + 5, BEACON_OFFSET_Z, Material.CYAN_STAINED_GLASS);
    }

    // ------------------------------------------------------------------
    // Мосты и башни
    // ------------------------------------------------------------------

    private void planBridgesAndTowers() {
        tasks.add(() -> buildBridge(0, -1));
        tasks.add(() -> buildBridge(0, 1));
        tasks.add(() -> buildBridge(-1, 0));
        tasks.add(() -> buildBridge(1, 0));
        tasks.add(() -> buildTower(0, -TOWER_DISTANCE, 0, 1));
        tasks.add(() -> buildTower(0, TOWER_DISTANCE, 0, -1));
        tasks.add(() -> buildTower(-TOWER_DISTANCE, 0, 1, 0));
        tasks.add(() -> buildTower(TOWER_DISTANCE, 0, -1, 0));
    }

    /** Мост-галерея: закрытые боковые стены, крыша и днище, фонари под крышей. */
    private void buildBridge(int directionX, int directionZ) {
        for (int distance = BRIDGE_START; distance <= BRIDGE_END; distance++) {
            for (int width = -GATE_HALF; width <= GATE_HALF; width++) {
                int x = directionX != 0 ? directionX * distance : width;
                int z = directionZ != 0 ? directionZ * distance : width;

                Material path = width == 0 ? Material.POLISHED_DEEPSLATE
                        : ((distance + width) & 3) == 0 ? Material.CYAN_TERRACOTTA : Material.DEEPSLATE_TILES;
                set(x, baseY, z, path);
                set(x, baseY - 1, z, Material.POLISHED_BLACKSTONE_BRICKS);
                set(x, baseY + 4, z, Material.DEEPSLATE_BRICKS);

                if (Math.abs(width) == GATE_HALF) {
                    for (int h = 1; h <= 3; h++) {
                        set(x, baseY + h, z, Material.POLISHED_BLACKSTONE_BRICKS);
                    }
                } else if (width == 0 && distance % 4 == 1) {
                    set(x, baseY + 3, z, Material.SEA_LANTERN);
                }
            }
        }
    }

    /**
     * Башня 15x15: закрытый первый ярус, крыша, второй ярус 9x9 и шпиль.
     * Проём входа шириной 13 блоков, чтобы галерея полностью открывалась в башню.
     */
    private void buildTower(int towerX, int towerZ, int inwardX, int inwardZ) {
        final int h = TOWER_HALF;

        for (int x = -h; x <= h; x++) {
            for (int z = -h; z <= h; z++) {
                int ax = Math.abs(x);
                int az = Math.abs(z);
                boolean edge = ax == h || az == h;
                boolean corner = ax == h && az == h;

                set(towerX + x, baseY, towerZ + z, Material.POLISHED_BLACKSTONE_BRICKS);
                set(towerX + x, baseY + 17, towerZ + z, Material.DEEPSLATE_BRICKS);
                if (!edge) continue;

                for (int y = 1; y <= 16; y++) {
                    if (isTowerDoor(x, z, inwardX, inwardZ) && y <= 3) continue;
                    Material wall;
                    if (corner) {
                        wall = Material.POLISHED_BLACKSTONE;
                    } else if (y >= 5 && y <= 8 && isWindowSpot(x, z, h)) {
                        wall = Material.LIGHT_BLUE_STAINED_GLASS;
                    } else {
                        wall = Material.POLISHED_BLACKSTONE_BRICKS;
                    }
                    set(towerX + x, baseY + y, towerZ + z, wall);
                }
            }
        }

        for (int lx : new int[]{-4, 4}) {
            for (int lz : new int[]{-4, 4}) {
                set(towerX + lx, baseY + 16, towerZ + lz, Material.SEA_LANTERN);
            }
        }

        // Второй ярус 9x9 на закрытой крыше первого.
        final int t = 4;
        for (int x = -t; x <= t; x++) {
            for (int z = -t; z <= t; z++) {
                boolean edge = Math.abs(x) == t || Math.abs(z) == t;
                if (edge) {
                    for (int y = 18; y <= 26; y++) {
                        boolean window = y >= 20 && y <= 23 && isWindowSpot(x, z, t);
                        set(towerX + x, baseY + y, towerZ + z,
                                window ? Material.CYAN_STAINED_GLASS : Material.DEEPSLATE_BRICKS);
                    }
                }
                set(towerX + x, baseY + 27, towerZ + z, Material.POLISHED_BLACKSTONE);
            }
        }

        for (int cx : new int[]{-t, t}) {
            for (int cz : new int[]{-t, t}) {
                for (int y = 28; y <= 30; y++) {
                    set(towerX + cx, baseY + y, towerZ + cz, Material.POLISHED_BLACKSTONE_BRICKS);
                }
            }
        }
        for (int y = 28; y <= 31; y++) {
            set(towerX, baseY + y, towerZ, Material.POLISHED_BLACKSTONE_BRICKS);
        }
        set(towerX, baseY + 32, towerZ, Material.SEA_LANTERN);
        set(towerX, baseY + 33, towerZ, Material.CYAN_STAINED_GLASS);
    }

    private boolean isWindowSpot(int x, int z, int half) {
        return (x == 0 && Math.abs(z) == half) || (z == 0 && Math.abs(x) == half);
    }

    private boolean isTowerDoor(int x, int z, int inwardX, int inwardZ) {
        return (inwardX != 0 && x == inwardX * TOWER_HALF && Math.abs(z) <= GATE_HALF)
                || (inwardZ != 0 && z == inwardZ * TOWER_HALF && Math.abs(x) <= GATE_HALF);
    }

    // ------------------------------------------------------------------
    // Сады и скамейки
    // ------------------------------------------------------------------

    private void planGardens() {
        tasks.add(() -> buildGarden(-GARDEN_DISTANCE, -GARDEN_DISTANCE));
        tasks.add(() -> buildGarden(GARDEN_DISTANCE, -GARDEN_DISTANCE));
        tasks.add(() -> buildGarden(-GARDEN_DISTANCE, GARDEN_DISTANCE));
        tasks.add(() -> buildGarden(GARDEN_DISTANCE, GARDEN_DISTANCE));
        tasks.add(() -> buildBench(-BENCH_DISTANCE, 0));
        tasks.add(() -> buildBench(BENCH_DISTANCE, 0));
        tasks.add(() -> buildBench(0, -BENCH_DISTANCE));
        tasks.add(() -> buildBench(0, BENCH_DISTANCE));
    }

    private void buildGarden(int x, int z) {
        for (int dx = -GARDEN_HALF; dx <= GARDEN_HALF; dx++) {
            for (int dz = -GARDEN_HALF; dz <= GARDEN_HALF; dz++) {
                boolean edge = Math.abs(dx) == GARDEN_HALF || Math.abs(dz) == GARDEN_HALF;
                set(x + dx, baseY, z + dz, edge ? Material.POLISHED_BLACKSTONE_BRICKS : Material.MOSS_BLOCK);
            }
        }
        for (int height = 1; height <= 12; height++) {
            set(x, baseY + height, z, Material.DARK_OAK_LOG);
        }
        for (int height = 9; height <= 14; height++) {
            int radius = height >= 13 ? 3 : 5;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx * dx + dz * dz > radius * radius + 1) continue;
                    boolean trunk = dx == 0 && dz == 0 && height <= 12;
                    if (!trunk) setLeaves(x + dx, baseY + height, z + dz);
                }
            }
        }
        set(x + 6, baseY + 1, z + 6, Material.SEA_LANTERN);
        set(x - 6, baseY + 1, z - 6, Material.SEA_LANTERN);
    }

    private void buildBench(int x, int z) {
        set(x, baseY + 1, z, Material.DARK_OAK_SLAB);
        set(x - 1, baseY + 1, z, Material.DARK_OAK_SLAB);
        set(x + 1, baseY + 1, z, Material.DARK_OAK_SLAB);
        set(x - 2, baseY + 1, z, Material.POLISHED_BLACKSTONE_BRICKS);
        set(x + 2, baseY + 1, z, Material.POLISHED_BLACKSTONE_BRICKS);
    }

    // ------------------------------------------------------------------
    // Висячая платформа
    // ------------------------------------------------------------------

    /** Сплошной диск радиусом 150 на высоте 60, держится на колоннах с острова. */
    private void planFloatingDisc() {
        final int discY = baseY + DISC_OFFSET;
        final int r = DISC_RADIUS;
        final int inner = (r - 2) * (r - 2);
        final int outer = r * r;

        rows(-r, r, x -> {
            for (int z = -r; z <= r; z++) {
                int d = x * x + z * z;
                if (d > outer) continue;
                if (d >= inner) {
                    set(x, discY, z, ((x + z) & 1) == 0 ? Material.CYAN_TERRACOTTA : Material.POLISHED_BLACKSTONE_BRICKS);
                    set(x, discY + 1, z, Math.floorMod(x + z, 8) == 0
                            ? Material.SEA_LANTERN : Material.POLISHED_BLACKSTONE_BRICKS);
                } else {
                    set(x, discY, z, ((x + z) & 3) == 0 ? Material.POLISHED_BASALT : Material.DEEPSLATE_TILES);
                }
            }
        });

        tasks.add(() -> {
            for (int k = 0; k < 12; k++) {
                double angle = Math.toRadians(k * 30.0);
                int px = (int) Math.round(PILLAR_RADIUS * Math.cos(angle));
                int pz = (int) Math.round(PILLAR_RADIUS * Math.sin(angle));
                for (int y = 1; y < DISC_OFFSET; y++) {
                    Material m = Math.floorMod(y, 6) == 0 ? Material.SEA_LANTERN : Material.POLISHED_BLACKSTONE_BRICKS;
                    set(px, baseY + y, pz, m);
                }
            }
        });
    }

    // ------------------------------------------------------------------
    // Угловые острова
    // ------------------------------------------------------------------

    private void planCornerIslands() {
        tasks.add(() -> buildCornerIsland(-CORNER_DISTANCE, -CORNER_DISTANCE));
        tasks.add(() -> buildCornerIsland(CORNER_DISTANCE, -CORNER_DISTANCE));
        tasks.add(() -> buildCornerIsland(-CORNER_DISTANCE, CORNER_DISTANCE));
        tasks.add(() -> buildCornerIsland(CORNER_DISTANCE, CORNER_DISTANCE));
    }

    private void buildCornerIsland(int x, int z) {
        final int islandY = baseY + 12;
        final int r2 = CORNER_RADIUS * CORNER_RADIUS;

        for (int dx = -CORNER_RADIUS; dx <= CORNER_RADIUS; dx++) {
            for (int dz = -CORNER_RADIUS; dz <= CORNER_RADIUS; dz++) {
                int d = dx * dx + dz * dz;
                if (d > r2) continue;
                set(x + dx, islandY, z + dz, Material.MOSS_BLOCK);
                set(x + dx, islandY - 1, z + dz, Material.BLACKSTONE);
                if (d < (CORNER_RADIUS - 8) * (CORNER_RADIUS - 8)) {
                    set(x + dx, islandY - 2, z + dz, Material.COBBLED_DEEPSLATE);
                }
            }
        }

        for (int height = 1; height <= 20; height++) {
            set(x, islandY + height, z, Material.DARK_OAK_LOG);
        }
        for (int height = 14; height <= 24; height++) {
            int radius = height >= 22 ? 4 : 7;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx * dx + dz * dz > radius * radius + 1) continue;
                    boolean trunk = dx == 0 && dz == 0 && height <= 20;
                    if (!trunk) setLeaves(x + dx, islandY + height, z + dz);
                }
            }
        }
        set(x, islandY + 25, z, Material.SEA_LANTERN);
    }

    // ------------------------------------------------------------------
    // Низкоуровневые операции
    // ------------------------------------------------------------------

    private void set(int relativeX, int y, int relativeZ, Material material) {
        world.getBlockAt(centerX + relativeX, y, centerZ + relativeZ).setType(material, false);
        opsThisTick++;
    }

    /** Листва с persistent=true, иначе без бревна рядом она опадает через случайные тики. */
    private void setLeaves(int relativeX, int y, int relativeZ) {
        Leaves leaves = (Leaves) Material.DARK_OAK_LEAVES.createBlockData();
        leaves.setPersistent(true);
        world.getBlockAt(centerX + relativeX, y, centerZ + relativeZ).setBlockData(leaves, false);
        opsThisTick++;
    }
}