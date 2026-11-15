package me.primaryuan.carpet.command;

import carpet.api.settings.Rule;
import carpet.api.settings.RuleCategory;
import com.mojang.brigadier.CommandDispatcher;
import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PryCommandTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void hubAndReturnLinkUseTheSameCarpetPermission() {
        var regular = source(PermissionSet.NO_PERMISSIONS);
        var operator = source(PermissionSet.ALL_PERMISSIONS);
        String previous = CarpetPrimaryuanSettings.pryPanel;
        assertEquals("false", previous);
        try {
            assertFalse(PryCommand.canOpen(operator));
            assertTrue(PryCommand.backButton(operator).getSiblings().isEmpty());
            CarpetPrimaryuanSettings.pryPanel = "ops";
            assertFalse(PryCommand.canOpen(regular));
            assertTrue(PryCommand.backButton(regular).getSiblings().isEmpty());
            assertTrue(PryCommand.canOpen(operator));
            assertFalse(PryCommand.backButton(operator).getSiblings().isEmpty());
            CarpetPrimaryuanSettings.pryPanel = "true";
            assertTrue(PryCommand.canOpen(regular));
        } finally {
            CarpetPrimaryuanSettings.pryPanel = previous;
        }
    }

    @Test
    void commandMenuUsesEveryNodeAndReadsCurrentRules() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        dispatcher.register(Commands.literal("test")
                .requires(source -> CommandSupport.allowed(source, CarpetPrimaryuanSettings.countdown))
                .then(Commands.literal("admin").requires(CommandSupport::isAdmin)));
        var player = source(PermissionSet.NO_PERMISSIONS);
        var admin = source(PermissionSet.ALL_PERMISSIONS);
        String oldEnabled = CarpetPrimaryuanSettings.countdown;
        try {
            CarpetPrimaryuanSettings.countdown = "false";
            assertFalse(PryCommand.canUse(dispatcher, admin, "test"));
            CarpetPrimaryuanSettings.countdown = "true";
            assertTrue(PryCommand.canUse(dispatcher, player, "test"));
            assertFalse(PryCommand.canUse(dispatcher, player, "test admin"));
            assertTrue(PryCommand.canUse(dispatcher, admin, "test admin"));
            assertFalse(PryCommand.canUse(dispatcher, admin, "test missing"));
            CarpetPrimaryuanSettings.countdown = "ops";
            assertFalse(PryCommand.canUse(dispatcher, player, "test"));
            assertTrue(PryCommand.canUse(dispatcher, admin, "test"));
            CarpetPrimaryuanSettings.countdown = "false";
            assertFalse(PryCommand.canUse(dispatcher, admin, "test admin"));
        } finally {
            CarpetPrimaryuanSettings.countdown = oldEnabled;
        }
    }

    @Test
    void permissionsDoNotAppearAsCarpetFeatureRules() {
        assertFalse(Arrays.stream(CarpetPrimaryuanSettings.class.getFields())
                .anyMatch(field -> field.getName().startsWith("command") && field.isAnnotationPresent(Rule.class)));
        assertEquals("false", CarpetPrimaryuanSettings.countdown);
        assertEquals("", CarpetPrimaryuanSettings.fakePlayerNameSuggestions);
    }

    @Test
    void commandPermissionsAreValuesOfTheFeatureRule() throws Exception {
        for (String name : List.of("playerHat", "universalHead", "fakeGames", "countdown", "pryPanel")) {
            var field = CarpetPrimaryuanSettings.class.getField(name);
            Rule rule = field.getAnnotation(Rule.class);
            assertEquals("false", field.get(null), name);
            assertTrue(List.of(rule.categories()).contains(RuleCategory.COMMAND), name);
            assertEquals(0, rule.options().length, name); // Carpet provides the standard command options.
        }
        assertEquals(List.of("true", "false", "ops", "0", "1", "2", "3", "4", "self", "everyone"),
                List.of(CarpetPrimaryuanSettings.class.getField("peacefulPlayers").getAnnotation(Rule.class).options()));
    }

    private static CommandSourceStack source(PermissionSet permissions) {
        return new CommandSourceStack(null, Vec3.ZERO, Vec2.ZERO, null, permissions, (MinecraftServer) null, null);
    }
}
