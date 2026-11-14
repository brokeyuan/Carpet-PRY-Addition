package me.primaryuan.carpet.handler.fakegames.games;

import me.primaryuan.carpet.handler.fakegames.FakeGameBoundary;
import me.primaryuan.carpet.handler.fakegames.FakeGameEffects;
import me.primaryuan.carpet.handler.fakegames.GameMember;
import me.primaryuan.carpet.handler.fakegames.GameSession;
import me.primaryuan.carpet.handler.fakegames.SessionPhase;
import me.primaryuan.carpet.i18n.ServerI18n;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 射击训练与多人比靶：准星瞄准，原版换手键发射。
 *
 * <p>换手动作由服务端 packet 入口直接接收（不比较主副手物品），因此空手、两手相同物品
 * 也能发射；动作在有效射击局内被消费，不会真正交换双手，也不会在冷却期间恢复原版换手。
 * 射线比较墙面与球面的首次交点，球靶显示半径与命中半径一致。固定球一枪消失、换点补位；
 * 移动球从轨迹起点开始平滑移动，同一次出现只计一次。发射始终绘制粒子射线。</p>
 *
 * <p>赛制：训练/抢靶按限时积分；速度赛按目标数与用时；准确度赛按固定发数比较命中。
 * 所有模式都有最长时间，速度/准确度超时按已命中数结算，未完成者不授予胜场。速度、
 * 准确度与训练使用各自独立的球靶池（相同目标序列），抢靶才共享目标。成绩在退出时保留。</p>
 */
public final class ShootingGame implements me.primaryuan.carpet.handler.fakegames.GameLogic {

    private static final double MAX_RANGE = 48.0;
    private static final int FIRE_COOLDOWN = 5;
    private static final int RESPAWN_TICKS = 20;
    private static final int FIXED_RENDER_INTERVAL = 10;
    private static final int MOVING_RENDER_INTERVAL = 2;
    private static final double RAY_STEP = 1.25;
    private static final int RAY_LIMIT = 40;

    private enum Weapon {
        PISTOL(8, ParticleTypes.CRIT),
        RIFLE(4, ParticleTypes.END_ROD),
        PARTICLE(16, ParticleTypes.FIREWORK);

        final int cooldown;
        final ParticleOptions rayParticle;

        Weapon(int cooldown, ParticleOptions rayParticle) {
            this.cooldown = cooldown;
            this.rayParticle = rayParticle;
        }
    }

    /** 一个目标的一次出现；同一目标的不同出现组成变体，保证换点后仍可验证。 */
    private record TargetSpec(boolean moving, Vec3 a, Vec3 b, double radius) {}

    private static final class Target {
        final boolean moving;
        final double radius;
        final List<TargetSpec> variants;
        int variantIndex;
        Vec3 a;
        Vec3 b;
        Vec3 pos;
        double phase;
        int respawnLeft;

        Target(TargetSpec spec, List<TargetSpec> variants) {
            this.moving = spec.moving();
            this.radius = spec.radius();
            this.variants = variants.isEmpty() ? List.of(spec) : List.copyOf(variants);
            this.variantIndex = 0;
            apply(spec);
        }

        void apply(TargetSpec spec) {
            this.a = spec.a();
            this.b = spec.b();
            this.pos = spec.a();
            // 初始 t=0，与初始显示位置一致；否则首次更新会跳到轨迹中点
            this.phase = -Math.PI / 2.0;
        }

        boolean active() {
            return respawnLeft <= 0;
        }

        boolean nextVariant() {
            if (variants.size() <= 1) {
                return false;
            }
            variantIndex = (variantIndex + 1) % variants.size();
            apply(variants.get(variantIndex));
            return true;
        }
    }

    private static final class Shooter {
        int shots;
        int hits;
        int score;
        int cooldown;
        int completedAt;
        boolean settled;

        void reset() {
            shots = 0;
            hits = 0;
            score = 0;
            cooldown = 0;
            completedAt = 0;
            settled = false;
        }
    }

    /** 准备阶段生成的目标序列模板；所有个人赛玩家拿到同一份。 */
    private final List<List<TargetSpec>> template = new ArrayList<>();
    private final List<Target> sharedTargets = new ArrayList<>();
    private final Map<UUID, List<Target>> personalTargets = new LinkedHashMap<>();
    private final Map<UUID, Shooter> shooters = new LinkedHashMap<>();
    private String mode = "training";
    private Weapon weapon = Weapon.RIFLE;
    private double targetRadius = 0.75;
    private int speedGoal = 10;
    private int shotLimit = 20;
    private int timeLeft;
    private int targetCounter;
    private int hudCooldown;

