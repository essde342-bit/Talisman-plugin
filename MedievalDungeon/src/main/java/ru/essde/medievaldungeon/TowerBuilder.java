package ru.essde.medievaldungeon;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.block.data.type.Lantern;
import org.bukkit.block.data.type.Stairs;

/**
 * Builds a fortified three-storey tower house. Local +Z is the front facade.
 */
final class TowerBuilder {
    private TowerBuilder() {}

    static final int RADIUS = 7;
    static final int HEIGHT = 33;

    static void build(Location origin, int baseY, BlockFace facing) {
        // Broad stone plinth and timber floors.
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                put(origin, baseY, facing, x, 0, z,
                        Math.abs(x) == 5 || Math.abs(z) == 5
                                ? Material.POLISHED_ANDESITE : Material.SPRUCE_PLANKS);
            }
        }

        // Three storeys: heavy stone lower floor, timber-banded upper floors.
        buildStorey(origin, baseY, facing, 1, 7, Material.DEEPSLATE_BRICKS);
        buildStorey(origin, baseY, facing, 9, 15, Material.STONE_BRICKS);
        buildStorey(origin, baseY, facing, 17, 23, Material.STONE_BRICKS);

        // Projecting timber floor bands and stone string courses.
        for (int y : new int[]{8, 16}) {
            for (int x = -5; x <= 5; x++) {
                for (int z = -5; z <= 5; z++) {
                    if (Math.abs(x) == 5 || Math.abs(z) == 5) {
                        put(origin, baseY, facing, x, y, z,
                                y == 8 ? Material.DARK_OAK_PLANKS : Material.POLISHED_ANDESITE);
                    }
                }
            }
        }

        // Four attached corner turrets with narrow slit windows and crenellations.
        for (int x : new int[]{-5, 5}) {
            for (int z : new int[]{-5, 5}) {
                buildCornerTurret(origin, baseY, facing, x, z);
            }
        }

        // Tall central roof: broad eaves, progressively smaller courses and a crown.
        for (int layer = 0; layer < 6; layer++) {
            int half = 6 - layer;
            int y = 24 + layer;
            for (int x = -half; x <= half; x++) {
                for (int z = -half; z <= half; z++) {
                    if (Math.abs(x) == half || Math.abs(z) == half
                            || layer == 0 || layer == 5) {
                        put(origin, baseY, facing, x, y, z,
                                layer == 5 ? Material.DARK_OAK_PLANKS : Material.DARK_OAK_STAIRS);
                    }
                }
            }
        }
        for (int y = 30; y <= 32; y++) {
            put(origin, baseY, facing, 0, y, 0, Material.DARK_OAK_FENCE);
        }
        put(origin, baseY, facing, 0, 33, 0, Material.LIGHTNING_ROD);

        // Entrance: raised stair approach, deep stone arch, heavy double-height door.
        for (int step = 1; step <= 3; step++) {
            stair(origin, baseY, facing, 0, 0, 5 + step, Material.STONE_BRICK_STAIRS,
                    facing.getOppositeFace());
        }
        for (int y = 1; y <= 4; y++) {
            put(origin, baseY, facing, -1, y, 4, Material.CHISELED_STONE_BRICKS);
            put(origin, baseY, facing, 1, y, 4, Material.CHISELED_STONE_BRICKS);
        }
        put(origin, baseY, facing, 0, 4, 4, Material.DEEPSLATE_BRICK_SLAB);
        door(origin, baseY, facing, 0, 1, 4);

        // Recessed windows with contrasting frames on all four facades.
        for (int level : new int[]{3, 11, 19}) {
            for (int side : new int[]{-1, 1}) {
                window(origin, baseY, facing, side * 4, level, 0, true);
                window(origin, baseY, facing, 0, level, side * 4, false);
            }
            window(origin, baseY, facing, -2, level, 4, false);
            window(origin, baseY, facing, 2, level, 4, false);
        }

        // Battlements above the top storey.
        for (int i = -4; i <= 4; i++) {
            for (int side : new int[]{-1, 1}) {
                put(origin, baseY, facing, i, 24, side * 4, Material.STONE_BRICK_WALL);
                put(origin, baseY, facing, side * 4, 24, i, Material.STONE_BRICK_WALL);
            }
        }

        // Interior floors, central lightwell, ladder access between all levels.
        for (int floorY : new int[]{8, 16}) {
            for (int x = -3; x <= 3; x++) {
                for (int z = -3; z <= 3; z++) {
                    if (!(x == -3 && z == -3)) {
                        put(origin, baseY, facing, x, floorY, z, Material.SPRUCE_PLANKS);
                    }
                }
            }
        }
        for (int y = 1; y <= 22; y++) {
            Block ladder = at(origin, baseY, facing, -3, y, -2);
            ladder.setType(Material.LADDER, false);
            Ladder data = (Ladder) ladder.getBlockData();
            data.setFacing(BlockFace.SOUTH);
            ladder.setBlockData(data, false);
        }

        // Furnished rooms and warm lighting.
        put(origin, baseY, facing, -2, 1, -2, Material.BARREL);
        put(origin, baseY, facing, 2, 1, -2, Material.CRAFTING_TABLE);
        put(origin, baseY, facing, 2, 9, 2, Material.ENCHANTING_TABLE);
        put(origin, baseY, facing, -2, 9, 2, Material.BOOKSHELF);
        put(origin, baseY, facing, 2, 17, -2, Material.CHEST);
        put(origin, baseY, facing, -2, 17, -2, Material.BARREL);
        put(origin, baseY, facing, 0, 22, 0, Material.CAMPFIRE);
        lantern(origin, baseY, facing, 0, 6, 0);
        lantern(origin, baseY, facing, 0, 14, 0);
        lantern(origin, baseY, facing, 0, 22, 0);
        lantern(origin, baseY, facing, 0, 26, 0);
    }

    private static void buildStorey(Location o, int by, BlockFace f, int bottom, int top,
                                    Material wall) {
        for (int y = bottom; y <= top; y++) {
            for (int x = -4; x <= 4; x++) {
                for (int z = -4; z <= 4; z++) {
                    if (Math.abs(x) != 4 && Math.abs(z) != 4) continue;
                    boolean corner = Math.abs(x) == 4 && Math.abs(z) == 4;
                    boolean window = (y == bottom + 2 || y == bottom + 3)
                            && ((Math.abs(z) == 4 && (Math.abs(x) == 1 || Math.abs(x) == 2))
                            || (Math.abs(x) == 4 && x != 0 && Math.abs(z) == 1));
                    boolean doorway = bottom == 1 && z == 4 && x == 0 && y <= 2;
                    if (doorway || window) continue;
                    Material material = corner ? Material.POLISHED_ANDESITE
                            : ((y == bottom || y == top) ? Material.STONE_BRICK_SLAB : wall);
                    put(o, by, f, x, y, z, material);
                }
            }
        }
    }

    private static void buildCornerTurret(Location o, int by, BlockFace f, int cx, int cz) {
        for (int y = 1; y <= 25; y++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (Math.abs(dx) == 1 || Math.abs(dz) == 1) {
                        boolean slit = dx == 0 && dz == -1 && (y == 5 || y == 6
                                || y == 13 || y == 14 || y == 21 || y == 22);
                        if (!slit) put(o, by, f, cx + dx, y, cz + dz,
                                (y % 8 == 0) ? Material.POLISHED_ANDESITE : Material.DEEPSLATE_BRICKS);
                    }
                }
            }
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (Math.abs(dx) == 1 || Math.abs(dz) == 1) {
                    put(o, by, f, cx + dx, 26, cz + dz, Material.STONE_BRICK_WALL);
                }
            }
        }
        for (int layer = 0; layer < 4; layer++) {
            int half = 2 - layer / 2;
            for (int dx = -half; dx <= half; dx++) {
                for (int dz = -half; dz <= half; dz++) {
                    if (Math.abs(dx) == half || Math.abs(dz) == half) {
                        put(o, by, f, cx + dx, 27 + layer, cz + dz,
                                layer == 3 ? Material.DARK_OAK_PLANKS : Material.DARK_OAK_STAIRS);
                    }
                }
            }
        }
        put(o, by, f, cx, 31, cz, Material.DARK_OAK_FENCE);
        put(o, by, f, cx, 32, cz, Material.LIGHTNING_ROD);
    }

    private static void window(Location o, int by, BlockFace f, int x, int y, int z,
                               boolean side) {
        put(o, by, f, x, y - 1, z, Material.DARK_OAK_PLANKS);
        put(o, by, f, x, y + 2, z, Material.DARK_OAK_PLANKS);
        put(o, by, f, x, y, z, Material.GLASS_PANE);
        put(o, by, f, x, y + 1, z, Material.GLASS_PANE);
        if (side) {
            put(o, by, f, x - 1, y, z, Material.CHISELED_STONE_BRICKS);
            put(o, by, f, x + 1, y, z, Material.CHISELED_STONE_BRICKS);
        } else {
            put(o, by, f, x, y, z - 1, Material.CHISELED_STONE_BRICKS);
            put(o, by, f, x, y, z + 1, Material.CHISELED_STONE_BRICKS);
        }
    }

    private static void door(Location o, int by, BlockFace f, int x, int y, int z) {
        Block lower = at(o, by, f, x, y, z);
        lower.setType(Material.DARK_OAK_DOOR, false);
        Door bottom = (Door) lower.getBlockData();
        bottom.setFacing(f);
        bottom.setHalf(Bisected.Half.BOTTOM);
        lower.setBlockData(bottom, false);
        Block upper = at(o, by, f, x, y + 1, z);
        upper.setType(Material.DARK_OAK_DOOR, false);
        Door top = (Door) upper.getBlockData();
        top.setFacing(f);
        top.setHalf(Bisected.Half.TOP);
        upper.setBlockData(top, false);
    }

    private static void stair(Location o, int by, BlockFace f, int x, int y, int z,
                              Material material, BlockFace direction) {
        Block block = at(o, by, f, x, y, z);
        block.setType(material, false);
        Stairs data = (Stairs) block.getBlockData();
        data.setFacing(direction);
        block.setBlockData(data, false);
    }

    private static void lantern(Location o, int by, BlockFace f, int x, int y, int z) {
        Block block = at(o, by, f, x, y, z);
        block.setType(Material.LANTERN, false);
        Lantern data = (Lantern) block.getBlockData();
        data.setHanging(true);
        block.setBlockData(data, false);
    }

    private static void put(Location o, int by, BlockFace f, int x, int y, int z, Material m) {
        at(o, by, f, x, y, z).setType(m, false);
    }

    private static Block at(Location o, int by, BlockFace f, int x, int y, int z) {
        int wx, wz;
        switch (f) {
            case WEST -> { wx = -z; wz = x; }
            case NORTH -> { wx = -x; wz = -z; }
            case EAST -> { wx = z; wz = -x; }
            default -> { wx = x; wz = z; }
        }
        World world = o.getWorld();
        if (world == null) throw new IllegalStateException("World unavailable");
        return world.getBlockAt(o.getBlockX() + wx, by + y, o.getBlockZ() + wz);
    }
}
