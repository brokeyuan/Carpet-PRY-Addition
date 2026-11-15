package me.primaryuan.carpet.util;

import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import me.primaryuan.carpet.i18n.ServerI18n;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 假人操作会话管理器（/tpp 传送流程与 /tppset spawn 延迟下线共用）：
 * tick 状态机替代裸线程，避免线程泄漏与跨线程引用。
 *
 * 流程（tick 状态机）：
 * - 传送：rejoin → 等待上线 → use×N → 等待传送完成 → kill
 * - spawn：spawn → 等待停留时间 → kill
 *
 * 同一发起者同时只允许一个进行中的会话；假人名按"玩家名_站点"确定性生成，
 * 进行中的会话按假人名独占（两名玩家 10 秒窗口内对同站点 /tpp 会互抢同一个
 * 假人的 use/kill，按名互斥杜绝）；所有状态仅在服务器主线程访问；
 * 服务器停止时放弃全部会话（假人随服务器一起断开，无需 kill）。
 */
public final class FakePlayerSessionManager {

    /** 等待假人上线的超时（tick）：10 秒 */
    private static final int JOIN_TIMEOUT_TICKS = 200;
    /** 两次 use 的间隔（tick）：0.5 秒 */
    private static final int USE_INTERVAL_TICKS = 10;
    /** use 全部完成后等待传送完成的时间（tick）：3 秒 */
    private static final int TELEPORT_SETTLE_TICKS = 60;
    /** tppset spawn 后假人停留时间（tick）：3 秒 */
    private static final int SPAWN_LINGER_TICKS = 60;

    /** 会话阶段 */
    private enum Phase {
        /** /tpp：已 rejoin，等待假人上线 */
        WAIT_JOIN,
        /** /tpp：逐次 use 中 */
        USE,
        /** /tpp：use 完成，等待传送完成后 kill */
        WAIT_TELEPORT,
        /** /tppset spawn：等待停留时间结束后 kill */
        WAIT_KILL
    }

    /** 单次假人操作会话：/tpp 传送流程或 /tppset spawn 的延迟下线 */
    private static final class Session {
        final ServerPlayer player;        // 发起者（接收反馈消息）
        final String fakePlayerName;
        final String stationDisplayName;  // /tpp 使用；spawn 会话为 null
        final int totalUses;              // /tpp 使用；spawn 会话为 0
        Phase phase;
        int ticksInPhase = 0;
        int usesDone = 0;
        boolean cancelled;

        Session(ServerPlayer player, String fakePlayerName, String stationDisplayName,
                int totalUses, Phase phase) {
            this.player = player;
            this.fakePlayerName = fakePlayerName;
            this.stationDisplayName = stationDisplayName;
            this.totalUses = totalUses;
            this.phase = phase;
        }
    }

    /** 发起者 UUID → 进行中的会话 */
    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    /** 进行中的会话占用的假人名（并发同名互斥） */
    private static final Set<String> BUSY_FAKE_NAMES = new HashSet<>();
    private static boolean registered = false;

    private FakePlayerSessionManager() {}

    /** 同一玩家是否已有进行中的假人操作 */
    public static boolean hasActiveSession(ServerPlayer initiator) {
        return SESSIONS.containsKey(initiator.getUUID());
    }

    /** 当前由 /tpp 或 /tppset spawn 占用的站点假人，沿用普通假人的生成流程。 */
    public static boolean isStationFakePlayer(String name) {
        return BUSY_FAKE_NAMES.contains(name);
    }

