package ru.essde.hub;

import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.function.IntConsumer;

/**
 * Cozy winter village hub.
 * A medium-sized snowy plaza, four detailed timber buildings, market stalls,
 * a decorated Christmas tree and a thick mountain wall reaching about 60 blocks.
 */
final class HubStructureBuilder {
    private static final int PLAZA_RADIUS = 54;
    private static final int MOUNTAIN_INNER = 53;
    private static final int MOUNTAIN_OUTER = 90;
    private static final int MOUNTAIN_MAX = 60;
    private static final int RING_RADIUS = 92;
    private static final int RING_MAJOR_RADIUS = 82;
    private static final int RING_CENTER_Y = 70;
    private static final int RING_TUBE_RADIUS = 5;
    private static final int OLD_AREA_RADIUS = 100;
    private static final int CLEAR_MIN_Y = -13;
    private static final int CLEAR_MAX_Y = 80;
    private static final int BLOCKS_PER_TICK = 1000;
    private static final int CHUNKS_PER_TICK = 4;
    private static final int TASKS_PER_TICK = 32;

    private final World world;
    private final int centerX;
    private final int centerZ;
    private final int baseY;
    private final boolean clearPrevious;
    private final Deque<Runnable> tasks = new ArrayDeque<>();
    private final Deque<Runnable> blockWrites = new ArrayDeque<>();
    private final Deque<int[]> chunksToLoad = new ArrayDeque<>();
    private int ops;

    private HubStructureBuilder(World world, int centerX, int centerZ, int baseY,
                                boolean clearPrevious) {
        this.world = world;
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.baseY = baseY;
        this.clearPrevious = clearPrevious;
    }

    static Location spawnLocation(World world, int centerX, int centerZ, int baseY) {
        return new Location(world, centerX + 0.5, baseY + 1.0, centerZ + 0.5, 180f, 0f);
    }

