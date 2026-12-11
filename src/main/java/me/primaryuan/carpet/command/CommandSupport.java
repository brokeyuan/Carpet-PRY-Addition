package me.primaryuan.carpet.command;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import me.primaryuan.carpet.i18n.ServerI18n;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;
import carpet.utils.CommandHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/**
 * 命令层共享工具：目标玩家解析、在线玩家名补全、档案名获取与管理员判定。
 *
 * 供 /player <name> 扩展命令（dropall / sendto，见
 * {@link PlayerCommandExtension} 与 {@link PlayerSendtoCommandExtension}）
 * 以及 /tpp、/scale 系列命令复用，避免各命令类各自维护相同实现。
 */
public final class CommandSupport {

    private CommandSupport() {}

    public static <T> RequiredArgumentBuilder<CommandSourceStack, T> argument(String name, ArgumentType<T> type) {
        //#if MC >= 260400
        //$$ return Commands.argument(name, serializableArgument(type));
        //#else
        return Commands.argument(name, type);
        //#endif
    }

    //#if MC >= 260400
    //$$ @SuppressWarnings("unchecked")
    //$$ private static <T> ArgumentType<T> serializableArgument(ArgumentType<T> type) {
    //$$     // Each wrapper preserves the corresponding Brigadier argument's result type and bounds.
    //$$     return (ArgumentType<T>) switch (type) {
    //$$         case StringArgumentType string -> switch (string.getType()) {
    //$$             case SINGLE_WORD -> net.minecraft.commands.arguments.StringArgument.word();
    //$$             case QUOTABLE_PHRASE -> net.minecraft.commands.arguments.StringArgument.string();
    //$$             case GREEDY_PHRASE -> net.minecraft.commands.arguments.StringArgument.greedyString();
    //$$         };
    //$$         case com.mojang.brigadier.arguments.IntegerArgumentType integer ->
    //$$                 net.minecraft.commands.arguments.IntegerArgument.integer(integer.getMinimum(), integer.getMaximum());
    //$$         case com.mojang.brigadier.arguments.DoubleArgumentType decimal ->
    //$$                 net.minecraft.commands.arguments.DoubleArgument.doubleArg(decimal.getMinimum(), decimal.getMaximum());
    //$$         case com.mojang.brigadier.arguments.FloatArgumentType decimal ->
    //$$                 net.minecraft.commands.arguments.FloatArgument.floatArg(decimal.getMinimum(), decimal.getMaximum());
    //$$         default -> type;
    //$$     };
    //$$ }
    //#endif

    public static Predicate<CommandSourceStack> requirement(Predicate<CommandSourceStack> predicate) {
        //#if MC >= 260400
        //$$ return new carpet.helpers.CommandSourceRequirement<>(predicate);
        //#else
        return predicate;
        //#endif
    }

    public static SuggestionProvider<CommandSourceStack> suggestion(SuggestionProvider<CommandSourceStack> provider) {
        //#if MC >= 260400
        //$$ return net.minecraft.commands.suggestions.SuggestionProviders.serverOnly((server, context, builder) -> {
        //$$     if (!(context.getSource().entity() instanceof ServerPlayer player)) {
        //$$         return Suggestions.empty();
        //$$     }
        //$$     CommandSourceStack source = player.createCommandSourceStack().withPermission(context.getSource().permissions());
        //$$     return provider.getSuggestions(withSuggestionSource(context, source), builder);
        //$$ });
        //#else
        return provider;
        //#endif
    }

    //#if MC >= 260400
    //$$ @SuppressWarnings("unchecked")
    //$$ private static CommandContext<CommandSourceStack> withSuggestionSource(
    //$$         CommandContext<?> context, CommandSourceStack source) {
    //$$     // Only the parsed arguments and input ranges are reused by our suggestion callbacks.
    //$$     return ((CommandContext<CommandSourceStack>) context).copyFor(source);
    //$$ }
    //#endif

    public static boolean allowed(CommandSourceStack source, String ruleValue) {
        return switch (ruleValue) {
            case "self", "everyone", "sneak" -> true;
            default -> CommandHelper.canUseCommand(source, ruleValue);
        };
    }

