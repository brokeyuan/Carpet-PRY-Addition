package me.primaryuan.carpet.command;

import me.primaryuan.carpet.replay.common.ReplayAccess;
import me.primaryuan.carpet.util.ChatButtons;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** 录像面板的时间、维度和带标题的悬停提示。 */
public final class ReplayUi
{
    private ReplayUi() {}

    static String fmtDuration(int ticks)
    {
        int s = ticks / 20;
        return String.format("%02d:%02d", s / 60, s % 60);
    }

    static String shortDim(String dimKey)
    {
        return switch (dimKey)
        {
            case "minecraft:overworld" -> "主世界";
            case "minecraft:the_nether" -> "下界";
            case "minecraft:the_end" -> "末地";
            default -> dimKey;
        };
    }

    static String accessName(ReplayAccess access)
    {
        return access == ReplayAccess.PRIVATE ? "私有" : "公开";
    }

    /** 可点击按钮：[标签] */
    public static MutableComponent button(String label, String command, String hoverKey, ChatFormatting color)
    {
        return ChatButtons.clickable(label, ChatButtons.runCommand(command), hover(label, hoverKey), color);
    }

    /** 可点击按钮：点击后把命令填入聊天输入框（供补齐参数后回车执行） */
    public static MutableComponent suggest(String label, String command, String hoverKey, ChatFormatting color)
    {
        return ChatButtons.clickable(label, ChatButtons.suggestCommand(command), hover(label, hoverKey), color);
    }

    public static MutableComponent text(String s, ChatFormatting color)
    {
        return ChatButtons.text(s, color);
    }

    /** 带悬停提示的文本 */
    public static MutableComponent text(String s, ChatFormatting color, String hover)
    {
        return Component.literal(s).withStyle(color)
                .withStyle(style -> style.withHoverEvent(ChatButtons.showText(
                        Component.literal(hover).withStyle(ChatFormatting.GRAY))));
    }

    public static MutableComponent gray(String s)
    {
        return Component.literal(s).withStyle(ChatFormatting.GRAY);
    }

    /** 组合一行：parts 逐个 append */
    public static MutableComponent line(Object... parts)
    {
        MutableComponent root = Component.literal("");
        for (Object p : parts)
        {
            if (p instanceof String s)
            {
                root.append(Component.literal(s));
            }
            else if (p instanceof MutableComponent m)
            {
                root.append(m);
            }
        }
        return root;
    }

    /** 面板分隔行 */
    public static MutableComponent sep()
    {
        return ChatButtons.separator();
    }

    private static Component hover(String label, String hover)
    {
        return hover == null || hover.isEmpty() ? Component.literal(label)
                : Component.literal(label + "\n" + hover).withStyle(ChatFormatting.GRAY);
    }
}
