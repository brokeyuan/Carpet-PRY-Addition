package me.primaryuan.carpet.handler.fakegames.games;

import me.primaryuan.carpet.handler.fakegames.FakeGameEffects;
import me.primaryuan.carpet.handler.fakegames.GameMember;
import me.primaryuan.carpet.handler.fakegames.GameSession;
import me.primaryuan.carpet.handler.fakegames.MemberState;
import me.primaryuan.carpet.handler.fakegames.SessionPhase;
import me.primaryuan.carpet.i18n.ServerI18n;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 贪吃蛇：区域内随机出现无主假人食物；玩家持续行走，停留超过容错时间出局。
 * 碰到食物后它加入尾巴，尾巴沿玩家历史路线依次前进（不使用寻路，不会抄近路）。
 * 撞到自己的尾巴或其他玩家尾巴出局；出局后尾巴停在原地变回无主假人。
 *
 * <p>表现使用纯数据包幻影玩家（不进 PlayerList、不创建实体/物品），只发送给本局
 * 在线成员；所有幻影与历史路径都有上限，并在退出、淘汰、取消、结束、掉线时清理。</p>
 *
 * <p>每 tick 先统一采样全部存活玩家，再批量判定静止、食物与碰撞；同刻多人接触
 * 同一食物只产生一个归属，同刻碰撞按完整批次结算，已淘汰玩家不会继续吃食物或
 * 被判定获胜。</p>
 */
public final class SnakeGame implements me.primaryuan.carpet.handler.fakegames.GameLogic {

    private static final int HISTORY_LIMIT = 300;
    private static final int TAIL_DELAY_TICKS = 4;
    private static final int COLLISION_GRACE = 20;
    private static final double FOOD_PICKUP = 1.6;
    private static final double TAIL_COLLISION = 0.9;
    private static final int STILL_LIMIT_TICKS = 60;
    /** 逻辑上限：8 人 × 30 节尾巴 + 16 份食物，幻影预算与逻辑数量一致 */
    private static final int MAX_VISUALS = 8 * 30 + 16;

    private static final class Food {
        final Vec3 pos;
        SnakePhantomVisual visual;

        Food(Vec3 pos) {
            this.pos = pos;
        }
    }

    private static final class TailNode {
        final SnakePhantomVisual visual;
        Vec3 pos;

        TailNode(SnakePhantomVisual visual, Vec3 pos) {
            this.visual = visual;
            this.pos = pos;
        }
    }

    private static final class SnakePlayer {
        final Deque<Vec3> history = new ArrayDeque<>();
        final Deque<TailNode> tail = new ArrayDeque<>();
        int grace;
    }

    private final List<Food> foods = new ArrayList<>();
    private final Map<UUID, SnakePlayer> snakes = new LinkedHashMap<>();
    private final StillnessTracker stillness = new StillnessTracker(0.02, STILL_LIMIT_TICKS, 0.10);
    private int maxLength = 20;
    private int foodTarget = 12;
    private int tailDelay = TAIL_DELAY_TICKS;
    private int visualCount;
    private int timeLeft;
    private int hudCooldown;