    /**
     * 解析命令来源为玩家；控制台/RCON 等非玩家来源发送统一失败提示并返回 null。
     * 统一此前各命令各自的裸 getPlayerOrException 原版提示与 /pvp 的自定义提示。
     */
    public static ServerPlayer requirePlayer(CommandContext<CommandSourceStack> ctx) {
        try {
            return ctx.getSource().getPlayerOrException();
        } catch (CommandSyntaxException e) {
            ctx.getSource().sendFailure(ServerI18n.tr("carpetprimaryuan.command.support.player_only"));
            return null;
        }
    }

    /**
     * 从 CommandContext 中解析目标 ServerPlayer。
     * 依赖外层命令树注入的 "player" 字符串参数（Carpet /player <name> 风格）。
     *
     * @return 目标玩家；参数缺失或玩家不在线时返回 null（已向来源发送失败提示）
     */
    public static ServerPlayer resolvePlayer(CommandContext<CommandSourceStack> ctx) {
        String playerName;
        try {
            playerName = StringArgumentType.getString(ctx, "player");
        } catch (IllegalArgumentException e) {
            ctx.getSource().sendFailure(ServerI18n.tr("carpetprimaryuan.command.support.missing_player"));
            return null;
        }
        ServerPlayer player = ctx.getSource().getServer().getPlayerList().getPlayerByName(playerName);
        if (player == null) {
            ctx.getSource().sendFailure(ServerI18n.tr("carpetprimaryuan.command.support.player_not_found", playerName));
        }
        return player;
    }

    /**
     * 自动补全：从在线玩家列表中补全所有玩家名（按档案名，不受显示名修饰影响）。
     */
    public static CompletableFuture<Suggestions> suggestOnlinePlayers(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        List<String> names = new ArrayList<>();
        for (ServerPlayer p : context.getSource().getServer().getPlayerList().getPlayers()) {
            names.add(profileName(p));
        }
        suggestMatching(builder, names);
        return builder.buildFuture();
    }

    public static CompletableFuture<Suggestions> suggest(Iterable<String> candidates, SuggestionsBuilder builder) {
        //#if MC >= 260400
        //$$ return net.minecraft.commands.suggestions.SuggestionContext.suggest(candidates, builder);
        //#else
        return net.minecraft.commands.SharedSuggestionProvider.suggest(candidates, builder);
        //#endif
    }

    /**
     * 按忽略大小写的前缀过滤候选并写入 builder（regionMatches 替代 toLowerCase，零分配）。
     */
    public static void suggestMatching(SuggestionsBuilder builder, Iterable<String> candidates) {
        String remaining = builder.getRemainingLowerCase();
        for (String candidate : candidates) {
            if (candidate.regionMatches(true, 0, remaining, 0, remaining.length())) {
                builder.suggest(candidate);
            }
        }
    }

    /**
     * 获取玩家档案名（封装跨版本 GameProfile 访问器差异：
     * 1.21.10+ 为 record 访问器 name()，早期版本为 getName()）。
     */
    public static String profileName(ServerPlayer player) {
        //#if MC < 12110
        //$$ return player.getGameProfile().getName();
        //#else
        return player.getGameProfile().name();
        //#endif
    }

    /**
     * 判定命令来源是否为管理员（等级 4 / LEVEL_OWNERS）。
     * 控制台/RCON 来源的权限等级即 4，天然通过；命令方块（等级 2）被拒——
     * 旧实现的 {@code !isPlayer() → true} 短路曾把命令方块提权为管理员
     * （可执行 /pvp @a 全服开关、/tppset 管理、/scale set 他人）。
     * 封装跨版本权限检查 API 差异。
     */
    public static boolean isAdmin(CommandSourceStack source) {
        //#if MC >= 260400
        //$$ return net.minecraft.commands.CommandPermissionLevels.LEVEL_OWNERS.check(source.permissions());
        //#elseif MC <= 12110
        //$$ return source.hasPermission(4);
        //#else
        return Commands.LEVEL_OWNERS.check(source.permissions());
        //#endif
    }
}
