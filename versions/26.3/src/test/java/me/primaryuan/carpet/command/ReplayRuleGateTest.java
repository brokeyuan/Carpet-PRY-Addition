package me.primaryuan.carpet.command;

import com.mojang.brigadier.CommandDispatcher;
import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** fakePlayerScript 单独开启时录像列表/详情入口仍可用；幻影播放仍只认 playerReplay。 */
class ReplayRuleGateTest
{
    @BeforeAll
    static void bootstrap()
    {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void commandTreeOnlyShowsPhantomToReplayUsers()
    {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        PlayerReplayCommand.register();
        CommandRegistrationCallback.EVENT.invoker().register(dispatcher, null, Commands.CommandSelection.DEDICATED);
        var regular = new CommandSourceStack(null, Vec3.ZERO, Vec2.ZERO, null,
                PermissionSet.NO_PERMISSIONS, (MinecraftServer) null, null);
        var operator = new CommandSourceStack(null, Vec3.ZERO, Vec2.ZERO, null,
                PermissionSet.ALL_PERMISSIONS, (MinecraftServer) null, null);
        String replay = CarpetPrimaryuanSettings.playerReplay;
        String script = CarpetPrimaryuanSettings.fakePlayerScript;
        try
        {
            CarpetPrimaryuanSettings.playerReplay = "false";
            CarpetPrimaryuanSettings.fakePlayerScript = "false";
            assertFalse(PryCommand.canUse(dispatcher, operator, "playerrecord"));
            assertFalse(PryCommand.canUse(dispatcher, operator, "playereplay"));

            CarpetPrimaryuanSettings.fakePlayerScript = "true";
            assertTrue(PryCommand.canUse(dispatcher, regular, "playerrecord record"));
            assertTrue(PryCommand.canUse(dispatcher, regular, "playerrecord list"));
            assertFalse(PryCommand.canUse(dispatcher, operator, "playereplay"));

            CarpetPrimaryuanSettings.playerReplay = "ops";
            assertFalse(PryCommand.canUse(dispatcher, regular, "playereplay"));
            assertTrue(PryCommand.canUse(dispatcher, operator, "playereplay start"));
            assertTrue(PryCommand.canUse(dispatcher, operator, "playereplay record"));
            assertFalse(PryCommand.canUse(dispatcher, operator, "playerrecord start"));

            CarpetPrimaryuanSettings.fakePlayerScript = "false";
            assertFalse(PryCommand.canUse(dispatcher, regular, "playerrecord"));
            assertTrue(PryCommand.canUse(dispatcher, operator, "playerrecord list"));
        }
        finally
        {
            CarpetPrimaryuanSettings.playerReplay = replay;
            CarpetPrimaryuanSettings.fakePlayerScript = script;
        }
    }

    @Test
    void anyReplayRuleEnablesSharedList()
    {
        String replay = CarpetPrimaryuanSettings.playerReplay;
        String script = CarpetPrimaryuanSettings.fakePlayerScript;
        try
        {
            CarpetPrimaryuanSettings.playerReplay = "false";
            CarpetPrimaryuanSettings.fakePlayerScript = "false";
            assertFalse(PlayerReplayCommand.anyReplayRuleEnabled());

            CarpetPrimaryuanSettings.fakePlayerScript = "true";
            assertTrue(PlayerReplayCommand.anyReplayRuleEnabled(), "只开假人脚本也要能进列表");
            assertFalse(PlayerReplayCommand.phantomEnabled(), "幻影播放不得随之放开");

            CarpetPrimaryuanSettings.fakePlayerScript = "false";
            CarpetPrimaryuanSettings.playerReplay = "true";
            assertTrue(PlayerReplayCommand.anyReplayRuleEnabled());
            assertTrue(PlayerReplayCommand.phantomEnabled());
        }
        finally
        {
            CarpetPrimaryuanSettings.playerReplay = replay;
            CarpetPrimaryuanSettings.fakePlayerScript = script;
        }
    }
}
