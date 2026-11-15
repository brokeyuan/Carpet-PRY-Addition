package me.primaryuan.carpet.command;

import carpet.CarpetServer;
import carpet.api.settings.CarpetRule;
import carpet.api.settings.InvalidRuleValueException;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import me.primaryuan.carpet.handler.entitiesRidingPlayers.EntitiesRidingPlayersHandler;
import me.primaryuan.carpet.handler.fakegames.FakeGameUi;
import me.primaryuan.carpet.handler.patPatPlayers.PatPatPlayersHandler;
import me.primaryuan.carpet.handler.peacefulPlayers.PvpManager;
import me.primaryuan.carpet.i18n.ServerI18n;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

public final class PryCommand {
    private PryCommand() {}

    private record Link(String label, String command, boolean suggest) {
        static Link run(String command) {
            return new Link(command, command, false);
        }

        static Link input(String label, String command) {
            return new Link(label, command, true);
        }
    }

    private record Page(String id, String rule, String command, List<Link> links) {
        Page(String id, String rule, String command, Link... links) {
            this(id, rule, command, List.of(links));
        }

        String title() {
            String key = id.equals("playerrecord") ? "carpetprimaryuan.command.pry.recording"
                    : "carpet.rule." + rule + ".name";
            return ServerI18n.tr(key).getString();
        }
    }

    private record Toggle(String command, String rule, Predicate<ServerPlayer> active) {}

    private static final List<Toggle> TOGGLES = List.of(
            new Toggle("pvp", "peacefulPlayers", player -> !PvpManager.isGlobalOff() && PvpManager.isPvpOn(player)),
            new Toggle("riding", "ridingPlayers", player -> EntitiesRidingPlayersHandler.isAllowed(
                    EntitiesRidingPlayersHandler.Permission.RIDE, player.getName().getString())),
            new Toggle("picking", "pickupPlayers", player -> EntitiesRidingPlayersHandler.isAllowed(
                    EntitiesRidingPlayersHandler.Permission.PICKUP, player.getName().getString())),
            new Toggle("patnod", "patPatPlayers", PatPatPlayersHandler::acceptsPat));

    private static final List<String> QUICK_PAGES = List.of(
            "fakegame", "playerrecord", "playereplay", "playerscript", "tpto", "tpp", "timer", "magicbrush", "hat",
            "scale", "playerhead", "text", "chatpunish", "tptoset", "fakeclone", "brain", "sendto", "dropall");