    @Override
    public void onPrepare(GameSession session) {
        mode = session.option("mode");
        targetRadius = readRadius(session);
        template.clear();
        template.addAll(buildTemplate(session, session.option("targets"), targetRadius));
    }

    @Override
    public Component prepareIssue(GameSession session) {
        return template.isEmpty()
                ? ServerI18n.tr("carpetprimaryuan.fakegames.shooting.no_targets") : null;
    }

    @Override
    public void renderPreview(GameSession session) {
        for (ServerPlayer player : session.activePlayers()) {
            for (List<TargetSpec> variants : template) {
                if (variants.isEmpty()) {
                    continue;
                }
                TargetSpec spec = variants.get(0);
                renderSphere(player, spec.a(), spec.radius());
            }
        }
    }

    @Override
    public void onStart(GameSession session) {
        mode = session.option("mode");
        weapon = parseWeapon(session.option("weapon"));
        targetRadius = readRadius(session);
        speedGoal = Math.max(1, session.intOption("target_count", 10));
        shotLimit = Math.max(1, session.intOption("shots", 20));
        // 速度/准确度也有最长时间，避免有人不开枪时永久占场
        timeLeft = Math.max(20, session.intOption("duration", 60)) * 20;
        shooters.clear();
        sharedTargets.clear();
        personalTargets.clear();
        for (ServerPlayer player : session.activePlayers()) {
            shooters.put(player.getUUID(), new Shooter());
        }
        if (template.isEmpty()) {
            template.addAll(buildTemplate(session, session.option("targets"), targetRadius));
        }
        if (!personalTargetsFor(mode)) {
            sharedTargets.addAll(cloneTemplate());
        } else {
            for (ServerPlayer player : session.activePlayers()) {
                personalTargets.put(player.getUUID(), cloneTemplate());
            }
        }
        String startKey = switch (mode) {
            case "speed" -> "carpetprimaryuan.fakegames.shooting.start_speed";
            case "accuracy" -> "carpetprimaryuan.fakegames.shooting.start_accuracy";
            default -> "carpetprimaryuan.fakegames.shooting.start";
        };
        int amount = "speed".equals(mode) ? speedGoal
                : "accuracy".equals(mode) ? shotLimit : timeLeft / 20;
        session.broadcast(ServerI18n.tr(startKey,
                ServerI18n.tr("carpetprimaryuan.fakegames.shooting.mode." + mode).getString(),
                amount,
                ServerI18n.tr("carpetprimaryuan.fakegames.shooting.fire_hint").getString()));
        renderAll(session);
    }

    private double readRadius(GameSession session) {
        return radiusFor(session.doubleOption("target_size", 1.5));
    }

    /** 设置项是最小 1 格直径；半径 0.5~1.5，显示与命中共用。 */
    static double radiusFor(double diameter) {
        return Math.max(0.5, Math.min(1.5, diameter / 2.0));
    }

    /** 训练/速度/准确度使用个人目标池；只有抢靶共享目标。 */
    static boolean personalTargetsFor(String mode) {
        return !"versus".equals(mode);
    }

    static int weaponCooldown(String weaponId) {
        return parseWeaponStatic(weaponId).cooldown;
    }

    private Weapon parseWeapon(String value) {
        return parseWeaponStatic(value);
    }

    private static Weapon parseWeaponStatic(String value) {
        try {
            return Weapon.valueOf(value == null ? "RIFLE" : value.toUpperCase(java.util.Locale.ROOT));
        } catch (RuntimeException e) {
            return Weapon.RIFLE;
        }
    }

    private List<Target> cloneTemplate() {
        List<Target> result = new ArrayList<>();
        for (List<TargetSpec> variants : template) {
            if (variants.isEmpty()) {
                continue;
            }
            result.add(new Target(variants.get(0), variants));
        }
        return result;
    }

    private List<Target> listFor(ServerPlayer player) {
        return personalTargetsFor(mode)
                ? personalTargets.getOrDefault(player.getUUID(), List.of())
                : sharedTargets;
    }

