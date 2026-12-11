package me.primaryuan.carpet.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.context.ParsedCommandNode;
import com.mojang.brigadier.context.StringRange;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import me.primaryuan.carpet.handler.countdown.CountdownChannel;
import me.primaryuan.carpet.handler.countdown.CountdownManager;
import me.primaryuan.carpet.handler.countdown.CountdownTargets;
import me.primaryuan.carpet.handler.countdown.CountdownTime;
import me.primaryuan.carpet.i18n.ServerI18n;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.selector.EntitySelector;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * /countdown 命令：旧版倒计时兼容入口（规则 countdown 控制可用性）。
 *
 * <p>与 /timer 共用同一个 CountdownManager 与活动会话：旧 start 映射 legacy 会话
 * （按渠道组合渲染、旧节拍表与音效配方），控制类子命令直接操作共享会话。
 * 新用法优先 /timer，本类只为既有命令方块与玩家习惯保留。</p>
 *
 * <p>树形结构（display 用 + 组合、增量补全；players 为原版 EntityArgument，
 * 补全与校验均为原生行为）：</p>
 * <pre>
 * /countdown start &lt;time&gt; [display] [players]
 * /countdown pause | resume | stop | status
 * /countdown add &lt;time&gt; | remove &lt;time&gt;
 * /countdown set time|display|players|last|label|milestones|sound ...
 * </pre>
 *
 * <p>参数类型只允许原版已注册类型（自定义 ArgumentType 未注册 ArgumentTypeInfos
 * 时，玩家登录构建命令树同步包会抛 Unrecognized argument type 并踢出玩家）。
 * 时间参数因此用 word 字符串在执行体内解析（非法输入给专用提示，体验不受损）；
 * "独立 @a = 动态全服"的判定经 Brigadier 节点 range 从原始输入截取参数文本。</p>
 *
 * <p>权限等级 2（命令方块可用）。规则关闭时命令树保持可见以便给出明确提示
 * "功能已关闭"（任务书要求，区别于其他 PRY 命令的静默隐藏）；管理器拒绝
 * 重复 start，stop 任意状态立即清理。</p>
 */
public final class CountdownCommand {

    /** label 最大长度（Unicode 码点） */
    private static final int MAX_LABEL_CODE_POINTS = 128;

    /** 省略 display 参数时的默认组合 */
    private static final String DEFAULT_DISPLAY = "bossbar+title";

    private static final List<String> TIME_SUGGESTIONS = List.of("10s", "30s", "60s", "5m", "1m30s", "2h");

    private CountdownCommand() {}