    /** 启动 /tpp 传送会话：立即以发起者身份 rejoin 假人，随后按状态机 use×N 后 kill */
    public static void startTeleport(MinecraftServer server, ServerPlayer initiator,
                                     String fakePlayerName, String stationDisplayName, int totalUses) {
        ensureRegistered();
        if (isPlayerOnline(server, fakePlayerName) || !BUSY_FAKE_NAMES.add(fakePlayerName)) {
            // 该假人名已有会话占用（其他玩家的同站点 /tpp 进行中）：
            // 不启动会话，避免双方对同一个假人互抢 use/kill
            sendFeedback(initiator, "carpetprimaryuan.command.tpp.fake_player_busy", fakePlayerName);
            return;
        }
        performPlayerCommand(server, initiator, fakePlayerName, "rejoin");
        SESSIONS.put(initiator.getUUID(), new Session(initiator, fakePlayerName, stationDisplayName, totalUses, Phase.WAIT_JOIN));
    }

    /**
     * 启动 /tppset spawn 会话：以发起者身份生成假人，等生成成功后停留
     * SPAWN_LINGER_TICKS 再自动下线。
     *
     * <p>延迟下线只能针对本次成功生成的假人：同名假人已在线时直接拒绝——否则
     * spawn 失败后仍按名字执行控制台 kill，会下线既有的同名假人；生成失败
     * （权限不足/Carpet 拒绝）由 WAIT_JOIN 超时收场，同样不会走 kill。</p>
     */
    public static void startSpawn(MinecraftServer server, ServerPlayer initiator, String fakePlayerName) {
        ensureRegistered();
        if (isPlayerOnline(server, fakePlayerName)) {
            sendFeedback(initiator, "carpetprimaryuan.command.tpp.fake_player_busy", fakePlayerName);
            return;
        }
        if (!BUSY_FAKE_NAMES.add(fakePlayerName)) {
            sendFeedback(initiator, "carpetprimaryuan.command.tpp.fake_player_busy", fakePlayerName);
            return;
        }
        performPlayerCommand(server, initiator, fakePlayerName, "spawn");
        SESSIONS.put(initiator.getUUID(), new Session(initiator, fakePlayerName, null, 0, Phase.WAIT_JOIN));
    }

