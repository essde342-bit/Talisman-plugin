package ru.voidsmp.accounts.mixin;

import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.client.MinecraftClient;
import ru.voidsmp.accounts.AccountManagerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TitleScreen.class)
public class TitleScreenMixin {
    @Inject(method = "init", at = @At("TAIL"))
    private void voidsmp$addAccountsButton(CallbackInfo ci) {
        TitleScreen screen = (TitleScreen) (Object) this;
        int x = screen.width / 2 + 104;
        int y = screen.height / 4 + 72;
        screen.addDrawableChild(ButtonWidget.builder(Text.literal("Аккаунты"), button ->
                MinecraftClient.getInstance().setScreen(new AccountManagerScreen(screen)))
                .dimensions(x, y, 100, 20).build());
    }
}
