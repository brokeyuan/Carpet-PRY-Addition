package me.primaryuan.carpet.command;

import me.primaryuan.carpet.replay.common.ReplayAccess;
import me.primaryuan.carpet.replay.common.ReplayParticipant;
import me.primaryuan.carpet.replay.common.ReplayPermissions;
import me.primaryuan.carpet.replay.recorder.RecordingRoster;
import me.primaryuan.carpet.replay.recorder.RecordingTask;
import net.minecraft.ChatFormatting;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

final class RecordingPanel
{
    private RecordingPanel() {}

    static void send(ServerPlayer player, RecordingTask task, boolean fresh)
    {
        if (task == null)
        {
            player.sendSystemMessage(ReplayUi.text("玩家录制", ChatFormatting.BOLD));
            player.sendSystemMessage(ReplayUi.line(
                    ReplayUi.button("开始录制", "/playerrecord record", "先选择录制对象，再开始采集", ChatFormatting.GREEN),
                    " ",
                    ReplayUi.button("录像列表", "/playerrecord list", null, ChatFormatting.AQUA)));
            return;
        }
        if (task.preparing())
        {
            sendPreparePanel(player, task);
            return;
        }
        sendRecordingPanel(player, task, fresh);
    }

    /** 供 /playerscript record 复用同一准备流程 */
    static void sendPreparePanel(ServerPlayer player, RecordingTask task)
    {
        player.sendSystemMessage(ReplayUi.text("准备录制", ChatFormatting.BOLD));
        String self = task.roster.selfSelected() ? "自己" : "（未选择自己）";
        player.sendSystemMessage(ReplayUi.line(
                "录制对象：", ReplayUi.text(self, ChatFormatting.WHITE), " ",
                ReplayUi.button("修改", "/playerrecord record objects", "邀请或添加在线玩家", ChatFormatting.YELLOW)));
        List<RecordingRoster.Entry> joined = new ArrayList<>();
        List<RecordingRoster.Entry> accepted = new ArrayList<>();
        List<RecordingRoster.Entry> invited = new ArrayList<>();
        for (RecordingRoster.Entry e : task.roster.entries())
        {
            switch (e.state)
            {
                case JOINED -> joined.add(e);
                case ACCEPTED -> accepted.add(e);
                case INVITED -> invited.add(e);
                default -> { }
            }
        }
        if (!joined.isEmpty())
        {
            player.sendSystemMessage(ReplayUi.gray("已加入：" + names(joined)));
        }
        if (!accepted.isEmpty())
        {
            player.sendSystemMessage(ReplayUi.gray("已同意：" + names(accepted)));
        }
        if (!invited.isEmpty())
        {
            player.sendSystemMessage(ReplayUi.gray("等待回复：" + names(invited) + "（开始时未回复的邀请失效）"));
        }
        player.sendSystemMessage(ReplayUi.line(
                ReplayUi.button("开始", "/playerrecord record begin", "只采集已加入者", ChatFormatting.GREEN),
                " ",
                ReplayUi.button("更多设置", "/playerrecord record settings", "录制时长与访问范围", ChatFormatting.YELLOW),
                " ",
                ReplayUi.button("返回", "/playerrecord", null, ChatFormatting.GRAY)));
    }

    private static String names(List<RecordingRoster.Entry> entries)
    {
        return entries.stream().map(entry -> entry.name).collect(Collectors.joining("、"));
    }

    private static void sendRecordingPanel(ServerPlayer player, RecordingTask task, boolean fresh)
    {
        if (task.saving())
        {
            player.sendSystemMessage(ReplayUi.text("正在保存：" + task.name(), ChatFormatting.YELLOW));
            player.sendSystemMessage(ReplayUi.line(ReplayUi.gray("请稍候，保存结果会单独提示")));
            return;
        }
        if (task.failed())
        {
            player.sendSystemMessage(ReplayUi.text("保存失败：" + task.name(), ChatFormatting.RED));
            player.sendSystemMessage(ReplayUi.gray("原因：" + (task.failure() == null ? "未知" : task.failure())
                    + "；数据仍保留，可重试"));
            player.sendSystemMessage(ReplayUi.line(
                    ReplayUi.button("重试保存", "/playerrecord record retry", null, ChatFormatting.GREEN),
                    " ",
                    ReplayUi.button("放弃", "/playerrecord record discard", "需二次确认", ChatFormatting.RED)));
            return;
        }
        String title = task.paused() ? "录制已暂停：" : (fresh ? "录制已开始：" : "正在录制：");
        player.sendSystemMessage(ReplayUi.text(title + task.name(), ChatFormatting.BOLD));
        player.sendSystemMessage(ReplayUi.line("录制对象：", ReplayUi.gray(task.participantSummary())));
        if (task.paused())
        {
            player.sendSystemMessage(ReplayUi.line(
                    ReplayUi.button("继续", "/playerrecord record resume", "重新同步输入状态并继续", ChatFormatting.GREEN),
                    " ",
                    ReplayUi.button("结束并保存", "/playerrecord record stop", null, ChatFormatting.YELLOW),
                    " ",
                    ReplayUi.button("放弃", "/playerrecord record discard", "需二次确认", ChatFormatting.RED)));
        }
        else
        {
            player.sendSystemMessage(ReplayUi.line(
                    ReplayUi.button("暂停", "/playerrecord record pause", "冻结共同时间轴", ChatFormatting.YELLOW),
                    " ",
                    ReplayUi.button("结束并保存", "/playerrecord record stop", null, ChatFormatting.GREEN),
                    " ",
                    ReplayUi.button("放弃", "/playerrecord record discard", "需二次确认", ChatFormatting.RED)));
        }
        player.sendSystemMessage(ReplayUi.line(
                ReplayUi.button("录制对象", "/playerrecord record objects", "录制中仍可邀请；接受后从加入时刻录制",
                        ChatFormatting.AQUA),
                " ",
                ReplayUi.button("设置", "/playerrecord record settings", null, ChatFormatting.AQUA)));
    }