    private static final List<Page> PAGES = List.of(
            new Page("fakegame", "fakeGames", "fakegame"),
            new Page("playerrecord", "playerReplay", "playerrecord"),
            new Page("playereplay", "playerReplay", "playereplay"),
            new Page("playerscript", "fakePlayerScript", "playerscript"),
            new Page("tpto", "serverTransfer", "tpto"),
            new Page("tpp", "fakePlayerTpp", "tpp",
                    Link.run("/tpp"), Link.input("/tpp <station>", "/tpp "),
                    Link.input("/tppset spawn <station>", "/tppset spawn "),
                    Link.input("/tppset set <station>", "/tppset set "), Link.run("/tppset rule")),
            new Page("timer", "countdown", "timer",
                    Link.run("/timer"), Link.input("/timer down <time>", "/timer down "),
                    Link.run("/timer up"), Link.run("/timer pause"), Link.run("/timer resume"),
                    Link.run("/timer stop")),
            new Page("playerhead", "universalHead", "playerhead",
                    Link.input("/playerhead <player>", "/playerhead ")),
            new Page("magicbrush", "magicBrush", "magicbrush",
                    Link.run("/magicbrush on"), Link.run("/magicbrush off"), Link.run("/magicbrush status"),
                    Link.run("/magicbrush undo"), Link.run("/magicbrush redo"),
                    Link.input("/magicbrush color <color>", "/magicbrush color ")),
            new Page("fakeclone", "fakePlayerClones", "fakeclone",
                    Link.run("/fakeclone list"), Link.input("/fakeclone status <name>", "/fakeclone status "),
                    Link.input("/fakeclone rejoin <name>", "/fakeclone rejoin ")),
            new Page("scale", "playerScale", "scale",
                    Link.run("/scale info"), Link.input("/scale set <value>", "/scale set "), Link.run("/scale reset")),
            new Page("pvp", "peacefulPlayers", "pvp",
                    Link.run("/pvp list"), Link.run("/pvp on"), Link.run("/pvp off")),
            new Page("riding", "ridingPlayers", "riding", Link.run("/riding on"), Link.run("/riding off")),
            new Page("picking", "pickupPlayers", "picking", Link.run("/picking on"), Link.run("/picking off")),
            new Page("patnod", "patPatPlayers", "patnod", Link.run("/patnod on"), Link.run("/patnod off")),
            new Page("hat", "playerHat", "hat", Link.run("/hat")),
            new Page("text", "textAnimation", "text", Link.input("/text <target> <message>", "/text ")),
            new Page("chatpunish", "chatPunishment", "chatpunish",
                    Link.run("/chatpunish list"), Link.input("/chatpunish set <player>", "/chatpunish set ")),
            new Page("tptoset", "serverTransfer", "tptoset",
                    Link.run("/tptoset"), Link.input("/tptoset addserver <address> <id>", "/tptoset addserver ")),
            new Page("brain", "fakePlayerBrain", "player player brain"),
            new Page("sendto", "fakePlayerSendto", "player player sendto"),
            new Page("dropall", "fakePlayerDropAll", "player player dropall"));

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            var root = Commands.literal("pry").requires(PryCommand::canOpen)
                    .executes(ctx -> showIndex(dispatcher, ctx.getSource()));
            for (Page page : PAGES) {
                if (hasSubmenu(page)) {
                    root.then(Commands.literal(page.id())
                            .requires(source -> canUse(dispatcher, source, page.command()))
                            .executes(ctx -> openPage(dispatcher, ctx.getSource(), page)));
                }
            }
            var toggles = Commands.literal("toggle");
            for (Toggle toggle : TOGGLES) {
                toggles.then(Commands.literal(toggle.command())
                        .requires(source -> source.isPlayer() && canUse(dispatcher, source, toggle.command()))
                        .executes(ctx -> toggle(dispatcher, ctx.getSource(), toggle)));
            }
            root.then(toggles);
            root.then(Commands.literal("docx")
                    .executes(ctx -> showDocs(dispatcher, ctx.getSource()))
                    .then(Commands.literal("rules").executes(ctx -> showRuleDocs(ctx.getSource())))
                    .then(Commands.literal("commands")
                            .executes(ctx -> showCommandDocs(ctx.getSource()))
                            .then(Commands.argument("name", StringArgumentType.word())
                                    .executes(PryCommand::showCommandDoc)))
                    .then(Commands.literal("rule")
                            .then(Commands.argument("name", StringArgumentType.word())
                                    .executes(PryCommand::showRuleDoc))));
            root.then(Commands.literal("rules")
                    .requires(source -> canManageRules(dispatcher, source))
                    .executes(ctx -> showRules(ctx.getSource()))
                    .then(Commands.argument("rule", StringArgumentType.word())
                            .suggests((ctx, builder) -> {
                                CommandSupport.suggestMatching(builder,
                                        switchableRules().stream().map(CarpetRule::name).toList());
                                return builder.buildFuture();
                            })
                            .then(Commands.argument("value", StringArgumentType.word())
                                    .suggests((ctx, builder) -> {
                                        CarpetRule<?> selected = CarpetServer.settingsManager.getCarpetRule(
                                                StringArgumentType.getString(ctx, "rule"));
                                        if (isSwitchable(selected)) {
                                            CommandSupport.suggestMatching(builder, selected.suggestions());
                                        }
                                        return builder.buildFuture();
                                    })
                                    .executes(ctx -> setRule(dispatcher, ctx)))));
            dispatcher.register(root);
        });
    }

    private static boolean hasSubmenu(Page page) {
        return !page.links().isEmpty() || page.command().startsWith("player ");
    }

    private static int showIndex(CommandDispatcher<CommandSourceStack> dispatcher, CommandSourceStack source) {
        MutableComponent personal = Component.empty();
        MutableComponent features = Component.empty();
        MutableComponent management = Component.empty();
        ServerPlayer player = source.getPlayer();
        if (player != null) {
            for (Toggle toggle : TOGGLES) {
                if (!canUse(dispatcher, source, toggle.command())) continue;
                boolean enabled = toggle.active().test(player);
                String title = ruleTitle(toggle.rule()) + " · " + label(enabled ? "on" : "off");
                personal.append(FakeGameUi.button(title, "/pry toggle " + toggle.command(),
                        label(enabled ? "disable" : "enable"), enabled ? ChatFormatting.GREEN : ChatFormatting.GRAY));
            }
        }
        for (Page page : PAGES) {
            if (!QUICK_PAGES.contains(page.id()) || !canUse(dispatcher, source, page.command())) continue;
            if (page.id().equals("hat") && player == null) continue;
            if (player == null && List.of("fakegame", "playerrecord", "playereplay", "playerscript", "magicbrush").contains(page.id())) continue;
            String target = switch (page.id()) {
                case "timer", "magicbrush", "tpp", "tptoset", "hat" -> "/" + page.command();
                default -> hasSubmenu(page) ? "/pry " + page.id() : "/" + page.command();
            };
            MutableComponent section = switch (page.id()) {
                case "hat" -> personal;
                case "chatpunish", "tptoset" -> management;
                default -> features;
            };
            String title = page.id().equals("hat") ? label("swap_hat") : page.title();
            section.append(FakeGameUi.button(title, target, null, ChatFormatting.AQUA));
        }
        if (canManageRules(dispatcher, source)) {
            management.append(FakeGameUi.button(label("rules"), "/pry rules", null, ChatFormatting.GOLD));
        }
        source.sendSystemMessage(FakeGameUi.text(label("title"), ChatFormatting.GOLD));
        showSection(source, "personal", personal);
        showSection(source, "features", features);
        showSection(source, "management", management);
        source.sendSystemMessage(FakeGameUi.button(label("docs"), "/pry docx", null, ChatFormatting.AQUA));
        return 1;
    }

    private static void showSection(CommandSourceStack source, String key, MutableComponent buttons) {
        if (!buttons.getSiblings().isEmpty()) {
            source.sendSystemMessage(FakeGameUi.line(FakeGameUi.text(label(key), ChatFormatting.YELLOW), " ", buttons));
        }
    }

    private static int openPage(CommandDispatcher<CommandSourceStack> dispatcher, CommandSourceStack source, Page page)
            throws CommandSyntaxException {
        return switch (page.id()) {
            case "timer", "magicbrush" -> dispatcher.execute(page.command(), source);
            default -> showPage(dispatcher, source, page);
        };
    }

    private static int toggle(CommandDispatcher<CommandSourceStack> dispatcher, CommandSourceStack source, Toggle toggle)
            throws CommandSyntaxException {
        // 通过现有指令执行，沿用玩家自身的权限及功能限制。
        int result = dispatcher.execute(toggle.command(), source);
        showIndex(dispatcher, source);
        return result;
    }

    private static int showDocs(CommandDispatcher<CommandSourceStack> dispatcher, CommandSourceStack source) {
        MutableComponent buttons = Component.empty()
                .append(FakeGameUi.button(label("doc_rules"), "/pry docx rules", null))
                .append(FakeGameUi.button(label("doc_commands"), "/pry docx commands", null));
        if (canManageRules(dispatcher, source)) {
            buttons.append(FakeGameUi.button(label("rules"), "/pry rules", null, ChatFormatting.GOLD));
        }
        source.sendSystemMessage(FakeGameUi.line(label("docs"), backButton(source)));
        source.sendSystemMessage(buttons);
        return 1;
    }

    private static int showRuleDocs(CommandSourceStack source) {
        MutableComponent buttons = Component.empty();
        for (CarpetRule<?> rule : projectRules()) {
            buttons.append(FakeGameUi.button(ruleTitle(rule.name()), "/pry docx rule " + rule.name(), rule.name()));
        }
        source.sendSystemMessage(FakeGameUi.line(label("doc_rules"), " ", docsBackButton()));
        source.sendSystemMessage(buttons);
        return 1;
    }

    private static int showRuleDoc(CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "name");
        CarpetRule<?> rule = CarpetServer.settingsManager.getCarpetRule(name);
        CommandSourceStack source = context.getSource();
        if (!isProjectRule(rule)) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.pry.unsupported_rule", name));
            return 0;
        }
        source.sendSystemMessage(FakeGameUi.line(ruleTitle(name), " ", docsBackButton()));
        source.sendSystemMessage(ServerI18n.tr("carpet.rule." + name + ".desc"));
        source.sendSystemMessage(Component.literal(name + " · " + label("current") + " " + rule.value()
                + " · " + label("default") + " " + rule.defaultValue()));
        return 1;
    }

    private static int showCommandDocs(CommandSourceStack source) {
        MutableComponent buttons = Component.empty();
        for (Page page : PAGES) {
            String syntax = page.command().startsWith("player ") ? "/player <name> " + page.id() : "/" + page.command();
            buttons.append(FakeGameUi.button(syntax, "/pry docx commands " + page.id(), page.title()));
        }
        source.sendSystemMessage(FakeGameUi.line(label("doc_commands"), " ", docsBackButton()));
        source.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.command.pry.command_docs_hint"));
        source.sendSystemMessage(buttons);
        return 1;
    }

    private static int showCommandDoc(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String name = StringArgumentType.getString(context, "name");
        Page page = PAGES.stream().filter(candidate -> candidate.id().equals(name)).findFirst().orElse(null);
        if (page == null) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.pry.unknown_command", name));
            return 0;
        }
        String syntax = page.command().startsWith("player ") ? "/player <name> " + name : "/" + page.command();
        source.sendSystemMessage(FakeGameUi.line(syntax, " ", docsBackButton()));
        source.sendSystemMessage(ServerI18n.tr("carpet.rule." + page.rule() + ".desc"));
        if (!page.links().isEmpty()) {
            source.sendSystemMessage(Component.literal(String.join(" · ", page.links().stream().map(Link::label).toList())));
        }
        return 1;
    }

    private static int showPage(CommandDispatcher<CommandSourceStack> dispatcher,
                                CommandSourceStack source, Page page) {
        source.sendSystemMessage(FakeGameUi.line(page.title(), backButton(source)));
        MutableComponent buttons = Component.empty();
        if (page.command().startsWith("player ")) {
            String syntax = "/player <name> " + page.id();
            buttons.append(FakeGameUi.suggest(syntax, "/player ", null, ChatFormatting.AQUA));
        }
        for (Link link : page.links()) {
            String command = link.command().substring(1).trim();
            if (canUse(dispatcher, source, command)) {
                buttons.append(link.suggest()
                        ? FakeGameUi.suggest(link.label(), link.command(), null, ChatFormatting.AQUA)
                        : FakeGameUi.button(link.label(), link.command(), null));
            }
        }
        source.sendSystemMessage(buttons);
        return 1;
    }

    private static boolean canManageRules(CommandDispatcher<CommandSourceStack> dispatcher, CommandSourceStack source) {
        return CarpetServer.settingsManager != null && !CarpetServer.settingsManager.locked()
                && canUse(dispatcher, source, "carpet");
    }

    private static boolean isProjectRule(CarpetRule<?> rule) {
        return rule != null && rule.categories().contains(CarpetPrimaryuanSettings.PRIMARYUAN);
    }

    private static boolean isSwitchable(CarpetRule<?> rule) {
        return isProjectRule(rule) && !rule.canBeToggledClientSide()
                && (rule.type() == Boolean.class || rule.suggestions().contains("ops"));
    }

    private static List<CarpetRule<?>> projectRules() {
        return CarpetServer.settingsManager.getCarpetRules().stream()
                .filter(PryCommand::isProjectRule)
                .sorted(Comparator.comparing(CarpetRule::name))
                .toList();
    }

    private static List<CarpetRule<?>> switchableRules() {
        return projectRules().stream().filter(PryCommand::isSwitchable).toList();
    }

    private static String ruleTitle(String name) {
        return ServerI18n.tr("carpet.rule." + name + ".name").getString();
    }

    private static int showRules(CommandSourceStack source) {
        source.sendSystemMessage(FakeGameUi.line(label("rules"), backButton(source)));
        MutableComponent buttons = Component.empty();
        for (CarpetRule<?> rule : switchableRules()) {
            boolean enabled = !"false".equals(rule.value().toString());
            String title = ruleTitle(rule.name());
            boolean permissionRule = rule.type() == String.class;
            String command = permissionRule ? "/carpet " + rule.name() : "/pry rules " + rule.name() + " " + !enabled;
            String hover = permissionRule ? rule.value().toString() : label(enabled ? "disable" : "enable");
            buttons.append(FakeGameUi.button(title, command, hover,
                    enabled ? ChatFormatting.GREEN : ChatFormatting.GRAY));
        }
        source.sendSystemMessage(buttons);
        return 1;
    }

    private static int setRule(CommandDispatcher<CommandSourceStack> dispatcher,
                               CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (!canManageRules(dispatcher, source)) return 0;
        String name = StringArgumentType.getString(context, "rule");
        CarpetRule<?> rule = CarpetServer.settingsManager.getCarpetRule(name);
        if (!isSwitchable(rule)) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.pry.unsupported_rule", name));
            return 0;
        }
        try {
            String value = StringArgumentType.getString(context, "value");
            if (!rule.suggestions().contains(value)) {
                source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.pry.rule_rejected", name));
                return 0;
            }
            rule.set(source, value);
        } catch (InvalidRuleValueException e) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.pry.rule_rejected", name));
            return 0;
        }
        return showRules(source);
    }

    static boolean canOpen(CommandSourceStack source) {
        return CommandSupport.allowed(source, CarpetPrimaryuanSettings.pryPanel);
    }

    static MutableComponent backButton(CommandSourceStack source) {
        return canOpen(source)
                ? FakeGameUi.line(" ", FakeGameUi.button(label("back"), "/pry", null, ChatFormatting.GRAY))
                : Component.empty();
    }

    private static MutableComponent docsBackButton() {
        return FakeGameUi.button(label("docs"), "/pry docx", null, ChatFormatting.GRAY);
    }

    private static String label(String key) {
        return ServerI18n.tr("carpetprimaryuan.command.pry." + key).getString();
    }

    /** Menu visibility follows the live requirements along each literal command path. */
    static boolean canUse(CommandDispatcher<CommandSourceStack> dispatcher, CommandSourceStack source,
                          String command) {
        CommandNode<CommandSourceStack> node = dispatcher.getRoot();
        for (String part : command.split(" ")) {
            node = node.getChild(part);
            if (node == null || !node.canUse(source)) {
                return false;
            }
        }
        return true;
    }
}
