package ru.voidsmp.accounts;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.session.Session;
import ru.voidsmp.accounts.mixin.MinecraftClientAccessor;

import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

public final class OfflineAccountManager {
    public static final String MOD_ID = "offline_account_manager";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type LIST_TYPE = new TypeToken<List<String>>() {}.getType();
    private static final Pattern VALID_NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("offline-account-manager.json");
    private static final List<String> ACCOUNTS = new ArrayList<>();

    private OfflineAccountManager() {}

    public static void load() {
        if (!Files.exists(FILE)) return;
        try (Reader reader = Files.newBufferedReader(FILE, StandardCharsets.UTF_8)) {
            List<String> loaded = GSON.fromJson(reader, LIST_TYPE);
            if (loaded != null) {
                ACCOUNTS.clear();
                for (String name : loaded) if (isValidName(name) && !ACCOUNTS.contains(name)) ACCOUNTS.add(name);
            }
        } catch (Exception exception) {
            System.err.println("[OfflineAccountManager] Could not read config: " + exception.getMessage());
        }
    }

    public static void save() {
        try {
            Files.createDirectories(FILE.getParent());
            try (Writer writer = Files.newBufferedWriter(FILE, StandardCharsets.UTF_8)) {
                GSON.toJson(ACCOUNTS, LIST_TYPE, writer);
            }
        } catch (Exception exception) {
            System.err.println("[OfflineAccountManager] Could not save config: " + exception.getMessage());
        }
    }

    public static List<String> accounts() { return List.copyOf(ACCOUNTS); }

    public static boolean add(String name) {
        if (!isValidName(name) || ACCOUNTS.contains(name)) return false;
        ACCOUNTS.add(name);
        save();
        return true;
    }

    public static void remove(String name) {
        ACCOUNTS.remove(name);
        save();
    }

    public static boolean isValidName(String name) {
        return name != null && VALID_NAME.matcher(name).matches();
    }

    public static void switchTo(String name) {
        if (!isValidName(name)) return;
        UUID offlineUuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
        Session session = new Session(name, offlineUuid, "0", Optional.empty(), Optional.empty(), Session.AccountType.LEGACY);
        ((MinecraftClientAccessor) MinecraftClient.getInstance()).voidsmp$setSession(session);
    }
}
