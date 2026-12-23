package ru.essde.medievaldungeon;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Lantern;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

public final class MedievalDungeonPlugin extends JavaPlugin
        implements CommandExecutor, TabCompleter {

    @Override
    public void onEnable() {
        if (getCommand("dungeon") == null) {
            getLogger().severe("Command 'dungeon' is missing from plugin.yml.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        getCommand("dungeon").setExecutor(this);
        getCommand("dungeon").setTabCompleter(this);
        getLogger().info("MedievalDungeon 1.0.0 enabled.");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Эту команду может использовать только игрок.");
            return true;
        }

        if (!player.hasPermission("medievaldungeon.spawn")) {
            player.sendMessage(ChatColor.RED + "У тебя нет прав на создание данжа.");
            return true;
        }

        if (args.length != 1) {
            player.sendMessage(ChatColor.YELLOW + "Использование: /dungeon spawn или /dungeon tower");
            return true;
        }

        if (args[0].equalsIgnoreCase("spawn")) {
            spawnHouse(player);
        } else if (args[0].equalsIgnoreCase("tower")) {
            spawnTower(player);
        } else {
            player.sendMessage(ChatColor.YELLOW + "Использование: /dungeon spawn или /dungeon tower");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(
            CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase();
            return List.of("spawn", "tower").stream()
                    .filter(option -> option.startsWith(prefix)).toList();
        }
        return List.of();
    }


    private void spawnTower(Player player) {
        Location playerLocation = player.getLocation();
        World world = playerLocation.getWorld();
        if (world == null) {
            player.sendMessage(ChatColor.RED + "Не удалось определить мир.");
            return;
        }

        BlockFace facing = player.getFacing().getOppositeFace();
        int centerX = playerLocation.getBlockX() + player.getFacing().getModX() * 10;
        int centerZ = playerLocation.getBlockZ() + player.getFacing().getModZ() * 10;
        int baseY = world.getHighestBlockYAt(centerX, centerZ);
        Block ground = world.getBlockAt(centerX, baseY, centerZ);
        Location origin = new Location(world, centerX, baseY + 1, centerZ);

        if (!ground.getType().isSolid() || ground.getType().name().endsWith("_LEAVES")) {
            player.sendMessage(ChatColor.RED + "Для башни нужна площадка с твёрдой землёй.");
            return;
        }
        if (baseY < world.getMinHeight() + 1
                || baseY + TowerBuilder.HEIGHT >= world.getMaxHeight()) {
            player.sendMessage(ChatColor.RED + "Здесь недостаточно места по высоте для башни.");
            return;
        }

        if (!hasTowerClearance(origin, baseY, facing)) {
            player.sendMessage(ChatColor.RED
                    + "Для башни нужна свободная площадка примерно 15 на 15 блоков и 34 блока высоты.");
            return;
        }

        TowerBuilder.build(origin, baseY, facing);
        player.sendMessage(ChatColor.GOLD + "Крепость-башня возведена! "
                + ChatColor.GRAY + "Три этажа, четыре угловые башенки и высокая крыша.");
    }

    private boolean hasTowerClearance(Location origin, int baseY, BlockFace facing) {
        World world = origin.getWorld();
        if (world == null) return false;

        for (int x = -TowerBuilder.RADIUS; x <= TowerBuilder.RADIUS; x++) {
            for (int z = -TowerBuilder.RADIUS; z <= TowerBuilder.RADIUS; z++) {
                for (int y = 1; y <= TowerBuilder.HEIGHT; y++) {
                    if (!blockAt(origin, baseY, facing, x, y, z).isPassable()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private void spawnHouse(Player player) {
        Location playerLocation = player.getLocation();
        World world = playerLocation.getWorld();
        if (world == null) {
            player.sendMessage(ChatColor.RED + "Не удалось определить мир.");
            return;
        }

        BlockFace playerFacing = player.getFacing();
        int centerX = playerLocation.getBlockX() + playerFacing.getModX() * 8;
        int centerZ = playerLocation.getBlockZ() + playerFacing.getModZ() * 8;
        int baseY = world.getHighestBlockYAt(centerX, centerZ);
        Location buildOrigin = new Location(world, centerX, baseY + 1, centerZ);
        Block ground = world.getBlockAt(centerX, baseY, centerZ);

        if (!ground.getType().isSolid() || ground.getType().name().endsWith("_LEAVES")) {
            player.sendMessage(ChatColor.RED
                    + "Перед тобой нужна ровная площадка с твёрдой землёй.");
            return;
        }
        if (baseY < world.getMinHeight() + 1 || baseY + 10 >= world.getMaxHeight()) {
            player.sendMessage(ChatColor.RED + "Здесь недостаточно места по высоте для домика.");
            return;
        }

        // Разворачиваем фасад и дверь к игроку.
        BlockFace houseFacing = playerFacing.getOppositeFace();
        if (!hasClearance(buildOrigin, baseY, houseFacing)) {
            player.sendMessage(ChatColor.RED
                    + "Впереди слишком много блоков. Освободи площадку примерно 11 на 11 блоков.");
            return;
        }

        buildHouse(buildOrigin, baseY, houseFacing);
        player.sendMessage(ChatColor.GOLD + "Средневековый дом-данж создан! "
                + ChatColor.GRAY + "Он появился впереди, вход обращён к тебе.");
    }

    private boolean hasClearance(Location origin, int baseY, BlockFace facing) {
        World world = origin.getWorld();
        if (world == null) {
            return false;
        }

        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                for (int y = 1; y <= 10; y++) {
                    Block block = blockAt(origin, baseY, facing, x, y, z);
                    if (!block.isPassable()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private void buildHouse(Location origin, int baseY, BlockFace facing) {
        // Каменный фундамент и деревянный пол.
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                boolean border = Math.abs(x) == 4 || Math.abs(z) == 4;
                set(origin, baseY, facing, x, 0, z,
                        border ? Material.STONE_BRICKS : Material.SPRUCE_PLANKS);
            }
        }

        // Каменные стены с дверью и оконными проёмами.
        for (int y = 1; y <= 4; y++) {
            for (int x = -4; x <= 4; x++) {
                for (int z = -4; z <= 4; z++) {
                    boolean perimeter = Math.abs(x) == 4 || Math.abs(z) == 4;
                    if (!perimeter) {
                        continue;
                    }

                    boolean doorway = z == 4 && x == 0 && y <= 2;
                    boolean frontOrBackWindow = Math.abs(z) == 4
                            && Math.abs(x) == 2 && (y == 2 || y == 3);
                    boolean sideWindow = Math.abs(x) == 4
                            && Math.abs(z) == 1 && (y == 2 || y == 3);
                    if (doorway || frontOrBackWindow || sideWindow) {
                        continue;
                    }

                    Material wall = (x + z + y) % 5 == 0
                            ? Material.MOSSY_COBBLESTONE
                            : Material.COBBLESTONE;
                    set(origin, baseY, facing, x, y, z, wall);
                }
            }
        }

        // Дубовые стойки по углам и верхняя деревянная обвязка.
        for (int y = 1; y <= 5; y++) {
            for (int x : new int[]{-4, 4}) {
                for (int z : new int[]{-4, 4}) {
                    set(origin, baseY, facing, x, y, z, Material.SPRUCE_LOG);
                }
            }
        }
        for (int x = -4; x <= 4; x++) {
            set(origin, baseY, facing, x, 4, -4, Material.SPRUCE_PLANKS);
            set(origin, baseY, facing, x, 4, 4, Material.SPRUCE_PLANKS);
        }
        for (int z = -4; z <= 4; z++) {
            set(origin, baseY, facing, -4, 4, z, Material.SPRUCE_PLANKS);
            set(origin, baseY, facing, 4, 4, z, Material.SPRUCE_PLANKS);
        }

        // Стеклянные окна.
        for (int x : new int[]{-2, 2}) {
            for (int y = 2; y <= 3; y++) {
                set(origin, baseY, facing, x, y, 4, Material.GLASS_PANE);
                set(origin, baseY, facing, x, y, -4, Material.GLASS_PANE);
            }
        }
        for (int z : new int[]{-1, 1}) {
            for (int y = 2; y <= 3; y++) {
                set(origin, baseY, facing, 4, y, z, Material.GLASS_PANE);
                set(origin, baseY, facing, -4, y, z, Material.GLASS_PANE);
            }
        }

        placeDoor(origin, baseY, facing);

        // Крутая ступенчатая крыша с коньком.
        for (int step = 0; step <= 4; step++) {
            int halfWidth = 5 - step;
            int y = 5 + step;
            for (int x = -halfWidth; x <= halfWidth; x++) {
                for (int z = -5; z <= 5; z++) {
                    set(origin, baseY, facing, x, y, z, Material.DARK_OAK_PLANKS);
                }
            }
        }
        for (int z = -5; z <= 5; z++) {
            set(origin, baseY, facing, 0, 10, z, Material.DARK_OAK_PLANKS);
        }

        // Кирпичная труба с костром наверху.
        for (int y = 4; y <= 8; y++) {
            set(origin, baseY, facing, -3, y, -3, Material.BRICKS);
        }
        set(origin, baseY, facing, -3, 9, -3, Material.CAMPFIRE);

        // Небольшое крыльцо.
        set(origin, baseY, facing, 0, 0, 5, Material.STONE_BRICK_STAIRS);

        // Простая обстановка внутри домика.
        set(origin, baseY, facing, -2, 1, -2, Material.BARREL);
        set(origin, baseY, facing, 2, 1, -2, Material.CRAFTING_TABLE);
        set(origin, baseY, facing, 3, 1, -2, Material.BOOKSHELF);
        set(origin, baseY, facing, -3, 1, 1, Material.CAULDRON);
        set(origin, baseY, facing, 3, 1, 1, Material.CHEST);

        placeHangingLantern(origin, baseY, facing, 0, 4, 0);
        placeHangingLantern(origin, baseY, facing, -2, 4, 2);
    }

    private void placeDoor(Location origin, int baseY, BlockFace facing) {
        Block bottom = blockAt(origin, baseY, facing, 0, 1, 4);
        bottom.setType(Material.OAK_DOOR, false);
        Door bottomData = (Door) bottom.getBlockData();
        bottomData.setFacing(facing);
        bottomData.setHalf(Bisected.Half.BOTTOM);
        bottomData.setOpen(false);
        bottom.setBlockData(bottomData, false);

        Block top = blockAt(origin, baseY, facing, 0, 2, 4);
        top.setType(Material.OAK_DOOR, false);
        Door topData = (Door) top.getBlockData();
        topData.setFacing(facing);
        topData.setHalf(Bisected.Half.TOP);
        topData.setOpen(false);
        top.setBlockData(topData, false);
    }

    private void placeHangingLantern(
            Location origin, int baseY, BlockFace facing, int x, int y, int z) {
        Block block = blockAt(origin, baseY, facing, x, y, z);
        block.setType(Material.LANTERN, false);
        Lantern data = (Lantern) block.getBlockData();
        data.setHanging(true);
        block.setBlockData(data, false);
    }

    private void set(
            Location origin, int baseY, BlockFace facing,
            int localX, int yOffset, int localZ, Material material) {
        blockAt(origin, baseY, facing, localX, yOffset, localZ)
                .setType(material, false);
    }

    private Block blockAt(
            Location origin, int baseY, BlockFace facing,
            int localX, int yOffset, int localZ) {
        int worldX;
        int worldZ;

        switch (facing) {
            case WEST -> {
                worldX = -localZ;
                worldZ = localX;
            }
            case NORTH -> {
                worldX = -localX;
                worldZ = -localZ;
            }
            case EAST -> {
                worldX = localZ;
                worldZ = -localX;
            }
            case SOUTH -> {
                worldX = localX;
                worldZ = localZ;
            }
            default -> {
                worldX = localX;
                worldZ = localZ;
            }
        }

        World world = origin.getWorld();
        if (world == null) {
            throw new IllegalStateException("World disappeared while building the dungeon.");
        }
        return world.getBlockAt(
                origin.getBlockX() + worldX,
                baseY + yOffset,
                origin.getBlockZ() + worldZ
        );
    }
}
