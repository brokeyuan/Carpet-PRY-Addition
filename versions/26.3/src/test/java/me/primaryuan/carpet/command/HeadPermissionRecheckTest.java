package me.primaryuan.carpet.command;

import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import me.primaryuan.carpet.util.TestRegistries;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 异步发放前必须按发起时确定的授权来源复核当前权限；无法确认时拒绝。 */
class HeadPermissionRecheckTest {
    @BeforeAll static void bootstrap() { TestRegistries.bootstrap(); }

    private String previous;

    @BeforeEach void restrictGrant() {
        previous = CarpetPrimaryuanSettings.universalHead;
        CarpetPrimaryuanSettings.universalHead = "4";
    }

    @AfterEach void restoreRule() {
        CarpetPrimaryuanSettings.universalHead = previous;
    }

    @Test void offlineAuthorizerIsRejectedEvenWithAdminSnapshot() {
        TestAuthorizer authorizer = authorizer(PermissionSet.ALL_PERMISSIONS);
        CommandSourceStack stack = stack(authorizer.commandSource(), PermissionSet.ALL_PERMISSIONS, authorizer);

        HeadCommand.Authority authority = HeadCommand.captureAuthority(stack);
        assertNotNull(authority);
        assertTrue(authority.playerSource());
        assertEquals(authorizer.getUUID(), authority.playerId);

        // 完成时发起者已离线：不得回退到命令来源的四级快照。
        assertFalse(HeadCommand.authorityStillValid(authority, null, stack));
    }

    @Test void onlineAuthorizerIsCheckedLive() {
        TestAuthorizer authorizer = authorizer(PermissionSet.ALL_PERMISSIONS);
        CommandSourceStack stack = stack(authorizer.commandSource(), PermissionSet.ALL_PERMISSIONS, authorizer);
        HeadCommand.Authority authority = HeadCommand.captureAuthority(stack);

        assertTrue(HeadCommand.authorityStillValid(authority, authorizer, stack));
        authorizer.permissions = PermissionSet.NO_PERMISSIONS;
        assertFalse(HeadCommand.authorityStillValid(authority, authorizer, stack), "查询期间撤权后不得继续发放");
    }

    @Test void consoleKeepsLevelFourSemantics() {
        CommandSource console = console();
        CommandSourceStack allowed = stack(console, PermissionSet.ALL_PERMISSIONS, null);
        HeadCommand.Authority authority = HeadCommand.captureAuthority(allowed);
        assertNotNull(authority);
        assertFalse(authority.playerSource(), "控制台不是玩家来源");
        assertTrue(HeadCommand.authorityStillValid(authority, null, allowed));

        CommandSourceStack denied = stack(console, PermissionSet.NO_PERMISSIONS, null);
        assertFalse(HeadCommand.authorityStillValid(
                HeadCommand.captureAuthority(denied), null, denied), "低权限来源不得提权");
    }

    @Test void executeAsCapturesRealAuthorizerNotTarget() {
        TestAuthorizer target = authorizer(PermissionSet.NO_PERMISSIONS);
        TestAuthorizer authorizer = authorizer(PermissionSet.ALL_PERMISSIONS);
        CommandSourceStack stack = stack(authorizer.commandSource(), PermissionSet.ALL_PERMISSIONS, target);

        // 生产路径由 authorizer(source) 在发起时从在线玩家中反查到 A；这里直接注入该结果。
        HeadCommand.Authority authority = HeadCommand.captureAuthority(stack, authorizer);
        assertNotNull(authority);
        assertEquals(authorizer.getUUID(), authority.playerId, "应记录原始发起者");
        assertNotEquals(target.getUUID(), authority.playerId, "不得把 execute as 目标当授权来源");

        assertTrue(HeadCommand.authorityStillValid(authority, authorizer, stack));
        authorizer.permissions = PermissionSet.NO_PERMISSIONS;
        assertFalse(HeadCommand.authorityStillValid(authority, authorizer, stack));
        assertFalse(HeadCommand.authorityStillValid(authority, null, stack), "发起者离线必须拒绝");
    }

    @Test void authorizerLookupFindsOriginAmongOnlinePlayers() {
        TestAuthorizer target = authorizer(PermissionSet.NO_PERMISSIONS);
        TestAuthorizer authorizer = authorizer(PermissionSet.ALL_PERMISSIONS);
        assertSame(authorizer, HeadCommand.authorizerIn(authorizer.commandSource(), List.of(target, authorizer)));
        assertNull(HeadCommand.authorizerIn(console(), List.of(target)));
    }

    @Test void currentlyAllowedReadsLivePermission() {
        TestAuthorizer player = authorizer(PermissionSet.ALL_PERMISSIONS);
        assertTrue(HeadCommand.currentlyAllowed(player));
        player.permissions = PermissionSet.NO_PERMISSIONS;
        assertFalse(HeadCommand.currentlyAllowed(player));
    }

    private static CommandSourceStack stack(CommandSource source, PermissionSet permissions,
                                            ServerPlayer entity) {
        return new CommandSourceStack(source, Vec3.ZERO, Vec2.ZERO, null, permissions,
                (MinecraftServer) null, entity);
    }

    private static CommandSource console() {
        return new CommandSource() {
            @Override public void sendSystemMessage(Component message) {}
            @Override public boolean acceptsSuccess() { return true; }
            @Override public boolean acceptsFailure() { return true; }
            @Override public boolean shouldInformAdmins() { return false; }
        };
    }

    private static TestAuthorizer authorizer(PermissionSet permissions) {
        try {
            var unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
            unsafeField.setAccessible(true);
            TestAuthorizer player = (TestAuthorizer) ((Unsafe) unsafeField.get(null))
                    .allocateInstance(TestAuthorizer.class);
            player.permissions = permissions;
            player.commandSource = console();
            Field uuid = net.minecraft.world.entity.Entity.class.getDeclaredField("uuid");
            uuid.setAccessible(true);
            uuid.set(player, UUID.randomUUID());
            return player;
        } catch (ReflectiveOperationException problem) {
            throw new IllegalStateException(problem);
        }
    }

    private static final class TestAuthorizer extends ServerPlayer {
        PermissionSet permissions;
        CommandSource commandSource;

        TestAuthorizer() {
            super(null, null, null, null);
        }

        @Override public CommandSourceStack createCommandSourceStack() {
            return stack(commandSource, permissions, this);
        }

        @Override public PermissionSet permissions() {
            return permissions;
        }

        @Override public CommandSource commandSource() {
            return commandSource;
        }
    }
}