    public static void onRuleChanged() {
        if (!CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.fakePlayerTpp)) {
            SESSIONS.values().forEach(session -> session.cancelled = true);
        }
    }

    /** 惰性注册 tick 状态机与服务器停止清理 */
    private static void ensureRegistered() {
        if (registered) return;
        registered = true;
        ServerTickScheduler.register(server -> {
            if (SESSIONS.isEmpty()) return true;
            Iterator<Map.Entry<UUID, Session>> it = SESSIONS.entrySet().iterator();
            while (it.hasNext()) {
                Session session = it.next().getValue();
                if (!tickSession(server, session)) {
                    it.remove();
                    BUSY_FAKE_NAMES.remove(session.fakePlayerName);
                }
            }
            return true;
        });
        // 服务器停止时放弃所有会话（假人随服务器一起断开，无需 kill）
        ServerLifecycleEvents.SERVER_STOPPING.register(server ->
                ShutdownGuard.run("假人召唤会话清空", () -> {
                    SESSIONS.clear();
                    BUSY_FAKE_NAMES.clear();
                }));
    }

    /**
     * 推进单个会话状态机（每 tick 调用一次，位于服务器主线程）。
     *
     * @return false 表示会话已结束（从表中移除）
     */
    private static boolean tickSession(MinecraftServer server, Session session) {
        session.ticksInPhase++;
        if (session.cancelled) {
            // 未完成的召唤仍有机会在超时窗口内上线，只处理确认上线的假人。
            if (isFakePlayerOnline(server, session.fakePlayerName)) {
                performConsoleKill(server, session.fakePlayerName);
                return false;
            }
            return session.phase == Phase.WAIT_JOIN && session.ticksInPhase < JOIN_TIMEOUT_TICKS;
        }

        switch (session.phase) {
            case WAIT_JOIN -> {
                if (isFakePlayerOnline(server, session.fakePlayerName)) {
                    session.ticksInPhase = 0;
                    if (session.stationDisplayName == null) {
                        // /tppset spawn：本次生成的假人已上线 → 进入停留计时（到点 kill）
                        session.phase = Phase.WAIT_KILL;
                    } else {
                        // /tpp：假人已上线：立即执行第一次 use
                        performPlayerCommand(server, session.player, session.fakePlayerName, "use");
                        session.usesDone = 1;
                        session.phase = session.usesDone >= session.totalUses
                                ? Phase.WAIT_TELEPORT : Phase.USE;
                    }
                } else if (session.ticksInPhase >= JOIN_TIMEOUT_TICKS) {
                    sendFeedback(session.player,
                            "carpetprimaryuan.command.tpp.teleport_failed", session.fakePlayerName);
                    return false;
                }
            }
            case USE -> {
                if (session.ticksInPhase >= USE_INTERVAL_TICKS) {
                    performPlayerCommand(server, session.player, session.fakePlayerName, "use");
                    session.usesDone++;
                    session.ticksInPhase = 0;
                    if (session.usesDone >= session.totalUses) {
                        session.phase = Phase.WAIT_TELEPORT;
                    }
                }
            }
            case WAIT_TELEPORT -> {
                if (session.ticksInPhase >= TELEPORT_SETTLE_TICKS) {
                    performConsoleKill(server, session.fakePlayerName);
                    sendFeedback(session.player,
                            "carpetprimaryuan.command.tpp.teleport_complete", session.stationDisplayName);
                    return false;
                }
            }
            case WAIT_KILL -> {
                if (session.ticksInPhase >= SPAWN_LINGER_TICKS) {
                    performConsoleKill(server, session.fakePlayerName);
                    return false;
                }
            }
        }
        return true;
    }

    /** 以发起玩家身份执行 /player <name> <action> */
    private static void performPlayerCommand(MinecraftServer server, ServerPlayer player,
                                             String fakePlayerName, String action) {
        server.getCommands().performPrefixedCommand(
                player.createCommandSourceStack(),
                "/player " + fakePlayerName + " " + action
        );
    }

    /** 以控制台身份执行 /player <name> kill（避免权限问题，让 Carpet 自然处理断开流程） */
    private static void performConsoleKill(MinecraftServer server, String fakePlayerName) {
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack(),
                "/player " + fakePlayerName + " kill"
        );
    }

    /** 向发起者发送反馈（已断线/移除时静默跳过） */
    private static void sendFeedback(ServerPlayer player, String key, Object... args) {
        if (!player.hasDisconnected() && !player.isRemoved()) {
            player.sendSystemMessage(ServerI18n.tr(key, args));
        }
    }

    /** 检查指定名称的玩家是否在线（封装跨版本 PlayerList#getPlayer 差异） */
    private static boolean isPlayerOnline(MinecraftServer server, String name) {
        //#if MC < 12110
        //$$ // 早期版本 getPlayer(String) 返回 UUID，需遍历在线列表按名称匹配
        //$$ return server.getPlayerList().getPlayers().stream()
        //$$         .anyMatch(p -> p.getGameProfile().getName().equals(name));
        //#else
        return server.getPlayerList().getPlayer(name) != null;
        //#endif
    }

    /**
     * 检查指定名称的<b>假人</b>是否在线。WAIT_JOIN 专属：spawn 失败后 10 秒窗口内若有
     * 真人恰以该假人名上线，按名字判定会把真人当成本次假人，随后的控制台 kill 对真人
     * 同样生效——必须校验实体类型
     */
    private static boolean isFakePlayerOnline(MinecraftServer server, String name) {
        //#if MC < 12110
        //$$ return server.getPlayerList().getPlayers().stream()
        //$$         .anyMatch(p -> p.getGameProfile().getName().equals(name)
        //$$                 && p instanceof carpet.patches.EntityPlayerMPFake);
        //#else
        return server.getPlayerList().getPlayer(name) instanceof carpet.patches.EntityPlayerMPFake;
        //#endif
    }
}
