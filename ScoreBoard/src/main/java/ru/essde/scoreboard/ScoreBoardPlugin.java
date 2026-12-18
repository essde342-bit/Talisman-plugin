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
    private static final String KILLS_ENTRY = ChatColor.BLACK.toString();
    private static final String DEATHS_ENTRY = ChatColor.DARK_BLUE.toString();
    private static final String PLAYTIME_ENTRY = ChatColor.DARK_GREEN.toString();

    private final Map<UUID, Scoreboard> playerBoards = new HashMap<>();
    private final Map<UUID, Scoreboard> previousBoards = new HashMap<>();
    private BukkitTask updateTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);

        for (Player player : Bukkit.getOnlinePlayers()) {
            showBoard(player);
        }

        long interval = Math.max(10L, getConfig().getLong("update-interval-ticks", 20L));
        updateTask = Bukkit.getScheduler().runTaskTimer(this,
                () -> Bukkit.getOnlinePlayers().forEach(this::updateBoard), 20L, interval);

        getLogger().info("ScoreBoard enabled.");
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
                colorize(getConfig().getString("server-name", "&6&lVoidSMP"))
        );
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);

        addLine(board, objective, "sb_kills", KILLS_ENTRY, 3,
                getConfig().getString("labels.kills", "&fУбийства: "),
                getConfig().getString("values.kills", "&a"), "0");
        addLine(board, objective, "sb_deaths", DEATHS_ENTRY, 2,
                getConfig().getString("labels.deaths", "&fСмерти: "),
                getConfig().getString("values.deaths", "&c"), "0");
        addLine(board, objective, "sb_playtime", PLAYTIME_ENTRY, 1,
                getConfig().getString("labels.playtime", "&fНаигранно: "),
                getConfig().getString("values.playtime", "&e"), "0м");

        playerBoards.put(id, board);
        player.setScoreboard(board);
        updateBoard(player);
    }

    private void addLine(Scoreboard board, Objective objective, String teamName, String entry,
                         int score, String label, String valueColor, String initialValue) {
        Team team = board.registerNewTeam(teamName);
        team.addEntry(entry);
        team.setPrefix(colorize(label));
        team.setSuffix(colorize(valueColor) + initialValue);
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

        kills.setSuffix(colorize(getConfig().getString("values.kills", "&a")) + killCount);
        deaths.setSuffix(colorize(getConfig().getString("values.deaths", "&c")) + deathCount);
        playtime.setSuffix(colorize(getConfig().getString("values.playtime", "&e")) + formatPlaytime(totalSeconds));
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

    private String colorize(String text) {
        return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text);
    }
}
