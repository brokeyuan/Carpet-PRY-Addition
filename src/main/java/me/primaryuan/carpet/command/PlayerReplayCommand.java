package me.primaryuan.carpet.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import me.primaryuan.carpet.replay.common.ReplayAccess;
import me.primaryuan.carpet.replay.common.ReplayData;
import me.primaryuan.carpet.replay.common.ReplayLimits;
import me.primaryuan.carpet.replay.common.ReplayNames;
import me.primaryuan.carpet.replay.common.ReplayParticipant;
import me.primaryuan.carpet.replay.common.ReplayPermissions;
import me.primaryuan.carpet.replay.phantom.PhantomEntityTracker;
import me.primaryuan.carpet.replay.recorder.RecordingRoster;
import me.primaryuan.carpet.replay.recorder.RecordingTask;
import me.primaryuan.carpet.replay.recorder.ReplayRecorder;
import me.primaryuan.carpet.replay.storage.ReplayFavorites;
import me.primaryuan.carpet.replay.storage.ReplayStorage;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

import static me.primaryuan.carpet.command.CommandSupport.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * /playerrecord 管理共用录像，/playereplay 管理幻影回放。
 * 根命令对所有玩家开放；管理操作、实例控制、脚本执行在服务端逐项鉴权。
 * 面板按钮只携带稳定录像 ID 与来源页码，点击时重新校验当前权限/任务状态。
 */
public final class PlayerReplayCommand
{
    private static final DateTimeFormatter AUTO_NAME =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private PlayerReplayCommand() {}

