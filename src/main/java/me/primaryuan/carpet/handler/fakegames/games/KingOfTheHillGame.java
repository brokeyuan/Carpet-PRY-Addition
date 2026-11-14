package me.primaryuan.carpet.handler.fakegames.games;

import me.primaryuan.carpet.handler.fakegames.FakeGameBoundary;
import me.primaryuan.carpet.handler.fakegames.GameMember;
import me.primaryuan.carpet.handler.fakegames.GameSession;
import me.primaryuan.carpet.handler.fakegames.SessionPhase;
import me.primaryuan.carpet.i18n.ServerI18n;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.List;

/**
 * 占点游戏：管理员/发起者设置 1~4 个点，支持单点固定、单点轮换、多点同时开启。
 * 每个点独立显示开启/争夺/得分状态；关闭的点不显示也不得分。独占每秒 +1 分，
 * 多人同时在场则争夺暂停得分。时限到按积分排名。
 *
 * <p>点位在准备阶段生成并校验地面、净空与场地范围；校验失败在准备页说明并阻止
 * 开局，不再回退到未经验证的中心高度。单点模式严格只使用一个点，多点同时模式
 * 分别显示每个点，个人 HUD 按所在点提示。</p>
 */
public final class KingOfTheHillGame implements me.primaryuan.carpet.handler.fakegames.GameLogic {

    private static final double ZONE_RADIUS = 4.0;
    private static final int SCORE_INTERVAL = 20;
    private static final int MARKER_INTERVAL = 10;

    private record Hill(BlockPos pos, int index) {}

    private final List<Hill> hills = new ArrayList<>();
    private String mode = "single";
    private int requested;
    private boolean hillIssue;
    private int activeIndex;
    private int rotateTicks;
    private int rotateLeft;
    private int timeLeft;
    private int scoreCounter;
    private int markerCounter;
    private int hudCooldown;

    @Override
    public void onPrepare(GameSession session) {
        mode = session.option("mode");
        requested = requestedCount(session);
        hills.clear();
        hillIssue = false;
        buildHills(session, requested);
    }

    @Override
    public Component prepareIssue(GameSession session) {
        if (hillIssue || hills.size() < requested) {
            return ServerI18n.tr("carpetprimaryuan.fakegames.koth.no_hills", requested);
        }
        return null;
    }

    @Override
    public void renderPreview(GameSession session) {
        markAll(session);
    }