    private List<List<Target>> activeLists() {
        if (!personalTargetsFor(mode)) {
            return sharedTargets.isEmpty() ? List.of() : List.of(sharedTargets);
        }
        return new ArrayList<>(personalTargets.values());
    }

    private List<List<TargetSpec>> buildTemplate(GameSession session, String setting, double radius) {
        List<List<TargetSpec>> result = new ArrayList<>();
        boolean fixed = !"moving".equals(setting);
        boolean moving = !"fixed".equals(setting);
        int fixedCount = fixed ? 4 : 0;
        int movingCount = moving ? 2 : 0;
        for (int i = 0; i < fixedCount; i++) {
            double angle = Math.PI * 2 * i / Math.max(1, fixedCount);
            Vec3 pos = surfaceTarget(session, angle, 10 + i * 2);
            List<TargetSpec> variants = fixedVariants(session, pos, radius);
            if (!variants.isEmpty()) {
                result.add(variants);
            }
        }
        for (int i = 0; i < movingCount; i++) {
            double angle = Math.PI * 2 * i / Math.max(1, movingCount) + 0.5;
            Vec3 a = surfaceTarget(session, angle, 14);
            Vec3 b = surfaceTarget(session, angle + 0.8, 14);
            List<TargetSpec> variants = movingVariants(session, a, b, radius);
            if (!variants.isEmpty()) {
                result.add(variants);
            }
        }
        if (result.isEmpty()) {
            Vec3 fallback = Vec3.atCenterOf(session.center).add(0, 2, 8);
            if (validTarget(session, fallback)) {
                result.add(List.of(new TargetSpec(false, fallback, fallback, radius)));
            }
        }
        return result;
    }

    private List<TargetSpec> fixedVariants(GameSession session, Vec3 first, double radius) {
        List<TargetSpec> variants = new ArrayList<>();
        if (validTarget(session, first)) {
            variants.add(new TargetSpec(false, first, first, radius));
        }
        for (int attempt = 0; attempt < 8 && variants.size() < 3; attempt++) {
            double angle = session.level.getRandom().nextDouble() * Math.PI * 2;
            double distance = 8 + session.level.getRandom().nextDouble()
                    * Math.max(6.0, session.radius - 12.0);
            Vec3 candidate = surfaceTarget(session, angle, distance);
            if (!validTarget(session, candidate)) {
                continue;
            }
            boolean duplicate = false;
            for (TargetSpec spec : variants) {
                if (spec.a().distanceToSqr(candidate) < 4.0) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                variants.add(new TargetSpec(false, candidate, candidate, radius));
            }
        }
        return variants;
    }

    private List<TargetSpec> movingVariants(GameSession session, Vec3 a, Vec3 b, double radius) {
        List<TargetSpec> variants = new ArrayList<>();
        if (validTarget(session, a) && validTarget(session, b) && clearPath(session, a, b)) {
            variants.add(new TargetSpec(true, a, b, radius));
        }
        for (int attempt = 0; attempt < 12 && variants.size() < 3; attempt++) {
            double angle = session.level.getRandom().nextDouble() * Math.PI * 2;
            double distance = 12 + session.level.getRandom().nextDouble()
                    * Math.max(4.0, session.radius - 16.0);
            Vec3 start = surfaceTarget(session, angle, distance);
            Vec3 end = surfaceTarget(session, angle + 0.7, distance);
            if (!validTarget(session, start) || !validTarget(session, end)
                    || !clearPath(session, start, end)) {
                continue;
            }
            variants.add(new TargetSpec(true, start, end, radius));
        }
        return variants;
    }

    private Vec3 surfaceTarget(GameSession session, double angle, double distance) {
        double x = session.center.getX() + 0.5 + Math.cos(angle) * distance;
        double z = session.center.getZ() + 0.5 + Math.sin(angle) * distance;
        double y = session.center.getY() + 2.0;
        return new Vec3(x, y, z);
    }

    private boolean validTarget(GameSession session, Vec3 pos) {
        BlockPos block = BlockPos.containing(pos);
        if (!session.level.hasChunkAt(block)) {
            return false;
        }
        if (session.area.finite() && !session.area.contains(pos.x, pos.y, pos.z)) {
            return false;
        }
        return session.level.getBlockState(block).isAir();
    }