    static void build(JavaPlugin plugin, World world, int centerX, int centerZ, int baseY,
                      boolean clearPrevious, Runnable onDone) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(onDone, "onDone");
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("HubStructureBuilder.build must run on the main server thread");
        }

        HubStructureBuilder builder = new HubStructureBuilder(world, centerX, centerZ, baseY,
                clearPrevious);
        builder.plan();
        builder.planChunks();
        builder.start(plugin, onDone);
    }

    private void plan() {
        if (clearPrevious) {
            planPreviousStructureClear();
        }

        rows(-PLAZA_RADIUS, PLAZA_RADIUS, this::buildFloorRow);
        rows(-MOUNTAIN_OUTER, MOUNTAIN_OUTER, this::buildMountainRow);
        // A massive floating winter crown above the mountain rim (Hub 1.5.5).
        rows(-RING_RADIUS, RING_RADIUS, this::buildSkyRingRow);

        // Four complete buildings facing the central square.
        tasks.add(() -> buildCabin(0, -35, 0, 1,
                Material.SPRUCE_PLANKS, Material.DARK_OAK_PLANKS,
                Material.RED_WOOL, Material.LIGHT_BLUE_STAINED_GLASS));
        tasks.add(() -> buildCabin(35, 0, -1, 0,
                Material.STRIPPED_SPRUCE_WOOD, Material.SPRUCE_PLANKS,
                Material.GREEN_WOOL, Material.LIGHT_BLUE_STAINED_GLASS));
        tasks.add(() -> buildCabin(0, 35, 0, -1,
                Material.OAK_PLANKS, Material.DARK_OAK_PLANKS,
                Material.RED_WOOL, Material.CYAN_STAINED_GLASS));
        tasks.add(() -> buildCabin(-35, 0, 1, 0,
                Material.BIRCH_PLANKS, Material.SPRUCE_PLANKS,
                Material.GREEN_WOOL, Material.LIGHT_BLUE_STAINED_GLASS));

        // Christmas tree, three market stalls and winter decorations.
        tasks.add(() -> buildChristmasTree(18, 18));
        tasks.add(() -> buildMarketStall(-20, -20, Material.RED_WOOL));
        tasks.add(() -> buildMarketStall(20, -20, Material.GREEN_WOOL));
        tasks.add(() -> buildMarketStall(-20, 20, Material.GREEN_WOOL));

        tasks.add(() -> buildSnowman(-27, 8));
        tasks.add(() -> buildSnowman(8, -27));
        tasks.add(() -> buildGiftBox(26, 13, Material.RED_WOOL));
        tasks.add(() -> buildGiftBox(13, 27, Material.GREEN_WOOL));
        tasks.add(() -> buildGiftBox(27, 27, Material.BLUE_WOOL));

        for (int x : new int[]{-36, 36}) {
            for (int z : new int[]{-25, 25}) {
                tasks.add(() -> buildSpruceTree(x, z, 9));
            }
        }

        // Four large lanterns hang from the underside of the sky crown.
        for (int[] point : new int[][]{{0, -82}, {82, 0}, {0, 82}, {-82, 0}}) {
            final int lx = point[0];
            final int lz = point[1];
            tasks.add(() -> buildRingLantern(lx, lz));
        }

        // Warm lanterns along the four paths.
        for (int i = -20; i <= 20; i += 10) {
            final int offset = i;
            tasks.add(() -> buildLampPost(offset, -5));
            tasks.add(() -> buildLampPost(offset, 5));
            tasks.add(() -> buildLampPost(-5, offset));
            tasks.add(() -> buildLampPost(5, offset));
        }

        // Small snow mounds soften the edge of the village.
        for (int x : new int[]{-44, 44}) {
            for (int z : new int[]{-12, 12}) {
                tasks.add(() -> buildSnowMound(x, z));
            }
        }
    }

    private void planPreviousStructureClear() {
        int minY = Math.max(world.getMinHeight(), baseY + CLEAR_MIN_Y);
        int maxY = Math.min(world.getMaxHeight() - 1, baseY + CLEAR_MAX_Y);
        for (int x = -OLD_AREA_RADIUS; x <= OLD_AREA_RADIUS; x++) {
            for (int z = -OLD_AREA_RADIUS; z <= OLD_AREA_RADIUS; z++) {
                if (x * x + z * z > OLD_AREA_RADIUS * OLD_AREA_RADIUS) {
                    continue;
                }
                final int dx = x;
                final int dz = z;
                tasks.add(() -> clearColumn(dx, dz, minY, maxY));
            }
        }
    }

    private void clearColumn(int x, int z, int minY, int maxY) {
        int worldX = centerX + x;
        int worldZ = centerZ + z;
        for (int y = minY; y <= maxY; y++) {
            // Keep the temporary spawn floor in place until the new plaza is finished.
            if (y == baseY && x * x + z * z <= 25) {
                continue;
            }
            if (!world.getBlockAt(worldX, y, worldZ).getType().isAir()) {
                final int blockY = y;
                blockWrites.addLast(() ->
                        world.getBlockAt(worldX, blockY, worldZ).setType(Material.AIR, false));
            }
        }
    }

    private void planChunks() {
        int radius = clearPrevious ? OLD_AREA_RADIUS : RING_RADIUS;
        int minChunkX = Math.floorDiv(centerX - radius, 16);
        int maxChunkX = Math.floorDiv(centerX + radius, 16);
        int minChunkZ = Math.floorDiv(centerZ - radius, 16);
        int maxChunkZ = Math.floorDiv(centerZ + radius, 16);
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                chunksToLoad.addLast(new int[]{chunkX, chunkZ});
            }
        }
    }

    private void rows(int from, int to, IntConsumer row) {
        for (int i = from; i <= to; i++) {
            final int value = i;
            tasks.addLast(() -> row.accept(value));
        }
    }

    private void start(JavaPlugin plugin, Runnable onDone) {
        new BukkitRunnable() {
            @Override
            public void run() {
                int loadedChunks = 0;
                while (!chunksToLoad.isEmpty() && loadedChunks < CHUNKS_PER_TICK) {
                    int[] chunk = chunksToLoad.pollFirst();
                    world.getChunkAt(chunk[0], chunk[1]).load(true);
                    loadedChunks++;
                }
                if (!chunksToLoad.isEmpty() || loadedChunks > 0) {
                    return;
                }

                ops = 0;
                int tasksThisTick = 0;
                while (ops < BLOCKS_PER_TICK) {
                    Runnable write = blockWrites.pollFirst();
                    if (write != null) {
                        write.run();
                        ops++;
                        continue;
                    }

                    Runnable task = tasks.pollFirst();
                    if (task == null || tasksThisTick >= TASKS_PER_TICK) {
                        break;
                    }
                    task.run();
                    tasksThisTick++;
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
        for (int z = -PLAZA_RADIUS; z <= PLAZA_RADIUS; z++) {
            int distanceSquared = x * x + z * z;
            if (distanceSquared > PLAZA_RADIUS * PLAZA_RADIUS) {
                continue;
            }

            Material floor;
            if (distanceSquared <= 64) {
                floor = distanceSquared >= 49 ? Material.SEA_LANTERN : Material.SMOOTH_QUARTZ;
            } else if (Math.min(Math.abs(x), Math.abs(z)) <= 3) {
                boolean edge = Math.min(Math.abs(x), Math.abs(z)) == 3;
                floor = edge ? Material.POLISHED_BLACKSTONE_BRICKS : Material.POLISHED_ANDESITE;
                if (edge && Math.max(Math.abs(x), Math.abs(z)) % 8 == 0) {
                    floor = Material.SEA_LANTERN;
                }
            } else if (distanceSquared >= 47 * 47) {
                floor = Material.POLISHED_DEEPSLATE;
            } else if (distanceSquared >= 40 * 40) {
                floor = Material.STONE_BRICKS;
            } else if ((Math.abs(x) + Math.abs(z)) % 11 == 0) {
                floor = Material.CALCITE;
            } else {
                floor = Material.POLISHED_ANDESITE;
            }

            set(x, baseY, z, floor);
            if (distanceSquared >= 51 * 51) {
                set(x, baseY - 1, z, Material.DEEPSLATE);
            } else if (distanceSquared <= 64) {
                set(x, baseY - 1, z, Material.QUARTZ_BLOCK);
            } else {
                set(x, baseY - 1, z, Material.STONE);
            }
        }
    }

    /** A varied ring of thick, filled mountain massifs, not a thin decorative shell. */
    private int mountainHeight(int x, int z) {
        double radius = Math.sqrt((double) x * x + (double) z * z);
        if (radius < MOUNTAIN_INNER || radius > MOUNTAIN_OUTER) {
            return 0;
        }

        double angle = Math.atan2(z, x);
        double t = (radius - MOUNTAIN_INNER) / (MOUNTAIN_OUTER - MOUNTAIN_INNER);
        double profile = Math.pow(Math.sin(Math.PI * t), 0.56);
        double ridges = 0.91
                + 0.08 * Math.sin(5.0 * angle + 0.6)
                + 0.055 * Math.sin(11.0 * angle - 1.1)
                + 0.035 * Math.sin(17.0 * angle + 0.9);
        double roughness = 2.7 * Math.sin(x * 0.19 + z * 0.13)
                * Math.cos(z * 0.17 - x * 0.09)
                + 1.6 * Math.sin(x * 0.07 - z * 0.23);
        int height = (int) Math.round(MOUNTAIN_MAX * profile * ridges + roughness * profile);
        return Math.max(0, Math.min(MOUNTAIN_MAX, height));
    }

    private void buildMountainRow(int x) {
        for (int z = -MOUNTAIN_OUTER; z <= MOUNTAIN_OUTER; z++) {
            int height = mountainHeight(x, z);
            if (height <= 0) {
                continue;
            }
            int fromY = Math.max(world.getMinHeight(), baseY - 8);
            int toY = Math.min(world.getMaxHeight() - 1, baseY + height);
            for (int y = fromY; y <= toY; y++) {
                set(x, y, z, mountainBlock(x, z, y, height));
            }
        }
    }

    /**
     * Thick circular crown that frames the open sky above the mountain wall.
     * The cross-section is elliptical, so the ring reads as a solid architectural
     * structure rather than a one-block outline.
     */
    private void buildSkyRingRow(int x) {
        int minY = Math.max(world.getMinHeight(), baseY + RING_CENTER_Y - RING_TUBE_RADIUS - 1);
        int maxY = Math.min(world.getMaxHeight() - 1, baseY + RING_CENTER_Y + RING_TUBE_RADIUS + 1);
        for (int z = -RING_RADIUS; z <= RING_RADIUS; z++) {
            double radius = Math.sqrt((double) x * x + (double) z * z);
            double radial = radius - RING_MAJOR_RADIUS;
            for (int y = minY; y <= maxY; y++) {
                double vertical = (y - (baseY + RING_CENTER_Y)) / 4.6;
                double horizontal = radial / 5.2;
                double shape = horizontal * horizontal + vertical * vertical;
                if (shape > 1.0) {
                    continue;
                }

                Material material;
                int band = Math.floorMod((int) Math.round(Math.atan2(z, x) * 24), 8);
                if (vertical > 0.48) {
                    material = (band == 0 || band == 1)
                            ? Material.SNOW_BLOCK : Material.QUARTZ_BLOCK;
                } else if (vertical < -0.55) {
                    material = Material.POLISHED_BLACKSTONE_BRICKS;
                } else if (Math.abs(radial) < 1.4 && band < 3) {
                    material = Material.SPRUCE_PLANKS;
                } else {
                    material = (band == 0 || band == 4)
                            ? Material.DEEPSLATE_BRICKS : Material.POLISHED_ANDESITE;
                }
                set(x, y, z, material);
            }
        }
    }

    private void buildRingLantern(int x, int z) {
        for (int y = baseY + RING_CENTER_Y - 1; y >= baseY + RING_CENTER_Y - 7; y--) {
            set(x, y, z, Material.CHAIN);
        }
        set(x, baseY + RING_CENTER_Y - 8, z, Material.LANTERN);
        set(x + 1, baseY + RING_CENTER_Y - 1, z, Material.SPRUCE_TRAPDOOR);
        set(x - 1, baseY + RING_CENTER_Y - 1, z, Material.SPRUCE_TRAPDOOR);
    }

    private Material mountainBlock(int x, int z, int y, int height) {
        int depthFromTop = baseY + height - y;
        int noise = Math.floorMod(x * 734287 ^ y * 912271 ^ z * 438289, 19);

        if (height >= 39 && depthFromTop <= 4) {
            if (depthFromTop <= 1 || noise % 3 != 0) {
                return Material.SNOW_BLOCK;
            }
            return Material.PACKED_ICE;
        }
        if (height >= 25 && depthFromTop <= 2 && noise % 4 == 0) {
            return Material.SNOW_BLOCK;
        }
        if (y <= baseY + 1) {
            return noise % 4 == 0 ? Material.COBBLED_DEEPSLATE : Material.DEEPSLATE;
        }
        if (depthFromTop <= 3 && noise % 5 == 0) {
            return Material.ANDESITE;
        }
        if (noise == 0 || noise == 1) {
            return Material.COBBLESTONE;
        }
        if (noise == 2 || noise == 3) {
            return Material.TUFF;
        }
        if (Math.floorMod(y + noise, 13) < 2) {
            return Material.ANDESITE;
        }
        return Material.STONE;
    }

    private void buildCabin(int cx, int cz, int dirX, int dirZ,
                            Material wall, Material roof, Material accent, Material glass) {
        // Foundation and warm wooden floor.
        for (int u = -8; u <= 8; u++) {
            for (int v = -7; v <= 7; v++) {
                boolean edge = Math.abs(u) == 8 || Math.abs(v) == 7;
                setLocal(cx, cz, u, v, baseY, edge ? Material.STONE_BRICKS : Material.SPRUCE_PLANKS,
                        dirX, dirZ);
            }
        }

        // Timber frame and walls.
        for (int y = 1; y <= 6; y++) {
            for (int u = -7; u <= 7; u++) {
                for (int v = -6; v <= 6; v++) {
                    boolean perimeter = Math.abs(u) == 7 || Math.abs(v) == 6;
                    if (!perimeter) {
                        continue;
                    }
                    boolean corner = Math.abs(u) == 7 && Math.abs(v) == 6;
                    boolean doorway = v == -6 && u == 0 && y <= 2;
                    boolean frontWindow = v == -6 && (u == -4 || u == -3 || u == 3 || u == 4)
                            && (y == 3 || y == 4);
                    boolean sideWindow = Math.abs(u) == 7 && (v == -2 || v == -1 || v == 1 || v == 2)
                            && (y == 3 || y == 4);

                    if (doorway) {
                        continue;
                    }
                    if (frontWindow || sideWindow) {
                        setLocal(cx, cz, u, v, baseY + y, glass, dirX, dirZ);
                    } else if (corner || y == 1 || y == 6) {
                        setLocal(cx, cz, u, v, baseY + y, Material.STRIPPED_SPRUCE_LOG,
                                dirX, dirZ);
                    } else {
                        setLocal(cx, cz, u, v, baseY + y, wall, dirX, dirZ);
                    }
                }
            }
        }

        // Gable walls at the front and back.
        for (int y = 7; y <= 10; y++) {
            int halfWidth = (10 - y) * 2;
            for (int u = -halfWidth; u <= halfWidth; u++) {
                setLocal(cx, cz, u, -6, baseY + y, wall, dirX, dirZ);
                setLocal(cx, cz, u, 6, baseY + y, wall, dirX, dirZ);
            }
        }

        // Steep stepped roof with snowy edging.
        for (int u = -8; u <= 8; u++) {
            int roofY = 10 - (Math.abs(u) + 1) / 2;
            for (int v = -7; v <= 7; v++) {
                setLocal(cx, cz, u, v, baseY + roofY, roof, dirX, dirZ);
                if (Math.abs(u) >= 7 && Math.floorMod(v + u, 4) == 0) {
                    setLocal(cx, cz, u, v, baseY + roofY + 1, Material.SNOW, dirX, dirZ);
                }
            }
        }

        // Entrance door, front lantern and decorative awning.
        setDoor(cx, cz, 0, -6, baseY + 1, dirX, dirZ);
        setLocal(cx, cz, -1, -7, baseY + 4, accent, dirX, dirZ);
        setLocal(cx, cz, 0, -7, baseY + 4, accent, dirX, dirZ);
        setLocal(cx, cz, 1, -7, baseY + 4, accent, dirX, dirZ);
        setLocal(cx, cz, 0, -8, baseY + 4, Material.LANTERN, dirX, dirZ);

        // Interior furnishings and warm light.
        setLocal(cx, cz, -3, 2, baseY + 1, Material.BARREL, dirX, dirZ);
        setLocal(cx, cz, 3, 2, baseY + 1, Material.CRAFTING_TABLE, dirX, dirZ);
        setLocal(cx, cz, 0, 3, baseY + 1, Material.CAMPFIRE, dirX, dirZ);
        setLocal(cx, cz, 0, 1, baseY + 5, Material.LANTERN, dirX, dirZ);

        // Brick chimney rising above the roof.
        for (int y = 7; y <= 13; y++) {
            setLocal(cx, cz, 5, 2, baseY + y, Material.BRICKS, dirX, dirZ);
        }
        setLocal(cx, cz, 5, 2, baseY + 14, Material.CAMPFIRE, dirX, dirZ);
        setLocal(cx, cz, -5, 2, baseY + 7, Material.RED_CARPET, dirX, dirZ);
        setLocal(cx, cz, 5, -2, baseY + 7, Material.GREEN_CARPET, dirX, dirZ);
    }

    private void setDoor(int cx, int cz, int u, int v, int y, int dirX, int dirZ) {
        BlockFace facing;
        if (dirX > 0) {
            facing = BlockFace.WEST;
        } else if (dirX < 0) {
            facing = BlockFace.EAST;
        } else if (dirZ > 0) {
            facing = BlockFace.SOUTH;
        } else {
            facing = BlockFace.NORTH;
        }

        Door lower = (Door) Material.SPRUCE_DOOR.createBlockData();
        lower.setFacing(facing);
        lower.setHalf(Bisected.Half.BOTTOM);
        Door upper = (Door) Material.SPRUCE_DOOR.createBlockData();
        upper.setFacing(facing);
        upper.setHalf(Bisected.Half.TOP);
        upper.setHinge(Door.Hinge.LEFT);
        int wx = centerX + cx + u * -dirZ - v * dirX;
        int wz = centerZ + cz + u * dirX - v * dirZ;
        blockWrites.addLast(() -> world.getBlockAt(wx, y, wz).setBlockData(lower, false));
        blockWrites.addLast(() -> world.getBlockAt(wx, y + 1, wz).setBlockData(upper, false));
    }

    private void buildMarketStall(int x, int z, Material canopy) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                set(x + dx, baseY, z + dz, Material.SPRUCE_PLANKS);
            }
        }
        for (int dx : new int[]{-3, 3}) {
            for (int dz : new int[]{-2, 2}) {
                set(x + dx, baseY + 1, z + dz, Material.SPRUCE_FENCE);
                set(x + dx, baseY + 2, z + dz, Material.SPRUCE_FENCE);
            }
        }
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                Material stripe = Math.floorMod(dx + dz, 2) == 0 ? canopy : Material.WHITE_WOOL;
                set(x + dx, baseY + 3, z + dz, stripe);
            }
        }
        set(x, baseY + 1, z, Material.BARREL);
        set(x - 1, baseY + 1, z, Material.CHEST);
        set(x + 1, baseY + 1, z, Material.CRAFTING_TABLE);
        set(x, baseY + 4, z, Material.LANTERN);
        set(x - 2, baseY + 1, z - 1, Material.FLOWER_POT);
        set(x + 2, baseY + 1, z - 1, Material.FLOWER_POT);
    }

    private void buildChristmasTree(int x, int z) {
        for (int y = 1; y <= 19; y++) {
            set(x, baseY + y, z, Material.SPRUCE_LOG);
        }
        for (int y = 2; y <= 19; y++) {
            int radius = y <= 4 ? 5 : Math.max(1, 7 - y / 3);
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx * dx + dz * dz > radius * radius + 1) {
                        continue;
                    }
                    if (dx == 0 && dz == 0) {
                        continue;
                    }
                    setLeaves(x + dx, baseY + y, z + dz);
                }
            }
        }

        for (int y : new int[]{5, 8, 11, 14, 17}) {
            int radius = y <= 5 ? 5 : Math.max(1, 7 - y / 3);
            set(x + radius, baseY + y, z, Material.RED_CONCRETE);
            set(x - radius, baseY + y, z, Material.BLUE_CONCRETE);
            set(x, baseY + y, z + radius, Material.YELLOW_CONCRETE);
            set(x, baseY + y, z - radius, Material.LIGHT_BLUE_CONCRETE);
        }
        set(x, baseY + 20, z, Material.GOLD_BLOCK);
        set(x, baseY + 21, z, Material.END_ROD);
        set(x + 2, baseY + 6, z + 2, Material.SEA_LANTERN);
        set(x - 2, baseY + 10, z - 2, Material.SEA_LANTERN);
    }

    private void buildSpruceTree(int x, int z, int height) {
        for (int y = 1; y <= height; y++) {
            set(x, baseY + y, z, Material.SPRUCE_LOG);
        }
        for (int y = 3; y <= height + 3; y += 2) {
            int radius = Math.max(1, (height + 3 - y) / 2 + 1);
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx * dx + dz * dz > radius * radius + 1) {
                        continue;
                    }
                    if (dx == 0 && dz == 0) {
                        continue;
                    }
                    setLeaves(x + dx, baseY + y, z + dz);
                }
            }
        }
        set(x, baseY + height + 4, z, Material.SNOW_BLOCK);
    }

    private void buildSnowman(int x, int z) {
        set(x, baseY + 1, z, Material.SNOW_BLOCK);
        set(x, baseY + 2, z, Material.SNOW_BLOCK);
        set(x, baseY + 3, z, Material.CARVED_PUMPKIN);
        set(x - 1, baseY + 2, z, Material.SPRUCE_FENCE);
        set(x + 1, baseY + 2, z, Material.SPRUCE_FENCE);
        set(x, baseY + 4, z, Material.SNOW);
    }

    private void buildGiftBox(int x, int z, Material color) {
        for (int dx = 0; dx <= 1; dx++) {
            for (int dz = 0; dz <= 1; dz++) {
                for (int y = 1; y <= 2; y++) {
                    set(x + dx, baseY + y, z + dz, color);
                }
            }
        }
        for (int dx = 0; dx <= 1; dx++) {
            for (int dz = 0; dz <= 1; dz++) {
                set(x + dx, baseY + 2, z + dz, Material.WHITE_CARPET);
            }
        }
        set(x, baseY + 3, z, Material.GOLD_BLOCK);
    }

    private void buildLampPost(int x, int z) {
        set(x, baseY + 1, z, Material.POLISHED_BLACKSTONE_BRICKS);
        for (int y = 2; y <= 5; y++) {
            set(x, baseY + y, z, Material.SPRUCE_FENCE);
        }
        set(x, baseY + 6, z, Material.LANTERN);
        set(x - 1, baseY + 5, z, Material.SPRUCE_TRAPDOOR);
        set(x + 1, baseY + 5, z, Material.SPRUCE_TRAPDOOR);
        set(x, baseY + 5, z - 1, Material.SPRUCE_TRAPDOOR);
        set(x, baseY + 5, z + 1, Material.SPRUCE_TRAPDOOR);
    }

    private void buildSnowMound(int x, int z) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int d = dx * dx + dz * dz;
                if (d <= 2) {
                    set(x + dx, baseY + 1, z + dz, Material.SNOW_BLOCK);
                } else if (d <= 5) {
                    set(x + dx, baseY + 1, z + dz, Material.SNOW);
                }
            }
        }
    }

    private void setLocal(int cx, int cz, int u, int v, int y, Material material,
                          int dirX, int dirZ) {
        int x = cx + u * -dirZ - v * dirX;
        int z = cz + u * dirX - v * dirZ;
        set(x, y, z, material);
    }

    private void set(int x, int y, int z, Material material) {
        int worldX = centerX + x;
        int worldZ = centerZ + z;
        blockWrites.addLast(() ->
                world.getBlockAt(worldX, y, worldZ).setType(material, false));
    }

    private void setLeaves(int x, int y, int z) {
        Leaves leaves = (Leaves) Material.SPRUCE_LEAVES.createBlockData();
        leaves.setPersistent(true);
        int worldX = centerX + x;
        int worldZ = centerZ + z;
        blockWrites.addLast(() ->
                world.getBlockAt(worldX, y, worldZ).setBlockData(leaves, false));
    }
}
