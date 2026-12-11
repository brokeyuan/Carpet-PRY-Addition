package me.primaryuan.carpet.command;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import me.primaryuan.carpet.TptoAddress;
import me.primaryuan.carpet.TptoConfigManager;
import me.primaryuan.carpet.i18n.ServerI18n;
import me.primaryuan.carpet.util.TptoPinyin;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.common.ClientboundTransferPacket;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * 跨服传送命令：/tpto（全员）与 /tptoset（管理员）。
 *
 * <p>配置以地址（host:port）为主键，展示名可选，标识可多个。玩家输入地址、
 * 展示名、标识或展示名的拼音前缀都能定位；Tab 补全插入展示名（无展示名时插地址）。
 * 传送走原版 transfer 协议，永远只转移执行玩家本人。</p>
 */
public class TptoCommand {

    private static final String SERVER_ARG = "server";
    private static final String ARGS_ARG = "args";

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {

            // === /tpto — 玩家传送命令（规则关闭时整棵命令不可见）===
            LiteralArgumentBuilder<CommandSourceStack> tptoRoot = Commands.literal("tpto")
                    .requires(CommandSupport.requirement(source -> CommandSupport.allowed(source, CarpetPrimaryuanSettings.serverTransfer)));

            // /tpto <地址|展示名|标识> — greedy 使裸中文/含空格展示名可直接输入
            tptoRoot.then(CommandSupport.argument(SERVER_ARG, StringArgumentType.greedyString())
                    .suggests(CommandSupport.suggestion(TptoCommand::suggestTargets))
                    .executes(TptoCommand::transfer));

            // /tpto（无参数）— 列出可转移服务器
            tptoRoot.executes(TptoCommand::listServers);
            dispatcher.register(tptoRoot);

            // === /tptoset — 服务器管理命令（规则关闭或非管理员时整棵不可见）===
            LiteralArgumentBuilder<CommandSourceStack> setRoot = Commands.literal("tptoset")
                    .requires(CommandSupport.requirement(source -> CommandSupport.allowed(source, CarpetPrimaryuanSettings.serverTransfer)
                            && CommandSupport.isAdmin(source)));

            setRoot.executes(TptoCommand::manageList);

            // /tptoset addserver <地址:端口> — 只登记地址
            setRoot.then(Commands.literal("addserver")
                    .then(CommandSupport.argument(ARGS_ARG, StringArgumentType.greedyString())
                            .executes(TptoCommand::addServer)));

            // /tptoset display <地址:端口> [展示名] — 设置/清除展示名
            setRoot.then(Commands.literal("display")
                    .then(CommandSupport.argument(ARGS_ARG, StringArgumentType.greedyString())
                            .executes(TptoCommand::setDisplay)));

            // /tptoset alias <展示名|地址:端口|标识> <标识> — 添加标识（可多次）
            setRoot.then(Commands.literal("alias")
                    .then(CommandSupport.argument(ARGS_ARG, StringArgumentType.greedyString())
                            .executes(TptoCommand::addAlias)));

            // /tptoset unalias <展示名|地址:端口|标识> <标识> — 删除单个标识
            setRoot.then(Commands.literal("unalias")
                    .then(CommandSupport.argument(ARGS_ARG, StringArgumentType.greedyString())
                            .executes(TptoCommand::removeAlias)));

            // /tptoset removeserver <地址|展示名|标识> — 删除整台服务器
            setRoot.then(Commands.literal("removeserver")
                    .then(CommandSupport.argument(SERVER_ARG, StringArgumentType.greedyString())
                            .suggests(CommandSupport.suggestion(TptoCommand::suggestTargets))
                            .executes(TptoCommand::removeServer)));

            setRoot.then(Commands.literal("reload")
                    .executes(TptoCommand::reload));

            dispatcher.register(setRoot);
        });
    }

    // ===== 玩家：列表与传送 =====

    private static int listServers(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        List<TptoConfigManager.ServerView> views = TptoConfigManager.getServerViews();
        if (views.isEmpty()) {
            source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.tpto.list_empty"), false);
            return 1;
        }
        MutableComponent message = Component.empty()
                .append(ServerI18n.tr("carpetprimaryuan.command.tpto.list_header"));
        for (TptoConfigManager.ServerView view : views) {
            message = message.append(Component.literal("\n")).append(serverRow(view));
        }
        final MutableComponent finalMessage = message;
        source.sendSuccess(() -> finalMessage, false);
        return 1;
    }

    /** 单个服务器行：展示名点击即传送，悬停显示地址与标识 */
    private static MutableComponent serverRow(TptoConfigManager.ServerView view) {
        String label = ServerI18n.tr("carpetprimaryuan.command.tpto.list_entry", view.displayName()).getString();
        return Component.literal(label).withStyle(style -> style
                .withClickEvent(runCommand("/tpto " + view.commandTarget()))
                .withHoverEvent(showText(ServerI18n.tr(
                        "carpetprimaryuan.command.tpto.list_entry_hover",
                        view.address(),
                        view.aliases().isEmpty() ? "-" : String.join(", ", view.aliases()))))
                .withUnderlined(true));
    }

    private static int transfer(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerPlayer player = CommandSupport.requirePlayer(context);
        if (player == null) return 0;

        String raw = context.getArgument(SERVER_ARG, String.class);
        String target = parseTarget(raw);
        if (target == null) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tpto.invalid_target", raw));
            return 0;
        }
        if (target.isEmpty()) {
            return listServers(context);
        }
        TptoConfigManager.ResolvedServer resolved = TptoConfigManager.resolve(target);
        if (resolved == null) {
            sendServerNotFound(source, target);
            return 0;
        }
        TptoConfigManager.ServerEntry server = resolved.entry();
        //#if MC >= 260400
        //$$ player.connection.send(new ClientboundTransferPacket(server.host(), server.port(), java.util.Map.of()));
        //#else
        player.connection.send(new ClientboundTransferPacket(server.host(), server.port()));
        //#endif
        source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.tpto.transferring",
                server.effectiveDisplayName(), server.address()), false);
        return 1;
    }

    // ===== 管理 =====

    private static int manageList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        List<TptoConfigManager.ServerView> views = TptoConfigManager.getServerViews();
        if (views.isEmpty()) {
            source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.tptoset.list_empty"), false);
            return 1;
        }
        MutableComponent message = Component.empty()
                .append(ServerI18n.tr("carpetprimaryuan.command.tptoset.list_header"));
        for (TptoConfigManager.ServerView view : views) {
            message = message.append(Component.literal("\n"))
                    .append(ServerI18n.tr("carpetprimaryuan.command.tptoset.entry",
                            view.displayName(), view.address(),
                            view.aliases().isEmpty() ? "-" : String.join(", ", view.aliases())))
                    .append(Component.literal(" "))
                    .append(deleteButton(view));
        }
        message = message.append(Component.literal("\n"))
                .append(ServerI18n.tr("carpetprimaryuan.command.tptoset.list_usage"));
        final MutableComponent finalMessage = message;
        source.sendSuccess(() -> finalMessage, false);
        return 1;
    }

    private static MutableComponent deleteButton(TptoConfigManager.ServerView view) {
        String label = ServerI18n.tr("carpetprimaryuan.command.tptoset.entry_delete").getString();
        return Component.literal(label).withStyle(style -> style
                .withClickEvent(runCommand("/tptoset removeserver " + view.address()))
                .withHoverEvent(showText(ServerI18n.tr(
                        "carpetprimaryuan.command.tptoset.entry_delete_hover", view.displayName()))));
    }

    private static int addServer(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String raw = context.getArgument(ARGS_ARG, String.class);
        String addressText = raw == null ? "" : raw.trim();
        if (addressText.isEmpty() || addressText.indexOf(' ') >= 0) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tptoset.add_usage"));
            return 0;
        }
        TptoAddress address;
        try {
            address = TptoAddress.parse(addressText);
        } catch (IllegalArgumentException e) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tptoset.invalid_address",
                    addressText));
            return 0;
        }
        TptoConfigManager.MutationStatus status = TptoConfigManager.addServer(address.host(), address.port());
        switch (status) {
            case OK -> {
                source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.tptoset.added",
                        address.format()), false);
                return 1;
            }
            case DUPLICATE_ADDRESS -> source.sendFailure(ServerI18n.tr(
                    "carpetprimaryuan.command.tptoset.duplicate_address", address.format()));
            case ADDRESS_DISPLAY_CONFLICT -> source.sendFailure(ServerI18n.tr(
                    "carpetprimaryuan.command.tptoset.address_display_conflict", address.format()));
            case WRITE_PROTECTED -> source.sendFailure(
                    ServerI18n.tr("carpetprimaryuan.command.tptoset.write_protected"));
            default -> source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tptoset.save_failed"));
        }
        return 0;
    }

    private static int setDisplay(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DisplayArgs args = parseDisplayArgs(context.getArgument(ARGS_ARG, String.class));
        if (args == null) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tptoset.display_usage"));
            return 0;
        }
        TptoConfigManager.MutationStatus status = TptoConfigManager.setDisplayName(args.address(), args.displayName());
        switch (status) {
            case OK -> {
                String effective = args.displayName() == null ? args.address() : args.displayName();
                boolean cleared = args.displayName() == null;
                source.sendSuccess(() -> ServerI18n.tr(cleared
                                ? "carpetprimaryuan.command.tptoset.display_cleared"
                                : "carpetprimaryuan.command.tptoset.display_set",
                        args.address(), effective), false);
                return 1;
            }
            case NOT_FOUND -> sendServerNotFound(source, args.address());
            case INVALID_DISPLAY -> source.sendFailure(ServerI18n.tr(
                    "carpetprimaryuan.command.tptoset.invalid_display", args.displayName()));
            case DISPLAY_CONFLICT -> source.sendFailure(ServerI18n.tr(
                    "carpetprimaryuan.command.tptoset.display_conflict", args.displayName()));
            case WRITE_PROTECTED -> source.sendFailure(
                    ServerI18n.tr("carpetprimaryuan.command.tptoset.write_protected"));
            default -> source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tptoset.save_failed"));
        }
        return 0;
    }

    private static int addAlias(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        AliasArgs args = parseAliasArgs(context.getArgument(ARGS_ARG, String.class));
        if (args == null) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tptoset.alias_usage"));
            return 0;
        }
        TptoConfigManager.MutationStatus status = TptoConfigManager.addAlias(args.target(), args.alias());
        switch (status) {
            case OK -> {
                source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.tptoset.alias_added",
                        args.alias(), args.target()), false);
                return 1;
            }
            case NOT_FOUND -> sendServerNotFound(source, args.target());
            case INVALID_ALIAS -> source.sendFailure(ServerI18n.tr(
                    "carpetprimaryuan.command.tptoset.invalid_alias", args.alias()));
            case ALIAS_EXISTS -> source.sendFailure(ServerI18n.tr(
                    "carpetprimaryuan.command.tptoset.alias_exists", args.alias(), args.target()));
            case ALIAS_CONFLICT -> source.sendFailure(ServerI18n.tr(
                    "carpetprimaryuan.command.tptoset.alias_conflict", args.alias()));
            case WRITE_PROTECTED -> source.sendFailure(
                    ServerI18n.tr("carpetprimaryuan.command.tptoset.write_protected"));
            default -> source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tptoset.save_failed"));
        }
        return 0;
    }

    private static int removeAlias(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        AliasArgs args = parseAliasArgs(context.getArgument(ARGS_ARG, String.class));
        if (args == null) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tptoset.alias_usage"));
            return 0;
        }
        TptoConfigManager.MutationStatus status = TptoConfigManager.removeAlias(args.target(), args.alias());
        switch (status) {
            case OK -> {
                source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.tptoset.alias_removed",
                        args.alias(), args.target()), false);
                return 1;
            }
            case NOT_FOUND -> sendServerNotFound(source, args.target());
            case ALIAS_NOT_FOUND -> source.sendFailure(ServerI18n.tr(
                    "carpetprimaryuan.command.tptoset.alias_not_found", args.alias(), args.target()));
            case WRITE_PROTECTED -> source.sendFailure(
                    ServerI18n.tr("carpetprimaryuan.command.tptoset.write_protected"));
            default -> source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tptoset.save_failed"));
        }
        return 0;
    }

    private static int removeServer(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String raw = context.getArgument(SERVER_ARG, String.class);
        String target = parseTarget(raw);
        if (target == null) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tpto.invalid_target", raw));
            return 0;
        }
        TptoConfigManager.ResolvedServer resolved = TptoConfigManager.resolve(target);
        if (resolved == null) {
            sendServerNotFound(source, target);
            return 0;
        }
        String display = resolved.entry().effectiveDisplayName();
        TptoConfigManager.MutationStatus status = TptoConfigManager.removeServer(target);
        switch (status) {
            case OK -> {
                source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.tptoset.removed",
                        display), false);
                return 1;
            }
            case WRITE_PROTECTED -> source.sendFailure(
                    ServerI18n.tr("carpetprimaryuan.command.tptoset.write_protected"));
            default -> source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tptoset.save_failed"));
        }
        return 0;
    }

    private static int reload(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        TptoConfigManager.ReloadResult result = TptoConfigManager.reload();
        switch (result.status()) {
            case OK -> {
                source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.tptoset.reload_success",
                        TptoConfigManager.count()), false);
                return 1;
            }
            case MISSING -> source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tptoset.reload_missing"));
            case READ_FAILED -> source.sendFailure(
                    ServerI18n.tr("carpetprimaryuan.command.tptoset.reload_read_failed"));
            case FUTURE_VERSION -> source.sendFailure(
                    ServerI18n.tr("carpetprimaryuan.command.tptoset.reload_future"));
            default -> source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tptoset.reload_invalid",
                    result.detail() == null ? "" : result.detail()));
        }
        return 0;
    }

    // ===== 共用 =====

    private static void sendServerNotFound(CommandSourceStack source, String input) {
        List<String> names = TptoConfigManager.getDisplayNames();
        if (names.isEmpty()) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tpto.list_empty"));
        } else {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.tpto.not_found", input,
                    String.join(", ", names)));
        }
    }

    /** 补全：匹配地址/展示名/标识/拼音前缀，插入展示名（无展示名插地址） */
    private static CompletableFuture<Suggestions> suggestTargets(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        Set<String> inserted = new LinkedHashSet<>();
        for (TptoConfigManager.ServerView view : matchTargets(builder.getRemaining(),
                TptoConfigManager.getServerViews())) {
            String text = view.commandTarget();
            if (!inserted.add(text)) {
                continue;
            }
            String hover = view.displayName().equals(view.address())
                    ? view.address()
                    : view.displayName() + " · " + view.address()
                    + (view.aliases().isEmpty() ? "" : " · " + String.join(", ", view.aliases()));
            builder.suggest(text, Component.literal(hover));
        }
        return builder.buildFuture();
    }

    /**
     * 目标前缀匹配（纯函数）：地址、展示名、标识、展示名拼音均按 Locale.ROOT 忽略大小写。
     * 拼音键包含全拼、首字母与任意音节起点（见 {@link TptoPinyin}）。
     */
    static List<TptoConfigManager.ServerView> matchTargets(String prefix,
                                                           List<TptoConfigManager.ServerView> views) {
        String needle = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        List<TptoConfigManager.ServerView> matched = new ArrayList<>();
        for (TptoConfigManager.ServerView view : views) {
            if (startsWithIgnoreCase(view.address(), needle)
                    || startsWithIgnoreCase(view.displayName(), needle)
                    || anyStartsWith(view.aliases(), needle)
                    || anyStartsWith(TptoPinyin.keys(view.displayName()), needle)) {
                matched.add(view);
            }
        }
        return matched;
    }

    private static boolean startsWithIgnoreCase(String value, String lowerPrefix) {
        return value != null && value.toLowerCase(Locale.ROOT).startsWith(lowerPrefix);
    }

    private static boolean anyStartsWith(List<String> values, String lowerPrefix) {
        for (String value : values) {
            if (startsWithIgnoreCase(value, lowerPrefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 解析 /tpto 与 removeserver 的尾部目标（纯函数）：裸中文、含空格展示名直接可用；
     * 接受包围整个目标的合法双引号并解码（含转义），未闭合或引号后有多余内容返回 null。
     */
    static String parseTarget(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("\"")) {
            StringReader reader = new StringReader(trimmed);
            try {
                String decoded = reader.readString();
                if (reader.canRead()) {
                    return null;
                }
                return decoded;
            } catch (CommandSyntaxException e) {
                return null;
            }
        }
        return trimmed;
    }

    /**
     * 拆分 display 的 greedy 参数：第一个词是地址，剩余部分是展示名（可含空格）。
     * 没有展示名时 displayName 为 null（清除展示名）；缺地址返回 null。
     */
    static DisplayArgs parseDisplayArgs(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        int split = 0;
        while (split < trimmed.length() && !isWhitespace(trimmed.charAt(split))) {
            split++;
        }
        String address = trimmed.substring(0, split);
        String display = trimmed.substring(split).trim();
        return new DisplayArgs(address, display.isEmpty() ? null : display);
    }

    /**
     * 拆分 alias/unalias 的 greedy 参数：最后一个词是标识，前面全部是目标。
     * 目标可含空格（展示名）；缺目标或缺标识返回 null。
     */
    static AliasArgs parseAliasArgs(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        int split = trimmed.length() - 1;
        while (split >= 0 && !isWhitespace(trimmed.charAt(split))) {
            split--;
        }
        if (split < 0) {
            return null;
        }
        String target = trimmed.substring(0, split).trim();
        String alias = trimmed.substring(split + 1).trim();
        if (target.isEmpty() || alias.isEmpty()) {
            return null;
        }
        return new AliasArgs(target, alias);
    }

    private static boolean isWhitespace(char c) {
        return c == ' ' || c == '\t';
    }

    /** display 参数拆分结果；displayName 为 null 表示清除 */
    record DisplayArgs(String address, String displayName) {}

    /** alias/unalias 参数拆分结果 */
    record AliasArgs(String target, String alias) {}

    // ===== 聊天点击组件（跨版本分界：1.21.5 起 ClickEvent/HoverEvent 改为 record 式） =====

    private static ClickEvent runCommand(String command) {
        //#if MC < 12105
        //$$ return new ClickEvent(ClickEvent.Action.RUN_COMMAND, command);
        //#else
        return new ClickEvent.RunCommand(command);
        //#endif
    }

    private static HoverEvent showText(Component text) {
        //#if MC < 12105
        //$$ return new HoverEvent(HoverEvent.Action.SHOW_TEXT, text);
        //#else
        return new HoverEvent.ShowText(text);
        //#endif
    }
}
