package ru.voidsmp.accounts;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.util.List;

public final class AccountManagerScreen extends Screen {
    private final Screen parent;
    private TextFieldWidget nameField;
    private String status = "Добавь ник, чтобы сохранить профиль";

    public AccountManagerScreen(Screen parent) {
        super(Text.literal("Менеджер аккаунтов"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int center = width / 2;
        nameField = new TextFieldWidget(textRenderer, center - 100, 48, 200, 20, Text.literal("Ник"));
        nameField.setMaxLength(16);
        nameField.setPlaceholder(Text.literal("Введите ник"));
        addDrawableChild(nameField);

        addDrawableChild(ButtonWidget.builder(Text.literal("Добавить"), button -> {
            String name = nameField.getText().trim();
            if (OfflineAccountManager.add(name)) {
                status = "Профиль " + name + " добавлен";
                nameField.setText("");
                refresh();
            } else {
                status = "Неверный ник или он уже есть в списке";
            }
        }).dimensions(center - 100, 74, 200, 20).build());

        List<String> accounts = OfflineAccountManager.accounts();
        int y = 112;
        for (String account : accounts) {
            final String selected = account;
            addDrawableChild(ButtonWidget.builder(Text.literal("Сменить: " + selected), button -> {
                OfflineAccountManager.switchTo(selected);
                status = "Активный ник: " + selected + " — переподключись к серверу";
            }).dimensions(center - 100, y, 132, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Удалить"), button -> {
                OfflineAccountManager.remove(selected);
                status = "Профиль " + selected + " удалён";
                refresh();
            }).dimensions(center + 36, y, 64, 20).build());
            y += 24;
        }

        addDrawableChild(ButtonWidget.builder(Text.literal("Назад"), button -> client.setScreen(parent))
                .dimensions(center - 100, height - 32, 200, 20).build());
    }

    private void refresh() {
        clearChildren();
        init();
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        renderBackground(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 20, 0xFFFFFF);
        context.drawCenteredTextWithShadow(textRenderer, Text.literal(status), width / 2, height - 54, 0xAAAAAA);
        if (OfflineAccountManager.accounts().isEmpty()) {
            context.drawCenteredTextWithShadow(textRenderer, Text.literal("Список аккаунтов пуст"), width / 2, 108, 0x777777);
        }
        super.render(context, mouseX, mouseY, delta);
    }

    @Override
    public void close() {
        MinecraftClient.getInstance().setScreen(parent);
    }
}
