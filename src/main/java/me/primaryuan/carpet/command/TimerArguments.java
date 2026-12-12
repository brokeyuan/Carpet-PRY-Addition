package me.primaryuan.carpet.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import me.primaryuan.carpet.handler.countdown.CountdownTargets;
import me.primaryuan.carpet.handler.countdown.CountdownTime;
import me.primaryuan.carpet.i18n.ServerI18n;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.selector.EntitySelector;

import java.util.ArrayList;
import java.util.List;

final class TimerArguments {
    private static final List<String> TIMES = List.of("10s", "30s", "60s", "5m", "1m30s", "2h");
    private static final List<String> MODES = List.of("on", "off");

    private TimerArguments() {}

    static RequiredArgumentBuilder<CommandSourceStack, String> time() {
        return word("time", TIMES);
    }

    static RequiredArgumentBuilder<CommandSourceStack, String> last() {
        List<String> choices = new ArrayList<>(TIMES);
        choices.add("all");
        return word("last", choices);
    }

    static RequiredArgumentBuilder<CommandSourceStack, String> mode() {
        return word("mode", MODES);
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> word(String name, List<String> choices) {
        return CommandSupport.argument(name, StringArgumentType.word())
                .suggests(CommandSupport.suggestion((context, builder) -> {
                    CommandSupport.suggestMatching(builder, choices);
                    return builder.buildFuture();
                }));
    }

    static Long timeSeconds(CommandContext<CommandSourceStack> ctx) {
        return parseSeconds(ctx.getSource(), StringArgumentType.getString(ctx, "time"));
    }

    static Long parseSeconds(CommandSourceStack source, String raw) {
        try {
            return CountdownTime.parseSeconds(raw);
        } catch (IllegalArgumentException e) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.bad_time", raw));
            return null;
        }
    }

    static Boolean onOff(CommandContext<CommandSourceStack> ctx) {
        String raw = StringArgumentType.getString(ctx, "mode");
        if (raw.equalsIgnoreCase("on")) {
            return true;
        }
        if (raw.equalsIgnoreCase("off")) {
            return false;
        }
        ctx.getSource().sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.bad_mode", raw));
        return null;
    }

    /** 仅独立的 @a 跟随玩家进出，带条件的选择器按执行时的匹配结果保存。 */
    static CountdownTargets.Resolved players(CommandContext<CommandSourceStack> ctx) {
        return CountdownTargets.resolve(playerSelector(ctx), ctx.getArgument("players", EntitySelector.class), ctx.getSource());
    }

    static String playerSelector(CommandContext<?> ctx) {
        for (var node : ctx.getNodes()) {
            // /timer players <players> 的字面节点和参数节点同名。
            if (node.getNode() instanceof ArgumentCommandNode<?, ?> && "players".equals(node.getNode().getName())) {
                return node.getRange().get(ctx.getInput());
            }
        }
        throw new IllegalArgumentException("Missing players argument");
    }
}
