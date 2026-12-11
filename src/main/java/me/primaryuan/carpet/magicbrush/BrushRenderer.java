package me.primaryuan.carpet.magicbrush;

import com.mojang.math.Transformation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.UUID;

/**
 * 显示缓存：笔尖、活动线段与已保存画作笔触的虚拟显示实体管理。
 *
 * <p>虚拟追踪（不经 addFreshEntity）省去世界实体自身 tick，但仍有逐 tick 的
 * 追踪、包同步和玩家移动扫描，不是“零服务端 tick 开销”。显示只是缓存：
 * 数据唯一真相在 {@link BrushRepository}，缓存驱逐从不删除作品。</p>
 *
 * <p>显示层合并：同一笔内首尾相接、共线（偏差在容差内）、材质与粗细一致的
 * 固定段合并为一个跨度显示实体，减少画多时的客户端实体数量；物品条痕不合并
 * 避免贴图拉伸，转弯与曲线超出容差自然断开保留细节。原始笔画仍是保存、撤销
 * 重做和清理的依据；覆盖表记录每个原始段归属的跨度，尾段交接按原段判断。</p>
 *
 * <p>已保存跨度按预算分批创建、按观察者距离回收；创建失败的跨度留在
 * {@code pending} 队列等待重试。活动笔与笔尖单独计数，并预留固定额度。</p>
 */
public final class BrushRenderer {

    /** 已创建的显示跨度：一个实体覆盖同一笔画的 [segIdx..lastSegment] */
    private record CommittedSpan(BrushSegmentRef ref, BrushDisplayHandle display) {}

    private record Pending(BrushSegmentRef ref, long seq) {}

    /** 延迟显示的已提交笔画；到期条件为 completedTicks - armedAt &gt; delay */
    private static final class Deferred {
        final BrushStroke stroke;
        final int delay;
        final int armedAt;

        Deferred(BrushStroke stroke, int delay, int armedAt) {
            this.stroke = stroke;
            this.delay = delay;
            this.armedAt = armedAt;
        }
    }

    /** 交接尾段：旧笔最后可见段，保留到其固定段实际创建或有界超时 */
    private record TailDisplay(BrushDisplayHandle display, UUID owner, String dimension,
                               int remaining) {}

    private BrushNeighborhood indexedNeighborhood;
    private Set<BrushNeighborhood.Cell> observedCells = Set.of();
    private List<BrushStroke> candidates = List.of();
    private final Map<BrushStroke, List<BrushSegmentRef>> scannedSpans = new HashMap<>();

    private static final int SCAN_BATCH = 512;
    private static final int PENDING_LIMIT = BrushLimits.MAX_TOTAL_SEGMENTS + BrushLimits.MAX_DISPLAYS;
    /** 每个会话一根活动段 + 一个笔尖，静态段缓存为它们预留固定额度 */
    private static final int TRANSIENT_RESERVE = BrushLimits.MAX_SESSIONS * 2;
    private static final int MAX_COMMITTED = Math.max(0, BrushLimits.MAX_DISPLAYS - TRANSIENT_RESERVE);

    private final BrushRepository repository;
    /** 键 → 活动线段（每绘画玩家一根，连接 lastSample ↔ 笔尖） */
    private final Map<UUID, VirtualDisplay> liveSegments = new HashMap<>();
    /** 活动线段的固定锚点；后续形状只用同一锚点下的局部变换表达 */
    private final Map<UUID, Vec3> liveBases = new HashMap<>();
    /** 活动线段当前采用的插值时长；平滑度变化时更新而不是重建实体 */
    private final Map<UUID, Integer> liveSmooths = new HashMap<>();
    /** 键 → 笔尖显示（kind 只区分物品/方块实体类型，外观变化走数据更新） */
    private final Map<UUID, VirtualDisplay> tips = new HashMap<>();
    private final Map<UUID, String> tipKinds = new HashMap<>();
    /** 笔尖当前采用的粗细基准；粗细变化时更新已存在笔尖的变换 */
    private final Map<UUID, Float> tipWidths = new HashMap<>();
    /** 笔尖当前插值平滑度；调节平滑度时更新已存在笔尖的插值时长 */
    private final Map<UUID, Integer> tipSmooths = new HashMap<>();
    /** strokeId → 已创建跨度（按首段号有序）；撤销/清除按笔画回收 */
    private final Map<UUID, List<CommittedSpan>> committed = new HashMap<>();
    /** strokeId:segIdx → 覆盖该原始段的跨度（尾段交接按原段判断） */
    private final Map<String, CommittedSpan> coverage = new HashMap<>();
    /** 已登记但尚未创建成功的跨度（含距离过远/预算不足/维度未加载） */
    private final Map<String, Pending> pending = new HashMap<>();
    /** 已提交但未到显示时间的笔画：同一 tick 的扫描与直接登记都必须等它到期 */
    private final Map<UUID, Deferred> deferred = new HashMap<>();
    /** 旧笔交接尾段：换材/跨面/立即重落笔时保留旧线头，覆盖段创建后由会话回收 */
    private final Map<UUID, TailDisplay> tails = new HashMap<>();
    /** 已完成的维护 tick 数：延迟按绝对 tick 判定，登记当 tick 不扣数 */
    private int completedTicks;
    private long pendingSeq;
    private int scanCursor;
    /** 最近一次维护中 pending 淘汰次数（预清理与扫描替换共用预算） */
    private int pendingEvictionsLastMaintenance;

    public BrushRenderer(BrushRepository repository) {
        this.repository = repository;
    }

    /** 登记一段显示；实际创建由 {@link #tick} 的预算队列完成。 */
    public BrushSession.SegmentDisplay addSegment(MinecraftServer server, BrushStroke stroke, int segIdx) {
        if (stroke == null || segIdx < 0 || segIdx >= stroke.segmentCount()) {
            return BrushSession.SegmentDisplay.FAILED;
        }
        return addSegment(server, BrushSegmentRef.from(stroke, segIdx));
    }