    @Override
    public void onStart(GameSession session) {
        mode = session.option("mode");
        requested = requestedCount(session);
        if (hills.isEmpty() || hills.size() < requested) {
            buildHills(session, requested);
        }
        if (hills.isEmpty()) {
            session.cancel("cancel_no_hills");
            return;
        }
        rotateTicks = Math.max(10, session.intOption("rotate_seconds", 30)) * 20;
        rotateLeft = rotateTicks;
        activeIndex = 0;
        timeLeft = Math.max(30, session.intOption("duration", 180)) * 20;
        session.broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.koth.start",
                hills.size(), ServerI18n.tr("carpetprimaryuan.fakegames.koth.mode." + mode)
                        .getString(), timeLeft / 20));
        markAll(session);
    }

    private int requestedCount(GameSession session) {
        if ("simultaneous".equals(mode) || "rotate".equals(mode)) {
            return Math.max(1, Math.min(4, session.intOption("points", 1)));
        }
        // 单点固定：无论 points 配置多少都只使用一个点
        return 1;
    }

    private void buildHills(GameSession session, int count) {
        hills.clear();
        int[][] offsets = {{8, 0}, {-8, 0}, {0, 8}, {0, -8}};
        for (int i = 0; i < count; i++) {
            int x = session.center.getX() + offsets[i][0];
            int z = session.center.getZ() + offsets[i][1];
            int y = session.level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
            BlockPos pos = new BlockPos(x, y, z);
            if (!validHill(session, pos)) {
                hillIssue = true;
                continue;
            }
            hills.add(new Hill(pos, i));
        }
    }

    private boolean validHill(GameSession session, BlockPos pos) {
        if (!session.level.hasChunkAt(pos)) {
            return false;
        }
        if (session.area.finite() && !session.area.contains(pos.getX() + 0.5,
                pos.getY(), pos.getZ() + 0.5)) {
            return false;
        }
        BlockState ground = session.level.getBlockState(pos.below());
        if (ground.isAir() || !ground.getFluidState().isEmpty()) {
            return false;
        }
        return session.level.getBlockState(pos).isAir()
                && session.level.getBlockState(pos.above()).isAir();
    }

    @Override
    public void onTick(GameSession session) {
        timeLeft--;
        if (timeLeft <= 0) {
            timeUp(session);
            return;
        }
        if (!"simultaneous".equals(mode) && --rotateLeft <= 0) {
            rotateLeft = rotateTicks;
            int previous = activeIndex;
            activeIndex = (activeIndex + 1) % Math.max(1, hills.size());
            if (previous != activeIndex) {
                session.broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.koth.rotate",
                        activeIndex + 1, hills.size()));
            }
        }
        if (++markerCounter >= MARKER_INTERVAL) {
            markerCounter = 0;
            markAll(session);
        }
        if (++scoreCounter >= SCORE_INTERVAL) {
            scoreCounter = 0;
            awardPoints(session);
        }
        if (--hudCooldown <= 0) {
            hudCooldown = 20;
            updateHud(session);
        }
    }

    private boolean active(Hill hill) {
        if ("simultaneous".equals(mode)) {
            return true;
        }
        if (hills.isEmpty()) {
            return false;
        }
        return hills.get(Math.floorMod(activeIndex, hills.size())) == hill;
    }

    private void markAll(GameSession session) {
        for (Hill hill : hills) {
            if (!active(hill)) {
                continue;
            }
            double x = hill.pos.getX() + 0.5;
            double z = hill.pos.getZ() + 0.5;
            double y = hill.pos.getY();
            for (ServerPlayer player : session.activePlayers()) {
                int points = (int) (2 * Math.PI * ZONE_RADIUS / 2.0);
                for (int i = 0; i < points; i++) {
                    double angle = 2 * Math.PI * i / points;
                    FakeGameBoundary.sendTo(player, ParticleTypes.END_ROD,
                            x + ZONE_RADIUS * Math.cos(angle), y + 0.4,
                            z + ZONE_RADIUS * Math.sin(angle), 1, 0.02, 0.1, 0.02, 0.0);
                }
                FakeGameBoundary.sendTo(player, ParticleTypes.HAPPY_VILLAGER,
                        x, y + 1.2, z, 2, 0.2, 0.2, 0.2, 0.0);
            }
        }
    }

    /** 先确定本刻每个点的独占人数，再统一发分；争夺中的点暂停得分。 */
    private void awardPoints(GameSession session) {
        for (Hill hill : hills) {
            if (!active(hill)) {
                continue;
            }
            List<ServerPlayer> inside = new ArrayList<>();
            for (ServerPlayer player : session.activePlayers()) {
                if (inHill(player, hill)) {
                    inside.add(player);
                }
            }
            if (inside.size() == 1) {
                GameMember member = session.member(inside.get(0).getUUID());
                if (member != null) {
                    member.score++;
                }
            }
        }
    }

    private boolean inHill(ServerPlayer player, Hill hill) {
        double dx = player.getX() - (hill.pos.getX() + 0.5);
        double dz = player.getZ() - (hill.pos.getZ() + 0.5);
        return dx * dx + dz * dz <= ZONE_RADIUS * ZONE_RADIUS
                && Math.abs(player.getY() - hill.pos.getY()) <= 6.0;
    }

    private int insideCount(GameSession session, Hill hill) {
        int count = 0;
        for (ServerPlayer player : session.activePlayers()) {
            if (inHill(player, hill)) {
                count++;
            }
        }
        return count;
    }

    private void updateHud(GameSession session) {
        int seconds = timeLeft / 20;
        for (ServerPlayer player : session.activePlayers()) {
            GameMember member = session.member(player.getUUID());
            int score = member == null ? 0 : member.score;
            Hill current = currentHill(player);
            if (current == null) {
                FakeGameEffectsBar.send(player, ServerI18n.tr(
                        "carpetprimaryuan.fakegames.koth.hud_out", score, seconds, 0,
                        activeIndex + 1, hills.size()));
                continue;
            }
            int inside = insideCount(session, current);
            boolean contested = inside > 1;
            FakeGameEffectsBar.send(player, ServerI18n.tr(contested
                            ? "carpetprimaryuan.fakegames.koth.hud_contested"
                            : "carpetprimaryuan.fakegames.koth.hud_in",
                    score, seconds, inside, current.index + 1, hills.size()));
        }
    }

    private Hill currentHill(ServerPlayer player) {
        for (Hill hill : hills) {
            if (active(hill) && inHill(player, hill)) {
                return hill;
            }
        }
        return null;
    }

    private void timeUp(GameSession session) {
        if (session.phase == SessionPhase.RUNNING) {
            session.finishTop(null);
        }
    }

    @Override
    public void onPlayerLeave(GameSession session, java.util.UUID playerId, ServerPlayer player,
                              boolean eliminated) {
        if (session.phase == SessionPhase.RUNNING && session.activeCount() == 0) {
            session.finishDraw(ServerI18n.tr("carpetprimaryuan.fakegames.koth.draw"));
        }
    }

    @Override
    public void onEnd(GameSession session) {
        hills.clear();
    }

    /** 动作栏发送的轻量封装，避免每个玩法重复实现。 */
    private static final class FakeGameEffectsBar {
        static void send(ServerPlayer player, net.minecraft.network.chat.Component component) {
            me.primaryuan.carpet.handler.fakegames.FakeGameEffects.actionbar(player, component);
        }
    }
}
