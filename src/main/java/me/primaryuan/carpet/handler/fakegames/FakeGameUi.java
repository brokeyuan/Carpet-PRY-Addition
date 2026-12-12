package me.primaryuan.carpet.handler.fakegames;

import net.minecraft.ChatFormatting;
import me.primaryuan.carpet.util.ChatButtons;
import net.minecraft.network.chat.MutableComponent;

public final class FakeGameUi {
    private FakeGameUi() {}

    public static MutableComponent button(String label, String command, String hover) {
        return ChatButtons.button(label, command, hover);
    }

    public static MutableComponent button(String label, String command, String hover, ChatFormatting color) {
        return ChatButtons.button(label, command, hover, color);
    }

    public static MutableComponent suggest(String label, String command, String hover, ChatFormatting color) {
        return ChatButtons.suggest(label, command, hover, color);
    }

    public static MutableComponent text(String value, ChatFormatting color) {
        return ChatButtons.text(value, color);
    }

    public static MutableComponent line(Object... parts) {
        return ChatButtons.line(parts);
    }

    public static MutableComponent separator() {
        return ChatButtons.separator();
    }
}