    /** 登记一个跨度引用（活动笔单段或已保存笔画合并跨度）。 */
    public BrushSession.SegmentDisplay addSegment(MinecraftServer server, BrushSegmentRef ref) {
        String key = ref.key();
        if (coverage.containsKey(key)) {
            return BrushSession.SegmentDisplay.PRESENT;
        }
        if (pending.containsKey(key)) {
            return BrushSession.SegmentDisplay.QUEUED;
        }
        if (pending.size() >= PENDING_LIMIT) {
            return BrushSession.SegmentDisplay.FAILED;
        }
        pending.put(key, new Pending(ref, pendingSeq++));
        return BrushSession.SegmentDisplay.QUEUED;
    }

    /** 提交/redo 后立即登记（不延迟） */
    public void ensureStroke(MinecraftServer server, BrushStroke stroke) {
        ensureStroke(server, stroke, 0);
    }

    /**
     * 提交后按显示时间登记本笔跨度。
     *
     * <p>replacement 过程：延迟大于 0 时只记录「最早显示 tick」，期间附近扫描、
     * 待创建队列与直连登记都不会让该笔出现；到期后按可合并跨度入队。
     * 延迟由会话按未释放的线头批次计算，扫描与提交因此共用同一个显示时间。</p>
     */
    public void ensureStroke(MinecraftServer server, BrushStroke stroke, int delayTicks) {
        if (stroke == null) {
            return;
        }
        if (delayTicks > 0) {
            deferred.put(stroke.id(), new Deferred(stroke, delayTicks, completedTicks));
            return;
        }
        queueStrokeDisplays(stroke);
    }

    /**
     * 到期的延迟笔迹按合并跨度入队（不直接创建，仍走每 tick 预算）。
     * 登记当 tick 不计入等待：completedTicks - armedAt 大于 delay 才到期，
     * 因此 delay=1 恰好在下一个维护 tick 显示，delay=3 在登记后第 3 个 tick 显示。
     */
    private void releaseDeferred() {
        if (deferred.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<UUID, Deferred>> it = deferred.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Deferred> entry = it.next();
            Deferred value = entry.getValue();
            if (completedTicks - value.armedAt <= value.delay) {
                continue;
            }
            queueStrokeDisplays(value.stroke);
            it.remove();
        }
    }

    /**
     * 立即登记本笔显示引用，按可合并跨度登记。
     *
     * <p>替换过程完全走 {@code pending} 队列，由 {@link #drainPending} 按每 tick 的
     * 创建预算分批完成，抬笔瞬间不批量新建实体。已经存在的旧显示（活动笔的逐段
     * 显示或分段不同的跨度）保留到新跨度实际创建那一 tick 才回收，避免交接空帧；
     * 被新跨度覆盖的旧 pending 键在登记时清理，防止重复创建。</p>
     */
    private void queueStrokeDisplays(BrushStroke stroke) {
        List<BrushSegmentRef> runs = mergedRefs(stroke);
        java.util.Set<Integer> runStarts = new java.util.HashSet<>();
        for (BrushSegmentRef run : runs) {
            runStarts.add(run.segIdx());
        }
        // 覆盖段不再单独排队：它们由所属跨度统一创建
        String prefix = stroke.id() + ":";
        pending.entrySet().removeIf(entry -> entry.getKey().startsWith(prefix)
                && !runStarts.contains(segIndex(entry.getValue().ref())));
        java.util.Map<Integer, CommittedSpan> shownByStart = new java.util.HashMap<>();
        for (CommittedSpan span : committed.getOrDefault(stroke.id(), List.of())) {
            shownByStart.put(span.ref().segIdx(), span);
        }
        for (BrushSegmentRef run : runs) {
            CommittedSpan shown = shownByStart.get(run.segIdx());
            if (shown != null && shown.ref().lastSegment() == run.lastSegment()
                    && !pending.containsKey(run.key())) {
                // 分段完全一致：原地复用，仅刷新引用与覆盖表
                replaceSpanRef(shown, run);
                continue;
            }
            // 其余情况排队；旧显示等新跨度创建时由 putCommitted 退休
            queueSpan(run);
        }
    }

    /** key 里的原始段号（strokeId:segIdx） */
    private static int segIndex(BrushSegmentRef ref) {
        return ref.segIdx();
    }

    /** 强制登记跨度（替换场景：即使旧跨度仍覆盖该首段也要排队） */
    private BrushSession.SegmentDisplay queueSpan(BrushSegmentRef ref) {
        if (pending.size() >= PENDING_LIMIT) {
            return BrushSession.SegmentDisplay.FAILED;
        }
        pending.put(ref.key(), new Pending(ref, pendingSeq++));
        return BrushSession.SegmentDisplay.QUEUED;
    }

    /** 原地替换跨度引用：更新列表内元素与覆盖表，不重建实体 */
    private void replaceSpanRef(CommittedSpan span, BrushSegmentRef run) {
        removeCoverageRange(span.ref());
        CommittedSpan updated = new CommittedSpan(run, span.display());
        List<CommittedSpan> spans = committed.get(run.strokeId());
        if (spans != null) {
            int at = spans.indexOf(span);
            if (at >= 0) {
                spans.set(at, updated);
            }
        }
        for (int seg = run.segIdx(); seg <= run.lastSegment(); seg++) {
            coverage.put(BrushRepository.displayKey(run.strokeId(), seg), updated);
        }
    }