    // ==================== 注册 ====================

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("countdown")
                    // 权限等级 2（LEVEL_GAMEMASTERS）；规则门控在各执行体内做，保证关闭时有明确提示
                    .requires(CommandSupport.requirement(source -> CommandSupport.allowed(source, CarpetPrimaryuanSettings.countdown)))
                    .then(startBranch())
                    .then(Commands.literal("pause").executes(CountdownCommand::executePause))
                    .then(Commands.literal("resume").executes(CountdownCommand::executeResume))
                    .then(Commands.literal("stop").executes(CountdownCommand::executeStop))
                    .then(Commands.literal("status").executes(CountdownCommand::executeStatus))
                    .then(Commands.literal("add").then(timeNode(CountdownCommand::executeAdd)))
                    .then(Commands.literal("remove").then(timeNode(CountdownCommand::executeRemove)))
                    .then(Commands.literal("set")
                            .then(Commands.literal("time").then(timeNode(CountdownCommand::executeSetTime)))
                            .then(Commands.literal("display").then(CommandSupport.argument("display", StringArgumentType.word())
                                    .suggests(CommandSupport.suggestion(CountdownCommand::suggestDisplay))
                                    .executes(CountdownCommand::executeSetDisplay)))
                            .then(Commands.literal("players").then(CommandSupport.argument("players", EntityArgument.players())
                                    .executes(CountdownCommand::executeSetPlayers)))
                            .then(Commands.literal("last").then(CommandSupport.argument("last", StringArgumentType.word())
                                    .suggests(CommandSupport.suggestion(CountdownCommand::suggestTimeOrAll))
                                    .executes(CountdownCommand::executeSetLast)))
                            .then(Commands.literal("label").then(CommandSupport.argument("label", StringArgumentType.greedyString())
                                    .executes(CountdownCommand::executeSetLabel)))
                            .then(Commands.literal("milestones").then(CommandSupport.argument("mode", StringArgumentType.word())
                                    .suggests(CommandSupport.suggestion(CountdownCommand::suggestOnOff))
                                    .executes(CountdownCommand::executeSetMilestones)))
                            .then(Commands.literal("sound").then(CommandSupport.argument("mode", StringArgumentType.word())
                                    .suggests(CommandSupport.suggestion(CountdownCommand::suggestOnOff))
                                    .executes(CountdownCommand::executeSetSound))));
            dispatcher.register(root);
        });
    }

    private static LiteralArgumentBuilder<CommandSourceStack> startBranch() {
        RequiredArgumentBuilder<CommandSourceStack, ?> players = CommandSupport.argument("players", EntityArgument.players())
                .executes(ctx -> executeStart(ctx, StringArgumentType.getString(ctx, "display"), true));
        RequiredArgumentBuilder<CommandSourceStack, ?> display = CommandSupport.argument("display", StringArgumentType.word())
                .suggests(CommandSupport.suggestion(CountdownCommand::suggestDisplay))
                .executes(ctx -> executeStart(ctx, StringArgumentType.getString(ctx, "display"), false))
                .then(players);
        RequiredArgumentBuilder<CommandSourceStack, ?> time = CommandSupport.argument("time", StringArgumentType.word())
                .suggests(CommandSupport.suggestion(CountdownCommand::suggestTime))
                .executes(ctx -> executeStart(ctx, null, false))
                .then(display);
        return Commands.literal("start").then(time);
    }

    private static RequiredArgumentBuilder<CommandSourceStack, ?> timeNode(Execute handler) {
        return CommandSupport.argument("time", StringArgumentType.word())
                .suggests(CommandSupport.suggestion(CountdownCommand::suggestTime))
                .executes(ctx -> handler.run(ctx));
    }

    @FunctionalInterface
    private interface Execute {
        int run(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException;
    }

    // ==================== 补全 ====================

    private static CompletableFuture<Suggestions> suggestTime(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        suggestTimeCandidates(builder, false);
        return builder.buildFuture();
    }

    private static void suggestTimeCandidates(SuggestionsBuilder builder, boolean allowAll) {
        String remaining = builder.getRemainingLowerCase();
        if (allowAll && "all".startsWith(remaining)) {
            builder.suggest("all");
        }
        for (String suggestion : TIME_SUGGESTIONS) {
            if (suggestion.startsWith(remaining)) {
                builder.suggest(suggestion);
            }
        }
    }

    /** display 渠道组合增量补全：+ 后仅建议未用渠道 */
    private static CompletableFuture<Suggestions> suggestDisplay(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        String remaining = builder.getRemaining();
        int plus = remaining.lastIndexOf('+');
        EnumSet<CountdownChannel> used = EnumSet.noneOf(CountdownChannel.class);
        String typed;
        if (plus >= 0) {
            try {
                used.addAll(CountdownChannel.parseCombo(remaining.substring(0, plus)));
            } catch (IllegalArgumentException ignored) {
                // 前缀含未完成段时忽略，按全量建议
            }
            typed = remaining.substring(plus + 1).toLowerCase(Locale.ROOT);
        } else {
            typed = remaining.toLowerCase(Locale.ROOT);
        }
        SuggestionsBuilder target = plus >= 0 ? builder.createOffset(builder.getStart() + plus + 1) : builder;
        EnumSet<CountdownChannel> candidates = EnumSet.noneOf(CountdownChannel.class);
        CountdownChannel.suggestNext(typed, used, candidates);
        for (CountdownChannel channel : candidates) {
            target.suggest(channel.id());
        }
        return target.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestTimeOrAll(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        suggestTimeCandidates(builder, true);
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestOnOff(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        String remaining = builder.getRemainingLowerCase();
        if ("on".startsWith(remaining)) {
            builder.suggest("on");
        }
        if ("off".startsWith(remaining)) {
            builder.suggest("off");
        }
        return builder.buildFuture();
    }

    // ==================== 执行体 ====================

    /** 执行前兜底，防止已解析的指令在规则关闭后继续执行。 */
    private static boolean checkDisabled(CommandSourceStack source) {
        if (!CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.countdown)) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.disabled"));
            return true;
        }
        return false;
    }

    /**
     * 时间参数在执行体内解析（word 字符串，非法输入给专用提示）；
     * allowAll 支持 all，以 -1 哨兵返回，调用方映射为"全程"。
     *
     * @return 秒数；输入非法时已发送失败提示并返回 null
     */
    private static Long parseTime(CommandSourceStack source, String raw, boolean allowAll) {
        if (allowAll && raw.equalsIgnoreCase("all")) {
            return -1L;
        }
        try {
            return CountdownTime.parseSeconds(raw);
        } catch (IllegalArgumentException e) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.bad_time", raw));
            return null;
        }
    }

    /** 从命令原始输入截取参数节点的文本（Brigadier 公开 API），用于判定独立 @a 的动态全服模式 */
    private static String nodeText(CommandContext<CommandSourceStack> ctx, String name) {
        String input = ctx.getInput();
        for (ParsedCommandNode<CommandSourceStack> node : ctx.getNodes()) {
            if (name.equals(node.getNode().getName())) {
                StringRange range = node.getRange();
                return input.substring(Math.min(range.getStart(), input.length()),
                        Math.min(range.getEnd(), input.length()));
            }
        }
        return null;
    }

    private static int executeStart(CommandContext<CommandSourceStack> ctx, String displayRaw,
                                    boolean hasPlayers) {
        CommandSourceStack source = ctx.getSource();
        if (checkDisabled(source)) {
            return 0;
        }
        Long seconds = parseTime(source, StringArgumentType.getString(ctx, "time"), false);
        if (seconds == null) {
            return 0;
        }
        EnumSet<CountdownChannel> channels = parseChannels(source, displayRaw, DEFAULT_DISPLAY);
        if (channels == null) {
            return 0;
        }
        CountdownTargets.Resolved resolved = CountdownTargets.resolve(
                hasPlayers ? nodeText(ctx, "players") : null,
                hasPlayers ? ctx.getArgument("players", EntitySelector.class) : null,
                source);
        if (!resolved.dynamicAll() && resolved.realCount() == 0) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_match"));
            return 0;
        }
        int result = CountdownManager.get().startLegacy(source.getServer(), seconds, channels,
                resolved.dynamicAll(), resolved.targets());
        if (result != 0) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.already_running"));
            return 0;
        }
        source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.countdown.started",
                CountdownTime.formatClock(seconds)), false);
        return 1;
    }

    private static int executePause(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (checkDisabled(source)) {
            return 0;
        }
        CountdownManager manager = CountdownManager.get();
        return switch (manager.pause(source.getServer())) {
            case 0 -> {
                source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.countdown.paused",
                        CountdownTime.formatClock(manager.remainingCeilSeconds())), false);
                yield 1;
            }
            case 1 -> {
                source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.already_paused"));
                yield 0;
            }
            default -> {
                source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_active"));
                yield 0;
            }
        };
    }

    private static int executeResume(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (checkDisabled(source)) {
            return 0;
        }
        CountdownManager manager = CountdownManager.get();
        return switch (manager.resume(source.getServer())) {
            case 0 -> {
                source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.countdown.resumed",
                        CountdownTime.formatClock(manager.remainingCeilSeconds())), false);
                yield 1;
            }
            case 1 -> {
                source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.running_now"));
                yield 0;
            }
            default -> {
                source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_active"));
                yield 0;
            }
        };
    }

    private static int executeStop(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (checkDisabled(source)) {
            return 0;
        }
        if (!CountdownManager.get().stopImmediate()) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_active"));
            return 0;
        }
        source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.countdown.stopped"), false);
        return 1;
    }

    private static int executeStatus(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (checkDisabled(source)) {
            return 0;
        }
        CountdownManager manager = CountdownManager.get();
        if (!manager.hasActiveSession()) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_active"));
            return 0;
        }
        String stateText = switch (manager.state()) {
            case RUNNING -> ServerI18n.tr("carpetprimaryuan.command.countdown.state_running").getString();
            case PAUSED -> ServerI18n.tr("carpetprimaryuan.command.countdown.state_paused").getString();
            default -> ServerI18n.tr("carpetprimaryuan.command.countdown.state_completing").getString();
        };
        String targetsText = manager.dynamicAll()
                ? ServerI18n.tr("carpetprimaryuan.command.countdown.targets_all").getString()
                : ServerI18n.tr("carpetprimaryuan.command.countdown.targets_players", manager.targetCount()).getString();
        if (manager.mode() == me.primaryuan.carpet.handler.countdown.TimerMode.UP) {
            // 旧入口 status 兼容查看正计时会话：时间字段换已用时，总时长占位
            source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.countdown.status",
                    stateText,
                    me.primaryuan.carpet.handler.countdown.CountdownTime.formatUpTenths(manager.elapsedNanos()),
                    "--",
                    CountdownChannel.formatCombo(manager.channels()),
                    targetsText), false);
            return 1;
        }
        source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.countdown.status",
                stateText,
                CountdownTime.formatClock(manager.remainingCeilSeconds()),
                CountdownTime.formatClock(manager.durationSeconds()),
                CountdownChannel.formatCombo(manager.channels()),
                targetsText), false);
        return 1;
    }

    private static int executeAdd(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (checkDisabled(source)) {
            return 0;
        }
        Long seconds = parseTime(source, StringArgumentType.getString(ctx, "time"), false);
        if (seconds == null) {
            return 0;
        }
        CountdownManager manager = CountdownManager.get();
        int result = manager.addTime(source.getServer(), seconds);
        if (result == -3) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.timer.up_no_time"));
            return 0;
        }
        if (result == -2) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.time_cap"));
            return 0;
        }
        if (result != 0) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_active"));
            return 0;
        }
        int remaining = manager.remainingCeilSeconds();
        source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.countdown.time_added",
                CountdownTime.formatClock(seconds), CountdownTime.formatClock(remaining)), false);
        return 1;
    }

    private static int executeRemove(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (checkDisabled(source)) {
            return 0;
        }
        Long seconds = parseTime(source, StringArgumentType.getString(ctx, "time"), false);
        if (seconds == null) {
            return 0;
        }
        CountdownManager manager = CountdownManager.get();
        int removed = manager.removeTime(source.getServer(), seconds);
        if (removed == -3) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.timer.up_no_time"));
            return 0;
        }
        if (removed != 0) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_active"));
            return 0;
        }
        int remaining = manager.remainingCeilSeconds();
        source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.countdown.time_removed",
                CountdownTime.formatClock(seconds), CountdownTime.formatClock(remaining)), false);
        return 1;
    }

    private static int executeSetTime(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (checkDisabled(source)) {
            return 0;
        }
        Long seconds = parseTime(source, StringArgumentType.getString(ctx, "time"), false);
        if (seconds == null) {
            return 0;
        }
        CountdownManager manager = CountdownManager.get();
        int result = manager.setTime(source.getServer(), seconds);
        if (result == -3) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.timer.up_no_time"));
            return 0;
        }
        if (result != 0) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_active"));
            return 0;
        }
        source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.countdown.time_set",
                CountdownTime.formatClock(seconds)), false);
        return 1;
    }

    private static EnumSet<CountdownChannel> parseChannels(CommandSourceStack source, String raw, String fallback) {
        String input = raw == null ? fallback : raw;
        try {
            return CountdownChannel.parseCombo(input);
        } catch (IllegalArgumentException e) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.bad_display", e.getMessage()));
            return null;
        }
    }

    private static int executeSetDisplay(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (checkDisabled(source)) {
            return 0;
        }
        EnumSet<CountdownChannel> channels = parseChannels(source, StringArgumentType.getString(ctx, "display"), null);
        if (channels == null) {
            return 0;
        }
        CountdownManager manager = CountdownManager.get();
        if (manager.setDisplay(source.getServer(), channels) != 0) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_active"));
            return 0;
        }
        source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.countdown.display_set",
                CountdownChannel.formatCombo(channels)), false);
        return 1;
    }

    private static int executeSetPlayers(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (checkDisabled(source)) {
            return 0;
        }
        CountdownTargets.Resolved resolved = CountdownTargets.resolve(
                nodeText(ctx, "players"),
                ctx.getArgument("players", EntitySelector.class),
                source);
        if (!resolved.dynamicAll() && resolved.realCount() == 0) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_match"));
            return 0;
        }
        CountdownManager manager = CountdownManager.get();
        if (manager.setTargets(source.getServer(), resolved.dynamicAll(), resolved.targets()) != 0) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_active"));
            return 0;
        }
        String targetsText = resolved.dynamicAll()
                ? ServerI18n.tr("carpetprimaryuan.command.countdown.targets_all").getString()
                : ServerI18n.tr("carpetprimaryuan.command.countdown.targets_players", resolved.realCount()).getString();
        source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.countdown.players_set", targetsText), false);
        return 1;
    }

    private static int executeSetLast(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (checkDisabled(source)) {
            return 0;
        }
        Long value = parseTime(source, StringArgumentType.getString(ctx, "last"), true);
        if (value == null) {
            return 0;
        }
        Long seconds = value == -1L ? null : value;
        CountdownManager manager = CountdownManager.get();
        if (manager.setLastWindow(source.getServer(), seconds) != 0) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_active"));
            return 0;
        }
        String windowText = seconds == null
                ? ServerI18n.tr("carpetprimaryuan.command.countdown.last_all").getString()
                : CountdownTime.formatClock(seconds);
        source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.countdown.last_set", windowText), false);
        return 1;
    }

    private static int executeSetLabel(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (checkDisabled(source)) {
            return 0;
        }
        String label = StringArgumentType.getString(ctx, "label").trim();
        if (label.isEmpty() || label.codePointCount(0, label.length()) > MAX_LABEL_CODE_POINTS) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.bad_label", MAX_LABEL_CODE_POINTS));
            return 0;
        }
        CountdownManager manager = CountdownManager.get();
        if (manager.setLabel(source.getServer(), label) != 0) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_active"));
            return 0;
        }
        source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.countdown.label_set", label), false);
        return 1;
    }

    private static Boolean parseOnOff(CommandSourceStack source, String raw) {
        if (raw.equalsIgnoreCase("on")) {
            return true;
        }
        if (raw.equalsIgnoreCase("off")) {
            return false;
        }
        source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.bad_mode", raw));
        return null;
    }

    private static int executeSetMilestones(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (checkDisabled(source)) {
            return 0;
        }
        Boolean on = parseOnOff(source, StringArgumentType.getString(ctx, "mode"));
        if (on == null) {
            return 0;
        }
        CountdownManager manager = CountdownManager.get();
        if (manager.setMilestones(source.getServer(), on) != 0) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_active"));
            return 0;
        }
        source.sendSuccess(() -> ServerI18n.tr(on
                ? "carpetprimaryuan.command.countdown.milestones_on"
                : "carpetprimaryuan.command.countdown.milestones_off"), false);
        return 1;
    }

    private static int executeSetSound(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (checkDisabled(source)) {
            return 0;
        }
        Boolean on = parseOnOff(source, StringArgumentType.getString(ctx, "mode"));
        if (on == null) {
            return 0;
        }
        CountdownManager manager = CountdownManager.get();
        if (manager.setSound(on) != 0) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_active"));
            return 0;
        }
        source.sendSuccess(() -> ServerI18n.tr(on
                ? "carpetprimaryuan.command.countdown.sound_on"
                : "carpetprimaryuan.command.countdown.sound_off"), false);
        return 1;
    }
}
