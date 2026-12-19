package ru.essde.scoreboard;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;
import org.bukkit.scoreboard.Team;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class ScoreBoardPlugin extends JavaPlugin implements Listener {
    private static final String OBJECTIVE_NAME = "voidsmp_stats";

    private static final String TOP_ENTRY = ChatColor.BLACK.toString();
    private static final String KILLS_ENTRY = ChatColor.DARK_BLUE.toString();
    private static final String DEATHS_ENTRY = ChatColor.DARK_GREEN.toString();
    private static final String PLAYTIME_ENTRY = ChatColor.DARK_AQUA.toString();
    private static final String BOTTOM_ENTRY = ChatColor.DARK_RED.toString();

    private final Map<UUID, Scoreboard> playerBoards = new HashMap<>();
    private final Map<UUID, Scoreboard> previousBoards = new HashMap<>();
    private BukkitTask updateTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        migrateOldDefaults();
        getServer().getPluginManager().registerEvents(this, this);

        for (Player player : Bukkit.getOnlinePlayers()) {
            showBoard(player);
        }

        long interval = Math.max(10L, getConfig().getLong("update-interval-ticks", 20L));
        updateTask = Bukkit.getScheduler().runTaskTimer(this,
                () -> Bukkit.getOnlinePlayers().forEach(this::updateBoard), 20L, interval);

        getLogger().info("VOID SMP scoreboard enabled.");
    }

    @Override
    public void onDisable() {
        if (updateTask != null) {
            updateTask.cancel();
        }

        for (Player player : Bukkit.getOnlinePlayers()) {
            Scoreboard previous = previousBoards.get(player.getUniqueId());
            Scoreboard current = playerBoards.get(player.getUniqueId());
            if (previous != null && current != null && player.getScoreboard() == current) {
                player.setScoreboard(previous);
            }
        }
        playerBoards.clear();
        previousBoards.clear();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Bukkit.getScheduler().runTask(this, () -> showBoard(event.getPlayer()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        playerBoards.remove(id);
        previousBoards.remove(id);
    }

    private void showBoard(Player player) {
        if (!player.isOnline()) {
            return;
        }

        ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null) {
            getLogger().warning("Scoreboard manager is unavailable.");
            return;
        }

        UUID id = player.getUniqueId();
        previousBoards.putIfAbsent(id, player.getScoreboard());

        Scoreboard board = manager.getNewScoreboard();
        Objective objective = board.registerNewObjective(
                OBJECTIVE_NAME,
                "dummy",
                colorize(getConfig().getString("server-name", "&c&lVOID SMP"))
        );
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);

        addStaticLine(board, objective, "sb_top", TOP_ENTRY, 5, "&c┏━━━━━━━━━━━━━━━━━━┓");

        addDynamicLine(board, objective, "sb_kills", KILLS_ENTRY, 4,
                getConfig().getString("labels.kills", "&fУбийства: "),
                getConfig().getString("values.kills", "&e"), "0");

        addDynamicLine(board, objective, "sb_deaths", DEATHS_ENTRY, 3,
                getConfig().getString("labels.deaths", "&fСмерти: "),
                getConfig().getString("values.deaths", "&c"), "0");

        addDynamicLine(board, objective, "sb_playtime", PLAYTIME_ENTRY, 2,
                getConfig().getString("labels.playtime", "&fНаиграно: "),
                getConfig().getString("values.playtime", "&b"), "0м");

        addStaticLine(board, objective, "sb_bottom", BOTTOM_ENTRY, 1, "&c┗━━━━━━━━━━━━━━━━━━┛");

        playerBoards.put(id, board);
        player.setScoreboard(board);
        updateBoard(player);
    }

    private void addStaticLine(Scoreboard board, Objective objective, String teamName,
                               String entry, int score, String text) {
        Team team = board.registerNewTeam(teamName);
        team.addEntry(entry);
        team.setPrefix(colorize(text));
        objective.getScore(entry).setScore(score);
    }

    private void addDynamicLine(Scoreboard board, Objective objective, String teamName,
                                String entry, int score, String label,
                                String valueColor, String initialValue) {
        Team team = board.registerNewTeam(teamName);
        team.addEntry(entry);
        team.setPrefix(colorize("&c┃ ") + colorize(label));
        team.setSuffix(colorize(valueColor) + initialValue + colorize(" &c┃"));
        objective.getScore(entry).setScore(score);
    }

    private void updateBoard(Player player) {
        Scoreboard board = playerBoards.get(player.getUniqueId());
        if (board == null || !player.isOnline()) {
            return;
        }

        Team kills = board.getTeam("sb_kills");
        Team deaths = board.getTeam("sb_deaths");
        Team playtime = board.getTeam("sb_playtime");
        if (kills == null || deaths == null || playtime == null) {
            return;
        }

        int killCount = player.getStatistic(Statistic.PLAYER_KILLS);
        int deathCount = player.getStatistic(Statistic.DEATHS);
        long totalSeconds = Math.max(0L, player.getStatistic(Statistic.PLAY_ONE_MINUTE)) / 20L;

        kills.setSuffix(colorize(getConfig().getString("values.kills", "&e"))
                + killCount + colorize(" &c┃"));
        deaths.setSuffix(colorize(getConfig().getString("values.deaths", "&c"))
                + deathCount + colorize(" &c┃"));
        playtime.setSuffix(colorize(getConfig().getString("values.playtime", "&b"))
                + formatPlaytime(totalSeconds) + colorize(" &c┃"));
    }

    private String formatPlaytime(long totalSeconds) {
        long days = totalSeconds / 86_400L;
        long hours = (totalSeconds % 86_400L) / 3_600L;
        long minutes = (totalSeconds % 3_600L) / 60L;

        if (days > 0) {
            return days + "д " + hours + "ч";
        }
        if (hours > 0) {
            return hours + "ч " + minutes + "м";
        }
        return minutes + "м";
    }

    private void migrateOldDefaults() {
        boolean changed = false;

        if ("&6&lVoidSMP".equals(getConfig().getString("server-name"))) {
            getConfig().set("server-name", "&c&lVOID SMP");
            changed = true;
        }
        if ("&fНаигранно: ".equals(getConfig().getString("labels.playtime"))) {
            getConfig().set("labels.playtime", "&fНаиграно: ");
            changed = true;
        }
        if ("&a".equals(getConfig().getString("values.kills"))) {
            getConfig().set("values.kills", "&e");
            changed = true;
        }
        if ("&e".equals(getConfig().getString("values.playtime"))) {
            getConfig().set("values.playtime", "&b");
            changed = true;
        }

        if (changed) {
            saveConfig();
        }
    }

    private String colorize(String text) {
        return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text);
    }
}
