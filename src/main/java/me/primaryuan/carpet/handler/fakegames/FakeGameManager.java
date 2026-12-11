package me.primaryuan.carpet.handler.fakegames;

import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import me.primaryuan.carpet.util.ServerTickScheduler;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 假游戏管理器：全局唯一活动会话（默认同服一场）的生命周期编排。
 *
 * <p>tick 任务仅在会话存在期间注册（规则关闭不跑任何逻辑），会话结束自动注销。
 * 清理路径全覆盖：自然结束、取消、规则关闭、服务器停止、玩家掉线。会话只存内存，
 * 重启后一切未完成游戏视为结束，不做持久化。</p>
 */
public final class FakeGameManager implements ServerTickScheduler.TickTask {
    private static final FakeGameManager INSTANCE = new FakeGameManager();
    private static final Logger LOGGER = LogManager.getLogger("CarpetPrimaryuan");

    /** 当前服务器内跨局保留的抓人者轮换记录。 */
    private final Map<UUID, Integer> seekerCounts = new LinkedHashMap<>();
    private GameSession session;
    /** 当前准备局由哪个旧场次续局而来；普通新局为 null。 */
    private String resumedFrom;
    /** 最近一局已结束的配置快照，供 [继续下一局] 复用；只保留一局。 */
    private Resume lastFinished;
    private Runnable tickHandle;
    private boolean initialized;

    public record Resume(String sessionId, GameType type, String presetName,
                         Map<String, String> options, Map<UUID, Integer> scores,
                         Map<UUID, String> names, List<UUID> winners, boolean draw,
                         boolean cancelled, ServerLevel level, BlockPos center) {}

    private FakeGameManager() {}

    public static FakeGameManager get() {
        return INSTANCE;
    }

