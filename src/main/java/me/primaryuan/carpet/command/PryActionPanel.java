package me.primaryuan.carpet.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import me.primaryuan.carpet.handler.fakegames.FakeGameUi;
import me.primaryuan.carpet.i18n.ServerI18n;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.MutableComponent;

import java.util.List;
import java.util.function.ToIntFunction;

/** Fixed actions run through their existing command and redraw the panel with the new state. */
final class PryActionPanel {
    private PryActionPanel() {}

    record Action(String id, String command) {
        MutableComponent button(String root, String title, boolean selected) {
            return FakeGameUi.button(title, "/" + root + " panel " + id, null,
                    selected ? ChatFormatting.GREEN : ChatFormatting.AQUA);
        }

        MutableComponent button(String root) {
            return button(root, text(id), false);
        }
    }

    static LiteralArgumentBuilder<CommandSourceStack> register(
            CommandDispatcher<CommandSourceStack> dispatcher, String root, List<Action> actions,
            ToIntFunction<CommandSourceStack> show) {
        var panel = Commands.literal("panel").executes(ctx -> show.applyAsInt(ctx.getSource()));
        for (Action action : actions) {
            panel.then(Commands.literal(action.id())
                    .executes(ctx -> run(dispatcher, ctx.getSource(), root, action, show)));
        }
        return panel;
    }

    private static int run(CommandDispatcher<CommandSourceStack> dispatcher, CommandSourceStack source, String root,
                           Action action, ToIntFunction<CommandSourceStack> show) throws CommandSyntaxException {
        int result = dispatcher.execute(root + " " + action.command(), source);
        show.applyAsInt(source);
        return result;
    }

    static String text(String key) {
        return ServerI18n.tr("carpetprimaryuan.command.pry.panel." + key).getString();
    }
}