    /** 移动靶两端之间不能穿墙：用方块射线检查一整段轨迹。 */
    private boolean clearPath(GameSession session, Vec3 a, Vec3 b) {
        BlockHitResult hit = session.level.clip(new ClipContext(a, b,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                CollisionContext.empty()));
        return hit.getType() == HitResult.Type.MISS;
    }

    @Override
    public void onTick(GameSession session) {
        if (--timeLeft <= 0) {
            timeUp(session);
            return;
        }
        for (Shooter shooter : shooters.values()) {
            if (shooter.cooldown > 0) {
                shooter.cooldown--;
            }
        }
        targetCounter++;
        boolean renderMoving = targetCounter % MOVING_RENDER_INTERVAL == 0;
        boolean renderFixed = targetCounter % FIXED_RENDER_INTERVAL == 0;
        boolean respawned = false;
        for (List<Target> list : activeLists()) {
            for (Target target : list) {
                if (!target.active()) {
                    target.respawnLeft--;
                    if (target.respawnLeft <= 0) {
                        // 换到预生成且验证过的变体；只有一个变体时仍在有效原位补回
                        target.nextVariant();
                        target.respawnLeft = 0;
                        respawned = true;
                    }
                    continue;
                }
                // 只在刷新显示的同一 tick 推进移动靶；命中判定与客户端最后看到的位置一致
                if (target.moving && renderMoving) {
                    target.phase += 0.04;
                    double t = (Math.sin(target.phase) + 1.0) * 0.5;
                    target.pos = target.a.lerp(target.b, t);
                }
            }
        }
        if (renderMoving || renderFixed || respawned) {
            renderAll(session, renderMoving || respawned, renderFixed || respawned);
        }
        if (settleSpeed(session)) {
            return;
        }
        if ("accuracy".equals(mode) && settleAccuracyIfDone(session)) {
            return;
        }
        if (--hudCooldown <= 0) {
            hudCooldown = 20;
            sendHud(session);
        }
    }

    /**
     * 消费一次原版换手输入：冷却中吞掉动作但不发射；冷却结束发射并重新进入冷却。
     * 返回的冷却值由调用方写回，纯函数便于单测。
     */
    static int handleSwapRequest(int cooldown, Runnable fire) {
        return handleSwapRequest(cooldown, FIRE_COOLDOWN, fire);
    }

    static int handleSwapRequest(int cooldown, int newCooldown, Runnable fire) {
        if (cooldown > 0) {
            return cooldown;
        }
        fire.run();
        return newCooldown;
    }

    @Override
    public boolean onSwap(GameSession session, ServerPlayer player) {
        Shooter shooter = shooters.get(player.getUUID());
        if (shooter == null) {
            return false;
        }
        shooter.cooldown = handleSwapRequest(shooter.cooldown, weapon.cooldown,
                () -> fire(session, player, shooter));
        return true;
    }

