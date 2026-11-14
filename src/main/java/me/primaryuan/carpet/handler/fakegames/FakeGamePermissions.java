package me.primaryuan.carpet.handler.fakegames;

import me.primaryuan.carpet.replay.common.ReplayPermissions;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * 假游戏动作权限：创建、调整、开始分别判断。
 *
 * <p>管理员（权限等级 2 的真实玩家）始终放行。每个动作有独立的“管理员在线接管”
 * 开关：开关打开且至少一名真实管理员在线时，该动作只允许管理员；管理员全部离线
 * 后恢复基础权限。假人不计入在线管理员，也不因控制假人取得管理权限。</p>
 */
public final class FakeGamePermissions {

    public enum Action {
        CREATE,
        ADJUST,
        START
    }

    private FakeGamePermissions() {}

    public static boolean allowed(Action action, ServerPlayer actor, GameSession session,
                                  boolean actorAdmin) {
        if (actor == null) {
            return false;
        }
        if (actorAdmin) {
            return true;
        }
        if (takeover(action) && anyRealAdminOnline(actor.level().getServer())) {
            return false;
        }
        FakeGameSettings.Access access = access(action);
        boolean member = session != null && isActiveMember(session, actor);
        boolean host = session != null && session.isHost(actor.getUUID());
        return pureAllowed(access, member, host);
    }

    /** 纯权限判定（可单测）：admin 由调用方先处理。 */
    static boolean pureAllowed(FakeGameSettings.Access access, boolean member, boolean host) {
        return switch (access) {
            case ALL -> true;
            case MEMBERS -> member;
            case HOST -> host;
            case ADMIN -> false;
        };
    }

    public static FakeGameSettings.Access access(Action action) {
        return switch (action) {
            case CREATE -> FakeGameSettings.createAccess();
            case ADJUST -> FakeGameSettings.adjustAccess();
            case START -> FakeGameSettings.startAccess();
        };
    }

    public static boolean takeover(Action action) {
        return switch (action) {
            case CREATE -> FakeGameSettings.takeoverCreate();
            case ADJUST -> FakeGameSettings.takeoverAdjust();
            case START -> FakeGameSettings.takeoverStart();
        };
    }

    private static boolean isActiveMember(GameSession session, ServerPlayer actor) {
        GameMember member = session.member(actor.getUUID());
        return member != null && member.state == MemberState.ACTIVE;
    }

    /** 在线真实管理员：排除假人；假人即使拥有权限等级也不触发接管。 */
    public static boolean anyRealAdminOnline(MinecraftServer server) {
        if (server == null) {
            return false;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (isFakePlayer(player)) {
                continue;
            }
            if (ReplayPermissions.isAdmin(player)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isFakePlayer(ServerPlayer player) {
        return player instanceof carpet.patches.EntityPlayerMPFake;
    }

    /** 动作名称，用于提示文案。 */
    public static String nameKey(Action action) {
        return "carpetprimaryuan.fakegames.permission." + action.name().toLowerCase(java.util.Locale.ROOT);
    }
}