    /** CarpetPrimaryuanServer.onGameStarted 调用（一次性）：停服清理 + 掉线/攻击监听 */
    public void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        ServerLifecycleEvents.SERVER_STOPPING.register(server ->
                me.primaryuan.carpet.util.ShutdownGuard.run("假游戏停服取消",
                        () -> shutdown("cancel_server_stop")));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> seekerCounts.clear());
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> onQuit(handler.player));
        // 攻击输入阶段消费：命中合法游戏目标时取消原版 ServerPlayer.attack，
        // 因此不产生真实伤害、击退、火焰、耐久损耗或击杀统计；未消费的攻击继续走原版/PVP。
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (!(player instanceof ServerPlayer attacker)
                    || !(entity instanceof ServerPlayer victim)
                    || attacker == victim) {
                return InteractionResult.PASS;
            }
            GameSession active = INSTANCE.session;
            if (active == null) {
                return InteractionResult.PASS;
            }
            try {
                // 归属、距离、视线、冷却与角色条件统一由会话判断；局内拒绝同样消费
                return active.tryAttack(attacker, victim).consumed()
                        ? InteractionResult.SUCCESS : InteractionResult.PASS;
            } catch (Throwable t) {
                LOGGER.error("[FakeGames] attack handling failed", t);
                return InteractionResult.SUCCESS;
            }
        });
    }

    /** 原版换手动作入口（由 Mixin 在 packet HEAD 调用）；只有射击局消费。 */
    public boolean handleSwap(ServerPlayer player) {
        GameSession active = session;
        if (active == null || active.phase != SessionPhase.RUNNING
                || active.type != GameType.SHOOTING) {
            return false;
        }
        try {
            return active.trySwap(player).consumed();
        } catch (Throwable t) {
            // 已进入有效射击局时即使表现层异常也消费换手，避免退回原版交换
            LOGGER.error("[FakeGames] swap handling failed", t);
            return true;
        }
    }

    /** 规则观察者调用：规则关闭时安全结束进行中的游戏并清空状态 */
    public static void onRuleChanged() {
        if (!CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.fakeGames)) {
            INSTANCE.endIfActive("cancel_rule");
        }
    }

    public GameSession current() {
        return session;
    }

    /** 发起游戏：以发起者为圆心建立等待中的会话；发起者资格不合格时不建会话 */
    public GameSession start(ServerPlayer host, GameType type) {
        return start(host, type, null, null);
    }

    public GameSession start(ServerPlayer host, GameType type, String presetName,
                             Map<String, String> initialOptions) {
        return start(host, type, presetName, initialOptions, null);
    }

    /** 指定场地中心时用于续局复用原场地；中心不属于发起者维度时退回发起者位置。 */
    public GameSession start(ServerPlayer host, GameType type, String presetName,
                             Map<String, String> initialOptions, BlockPos centerOverride) {
        return startInternal(host, type, presetName, initialOptions, centerOverride, null);
    }

    private GameSession startInternal(ServerPlayer host, GameType type, String presetName,
                                      Map<String, String> initialOptions, BlockPos centerOverride,
                                      String resumeId) {
        if (session != null && session.phase != SessionPhase.FINISHED) {
            return null;
        }
        if (type.unavailableKey() != null) {
            return null;
        }
        BlockPos center = centerOverride != null && lastFinished != null
                && lastFinished.level() == host.level() ? centerOverride : null;
        GameSession candidate = new GameSession(type, host, GameLogic.create(type, seekerCounts),
                id -> {
                    MinecraftServer server = host.level().getServer();
                    return server == null ? null : server.getPlayerList().getPlayer(id);
                }, presetName, null, initialOptions, center);
        if (!candidate.addPlayer(host)) {
            return null;
        }
        session = candidate;
        resumedFrom = resumeId;
        // 保留 lastFinished 供其他原成员点击同一个 [继续下一局] 按钮加入新局
        if (tickHandle == null) {
            tickHandle = ServerTickScheduler.register(this);
        }
        return session;
    }

    /**
     * [继续下一局]：复用上一局配置与仍有效的场地。若已有新一局在准备，则直接加入；
     * 否则由点击者建立新局并重新检查资格（人数/区域/依赖全部重跑）。
     */
    public String again(String sessionId, ServerPlayer player) {
        Resume resume = lastFinished;
        boolean resumeMatches = resume != null && resume.sessionId().equals(sessionId);
        GameSession active = session;
        if (active != null && active.phase != SessionPhase.FINISHED) {
            // 只有由同一旧场次续出的准备局才允许原成员继续加入
            if (!resumeMatches || resumedFrom == null || !resumedFrom.equals(sessionId)) {
                return "stale_session";
            }
            return active.addPlayer(player) ? "joined" : "denied";
        }
        if (!resumeMatches) {
            return "stale_session";
        }
        BlockPos center = player.level() == resume.level() ? resume.center() : null;
        GameSession created = startInternal(player, resume.type(), resume.presetName(),
                new LinkedHashMap<>(resume.options()), center, sessionId);
        return created == null ? "denied" : "created";
    }

    /** 会话结束时由 GameSession 调用，保留一份配置快照供续局。 */
    void onSessionFinished(GameSession finished) {
        if (finished == null) {
            return;
        }
        Map<UUID, String> names = new LinkedHashMap<>();
        for (GameMember member : finished.allMembers()) {
            names.put(member.id, finished.nameOf(member.id));
        }
        lastFinished = new Resume(finished.id, finished.type, finished.presetName,
                Map.copyOf(finished.options), Map.copyOf(finished.finalScores()),
                Map.copyOf(names), List.copyOf(finished.finalWinners()), finished.finalDraw(),
                finished.finalCancelled(), finished.level, finished.center);
    }

    /** 最近一局的场次 ID（成绩面板补全用）；没有已结束场次时返回 null。 */
    public String finishedSessionId() {
        return lastFinished == null ? null : lastFinished.sessionId();
    }

    /** 最近一局的成绩快照；旧场次 id 不匹配时返回 null。 */
    public Resume resume(String sessionId) {
        Resume resume = lastFinished;
        return resume != null && resume.sessionId().equals(sessionId) ? resume : null;
    }

    public boolean join(ServerPlayer player) {
        if (session == null) {
            return false;
        }
        return join(session.id, player);
    }

    /** 按场次 ID 加入；ID 不匹配视为旧邀请。 */
    public boolean join(String sessionId, ServerPlayer player) {
        GameSession active = session;
        if (active == null || active.phase == SessionPhase.FINISHED || !active.id.equals(sessionId)) {
            return false;
        }
        return active.addPlayer(player);
    }

    /** 主动退出 */
    public boolean leave(ServerPlayer player) {
        GameSession active = session;
        return active != null && active.phase != SessionPhase.FINISHED
                && active.removePlayer(player, "carpetprimaryuan.fakegames.left");
    }

    public boolean leave(String sessionId, ServerPlayer player) {
        GameSession active = session;
        if (active == null || active.phase == SessionPhase.FINISHED || !active.id.equals(sessionId)) {
            return false;
        }
        return active.removePlayer(player, "carpetprimaryuan.fakegames.left");
    }

    /** 已通过权限检查的发起者/管理员点击开始；返回错误代码，null 表示进入倒计时。 */
    public String begin(String sessionId, ServerPlayer actor, boolean authorized) {
        GameSession active = session;
        if (active == null || active.phase == SessionPhase.FINISHED) {
            return "no_game";
        }
        if (!active.id.equals(sessionId)) {
            return "stale_session";
        }
        return active.begin(actor, authorized);
    }

    public boolean setOption(String sessionId, ServerPlayer actor, boolean authorized,
                             String key, String value) {
        GameSession active = session;
        if (active == null || active.phase != SessionPhase.WAITING || !active.id.equals(sessionId)) {
            return false;
        }
        if (!authorized) {
            return false;
        }
        return active.setOption(key, value);
    }

    /** 结束当前游戏（发起者/管理员），返回是否确有游戏被结束 */
    public boolean stop(String reasonKey) {
        return endIfActive(reasonKey);
    }

    /** 按场次 ID 结束；调用方已做权限检查。 */
    public boolean cancel(String sessionId, ServerPlayer actor, boolean authorized, String reasonKey) {
        GameSession active = session;
        if (active == null || active.phase == SessionPhase.FINISHED || !active.id.equals(sessionId)) {
            return false;
        }
        if (!authorized) {
            return false;
        }
        active.cancel(reasonKey);
        return true;
    }

    public GameSession byId(String sessionId) {
        GameSession active = session;
        return active != null && active.id.equals(sessionId) ? active : null;
    }

    public boolean submitGuess(ServerPlayer player, String message) {
        if (session == null || session.phase != SessionPhase.RUNNING) {
            return false;
        }
        return session.tryGuess(player, message).consumed();
    }

    private boolean endIfActive(String reasonKey) {
        if (session == null || session.phase == SessionPhase.FINISHED) {
            return false;
        }
        session.cancel(reasonKey);
        return true;
    }

    /** 玩家掉线：退出本局；最后一人都离开时游戏自然终止 */
    private void onQuit(ServerPlayer player) {
        if (session == null || session.phase == SessionPhase.FINISHED) {
            return;
        }
        session.removePlayer(player, null);
        if (session.members.values().stream().noneMatch(m -> m.state != MemberState.LEFT)) {
            session.cancel("cancel_all_left");
        }
    }

    /** 停服：先走玩法结束/清理，再断开 tick。 */
    private void shutdown(String reasonKey) {
        GameSession active = session;
        if (active != null) {
            try {
                active.shutdown();
            } catch (Throwable t) {
                LOGGER.error("[FakeGames] shutdown failed", t);
            }
        }
        release();
    }

    private void clear() {
        shutdown("cancel_server_stop");
    }

    @Override
    public boolean tick(MinecraftServer server) {
        GameSession active = session;
        if (active != null && CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.fakeGames)) {
            try {
                active.tick(server);
            } catch (Throwable e) {
                LOGGER.error("[FakeGameManager] Session tick crashed; cancelling", e);
                try {
                    active.cancel("cancel_error");
                } catch (Throwable nested) {
                    LOGGER.error("[FakeGameManager] Session cancel also failed", nested);
                }
                try {
                    active.shutdown();
                } catch (Throwable nested) {
                    LOGGER.error("[FakeGameManager] Session shutdown also failed", nested);
                }
                release();
                return false;
            }
        }
        if (session == null || session.phase == SessionPhase.FINISHED) {
            release();
            return false;
        }
        return true;
    }

    private void release() {
        session = null;
        if (tickHandle != null) {
            tickHandle.run();
            tickHandle = null;
        }
    }
}