    @Override
    public void onStart(GameSession session) {
        maxLength = Math.max(5, session.intOption("max_length", 20));
        foodTarget = Math.max(4, session.intOption("food_count", 12));
        // 快速模式让尾巴更紧凑，尾巴仍沿真实路径前进
        tailDelay = "fast".equals(session.option("speed")) ? 3 : TAIL_DELAY_TICKS;
        timeLeft = 20 * 300;
        clearAll();
        for (ServerPlayer player : session.activePlayers()) {
            SnakePlayer snake = new SnakePlayer();
            snakes.put(player.getUUID(), snake);
            for (int i = 0; i < 4; i++) {
                snake.history.addLast(player.position());
            }
        }
        for (int i = 0; i < foodTarget; i++) {
            spawnFood(session);
        }
        session.broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.snake.start",
                foodTarget, maxLength, STILL_LIMIT_TICKS / 20));
    }

    @Override
    public void onTick(GameSession session) {
        if (--timeLeft <= 0) {
            timeUp(session);
            return;
        }
        // 1. 统一采样：历史路径、尾巴与静止判定都基于本 tick 的完整快照
        List<ServerPlayer> active = session.activePlayers();
        List<ServerPlayer> still = new ArrayList<>();
        for (ServerPlayer player : active) {
            SnakePlayer snake = snakes.get(player.getUUID());
            if (snake == null) {
                continue;
            }
            if (snake.grace > 0) {
                snake.grace--;
            }
            snake.history.addFirst(player.position());
            while (snake.history.size() > HISTORY_LIMIT) {
                snake.history.removeLast();
            }
            boolean eligible = player.onGround() && !player.isPassenger()
                    && !player.isInWater() && !player.isInLava();
            if (stillness.update(player.getUUID(), player.position(), eligible)) {
                still.add(player);
            }
        }
        if (!still.isEmpty()) {
            session.eliminateBatch(still, "carpetprimaryuan.fakegames.reason.snake_still");
            if (session.phase != SessionPhase.RUNNING) {
                return;
            }
            active = session.activePlayers();
        }
        // 2. 更新尾巴位置
        for (ServerPlayer player : active) {
            SnakePlayer snake = snakes.get(player.getUUID());
            if (snake != null) {
                updateTail(snake);
            }
        }
        // 3. 同一食物只归属一名玩家：距离最近优先，等距按 UUID 稳定排序
        Map<Food, ServerPlayer> claims = new LinkedHashMap<>();
        for (Food food : foods) {
            ServerPlayer winner = null;
            double best = Double.MAX_VALUE;
            for (ServerPlayer player : active) {
                double distance = player.position().distanceToSqr(food.pos);
                if (distance > FOOD_PICKUP * FOOD_PICKUP) {
                    continue;
                }
                if (distance < best - 1.0E-9 || (Math.abs(distance - best) <= 1.0E-9
                        && winner != null && player.getUUID().toString()
                        .compareTo(winner.getUUID().toString()) < 0)) {
                    best = distance;
                    winner = player;
                }
            }
            if (winner != null) {
                claims.put(food, winner);
            }
        }
        for (Map.Entry<Food, ServerPlayer> claim : claims.entrySet()) {
            if (session.phase != SessionPhase.RUNNING) {
                return;
            }
            Food food = claim.getKey();
            ServerPlayer player = claim.getValue();
            SnakePlayer snake = snakes.get(player.getUUID());
            if (snake == null || !foods.remove(food)) {
                continue;
            }
            despawnVisual(food.visual);
            addTailNode(session, snake, food.pos);
            spawnFood(session);
            session.broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.snake.eat",
                    player.getName().getString(), snake.tail.size(), maxLength));
        }
        // 4. 完整批次碰撞：先收集全部违规者，再统一淘汰
        List<ServerPlayer> collided = new ArrayList<>();
        for (ServerPlayer player : active) {
            SnakePlayer snake = snakes.get(player.getUUID());
            if (snake == null || snake.grace > 0) {
                continue;
            }
            if (tailCollisionReason(player, snake)) {
                collided.add(player);
            }
        }
        if (!collided.isEmpty()) {
            session.eliminateBatch(collided, "carpetprimaryuan.fakegames.reason.snake_tail");
            if (session.phase != SessionPhase.RUNNING) {
                return;
            }
        }
        tickVisuals(session);
        if (--hudCooldown <= 0) {
            hudCooldown = 20;
            sendHud(session);
        }
    }

    /** 幻影只发给本局在线成员，视觉对象本身不参与碰撞/收集。 */
    private void tickVisuals(GameSession session) {
        List<ServerPlayer> audience = audience(session);
        for (Food food : foods) {
            if (food.visual != null) {
                food.visual.tick(audience, food.pos, 0.0f, 0.0f);
            }
        }
        for (Map.Entry<UUID, SnakePlayer> entry : snakes.entrySet()) {
            ServerPlayer player = session.player(entry.getKey());
            float yaw = player == null ? 0.0f : player.getYRot();
            for (TailNode node : entry.getValue().tail) {
                if (node.visual != null) {
                    node.visual.tick(audience, node.pos, yaw, 0.0f);
                }
            }
        }
    }

    private List<ServerPlayer> audience(GameSession session) {
        List<ServerPlayer> result = new ArrayList<>();
        for (GameMember member : session.allMembers()) {
            if (member.state != MemberState.ACTIVE && member.state != MemberState.ELIMINATED) {
                continue;
            }
            ServerPlayer player = session.player(member.id);
            if (player != null && player.level() == session.level) {
                result.add(player);
            }
        }
        return result;
    }

    /** 尾巴节点取历史路径中按固定延迟的点，沿玩家真实路线前进。 */
    private void updateTail(SnakePlayer snake) {
        List<Vec3> path = new ArrayList<>(snake.history);
        int index = 0;
        for (TailNode node : snake.tail) {
            int wanted = Math.min(path.size() - 1, (index + 1) * tailDelay);
            if (wanted >= 0 && wanted < path.size()) {
                node.pos = path.get(wanted);
            }
            index++;
        }
    }

    private void addTailNode(GameSession session, SnakePlayer snake, Vec3 pos) {
        if (snake.tail.size() >= maxLength) {
            return;
        }
        SnakePhantomVisual visual = newVisual(session, pos);
        snake.tail.addLast(new TailNode(visual, pos));
        snake.grace = COLLISION_GRACE;
    }

    /** 本 tick 是否撞到自己的尾巴或其他人的尾巴。 */
    private boolean tailCollisionReason(ServerPlayer player, SnakePlayer snake) {
        // 跳过最近两节，避免刚收集/转弯时误判
        int skip = 2;
        for (TailNode node : snake.tail) {
            if (skip-- > 0) {
                continue;
            }
            if (player.position().distanceToSqr(node.pos) <= TAIL_COLLISION * TAIL_COLLISION) {
                return true;
            }
        }
        for (Map.Entry<UUID, SnakePlayer> entry : snakes.entrySet()) {
            if (entry.getKey().equals(player.getUUID())) {
                continue;
            }
            int skipOther = 1;
            for (TailNode node : entry.getValue().tail) {
                if (skipOther-- > 0) {
                    continue;
                }
                if (player.position().distanceToSqr(node.pos) <= TAIL_COLLISION * TAIL_COLLISION) {
                    return true;
                }
            }
        }
        return false;
    }

    private void spawnFood(GameSession session) {
        if (foods.size() >= foodTarget) {
            return;
        }
        for (int attempt = 0; attempt < 40; attempt++) {
            double angle = session.level.getRandom().nextDouble() * Math.PI * 2;
            double distance = 4 + session.level.getRandom().nextDouble()
                    * Math.max(4.0, session.radius - 6.0);
            int x = (int) Math.round(session.center.getX() + 0.5 + Math.cos(angle) * distance);
            int z = (int) Math.round(session.center.getZ() + 0.5 + Math.sin(angle) * distance);
            if (!session.level.hasChunkAt(new BlockPos(x, session.center.getY(), z))) {
                continue;
            }
            int y = session.level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
            BlockPos pos = new BlockPos(x, y, z);
            BlockState ground = session.level.getBlockState(pos.below());
            if (ground.isAir() || !ground.getFluidState().isEmpty()) {
                continue;
            }
            Vec3 location = new Vec3(x + 0.5, y + 0.2, z + 0.5);
            boolean tooClose = false;
            for (Food other : foods) {
                if (other.pos.distanceToSqr(location) < 4.0) {
                    tooClose = true;
                    break;
                }
            }
            if (tooClose) {
                continue;
            }
            Food food = new Food(location);
            food.visual = newVisual(session, location);
            foods.add(food);
            return;
        }
    }

    /** 创建纯数据包幻影；达到对象上限时返回 null，碰撞仍由内部数据负责。 */
    private SnakePhantomVisual newVisual(GameSession session, Vec3 pos) {
        if (visualCount >= MAX_VISUALS) {
            return null;
        }
        visualCount++;
        return new SnakePhantomVisual(pos);
    }

    private void despawnVisual(SnakePhantomVisual visual) {
        if (visual != null && !visual.isDespawned()) {
            visual.despawn();
            visualCount = Math.max(0, visualCount - 1);
        }
    }

    private void sendHud(GameSession session) {
        for (ServerPlayer player : session.activePlayers()) {
            SnakePlayer snake = snakes.get(player.getUUID());
            if (snake == null) {
                continue;
            }
            GameMember member = session.member(player.getUUID());
            FakeGameEffects.actionbar(player,
                    ServerI18n.tr("carpetprimaryuan.fakegames.snake.hud",
                            snake.tail.size(), maxLength, timeLeft / 20,
                            member == null ? 0 : member.score));
        }
    }

    private void timeUp(GameSession session) {
        int best = -1;
        UUID bestId = null;
        boolean tie = false;
        for (ServerPlayer player : session.activePlayers()) {
            SnakePlayer snake = snakes.get(player.getUUID());
            int score = snake == null ? 0 : snake.tail.size();
            GameMember member = session.member(player.getUUID());
            if (member != null) {
                member.score = score;
            }
            if (score > best) {
                best = score;
                bestId = player.getUUID();
                tie = false;
            } else if (score == best) {
                tie = true;
            }
        }
        if (bestId == null || tie) {
            session.finishDraw(ServerI18n.tr("carpetprimaryuan.fakegames.snake.draw"));
        } else {
            session.finish(bestId);
        }
    }

    @Override
    public void onPlayerLeave(GameSession session, UUID playerId, ServerPlayer player, boolean eliminated) {
        // 先清理该玩家客户端上的所有幻影；结束后再由其他观众继续看到无主目标
        for (Food food : foods) {
            if (food.visual != null) {
                food.visual.forget(player);
            }
        }
        for (SnakePlayer other : snakes.values()) {
            for (TailNode node : other.tail) {
                if (node.visual != null) {
                    node.visual.forget(player);
                }
            }
        }
        SnakePlayer snake = snakes.remove(playerId);
        if (snake == null) {
            return;
        }
        stillness.remove(playerId);
        // 出局时冻结长度作为成绩，退出/淘汰后不再变化
        GameMember member = session.member(playerId);
        if (member != null) {
            member.score = Math.max(member.score, snake.tail.size());
        }
        // 尾巴停在原地，复用幻影直接转为无主目标，不产生/删除真实实体
        for (TailNode node : snake.tail) {
            if (foods.size() < foodTarget) {
                Food food = new Food(node.pos);
                food.visual = node.visual;
                foods.add(food);
            } else {
                despawnVisual(node.visual);
            }
        }
        snake.tail.clear();
        if (session.phase == SessionPhase.RUNNING && session.activeCount() <= 1) {
            // 只从仍有效的成员中选胜者，已淘汰/已退出成员不能获胜
            List<ServerPlayer> left = session.activePlayers();
            if (left.isEmpty()) {
                session.finishDraw(ServerI18n.tr("carpetprimaryuan.fakegames.snake.draw"));
            } else if (left.size() == 1) {
                session.finish(left.get(0).getUUID());
            }
        }
    }

    @Override
    public void onEnd(GameSession session) {
        clearAll();
    }

    private void clearAll() {
        for (Food food : foods) {
            despawnVisual(food.visual);
        }
        foods.clear();
        for (SnakePlayer snake : snakes.values()) {
            for (TailNode node : snake.tail) {
                despawnVisual(node.visual);
            }
            snake.tail.clear();
            snake.history.clear();
        }
        snakes.clear();
        stillness.clear();
        visualCount = 0;
    }
}
