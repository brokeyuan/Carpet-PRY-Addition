package me.primaryuan.carpet.command;

import me.primaryuan.carpet.replay.common.ReplayPermissions;
import me.primaryuan.carpet.replay.phantom.PhantomEntityTracker;
import me.primaryuan.carpet.replay.storage.ReplayLibrary;
import me.primaryuan.carpet.replay.storage.ReplayStorage;
import me.primaryuan.carpet.util.ChatButtons;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

final class ReplayLibraryPanel {
    private ReplayLibraryPanel() {}

    private static final DateTimeFormatter DATE_FMT =
            DateTimeFormatter.ofPattern("yyyy/MM/dd");
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int PAGE_SIZE = 5;

    static void send(ServerPlayer player, MinecraftServer server, String from, int page, boolean canPlay)
    {
        var result = ReplayLibrary.entries(server, player.getStringUUID(), ReplayPermissions.isAdmin(player), from);
        String title = switch (from)
        {
            case "fav" -> "收藏录像";
            case "mine" -> "我的录像";
            default -> "录像列表";
        };
        player.sendSystemMessage(ReplayUi.text(title, ChatFormatting.BOLD));
        if (result.isEmpty())
        {
            player.sendSystemMessage(ReplayUi.text("收藏读取失败，请管理员检查收藏文件",
                    ChatFormatting.RED));
            player.sendSystemMessage(ReplayUi.button("返回", "/playerrecord", null, ChatFormatting.GRAY));
            return;
        }
        var all = result.orElseThrow();
        if (all.isEmpty())
        {
            player.sendSystemMessage(ReplayUi.gray("（没有录像）"));
        }
        int pages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int cur = Math.min(Math.max(page, 1), pages);
        for (int i = (cur - 1) * PAGE_SIZE; i < Math.min(cur * PAGE_SIZE, all.size()); i++)
        {
            ReplayStorage.ReplayEntry e = all.get(i);
            String click = "/playerrecord info " + e.recordingId() + " " + from + " " + cur;
            String hover = "点击查看操作"
                    + "\n录制者: " + e.ownerName()
                    + "\n访问范围: " + ReplayUi.accessName(e.access())
                    + (e.recovered() ? "\n状态: 异常恢复（可能缺少最后一段）" : "")
                    + "\n起点: " + ReplayUi.shortDim(e.initialDimension())
                    + String.format(" %.1f %.1f %.1f", e.initialX(), e.initialY(), e.initialZ());
            player.sendSystemMessage(summaryLine(e, click, hover));
        }
        var nav = ReplayUi.line(ReplayUi.gray(" "));
        String listCmd = switch (from)
        {
            case "fav" -> "favlist";
            case "mine" -> "list mine";
            default -> "list";
        };
        appendNav(nav, all.isEmpty() ? null : "/playerrecord " + listCmd + " " + Math.max(1, cur - 1),
                cur > 1, "上一页");
        appendNav(nav, all.isEmpty() ? null : "/playerrecord " + listCmd + " " + Math.min(pages, cur + 1),
                cur < pages, "下一页");
        player.sendSystemMessage(nav);
        var filters = ReplayUi.line();
        if (!"all".equals(from))
        {
            filters.append(ReplayUi.button("全部", "/playerrecord list 1", null, ChatFormatting.AQUA));
            filters.append(" ");
        }
        if (!"mine".equals(from))
        {
            filters.append(ReplayUi.button("只看我的", "/playerrecord list mine 1", null, ChatFormatting.AQUA));
            filters.append(" ");
        }
        if (!"fav".equals(from))
        {
            filters.append(ReplayUi.button("收藏", "/playerrecord favlist 1", null, ChatFormatting.AQUA));
            filters.append(" ");
        }
        if (canPlay)
        {
            filters.append(ReplayUi.button("运行中的回放(" + PhantomEntityTracker.activeCount() + ")",
                    "/playereplay playings", null, ChatFormatting.AQUA));
            filters.append(" ");
        }
        filters.append(ReplayUi.button("返回", "/playerrecord", null, ChatFormatting.GRAY));
        player.sendSystemMessage(filters);
    }

    /** 统一摘要行：名称 · yyyy/MM/dd · HH:mm:ss · mm:ss */
    static MutableComponent summaryLine(ReplayStorage.ReplayEntry e, String click, String hover)
    {
        Instant at = Instant.ofEpochMilli(e.createdAt());
        String date = DATE_FMT.format(at.atZone(ZoneId.systemDefault()));
        String time = TIME_FMT.format(at.atZone(ZoneId.systemDefault()));
        MutableComponent line = ReplayUi.line(
                ReplayUi.text(e.name(), ChatFormatting.WHITE), " · ",
                ReplayUi.gray(date + " · " + time + " · " + ReplayUi.fmtDuration(e.durationTicks())));
        if (click != null || hover != null)
        {
            java.util.function.UnaryOperator<net.minecraft.network.chat.Style> decorate = style ->
            {
                net.minecraft.network.chat.Style s = style;
                if (click != null)
                {
                    s = s.withClickEvent(ChatButtons.runCommand(click));
                }
                if (hover != null)
                {
                    s = s.withHoverEvent(ChatButtons.showText(
                            Component.literal(hover).withStyle(ChatFormatting.GRAY)));
                }
                return s;
            };
            line.withStyle(decorate);
            for (net.minecraft.network.chat.Component child : line.getSiblings())
            {
                if (child instanceof MutableComponent mc)
                {
                    mc.withStyle(decorate);
                }
            }
        }
        return line;
    }

    private static void appendNav(MutableComponent line, String command, boolean active, String label)
    {
        if (active && command != null)
        {
            line.append(ReplayUi.button(label, command, null, ChatFormatting.AQUA));
        }
        else
        {
            line.append(Component.literal("[" + label + "]").withStyle(ChatFormatting.DARK_GRAY));
        }
    }

}