    private void fire(GameSession session, ServerPlayer player, Shooter shooter) {
        if ("accuracy".equals(mode) && shooter.shots >= shotLimit) {
            FakeGameEffects.sound(player, SoundEvents.NOTE_BLOCK_HAT, 0.4f, 0.6f);
            return;
        }
        shooter.shots++;
        Vec3 eye = player.getEyePosition();
        Vec3 direction = player.getViewVector(1.0f);
        Vec3 end = eye.add(direction.scale(MAX_RANGE));
        BlockHitResult block = session.level.clip(new ClipContext(eye, end,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        double blockDistance = block.getType() == HitResult.Type.MISS
                ? MAX_RANGE : block.getLocation().distanceTo(eye);

        List<Target> targets = listFor(player);
        Target best = null;
        double bestDistance = blockDistance;
        for (Target target : targets) {
            if (!target.active()) {
                continue;
            }
            double hit = raySphereDistance(eye, direction, target.pos, target.radius);
            if (hit > 0 && hit < bestDistance) {
                best = target;
                bestDistance = hit;
            }
        }
        Vec3 rayEnd = eye.add(direction.scale(Math.max(0.5, bestDistance)));
        renderRay(session, eye, rayEnd);
        if (best == null) {
            FakeGameEffects.sound(player, SoundEvents.NOTE_BLOCK_HAT, 0.5f, 0.8f);
            return;
        }
        shooter.hits++;
        int points = ("speed".equals(mode) || "accuracy".equals(mode))
                ? 1 : (best.moving ? 2 : 1);
        shooter.score += points;
        Vec3 hit = best.pos;
        for (ServerPlayer viewer : session.activePlayers()) {
            for (int i = 0; i < 8; i++) {
                FakeGameBoundary.sendTo(viewer, ParticleTypes.CRIT, hit.x, hit.y, hit.z,
                        1, 0.2, 0.2, 0.2, 0.0);
            }
        }
        FakeGameEffects.sound(player, SoundEvents.NOTE_BLOCK_PLING, 1.0f, 1.8f);
        // 同一次出现只计一次；消失后换到预生成的下一变体
        best.respawnLeft = RESPAWN_TICKS;
        if ("speed".equals(mode) && shooter.hits >= speedGoal && shooter.completedAt == 0) {
            shooter.completedAt = session.phaseTicks;
        }
    }

    /** 粒子射线：沿实际射线绘制，最后一点严格落在命中点/墙面上。 */
    private void renderRay(GameSession session, Vec3 from, Vec3 to) {
        for (Vec3 point : rayPoints(from, to)) {
            for (ServerPlayer viewer : session.activePlayers()) {
                FakeGameBoundary.sendTo(viewer, weapon.rayParticle,
                        point.x, point.y, point.z, 1, 0.01, 0.01, 0.01, 0.0);
            }
        }
    }

    /** 纯函数：按固定步长采样，最后一点严格等于终点，不越过命中位置。 */
    static List<Vec3> rayPoints(Vec3 from, Vec3 to) {
        List<Vec3> points = new ArrayList<>();
        Vec3 direction = to.subtract(from);
        double length = direction.length();
        if (length <= 0.01) {
            points.add(to);
            return points;
        }
        Vec3 unit = direction.scale(1.0 / length);
        int steps = 0;
        double last = 0;
        for (double distance = RAY_STEP; distance < length && steps < RAY_LIMIT; distance += RAY_STEP) {
            points.add(from.add(unit.scale(distance)));
            last = distance;
            steps++;
        }
        if (length - last > 1.0E-6) {
            points.add(to);
        }
        return points;
    }

    /** 射线与球面的首次交点距离；未命中返回 -1。 */
    static double raySphereDistance(Vec3 origin, Vec3 direction, Vec3 center, double radius) {
        Vec3 toCenter = center.subtract(origin);
        double projection = toCenter.dot(direction);
        double perpendicularSq = toCenter.lengthSqr() - projection * projection;
        double radiusSq = radius * radius;
        if (perpendicularSq > radiusSq) {
            return -1;
        }
        double offset = Math.sqrt(Math.max(0.0, radiusSq - perpendicularSq));
        double near = projection - offset;
        if (near > 0) {
            return near;
        }
        double far = projection + offset;
        return far > 0 ? far : -1;
    }

    private void renderAll(GameSession session) {
        renderAll(session, true, true);
    }

    /** 个人赛只画自己的靶；抢靶向所有人画同一份共享靶。 */
    private void renderAll(GameSession session, boolean moving, boolean fixed) {
        for (ServerPlayer player : session.activePlayers()) {
            for (Target target : listFor(player)) {
                if (!target.active() || (target.moving ? !moving : !fixed)) {
                    continue;
                }
                renderSphere(player, target.pos, target.radius);
            }
        }
    }

    /** 立体球靶：三层正交圆环加中心点，半径与命中判定一致。 */
    private void renderSphere(ServerPlayer player, Vec3 center, double radius) {
        int points = 16;
        for (int axis = 0; axis < 3; axis++) {
            for (int i = 0; i < points; i++) {
                double angle = Math.PI * 2 * i / points;
                double c = Math.cos(angle) * radius;
                double s = Math.sin(angle) * radius;
                double x = center.x + (axis == 0 ? c : axis == 1 ? c : 0);
                double y = center.y + (axis == 1 ? s : axis == 2 ? c : 0);
                double z = center.z + (axis == 0 ? s : axis == 2 ? s : 0);
                FakeGameBoundary.sendTo(player, ParticleTypes.END_ROD, x, y, z, 1, 0, 0, 0, 0);
            }
        }
        FakeGameBoundary.sendTo(player, ParticleTypes.HAPPY_VILLAGER,
                center.x, center.y, center.z, 2, 0.1, 0.1, 0.1, 0.0);
    }

    /** 速度赛：所有同 tick 完成的玩家一起结算，先完成者胜，同刻并列。 */
    private boolean settleSpeed(GameSession session) {
        if (!"speed".equals(mode)) {
            return false;
        }
        List<UUID> completed = new ArrayList<>();
        for (Map.Entry<UUID, Shooter> entry : shooters.entrySet()) {
            if (entry.getValue().completedAt > 0 && !entry.getValue().settled) {
                completed.add(entry.getKey());
            }
        }
        if (completed.isEmpty()) {
            return false;
        }
        for (Map.Entry<UUID, Shooter> entry : shooters.entrySet()) {
            Shooter shooter = entry.getValue();
            if (completed.contains(entry.getKey())) {
                shooter.settled = true;
            }
            // 结算前写入所有射手成绩，未完成者的命中数也保留
            GameMember member = session.member(entry.getKey());
            if (member != null) {
                member.score = shooter.hits;
            }
        }
        if (completed.size() == 1) {
            session.finish(completed.get(0), null);
        } else {
            session.finishDraw(ServerI18n.tr("carpetprimaryuan.fakegames.shooting.finish_draw",
                    String.join(", ", completed.stream().map(session::nameOf).toList())));
        }
        return true;
    }

    /** 准确度赛：所有在场射手用完固定发数后按命中数结算；超时由 timeUp 收尾。 */
    private boolean settleAccuracyIfDone(GameSession session) {
        if (shooters.isEmpty()) {
            return false;
        }
        for (Map.Entry<UUID, Shooter> entry : shooters.entrySet()) {
            if (entry.getValue().shots < shotLimit) {
                return false;
            }
            GameMember member = session.member(entry.getKey());
            if (member != null) {
                member.score = entry.getValue().hits;
            }
        }
        session.finishTop(null);
        return true;
    }

    private void sendHud(GameSession session) {
        int seconds = timeLeft / 20;
        for (ServerPlayer player : session.activePlayers()) {
            Shooter shooter = shooters.get(player.getUUID());
            if (shooter == null) {
                continue;
            }
            int accuracy = shooter.shots == 0 ? 0 : (int) Math.round(100.0 * shooter.hits / shooter.shots);
            Component line;
            if ("speed".equals(mode)) {
                line = ServerI18n.tr("carpetprimaryuan.fakegames.shooting.hud_speed",
                        shooter.hits, speedGoal, shooter.shots, accuracy, seconds);
            } else if ("accuracy".equals(mode)) {
                line = ServerI18n.tr("carpetprimaryuan.fakegames.shooting.hud_accuracy",
                        shooter.hits, shooter.shots, shotLimit, accuracy, seconds);
            } else {
                line = ServerI18n.tr("carpetprimaryuan.fakegames.shooting.hud",
                        shooter.score, shooter.hits, shooter.shots, accuracy, seconds);
            }
            FakeGameEffects.actionbar(player, line);
        }
    }

    private void timeUp(GameSession session) {
        for (ServerPlayer player : session.activePlayers()) {
            Shooter shooter = shooters.get(player.getUUID());
            GameMember member = session.member(player.getUUID());
            if (shooter != null && member != null) {
                member.score = "accuracy".equals(mode) || "speed".equals(mode)
                        ? shooter.hits : shooter.score;
            }
        }
        // 超时无人达到目标：按已命中数排名，并列平局；未完成者不授予胜场
        session.finishTop(null);
    }

    @Override
    public void onPlayerLeave(GameSession session, UUID playerId, ServerPlayer player, boolean eliminated) {
        Shooter shooter = shooters.remove(playerId);
        personalTargets.remove(playerId);
        GameMember member = session.member(playerId);
        // 退出保留已取得分数，不把整局成绩抹掉
        if (shooter != null && member != null) {
            member.score = "accuracy".equals(mode) || "speed".equals(mode)
                    ? shooter.hits : shooter.score;
        }
        if (session.phase == SessionPhase.RUNNING && session.activeCount() == 0) {
            session.finishDraw(ServerI18n.tr("carpetprimaryuan.fakegames.shooting.draw"));
        }
    }

    @Override
    public void onEnd(GameSession session) {
        shooters.clear();
        sharedTargets.clear();
        personalTargets.clear();
        template.clear();
    }
}
