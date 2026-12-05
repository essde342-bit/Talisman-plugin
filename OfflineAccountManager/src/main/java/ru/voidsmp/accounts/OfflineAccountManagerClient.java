package ru.voidsmp.accounts;

import net.fabricmc.api.ClientModInitializer;

public final class OfflineAccountManagerClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        OfflineAccountManager.load();
    }
}
