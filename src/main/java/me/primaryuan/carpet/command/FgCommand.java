package me.primaryuan.carpet.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import me.primaryuan.carpet.handler.fakegames.FakeGameManager;
import me.primaryuan.carpet.handler.fakegames.FakeGamePermissions;
import me.primaryuan.carpet.handler.fakegames.FakeGamePreferences;
import me.primaryuan.carpet.handler.fakegames.FakeGameResults;
import me.primaryuan.carpet.handler.fakegames.FakeGameSettings;
import me.primaryuan.carpet.handler.fakegames.FakeGameUi;
import me.primaryuan.carpet.handler.fakegames.GameMember;
import me.primaryuan.carpet.handler.fakegames.GameSession;
import me.primaryuan.carpet.handler.fakegames.GameType;
import me.primaryuan.carpet.handler.fakegames.MemberState;
import me.primaryuan.carpet.handler.fakegames.SessionPhase;
import me.primaryuan.carpet.i18n.ServerI18n;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * /fakegame 与 /fg：假游戏统一入口。主面板、游戏列表、参数页、准备、管理全部为
 * 可点击聊天面板；每个按钮携带场次 ID，旧邀请/旧按钮不会误操作下一局。
 */
public final class FgCommand {

    private static final SuggestionProvider<CommandSourceStack> GAME_SUGGESTIONS =
            (context, builder) -> CommandSupport.suggest(
                    Arrays.stream(GameType.values()).map(t -> t.id)::iterator, builder);
    private static final SuggestionProvider<CommandSourceStack> SESSION_SUGGESTIONS =
            (context, builder) -> {
                GameSession session = FakeGameManager.get().current();
                if (session != null && session.phase != SessionPhase.FINISHED) {
                    builder.suggest(session.id);
                }
                return builder.buildFuture();
            };
    private static final SuggestionProvider<CommandSourceStack> SETTING_SUGGESTIONS =
            (context, builder) -> {
                GameSession session = currentSession(context, "session");
                if (session != null) {
                    for (GameType.Setting setting : session.type.visibleSettings(session.option("mode"))) {
                        builder.suggest(setting.key());
                    }
                }
                return builder.buildFuture();
            };
    private static final SuggestionProvider<CommandSourceStack> RESULT_SESSION_SUGGESTIONS =
            (context, builder) -> {
                String sessionId = FakeGameManager.get().finishedSessionId();
                if (sessionId != null) {
                    builder.suggest(sessionId);
                }
                return builder.buildFuture();
            };
    private static final SuggestionProvider<CommandSourceStack> SESSION_VALUE_SUGGESTIONS =
            (context, builder) -> {
                GameSession session = currentSession(context, "session");
                String key = argumentOrNull(context, "key");
                if (session != null && key != null) {
                    suggestSettingValues(session.type, key, session.option("mode"), builder);
                }
                return builder.buildFuture();
            };
    private static final SuggestionProvider<CommandSourceStack> PREFS_KEY_SUGGESTIONS =
            (context, builder) -> {
                String game = argumentOrNull(context, "game");
                GameType type = game == null ? null : GameType.byId(game.toLowerCase(Locale.ROOT));
                if (type != null) {
                    for (GameType.Setting setting : type.settings()) {
                        builder.suggest(setting.key());
                    }
                }
                return builder.buildFuture();
            };
    private static final SuggestionProvider<CommandSourceStack> PREFS_VALUE_SUGGESTIONS =
            (context, builder) -> {
                String game = argumentOrNull(context, "game");
                String key = argumentOrNull(context, "key");
                GameType type = game == null ? null : GameType.byId(game.toLowerCase(Locale.ROOT));
                if (type != null && key != null) {
                    suggestSettingValues(type, key, null, builder);
                }
                return builder.buildFuture();
            };
    private static final SuggestionProvider<CommandSourceStack> ADMIN_RADIUS_SUGGESTIONS =
            numericSuggestions("8", "16", "32", "48", "64", "96", "128");
    private static final SuggestionProvider<CommandSourceStack> ADMIN_BOUNDARY_SUGGESTIONS =
            numericSuggestions("4", "8", "12", "20", "30", "40");
    private static final SuggestionProvider<CommandSourceStack> PRESET_MIN_Y_SUGGESTIONS =
            numericSuggestions("-64", "-48", "-32", "-16", "0");
    private static final SuggestionProvider<CommandSourceStack> PRESET_MAX_Y_SUGGESTIONS =
            numericSuggestions("1", "32", "64", "96", "128");
    private static final SuggestionProvider<CommandSourceStack> PRESET_SIZE_SUGGESTIONS =
            numericSuggestions("8", "16", "32", "64", "128", "192", "256");
    private static final Map<String, Long> LAST_INVITE = new LinkedHashMap<>();
    private static final long INVITE_COOLDOWN_MS = 3000L;

    private static SuggestionProvider<CommandSourceStack> numericSuggestions(String... values) {
        List<String> candidates = List.of(values);
        return (context, builder) -> {
            CommandSupport.suggestMatching(builder, candidates);
            return builder.buildFuture();
        };
    }

    private static String argumentOrNull(CommandContext<CommandSourceStack> context, String name) {
        try {
            return StringArgumentType.getString(context, name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static void suggestSettingValues(GameType type, String key, String mode, SuggestionsBuilder builder) {
        for (GameType.Setting setting : type.visibleSettings(mode)) {
            if (!setting.key().equals(key)) {
                continue;
            }
            List<String> values = new ArrayList<>(setting.choices());
            if (setting.numeric()) {
                String min = setting.integer() ? Long.toString((long) setting.min()) : Double.toString(setting.min());
                String max = setting.integer() ? Long.toString((long) setting.max()) : Double.toString(setting.max());
                if (!values.contains(min)) {
                    values.add(min);
                }
                if (!values.contains(max)) {
                    values.add(max);
                }
            }
            CommandSupport.suggestMatching(builder, values);
            return;
        }
    }

    private FgCommand() {}

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(build("fakegame"));
            dispatcher.register(build("fg"));
        });
    }