    /**
     * 计算可合并跨度引用：物品条痕保持逐段（避免合并后贴图拉伸）；其余材质把
     * 首尾相接、共线（整段所有中间点相对首尾连线偏差不超过容差）的连续段合并为
     * 一个跨度。曲线与转角自然断开；每次跨度翻倍与收尾都做整段复核，缓弯不会
     * 因为逐段检查而越并越直。
     */
    static List<BrushSegmentRef> mergedRefs(BrushStroke stroke) {
        List<BrushSegmentRef> refs = new ArrayList<>();
        int segments = stroke.segmentCount();
        if (BrushMaterials.itemFor(stroke.material()) != null) {
            for (int i = 0; i < segments; i++) {
                refs.add(BrushSegmentRef.from(stroke, i));
            }
            return refs;
        }
        double tolerance = BrushGeometry.mergeDeviation(stroke.width());
        int start = 0;
        while (start < segments) {
            int end = start;
            int validated = start;
            while (end + 1 < segments
                    && BrushGeometry.canMerge(stroke.segmentStart(start), stroke.segmentEnd(end),
                            stroke.segmentEnd(end + 1), tolerance)) {
                end++;
                if (Integer.bitCount(end - start) == 1) {
                    // 跨度长度 2、4、8…时整段复核：缓弯在此断开而不是被逐步拉直
                    if (!BrushGeometry.spanWithinChord(stroke.points(), start, end, tolerance)) {
                        end = validated;
                        break;
                    }
                    validated = end;
                }
            }
            if (end > validated
                    && !BrushGeometry.spanWithinChord(stroke.points(), start, end, tolerance)) {
                end = validated;
            }
            refs.add(BrushSegmentRef.span(stroke, start, end));
            start = end + 1;
        }
        return refs;
    }

    /**
     * 交接尾段：换材/跨面/抬笔后立即重落笔时，把旧笔最后可见段冻结成独立显示。
     * 新笔可以立刻使用活动线头，旧覆盖由本尾段保留，直到其固定段实际创建
     * （会话调用 {@link #removeTail}）或达到有界超时；尾段计入显示总数预算。
     */
    public void holdTail(MinecraftServer server, BrushPlayerView player, UUID strokeId,
                         Vec3 from, Vec3 to, String material, float width, Vec3 normal,
                         int smooth, int firstSegment, int lastSegment) {
        if (strokeId == null || from == null || to == null
                || from.distanceToSqr(to) <= 1.0e-8) {
            return;
        }
        removeTail(strokeId);
        // 优先直接保留旧活动显示本身：它是当前画面上真实可见的线头，
        // 覆盖的是上一次更新的整段范围，新建一根短杆只覆盖末段会缺一截。
        VirtualDisplay display = liveSegments.remove(player.uuid());
        liveBases.remove(player.uuid());
        liveSmooths.remove(player.uuid());
        if (display == null) {
            ServerLevel level = levelFor(server, player.dimension());
            if (level == null || displayCount() >= BrushLimits.MAX_DISPLAYS) {
                return;
            }
            display = createStrokeDisplay(level, from, to, material, width, normal);
            if (display == null) {
                return;
            }
            // 兜底新建的尾段是冻结显示：不再插值移动，立即停在最后采样位置
            display.bright().posInterpolation(0).transformInterpolation(0).sync();
        }
        tails.put(strokeId, new TailDisplay(display, player.uuid(), player.dimension(),
                BrushLimits.HANDOFF_MAX_WAIT_TICKS));
    }

    /** 会话确认覆盖段已创建或放弃等待后回收尾段 */
    public void removeTail(UUID strokeId) {
        TailDisplay tail = tails.remove(strokeId);
        if (tail != null) {
            tail.display().remove();
        }
    }

    /** 尾段超时：即使会话异常也必须清理，避免长期占用显示额度 */
    private void expireTails() {
        if (tails.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<UUID, TailDisplay>> it = tails.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, TailDisplay> entry = it.next();
            TailDisplay tail = entry.getValue();
            if (tail.remaining() - 1 > 0) {
                entry.setValue(new TailDisplay(tail.display(), tail.owner(), tail.dimension(),
                        tail.remaining() - 1));
                continue;
            }
            tail.display().remove();
            it.remove();
        }
    }

    /** 每 tick：回收远处/超额显示，维护 pending，扫描附近笔画，再按距离分批创建。 */
    public void tick(MinecraftServer server) {
        if (repository == null) {
            return;
        }
        List<BrushObserver> observers = server == null ? List.of() : observers(server);
        maintain(observers);
        if (server != null) {
            drainPending(server, observers);
        }
    }

    /** 纯维护入口：真实 tick 与测试共用同一队列决策链。 */
    void maintain(List<BrushObserver> observers) {
        pendingEvictionsLastMaintenance = 0;
        completedTicks++;
        pruneDisplays(observers);
        int pendingBudget = BrushLimits.MAX_DISPLAYS_DISCARDED_PER_TICK;
        pendingBudget -= prunePending(observers, pendingBudget);
        scanNearby(observers, pendingBudget);
        releaseDeferred();
        expireTails();
    }

