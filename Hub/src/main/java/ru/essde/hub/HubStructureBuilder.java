package ru.essde.hub;

import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Location;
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
 * Хаб: круглый площадь радиусом 62, вокруг горный хребет высотой до 80 блоков.
 * Спавн в центре. Четыре прямые дороги ведут к четырём павильонам разного цвета:
 * север красный, восток жёлтый, юг зелёный, запад фиолетовый.
 */
final class HubStructureBuilder {
    private static final int RADIUS = 64;
    private static final int MOUNTAIN_INNER = 62;
    private static final int MOUNTAIN_OUTER = 100;
    private static final int MOUNTAIN_MAX = 80;
    private static final int SPAWN_RADIUS = 9;
    private static final int PATH_HALF = 3;
    private static final int PAVILION_DISTANCE = 44;
    private static final int PAVILION_HALF = 6;
    private static final int TREE_OFFSET = 28;
    private static final int BLOCKS_PER_TICK = 1200;
    private static final int CHUNKS_PER_TICK = 6;

    private final World world;
    private final int centerX;
    private final int centerZ;
    private final int baseY;
    private final Deque<Runnable> tasks = new ArrayDeque<>();
    private final Deque<Runnable> blockWrites = new ArrayDeque<>();
    private final Deque<long[]> chunksToLoad = new ArrayDeque<>();
    private int ops;

    private HubStructureBuilder(World world, int centerX, int centerZ, int baseY) {
        this.world = world;
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.baseY = baseY;
    }

    /** Точка спавна: центр острова, взгляд на север. */
    static Location spawnLocation(World world, int centerX, int centerZ, int baseY) {
        return new Location(world, centerX + 0.5, baseY + 1, centerZ + 0.5, 180f, 0f);
    }