    private static LiteralArgumentBuilder<CommandSourceStack> build(String literal) {
        return Commands.literal(literal)
                .requires(CommandSupport.requirement(source -> CommandSupport.allowed(source, CarpetPrimaryuanSettings.fakeGames)))
                .executes(FgCommand::executePanel)
                .then(Commands.literal("list").executes(FgCommand::executeList))
                .then(Commands.literal("info")
                        .then(CommandSupport.argument("game", StringArgumentType.word())
                                .suggests(CommandSupport.suggestion(GAME_SUGGESTIONS))
                                .executes(FgCommand::executeInfo)))
                .then(Commands.literal("create")
                        .then(CommandSupport.argument("game", StringArgumentType.word())
                                .suggests(CommandSupport.suggestion(GAME_SUGGESTIONS))
                                .executes(ctx -> executeCreate(ctx, null))
                                .then(CommandSupport.argument("preset", StringArgumentType.word())
                                        .suggests(CommandSupport.suggestion((ctx, builder) -> CommandSupport.suggest(
                                                FakeGameSettings.presetNames(), builder)))
                                        .executes(ctx -> executeCreate(ctx,
                                                StringArgumentType.getString(ctx, "preset"))))))
                .then(withSession(Commands.literal("join"), FgCommand::executeJoin))
                .then(withSession(Commands.literal("leave"), FgCommand::executeLeave))
                .then(withSession(Commands.literal("start"), FgCommand::executeStart))
                .then(withSession(Commands.literal("cancel"), FgCommand::executeCancel))
                .then(withSession(Commands.literal("stop"), FgCommand::executeCancel))
                .then(withSession(Commands.literal("status"), FgCommand::executeStatus))
                .then(Commands.literal("again")
                        .executes(FgCommand::executeAgain)
                        .then(CommandSupport.argument("session", StringArgumentType.word())
                                .suggests(CommandSupport.suggestion(RESULT_SESSION_SUGGESTIONS))
                                .executes(FgCommand::executeAgain)))
                .then(Commands.literal("results")
                        .then(CommandSupport.argument("session", StringArgumentType.word())
                                .suggests(CommandSupport.suggestion(RESULT_SESSION_SUGGESTIONS))
                                .executes(FgCommand::executeResults)))
                .then(Commands.literal("invite")
                        .executes(FgCommand::executeInvite)
                        .then(CommandSupport.argument("session", StringArgumentType.word())
                                .suggests(CommandSupport.suggestion(SESSION_SUGGESTIONS))
                                .executes(FgCommand::executeInvite)))
                .then(Commands.literal("set")
                        .then(CommandSupport.argument("session", StringArgumentType.word())
                                .suggests(CommandSupport.suggestion(SESSION_SUGGESTIONS))
                                .then(CommandSupport.argument("key", StringArgumentType.word())
                                        .suggests(CommandSupport.suggestion(SETTING_SUGGESTIONS))
                                        .then(CommandSupport.argument("value", StringArgumentType.word())
                                                .suggests(CommandSupport.suggestion(SESSION_VALUE_SUGGESTIONS))
                                                .executes(FgCommand::executeSet)))))
                .then(Commands.literal("savedefault")
                        .then(CommandSupport.argument("session", StringArgumentType.word())
                                .suggests(CommandSupport.suggestion(SESSION_SUGGESTIONS))
                                .executes(FgCommand::executeSaveDefault)))
                .then(Commands.literal("prefs")
                        .then(CommandSupport.argument("game", StringArgumentType.word())
                                .suggests(CommandSupport.suggestion(GAME_SUGGESTIONS))
                                .then(CommandSupport.argument("key", StringArgumentType.word())
                                        .suggests(CommandSupport.suggestion(PREFS_KEY_SUGGESTIONS))
                                        .then(CommandSupport.argument("value", StringArgumentType.word())
                                                .suggests(CommandSupport.suggestion(PREFS_VALUE_SUGGESTIONS))
                                                .executes(FgCommand::executePrefs)))))
                .then(Commands.literal("word")
                        .then(CommandSupport.argument("session", StringArgumentType.word())
                                .suggests(CommandSupport.suggestion(SESSION_SUGGESTIONS))
                                .executes(FgCommand::executeWord)))
                .then(Commands.literal("guess")
                        .then(CommandSupport.argument("word", StringArgumentType.greedyString())
                                .executes(FgCommand::executeGuess)))
                .then(Commands.literal("goal").executes(FgCommand::executeGoal))
                .then(Commands.literal("top")
                        .executes(FgCommand::executeTopAll)
                        .then(CommandSupport.argument("game", StringArgumentType.word())
                                .suggests(CommandSupport.suggestion(GAME_SUGGESTIONS))
                                .executes(FgCommand::executeTop)))
                .then(Commands.literal("me")
                        .executes(FgCommand::executeMeAll)
                        .then(CommandSupport.argument("game", StringArgumentType.word())
                                .suggests(CommandSupport.suggestion(GAME_SUGGESTIONS))
                                .executes(FgCommand::executeMe)))
                .then(Commands.literal("admin")
                        .requires(CommandSupport.requirement(FgCommand::hasLevel2))
                        .executes(FgCommand::executeAdmin)
                        .then(Commands.literal("tempRules")
                                .then(Commands.literal("on").executes(ctx -> setTempRules(ctx, true)))
                                .then(Commands.literal("off").executes(ctx -> setTempRules(ctx, false))))
                        .then(Commands.literal("radius")
                                .then(CommandSupport.argument("value", IntegerArgumentType.integer(8, 128))
                                        .suggests(CommandSupport.suggestion(ADMIN_RADIUS_SUGGESTIONS))
                                        .executes(FgCommand::executeAdminRadius)))
                        .then(Commands.literal("boundary")
                                .then(CommandSupport.argument("ticks", IntegerArgumentType.integer(4, 40))
                                        .suggests(CommandSupport.suggestion(ADMIN_BOUNDARY_SUGGESTIONS))
                                        .executes(FgCommand::executeAdminBoundary)))
                        .then(Commands.literal("access")
                                .then(CommandSupport.argument("action", StringArgumentType.word())
                                        .suggests(CommandSupport.suggestion((ctx, b) -> CommandSupport.suggest(
                                                List.of("create", "adjust", "start"), b)))
                                        .then(CommandSupport.argument("value", StringArgumentType.word())
                                                .suggests(CommandSupport.suggestion((ctx, b) -> CommandSupport.suggest(
                                                        List.of("all", "members", "host", "admin"), b)))
                                                .executes(FgCommand::executeAdminAccess))))
                        .then(Commands.literal("takeover")
                                .then(CommandSupport.argument("action", StringArgumentType.word())
                                        .suggests(CommandSupport.suggestion((ctx, b) -> CommandSupport.suggest(
                                                List.of("create", "adjust", "start"), b)))
                                        .then(CommandSupport.argument("value", StringArgumentType.word())
                                                .suggests(CommandSupport.suggestion((ctx, b) -> CommandSupport.suggest(
                                                        List.of("on", "off"), b)))
                                                .executes(FgCommand::executeAdminTakeover))))
                        .then(adminPresetNode()));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> adminPresetNode() {
        return Commands.literal("preset")
                .then(CommandSupport.argument("name", StringArgumentType.word())
                        .then(CommandSupport.argument("radius", IntegerArgumentType.integer(8, 128))
                                .suggests(CommandSupport.suggestion(ADMIN_RADIUS_SUGGESTIONS))
                                .then(CommandSupport.argument("minY", IntegerArgumentType.integer(-64, 0))
                                        .suggests(CommandSupport.suggestion(PRESET_MIN_Y_SUGGESTIONS))
                                        .then(CommandSupport.argument("maxY", IntegerArgumentType.integer(1, 128))
                                                .suggests(CommandSupport.suggestion(PRESET_MAX_Y_SUGGESTIONS))
                                                .executes(FgCommand::executeAdminPreset)
                                                .then(Commands.literal("rect")
                                                        .then(CommandSupport.argument("width",
                                                                        IntegerArgumentType.integer(2, 256))
                                                                .suggests(CommandSupport.suggestion(PRESET_SIZE_SUGGESTIONS))
                                                                .then(CommandSupport.argument("length",
                                                                                IntegerArgumentType.integer(2, 256))
                                                                        .suggests(CommandSupport.suggestion(PRESET_SIZE_SUGGESTIONS))
                                                                        .executes(FgCommand::executeAdminPresetRect))))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> withSession(
            LiteralArgumentBuilder<CommandSourceStack> builder,
            com.mojang.brigadier.Command<CommandSourceStack> command) {
        return builder.executes(command)
                .then(CommandSupport.argument("session", StringArgumentType.word())
                        .suggests(CommandSupport.suggestion(SESSION_SUGGESTIONS))
                        .executes(command));
    }

    // ==================== 面板 ====================

    private static int executePanel(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        source.sendSystemMessage(FakeGameUi.separator());
        source.sendSystemMessage(FakeGameUi.line(
                ServerI18n.tr("carpetprimaryuan.fakegames.panel.title").copy().withStyle(ChatFormatting.GOLD),
                PryCommand.backButton(source)));
        source.sendSystemMessage(FakeGameUi.line(
                FakeGameUi.button(tr("panel.games"), "/fakegame list", tr("panel.games_hover")),
                Component.literal("  "),
                FakeGameUi.button(tr("panel.current"), "/fakegame status", tr("panel.current_hover")),
                Component.literal("  "),
                FakeGameUi.button(tr("panel.top"), "/fakegame top", tr("panel.top_hover"))));
        source.sendSystemMessage(FakeGameUi.line(
                FakeGameUi.button(tr("panel.me"), "/fakegame me", tr("panel.me_hover")),
                Component.literal("  "),
                FakeGameUi.button(tr("panel.help"), "/fakegame list", tr("panel.help_hover"))));
        if (hasLevel2(source)) {
            source.sendSystemMessage(FakeGameUi.line(
                    FakeGameUi.button(tr("panel.admin"), "/fakegame admin", tr("panel.admin_hover"),
                            ChatFormatting.GOLD)));
        }
        source.sendSystemMessage(FakeGameUi.separator());
        return 1;
    }

    /** 游戏按钮连续排列，由原版客户端按宽度自动折行。 */
    private static int executeList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        source.sendSystemMessage(Component.literal("§6§l" + tr("list.title")));
        MutableComponent line = Component.literal("");
        for (GameType type : GameType.values()) {
            String unavailable = type.unavailableKey();
            String hover = ServerI18n.tr(type.descKey()).getString()
                    + "\n§7" + tr("info.players") + " " + type.minPlayers + "-" + type.maxPlayers
                    + "\n§7" + tr("info.win") + " " + ServerI18n.tr(type.winKey()).getString();
            if (unavailable != null) {
                hover += "\n§c" + ServerI18n.tr(unavailable).getString();
            }
            line.append(FakeGameUi.button(ServerI18n.tr(type.nameKey()).getString(),
                    "/fakegame info " + type.id, hover,
                    unavailable == null ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY));
        }
        source.sendSystemMessage(line);
        return GameType.values().length;
    }

    /** 参数页：只显示当前模式适用的设置，值本地化，点击循环切换并记忆个人默认。 */
    private static int executeInfo(CommandContext<CommandSourceStack> context) {
        GameType type = GameType.byId(StringArgumentType.getString(context, "game").toLowerCase(Locale.ROOT));
        CommandSourceStack source = context.getSource();
        if (type == null) {
            source.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.unknown_game",
                    StringArgumentType.getString(context, "game")));
            return 0;
        }
        source.sendSystemMessage(FakeGameUi.separator());
        source.sendSystemMessage(Component.literal("§6§l" + ServerI18n.tr(type.nameKey()).getString()));
        source.sendSystemMessage(Component.literal("§7" + ServerI18n.tr(type.descKey()).getString()));
        source.sendSystemMessage(Component.literal("§7" + tr("info.players") + " §f"
                + type.minPlayers + "-" + type.maxPlayers));
        source.sendSystemMessage(Component.literal("§7" + tr("info.win") + " §f"
                + ServerI18n.tr(type.winKey()).getString()));
        if (type.unavailableKey() != null) {
            source.sendSystemMessage(Component.literal("§c" + tr("info.unavailable") + "："
                    + ServerI18n.tr(type.unavailableKey()).getString()));
        }
        Map<String, String> personal = source.getEntity() instanceof ServerPlayer player
                ? FakeGamePreferences.load(player.getUUID(), type) : Map.of();
        String mode = personal.getOrDefault("mode", defaultFor(type, "mode"));
        source.sendSystemMessage(Component.literal("§7" + tr("info.settings") + "："));
        for (GameType.Setting setting : type.visibleSettings(mode)) {
            String value = personal.getOrDefault(setting.key(), setting.def());
            MutableComponent line = Component.literal("  §8- §f"
                    + ServerI18n.tr(setting.labelKey()).getString()
                    + " §7= §e" + settingValueLabel(setting, value) + " ");
            String next = nextChoice(setting, value);
            line.append(FakeGameUi.button(tr("info.change"),
                    "/fakegame prefs " + type.id + " " + setting.key() + " " + next,
                    tr("info.change_hover"), ChatFormatting.AQUA));
            if (setting.numeric()) {
                line.append(Component.literal(" "));
                line.append(FakeGameUi.suggest(tr("info.custom"),
                        "/fakegame prefs " + type.id + " " + setting.key() + " ",
                        tr("info.custom_hover"), ChatFormatting.YELLOW));
            }
            source.sendSystemMessage(line);
        }
        if (type.unavailableKey() == null) {
            source.sendSystemMessage(FakeGameUi.line(
                    FakeGameUi.button(tr("info.create"), "/fakegame create " + type.id,
                            tr("info.create_hover")),
                    Component.literal("  "),
                    FakeGameUi.suggest(tr("info.create_preset"), "/fakegame create " + type.id + " ",
                            tr("info.create_preset_hover"), ChatFormatting.AQUA)));
        }
        return 1;
    }

    private static String defaultFor(GameType type, String key) {
        for (GameType.Setting setting : type.settings()) {
            if (setting.key().equals(key)) {
                return setting.def();
            }
        }
        return "";
    }

    private static int executeCreate(CommandContext<CommandSourceStack> context, String preset) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        GameType type = GameType.byId(StringArgumentType.getString(context, "game").toLowerCase(Locale.ROOT));
        if (type == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.unknown_game",
                    StringArgumentType.getString(context, "game")));
            return 0;
        }
        if (type.unavailableKey() != null) {
            player.sendSystemMessage(ServerI18n.tr(type.unavailableKey()));
            return 0;
        }
        if (!FakeGamePermissions.allowed(FakeGamePermissions.Action.CREATE, player, null,
                hasLevel2(context.getSource()))) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.permission.denied",
                    tr("permission.create")));
            return 0;
        }
        if (preset != null && FakeGameSettings.namedPreset(preset) == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.unknown_preset",
                    preset, String.join(", ", FakeGameSettings.presetNames())));
            return 0;
        }
        GameSession existing = FakeGameManager.get().current();
        if (existing != null && existing.phase != SessionPhase.FINISHED) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.already_running",
                    ServerI18n.tr(existing.type.nameKey()).getString()));
            return 0;
        }
        Map<String, String> initial = new LinkedHashMap<>(
                FakeGamePreferences.load(player.getUUID(), type));
        GameSession session = FakeGameManager.get().start(player, type, preset, initial);
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.start_denied"));
            return 0;
        }
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.started_self",
                ServerI18n.tr(type.nameKey()).getString(), session.id));
        inviteNearby(session, player);
        sendPrepare(session, player, context.getSource());
        return 1;
    }

    private static void inviteNearby(GameSession session, ServerPlayer host) {
        for (ServerPlayer target : host.level().getServer().getPlayerList().getPlayers()) {
            if (target.getUUID().equals(host.getUUID()) || target.level() != session.level) {
                continue;
            }
            if (session.area.finite()
                    && target.distanceToSqr(host) > (double) session.radius * session.radius) {
                continue;
            }
            target.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.invite_message",
                    host.getName().getString(),
                    ServerI18n.tr(session.type.nameKey()).getString(),
                    ServerI18n.tr(session.type.descKey()).getString())
                    .copy().append(Component.literal(" "))
                    .append(FakeGameUi.button(tr("join"), "/fakegame join " + session.id, tr("join_hover"))));
        }
    }

    // ==================== 加入 / 开始 / 退出 ====================

    private static int executeJoin(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        GameSession session = currentSession(context, "session");
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.stale_session"));
            return 0;
        }
        GameMember member = session.member(player.getUUID());
        if (member != null && member.state != MemberState.LEFT) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.already_in_game"));
            return 0;
        }
        String rejection = session.joinRejection(player);
        if (rejection != null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames." + rejection));
            return 0;
        }
        if (!FakeGameManager.get().join(session.id, player)) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.already_in_game"));
            return 0;
        }
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.joined",
                ServerI18n.tr(session.type.nameKey()).getString()));
        sendPrepare(session, player, context.getSource());
        return 1;
    }

    private static int executeStart(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        GameSession session = currentSession(context, "session");
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.stale_session"));
            return 0;
        }
        if (!FakeGamePermissions.allowed(FakeGamePermissions.Action.START, player, session,
                hasLevel2(context.getSource()))) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.permission.denied",
                    tr("permission.start")));
            return 0;
        }
        String error = FakeGameManager.get().begin(session.id, player, true);
        if (error != null) {
            if ("not_ready".equals(error) && session.lastStartIssue != null) {
                player.sendSystemMessage(session.lastStartIssue);
            } else {
                player.sendSystemMessage(errorMessage(error));
            }
            return 0;
        }
        return 1;
    }

    private static int executeCancel(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        GameSession session = currentSession(context, "session");
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.stale_session"));
            return 0;
        }
        if (!FakeGamePermissions.allowed(FakeGamePermissions.Action.ADJUST, player, session,
                hasLevel2(context.getSource()))) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.permission.denied",
                    tr("permission.cancel")));
            return 0;
        }
        if (!FakeGameManager.get().cancel(session.id, player, true, "cancel_stop")) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.stop_denied"));
            return 0;
        }
        return 1;
    }

    private static int executeLeave(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        GameSession session = currentSession(context, "session");
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.stale_session"));
            return 0;
        }
        GameMember member = session.member(player.getUUID());
        if (member == null || member.state == MemberState.LEFT) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.not_member"));
            return 0;
        }
        FakeGameManager.get().leave(session.id, player);
        return 1;
    }

    private static int executeInvite(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        GameSession session = currentSession(context, "session");
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.stale_session"));
            return 0;
        }
        if (session.phase != SessionPhase.WAITING) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.join_too_late"));
            return 0;
        }
        GameMember member = session.member(player.getUUID());
        boolean admin = hasLevel2(context.getSource());
        if (!admin && (member == null || member.state != MemberState.ACTIVE)) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.invite_denied"));
            return 0;
        }
        String key = session.id + "|" + player.getUUID();
        long now = System.currentTimeMillis();
        Long last = LAST_INVITE.get(key);
        if (last != null && now - last < INVITE_COOLDOWN_MS) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.invite_cooldown"));
            return 0;
        }
        if (LAST_INVITE.size() > 256) {
            LAST_INVITE.clear();
        }
        LAST_INVITE.put(key, now);
        inviteNearby(session, player);
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.invite_sent"));
        return 1;
    }

    private static int executeStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        GameSession session = currentSession(context, "session");
        if (session == null) {
            source.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.no_game"));
            return 0;
        }
        sendStatus(session, source);
        return 1;
    }

    private static int executeAgain(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        FakeGameManager manager = FakeGameManager.get();
        String sessionId = argumentOrNull(context, "session");
        if (sessionId == null) {
            sessionId = manager.finishedSessionId();
        }
        String result = manager.again(sessionId, player, hasLevel2(context.getSource()));
        switch (result) {
            case "created", "joined" -> {
                GameSession session = manager.current();
                Component message = "created".equals(result)
                        ? ServerI18n.tr("carpetprimaryuan.fakegames.again_created", session.id)
                        : ServerI18n.tr("carpetprimaryuan.fakegames.joined", ServerI18n.tr(session.type.nameKey()).getString());
                player.sendSystemMessage(message);
                sendPrepare(session, player, context.getSource());
                return 1;
            }
            case "stale_session" -> player.sendSystemMessage(
                    ServerI18n.tr("carpetprimaryuan.fakegames.stale_session"));
            case "create_denied" -> player.sendSystemMessage(
                    ServerI18n.tr("carpetprimaryuan.fakegames.permission.denied", tr("permission.create")));
            default -> player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.again_denied"));
        }
        return 0;
    }

    /** 成绩面板：读取最近一局的冻结快照，退出后仍可查看。 */
    private static int executeResults(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String sessionId = StringArgumentType.getString(context, "session");
        FakeGameManager.Resume resume = FakeGameManager.get().resume(sessionId);
        if (resume == null) {
            source.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.stale_session"));
            return 0;
        }
        source.sendSystemMessage(FakeGameUi.separator());
        source.sendSystemMessage(Component.literal("§6§l"
                + ServerI18n.tr(resume.type().nameKey()).getString() + " §8#" + resume.sessionId()));
        if (resume.cancelled()) {
            source.sendSystemMessage(ServerI18n.tr(
                    "carpetprimaryuan.fakegames.results.cancelled"));
        } else if (resume.draw()) {
            source.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.results.draw"));
        } else {
            List<String> names = new ArrayList<>();
            for (var id : resume.winners()) {
                names.add(ServerI18n.tr("carpetprimaryuan.fakegames.results.winner",
                        shortName(resume, id)).getString());
            }
            source.sendSystemMessage(Component.literal("§e" + String.join(" §7/ §e", names)));
        }
        List<Map.Entry<java.util.UUID, Integer>> scores = new ArrayList<>(resume.scores().entrySet());
        scores.sort(Map.Entry.<java.util.UUID, Integer>comparingByValue().reversed());
        for (Map.Entry<java.util.UUID, Integer> entry : scores) {
            boolean winner = resume.winners().contains(entry.getKey());
            source.sendSystemMessage(Component.literal((winner ? "§a★ " : "§8- ")
                    + shortName(resume, entry.getKey()) + " §7: §e" + entry.getValue()));
        }
        source.sendSystemMessage(FakeGameUi.separator());
        return 1;
    }

    private static String shortName(FakeGameManager.Resume resume, java.util.UUID id) {
        return resume.names().getOrDefault(id, id.toString().substring(0, 8));
    }

    private static void sendStatus(GameSession session, CommandSourceStack source) {
        source.sendSystemMessage(FakeGameUi.separator());
        source.sendSystemMessage(Component.literal("§6§l" + ServerI18n.tr(session.type.nameKey()).getString()
                + " §8#" + session.id));
        source.sendSystemMessage(Component.literal("§7" + tr("status.phase") + " §f"
                + ServerI18n.tr("carpetprimaryuan.fakegames.phase."
                + session.phase.name().toLowerCase(Locale.ROOT)).getString()
                + " §7| " + tr("status.alive") + " §f" + session.activeCount()));
        source.sendSystemMessage(Component.literal("§7" + tr("status.region") + " ")
                .append(session.regionText()));
        for (GameMember member : session.allMembers()) {
            MutableComponent line = Component.literal("§8- ")
                    .append(Component.literal(session.nameOf(member.id))
                            .withStyle(member.state == MemberState.ACTIVE
                                    ? ChatFormatting.GREEN : ChatFormatting.GRAY));
            if (member.state == MemberState.ELIMINATED && member.eliminationReason != null) {
                line.append(Component.literal(" §8(").append(member.eliminationReason)
                        .append(Component.literal("§8)")));
            }
            if (member.score != 0) {
                line.append(Component.literal(" §e" + member.score));
            }
            source.sendSystemMessage(line);
        }
        if (session.phase == SessionPhase.WAITING || session.phase == SessionPhase.COUNTDOWN) {
            sendChecks(session, source::sendSystemMessage);
            sendSettings(session, source::sendSystemMessage);
        }
        if (session.phase == SessionPhase.WAITING) {
            source.sendSystemMessage(FakeGameUi.line(
                    FakeGameUi.button(tr("prepare.start"), "/fakegame start " + session.id,
                            tr("prepare.start_hover")),
                    Component.literal("  "),
                    FakeGameUi.button(tr("prepare.leave"), "/fakegame leave " + session.id,
                            tr("prepare.leave_hover"), ChatFormatting.YELLOW),
                    Component.literal("  "),
                    FakeGameUi.button(tr("prepare.cancel"), "/fakegame cancel " + session.id,
                            tr("prepare.cancel_hover"), ChatFormatting.RED)));
        } else if (session.phase == SessionPhase.RUNNING) {
            source.sendSystemMessage(FakeGameUi.line(
                    FakeGameUi.button(tr("prepare.leave"), "/fakegame leave " + session.id,
                            tr("prepare.leave_hover"), ChatFormatting.YELLOW),
                    Component.literal("  "),
                    FakeGameUi.button(tr("prepare.cancel"), "/fakegame cancel " + session.id,
                            tr("prepare.cancel_hover"), ChatFormatting.RED)));
        }
    }

    private static void sendPrepare(GameSession session, ServerPlayer player, CommandSourceStack source) {
        player.sendSystemMessage(FakeGameUi.separator());
        player.sendSystemMessage(Component.literal("§6§l" + tr("prepare.title") + " §8#" + session.id));
        player.sendSystemMessage(Component.literal("§7" + tr("prepare.game") + " §e"
                + ServerI18n.tr(session.type.nameKey()).getString()
                + " §7| " + tr("prepare.phase") + " §f"
                + ServerI18n.tr("carpetprimaryuan.fakegames.phase."
                + session.phase.name().toLowerCase(Locale.ROOT)).getString()));
        player.sendSystemMessage(Component.literal("§7")
                .append(ServerI18n.tr(session.type.descKey())));
        player.sendSystemMessage(Component.literal("§7" + tr("prepare.region") + " ")
                .append(session.regionText()));
        player.sendSystemMessage(Component.literal("§7" + tr("prepare.members") + "："));
        for (GameMember member : session.allMembers()) {
            player.sendSystemMessage(Component.literal("  §8- ")
                    .append(Component.literal(session.nameOf(member.id))
                            .withStyle(member.state == MemberState.ACTIVE
                                    ? ChatFormatting.GREEN : ChatFormatting.GRAY))
                    .append(Component.literal(member.id.equals(session.host)
                            ? " §6[" + tr("prepare.host") + "]" : "")));
        }
        sendChecks(session, player::sendSystemMessage);
        sendSettings(session, player::sendSystemMessage);
        player.sendSystemMessage(FakeGameUi.line(
                FakeGameUi.button(tr("prepare.start"), "/fakegame start " + session.id,
                        tr("prepare.start_hover")),
                Component.literal("  "),
                FakeGameUi.button(tr("prepare.invite"), "/fakegame invite " + session.id,
                        tr("prepare.invite_hover"), ChatFormatting.AQUA),
                Component.literal("  "),
                FakeGameUi.button(tr("prepare.savedefault"), "/fakegame savedefault " + session.id,
                        tr("prepare.savedefault_hover"), ChatFormatting.LIGHT_PURPLE),
                Component.literal("  "),
                FakeGameUi.button(tr("prepare.leave"), "/fakegame leave " + session.id,
                        tr("prepare.leave_hover"), ChatFormatting.YELLOW),
                Component.literal("  "),
                FakeGameUi.button(tr("prepare.cancel"), "/fakegame cancel " + session.id,
                        tr("prepare.cancel_hover"), ChatFormatting.RED)));
    }

    private static void sendChecks(GameSession session, java.util.function.Consumer<Component> sink) {
        sink.accept(Component.literal("§7" + tr("prepare.checks") + "："));
        for (GameSession.CheckItem check : session.checklist()) {
            sink.accept(Component.literal((check.ok() ? "  §a✓ " : "  §c✗ ")
                    + tr("check." + check.key())
                    + (check.detail().isEmpty() ? "" : " §8(" + check.detail() + ")")));
        }
    }

    private static void sendSettings(GameSession session, java.util.function.Consumer<Component> sink) {
        List<GameType.Setting> settings = session.type.visibleSettings(session.option("mode"));
        if (settings.isEmpty()) {
            return;
        }
        sink.accept(Component.literal("§7" + tr("prepare.settings") + "："));
        for (GameType.Setting setting : settings) {
            String value = session.options.get(setting.key());
            MutableComponent line = Component.literal("  §8- §f"
                    + ServerI18n.tr(setting.labelKey()).getString()
                    + " §7= §e" + settingValueLabel(setting, value) + " ");
            String next = nextChoice(setting, value);
            line.append(FakeGameUi.suggest(tr("prepare.change"),
                    "/fakegame set " + session.id + " " + setting.key() + " " + next,
                    tr("prepare.change_hover") + " " + setting.choices(), ChatFormatting.AQUA));
            if (setting.numeric()) {
                line.append(Component.literal(" "));
                line.append(FakeGameUi.suggest(tr("prepare.custom"),
                        "/fakegame set " + session.id + " " + setting.key() + " ",
                        tr("prepare.custom_hover"), ChatFormatting.YELLOW));
            }
            sink.accept(line);
        }
    }

    private static String nextChoice(GameType.Setting setting, String current) {
        if (setting.choices().isEmpty()) {
            return current;
        }
        int index = setting.choices().indexOf(current);
        return setting.choices().get((index + 1) % setting.choices().size());
    }

    private static String settingValueLabel(GameType.Setting setting, String value) {
        String key = "carpetprimaryuan.fakegames.setting." + setting.key() + "." + value;
        String translated = ServerI18n.tr(key).getString();
        return translated.equals(key) ? value : translated;
    }

    // ==================== 设置 / 个人配置 ====================

    private static int executeSet(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        String sessionId = StringArgumentType.getString(context, "session");
        GameSession session = FakeGameManager.get().byId(sessionId);
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.stale_session"));
            return 0;
        }
        if (!FakeGamePermissions.allowed(FakeGamePermissions.Action.ADJUST, player, session,
                hasLevel2(context.getSource()))) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.permission.denied",
                    tr("permission.adjust")));
            return 0;
        }
        String key = StringArgumentType.getString(context, "key");
        String value = StringArgumentType.getString(context, "value");
        if (!FakeGameManager.get().setOption(sessionId, player, true, key, value)) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.setting_rejected"));
            return 0;
        }
        // 修改本局快照的同时记忆个人默认；不影响其他玩家
        FakeGamePreferences.remember(player.getUUID(), session.type, key, value);
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.setting_changed",
                ServerI18n.tr("carpetprimaryuan.fakegames.setting." + key).getString(),
                settingValueLabel(settingOf(session.type, key), value)));
        return 1;
    }

    private static GameType.Setting settingOf(GameType type, String key) {
        for (GameType.Setting setting : type.settings()) {
            if (setting.key().equals(key)) {
                return setting;
            }
        }
        return new GameType.Setting(key, "", List.of());
    }

    private static int executePrefs(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        GameType type = GameType.byId(StringArgumentType.getString(context, "game").toLowerCase(Locale.ROOT));
        if (type == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.unknown_game",
                    StringArgumentType.getString(context, "game")));
            return 0;
        }
        String key = StringArgumentType.getString(context, "key");
        String value = StringArgumentType.getString(context, "value");
        if (!FakeGamePreferences.remember(player.getUUID(), type, key, value)) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.setting_rejected"));
            return 0;
        }
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.prefs_saved",
                ServerI18n.tr(type.nameKey()).getString(),
                ServerI18n.tr("carpetprimaryuan.fakegames.setting." + key).getString(),
                settingValueLabel(settingOf(type, key), value)));
        return 1;
    }

    private static int executeSaveDefault(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        GameSession session = currentSession(context, "session");
        if (session == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.stale_session"));
            return 0;
        }
        for (GameType.Setting setting : session.type.settings()) {
            String value = session.options.get(setting.key());
            if (value != null) {
                FakeGamePreferences.remember(player.getUUID(), session.type, setting.key(), value);
            }
        }
        player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.prefs_saved_all",
                ServerI18n.tr(session.type.nameKey()).getString()));
        return 1;
    }

    // ==================== 猜词 / 终点 ====================

    private static int executeGuess(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        String word = StringArgumentType.getString(context, "word").trim();
        if (word.isEmpty()) {
            return 0;
        }
        if (!FakeGameManager.get().submitGuess(player, word)) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.guess_rejected"));
        }
        return 1;
    }

    private static int executeWord(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        GameSession session = currentSession(context, "session");
        if (session == null || !session.showWord(player)) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.word_unavailable"));
            return 0;
        }
        return 1;
    }

    private static int executeGoal(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        GameSession session = FakeGameManager.get().current();
        if (session == null || session.phase != SessionPhase.WAITING
                || session.type != GameType.RED_LIGHT_GREEN_LIGHT) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.goal_unavailable"));
            return 0;
        }
        if (!canConfigureGoal(session.isHost(player.getUUID()),
                hasLevel2(context.getSource()), session.inRegion(player))) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.goal_denied"));
            return 0;
        }
        session.goalPos = player.blockPosition();
        session.setOption("goal", "manual");
        session.broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.goal_set",
                player.getName().getString(),
                session.goalPos.getX(), session.goalPos.getY(), session.goalPos.getZ()));
        return 1;
    }

    /** 终点配置权：发起者或管理员，且必须在会话维度与区域内。 */
    static boolean canConfigureGoal(boolean host, boolean admin, boolean inRegion) {
        return (host || admin) && inRegion;
    }

    // ==================== 排行榜 / 我的战绩 ====================

    private static int executeTopAll(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        boolean any = false;
        for (GameType type : GameType.values()) {
            for (String key : keysOf(type)) {
                if (FakeGameResults.hasBoard(key)) {
                    sendTop(source, key, 3);
                    any = true;
                }
            }
        }
        if (!any) {
            source.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.top_empty"));
        }
        return 1;
    }

    private static int executeTop(CommandContext<CommandSourceStack> context) {
        GameType type = GameType.byId(StringArgumentType.getString(context, "game").toLowerCase(Locale.ROOT));
        if (type == null) {
            context.getSource().sendSystemMessage(ServerI18n.tr(
                    "carpetprimaryuan.fakegames.unknown_game",
                    StringArgumentType.getString(context, "game")));
            return 0;
        }
        boolean any = false;
        for (String key : keysOf(type)) {
            if (FakeGameResults.hasBoard(key)) {
                sendTop(context.getSource(), key, 10);
                any = true;
            }
        }
        if (!any) {
            context.getSource().sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.top_empty"));
        }
        return 1;
    }

    private static List<String> keysOf(GameType type) {
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (String key : FakeGameResults.keys()) {
            if (key.equals(type.id) || key.startsWith(type.id + "|")) {
                keys.add(key);
            }
        }
        if (keys.isEmpty()) {
            keys.add(type.id);
        }
        return keys;
    }

    private static void sendTop(CommandSourceStack source, String key, int limit) {
        source.sendSystemMessage(Component.literal("§6§l" + tr("top.title") + " §8" + key));
        List<FakeGameResults.TopEntry> entries = FakeGameResults.top(key, limit);
        if (entries.isEmpty()) {
            source.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.top_empty"));
            return;
        }
        int rank = 1;
        for (FakeGameResults.TopEntry entry : entries) {
            source.sendSystemMessage(Component.literal("§e" + rank++ + ". §f" + entry.name()
                    + " §7- " + tr("top.wins") + " §a" + entry.wins()
                    + " §7/ " + tr("top.plays") + " §f" + entry.plays()
                    + " §7/ " + tr("top.best") + " §e" + entry.best()
                    + (entry.bestTimeTicks() > 0
                    ? " §7/ " + tr("top.time") + " §b" + String.format("%.1f",
                    entry.bestTimeTicks() / 20.0) + "s" : "")));
        }
    }

    private static int executeMeAll(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        boolean any = false;
        for (GameType type : GameType.values()) {
            for (String key : keysOf(type)) {
                FakeGameResults.TopEntry entry = FakeGameResults.personal(player.getUUID(), key);
                if (entry != null) {
                    sendPersonal(player, key, entry);
                    any = true;
                }
            }
        }
        if (!any) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.me_empty"));
        }
        return 1;
    }

    private static int executeMe(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) {
            return 0;
        }
        GameType type = GameType.byId(StringArgumentType.getString(context, "game").toLowerCase(Locale.ROOT));
        if (type == null) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.unknown_game",
                    StringArgumentType.getString(context, "game")));
            return 0;
        }
        boolean any = false;
        for (String key : keysOf(type)) {
            FakeGameResults.TopEntry entry = FakeGameResults.personal(player.getUUID(), key);
            if (entry != null) {
                sendPersonal(player, key, entry);
                any = true;
            }
        }
        if (!any) {
            player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.me_empty"));
        }
        return 1;
    }

    private static void sendPersonal(ServerPlayer player, String key, FakeGameResults.TopEntry entry) {
        player.sendSystemMessage(Component.literal("§e" + key + " §7- "
                + tr("me.wins") + " §a" + entry.wins()
                + " §7/ " + tr("me.plays") + " §f" + entry.plays()
                + " §7/ " + tr("me.draws") + " §b" + entry.draws()
                + " §7/ " + tr("me.abandons") + " §c" + entry.abandons()
                + " §7/ " + tr("me.best") + " §e" + entry.best()));
    }

    // ==================== 管理 ====================

    private static int executeAdmin(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        source.sendSystemMessage(FakeGameUi.separator());
        source.sendSystemMessage(Component.literal("§6§l" + tr("admin.title")));
        source.sendSystemMessage(Component.literal("§7" + tr("admin.tempRules") + "："
                + (FakeGameSettings.temporaryRulesAllowed() ? "§aON" : "§cOFF")));
        source.sendSystemMessage(Component.literal("§7" + tr("admin.maxRadius") + "：§f"
                + FakeGameSettings.maxRadius()));
        source.sendSystemMessage(Component.literal("§7" + tr("admin.boundary") + "：§f"
                + FakeGameSettings.boundaryIntervalTicks() + " tick"));
        source.sendSystemMessage(Component.literal("§7" + tr("admin.access") + "：§f"
                + accessLabel(FakeGamePermissions.Action.CREATE) + " §7/ §f"
                + accessLabel(FakeGamePermissions.Action.ADJUST) + " §7/ §f"
                + accessLabel(FakeGamePermissions.Action.START)));
        source.sendSystemMessage(Component.literal("§7" + tr("admin.takeover") + "：§f"
                + takeoverLabel(FakeGamePermissions.Action.CREATE) + " §7/ §f"
                + takeoverLabel(FakeGamePermissions.Action.ADJUST) + " §7/ §f"
                + takeoverLabel(FakeGamePermissions.Action.START)));
        source.sendSystemMessage(FakeGameUi.line(
                FakeGameUi.button(tr("admin.tempOn"), "/fakegame admin tempRules on",
                        tr("admin.tempOn_hover")),
                Component.literal("  "),
                FakeGameUi.button(tr("admin.tempOff"), "/fakegame admin tempRules off",
                        tr("admin.tempOff_hover"), ChatFormatting.RED)));
        source.sendSystemMessage(FakeGameUi.suggest(tr("admin.setRadius"), "/fakegame admin radius ",
                tr("admin.setRadius_hover"), ChatFormatting.AQUA));
        source.sendSystemMessage(FakeGameUi.suggest(tr("admin.setBoundary"), "/fakegame admin boundary ",
                tr("admin.setBoundary_hover"), ChatFormatting.AQUA));
        for (FakeGamePermissions.Action action : FakeGamePermissions.Action.values()) {
            source.sendSystemMessage(FakeGameUi.suggest(
                    tr("admin.setAccess") + " " + action.name().toLowerCase(Locale.ROOT),
                    "/fakegame admin access " + action.name().toLowerCase(Locale.ROOT) + " ",
                    tr("admin.setAccess_hover"), ChatFormatting.AQUA));
        }
        return 1;
    }

    private static String accessLabel(FakeGamePermissions.Action action) {
        return tr("access." + FakeGamePermissions.access(action).name().toLowerCase(Locale.ROOT));
    }

    private static String takeoverLabel(FakeGamePermissions.Action action) {
        return tr(FakeGamePermissions.takeover(action)
                ? "takeover.on" : "takeover.off");
    }

    private static int setTempRules(CommandContext<CommandSourceStack> context, boolean allowed) {
        boolean saved = FakeGameSettings.setTemporaryRules(allowed);
        context.getSource().sendSystemMessage(ServerI18n.tr(
                allowed ? "carpetprimaryuan.fakegames.admin.temp_on"
                        : "carpetprimaryuan.fakegames.admin.temp_off"));
        if (!saved) {
            context.getSource().sendSystemMessage(
                    ServerI18n.tr("carpetprimaryuan.fakegames.admin.save_failed"));
        }
        return 1;
    }

    private static int executeAdminRadius(CommandContext<CommandSourceStack> context) {
        int value = IntegerArgumentType.getInteger(context, "value");
        if (!FakeGameSettings.setMaxRadius(value)) {
            context.getSource().sendSystemMessage(ServerI18n.tr(
                    "carpetprimaryuan.fakegames.admin.invalid"));
            return 0;
        }
        context.getSource().sendSystemMessage(ServerI18n.tr(
                "carpetprimaryuan.fakegames.admin.radius_set", value));
        return 1;
    }

    private static int executeAdminBoundary(CommandContext<CommandSourceStack> context) {
        int value = IntegerArgumentType.getInteger(context, "ticks");
        if (!FakeGameSettings.setBoundaryInterval(value)) {
            context.getSource().sendSystemMessage(ServerI18n.tr(
                    "carpetprimaryuan.fakegames.admin.invalid"));
            return 0;
        }
        context.getSource().sendSystemMessage(ServerI18n.tr(
                "carpetprimaryuan.fakegames.admin.boundary_set", value));
        return 1;
    }

    private static int executeAdminPreset(CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "name");
        int radius = IntegerArgumentType.getInteger(context, "radius");
        int minY = IntegerArgumentType.getInteger(context, "minY");
        int maxY = IntegerArgumentType.getInteger(context, "maxY");
        if (!FakeGameSettings.addPreset(name, radius, minY, maxY)) {
            context.getSource().sendSystemMessage(ServerI18n.tr(
                    "carpetprimaryuan.fakegames.admin.invalid"));
            return 0;
        }
        context.getSource().sendSystemMessage(ServerI18n.tr(
                "carpetprimaryuan.fakegames.admin.preset_set", name, radius));
        return 1;
    }

    private static int executeAdminPresetRect(CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "name");
        int radius = IntegerArgumentType.getInteger(context, "radius");
        int minY = IntegerArgumentType.getInteger(context, "minY");
        int maxY = IntegerArgumentType.getInteger(context, "maxY");
        int width = IntegerArgumentType.getInteger(context, "width");
        int length = IntegerArgumentType.getInteger(context, "length");
        if (!FakeGameSettings.addPreset(name, radius, minY, maxY, true, width, length)) {
            context.getSource().sendSystemMessage(ServerI18n.tr(
                    "carpetprimaryuan.fakegames.admin.invalid"));
            return 0;
        }
        context.getSource().sendSystemMessage(ServerI18n.tr(
                "carpetprimaryuan.fakegames.admin.preset_rect_set", name, width, length));
        return 1;
    }

    private static int executeAdminAccess(CommandContext<CommandSourceStack> context) {
        FakeGamePermissions.Action action = actionArg(context);
        if (action == null) {
            return 0;
        }
        FakeGameSettings.Access value = FakeGameSettings.Access.parse(
                StringArgumentType.getString(context, "value"), null);
        if (value == null) {
            context.getSource().sendSystemMessage(ServerI18n.tr(
                    "carpetprimaryuan.fakegames.admin.invalid"));
            return 0;
        }
        updateAccess(context, action, value, null);
        return 1;
    }

    private static int executeAdminTakeover(CommandContext<CommandSourceStack> context) {
        FakeGamePermissions.Action action = actionArg(context);
        if (action == null) {
            return 0;
        }
        String raw = StringArgumentType.getString(context, "value").toLowerCase(Locale.ROOT);
        if (!"on".equals(raw) && !"off".equals(raw)) {
            context.getSource().sendSystemMessage(ServerI18n.tr(
                    "carpetprimaryuan.fakegames.admin.invalid"));
            return 0;
        }
        updateAccess(context, action, null, "on".equals(raw));
        return 1;
    }

    private static FakeGamePermissions.Action actionArg(CommandContext<CommandSourceStack> context) {
        String raw = StringArgumentType.getString(context, "action").toLowerCase(Locale.ROOT);
        for (FakeGamePermissions.Action action : FakeGamePermissions.Action.values()) {
            if (action.name().toLowerCase(Locale.ROOT).equals(raw)) {
                return action;
            }
        }
        context.getSource().sendSystemMessage(ServerI18n.tr(
                "carpetprimaryuan.fakegames.admin.invalid"));
        return null;
    }

    private static void updateAccess(CommandContext<CommandSourceStack> context,
                                     FakeGamePermissions.Action action,
                                     FakeGameSettings.Access access, Boolean takeover) {
        FakeGameSettings.Access create = FakeGameSettings.createAccess();
        FakeGameSettings.Access adjust = FakeGameSettings.adjustAccess();
        FakeGameSettings.Access start = FakeGameSettings.startAccess();
        boolean tc = FakeGameSettings.takeoverCreate();
        boolean ta = FakeGameSettings.takeoverAdjust();
        boolean ts = FakeGameSettings.takeoverStart();
        if (access != null) {
            switch (action) {
                case CREATE -> create = access;
                case ADJUST -> adjust = access;
                case START -> start = access;
            }
        }
        if (takeover != null) {
            switch (action) {
                case CREATE -> tc = takeover;
                case ADJUST -> ta = takeover;
                case START -> ts = takeover;
            }
        }
        boolean saved = FakeGameSettings.setAccess(create, adjust, start, tc, ta, ts);
        context.getSource().sendSystemMessage(ServerI18n.tr(saved
                ? "carpetprimaryuan.fakegames.admin.access_set"
                : "carpetprimaryuan.fakegames.admin.save_failed",
                action.name().toLowerCase(Locale.ROOT)));
    }

    // ==================== 工具 ====================

    private static GameSession currentSession(CommandContext<CommandSourceStack> context, String argument) {
        GameSession active = FakeGameManager.get().current();
        if (active == null || active.phase == SessionPhase.FINISHED) {
            return null;
        }
        String id;
        try {
            id = StringArgumentType.getString(context, argument);
        } catch (IllegalArgumentException e) {
            return active;
        }
        return active.id.equals(id) ? active : null;
    }

    private static Component errorMessage(String code) {
        String key = switch (code) {
            case "no_game" -> "carpetprimaryuan.fakegames.no_game";
            case "stale_session" -> "carpetprimaryuan.fakegames.stale_session";
            case "not_waiting" -> "carpetprimaryuan.fakegames.error.not_waiting";
            case "not_host" -> "carpetprimaryuan.fakegames.error.not_host";
            case "min_players" -> "carpetprimaryuan.fakegames.error.min_players";
            case "max_players" -> "carpetprimaryuan.fakegames.error.max_players";
            case "invalid_member" -> "carpetprimaryuan.fakegames.error.invalid_member";
            case "unavailable" -> "carpetprimaryuan.fakegames.error.unavailable";
            default -> "carpetprimaryuan.fakegames.error.internal";
        };
        return ServerI18n.tr(key);
    }

    static String tr(String key) {
        return ServerI18n.tr("carpetprimaryuan.fakegames." + key).getString();
    }

    /** 管理员判定（跨版本分界：1.21.11 起 CommandSourceStack 不再暴露 hasPermission） */
    private static boolean hasLevel2(CommandSourceStack source) {
        //#if MC >= 260400
        //$$ return net.minecraft.commands.CommandPermissionLevels.LEVEL_GAMEMASTERS.check(source.permissions());
        //#elseif MC < 12111
        //$$ return source.hasPermission(2);
        //#else
        return Commands.LEVEL_GAMEMASTERS.check(source.permissions());
        //#endif
    }
}