    private static List<BrushObserver> observers(MinecraftServer server) {
        List<BrushObserver> observers = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            observers.add(new BrushObserver(player.getUUID(),
                    MagicBrushServices.dimensionId((ServerLevel) player.level()), player.position()));
        }
        return observers;
    }

    private void pruneDisplays(List<BrushObserver> observers) {
        if (committed.isEmpty()) {
            return;
        }
        Map<String, Double> distances = new HashMap<>();
        Map<UUID, Double> byStroke = new HashMap<>();
        for (List<CommittedSpan> spans : committed.values()) {
            for (CommittedSpan span : spans) {
                distances.put(span.ref().key(),
                        nearestDistanceSqr(span.ref(), observers, byStroke));
            }
        }
        List<String> discards = BrushDisplayBudget.chooseDiscards(distances, MAX_COMMITTED,
                BrushLimits.DISPLAY_EXIT_DISTANCE * BrushLimits.DISPLAY_EXIT_DISTANCE,
                BrushLimits.MAX_DISPLAYS_DISCARDED_PER_TICK);
        for (String key : discards) {
            CommittedSpan span = coverage.get(key);
            if (span == null) {
                continue;
            }
            removeCommittedSpan(span);
        }
    }

    /** pending 也有界：先淘汰超出退出距离/超额的最远项，由 Repository 轮转重新发现。 */
    private int prunePending(List<BrushObserver> observers, int budget) {
        if (pending.isEmpty() || budget <= 0) {
            return 0;
        }
        Map<String, Double> distances = new HashMap<>();
        Map<UUID, Double> byStroke = new HashMap<>();
        for (Map.Entry<String, Pending> entry : pending.entrySet()) {
            distances.put(entry.getKey(),
                    nearestDistanceSqr(entry.getValue().ref(), observers, byStroke));
        }
        List<String> discards = BrushDisplayBudget.chooseDiscards(distances, MAX_COMMITTED,
                BrushLimits.DISPLAY_EXIT_DISTANCE * BrushLimits.DISPLAY_EXIT_DISTANCE, budget);
        int removed = 0;
        for (String key : discards) {
            if (pending.remove(key) != null) {
                removed++;
                pendingEvictionsLastMaintenance++;
            }
        }
        return removed;
    }

    /** 有界轮转扫描：每 tick 最多看 SCAN_BATCH 笔，只登记附近且缺失的跨度。 */
    private void scanNearby(List<BrushObserver> observers, int replacementBudget) {
        if (observers.isEmpty() || committedEntities() >= MAX_COMMITTED) {
            return;
        }
        var index = repository.neighborhood();
        Set<BrushNeighborhood.Cell> cells = new java.util.LinkedHashSet<>();
        for (BrushObserver observer : observers) {
            cells.add(BrushNeighborhood.Cell.at(observer.dimension(), observer.position()));
        }
        if (indexedNeighborhood != index) {
            scannedSpans.clear();
        }
        if (indexedNeighborhood != index || !cells.equals(observedCells)) {
            var nearby = new java.util.LinkedHashSet<BrushStroke>();
            for (var cell : cells) nearby.addAll(index.around(cell));
            candidates = List.copyOf(nearby);
            indexedNeighborhood = index;
            observedCells = cells;
        }
        List<BrushStroke> all = candidates;
        if (all.isEmpty()) {
            scanCursor = 0;
            return;
        }
        int start = Math.floorMod(scanCursor, all.size());
        int batch = Math.min(SCAN_BATCH, all.size());
        int remainingBudget = replacementBudget;
        for (int n = 0; n < batch; n++) {
            BrushStroke stroke = all.get((start + n) % all.size());
            if (deferred.containsKey(stroke.id())) {
                continue; // 尚未到显示时间：扫描不得抢先入队
            }
            double distance = nearestDistanceSqr(stroke, observers);
            if (distance > BrushLimits.DISPLAY_ENTER_DISTANCE * BrushLimits.DISPLAY_ENTER_DISTANCE) {
                continue;
            }
            for (BrushSegmentRef run : scannedSpans.computeIfAbsent(stroke, BrushRenderer::mergedRefs)) {
                if (!rangeMissing(run)) {
                    continue;
                }
                if (pending.size() >= MAX_COMMITTED) {
                    if (remainingBudget <= 0 || !evictFarthestPending(observers, distance)) {
                        break;
                    }
                    remainingBudget--;
                }
                if (addSegment(null, run) == BrushSession.SegmentDisplay.FAILED) {
                    break;
                }
            }
        }
        scanCursor = (start + batch) % all.size();
    }

    /** 跨度覆盖的原始段是否全部缺失（部分覆盖时等待其归属跨度处理） */
    private boolean rangeMissing(BrushSegmentRef run) {
        for (int seg = run.segIdx(); seg <= run.lastSegment(); seg++) {
            String key = BrushRepository.displayKey(run.strokeId(), seg);
            if (coverage.containsKey(key) || pending.containsKey(key)) {
                return false;
            }
        }
        return true;
    }

    /** pending 满时用更近的新候选替换最远旧候选；只清显示队列，不动作品。 */
    private boolean evictFarthestPending(List<BrushObserver> observers, double newDistanceSqr) {
        String farthestKey = null;
        double farthest = -1;
        Map<UUID, Double> byStroke = new HashMap<>();
        for (Map.Entry<String, Pending> entry : pending.entrySet()) {
            double distance = nearestDistanceSqr(entry.getValue().ref(), observers, byStroke);
            if (distance > farthest) {
                farthest = distance;
                farthestKey = entry.getKey();
            }
        }
        if (farthestKey == null || farthest <= newDistanceSqr) {
            return false;
        }
        pending.remove(farthestKey);
        pendingEvictionsLastMaintenance++;
        return true;
    }

    int pendingEvictionsLastMaintenance() {
        return pendingEvictionsLastMaintenance;
    }

    private void drainPending(MinecraftServer server, List<BrushObserver> observers) {
        if (pending.isEmpty() || observers.isEmpty()) {
            return;
        }
        double enterDistanceSqr =
                BrushLimits.DISPLAY_ENTER_DISTANCE * BrushLimits.DISPLAY_ENTER_DISTANCE;
        int created = 0;
        int staticRoom = Math.max(0, MAX_COMMITTED - committedEntities());
        int totalRoom = Math.max(0, BrushLimits.MAX_DISPLAYS - displayCount());
        int regularSlots = BrushDisplayBudget.regularCreationSlots(staticRoom, totalRoom,
                BrushLimits.MAX_DISPLAYS_CREATED_PER_TICK);
        Map<UUID, Double> byStroke = new HashMap<>();
        List<BrushDisplayBudget.Candidate> candidates = new ArrayList<>();
        for (Map.Entry<String, Pending> entry : pending.entrySet()) {
            Pending value = entry.getValue();
            candidates.add(new BrushDisplayBudget.Candidate(entry.getKey(),
                    nearestDistanceSqr(value.ref(), observers, byStroke), value.ref().preview()));
        }
        java.util.Set<String> createdKeys = new java.util.HashSet<>();
        for (BrushDisplayBudget.Candidate candidate : BrushDisplayBudget.chooseCreates(
                candidates, regularSlots, enterDistanceSqr)) {
            if (createPending(server, candidate)) {
                createdKeys.add(candidate.key());
                created++;
            }
        }
        // 缓存已满/名额被更近候选占满时，合并替换仍要能落地：只创建会退休同笔
        // 旧跨度的候选项（净实体数不增），同样受每 tick 创建预算约束。
        int remainingBudget = BrushLimits.MAX_DISPLAYS_CREATED_PER_TICK - created;
        if (remainingBudget <= 0) {
            return;
        }
        java.util.Set<String> replacementKeys = replacementPendingKeys();
        java.util.List<BrushDisplayBudget.Candidate> replacementCandidates = new ArrayList<>();
        for (BrushDisplayBudget.Candidate candidate : candidates) {
            if (replacementKeys.contains(candidate.key()) && !createdKeys.contains(candidate.key())) {
                replacementCandidates.add(candidate);
            }
        }
        for (BrushDisplayBudget.Candidate candidate : BrushDisplayBudget.chooseReplacements(
                replacementCandidates, replacementKeys, remainingBudget, enterDistanceSqr)) {
            createPending(server, candidate);
        }
    }

    /** 创建一个待创建跨度；成功（含退休了旧跨度）返回 true */
    private boolean createPending(MinecraftServer server, BrushDisplayBudget.Candidate candidate) {
        Pending value = pending.get(candidate.key());
        if (value == null) {
            return false;
        }
        ServerLevel level = levelFor(server, value.ref().dimension());
        if (level == null) {
            return false; // 维度未加载，保留待重试
        }
        VirtualDisplay display = createSpanDisplay(level, value.ref());
        if (display == null) {
            pending.remove(candidate.key());
            return false;
        }
        display.bright();
        display.sync();
        pending.remove(candidate.key());
        putCommitted(value.ref(), display);
        return true;
    }

    /**
     * 待创建跨度中会退休已创建旧跨度的键：这些替换即使缓存满也应放行，
     * 因为落地后净实体数不增（旧跨度在 putCommitted 内退休）。
     */
    java.util.Set<String> replacementPendingKeys() {
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (Map.Entry<String, Pending> entry : pending.entrySet()) {
            BrushSegmentRef ref = entry.getValue().ref();
            for (CommittedSpan span : committed.getOrDefault(ref.strokeId(), List.of())) {
                if (span.ref().segIdx() <= ref.lastSegment()
                        && span.ref().lastSegment() >= ref.segIdx()) {
                    keys.add(entry.getKey());
                    break;
                }
            }
        }
        return keys;
    }

    /** 已创建显示实体数（跨度数；合并后小于覆盖的原始段数） */
    private int committedEntities() {
        int n = 0;
        for (List<CommittedSpan> spans : committed.values()) {
            n += spans.size();
        }
        return n;
    }

    /**
     * 登记已创建跨度：按首段号有序插入，覆盖表记录全部覆盖段。
     * 新跨度落地时才退休同一笔中与之重叠的旧跨度（替换不产生空帧与长期重复）；
     * 先退休再写新覆盖，避免旧范围回收误删新映射。
     */
    private void putCommitted(BrushSegmentRef ref, BrushDisplayHandle display) {
        List<CommittedSpan> spans = committed.computeIfAbsent(ref.strokeId(), k -> new ArrayList<>());
        // 跨度已落地：同键待创建项（正常流程已由 drainPending 移除）一并清理
        pending.remove(ref.key());
        List<CommittedSpan> superseded = new ArrayList<>();
        for (CommittedSpan other : spans) {
            if (other.ref().segIdx() <= ref.lastSegment()
                    && other.ref().lastSegment() >= ref.segIdx()) {
                superseded.add(other);
            }
        }
        for (CommittedSpan other : superseded) {
            retireSpan(other);
        }
        CommittedSpan span = new CommittedSpan(ref, display);
        int at = 0;
        while (at < spans.size() && spans.get(at).ref().segIdx() < ref.segIdx()) {
            at++;
        }
        spans.add(at, span);
        for (int seg = ref.segIdx(); seg <= ref.lastSegment(); seg++) {
            coverage.put(BrushRepository.displayKey(ref.strokeId(), seg), span);
        }
    }

    /** 退休一个旧跨度：移出列表、清除其覆盖键并删除显示实体 */
    private void retireSpan(CommittedSpan span) {
        List<CommittedSpan> spans = committed.get(span.ref().strokeId());
        if (spans != null) {
            spans.remove(span);
        }
        removeCoverageRange(span.ref());
        span.display().remove();
    }

    /** 回收一个已创建跨度：清空其覆盖段、移出列表并删除实体 */
    private void removeCommittedSpan(CommittedSpan span) {
        List<CommittedSpan> spans = committed.get(span.ref().strokeId());
        if (spans != null) {
            spans.remove(span);
            if (spans.isEmpty()) {
                committed.remove(span.ref().strokeId());
            }
        }
        removeCoverageRange(span.ref());
        span.display().remove();
    }

    private void removeCoverageRange(BrushSegmentRef ref) {
        for (int seg = ref.segIdx(); seg <= ref.lastSegment(); seg++) {
            coverage.remove(BrushRepository.displayKey(ref.strokeId(), seg));
        }
    }

    /**
     * 活动线段：从最后采样点连到当前笔尖，按会话平滑度插值跟随。
     * 贴面笔画的截面沿面法线对齐，与固定段观感一致。
     * 停手时保留上一段活动显示，等固定段到达可见时刻后再由会话回收，避免交接空帧。
     */
    public void updateLiveSegment(MinecraftServer server, BrushPlayerView player,
                                  Vec3 from, Vec3 to, String material, float width, Vec3 normal,
                                  int smooth) {
        UUID pid = player.uuid();
        if (from == null || to == null) {
            clearLiveSegment(pid);
            return;
        }
        if (from.distanceToSqr(to) <= 1.0e-8) {
            return;
        }
        ServerLevel level = levelFor(server, player.dimension());
        if (level == null) {
            return;
        }
        int ticks = Math.max(0, smooth);
        VirtualDisplay live = liveSegments.get(pid);
        if (live == null) {
            if (displayCount() >= BrushLimits.MAX_DISPLAYS) {
                return;
            }
            VirtualDisplay created = createStrokeDisplay(level, from, to, material, width, normal);
            if (created == null) {
                return;
            }
            created.bright()
                    .posInterpolation(0)
                    .transformInterpolation(ticks);
            created.sync();
            liveSegments.put(pid, created);
            liveBases.put(pid, from);
            liveSmooths.put(pid, ticks);
        } else {
            // 锚点保持不变，位置和形状都只走 transformation 一套插值；
            // 避免基点仍在追赶旧位置、形状却已经使用新目标的组合。
            Vec3 base = liveBases.get(pid);
            if (base == null) {
                base = from;
                liveBases.put(pid, base);
            }
            Integer shownSmooth = liveSmooths.get(pid);
            if (shownSmooth == null || shownSmooth != ticks) {
                // 平滑度变化立即生效：线头与笔尖使用同一插值时长
                live.transformInterpolation(ticks);
                liveSmooths.put(pid, ticks);
            }
            live.transform(liveSegmentTransform(base, from, to, material, width, normal));
            live.restartTransformInterpolation();
        }
    }

    private void clearLiveBase(UUID playerId) {
        liveBases.remove(playerId);
    }

    /** 按材质与贴面法线创建笔触显示：item 材质为物品条痕，其余为方块细杆；零长段返回 null */
    private VirtualDisplay createStrokeDisplay(ServerLevel level, Vec3 a, Vec3 b,
                                               String material, float width, Vec3 normal) {
        ItemStack stack = BrushMaterials.itemFor(material);
        if (stack != null) {
            var transform = itemStreakTransform(a, b, width);
            if (transform == null) {
                return null;
            }
            VirtualDisplay display = VirtualDisplay.item(level, a.x, a.y, a.z, stack);
            display.transform(transform);
            return display;
        }
        BlockState state = BrushMaterials.blockFor(material);
        if (state == null) {
            state = BrushColors.concreteFor(DyeColor.WHITE);
        }
        var transform = strokeTransform(a, b, material, width, normal);
        if (transform == null) {
            return null;
        }
        VirtualDisplay display = VirtualDisplay.block(level, a.x, a.y, a.z, state);
        display.transform(transform);
        return display;
    }

    /** 按跨度创建固定显示：贴面跨度用墙面法线对齐截面 */
    private VirtualDisplay createSpanDisplay(ServerLevel level, BrushSegmentRef ref) {
        return createStrokeDisplay(level, ref.start(), ref.end(), ref.material(), ref.width(), ref.normal());
    }

    private static Transformation strokeTransform(Vec3 a, Vec3 b, String material, float width, Vec3 normal) {
        if (BrushMaterials.itemFor(material) != null) {
            return itemStreakTransform(a, b, width);
        }
        if (normal != null && material.startsWith("ink:") && a.distanceToSqr(b) > 0) {
            var rod = wallRodTransform(a, b, normal, width);
            var matrix = new org.joml.Matrix4f(rod.getMatrix())
                    .translate(0.4f, 0, 0).scale(0.2f, 1, 1);
            return new Transformation(matrix);
        }
        return normal != null
                ? wallRodTransform(a, b, normal, width)
                : segmentTransform(a, b, width);
    }

    /**
     * 活动段统一运动锚点：实体基点保持不变，把段起点/终点写成同一 transformation 的
     * 平移与形状。这样位置和方向/长度共用一套插值，不会出现基点追赶旧位置、
     * 形状已经切换到新目标的组合。
     */
    static Transformation liveSegmentTransform(Vec3 base, Vec3 from, Vec3 to,
                                               String material, float width, Vec3 normal) {
        Transformation shape = strokeTransform(from, to, material, width, normal);
        org.joml.Matrix4f matrix = new org.joml.Matrix4f().translation(
                (float) (from.x - base.x),
                (float) (from.y - base.y),
                (float) (from.z - base.z));
        matrix.mul(shape.getMatrix());
        return new Transformation(matrix);
    }

    /**
     * 抬笔态笔尖：手持物品原样悬浮（ItemDisplay），空手或固定颜色时为对应颜色小方块。
     * 外观种类变化时重建实体。
     */
    public void updateTip(BrushPlayerView player, Vec3 pos, ItemStack hand, DyeColor forcedColor,
                          float width, int smooth) {
        UUID pid = player.uuid();
        ServerLevel level = levelFor(MagicBrushServices.server(), player.dimension());
        if (level == null) {
            return;
        }
        String kind;
        ItemStack stack = null;
        BlockState cube = null;
        if (forcedColor != null) {
            kind = "cube";
            cube = BrushColors.concreteFor(forcedColor);
        } else if (hand.isEmpty()) {
            kind = "cube";
            cube = BrushColors.concreteFor(DyeColor.WHITE);
        } else {
            stack = hand;
            kind = "item";
        }
        VirtualDisplay tip = tips.get(pid);
        if (tip != null && !kind.equals(tipKinds.get(pid))) {
            tip.remove();
            tips.remove(pid);
            tipWidths.remove(pid);
            tipSmooths.remove(pid);
            tip = null;
        }
        if (tip == null) {
            if (displayCount() >= BrushLimits.MAX_DISPLAYS) {
                return;
            }
            if (stack != null) {
                tip = VirtualDisplay.item(level, pos.x, pos.y, pos.z, stack)
                        .transform(itemTipTransform(width));
            } else {
                tip = VirtualDisplay.block(level, pos.x, pos.y, pos.z, cube)
                        .transform(cubeTipTransform(width));
            }
            tip.bright()
                    .posInterpolation(smooth)
                    .sync();
            tips.put(pid, tip);
            tipKinds.put(pid, kind);
            tipWidths.put(pid, width);
            tipSmooths.put(pid, smooth);
        } else {
            tip.setPos(pos.x, pos.y, pos.z);
            if (stack != null) {
                tip.itemStack(stack);
            } else {
                tip.blockState(cube);
            }
            Float shownWidth = tipWidths.get(pid);
            if (shownWidth == null || Float.compare(shownWidth, width) != 0) {
                // 已存在笔尖不重建，只更新缩放，避免粗细变化时闪烁
                tip.transform(stack != null ? itemTipTransform(width) : cubeTipTransform(width));
                tipWidths.put(pid, width);
            }
            Integer shownSmooth = tipSmooths.get(pid);
            if (shownSmooth == null || shownSmooth != smooth) {
                // 平滑度立即生效：更新插值时长，笔尖预览使用新值
                tip.posInterpolation(smooth);
                tipSmooths.put(pid, smooth);
            }
        }
    }

    /**
     * 物品笔尖变换：客户端完整渲染链最终会把模型 [0,1]³ 平移到原点居中
     * （1.21～1.21.4 在 ItemTransform 之后平移，1.21.5+ 在 ItemTransform 内部平移），
     * 因此这里只按 width 缩放，不能再额外平移 -width/2。
     */
    static Transformation itemTipTransform(float width) {
        return new Transformation(new Vector3f(),
                new Quaternionf(), new Vector3f(width, width, width), new Quaternionf());
    }

    /** 固定颜色/空手笔尖：边长取笔触 width，覆盖范围与实际方块细杆截面一致。 */
    static Transformation cubeTipTransform(float width) {
        float half = width / 2;
        return new Transformation(new Vector3f(-half, -half, -half),
                new Quaternionf(), new Vector3f(width, width, width), new Quaternionf());
    }

    public void discardTip(UUID playerId) {
        VirtualDisplay tip = tips.remove(playerId);
        tipKinds.remove(playerId);
        tipWidths.remove(playerId);
        tipSmooths.remove(playerId);
        if (tip != null) {
            tip.remove();
        }
    }

    public void clearLiveSegment(UUID playerId) {
        VirtualDisplay live = liveSegments.remove(playerId);
        clearLiveBase(playerId);
        liveSmooths.remove(playerId);
        if (live != null) {
            live.remove();
        }
    }

    /** 提交失败的新笔预览回收：committed 与 pending 使用前缀安全删除。 */
    public void removeStrokeDisplays(UUID strokeId) {
        // 撤销/清画：取消尚未到期的登记与交接尾段，避免已撤销的笔画继续显示或复活
        deferred.remove(strokeId);
        removeTail(strokeId);
        List<CommittedSpan> spans = committed.remove(strokeId);
        if (spans != null) {
            for (CommittedSpan span : spans) {
                removeCoverageRange(span.ref());
                span.display().remove();
            }
        }
        BrushDisplayBudget.removeByPrefix(pending, strokeId + ":", entry -> {});
    }

    /** 撤销/清除后按所有者与维度回收 */
    public void discardOwnerDimension(UUID owner, String dim) {
        Iterator<Map.Entry<UUID, List<CommittedSpan>>> it = committed.entrySet().iterator();
        while (it.hasNext()) {
            List<CommittedSpan> spans = it.next().getValue();
            Iterator<CommittedSpan> spanIt = spans.iterator();
            while (spanIt.hasNext()) {
                CommittedSpan span = spanIt.next();
                if (span.ref().owner().equals(owner) && span.ref().dimension().equals(dim)) {
                    removeCoverageRange(span.ref());
                    span.display().remove();
                    spanIt.remove();
                }
            }
            if (spans.isEmpty()) {
                it.remove();
            }
        }
        pending.entrySet().removeIf(entry ->
                entry.getValue().ref().owner().equals(owner)
                        && entry.getValue().ref().dimension().equals(dim));
        deferred.entrySet().removeIf(entry ->
                entry.getValue().stroke.owner().equals(owner)
                        && entry.getValue().stroke.dimension().equals(dim));
        removeTailsIf(tail -> tail.owner().equals(owner) && tail.dimension().equals(dim));
    }

    /** 重建指定维度的已保存笔画显示：只清缓存并排队，实际创建由 tick 分批完成。 */
    public void rebuildDimension(MinecraftServer server, BrushRepository repository, String dimension) {
        Iterator<Map.Entry<UUID, List<CommittedSpan>>> it = committed.entrySet().iterator();
        while (it.hasNext()) {
            List<CommittedSpan> spans = it.next().getValue();
            Iterator<CommittedSpan> spanIt = spans.iterator();
            while (spanIt.hasNext()) {
                CommittedSpan span = spanIt.next();
                if (span.ref().dimension().equals(dimension)) {
                    removeCoverageRange(span.ref());
                    span.display().remove();
                    spanIt.remove();
                }
            }
            if (spans.isEmpty()) {
                it.remove();
            }
        }
        pending.entrySet().removeIf(entry ->
                entry.getValue().ref().dimension().equals(dimension));
        deferred.entrySet().removeIf(entry ->
                entry.getValue().stroke.dimension().equals(dimension));
        removeTailsIf(tail -> tail.dimension().equals(dimension));
        scanCursor = 0;
    }

    /** 规则开启沿重建：只清理并重新排队，不在单 tick 创建所有显示。 */
    public void rebuildAll(MinecraftServer server, BrushRepository repository) {
        for (List<CommittedSpan> spans : committed.values()) {
            for (CommittedSpan span : spans) {
                span.display().remove();
            }
        }
        committed.clear();
        coverage.clear();
        pending.clear();
        deferred.clear();
        removeTailsIf(tail -> true);
        scanCursor = 0;
    }

    /** 规则关闭/停服：回收全部显示（包含待创建项） */
    public void clearAll() {
        for (VirtualDisplay display : liveSegments.values()) {
            display.remove();
        }
        liveSegments.clear();
        liveBases.clear();
        liveSmooths.clear();
        for (List<CommittedSpan> spans : committed.values()) {
            for (CommittedSpan span : spans) {
                span.display().remove();
            }
        }
        committed.clear();
        coverage.clear();
        pending.clear();
        deferred.clear();
        removeTailsIf(tail -> true);
        for (VirtualDisplay tip : tips.values()) {
            tip.remove();
        }
        tips.clear();
        tipKinds.clear();
        tipWidths.clear();
        tipSmooths.clear();
        scanCursor = 0;
    }

    /** 当前实际显示总数：静态跨度 + 活动段 + 笔尖 + 交接尾段 */
    public int displayCount() {
        return committedEntities() + liveSegments.size() + tips.size() + tails.size();
    }

    /** 已创建显示实体数（跨度；合并后小于覆盖的原始段数） */
    public int committedCount() {
        return committedEntities();
    }

    public int pendingCount() {
        return pending.size();
    }

    /** 某笔某段是否已经实际创建并进入可见集合（pending 不算） */
    boolean isSegmentCommitted(UUID strokeId, int segmentIndex) {
        return coverage.containsKey(BrushRepository.displayKey(strokeId, segmentIndex));
    }

    /** 某笔待创建跨度覆盖的原始段数（交接与队列测试观察用） */
    int pendingSegmentsFor(UUID strokeId) {
        int count = 0;
        String prefix = strokeId + ":";
        for (Map.Entry<String, Pending> entry : pending.entrySet()) {
            if (entry.getKey().startsWith(prefix)) {
                count += entry.getValue().ref().segCount();
            }
        }
        return count;
    }

    /** 按条件回收尾段（撤销范围、维度重建、规则关闭） */
    private void removeTailsIf(java.util.function.Predicate<TailDisplay> predicate) {
        Iterator<Map.Entry<UUID, TailDisplay>> it = tails.entrySet().iterator();
        while (it.hasNext()) {
            TailDisplay tail = it.next().getValue();
            if (predicate.test(tail)) {
                tail.display().remove();
                it.remove();
            }
        }
    }

    /** 测试观察用：注入尾段，验证计数、范围回收与超时 */
    void putTailForTest(UUID strokeId, UUID owner, String dimension, BrushDisplayHandle display) {
        tails.put(strokeId, new TailDisplay(display, owner, dimension,
                BrushLimits.HANDOFF_MAX_WAIT_TICKS));
    }

    /** 测试观察用：当前尾段数 */
    int tailCount() {
        return tails.size();
    }

    /** 测试观察用：注入已创建显示，验证 committed 回收调用 remove。 */
    void putCommittedForTest(BrushSegmentRef ref, BrushDisplayHandle display) {
        putCommitted(ref, display);
    }

    /** 测试观察用：确认缓存只持有轻量跨度引用。 */
    List<BrushSegmentRef> pendingRefs() {
        List<BrushSegmentRef> refs = new ArrayList<>();
        for (Pending value : pending.values()) {
            refs.add(value.ref());
        }
        return refs;
    }

    private static double nearestDistanceSqr(BrushStroke stroke, List<BrushObserver> observers) {
        double best = Double.MAX_VALUE;
        for (BrushObserver observer : observers) {
            if (!observer.dimension().equals(stroke.dimension())) {
                continue;
            }
            best = Math.min(best, stroke.distanceToSqr(observer.position()));
        }
        return best;
    }

    static double nearestDistanceSqr(BrushSegmentRef ref, List<BrushObserver> observers,
                                     Map<UUID, Double> byStroke) {
        // 活动段每段包围盒不同，不能按 strokeId 共享首个段的距离；最终笔画才共享 AABB。
        if (ref.preview()) {
            return nearestDistanceSqrNoCache(ref, observers);
        }
        return byStroke.computeIfAbsent(ref.strokeId(),
                ignored -> nearestDistanceSqrNoCache(ref, observers));
    }

    private static double nearestDistanceSqrNoCache(BrushSegmentRef ref, List<BrushObserver> observers) {
        double best = Double.MAX_VALUE;
        for (BrushObserver observer : observers) {
            if (!observer.dimension().equals(ref.dimension())) {
                continue;
            }
            best = Math.min(best, ref.distanceToSqr(observer.position()));
        }
        return best;
    }

    /** 细杆变换：起点定位、旋转对齐、截面 w×w、长度拉伸 */
    static Transformation segmentTransform(Vec3 a, Vec3 b, float width) {
        Vec3 direction = b.subtract(a);
        double span = direction.length();
        if (span <= 0) {
            return null;
        }
        Vector3f axis = new Vector3f((float) direction.x, (float) direction.y, (float) direction.z).normalize();
        Quaternionf rotation = new Quaternionf().rotationTo(new Vector3f(0, 0, 1), axis);
        Vector3f translation = rotation.transform(
                new Vector3f(-width / 2, -width / 2, 0), new Vector3f());
        return new Transformation(translation, rotation,
                new Vector3f(width, width, (float) span), new Quaternionf());
    }

    /** 贴面细杆变换：截面沿面法线对齐，粗笔贴合墙面不埋入 */
    static Transformation wallRodTransform(Vec3 a, Vec3 b, Vec3 normal, float width) {
        double span = b.subtract(a).length();
        if (span <= 0) {
            return null;
        }
        return BrushGeometry.wallSegment(a, b, normal, width).transformation();
    }

    /**
     * 物品条痕变换：客户端完整渲染链会把模型中心平移到原点，
     * 这里把平面中心放到线段中点（相对实体基点 a）。
     */
    static Transformation itemStreakTransform(Vec3 a, Vec3 b, float width) {
        Vec3 direction = b.subtract(a);
        double span = direction.length();
        if (span <= 0) {
            return null;
        }
        Vector3f axis = new Vector3f((float) direction.x, (float) direction.y, (float) direction.z).normalize();
        Quaternionf align = new Quaternionf().rotationTo(new Vector3f(0, 0, 1), axis);
        Quaternionf standUp = new Quaternionf().rotationX((float) (Math.PI / 2));
        Vector3f translation = align.transform(new Vector3f(0, 0, (float) (span / 2)), new Vector3f());
        return new Transformation(translation, align,
                new Vector3f(width, width, (float) span), standUp);
    }

    private static ServerLevel levelFor(MinecraftServer server, String dimension) {
        if (server == null) {
            return null;
        }
        for (ServerLevel level : server.getAllLevels()) {
            if (MagicBrushServices.dimensionId(level).equals(dimension)) {
                return level;
            }
        }
        return null;
    }
}