    static void build(JavaPlugin plugin, World world, int centerX, int centerZ, int baseY, Runnable onDone) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(onDone, "onDone");
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("HubStructureBuilder.build must run on the main server thread");
        }
        HubStructureBuilder builder = new HubStructureBuilder(world, centerX, centerZ, baseY);
        builder.plan();
        builder.planChunks();
        builder.start(plugin, onDone);
    }

    /** Загружаем все чанки области хаба небольшими порциями до установки блоков. */
    private void planChunks() {
        int minChunkX = Math.floorDiv(centerX - MOUNTAIN_OUTER, 16);
        int maxChunkX = Math.floorDiv(centerX + MOUNTAIN_OUTER, 16);
        int minChunkZ = Math.floorDiv(centerZ - MOUNTAIN_OUTER, 16);
        int maxChunkZ = Math.floorDiv(centerZ + MOUNTAIN_OUTER, 16);
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                chunksToLoad.addLast(new long[]{chunkX, chunkZ});
            }
        }
    }

    private void plan() {
        rows(-MOUNTAIN_OUTER, MOUNTAIN_OUTER, this::buildFloorRow);
        for (int layer = 1; layer <= 12; layer++) {
            final int depth = layer;
            final int r = MOUNTAIN_OUTER - layer * 8;
            rows(-r, r, x -> {
                for (int z = -r; z <= r; z++) {
                    if (x * x + z * z <= r * r) set(x, baseY - 1 - depth, z, Material.DEEPSLATE);
                }
            });
        }
        rows(-MOUNTAIN_OUTER, MOUNTAIN_OUTER, this::buildMountainRow);

        tasks.add(() -> buildPavilion(0, -1, Material.RED_CONCRETE));
        tasks.add(() -> buildPavilion(1, 0, Material.YELLOW_CONCRETE));
        tasks.add(() -> buildPavilion(0, 1, Material.LIME_CONCRETE));
        tasks.add(() -> buildPavilion(-1, 0, Material.PURPLE_CONCRETE));

        for (int x : new int[]{-TREE_OFFSET, TREE_OFFSET}) {
            for (int z : new int[]{-TREE_OFFSET, TREE_OFFSET}) {
                tasks.add(() -> buildTree(x, z));
            }
        }
    }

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
                int loadedChunks = 0;
                while (!chunksToLoad.isEmpty() && loadedChunks < CHUNKS_PER_TICK) {
                    long[] chunk = chunksToLoad.pollFirst();
                    world.getChunkAt((int) chunk[0], (int) chunk[1]).load(true);
                    loadedChunks++;
                }
                if (!chunksToLoad.isEmpty() || loadedChunks > 0) {
                    return;
                }

                ops = 0;
                while (ops < BLOCKS_PER_TICK) {
                    Runnable write = blockWrites.pollFirst();
                    if (write != null) {
                        write.run();
                        ops++;
                        continue;
                    }

                    Runnable task = tasks.pollFirst();
                    if (task == null) {
                        break;
                    }
                    task.run();
                }

                if (tasks.isEmpty() && blockWrites.isEmpty()) {
                    cancel();
                    world.setSpawnLocation(spawnLocation(world, centerX, centerZ, baseY));
                    world.setGameRule(GameRule.SPAWN_RADIUS, 0);
                    onDone.run();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private void buildFloorRow(int x) {
        for (int z = -MOUNTAIN_OUTER; z <= MOUNTAIN_OUTER; z++) {
            int d = x * x + z * z;
            if (d > MOUNTAIN_OUTER * MOUNTAIN_OUTER) continue;
            if (d > RADIUS * RADIUS) {
                set(x, baseY, z, Material.STONE);
                set(x, baseY - 1, z, Material.DEEPSLATE);
                continue;
            }

            boolean path = Math.min(Math.abs(x), Math.abs(z)) <= PATH_HALF;
            boolean pathEdge = Math.min(Math.abs(x), Math.abs(z)) == PATH_HALF;
            Material floor;
            if (d <= SPAWN_RADIUS * SPAWN_RADIUS) {
                floor = d >= (SPAWN_RADIUS - 1) * (SPAWN_RADIUS - 1)
                        ? Material.SEA_LANTERN : Material.SMOOTH_QUARTZ;
            } else if (path) {
                floor = pathEdge ? Material.POLISHED_BLACKSTONE : Material.SMOOTH_STONE;
                if (pathEdge && Math.max(Math.abs(x), Math.abs(z)) % 6 == 0) floor = Material.SEA_LANTERN;
            } else {
                floor = Material.DEEPSLATE_TILES;
            }
            set(x, baseY, z, floor);
            set(x, baseY - 1, z, Material.DEEPSLATE);
        }
    }

    /** Высота горы в точке; 0 вне кольца гор. */
    private int mountainHeight(int x, int z) {
        double r = Math.sqrt(x * x + z * z);
        if (r < MOUNTAIN_INNER || r > MOUNTAIN_OUTER) return 0;

        double angle = Math.atan2(z, x);
        double peak = 62 + 12 * Math.sin(5 * angle) + 7 * Math.sin(13 * angle + 2.0);
        double t = (r - MOUNTAIN_INNER) / (MOUNTAIN_OUTER - MOUNTAIN_INNER);
        double slope = Math.pow(Math.sin(Math.PI * t), 0.9);
        double rough = 4 * Math.sin(x * 0.37 + z * 0.11) * Math.cos(z * 0.31 - x * 0.07);

        // 8 блоков у самого края: перепрыгнуть нельзя.
        int height = (int) Math.round(8 + (peak - 8) * slope + rough * slope);
        return Math.max(8, Math.min(MOUNTAIN_MAX, height));
    }

    /** Строим только видимую оболочку горы, внутри она пустая: так в разы быстрее. */
    private void buildMountainRow(int x) {
        for (int z = -MOUNTAIN_OUTER; z <= MOUNTAIN_OUTER; z++) {
            int height = mountainHeight(x, z);
            if (height == 0) continue;

            int lowest = Math.min(
                    Math.min(mountainHeight(x + 1, z), mountainHeight(x - 1, z)),
                    Math.min(mountainHeight(x, z + 1), mountainHeight(x, z - 1)));
            int from = Math.max(1, Math.min(height, lowest + 1));

            for (int y = from; y <= height; y++) {
                set(x, baseY + y, z, mountainBlock(x, y, z, height));
            }
        }
    }

    /** Трава внизу, камень с прожилками в середине, снег на вершинах. */
    private Material mountainBlock(int x, int y, int z, int height) {
        int noise = Math.floorMod(x * 734287 ^ y * 912271 ^ z * 438289, 10);
        boolean top = y == height;
        if (y >= 56 + noise / 2) return Material.SNOW_BLOCK;
        if (top && y <= 24 + noise) return Material.GRASS_BLOCK;
        if (noise == 0) return Material.ANDESITE;
        if (noise == 1) return Material.COBBLESTONE;
        if (Math.floorMod(y + noise / 4, 11) < 2) return Material.TUFF;
        return Material.STONE;
    }

    /** Павильон: четыре колонны, крыша и цветная задняя стена, видная со спавна. */
    private void buildPavilion(int dirX, int dirZ, Material color) {
        int px = dirX * PAVILION_DISTANCE;
        int pz = dirZ * PAVILION_DISTANCE;
        int p = PAVILION_HALF;

        for (int x = -p; x <= p; x++) {
            for (int z = -p; z <= p; z++) {
                boolean edge = Math.abs(x) == p || Math.abs(z) == p;
                boolean corner = Math.abs(x) == p && Math.abs(z) == p;
                if (edge) set(px + x, baseY, pz + z, color);
                set(px + x, baseY + 8, pz + z, edge ? color : Material.DARK_OAK_PLANKS);
                if (corner) {
                    for (int h = 1; h <= 7; h++) set(px + x, baseY + h, pz + z, Material.POLISHED_BLACKSTONE_BRICKS);
                }
                // Задняя стена: сторона, дальняя от центра.
                if (x * dirX + z * dirZ == p) {
                    for (int h = 1; h <= 7; h++) set(px + x, baseY + h, pz + z, color);
                }
            }
        }
        set(px, baseY + 7, pz, Material.SEA_LANTERN);
    }

    private void buildTree(int x, int z) {
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                boolean edge = Math.abs(dx) == 5 || Math.abs(dz) == 5;
                set(x + dx, baseY, z + dz, edge ? Material.POLISHED_BLACKSTONE : Material.GRASS_BLOCK);
            }
        }
        for (int h = 1; h <= 7; h++) set(x, baseY + h, z, Material.OAK_LOG);
        for (int h = 5; h <= 9; h++) {
            int r = h >= 8 ? 2 : 4;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx * dx + dz * dz > r * r + 1) continue;
                    if (dx == 0 && dz == 0 && h <= 7) continue;
                    setLeaves(x + dx, baseY + h, z + dz);
                }
            }
        }
    }

    private void set(int x, int y, int z, Material material) {
        int worldX = centerX + x;
        int worldZ = centerZ + z;
        blockWrites.addLast(() -> world.getBlockAt(worldX, y, worldZ).setType(material, false));
    }

    private void setLeaves(int x, int y, int z) {
        Leaves leaves = (Leaves) Material.OAK_LEAVES.createBlockData();
        leaves.setPersistent(true);
        int worldX = centerX + x;
        int worldZ = centerZ + z;
        blockWrites.addLast(() -> world.getBlockAt(worldX, y, worldZ).setBlockData(leaves, false));
    }
}
