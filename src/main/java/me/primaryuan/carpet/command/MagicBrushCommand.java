package me.primaryuan.carpet.command;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import me.primaryuan.carpet.i18n.ServerI18n;
import me.primaryuan.carpet.util.ChatButtons;
import me.primaryuan.carpet.magicbrush.BrushColors;
import me.primaryuan.carpet.magicbrush.BrushLimits;
import me.primaryuan.carpet.magicbrush.BrushMaterials;
import me.primaryuan.carpet.magicbrush.BrushSession;
import me.primaryuan.carpet.magicbrush.MagicBrushManager;
import me.primaryuan.carpet.magicbrush.MagicBrushServices;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public class MagicBrushCommand {

    private static final List<PryActionPanel.Action> CONTROLS = List.of(
            new PryActionPanel.Action("brush_on", "on"), new PryActionPanel.Action("brush_off", "off"),
            new PryActionPanel.Action("pen_down", "pen down"), new PryActionPanel.Action("pen_up", "pen up"),
            new PryActionPanel.Action("undo", "undo"), new PryActionPanel.Action("redo", "redo"));
    private static final List<PryActionPanel.Action> TOOLS = List.of(
            new PryActionPanel.Action("ink", "tool ink"), new PryActionPanel.Action("block", "tool block"),
            new PryActionPanel.Action("item", "tool item"), new PryActionPanel.Action("eraser", "tool eraser"),
            new PryActionPanel.Action("restore_erase", "restore"));
    private static final PryActionPanel.Action SNAP_ON = new PryActionPanel.Action("snap_on", "snap on");
    private static final PryActionPanel.Action SNAP_OFF = new PryActionPanel.Action("snap_off", "snap off");

    private static final List<String> WIDTHS = List.of("0.03", "0.08", "0.25", "0.5", "1.0");
    private static final List<String> DEPTHS = List.of("0.5", "2", "4", "8", "16");
    private static final List<String> SMOOTHNESS = List.of("0", "1", "2", "3");

    /** 16 色英文名补全（DyeColor 顺序） */
    private static final SuggestionProvider<CommandSourceStack> COLOR_SUGGESTIONS =
            (context, builder) -> {
                for (DyeColor dye : DyeColor.values()) {
                    builder.suggest(dye.getName());
                }
                return builder.buildFuture();
            };

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            var actions = new ArrayList<>(CONTROLS);
            actions.addAll(TOOLS);
            actions.add(SNAP_ON);
            actions.add(SNAP_OFF);
            var tool = Commands.literal("tool");
            for (var value : BrushSession.Tool.values()) {
                tool.then(Commands.literal(value.name().toLowerCase(Locale.ROOT)).executes(ctx ->
                        configure(ctx, session -> session.setTool(value))));
            }
            actions.add(new PryActionPanel.Action("color_auto", "color auto"));
            for (DyeColor color : DyeColor.values()) {
                actions.add(new PryActionPanel.Action("color_" + color.getName(), "color " + color.getName()));
            }
            for (String value : WIDTHS) actions.add(setting("width", value));
            for (String value : DEPTHS) actions.add(setting("depth", value));
            for (String value : SMOOTHNESS) actions.add(setting("smooth", value));
            // 规则关闭时整棵命令不可见（不显示、不可执行）
            dispatcher.register(Commands.literal("magicbrush")
                    .requires(CommandSupport.requirement(source -> CommandSupport.allowed(source, CarpetPrimaryuanSettings.magicBrush)))
                    .executes(ctx -> showPanel(ctx.getSource()))
                    .then(PryActionPanel.register(dispatcher, "magicbrush", actions, MagicBrushCommand::showPanel))
                    .then(Commands.literal("on").executes(MagicBrushCommand::on))
                    .then(Commands.literal("off").executes(MagicBrushCommand::off))
                    .then(Commands.literal("pen")
                            .then(Commands.literal("down").executes(MagicBrushCommand::penDown))
                            .then(Commands.literal("up").executes(MagicBrushCommand::penUp)))
                    .then(Commands.literal("status").executes(MagicBrushCommand::status))
                    .then(Commands.literal("color")
                            .then(Commands.literal("auto").executes(MagicBrushCommand::colorAuto))
                            .then(CommandSupport.argument("color", com.mojang.brigadier.arguments.StringArgumentType.word())
                                    .suggests(CommandSupport.suggestion(COLOR_SUGGESTIONS))
                                    .executes(MagicBrushCommand::color)))
                    .then(Commands.literal("width")
                            .then(CommandSupport.argument("width", FloatArgumentType.floatArg(
                                            BrushLimits.MIN_WIDTH, BrushLimits.MAX_WIDTH))
                                    .suggests(CommandSupport.suggestion((context, builder) -> {
                                        CommandSupport.suggestMatching(builder, WIDTHS);
                                        return builder.buildFuture();
                                    }))
                                    .executes(MagicBrushCommand::width)))
                    .then(Commands.literal("depth")
                            .then(CommandSupport.argument("depth", FloatArgumentType.floatArg(
                                            (float) BrushLimits.MIN_DEPTH, (float) BrushLimits.MAX_DEPTH))
                                    .suggests(CommandSupport.suggestion((context, builder) -> {
                                        CommandSupport.suggestMatching(builder, DEPTHS);
                                        return builder.buildFuture();
                                    }))
                                    .executes(MagicBrushCommand::depth)))
                    .then(Commands.literal("smooth")
                            .then(CommandSupport.argument("smooth", IntegerArgumentType.integer(
                                            BrushLimits.MIN_SMOOTH, BrushLimits.MAX_SMOOTH))
                                    .suggests(CommandSupport.suggestion((context, builder) -> {
                                        CommandSupport.suggestMatching(builder, SMOOTHNESS);
                                        return builder.buildFuture();
                                    }))
                                    .executes(MagicBrushCommand::smooth)))
                    .then(tool)
                    .then(Commands.literal("snap")
                            .then(Commands.literal("on").executes(ctx -> configure(ctx, s -> s.setSnapping(true))))
                            .then(Commands.literal("off").executes(ctx -> configure(ctx, s -> s.setSnapping(false)))))
                    .then(Commands.literal("restore").executes(ctx -> restore(ctx, null))
                            .then(CommandSupport.argument("stroke", net.minecraft.commands.arguments.UuidArgument.uuid())
                                    .executes(ctx -> restore(ctx, net.minecraft.commands.arguments.UuidArgument.getUuid(ctx, "stroke")))))
                    .then(Commands.literal("draft")
                            .then(Commands.literal("retry").executes(ctx -> configure(ctx, s -> s.resolveDraft(true))))
                            .then(Commands.literal("discard").executes(ctx -> configure(ctx, s -> s.resolveDraft(false)))))
                    .then(Commands.literal("undo").executes(MagicBrushCommand::undo))
                    .then(Commands.literal("redo").executes(MagicBrushCommand::redo))
                    .then(Commands.literal("clear").executes(MagicBrushCommand::clear))
                    // 管理员清画：等级 4（与 /tppset 等跨玩家管理命令同一规范）
                    .then(Commands.literal("admin")
                            .requires(CommandSupport.requirement(CommandSupport::isAdmin))
                            .then(Commands.literal("clear")
                                    .then(Commands.literal("player")
                                            .then(CommandSupport.argument("player", GameProfileArgument.gameProfile())
                                                    .executes(MagicBrushCommand::adminClearPlayer)))
                                    .then(Commands.literal("all").executes(MagicBrushCommand::adminClearAll))
                                    .then(Commands.literal("global").executes(MagicBrushCommand::adminClearGlobal)))));
        });
    }

    private static int showPanel(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.support.player_only"));
            return 0;
        }
        BrushSession session = MagicBrushManager.get(player);
        source.sendSystemMessage(ChatButtons.line(ServerI18n.tr("carpet.rule.magicBrush.name"),
                PryCommand.backButton(source)));
        if (session == null) {
            source.sendSystemMessage(CONTROLS.get(0).button("magicbrush"));
            return 1;
        }
        boolean drawing = session.penState() == BrushSession.PenState.DRAWING;
        source.sendSystemMessage(ChatButtons.line(CONTROLS.get(1).button("magicbrush"),
                CONTROLS.get(drawing ? 3 : 2).button("magicbrush"),
                CONTROLS.get(4).button("magicbrush"), CONTROLS.get(5).button("magicbrush")));
        var tools = Component.empty();
        for (var action : TOOLS) {
            tools.append(action.button("magicbrush", PryActionPanel.text(action.id()),
                    action.id().equalsIgnoreCase(session.tool().name())));
        }
        tools.append((session.snapping() ? SNAP_OFF : SNAP_ON).button("magicbrush"));
        source.sendSystemMessage(tools);
        var colors = Component.empty().append(PryActionPanel.text("color") + " ")
                .append(new PryActionPanel.Action("color_auto", "color auto")
                        .button("magicbrush", PryActionPanel.text("color_auto"), session.tool() == BrushSession.Tool.AUTO));
        for (DyeColor color : DyeColor.values()) {
            var action = new PryActionPanel.Action("color_" + color.getName(), "color " + color.getName());
            String title = ServerI18n.tr("carpetprimaryuan.command.pry.panel.color_" + color.getName()).getString();
            colors.append(action.button("magicbrush", title, color == session.forcedColor()));
        }
        source.sendSystemMessage(colors);
        showSetting(source, "width", WIDTHS, String.format(Locale.ROOT, "%.2f", session.width()));
        showSetting(source, "depth", DEPTHS, String.format(Locale.ROOT, "%.2f", session.depth()));
        showSetting(source, "smooth", SMOOTHNESS, Integer.toString(session.smooth()));
        return 1;
    }

    private static PryActionPanel.Action setting(String name, String value) {
        return new PryActionPanel.Action(name + "_" + value, name + " " + value);
    }

    private static void showSetting(CommandSourceStack source, String name, List<String> presets, String current) {
        var row = Component.empty().append(PryActionPanel.text(name) + " " + current + " ");
        for (String value : presets) {
            row.append(setting(name, value).button("magicbrush", value,
                    Double.parseDouble(value) == Double.parseDouble(current)));
        }
        source.sendSystemMessage(row);
    }

    private static int on(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        return MagicBrushManager.start(player, CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.magicBrush)) ? 1 : 0;
    }

    private static int off(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        if (MagicBrushManager.get(player) == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.not_active"));
            return 0;
        }
        return MagicBrushManager.stop(player) ? 1 : 0;
    }

    private static int penDown(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        BrushSession session = MagicBrushManager.get(player);
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.not_active"));
            return 0;
        }
        return session.startPen() ? 1 : 0;
    }

    private static int penUp(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        BrushSession session = MagicBrushManager.get(player);
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.not_active"));
            return 0;
        }
        return session.endPen() ? 1 : 0;
    }

    private static int status(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        BrushSession session = MagicBrushManager.get(player);
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.not_active"));
            return 0;
        }
        var mode = session.forcedColor() != null
                ? ServerI18n.tr("carpetprimaryuan.magicbrush.color.fixed", session.forcedColor().getName())
                : session.tool() == BrushSession.Tool.AUTO ? ServerI18n.tr("carpetprimaryuan.magicbrush.color.follow")
                : ServerI18n.tr("carpetprimaryuan.command.pry.panel." + session.tool().name().toLowerCase(Locale.ROOT));
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.status",
                ServerI18n.tr(session.penState() == BrushSession.PenState.DRAWING
                        ? "carpetprimaryuan.magicbrush.pen_down"
                        : "carpetprimaryuan.magicbrush.pen_up"),
                mode,
                BrushMaterials.describe(session.statusMaterial()),
                String.format("%.3f", session.width()),
                String.format("%.1f", session.depth()),
                session.smooth(),
                Math.max(0, session.currentPoints().size() - 1),
                MagicBrushServices.repository().savedSegments(player.getUUID(), session.dimension()),
                BrushLimits.MAX_PLAYER_SEGMENTS_PER_DIM));
        return 1;
    }

    /** color auto：取消固定颜色，回到跟随手持 */
    private static int colorAuto(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        BrushSession session = MagicBrushManager.get(player);
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.not_active"));
            return 0;
        }
        if (!session.setColor(null)) {
            return 0;
        }
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.color.auto"));
        return 1;
    }

    private static int color(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        BrushSession session = MagicBrushManager.get(player);
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.not_active"));
            return 0;
        }
        String name = com.mojang.brigadier.arguments.StringArgumentType.getString(context, "color");
        DyeColor dye = BrushColors.byName(name);
        if (dye == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.color.invalid", name));
            return 0;
        }
        if (!session.setColor(dye)) {
            return 0;
        }
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.color.set", dye.getName()));
        return 1;
    }

    private static int width(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        BrushSession session = MagicBrushManager.get(player);
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.not_active"));
            return 0;
        }
        float value = FloatArgumentType.getFloat(context, "width");
        if (!session.setWidth(value)) {
            return 0;
        }
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.width.set",
                String.format("%.3f", value)));
        return 1;
    }

    private static int depth(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        BrushSession session = MagicBrushManager.get(player);
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.not_active"));
            return 0;
        }
        float value = FloatArgumentType.getFloat(context, "depth");
        if (!session.setDepth(value)) {
            return 0;
        }
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.depth.set",
                String.format("%.1f", value)));
        return 1;
    }

    private static int smooth(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        BrushSession session = MagicBrushManager.get(player);
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.not_active"));
            return 0;
        }
        int value = IntegerArgumentType.getInteger(context, "smooth");
        if (!session.setSmooth(value)) {
            return 0;
        }
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.smooth.set", value));
        return 1;
    }

    private static int configure(CommandContext<CommandSourceStack> ctx,
                                 java.util.function.Predicate<BrushSession> change) {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null) return 0;
        BrushSession session = MagicBrushManager.get(player);
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.not_active"));
            return 0;
        }
        return change.test(session) ? 1 : 0;
    }

    private static int restore(CommandContext<CommandSourceStack> ctx, UUID expected) {
        ServerPlayer player = CommandSupport.requirePlayer(ctx);
        if (player == null) return 0;
        String dim = MagicBrushServices.dimensionId((ServerLevel) player.level());
        var result = MagicBrushServices.repository().restoreErased(player.getUUID(), dim,
                CommandSupport.isAdmin(ctx.getSource()), expected);
        if (!result.ok()) {
            sendHistoryFailure(player, result, "carpetprimaryuan.magicbrush.undo.empty");
            return 0;
        }
        MagicBrushServices.renderer().ensureStroke(MagicBrushServices.server(), result.affected().get(0));
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.redo.ok"));
        return 1;
    }

    private static int undo(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        BrushSession session = MagicBrushManager.get(player);
        if (session != null && !session.endPen()) {
            return 0;
        }
        String dim = MagicBrushServices.dimensionId((ServerLevel) player.level());
        var result = MagicBrushServices.repository().undo(player.getUUID(), dim);
        if (!result.ok()) {
            sendHistoryFailure(player, result, "carpetprimaryuan.magicbrush.undo.empty");
            return 0;
        }
        for (var stroke : result.affected()) {
            MagicBrushServices.renderer().removeStrokeDisplays(stroke.id());
        }
        MagicBrushManager.onStrokesRemoved(result.affected());
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.undo.ok"));
        return 1;
    }

    private static int redo(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        BrushSession session = MagicBrushManager.get(player);
        if (session != null && !session.endPen()) {
            return 0;
        }
        String dim = MagicBrushServices.dimensionId((ServerLevel) player.level());
        var result = MagicBrushServices.repository().redo(player.getUUID(), dim);
        if (!result.ok()) {
            sendHistoryFailure(player, result, "carpetprimaryuan.magicbrush.redo.empty");
            return 0;
        }
        for (var stroke : result.affected()) {
            MagicBrushServices.renderer().ensureStroke(MagicBrushServices.server(), stroke);
        }
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.redo.ok"));
        return 1;
    }

    private static int clear(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        BrushSession session = MagicBrushManager.get(player);
        if (session != null && !session.endPen()) {
            return 0;
        }
        String dim = MagicBrushServices.dimensionId((ServerLevel) player.level());
        var result = MagicBrushServices.repository().clear(player.getUUID(), dim);
        if (!result.ok()) {
            sendHistoryFailure(player, result, "carpetprimaryuan.magicbrush.clear.empty");
            return 0;
        }
        removeScopeDisplays(result);
        MagicBrushManager.discardActiveStrokes(player.getUUID(), dim, false);
        announceClear(player, result, "carpetprimaryuan.magicbrush.clear.ok");
        return 1;
    }

    /** 清画反馈：清掉笔画时报数量，区分空范围和仅清理历史记录 */
    private static void announceClear(ServerPlayer player,
                                      me.primaryuan.carpet.magicbrush.BrushRepository.CommitResult result,
                                      String countKey) {
        if (result.affected().isEmpty()) {
            player.sendSystemMessage(ServerI18n.tr(result.historyOnly()
                    ? "carpetprimaryuan.magicbrush.admin.redo_only"
                    : "carpetprimaryuan.magicbrush.admin.empty"));
            return;
        }
        player.sendSystemMessage(ServerI18n.tr(countKey, result.affected().size()));
    }

    /** admin clear player：指定玩家在当前维度的画作（支持已知离线玩家） */
    private static int adminClearPlayer(CommandContext<CommandSourceStack> context)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        UUID target = targetPlayerId(context, "player");
        if (target == null) {
            return 0;
        }
        String dim = MagicBrushServices.dimensionId((ServerLevel) player.level());
        var result = MagicBrushServices.repository().clear(target, dim);
        if (!result.ok()) {
            sendHistoryFailure(player, result, "carpetprimaryuan.magicbrush.admin.empty");
            return 0;
        }
        MagicBrushServices.renderer().discardOwnerDimension(target, dim);
        MagicBrushManager.discardActiveStrokes(target, dim, false);
        announceClear(player, result, "carpetprimaryuan.magicbrush.admin.clear.player.ok");
        return 1;
    }

    /** admin clear all：当前维度全部玩家的画作 */
    private static int adminClearAll(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        String dim = MagicBrushServices.dimensionId((ServerLevel) player.level());
        var result = MagicBrushServices.repository().clearDimension(dim);
        if (!result.ok()) {
            sendHistoryFailure(player, result, "carpetprimaryuan.magicbrush.admin.empty");
            return 0;
        }
        MagicBrushServices.renderer().rebuildDimension(MagicBrushServices.server(),
                MagicBrushServices.repository(), dim);
        MagicBrushManager.discardActiveStrokes(null, dim, false);
        announceClear(player, result, "carpetprimaryuan.magicbrush.admin.clear.all.ok");
        return 1;
    }

    /** admin clear global：所有维度、所有玩家的画作 */
    private static int adminClearGlobal(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;
        var result = MagicBrushServices.repository().clearAll();
        if (!result.ok()) {
            sendHistoryFailure(player, result, "carpetprimaryuan.magicbrush.admin.empty");
            return 0;
        }
        MagicBrushServices.renderer().rebuildAll(MagicBrushServices.server(),
                MagicBrushServices.repository());
        MagicBrushManager.discardActiveStrokes(null, null, true);
        announceClear(player, result, "carpetprimaryuan.magicbrush.admin.clear.global.ok");
        return 1;
    }

    /**
     * 目标玩家解析：必须恰好一个目标；选择器返回多人（如 {@code @a}）时明确拒绝，
     * 不静默取第一人。未知玩家由 GameProfileArgument 给出标准错误。
     * 返回 null 表示已反馈，调用方停止执行。
     */
    private static UUID targetPlayerId(CommandContext<CommandSourceStack> context, String arg)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        //#if MC < 12110
        //$$ java.util.List<java.util.UUID> ids = new java.util.ArrayList<>();
        //$$ for (com.mojang.authlib.GameProfile profile
        //$$         : GameProfileArgument.getGameProfiles(context, arg)) {
        //$$     ids.add(profile.getId());
        //$$ }
        //#else
        java.util.List<UUID> ids = new java.util.ArrayList<>();
        for (net.minecraft.server.players.NameAndId entry
                : GameProfileArgument.getGameProfiles(context, arg)) {
            ids.add(entry.id());
        }
        //#endif
        UUID target = singleTarget(ids);
        if (target == null) {
            context.getSource().sendFailure(ServerI18n.tr(
                    "carpetprimaryuan.magicbrush.admin.multiple_players"));
            return null;
        }
        return target;
    }

    /**
     * 目标集合必须恰好一人：选择器返回多人（如 {@code @a}）时返回 null，
     * 由调用方明确拒绝，不静默取第一个。空集合同样返回 null。
     */
    public static UUID singleTarget(java.util.Collection<java.util.UUID> ids) {
        if (ids == null || ids.size() != 1) {
            return null;
        }
        return ids.iterator().next();
    }

    /** 清除结果涉及的显示；维度/全局清理由调用方按范围批量回收 */
    private static void removeScopeDisplays(me.primaryuan.carpet.magicbrush.BrushRepository.CommitResult result) {
        for (var stroke : result.affected()) {
            MagicBrushServices.renderer().removeStrokeDisplays(stroke.id());
        }
    }

    /** 历史命令按真实失败分类反馈；详细 IO 原因由仓库日志记录。 */
    private static void sendHistoryFailure(ServerPlayer player,
                                           me.primaryuan.carpet.magicbrush.BrushRepository.CommitResult result,
                                           String emptyKey) {
        String key = switch (result.failure()) {
            case NO_HISTORY -> emptyKey;
            case READ_ONLY -> "carpetprimaryuan.magicbrush.readonly";
            case OVER_BUDGET -> "carpetprimaryuan.magicbrush.stroke.budget";
            case INVALID_DATA -> "carpetprimaryuan.magicbrush.stroke.invalid";
            case IO_FAILURE -> "carpetprimaryuan.magicbrush.save_failed";
            case NONE -> emptyKey;
        };
        player.sendSystemMessage(ServerI18n.tr(key));
    }
}