    public static void register()
    {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
        {
            var replay = literal("playereplay")
                    .requires(CommandSupport.requirement(ReplayCommandAccess::canPlayPhantom))
                    .executes(PlayerReplayCommand::replayPanel);
            var root = literal("playerrecord")
                    .requires(CommandSupport.requirement(ReplayCommandAccess::canRecord))
                    .executes(PlayerReplayCommand::mainPanel);

            // ===== 录制：准备页 → 开始 =====
            var record = literal("record").executes(ctx -> prepare(ctx, null));
            record.then(argument("名称", StringArgumentType.string())
                    .executes(ctx -> prepare(ctx, StringArgumentType.getString(ctx, "名称"))));
            record.then(literal("begin").executes(PlayerReplayCommand::startTask));
            record.then(literal("objects").executes(PlayerReplayCommand::objectsPanel));
            record.then(literal("invite")
                    .then(argument("玩家", StringArgumentType.string())
                            .suggests(CommandSupport.suggestion(CommandSupport::suggestOnlinePlayers))
                            .executes(PlayerReplayCommand::invitePlayer)));
            record.then(literal("uninvite")
                    .then(argument("玩家UUID", StringArgumentType.string())
                            .suggests(CommandSupport.suggestion(ReplayArguments::suggestTaskParticipants))
                            .executes(PlayerReplayCommand::uninvitePlayer)));
            record.then(literal("self")
                    .then(literal("on").executes(ctx -> toggleSelf(ctx, true)))
                    .then(literal("off").executes(ctx -> toggleSelf(ctx, false))));
            record.then(literal("settings").executes(PlayerReplayCommand::settingsPanel));
            record.then(literal("duration")
                    .then(argument("秒", IntegerArgumentType.integer(ReplayLimits.MIN_DURATION_TICKS / 20, ReplayLimits.MAX_DURATION_TICKS / 20))
                            .suggests(CommandSupport.suggestion((ctx, builder) -> {
                                CommandSupport.suggestMatching(builder, List.of("30", "60", "120", "300", "600"));
                                return builder.buildFuture();
                            }))
                            .executes(PlayerReplayCommand::setDuration)));
            record.then(literal("access")
                    .then(literal("public").executes(ctx -> setTaskAccess(ctx, ReplayAccess.PUBLIC)))
                    .then(literal("private").executes(ctx -> setTaskAccess(ctx, ReplayAccess.PRIVATE))));
            record.then(literal("pause").executes(PlayerReplayCommand::recordPause)
                    .then(argument("任务ID", StringArgumentType.string())
                                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestTaskIds))
                            .executes(ctx -> recordPauseById(ctx, ReplayArguments.taskIdString(ctx)))));
            record.then(literal("resume").executes(PlayerReplayCommand::recordResume)
                    .then(argument("任务ID", StringArgumentType.string())
                                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestTaskIds))
                            .executes(ctx -> recordResumeById(ctx, ReplayArguments.taskIdString(ctx)))));
            record.then(literal("stop").executes(PlayerReplayCommand::stopRecording)
                    .then(argument("任务ID", StringArgumentType.string())
                                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestTaskIds))
                            .executes(ctx -> stopRecordingById(ctx, ReplayArguments.taskIdString(ctx)))));
            record.then(literal("retry").executes(PlayerReplayCommand::retryRecording)
                    .then(argument("任务ID", StringArgumentType.string())
                                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestTaskIds))
                            .executes(ctx -> retryRecordingById(ctx, ReplayArguments.taskIdString(ctx)))));
            record.then(literal("leave").executes(ctx -> leaveRecording(ctx, null))
                    .then(argument("任务ID", StringArgumentType.string())
                            .suggests(CommandSupport.suggestion(ReplayArguments::suggestLeaveTaskIds))
                            .executes(ctx -> leaveRecording(ctx, StringArgumentType.getString(ctx, "任务ID")))));
            record.then(literal("discard").executes(ctx -> discardRecording(ctx, false, null))
                    .then(literal("confirm")
                            .then(argument("任务ID", StringArgumentType.string())
                                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestTaskIds))
                                    .executes(ctx -> discardRecording(ctx, true,
                                            ReplayArguments.taskIdString(ctx))))));
            root.then(record);
            // 兼容旧入口：on/stop/discard 仍可用，内部走同一任务与保存逻辑
            root.then(literal("on")
                    .executes(ctx -> prepare(ctx, null))
                    .then(argument("名称", StringArgumentType.string())
                            .executes(ctx -> prepare(ctx, StringArgumentType.getString(ctx, "名称")))));
            root.then(literal("stop").executes(PlayerReplayCommand::stopRecording));
            root.then(literal("discard")
                    .executes(ctx -> discardRecording(ctx, false, null))
                    .then(literal("confirm")
                            .then(argument("任务ID", StringArgumentType.string())
                                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestTaskIds))
                                    .executes(ctx -> discardRecording(ctx, true,
                                            ReplayArguments.taskIdString(ctx))))));

            // ===== 邀请响应 =====
            var invite = literal("invite")
                    .then(literal("accept")
                            .then(argument("任务ID", StringArgumentType.string())
                                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestTaskIds))
                                    .then(argument("令牌", StringArgumentType.string())
                                            .executes(ctx -> acceptInvite(ctx, true)))))
                    .then(literal("deny")
                            .then(argument("任务ID", StringArgumentType.string())
                                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestTaskIds))
                                    .then(argument("令牌", StringArgumentType.string())
                                            .executes(ctx -> acceptInvite(ctx, false)))));
            root.then(invite);

            // ===== 幻影播放 =====
            var start = literal("start")
                    .requires(CommandSupport.requirement(ReplayCommandAccess::canPlayPhantom))
                    .executes(ctx -> startPlayback(ctx, null, false, false))
                    .then(argument("名称", StringArgumentType.string())
                            .suggests(CommandSupport.suggestion(ReplayArguments::suggestRecordingIds))
                            .executes(ctx -> startPlayback(ctx, StringArgumentType.getString(ctx, "名称"), false, false))
                            .then(literal("here")
                                    .executes(ctx -> startPlayback(ctx, StringArgumentType.getString(ctx, "名称"), true, false))));
            replay.then(start);
            replay.then(literal("startid")
                    .requires(CommandSupport.requirement(ReplayCommandAccess::canPlayPhantom))
                    .then(argument("录像ID", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestRecordingIds))
                            .executes(ctx -> startPlaybackById(ctx, false, false))
                            .then(literal("here")
                                    .executes(ctx -> startPlaybackById(ctx, true, false)))));
            replay.then(literal("loop")
                    .requires(CommandSupport.requirement(ReplayCommandAccess::canPlayPhantom))
                    .then(argument("名称", StringArgumentType.string())
                            .suggests(CommandSupport.suggestion(ReplayArguments::suggestRecordingIds))
                            .executes(ctx -> startPlayback(ctx, StringArgumentType.getString(ctx, "名称"), false, true))));
            replay.then(literal("loopid")
                    .requires(CommandSupport.requirement(ReplayCommandAccess::canPlayPhantom))
                    .then(argument("录像ID", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestRecordingIds))
                            .executes(ctx -> startPlaybackById(ctx, false, true))));
            replay.then(literal("pause")
                    .requires(CommandSupport.requirement(ReplayCommandAccess::canPlayPhantom))
                    .then(argument("回放ID", IntegerArgumentType.integer())
                            .suggests(CommandSupport.suggestion(ReplayArguments::suggestPlaybackIds))
                            .executes(ctx -> pauseResume(ctx, IntegerArgumentType.getInteger(ctx, "回放ID"), true))));
            replay.then(literal("resume")
                    .requires(CommandSupport.requirement(ReplayCommandAccess::canPlayPhantom))
                    .then(argument("回放ID", IntegerArgumentType.integer())
                            .suggests(CommandSupport.suggestion(ReplayArguments::suggestPlaybackIds))
                            .executes(ctx -> pauseResume(ctx, IntegerArgumentType.getInteger(ctx, "回放ID"), false))));
            replay.then(literal("end")
                    .requires(CommandSupport.requirement(ReplayCommandAccess::canPlayPhantom))
                    .then(argument("回放ID", IntegerArgumentType.integer())
                            .suggests(CommandSupport.suggestion(ReplayArguments::suggestPlaybackIds))
                            .executes(PlayerReplayCommand::endPlayback)));
            replay.then(literal("playings")
                    .requires(CommandSupport.requirement(ReplayCommandAccess::canPlayPhantom))
                    .executes(PlayerReplayCommand::playingsPanel));
            replay.then(literal("endall")
                    .requires(CommandSupport.requirement(ReplayCommandAccess::canPlayPhantom))
                    .executes(PlayerReplayCommand::endAll));

            // ===== 列表/详情/管理 =====
            var list = literal("list").executes(ctx -> listPanel(ctx, "all", 1));
            list.then(argument("页", IntegerArgumentType.integer(1))
                    .executes(ctx -> listPanel(ctx, "all", IntegerArgumentType.getInteger(ctx, "页"))));
            list.then(literal("mine").executes(ctx -> listPanel(ctx, "mine", 1))
                    .then(argument("页", IntegerArgumentType.integer(1))
                            .executes(ctx -> listPanel(ctx, "mine", IntegerArgumentType.getInteger(ctx, "页")))));
            root.then(list);
            var favlist = literal("favlist").executes(ctx -> listPanel(ctx, "fav", 1));
            favlist.then(argument("页", IntegerArgumentType.integer(1))
                    .executes(ctx -> listPanel(ctx, "fav", IntegerArgumentType.getInteger(ctx, "页"))));
            root.then(favlist);

            var infoId = argument("录像ID", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestRecordingIds))
                    .executes(ctx -> infoPanel(ctx, ReplayArguments.recordingId(ctx), "all", 1));
            infoId.then(argument("来源", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestSources))
                    .executes(ctx -> infoPanel(ctx, ReplayArguments.recordingId(ctx),
                            StringArgumentType.getString(ctx, "来源"), 1))
                    .then(argument("页", IntegerArgumentType.integer(1))
                            .executes(ctx -> infoPanel(ctx, ReplayArguments.recordingId(ctx),
                                    StringArgumentType.getString(ctx, "来源"),
                                    IntegerArgumentType.getInteger(ctx, "页")))));
            root.then(literal("info").then(infoId));

            var renameId = argument("录像ID", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestRecordingIds))
                    .then(argument("新名称", StringArgumentType.string())
                            .executes(ctx -> renameReplay(ctx, ReplayArguments.recordingId(ctx),
                                    StringArgumentType.getString(ctx, "新名称"), "all", 1)));
            renameId.then(argument("来源", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestSources))
                    .then(argument("页", IntegerArgumentType.integer(1))
                            .then(argument("新名称", StringArgumentType.string())
                                    .executes(ctx -> renameReplay(ctx, ReplayArguments.recordingId(ctx),
                                            StringArgumentType.getString(ctx, "新名称"),
                                            StringArgumentType.getString(ctx, "来源"),
                                            IntegerArgumentType.getInteger(ctx, "页"))))));
            root.then(literal("rename").then(renameId));

            var accessId = argument("录像ID", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestRecordingIds))
                    .then(literal("public").executes(ctx -> accessReplay(ctx, ReplayArguments.recordingId(ctx),
                            ReplayAccess.PUBLIC, "all", 1)))
                    .then(literal("private").executes(ctx -> accessReplay(ctx, ReplayArguments.recordingId(ctx),
                            ReplayAccess.PRIVATE, "all", 1)))
                    .then(argument("来源", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestSources))
                            .then(argument("页", IntegerArgumentType.integer(1))
                                    .then(literal("public").executes(ctx -> accessReplay(ctx,
                                            ReplayArguments.recordingId(ctx), ReplayAccess.PUBLIC,
                                            StringArgumentType.getString(ctx, "来源"),
                                            IntegerArgumentType.getInteger(ctx, "页"))))
                                    .then(literal("private").executes(ctx -> accessReplay(ctx,
                                            ReplayArguments.recordingId(ctx), ReplayAccess.PRIVATE,
                                            StringArgumentType.getString(ctx, "来源"),
                                            IntegerArgumentType.getInteger(ctx, "页"))))));
            root.then(literal("access").then(accessId));

            var favId = argument("录像ID", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestRecordingIds))
                    .executes(ctx -> favorite(ctx, ReplayArguments.recordingId(ctx), true, "all", 1));
            favId.then(argument("来源", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestSources))
                    .executes(ctx -> favorite(ctx, ReplayArguments.recordingId(ctx), true,
                            StringArgumentType.getString(ctx, "来源"), 1))
                    .then(argument("页", IntegerArgumentType.integer(1))
                            .executes(ctx -> favorite(ctx, ReplayArguments.recordingId(ctx), true,
                                    StringArgumentType.getString(ctx, "来源"),
                                    IntegerArgumentType.getInteger(ctx, "页")))));
            root.then(literal("fav").then(favId));
            var unfavId = argument("录像ID", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestRecordingIds))
                    .executes(ctx -> favorite(ctx, ReplayArguments.recordingId(ctx), false, "all", 1));
            unfavId.then(argument("来源", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestSources))
                    .executes(ctx -> favorite(ctx, ReplayArguments.recordingId(ctx), false,
                            StringArgumentType.getString(ctx, "来源"), 1))
                    .then(argument("页", IntegerArgumentType.integer(1))
                            .executes(ctx -> favorite(ctx, ReplayArguments.recordingId(ctx), false,
                                    StringArgumentType.getString(ctx, "来源"),
                                    IntegerArgumentType.getInteger(ctx, "页")))));
            root.then(literal("unfav").then(unfavId));

            var deleteId = argument("录像ID", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestRecordingIds))
                    .executes(ctx -> deleteConfirm(ctx, ReplayArguments.recordingId(ctx), "all", 1));
            deleteId.then(argument("来源", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestSources))
                    .executes(ctx -> deleteConfirm(ctx, ReplayArguments.recordingId(ctx),
                            StringArgumentType.getString(ctx, "来源"), 1))
                    .then(argument("页", IntegerArgumentType.integer(1))
                            .executes(ctx -> deleteConfirm(ctx, ReplayArguments.recordingId(ctx),
                                    StringArgumentType.getString(ctx, "来源"),
                                    IntegerArgumentType.getInteger(ctx, "页")))));
            var delConfirm = literal("confirm").executes(ctx -> deleteExec(ctx,
                    ReplayArguments.recordingId(ctx), "all", 1));
            delConfirm.then(argument("来源", StringArgumentType.string())
                    .suggests(CommandSupport.suggestion(ReplayArguments::suggestSources))
                    .executes(ctx -> deleteExec(ctx, ReplayArguments.recordingId(ctx),
                            StringArgumentType.getString(ctx, "来源"), 1))
                    .then(argument("页", IntegerArgumentType.integer(1))
                            .executes(ctx -> deleteExec(ctx, ReplayArguments.recordingId(ctx),
                                    StringArgumentType.getString(ctx, "来源"),
                                    IntegerArgumentType.getInteger(ctx, "页")))));
            deleteId.then(delConfirm);
            root.then(literal("delete").then(deleteId));

            // 回放开启时，旧的 /playereplay 录制与列表子命令仍可使用。
            root.getArguments().forEach(replay::then);
            replay.then(literal("panel").executes(PlayerReplayCommand::replayPanel));
            root.then(literal("panel").executes(PlayerReplayCommand::mainPanel));
            dispatcher.register(root);
            dispatcher.register(replay);
        });
    }

    // ==================== 基础 ====================

    public static boolean anyReplayRuleEnabled()
    {
        return CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.playerReplay) || CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.fakePlayerScript);
    }

    public static boolean phantomEnabled()
    {
        return CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.playerReplay);
    }

    private static boolean admin(ServerPlayer player)
    {
        return ReplayPermissions.isAdmin(player);
    }

    private static RecordingTask ownedTask(ServerPlayer player)
    {
        return ReplayRecorder.taskForOwner(player.getStringUUID());
    }

    private static RecordingTask manageTask(ServerPlayer player, String taskId)
    {
        RecordingTask task = ReplayRecorder.taskById(ReplayArguments.parseUuid(taskId));
        if (task == null || !ReplayPermissions.canManage(task.ownerUuid(), player.getStringUUID(), admin(player)))
        {
            return null;
        }
        return task;
    }

    // ==================== 主面板 ====================

    private static int mainPanel(CommandContext<CommandSourceStack> ctx)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        RecordingPanel.send(player, ownedTask(player), false);
        if (PryCommand.canOpen(ctx.getSource())) {
            player.sendSystemMessage(PryCommand.backButton(ctx.getSource()));
        }
        return 1;
    }

    private static int replayPanel(CommandContext<CommandSourceStack> ctx)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null) return 0;
        player.sendSystemMessage(ReplayUi.text("玩家回放", ChatFormatting.BOLD));
        player.sendSystemMessage(ReplayUi.line(
                ReplayUi.button("录像列表", "/playerrecord list", null, ChatFormatting.AQUA),
                " ",
                ReplayUi.button("播放中", "/playereplay playings", null, ChatFormatting.GREEN)));
        if (PryCommand.canOpen(ctx.getSource())) {
            player.sendSystemMessage(PryCommand.backButton(ctx.getSource()));
        }
        return 1;
    }

    // ==================== 准备与邀请 ====================

    private static int prepare(CommandContext<CommandSourceStack> ctx, String name)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        String generated = name;
        if (generated == null)
        {
            generated = AUTO_NAME.format(java.time.LocalDateTime.now());
            MinecraftServer server = ctx.getSource().getServer();
            int suffix = 1;
            while (ReplayStorage.nameExists(server, player.getStringUUID(), generated, null))
            {
                suffix++;
                generated = AUTO_NAME.format(java.time.LocalDateTime.now()) + "-" + suffix;
            }
        }
        if (!ReplayNames.isValid(generated))
        {
            ctx.getSource().sendFailure(Component.literal("名称只能包含中英文、数字、下划线、连字符，1~32 字符"));
            return 0;
        }
        RecordingTask existing = ownedTask(player);
        if (existing != null)
        {
            RecordingPanel.send(player, existing, false);
            return 1;
        }
        RecordingTask task = ReplayRecorder.prepare(player, generated);
        RecordingPanel.sendPreparePanel(player, task);
        return 1;
    }

    private static int startTask(CommandContext<CommandSourceStack> ctx)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        RecordingTask task = ownedTask(player);
        if (task == null)
        {
            ctx.getSource().sendFailure(Component.literal("没有准备中的录制"));
            return 0;
        }
        String error = ReplayRecorder.start(task, ctx.getSource().getServer());
        if (error != null)
        {
            ctx.getSource().sendFailure(Component.literal(error));
            return 0;
        }
        RecordingPanel.send(player, task, true);
        String limitation = ReplayRecorder.captureLimitation();
        if (limitation != null && CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.fakePlayerScript))
        {
            player.sendSystemMessage(ReplayUi.text(limitation, ChatFormatting.YELLOW));
        }
        return 1;
    }

    private static int objectsPanel(CommandContext<CommandSourceStack> ctx)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        RecordingTask task = ownedTask(player);
        if (task == null)
        {
            ctx.getSource().sendFailure(Component.literal("没有进行中的录制任务"));
            return 0;
        }
        RecordingPanel.sendObjectsPanel(player, ctx.getSource().getServer(), task);
        return 1;
    }

    private static int invitePlayer(CommandContext<CommandSourceStack> ctx)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        RecordingTask task = ownedTask(player);
        if (task == null)
        {
            ctx.getSource().sendFailure(Component.literal("没有进行中的录制任务"));
            return 0;
        }
        String targetName = StringArgumentType.getString(ctx, "玩家");
        ServerPlayer target = ctx.getSource().getServer().getPlayerList().getPlayerByName(targetName);
        if (target == null)
        {
            ctx.getSource().sendFailure(Component.literal("玩家不在线: " + targetName));
            return 0;
        }
        if (target == player)
        {
            ctx.getSource().sendFailure(Component.literal("不能邀请自己，请用“移除自己/加入自己”"));
            return 0;
        }
        boolean isAdmin = admin(player);
        RecordingRoster.InviteResult result = ReplayRecorder.invite(task, player, target, isAdmin);
        String error = switch (result)
        {
            case OK -> null;
            case ALREADY_JOINED -> "该玩家已在录制对象中";
            case ALREADY_INVITED -> "已经邀请过，等待对方回复";
            case NO_SLOT -> "录制对象已达上限（" + ReplayLimits.MAX_PARTICIPANTS + " 人）";
            case NOT_ALLOWED -> "该玩家已退出，不能重复邀请";
            default -> "无法邀请该玩家";
        };
        if (error != null)
        {
            ctx.getSource().sendFailure(Component.literal(error));
            return 0;
        }
        RecordingPanel.sendObjectsPanel(player, ctx.getSource().getServer(), task);
        return 1;
    }

    private static int uninvitePlayer(CommandContext<CommandSourceStack> ctx)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        RecordingTask task = ownedTask(player);
        if (task == null)
        {
            ctx.getSource().sendFailure(Component.literal("没有进行中的录制任务"));
            return 0;
        }
        UUID target = ReplayArguments.parseUuid(ReplayArguments.taskParticipantUuid(ctx));
        if (target == null || !ReplayRecorder.cancelInvite(task, target.toString()))
        {
            ctx.getSource().sendFailure(Component.literal("没有可取消的邀请"));
            return 0;
        }
        RecordingPanel.sendObjectsPanel(player, ctx.getSource().getServer(), task);
        return 1;
    }

    private static int toggleSelf(CommandContext<CommandSourceStack> ctx, boolean on)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        RecordingTask task = ownedTask(player);
        if (task == null || !ReplayRecorder.toggleSelf(task, on))
        {
            ctx.getSource().sendFailure(Component.literal(on && task != null && task.preparing()
                    ? "录制人数已满，请取消待回复的邀请或重新创建录制" : "当前不能修改录制对象"));
            return 0;
        }
        RecordingPanel.sendObjectsPanel(player, ctx.getSource().getServer(), task);
        return 1;
    }

    private static int acceptInvite(CommandContext<CommandSourceStack> ctx, boolean accept)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        UUID taskId = ReplayArguments.parseUuid(ReplayArguments.taskIdString(ctx));
        UUID token = ReplayArguments.parseUuid(StringArgumentType.getString(ctx, "令牌"));
        if (taskId == null || token == null)
        {
            ctx.getSource().sendFailure(Component.literal("邀请链接已损坏，请让创作者重新邀请"));
            return 0;
        }
        String error = accept
                ? ReplayRecorder.acceptInvite(player, taskId, token, ctx.getSource().getServer())
                : ReplayRecorder.denyInvite(player, taskId, token);
        if (error != null)
        {
            ctx.getSource().sendFailure(Component.literal(error));
            return 0;
        }
        return 1;
    }

    private static int settingsPanel(CommandContext<CommandSourceStack> ctx)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        RecordingTask task = ownedTask(player);
        if (task == null)
        {
            ctx.getSource().sendFailure(Component.literal("没有进行中的录制任务"));
            return 0;
        }
        RecordingPanel.sendSettingsPanel(player, task);
        return 1;
    }

    private static int setDuration(CommandContext<CommandSourceStack> ctx)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        RecordingTask task = ownedTask(player);
        if (task == null)
        {
            ctx.getSource().sendFailure(Component.literal("没有进行中的录制任务"));
            return 0;
        }
        int seconds = IntegerArgumentType.getInteger(ctx, "秒");
        if (task.setDuration(seconds) != RecordingRoster.InviteResult.OK)
        {
            ctx.getSource().sendFailure(Component.literal("邀请发出后录制时长已锁定"));
            return 0;
        }
        RecordingPanel.sendSettingsPanel(player, task);
        return 1;
    }

    private static int setTaskAccess(CommandContext<CommandSourceStack> ctx, ReplayAccess access)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        RecordingTask task = ownedTask(player);
        if (task == null)
        {
            ctx.getSource().sendFailure(Component.literal("没有进行中的录制任务"));
            return 0;
        }
        if (task.setAccess(access) != RecordingRoster.InviteResult.OK)
        {
            ctx.getSource().sendFailure(Component.literal("邀请发出后访问范围已锁定"));
            return 0;
        }
        RecordingPanel.sendSettingsPanel(player, task);
        return 1;
    }

    // ==================== 录制控制 ====================

    private static int recordPause(CommandContext<CommandSourceStack> ctx)
    {
        return recordPauseById(ctx, null);
    }

    private static int recordPauseById(CommandContext<CommandSourceStack> ctx, String taskId)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        RecordingTask task = taskId == null ? ownedTask(player) : manageTask(player, taskId);
        if (task == null || !ReplayRecorder.pause(task))
        {
            ctx.getSource().sendFailure(Component.literal("当前不可暂停"));
            return 0;
        }
        RecordingPanel.send(player, ownedTask(player), false);
        return 1;
    }

    private static int recordResume(CommandContext<CommandSourceStack> ctx)
    {
        return recordResumeById(ctx, null);
    }

    private static int recordResumeById(CommandContext<CommandSourceStack> ctx, String taskId)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        RecordingTask task = taskId == null ? ownedTask(player) : manageTask(player, taskId);
        if (task == null || !ReplayRecorder.resume(task))
        {
            ctx.getSource().sendFailure(Component.literal("当前不在暂停中"));
            return 0;
        }
        RecordingPanel.send(player, ownedTask(player), false);
        return 1;
    }

    private static int stopRecording(CommandContext<CommandSourceStack> ctx)
    {
        return stopRecordingById(ctx, null);
    }

    private static int stopRecordingById(CommandContext<CommandSourceStack> ctx, String taskId)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        RecordingTask task = taskId == null ? ownedTask(player) : manageTask(player, taskId);
        if (task == null || (!task.running() && !task.failed()))
        {
            ctx.getSource().sendFailure(Component.literal("未在录制或无权管理"));
            return 0;
        }
        boolean accepted = ReplayRecorder.stopAndSave(ctx.getSource().getServer(), task, (ok, note) ->
        {
            if (ok)
            {
                player.sendSystemMessage(ReplayUi.line(
                        ReplayUi.text("保存成功", ChatFormatting.GREEN),
                        note == null ? null : ReplayUi.gray("（" + note + "）"),
                        " ",
                        ReplayUi.button("录像列表", "/playerrecord list", null, ChatFormatting.AQUA)));
            }
            else
            {
                player.sendSystemMessage(ReplayUi.text("保存失败：" + (note == null ? "限额/写入" : note),
                        ChatFormatting.RED));
                player.sendSystemMessage(ReplayUi.line(
                        ReplayUi.button("重试保存", "/playerrecord record retry", null, ChatFormatting.GREEN)));
            }
        });
        if (!accepted)
        {
            ctx.getSource().sendFailure(Component.literal(
                    "保存未能启动：" + (task.failure() == null ? "未知原因" : task.failure())));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal("正在保存…"), false);
        return 1;
    }

    private static int retryRecording(CommandContext<CommandSourceStack> ctx)
    {
        return retryRecordingById(ctx, null);
    }

    private static int retryRecordingById(CommandContext<CommandSourceStack> ctx, String taskId)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        RecordingTask task = taskId == null ? ownedTask(player) : manageTask(player, taskId);
        if (task == null || !task.failed())
        {
            ctx.getSource().sendFailure(Component.literal("没有可重试的保存任务或无权管理"));
            return 0;
        }
        boolean accepted = ReplayRecorder.stopAndSave(ctx.getSource().getServer(), task, (ok, note) ->
        {
            if (ok)
            {
                player.sendSystemMessage(ReplayUi.text("保存成功", ChatFormatting.GREEN));
            }
            else
            {
                player.sendSystemMessage(ReplayUi.text("重试失败：" + (note == null ? "写入失败" : note),
                        ChatFormatting.RED));
            }
        });
        if (!accepted)
        {
            ctx.getSource().sendFailure(Component.literal("重试未能启动"));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal("正在重试保存…"), false);
        return 1;
    }

    private static int discardRecording(CommandContext<CommandSourceStack> ctx, boolean confirmed,
                                        String expectedTaskId)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        RecordingTask task = expectedTaskId == null ? ownedTask(player) : manageTask(player, expectedTaskId);
        if (task == null)
        {
            ctx.getSource().sendFailure(Component.literal("没有进行中的录制任务或无权管理"));
            return 0;
        }
        if (confirmed && (expectedTaskId == null || !task.id().toString().equals(expectedTaskId)))
        {
            ctx.getSource().sendFailure(Component.literal("录制已更换，原确认按钮已失效，请重新操作"));
            RecordingPanel.send(player, ownedTask(player), false);
            return 0;
        }
        if (!confirmed)
        {
            player.sendSystemMessage(ReplayUi.line(
                    ReplayUi.text("确认放弃本次录制？", ChatFormatting.RED), " ",
                    ReplayUi.gray("已采集内容将删除且不可恢复"), " ",
                    ReplayUi.button("确认放弃", "/playerrecord record discard confirm " + task.id(),
                            null, ChatFormatting.RED),
                    " ",
                    ReplayUi.button("取消", "/playerrecord", null, ChatFormatting.GRAY)));
            return 1;
        }
        if (!ReplayRecorder.discard(ctx.getSource().getServer(), task))
        {
            ctx.getSource().sendFailure(me.primaryuan.carpet.i18n.ServerI18n.tr(
                    task.saving() ? "carpetprimaryuan.playerrecord.discard.saving"
                            : "carpetprimaryuan.playerrecord.discard.failed"));
            return 0;
        }
        RecordingPanel.send(player, ownedTask(player), false);
        return 1;
    }

    private static int leaveRecording(CommandContext<CommandSourceStack> ctx, String requestedId)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        List<RecordingTask> tasks = ReplayRecorder.leaveableTasks(player.getStringUUID());
        if (requestedId != null)
        {
            tasks.removeIf(candidate -> !candidate.id().toString().equalsIgnoreCase(requestedId));
        }
        if (tasks.isEmpty())
        {
            ctx.getSource().sendFailure(Component.literal("没有可退出的受邀录制，管理员直接添加的参与者不能主动退出"));
            return 0;
        }
        if (tasks.size() > 1)
        {
            player.sendSystemMessage(Component.literal("请选择要退出的录制"));
            for (RecordingTask candidate : tasks)
            {
                player.sendSystemMessage(ReplayUi.button(candidate.ownerName() + " · " + candidate.name(),
                        "/playerrecord record leave " + candidate.id(), "退出这份录制", ChatFormatting.RED));
            }
            return 0;
        }
        RecordingTask task = tasks.getFirst();
        if (!task.leave(player))
        {
            ctx.getSource().sendFailure(Component.literal("管理员直接添加的参与者不能主动退出"));
            return 0;
        }
        player.sendSystemMessage(ReplayUi.text("已退出 " + task.name() + "，此前已录内容保留，重连不会自动续录",
                ChatFormatting.YELLOW));
        ReplayRecorder.notifyOwner(ctx.getSource().getServer(), task,
                player.getName().getString() + " 已退出录制");
        return 1;
    }

    // ==================== 播放 ====================

    private static int startPlayback(CommandContext<CommandSourceStack> ctx, String name, boolean here, boolean loop)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        List<ReplayStorage.ReplayEntry> entries = ReplayStorage.listVisible(ctx.getSource().getServer(), player.getStringUUID(), admin(player));
        if (entries.isEmpty())
        {
            ctx.getSource().sendFailure(Component.literal("没有可访问的录像"));
            return 0;
        }
        ReplayStorage.ReplayEntry chosen = name == null ? entries.get(0) : ReplayArguments.resolveEntry(entries, name);
        if (chosen == null)
        {
            ctx.getSource().sendFailure(Component.literal("录像不存在或无权访问: " + name));
            return 0;
        }
        return doStart(ctx, player, chosen.recordingId(), here, loop);
    }

    private static int startPlaybackById(CommandContext<CommandSourceStack> ctx, boolean here, boolean loop)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        return doStart(ctx, player, ReplayArguments.recordingId(ctx), here, loop);
    }

    private static int doStart(CommandContext<CommandSourceStack> ctx, ServerPlayer player,
                               String recordingId, boolean here, boolean loop)
    {
        ReplayData data = ReplayStorage.load(ctx.getSource().getServer(), recordingId);
        if (data == null)
        {
            ctx.getSource().sendFailure(Component.literal("录像不存在或损坏"));
            return 0;
        }
        if (!ReplayPermissions.canView(data.metadata.access, data.metadata.ownerUuid,
                player.getStringUUID(), admin(player)))
        {
            ctx.getSource().sendFailure(Component.literal("无权访问该录像"));
            return 0;
        }
        if (here)
        {
            String dim = dimensionOf(player);
            boolean allSame = true;
            for (ReplayParticipant p : data.participants)
            {
                for (ReplayParticipant.Segment seg : p.segments)
                {
                    if (seg.visual.segments.stream().anyMatch(s -> !s.dimension.equals(dim)))
                    {
                        allSame = false;
                        break;
                    }
                }
            }
            if (!allSame)
            {
                ctx.getSource().sendFailure(Component.literal("here 仅支持与当前维度一致的录像"));
                return 0;
            }
        }
        var inst = PhantomEntityTracker.start(ctx.getSource().getServer(), data, data.metadata.name,
                player, here ? player : null, loop);
        if (inst == null)
        {
            ctx.getSource().sendFailure(Component.literal("回放实例已达上限"));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "回放 #" + inst.playbackId + "（" + inst.name + "，" + inst.participantCount() + " 名参与者"
                        + (loop ? "，循环" : "") + "）"), false);
        return 1;
    }

    private static String dimensionOf(ServerPlayer p)
    {
        //#if MC >= 12111
        return p.level().dimension().identifier().toString();
        //#else
        //$$ return p.level().dimension().location().toString();
        //#endif
    }

    private static int pauseResume(CommandContext<CommandSourceStack> ctx, int id, boolean pause)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        var inst = PhantomEntityTracker.get(id);
        if (inst == null || !ReplayPermissions.canControl(inst.viewerUuid, player.getStringUUID(), admin(player))
                || !ReplayPermissions.canView(inst.replay.metadata.access, inst.replay.metadata.ownerUuid,
                player.getStringUUID(), admin(player)))
        {
            ctx.getSource().sendFailure(Component.literal("回放不存在或无权控制"));
            return 0;
        }
        boolean ok = pause ? PhantomEntityTracker.pause(id) : PhantomEntityTracker.resume(id);
        if (ok)
        {
            ctx.getSource().sendSuccess(() -> Component.literal((pause ? "已暂停 " : "已恢复 ") + id), false);
            return 1;
        }
        ctx.getSource().sendFailure(Component.literal("回放状态不符: " + id));
        return 0;
    }

    private static int endPlayback(CommandContext<CommandSourceStack> ctx)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        int id = IntegerArgumentType.getInteger(ctx, "回放ID");
        var inst = PhantomEntityTracker.get(id);
        if (inst == null || !ReplayPermissions.canControl(inst.viewerUuid, player.getStringUUID(), admin(player))
                || !ReplayPermissions.canView(inst.replay.metadata.access, inst.replay.metadata.ownerUuid,
                player.getStringUUID(), admin(player)))
        {
            ctx.getSource().sendFailure(Component.literal("回放不存在或无权控制"));
            return 0;
        }
        PhantomEntityTracker.end(ctx.getSource().getServer(), id);
        ctx.getSource().sendSuccess(() -> Component.literal("已结束 " + id), false);
        return 1;
    }

    private static int endAll(CommandContext<CommandSourceStack> ctx)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        if (admin(player))
        {
            PhantomEntityTracker.shutdownAll();
            ctx.getSource().sendSuccess(() -> Component.literal("已结束全部回放"), false);
        }
        else
        {
            int before = PhantomEntityTracker.activeCount();
            PhantomEntityTracker.endForViewer(ctx.getSource().getServer(), player.getStringUUID());
            ctx.getSource().sendSuccess(() -> Component.literal("已结束自己的回放"), false);
        }
        return 1;
    }

    private static int playingsPanel(CommandContext<CommandSourceStack> ctx)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        boolean isAdmin = admin(player);
        List<PhantomEntityTracker.PhantomInstance> list = isAdmin
                ? PhantomEntityTracker.listActive() : PhantomEntityTracker.listVisibleTo(player);
        player.sendSystemMessage(ReplayUi.text("运行中的回放", ChatFormatting.BOLD));
        if (list.isEmpty())
        {
            player.sendSystemMessage(ReplayUi.gray("（无）"));
        }
        for (var inst : list)
        {
            player.sendSystemMessage(ReplayUi.line(
                    "#" + inst.playbackId + " " + inst.name
                            + (isAdmin ? " · " + inst.viewerName : "") + " · ",
                    ReplayUi.gray(ReplayUi.fmtDuration(inst.clock.tick) + " · " + inst.participantCount() + " 人"),
                    " ",
                    inst.clock.paused
                            ? ReplayUi.button("继续", "/playereplay resume " + inst.playbackId, null, ChatFormatting.GREEN)
                            : ReplayUi.button("暂停", "/playereplay pause " + inst.playbackId, null, ChatFormatting.YELLOW),
                    " ",
                    ReplayUi.button("结束", "/playereplay end " + inst.playbackId, null, ChatFormatting.RED)));
        }
        player.sendSystemMessage(ReplayUi.line(ReplayUi.gray(" "),
                ReplayUi.button("全部结束", "/playereplay endall", null, ChatFormatting.RED),
                " ",
                ReplayUi.button("刷新", "/playereplay playings", null, ChatFormatting.GRAY),
                " ",
                ReplayUi.button("返回", "/playereplay", null, ChatFormatting.GRAY)));
        return 1;
    }

    // ==================== 列表 ====================

    private static int listPanel(CommandContext<CommandSourceStack> ctx, String from, int page)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        ReplayLibraryPanel.send(player, ctx.getSource().getServer(), from, page, ReplayCommandAccess.canPlayPhantom(player.createCommandSourceStack()));
        return 1;
    }

    // ==================== 详情 ====================

    private static int infoPanel(CommandContext<CommandSourceStack> ctx, String id, String from, int page)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        sendInfoPanel(player, ctx.getSource().getServer(), id, from, page);
        return 1;
    }

    private static void sendInfoPanel(ServerPlayer player, MinecraftServer server,
                                      String id, String from, int page)
    {
        ReplayData data = ReplayStorage.load(server, id);
        if (data == null)
        {
            player.sendSystemMessage(ReplayUi.text("录像不存在或已损坏（请刷新列表）", ChatFormatting.RED));
            player.sendSystemMessage(ReplayUi.line(ReplayUi.button("返回列表",
                    "/playerrecord " + listCommand(from) + " " + Math.max(1, page), null, ChatFormatting.GRAY)));
            return;
        }
        boolean isAdmin = admin(player);
        if (!ReplayPermissions.canView(data.metadata.access, data.metadata.ownerUuid,
                player.getStringUUID(), isAdmin))
        {
            player.sendSystemMessage(ReplayUi.text("无权访问该录像", ChatFormatting.RED));
            return;
        }
        ReplayStorage.ReplayEntry entry = ReplayStorage.entry(server, id);
        player.sendSystemMessage(ReplayUi.text("录像详情", ChatFormatting.BOLD));
        if (entry != null)
        {
            player.sendSystemMessage(ReplayLibraryPanel.summaryLine(entry, null, null));
        }
        else
        {
            player.sendSystemMessage(ReplayUi.line(ReplayUi.text(data.metadata.name, ChatFormatting.WHITE)));
        }
        player.sendSystemMessage(ReplayUi.line("录制者：",
                ReplayUi.gray(data.metadata.ownerName)));
        player.sendSystemMessage(ReplayUi.line("访问范围：",
                ReplayUi.text(ReplayUi.accessName(data.metadata.access),
                        data.metadata.access == ReplayAccess.PUBLIC ? ChatFormatting.GREEN : ChatFormatting.YELLOW)));
        player.sendSystemMessage(ReplayUi.line("参与者：",
                ReplayUi.gray(participantNames(data))));
        player.sendSystemMessage(ReplayUi.line("起点：", ReplayUi.gray(ReplayUi.shortDim(data.metadata.initialDimension)
                + " · " + (int) data.metadata.initialX + " " + (int) data.metadata.initialY
                + " " + (int) data.metadata.initialZ)));
        if (data.metadata.recoveredFromCrash)
        {
            player.sendSystemMessage(ReplayUi.text("异常恢复：本录像只恢复到最近一次自动检查点，可能缺少最后一段",
                    ChatFormatting.RED));
        }
        List<String> favorites = ReplayFavorites.list(server, player.getStringUUID());
        boolean faved = favorites != null && favorites.contains(id);
        var actions = ReplayUi.line();
        if (ReplayCommandAccess.canPlayPhantom(player.createCommandSourceStack()))
        {
            actions.append(ReplayUi.button("播放", "/playereplay startid " + id,
                    "以你自己的独立观看实例播放幻影", ChatFormatting.GREEN));
        }
        if (ReplayCommandAccess.canScript(player.createCommandSourceStack()))
        {
            if (actions.getSiblings().size() > 0)
            {
                actions.append(" ");
            }
            actions.append(ReplayUi.button("假人执行", "/playerscript setup " + id,
                    "选择参与者后召唤假人执行其操作", ChatFormatting.AQUA));
        }
        if (actions.getSiblings().size() > 0)
        {
            actions.append(" ");
        }
        if (favorites == null) {
            actions.append(ReplayUi.text("收藏暂不可用", ChatFormatting.GRAY));
        } else {
            actions.append(faved
                ? ReplayUi.button("取消收藏", "/playerrecord unfav " + id + " " + from + " " + page,
                "仅移除你自己的收藏引用", ChatFormatting.YELLOW)
                : ReplayUi.button("收藏", "/playerrecord fav " + id + " " + from + " " + page,
                "收藏只保存引用，不授予管理权限", ChatFormatting.YELLOW));
        }
        player.sendSystemMessage(actions);

        if (ReplayPermissions.canManage(data.metadata.ownerUuid, player.getStringUUID(), isAdmin))
        {
            player.sendSystemMessage(ReplayUi.line(
                    ReplayUi.suggest("改名", "/playerrecord rename " + id + " " + from + " " + page + " ",
                            "点击后补齐新名称回车", ChatFormatting.YELLOW), " ",
                    ReplayUi.button(data.metadata.access == ReplayAccess.PUBLIC ? "设为私有" : "设为公开",
                            "/playerrecord access " + id + " "
                                    + (data.metadata.access == ReplayAccess.PUBLIC ? "private" : "public")
                                    + " " + from + " " + page,
                            "保存后立即生效；旧按钮/收藏/设置页会重新校验", ChatFormatting.YELLOW), " ",
                    ReplayUi.button("删除", "/playerrecord delete " + id + " " + from + " " + page,
                            "需二次确认，不可恢复", ChatFormatting.RED)));
        }
        player.sendSystemMessage(ReplayUi.line(ReplayUi.button("返回列表",
                "/playerrecord " + listCommand(from) + " " + Math.max(1, page), null, ChatFormatting.GRAY)));
    }

    private static String participantNames(ReplayData data)
    {
        StringBuilder sb = new StringBuilder();
        for (ReplayParticipant p : data.participants)
        {
            if (sb.length() > 0)
            {
                sb.append("、");
            }
            sb.append(p.name);
        }
        return sb.length() == 0 ? "（无）" : sb.toString();
    }

    private static String listCommand(String from)
    {
        return switch (from)
        {
            case "fav" -> "favlist";
            case "mine" -> "list mine";
            default -> "list";
        };
    }

    // ==================== 管理 ====================

    private static int renameReplay(CommandContext<CommandSourceStack> ctx, String id,
                                    String newName, String from, int page)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        ReplayData data = ReplayStorage.load(ctx.getSource().getServer(), id);
        if (data == null)
        {
            ctx.getSource().sendFailure(Component.literal("录像不存在"));
            return 0;
        }
        if (!ReplayPermissions.canManage(data.metadata.ownerUuid, player.getStringUUID(), admin(player)))
        {
            ctx.getSource().sendFailure(Component.literal("无权管理该录像"));
            return 0;
        }
        if (ReplayStorage.rename(ctx.getSource().getServer(), id, newName))
        {
            sendInfoPanel(player, ctx.getSource().getServer(), id, from, page);
            return 1;
        }
        ctx.getSource().sendFailure(Component.literal("重命名失败（名称非法或同名录像已存在）"));
        return 0;
    }

    private static int accessReplay(CommandContext<CommandSourceStack> ctx, String id, ReplayAccess access,
                                    String from, int page)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        ReplayData data = ReplayStorage.load(ctx.getSource().getServer(), id);
        if (data == null)
        {
            ctx.getSource().sendFailure(Component.literal("录像不存在"));
            return 0;
        }
        if (!ReplayPermissions.canManage(data.metadata.ownerUuid, player.getStringUUID(), admin(player)))
        {
            ctx.getSource().sendFailure(Component.literal("无权管理该录像"));
            return 0;
        }
        if (!ReplayStorage.setAccess(ctx.getSource().getServer(), id, access))
        {
            ctx.getSource().sendFailure(Component.literal("访问范围写入失败"));
            return 0;
        }
        sendInfoPanel(player, ctx.getSource().getServer(), id, from, page);
        return 1;
    }

    private static int deleteConfirm(CommandContext<CommandSourceStack> ctx, String id, String from, int page)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        ReplayData data = ReplayStorage.load(ctx.getSource().getServer(), id);
        if (data == null)
        {
            ctx.getSource().sendFailure(Component.literal("录像不存在（可能已删除）"));
            return 0;
        }
        if (!ReplayPermissions.canManage(data.metadata.ownerUuid, player.getStringUUID(), admin(player)))
        {
            ctx.getSource().sendFailure(Component.literal("无权删除该录像"));
            return 0;
        }
        player.sendSystemMessage(ReplayUi.line(
                ReplayUi.text("确认删除录像 " + data.metadata.name + "？", ChatFormatting.RED),
                ReplayUi.gray("（不可恢复，收藏引用会失效）")));
        player.sendSystemMessage(ReplayUi.line(
                ReplayUi.button("确认删除", "/playerrecord delete " + id + " confirm " + from + " " + page,
                        null, ChatFormatting.RED), " ",
                ReplayUi.button("取消", "/playerrecord info " + id + " " + from + " " + page,
                        null, ChatFormatting.GRAY)));
        return 1;
    }

    private static int deleteExec(CommandContext<CommandSourceStack> ctx, String id, String from, int page)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        MinecraftServer server = ctx.getSource().getServer();
        ReplayData data = ReplayStorage.load(server, id);
        if (data == null)
        {
            ctx.getSource().sendFailure(Component.literal("录像不存在（可能已删除）"));
            return 0;
        }
        if (!ReplayPermissions.canManage(data.metadata.ownerUuid, player.getStringUUID(), admin(player)))
        {
            ctx.getSource().sendFailure(Component.literal("无权删除该录像"));
            return 0;
        }
        if (ReplayStorage.delete(server, id))
        {
            ReplayFavorites.remove(server, player.getStringUUID(), id);
            ReplayLibraryPanel.send(player, server, from, page, ReplayCommandAccess.canPlayPhantom(player.createCommandSourceStack()));
            return 1;
        }
        ctx.getSource().sendFailure(Component.literal("删除失败"));
        return 0;
    }

    private static int favorite(CommandContext<CommandSourceStack> ctx, String id, boolean add,
                                String from, int page)
    {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null)
        {
            return 0;
        }
        MinecraftServer server = ctx.getSource().getServer();
        ReplayData data = ReplayStorage.load(server, id);
        if (data == null)
        {
            ctx.getSource().sendFailure(Component.literal("录像不存在（可能已删除）"));
            return 0;
        }
        if (!ReplayPermissions.canView(data.metadata.access, data.metadata.ownerUuid,
                player.getStringUUID(), admin(player)))
        {
            ctx.getSource().sendFailure(Component.literal("无权收藏该录像"));
            return 0;
        }
        boolean ok = add
                ? ReplayFavorites.add(server, player.getStringUUID(), id)
                : ReplayFavorites.remove(server, player.getStringUUID(), id);
        if (!ok)
        {
            ctx.getSource().sendFailure(Component.literal(add ? "收藏写入失败" : "取消收藏写入失败"));
            return 0;
        }
        sendInfoPanel(player, server, id, from, page);
        return 1;
    }
}
