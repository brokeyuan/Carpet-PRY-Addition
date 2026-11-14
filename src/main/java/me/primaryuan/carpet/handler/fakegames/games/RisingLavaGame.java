package me.primaryuan.carpet.handler.fakegames.games;

import me.primaryuan.carpet.handler.fakegames.FakeGameBoundary;
import me.primaryuan.carpet.handler.fakegames.GameSession;
import me.primaryuan.carpet.handler.fakegames.MemberState;
import me.primaryuan.carpet.handler.fakegames.SessionPhase;
import me.primaryuan.carpet.i18n.ServerI18n;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 岩浆上涨：液面从场地下方可控起始高度上涨，接触即虚拟淘汰。
 *
 * <p>两种显示共用同一液面判定：</p>
 * <ul>
 * <li>particles/flood：只向参与者发送液面粒子（局部弧段 + 玩家附近网格），不广播给局外玩家；</li>
 * <li>blocks：只向参与者发送假岩浆方块包，不调用 setBlock，不产生真实流动/燃烧/伤害；</li>
 * <li>假方块按玩家与当前维度分别记账，只恢复实际发过的坐标；清理时按当时真实世界方块
 * 状态回发，绝不覆盖正常建造变化。</li>
 * </ul>
 *
 * <p>节奏：基础匀速；持续无人被本玩法淘汰则逐步加速；有人被淘汰后恢复基础速度并
 * 重新计满一个完整上涨间隔。</p>
 */
public final class RisingLavaGame implements me.primaryuan.carpet.handler.fakegames.GameLogic {

    private static final int PARTICLE_INTERVAL = 10;
    private static final int FULL_RING_INTERVAL = 40;
    private static final int ACCELERATE_AFTER_TICKS = 20 * 20;
    private static final int MAX_BLOCKS_PER_PLAYER = 120;

    private double surfaceY;
    private double baseInterval;
    private double minInterval;
    private double interval;
    private String display = "particles";
    private boolean flood;
    private boolean accelerate;
    private double riseCounter;
    private int calmTicks;
    private int particleCounter;
    private int fullRingCounter;
    private int hudCooldown;
    /** 每名玩家实际收到的假方块；按玩家+当前维度记账，避免全局坐标回发给无关玩家。 */
    private final Map<UUID, Set<BlockPos>> fakeBlocks = new LinkedHashMap<>();
    private final Map<UUID, Integer> blockSurfaceY = new LinkedHashMap<>();
    private double previewSurfaceY = Double.NaN;

    @Override
    public void onPrepare(GameSession session) {
        flood = "flood".equals(session.option("display"));
        double min = Double.MAX_VALUE;
        for (ServerPlayer player : session.activePlayers()) {
            min = Math.min(min, player.getY());
        }
        int offset = Math.max(1, session.intOption("start_offset", 6));
        double start = (min == Double.MAX_VALUE ? session.center.getY() : Math.floor(min)) - offset;
        //#if MC >= 12103
        previewSurfaceY = Math.max(session.level.getMinY() + 1, start);
        //#else
        //$$ previewSurfaceY = Math.max(session.level.getMinBuildHeight() + 1, start);
        //#endif
    }

    @Override
    public void renderPreview(GameSession session) {
        if (!Double.isNaN(previewSurfaceY)) {
            renderSurface(session, previewSurfaceY, 0.35);
        }
    }

    @Override
    public void onStart(GameSession session) {
        display = session.option("display");
        flood = "flood".equals(display);
        accelerate = session.boolOption("accelerate", true);
        baseInterval = Math.max(1, session.intOption("rise_seconds", 5)) * 20.0;
        minInterval = Math.max(1, session.intOption("max_rise_seconds", 2)) * 20.0;
        if (minInterval > baseInterval) {
            minInterval = baseInterval;
        }
        interval = baseInterval;
        riseCounter = 0;
        calmTicks = 0;
        clearBlockState();
        double min = Double.MAX_VALUE;
        for (ServerPlayer player : session.activePlayers()) {
            min = Math.min(min, player.getY());
        }
        int offset = Math.max(1, session.intOption("start_offset", 6));
        double start = (min == Double.MAX_VALUE ? session.center.getY() : Math.floor(min)) - offset;
        //#if MC >= 12103
        surfaceY = Math.max(session.level.getMinY() + 1, start);
        //#else
        //$$ surfaceY = Math.max(session.level.getMinBuildHeight() + 1, start);
        //#endif
        session.broadcast(ServerI18n.tr(flood
                        ? "carpetprimaryuan.fakegames.lava.start_flood"
                        : "carpetprimaryuan.fakegames.lava.start",
                (int) surfaceY, (int) (baseInterval / 20)));
    }

