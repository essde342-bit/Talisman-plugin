package ru.essde.diet;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class DietSystemPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private static final String MOD_MOVEMENT = "diet_movement";
    private static final String MOD_ATTACK_SPEED = "diet_attack_speed";
    private static final String MOD_JUMP = "diet_jump";
    private static final String MOD_ATTACK_DAMAGE = "diet_attack_damage";

    private final Map<UUID, PlayerProfile> profiles = new HashMap<>();
    private final Map<Material, FoodKind> foodKinds = new EnumMap<>(Material.class);
    private File dataFile;
    private long windowMillis;
    private long effectIntervalMillis;
    private int minimumMeals;
    private double dominanceThreshold;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        dataFile = new File(getDataFolder(), "data.yml");
        loadFoodConfiguration();
        loadData();

        getServer().getPluginManager().registerEvents(this, this);
        if (getCommand("diet") != null) {
            getCommand("diet").setExecutor(this);
        }

        long updateTicks = Math.max(20L, getConfig().getLong("update-interval-seconds", 30L) * 20L);
        long saveTicks = Math.max(20L, getConfig().getLong("save-interval-seconds", 60L) * 20L);
        getServer().getScheduler().runTaskTimer(this, this::updateOnlinePlayers, updateTicks, updateTicks);
        getServer().getScheduler().runTaskTimer(this, this::saveData, saveTicks, saveTicks);

        getLogger().info("DietSystem enabled. Loaded " + profiles.size() + " player profiles.");
    }

    @Override
    public void onDisable() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            clearModifiers(player);
        }
        saveData();
    }

    private void loadFoodConfiguration() {
        reloadConfig();
        windowMillis = Math.max(1L, getConfig().getLong("diet-window-minutes", 60L)) * 60_000L;
        minimumMeals = Math.max(1, getConfig().getInt("minimum-meals", 3));
        dominanceThreshold = Math.max(0.51, Math.min(0.95, getConfig().getDouble("dominance-threshold", 0.65)));
        effectIntervalMillis = Math.max(1L,
                getConfig().getLong("effects.vegetable.periodic-effect.interval-minutes", 25L)) * 60_000L;

        foodKinds.clear();
        registerFoods("foods.meat", FoodKind.MEAT);
        registerFoods("foods.vegetable", FoodKind.VEGETABLE);
        registerFoods("foods.balanced", FoodKind.BALANCED);
    }

    private void registerFoods(String path, FoodKind kind) {
        for (String materialName : getConfig().getStringList(path)) {
            Material material = Material.matchMaterial(materialName.trim().toUpperCase(Locale.ROOT));
            if (material == null) {
                getLogger().warning("Unknown material in " + path + ": " + materialName);
                continue;
            }
            FoodKind previous = foodKinds.put(material, kind);
            if (previous != null && previous != kind) {
                getLogger().warning(material + " was listed in more than one food category. "
                        + "The category from " + path + " will be used.");
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFoodEaten(PlayerItemConsumeEvent event) {
        FoodKind kind = foodKinds.get(event.getItem().getType());
        if (kind == null) {
            return;
        }

        PlayerProfile profile = profiles.computeIfAbsent(event.getPlayer().getUniqueId(), id -> new PlayerProfile());
        long now = System.currentTimeMillis();
        profile.meals.add(new Meal(kind, now));
        profile.prune(now - windowMillis);

        evaluateDiet(event.getPlayer(), profile, now);
        saveData();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Bukkit.getScheduler().runTask(this, () -> {
            Player player = event.getPlayer();
            PlayerProfile profile = profiles.computeIfAbsent(player.getUniqueId(), id -> new PlayerProfile());
            profile.prune(System.currentTimeMillis() - windowMillis);
            evaluateDiet(player, profile, System.currentTimeMillis());
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        clearModifiers(event.getPlayer());
        saveData();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("dietsystem.admin")) {
                sender.sendMessage("§cУ тебя нет прав.");
                return true;
            }
            reloadConfig();
            loadFoodConfiguration();
            for (Player player : Bukkit.getOnlinePlayers()) {
                PlayerProfile profile = profiles.computeIfAbsent(player.getUniqueId(), id -> new PlayerProfile());
                profile.prune(System.currentTimeMillis() - windowMillis);
                evaluateDiet(player, profile, System.currentTimeMillis());
            }
            sender.sendMessage("§aНастройки DietSystem перезагружены.");
            return true;
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage("Эту команду может использовать только игрок.");
            return true;
        }
        if (!player.hasPermission("dietsystem.use")) {
            player.sendMessage("§cУ тебя нет прав.");
            return true;
        }

        showDiet(player);
        return true;
    }

    private void showDiet(Player player) {
        PlayerProfile profile = profiles.computeIfAbsent(player.getUniqueId(), id -> new PlayerProfile());
        long now = System.currentTimeMillis();
        profile.prune(now - windowMillis);
        DietStats stats = calculate(profile);

        player.sendMessage("§8§m------------------------------");
        player.sendMessage("§6§lТВОЁ ПИТАНИЕ");
        player.sendMessage("§7Рацион: " + stats.diet().displayName);
        player.sendMessage("§7За последний час:");
        player.sendMessage("§cМясо: §f" + stats.meatMeals()
                + " §7| §aРастительная еда: §f" + stats.vegetableMeals()
                + " §7| §eСупы: §f" + stats.balancedMeals());

        switch (stats.diet()) {
            case MEAT -> player.sendMessage("§7Эффекты: §cснижены скорость, прыжок и скорость атаки.");
            case VEGETABLE -> {
                player.sendMessage("§7Эффект: §cснижена сила атаки.");
                long remaining = Math.max(0L, profile.nextVegetableEffectAt - now);
                if (profile.nextVegetableEffectAt > 0L) {
                    player.sendMessage("§7Следующий случайный эффект: §f" + formatDuration(remaining));
                }
            }
            case BALANCED -> player.sendMessage("§7Эффекты: §aповышены скорость, прыжок и скорость атаки.");
            case NEUTRAL -> player.sendMessage("§7Пока недостаточно данных о питании. Ешь разнообразную еду.");
        }
        player.sendMessage("§8§m------------------------------");
    }

    private void evaluateDiet(Player player, PlayerProfile profile, long now) {
        profile.prune(now - windowMillis);
        DietStats stats = calculate(profile);
        DietType previous = profile.currentDiet;
        DietType next = stats.diet();

        if (next != previous) {
            profile.currentDiet = next;
            if (next == DietType.VEGETABLE) {
                profile.nextVegetableEffectAt = now + effectIntervalMillis;
            } else {
                profile.nextVegetableEffectAt = 0L;
            }

            String message = getConfig().getString("messages.diet-changed",
                    "§eТвой тип питания изменился: §f{diet}");
            player.sendMessage(message.replace("{diet}", next.displayName));
        }

        applyModifiers(player, next, stats);
        if (next == DietType.VEGETABLE) {
            handleVegetableEffect(player, profile, now);
        }
    }

    private DietStats calculate(PlayerProfile profile) {
        int meatMeals = 0;
        int vegetableMeals = 0;
        int balancedMeals = 0;

        for (Meal meal : profile.meals) {
            switch (meal.kind()) {
                case MEAT -> meatMeals++;
                case VEGETABLE -> vegetableMeals++;
                case BALANCED -> balancedMeals++;
            }
        }

        int totalMeals = meatMeals + vegetableMeals + balancedMeals;
        if (totalMeals < minimumMeals) {
            return new DietStats(DietType.NEUTRAL, meatMeals, vegetableMeals, balancedMeals, 0.5);
        }

        double meatScore = meatMeals + balancedMeals;
        double vegetableScore = vegetableMeals + balancedMeals;
        double totalScore = meatScore + vegetableScore;
        double meatShare = totalScore == 0 ? 0.5 : meatScore / totalScore;

        DietType diet;
        if (meatShare >= dominanceThreshold) {
            diet = DietType.MEAT;
        } else if (meatShare <= 1.0 - dominanceThreshold) {
            diet = DietType.VEGETABLE;
        } else {
            diet = DietType.BALANCED;
        }

        return new DietStats(diet, meatMeals, vegetableMeals, balancedMeals, meatShare);
    }

    private void applyModifiers(Player player, DietType diet, DietStats stats) {
        clearModifiers(player);

        double severity = 0.0;
        if (diet == DietType.MEAT) {
            severity = clamp((stats.meatShare() - dominanceThreshold) / (1.0 - dominanceThreshold), 0.0, 1.0);
        } else if (diet == DietType.VEGETABLE) {
            double vegetableShare = 1.0 - stats.meatShare();
            severity = clamp((vegetableShare - dominanceThreshold) / (1.0 - dominanceThreshold), 0.0, 1.0);
        }

        switch (diet) {
            case MEAT -> {
                addModifier(player, Attribute.MOVEMENT_SPEED, MOD_MOVEMENT,
                        interpolate(-0.04, getConfig().getDouble("effects.meat.movement-speed", -0.14), severity));
                addModifier(player, Attribute.ATTACK_SPEED, MOD_ATTACK_SPEED,
                        interpolate(-0.04, getConfig().getDouble("effects.meat.attack-speed", -0.14), severity));
                addModifier(player, Attribute.JUMP_STRENGTH, MOD_JUMP,
                        interpolate(-0.03, getConfig().getDouble("effects.meat.jump-strength", -0.10), severity));
            }
            case VEGETABLE -> addModifier(player, Attribute.ATTACK_DAMAGE, MOD_ATTACK_DAMAGE,
                    interpolate(-0.04, getConfig().getDouble("effects.vegetable.attack-damage", -0.16), severity));
            case BALANCED -> {
                addModifier(player, Attribute.MOVEMENT_SPEED, MOD_MOVEMENT,
                        getConfig().getDouble("effects.balanced.movement-speed", 0.06));
                addModifier(player, Attribute.JUMP_STRENGTH, MOD_JUMP,
                        getConfig().getDouble("effects.balanced.jump-strength", 0.12));
                addModifier(player, Attribute.ATTACK_SPEED, MOD_ATTACK_SPEED,
                        getConfig().getDouble("effects.balanced.attack-speed", 0.10));
            }
            case NEUTRAL -> {
                // No modifiers until enough food has been tracked.
            }
        }
    }

    private void addModifier(Player player, Attribute attributeType, String keyName, double amount) {
        AttributeInstance attribute = player.getAttribute(attributeType);
        if (attribute == null) {
            return;
        }

        NamespacedKey key = new NamespacedKey(this, keyName);
        attribute.getModifiers().stream()
                .filter(modifier -> modifier.getKey().equals(key))
                .toList()
                .forEach(attribute::removeModifier);

        if (Math.abs(amount) < 0.0001) {
            return;
        }

        attribute.addModifier(new AttributeModifier(
                key,
                amount,
                AttributeModifier.Operation.MULTIPLY_SCALAR_1
        ));
    }

    private void clearModifiers(Player player) {
        removeModifier(player, Attribute.MOVEMENT_SPEED, MOD_MOVEMENT);
        removeModifier(player, Attribute.ATTACK_SPEED, MOD_ATTACK_SPEED);
        removeModifier(player, Attribute.JUMP_STRENGTH, MOD_JUMP);
        removeModifier(player, Attribute.ATTACK_DAMAGE, MOD_ATTACK_DAMAGE);
    }

    private void removeModifier(Player player, Attribute attributeType, String keyName) {
        AttributeInstance attribute = player.getAttribute(attributeType);
        if (attribute == null) {
            return;
        }
        NamespacedKey key = new NamespacedKey(this, keyName);
        attribute.getModifiers().stream()
                .filter(modifier -> modifier.getKey().equals(key))
                .toList()
                .forEach(attribute::removeModifier);
    }

    private void handleVegetableEffect(Player player, PlayerProfile profile, long now) {
        if (profile.nextVegetableEffectAt <= 0L) {
            profile.nextVegetableEffectAt = now + effectIntervalMillis;
            return;
        }
        if (now < profile.nextVegetableEffectAt) {
            return;
        }

        List<String> choices = getConfig().getStringList("effects.vegetable.periodic-effect.choices");
        String chosen = choices.isEmpty()
                ? (ThreadLocalRandom.current().nextBoolean() ? "NAUSEA" : "DARKNESS")
                : choices.get(ThreadLocalRandom.current().nextInt(choices.size()));

        PotionEffectType type = chosen.equalsIgnoreCase("DARKNESS")
                ? PotionEffectType.DARKNESS
                : PotionEffectType.NAUSEA;
        int durationSeconds = Math.max(1,
                getConfig().getInt("effects.vegetable.periodic-effect.duration-seconds", 10));
        player.addPotionEffect(new PotionEffect(type, durationSeconds * 20, 0, false, true, true), true);
        player.sendMessage(type == PotionEffectType.DARKNESS
                ? "§5Ты чувствуешь сильное головокружение..."
                : "§dТебя начинает тошнить...");
        profile.nextVegetableEffectAt = now + effectIntervalMillis;
    }

    private void updateOnlinePlayers() {
        long now = System.currentTimeMillis();
        for (Player player : Bukkit.getOnlinePlayers()) {
            PlayerProfile profile = profiles.computeIfAbsent(player.getUniqueId(), id -> new PlayerProfile());
            evaluateDiet(player, profile, now);
        }
    }

    private void loadData() {
        if (!dataFile.exists()) {
            return;
        }
        YamlConfiguration data = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection players = data.getConfigurationSection("players");
        if (players == null) {
            return;
        }

        for (String id : players.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(id);
                ConfigurationSection section = players.getConfigurationSection(id);
                if (section == null) {
                    continue;
                }

                PlayerProfile profile = new PlayerProfile();
                String dietName = section.getString("current-diet", "NEUTRAL");
                try {
                    profile.currentDiet = DietType.valueOf(dietName.toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException ignored) {
                    profile.currentDiet = DietType.NEUTRAL;
                }
                profile.nextVegetableEffectAt = section.getLong("next-vegetable-effect-at", 0L);

                for (Map<?, ?> row : section.getMapList("meals")) {
                    Object kindValue = row.get("kind");
                    Object timeValue = row.get("time");
                    if (kindValue == null || !(timeValue instanceof Number timeNumber)) {
                        continue;
                    }
                    try {
                        FoodKind kind = FoodKind.valueOf(String.valueOf(kindValue).toUpperCase(Locale.ROOT));
                        profile.meals.add(new Meal(kind, timeNumber.longValue()));
                    } catch (IllegalArgumentException ignored) {
                        // Ignore outdated or manually edited entries.
                    }
                }

                profile.prune(System.currentTimeMillis() - windowMillis);
                profiles.put(uuid, profile);
            } catch (IllegalArgumentException exception) {
                getLogger().warning("Skipped invalid DietSystem player profile: " + id);
            }
        }
    }

    private void saveData() {
        if (dataFile == null) {
            return;
        }
        YamlConfiguration data = new YamlConfiguration();

        for (Map.Entry<UUID, PlayerProfile> entry : profiles.entrySet()) {
            String path = "players." + entry.getKey();
            PlayerProfile profile = entry.getValue();
            data.set(path + ".current-diet", profile.currentDiet.name());
            data.set(path + ".next-vegetable-effect-at", profile.nextVegetableEffectAt);

            List<Map<String, Object>> mealRows = new ArrayList<>();
            for (Meal meal : profile.meals) {
                Map<String, Object> row = new HashMap<>();
                row.put("kind", meal.kind().name());
                row.put("time", meal.time());
                mealRows.add(row);
            }
            data.set(path + ".meals", mealRows);
        }

        try {
            if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
                getLogger().severe("Could not create DietSystem data folder.");
                return;
            }
            data.save(dataFile);
        } catch (IOException exception) {
            getLogger().severe("Could not save data.yml: " + exception.getMessage());
        }
    }

    private String formatDuration(long millis) {
        long seconds = Math.max(0L, millis / 1000L);
        long minutes = seconds / 60L;
        long remainingSeconds = seconds % 60L;
        return minutes + " мин. " + remainingSeconds + " сек.";
    }

    private double interpolate(double minimum, double maximum, double factor) {
        return minimum + (maximum - minimum) * clamp(factor, 0.0, 1.0);
    }

    private double clamp(double value, double minimum, double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private enum FoodKind {
        MEAT,
        VEGETABLE,
        BALANCED
    }

    private enum DietType {
        NEUTRAL("Недостаточно данных"),
        MEAT("Преимущественно мясо"),
        VEGETABLE("Преимущественно овощи"),
        BALANCED("Сбалансированное питание");

        private final String displayName;

        DietType(String displayName) {
            this.displayName = displayName;
        }
    }

    private record Meal(FoodKind kind, long time) {
    }

    private record DietStats(
            DietType diet,
            int meatMeals,
            int vegetableMeals,
            int balancedMeals,
            double meatShare
    ) {
    }

    private static final class PlayerProfile {
        private final List<Meal> meals = new ArrayList<>();
        private DietType currentDiet = DietType.NEUTRAL;
        private long nextVegetableEffectAt;

        private void prune(long cutoff) {
            Iterator<Meal> iterator = meals.iterator();
            while (iterator.hasNext()) {
                if (iterator.next().time() < cutoff) {
                    iterator.remove();
                }
            }
        }
    }
}