    static void sendObjectsPanel(ServerPlayer player, MinecraftServer server, RecordingTask task)
    {
        player.sendSystemMessage(ReplayUi.text("录制对象", ChatFormatting.BOLD));
        boolean isAdmin = ReplayPermissions.isAdmin(player);
        for (RecordingRoster.Entry e : task.roster.entries())
        {
            String state = switch (e.state)
            {
                case JOINED -> "已加入";
                case ACCEPTED -> "已同意";
                case INVITED -> "等待回复";
                case DECLINED -> "已拒绝";
                case LEFT -> "已退出";
            };
            var line = ReplayUi.line(ReplayUi.text(e.name, ChatFormatting.WHITE), ReplayUi.gray("（" + state + "）"));
            if (e.state == RecordingRoster.State.INVITED)
            {
                line.append(" ").append(ReplayUi.button("取消邀请",
                        "/playerrecord record uninvite " + e.uuid, null, ChatFormatting.YELLOW));
            }
            if (task.preparing() && e.joinMethod == ReplayParticipant.JoinMethod.OWNER)
            {
                line.append(" ").append(ReplayUi.button("移除自己",
                        "/playerrecord record self off", "管理员可只录其他人", ChatFormatting.RED));
            }
            player.sendSystemMessage(line);
        }
        if (task.preparing() && !task.roster.selfSelected())
        {
            player.sendSystemMessage(ReplayUi.line(
                    ReplayUi.button("加入自己", "/playerrecord record self on", null, ChatFormatting.GREEN)));
        }
        player.sendSystemMessage(ReplayUi.gray("可邀请的在线玩家："));
        List<ServerPlayer> online = new ArrayList<>(server.getPlayerList().getPlayers());
        online.sort(Comparator.comparing(p -> p.getName().getString()));
        int shown = 0;
        for (ServerPlayer target : online)
        {
            if (task.roster.get(target.getStringUUID()) != null)
            {
                continue;
            }
            if (shown++ >= 12)
            {
                break;
            }
            player.sendSystemMessage(ReplayUi.line(
                    ReplayUi.text(target.getName().getString(), ChatFormatting.WHITE), " ",
                    ReplayUi.button(isAdmin ? "直接添加" : "邀请",
                            "/playerrecord record invite " + target.getName().getString(),
                            isAdmin ? "管理员直接录制，无需对方同意；对方会收到通知"
                                    : "对方同意后加入；开始只采集已加入者",
                            isAdmin ? ChatFormatting.RED : ChatFormatting.GREEN)));
        }
        player.sendSystemMessage(ReplayUi.line(ReplayUi.gray(" "),
                ReplayUi.button("返回", task.preparing() ? "/playerrecord" : "/playerrecord record settings",
                        null, ChatFormatting.GRAY)));
    }

    static void sendSettingsPanel(ServerPlayer player, RecordingTask task)
    {
        player.sendSystemMessage(ReplayUi.text("录制设置", ChatFormatting.BOLD));
        player.sendSystemMessage(ReplayUi.line("录制时长：",
                ReplayUi.text(ReplayUi.fmtDuration(task.configuredDurationTicks()), ChatFormatting.WHITE), " ",
                task.roster.settingsLocked()
                        ? ReplayUi.gray("（已锁定）")
                        : ReplayUi.suggest("修改", "/playerrecord record duration ", "输入秒数回车", ChatFormatting.YELLOW)));
        player.sendSystemMessage(ReplayUi.line("访问范围：",
                ReplayUi.text(ReplayUi.accessName(task.access()), ChatFormatting.WHITE), " ",
                task.roster.settingsLocked()
                        ? ReplayUi.gray("（邀请发出后锁定；保存后可在详情页修改）")
                        : ReplayUi.button("切换", "/playerrecord record access "
                                + (task.access() == ReplayAccess.PUBLIC ? "private" : "public"),
                                "邀请会按此条件说明", ChatFormatting.YELLOW)));
        player.sendSystemMessage(ReplayUi.gray("达到时长自动结束并保存；邀请中说明的时长与访问条件与实际一致"));
        player.sendSystemMessage(ReplayUi.line(ReplayUi.gray(" "),
                ReplayUi.button("返回", "/playerrecord", null, ChatFormatting.GRAY)));
    }
}