    @Override
    public void onTick(GameSession session) {
        if (accelerate) {
            calmTicks++;
            if (calmTicks >= ACCELERATE_AFTER_TICKS && interval > minInterval) {
                calmTicks = 0;
                interval = Math.max(minInterval, interval * 0.85);
                session.broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.lava.accelerate",
                        interval / 20.0));
            }
        }
        riseCounter++;
        if (riseCounter >= interval) {
            riseCounter = 0;
            surfaceY += 1;
        }
        List<ServerPlayer> violators = new ArrayList<>();
        for (ServerPlayer player : session.activePlayers()) {
            if (player.getY() < surfaceY + 0.1) {
                violators.add(player);
            }
        }
        if (!violators.isEmpty()) {
            session.eliminateBatch(violators, "carpetprimaryuan.fakegames.reason.lava");
            if (session.phase != SessionPhase.RUNNING) {
                return;
            }
            resetSpeed(session);
        }
        if (++particleCounter >= PARTICLE_INTERVAL) {
            particleCounter = 0;
            renderNearPlayers(session);
        }
        if (++fullRingCounter >= FULL_RING_INTERVAL) {
            fullRingCounter = 0;
            renderRing(session);
        }
        if ("blocks".equals(display) && session.phaseTicks % 10 == 0) {
            renderFakeBlocks(session);
        }
        if (--hudCooldown <= 0) {
            hudCooldown = 20;
            session.actionbarActive(ServerI18n.tr("carpetprimaryuan.fakegames.lava.hud",
                    (int) surfaceY, interval / 20.0));
        }
    }

    private void resetSpeed(GameSession session) {
        interval = baseInterval;
        calmTicks = 0;
        // 恢复基础速度后重新计满一个完整间隔，不能沿用已经累计的上涨计数提前上涨
        riseCounter = 0;
        session.broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.lava.reset_speed"));
    }

    /** 局部液面：每名参与者附近 5x5 网格 + 朝向边界的一段弧，只发给本人。 */
    private void renderNearPlayers(GameSession session) {
        renderSurface(session, surfaceY, 0.15);
    }

    private void renderSurface(GameSession session, double y, double lift) {
        double particleY = y + lift;
        ParticleOptions particle = flood ? ParticleTypes.FALLING_WATER : ParticleTypes.LARGE_SMOKE;
        ParticleOptions accent = flood ? ParticleTypes.BUBBLE : ParticleTypes.LAVA;
        for (ServerPlayer player : session.activePlayers()) {
            if (player.level() != session.level) {
                continue;
            }
            int bx = player.getBlockX();
            int bz = player.getBlockZ();
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if ((dx + dz) % 2 == 0) {
                        send(player, particle, bx + dx + 0.5, particleY, bz + dz + 0.5,
                                1, 0.05, 0.02, 0.05, 0.0);
                    }
                }
            }
            if (!session.area.finite()) {
                continue;
            }
            double direction = Math.atan2(player.getZ() - session.area.centerZ(),
                    player.getX() - session.area.centerX());
            double halfArc = Math.min(Math.PI, 14.0 / Math.max(8.0, session.area.radius()));
            double step = 2.0 / Math.max(8.0, session.area.radius());
            for (double angle = direction - halfArc; angle <= direction + halfArc; angle += step) {
                double x = session.area.centerX() + session.area.radius() * Math.cos(angle);
                double z = session.area.centerZ() + session.area.radius() * Math.sin(angle);
                send(player, accent, x, particleY, z, 1, 0.1, 0.05, 0.1, 0.0);
            }
        }
    }

    /** 整圈液面（低频、受预算限制）：只发给参与者，每 2 格一个粒子。 */
    private void renderRing(GameSession session) {
        if (!session.area.finite()) {
            return;
        }
        int points = Math.max(16, (int) (2 * Math.PI * session.area.radius() / 2.0));
        ParticleOptions particle = flood ? ParticleTypes.FALLING_WATER : ParticleTypes.LARGE_SMOKE;
        for (ServerPlayer player : session.activePlayers()) {
            if (player.level() != session.level) {
                continue;
            }
            for (int i = 0; i < points; i++) {
                double angle = 2 * Math.PI * i / points;
                send(player, particle,
                        session.area.centerX() + session.area.radius() * Math.cos(angle),
                        surfaceY + 0.15,
                        session.area.centerZ() + session.area.radius() * Math.sin(angle),
                        1, 0.05, 0.02, 0.05, 0.0);
            }
        }
    }

    /** 假岩浆方块：仅发包给参与者，每名玩家附近最多 120 个位置，跳过非空气真实方块。 */
    private void renderFakeBlocks(GameSession session) {
        int y = (int) Math.floor(surfaceY);
        BlockState lava = (flood ? Blocks.WATER : Blocks.LAVA).defaultBlockState();
        Set<UUID> online = new LinkedHashSet<>();
        for (ServerPlayer player : session.activePlayers()) {
            if (player.level() != session.level) {
                continue;
            }
            online.add(player.getUUID());
            Integer previousY = blockSurfaceY.get(player.getUUID());
            if (previousY != null && previousY != y) {
                restoreFor(session, player);
            }
            Set<BlockPos> sent = fakeBlocks.computeIfAbsent(player.getUUID(),
                    ignored -> new LinkedHashSet<>());
            int bx = player.getBlockX();
            int bz = player.getBlockZ();
            int count = sent.size();
            for (int radius = 1; radius <= 6 && count < MAX_BLOCKS_PER_PLAYER; radius++) {
                for (int dx = -radius; dx <= radius && count < MAX_BLOCKS_PER_PLAYER; dx++) {
                    for (int dz = -radius; dz <= radius && count < MAX_BLOCKS_PER_PLAYER; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                            continue;
                        }
                        int x = bx + dx;
                        int z = bz + dz;
                        if (!withinArea(session, x, z)) {
                            continue;
                        }
                        BlockPos pos = new BlockPos(x, y, z);
                        if (sent.contains(pos) || !session.level.hasChunkAt(pos)) {
                            continue;
                        }
                        BlockState real = session.level.getBlockState(pos);
                        if (!real.isAir()) {
                            continue;
                        }
                        player.connection.send(new ClientboundBlockUpdatePacket(pos, lava));
                        sent.add(pos);
                        count++;
                    }
                }
            }
            blockSurfaceY.put(player.getUUID(), y);
        }
        // 已不在有效成员中的玩家立即恢复并清理，避免下 tick 继续持有旧块
        for (UUID id : new ArrayList<>(fakeBlocks.keySet())) {
            if (online.contains(id)) {
                continue;
            }
            ServerPlayer player = session.player(id);
            if (player != null) {
                restoreFor(session, player);
            } else {
                fakeBlocks.remove(id);
                blockSurfaceY.remove(id);
            }
        }
    }

    private boolean withinArea(GameSession session, int x, int z) {
        if (!session.area.finite()) {
            return true;
        }
        // 只看水平范围：液面起始高度可能低于预设 minY，不能用三维包含判定过滤假方块
        if (session.area.shape() == me.primaryuan.carpet.handler.fakegames.GameArea.Shape.RECT) {
            return x >= session.area.minX() && x <= session.area.maxX()
                    && z >= session.area.minZ() && z <= session.area.maxZ();
        }
        double dx = x + 0.5 - session.area.centerX();
        double dz = z + 0.5 - session.area.centerZ();
        return dx * dx + dz * dz <= session.area.radius() * session.area.radius();
    }

    /** 把指定玩家看到的假方块恢复为当时真实状态，并只清掉该玩家的记账。 */
    private void restoreFor(GameSession session, ServerPlayer player) {
        Set<BlockPos> sent = fakeBlocks.remove(player.getUUID());
        blockSurfaceY.remove(player.getUUID());
        if (sent == null || player.connection == null || player.hasDisconnected()) {
            return;
        }
        for (BlockPos pos : sent) {
            if (!session.level.hasChunkAt(pos)) {
                continue;
            }
            player.connection.send(new ClientboundBlockUpdatePacket(pos,
                    session.level.getBlockState(pos)));
        }
    }

    private void restoreAll(GameSession session) {
        for (UUID id : new ArrayList<>(fakeBlocks.keySet())) {
            ServerPlayer player = session.player(id);
            if (player != null) {
                restoreFor(session, player);
            }
        }
        // 离线成员只清记账（transient 客户端状态在重连后自然消失）
        for (MemberState state : List.of(MemberState.ACTIVE, MemberState.ELIMINATED)) {
            for (ServerPlayer player : session.players(state)) {
                restoreFor(session, player);
            }
        }
        clearBlockState();
    }

    private void clearBlockState() {
        fakeBlocks.clear();
        blockSurfaceY.clear();
    }

    @Override
    public void onPlayerLeave(GameSession session, java.util.UUID playerId, ServerPlayer player,
                              boolean eliminated) {
        // 先恢复该玩家客户端上的假方块；其它玩家仍需要看到液面，不整体清理
        if (player != null) {
            restoreFor(session, player);
        } else {
            fakeBlocks.remove(playerId);
            blockSurfaceY.remove(playerId);
        }
        if (eliminated) {
            resetSpeed(session);
        }
    }

    @Override
    public void onEnd(GameSession session) {
        restoreAll(session);
    }

    private void send(ServerPlayer player, ParticleOptions particle,
                      double x, double y, double z, int count,
                      double dx, double dy, double dz, double speed) {
        FakeGameBoundary.sendTo(player, particle, x, y, z, count, dx, dy, dz, speed);
    }
}
