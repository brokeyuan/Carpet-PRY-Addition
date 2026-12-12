package me.primaryuan.carpet.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TimerArgumentsTest {
    @Test
    void readsSelectorInsteadOfPlayersLiteral() {
        var dispatcher = new CommandDispatcher<Object>();
        dispatcher.register(LiteralArgumentBuilder.literal("players")
                .then(RequiredArgumentBuilder.argument("players", StringArgumentType.greedyString())));
        for (String selector : new String[]{"@a", "@a[tag=blue]"}) {
            String input = "players " + selector;
            var context = dispatcher.parse(input, new Object()).getContext().build(input);
            assertEquals(selector, TimerArguments.playerSelector(context));
        }
    }
}
