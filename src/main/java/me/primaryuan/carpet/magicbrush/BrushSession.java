package me.primaryuan.carpet.magicbrush;

import me.primaryuan.carpet.i18n.ServerI18n;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * 单个玩家的绘画会话：READY（抬笔）/ DRAWING（落笔）两态。
 *
 * <p>会话只依赖 {@link BrushPlayerView}（窄接口，可测）与 {@link BrushRepository}
 * （数据层），显示交互经 {@link Host} 由管理器桥接到渲染器。每笔属于一个维度；
 * 已保存点是世界坐标，不随玩家移动。玩家绘画时正常移动、跳跃和转视角：
 * 笔尖沿准星探测，停在第一个有碰撞的方块表面朝玩家一侧（贴面），范围内无命中
 * 时按原距离在空中定位。</p>
 *
 * <p>同一贴面区域（法线同向、同一平行平面）可连续采样；扫出墙面、扫到另一平面
 * 或连线被墙角/窄柱阻挡时自动结束旧笔并在新位置续画，保持落笔状态，两个区域间
 * 没有连接线。同一 tick 换材与跨界只提交一次旧笔。</p>
 */
public final class BrushSession {

    public enum PenState { READY, DRAWING }

    public enum TickOutcome { CONTINUE, ENDED }

    private enum FinishResult { COMMITTED, EMPTY, FAILED }

    private enum FinalAppend { NONE, APPENDED, TRUNCATED }

    /** 已提交笔画的最后可见段：起点、终点与外观，用于生成交接尾段 */
    private static final class TailSource {
        final UUID strokeId;
        final Vec3 from;
        final Vec3 to;
        final String material;
        final float width;
        final Vec3 normal;
        final int firstSegment;
        final int lastSegment;

        TailSource(UUID strokeId, Vec3 from, Vec3 to, String material, float width,
                   Vec3 normal, int firstSegment, int lastSegment) {
            this.strokeId = strokeId;
            this.from = from;
            this.to = to;
            this.material = material;
            this.width = width;
            this.normal = normal;
            this.firstSegment = firstSegment;
            this.lastSegment = lastSegment;
        }
    }

    /** 会话持有的交接尾段：覆盖段实际创建或等待超时后回收 */
    private static final class TailRef {
        final UUID strokeId;
        final int firstSegment;
        final int lastSegment;
        int wait;

        TailRef(UUID strokeId, int firstSegment, int lastSegment, int wait) {
            this.strokeId = strokeId;
            this.firstSegment = firstSegment;
            this.lastSegment = lastSegment;
            this.wait = wait;
        }
    }

    /** 已采样、等待释放的固定段批次；remaining 为还需等待的 tick 数 */
    private static final class SealedBatch {
        final List<BrushSegmentRef> refs;
        int remaining;

        SealedBatch(List<BrushSegmentRef> refs, int remaining) {
            this.refs = refs;
            this.remaining = remaining;
        }
    }

    private static final Logger LOGGER = LogManager.getLogger("MagicBrush");

    /** 显示交互桥：管理器实现，测试用假实现 */
    public interface Host {
        /** 返回实际状态：已存在 / 已入待创建队列 / 无法登记 */
        SegmentDisplay addSegment(BrushSegmentRef ref);

        /**
         * 提交后用最终笔画替换本笔全部段引用，并补齐缺失显示。
         * delayTicks 为最早显示时间：期间附近扫描与直接创建都不得让该笔出现，
         * 用于让固定跨度等旧线头按平滑度完成过渡。
         */
        void ensureStroke(BrushStroke stroke, int delayTicks);

        void removePreview(UUID strokeId);

        /** 活动线段：从最后采样点连到当前笔尖（落笔中每 tick 更新，按 smooth 插值）；
         *  normal 为本笔贴面法线，空中为 null */
        void updateLiveSegment(BrushPlayerView player, Vec3 from, Vec3 to,
                               String material, float width, Vec3 normal, int smooth);

        void clearLiveSegment(UUID playerId);

        /** 笔尖更新；smooth 为当前会话平滑度（tick），用于客户端插值时长 */
        void updateTip(BrushPlayerView player, Vec3 pos, ItemStack hand, DyeColor forcedColor,
                       float width, int smooth);

        /**
         * 旧笔交接尾段：换材/跨面/抬笔后立即重落笔时，把旧笔最后可见段冻结成独立显示，
         * 新笔立刻接管活动线头。尾段保留到其覆盖段实际创建或有界超时。
         */
        void holdTail(BrushPlayerView player, UUID strokeId, Vec3 from, Vec3 to,
                      String material, float width, Vec3 normal, int smooth,
                      int firstSegment, int lastSegment);

        /** 回收交接尾段（覆盖段已创建、撤销或清画） */
        void removeTail(UUID strokeId);

        /** 回收笔尖（会话结束时） */
        void removeTip(UUID playerId);

        /** 某笔某段是否已实际创建并同步；用于抬笔尾段交接 */
        boolean isSegmentDisplayed(UUID strokeId, int segmentIndex);

        /** 其他活动会话已保留的段数（同作者同维度） */
        int activeSegments(UUID excludePlayerId, UUID owner, String dimension);

        /** 其他活动会话已保留的全部段数（世界总预算） */
        int activeSegments(UUID excludePlayerId);
    }

    public enum SegmentDisplay { PRESENT, QUEUED, FAILED }

    private final BrushPlayerView player;
    private final BrushRepository repository;
    private final Host host;
    private final String dimension;

    private PenState state = PenState.READY;
    /** 固定颜色覆盖；null = 笔触跟随手持物品 */
    private DyeColor forcedColor;
    public enum Tool { INK, BLOCK, ITEM, AUTO, ERASER }
    private Tool tool = Tool.INK;
    private DyeColor ink = DyeColor.WHITE;
    private boolean snap = true;
    private BrushTarget selection;
    private int previewTicks;
    private BrushNeighborhood lastIndex;
    private Vec3 lastAimEye;
    private Vec3 lastAimView;
    private boolean lastErase;
    private int aimAge;
    private Vec3 joinOffset = Vec3.ZERO;

    private BrushTarget previewTarget() {
        var index = repository.neighborhood();
        boolean erase = tool == Tool.ERASER;
        Vec3 eye = player.eye();
        Vec3 view = player.view();
        if (lastIndex != index || erase != lastErase || !eye.equals(lastAimEye)
                || !view.equals(lastAimView) || ++aimAge >= 4) {
            selection = BrushTarget.pick(repository, player, !erase);
            lastIndex = index;
            lastErase = erase;
            lastAimEye = eye;
            lastAimView = view;
            aimAge = 0;
        }
        return selection;
    }


    public Tool tool() { return tool; }
    public boolean snapping() { return snap; }
    public boolean setSnapping(boolean value) { snap = value; return true; }
    public boolean setTool(Tool value) {
        if (!endPen()) return false;
        tool = value;
        forcedColor = null;
        selection = null;
        lastIndex = null;
        return true;
    }

    BrushTarget eraseTarget() {
        BrushTarget aim = BrushTarget.pick(repository, player, false);
        return aim != null && selection != null && aim.stroke().id().equals(selection.stroke().id())
                ? aim : null;
    }

    /** 本笔材质（落笔时捕获，见 BrushMaterials） */
    private String strokeMaterial = BrushMaterials.DEFAULT;
    private float width = (float) BrushLimits.DEFAULT_WIDTH;
    private double depth = BrushLimits.DEFAULT_DEPTH;
    /** 笔尖/线头客户端插值 tick 数（0=立即更新的对照） */
    private int smooth = BrushLimits.DEFAULT_SMOOTH;
    /** 最近一次笔尖定位是否贴墙（动作栏提示用） */
    private boolean tipOnWall;

    private BrushStroke failedDraft;

    public boolean hasDraft() {
        return failedDraft != null;
    }

    public boolean resolveDraft(boolean retry) {
        if (failedDraft == null) {
            player.message(ServerI18n.tr("carpetprimaryuan.magicbrush.draft.empty"));
            return false;
        }
        if (retry) {
            var result = repository.commit(failedDraft);
            if (!result.ok()) {
                player.message(ServerI18n.tr(result.failed(BrushRepository.Failure.IO_FAILURE)
                        ? "carpetprimaryuan.magicbrush.draft.pending" : messageKey(result.failure())));
                return false;
            }
            host.ensureStroke(failedDraft, 0);
            player.actionBar(ServerI18n.tr("carpetprimaryuan.magicbrush.stroke.saved", failedDraft.segmentCount()));
        } else {
            player.actionBar(ServerI18n.tr("carpetprimaryuan.magicbrush.draft.discarded"));
        }
        failedDraft = null;
        return true;
    }

    private UUID currentStrokeId;
    private final List<Vec3> currentPoints = new ArrayList<>();
    /** 本笔贴面法线（朝玩家一侧）；null = 空中笔画。同一笔只在同一贴面区域 */
    private Vec3 strokeNormal;
    /** 本笔贴面平面偏移（法线·采样点），与法线一起构成区域标识 */
    private double strokePlaneOffset;
    /** 本 tick 新采样、等待释放的固定段 */
    private final List<BrushSegmentRef> heldSegments = new ArrayList<>();
    /**
     * 已采样待释放的固定段批次：客户端活动线头按 smooth tick 插值，
     * 固定段晚同样 tick 数释放，视觉交接才与线头进度一致。
     */
    private final List<SealedBatch> sealedBatches = new ArrayList<>();
    /** 最近一次已释放的固定段；静止时活动尾段可能仍覆盖这一批 */
    private List<BrushSegmentRef> lastReleasedSegments = List.of();
    /** 最近一次活动线头覆盖的固定段范围：切换笔时整段转成交接尾段 */
    private TailSource liveTail;
    /** 最近提交笔画的可见范围：切换笔或立即重落笔时转成交接尾段 */
    private TailSource lastTail;
    /** 活动交接尾段（上限 2 个，按最旧先回收） */
    private final List<TailRef> tails = new ArrayList<>();
    private static final int MAX_TAILS = 2;
    private int strokeTicks;
    private Vec3 lastSample;
    private Vec3 lastEye;
    /** 抬笔后保留活动尾段若干 tick，等延迟固定段进入可见队列 */
    private int liveHoldTicks;
    /** 抬笔后等待实际创建的活动尾段范围；null 表示没有待交接笔画 */
    private UUID handoffStrokeId;
    private int handoffFirstSegment = -1;
    private int handoffLastSegment = -1;
    private int handoffWaitTicks;

    BrushSession(BrushPlayerView player, String dimension, BrushRepository repository, Host host) {
        this.player = player;
        this.dimension = dimension;
        this.repository = repository;
        this.host = host;
    }

    public BrushPlayerView player() {
        return player;
    }

    public String dimension() {
        return dimension;
    }

    public PenState penState() {
        return state;
    }

    /** 本笔材质（进行中或最近一笔） */
    public String strokeMaterial() {
        return strokeMaterial;
    }

    /** 状态命令所见材质：绘制中为本笔捕获材质，抬笔时为当前取材 */
    public String statusMaterial() {
        return state == PenState.DRAWING ? strokeMaterial : currentMaterial();
    }

    /** 固定颜色覆盖；null = 跟随手持 */
    public DyeColor forcedColor() {
        return forcedColor;
    }

    public float width() {
        return width;
    }

    public double depth() {
        return depth;
    }

    /** 笔尖/线头客户端插值平滑度（tick） */
    public int smooth() {
        return smooth;
    }

    /** 本笔是否贴面（绘制中或最近一笔所在区域） */
    public boolean strokeOnWall() {
        return strokeNormal != null;
    }

    /** 笔尖当前是否贴墙（最近一次定位结果，动作栏提示用） */
    public boolean tipOnWall() {
        return tipOnWall;
    }

    public UUID currentStrokeId() {
        return currentStrokeId;
    }

    public List<Vec3> currentPoints() {
        return List.copyOf(currentPoints);
    }

    /** F 键或 pen down/up 的状态切换；返回是否改变了状态 */
    public boolean togglePen() {
        if (state == PenState.READY) {
            return startPen();
        }
        return endPen();
    }

    /** 落笔（幂等）：只读与额度预检，不足时提示并拒绝 */
    public boolean startPen() {
        return startPen(true);
    }

    private boolean startPen(boolean userAction) {
        if (hasDraft()) {
            player.message(ServerI18n.tr("carpetprimaryuan.magicbrush.draft.pending"));
            return false;
        }
        if (tool == Tool.ERASER) return false;
        if (state == PenState.DRAWING) {
            return true;
        }
        if (repository.isReadOnly()) {
            player.message(ServerI18n.tr("carpetprimaryuan.magicbrush.readonly"));
            return false;
        }
        if (!repository.hasRoomFor(player.uuid(), dimension, 0)) {
            player.message(ServerI18n.tr("carpetprimaryuan.magicbrush.stroke.budget"));
            return false;
        }
        // 抬笔/换材/跨面后的交接尚未完成就重新落笔：旧活动显示转成交接尾段，
        // 新笔立即接管活动线头，旧覆盖保留到整段固定段真正创建。
        if (handoffStrokeId != null && lastTail != null
                && lastTail.strokeId.equals(handoffStrokeId)) {
            holdTail(lastTail);
        }
        currentStrokeId = UUID.randomUUID();
        liveTail = null;
        currentPoints.clear();
        heldSegments.clear();
        sealedBatches.clear();
        lastReleasedSegments = List.of();
        strokeTicks = 0;
        lastSample = null;
        strokeNormal = null;
        strokePlaneOffset = 0;
        liveHoldTicks = 0;
        clearHandoff();
        strokeMaterial = currentMaterial();
        joinOffset = Vec3.ZERO;
        state = PenState.DRAWING;
        if (snap && userAction) {
            BrushTarget target = BrushTarget.pick(repository, player, true);
            if (target != null) {
                depth = player.eye().distanceTo(target.point());
                var surface = cursorNow();
                if (target.stroke().wall()) {
                    double reach = Math.min(BrushLimits.MAX_DEPTH, depth + target.stroke().width() + width);
                    var hit = player.probe(player.eye(), BrushGeometry.cursor(player.eye(), player.view(), reach));
                    if (hit != null && hit.normal().dot(target.stroke().normal()) > 0.99
                            && hit.point().distanceTo(target.point()) <= target.stroke().width() + width) {
                        depth = reach;
                        surface = cursorNow();
                    }
                }
                if (!surface.wall() || surface.point().distanceTo(target.point()) <= 0.35) {
                    if (!surface.wall()) joinOffset = target.point().subtract(surface.point());
                    seedStroke(new BrushGeometry.Cursor(target.point(), surface.normal()));
                    if (surface.wall()) {
                        strokePlaneOffset = BrushGeometry.planeOffset(surface.normal(), surface.point());
                    }
                }
            }
        }
        host.clearLiveSegment(player.uuid());
        // 笔尖继续保留并随绘制前端更新；活动段从同一 cursor 起步，
        // 落笔瞬间不产生“笔尖消失/线头另起”的空档。
        return true;
    }

    /** 保护断笔：只提交已确认的点，不补入当前位置（异常速度/传送时用） */
    public void breakStroke(boolean silent) {
        if (state != PenState.DRAWING) {
            return;
        }
        finishStroke(silent, false);
    }

    /** 抬笔（幂等）：补最终点并提交；保存失败提示且状态仍回到抬笔 */
    public boolean endPen() {
        if (state != PenState.DRAWING) {
            return true;
        }
        FinalAppend append = appendFinalPoint();
        if (append == FinalAppend.APPENDED) {
            extendLiveTail();
        }
        FinishResult result = finishStroke(false, append == FinalAppend.TRUNCATED);
        return result != FinishResult.FAILED;
    }

    /** off/规则关闭/异常退出：尽力提交，回收活动线段与笔尖 */
    public void end(boolean silent) {
        if (state == PenState.DRAWING) {
            FinalAppend append = appendFinalPoint();
            if (append == FinalAppend.APPENDED) {
                extendLiveTail();
            }
            finishStroke(silent, append == FinalAppend.TRUNCATED);
        }
        liveHoldTicks = 0;
        clearHandoff();
        sealedBatches.clear();
        for (TailRef tail : tails) {
            host.removeTail(tail.strokeId);
        }
        tails.clear();
        lastTail = null;
        host.clearLiveSegment(player.uuid());
        host.removeTip(player.uuid());
    }

    /** 修改颜色：设为固定颜色覆盖（落笔中先提交本笔）；null 表示跟随手持 */
    public boolean setColor(DyeColor dye) {
        if (state == PenState.DRAWING && !endPen()) {
            return false;
        }
        tool = dye == null ? Tool.AUTO : Tool.INK;
        forcedColor = dye;
        if (dye != null) ink = dye;
        strokeMaterial = currentMaterial();
        return true;
    }

    public boolean setWidth(float value) {
        if (!BrushLimits.widthInLimits(value)) {
            return false;
        }
        if (state == PenState.DRAWING && !endPen()) {
            return false;
        }
        width = value;
        return true;
    }

    public boolean setDepth(double value) {
        if (!BrushLimits.depthInLimits(value)) {
            return false;
        }
        if (state == PenState.DRAWING && !endPen()) {
            return false;
        }
        depth = value;
        return true;
    }

    /** 修改平滑度（tick）：抬笔时可调；落笔中先提交本笔，下一笔生效 */
    public boolean setSmooth(int value) {
        if (!BrushLimits.smoothInLimits(value)) {
            return false;
        }
        if (state == PenState.DRAWING && !endPen()) {
            return false;
        }
        smooth = value;
        return true;
    }

    /**
     * 撤销/清画后按笔画 ID 取消交接状态：已清除的笔画不得在下次落笔时
     * 重新生成临时尾段，也不得继续保留活动线头到超时。
     */
    public void cancelStrokeHandoff(java.util.Collection<UUID> strokeIds) {
        if (strokeIds == null || strokeIds.isEmpty()) {
            return;
        }
        if (handoffStrokeId != null && strokeIds.contains(handoffStrokeId)) {
            clearHandoff();
            liveHoldTicks = 0;
            host.clearLiveSegment(player.uuid());
        }
        if (lastTail != null && strokeIds.contains(lastTail.strokeId)) {
            lastTail = null;
        }
        if (liveTail != null && strokeIds.contains(liveTail.strokeId)) {
            liveTail = null;
        }
        Iterator<TailRef> it = tails.iterator();
        while (it.hasNext()) {
            TailRef tail = it.next();
            if (strokeIds.contains(tail.strokeId)) {
                host.removeTail(tail.strokeId);
                it.remove();
            }
        }
    }

    /** 管理员清画联动：取消交接、丢弃进行中的笔迹与待登记的已提交笔画（不提交、不提示） */
    public void discardActiveStroke() {
        failedDraft = null;
        for (TailRef tail : tails) {
            host.removeTail(tail.strokeId);
        }
        tails.clear();
        lastTail = null;
        liveTail = null;
        // 抬笔等待交接的活动线头也必须立即结束，不能继续显示到超时
        if (handoffStrokeId != null) {
            clearHandoff();
            liveHoldTicks = 0;
            host.clearLiveSegment(player.uuid());
        }
        if (state != PenState.DRAWING) {
            return;
        }
        heldSegments.clear();
        sealedBatches.clear();
        lastReleasedSegments = List.of();
        currentPoints.clear();
        strokeTicks = 0;
        lastSample = null;
        strokeNormal = null;
        strokePlaneOffset = 0;
        liveHoldTicks = 0;
        clearHandoff();
        if (currentStrokeId != null) {
            host.removePreview(currentStrokeId);
        }
        host.clearLiveSegment(player.uuid());
    }

    /** 当前取材物品：副手非空优先，否则主手 */
    private ItemStack materialItem() {
        ItemStack offhand = player.offhandItem();
        return offhand.isEmpty() ? player.mainHandItem() : offhand;
    }

    /** 当前应使用的笔触材质：固定颜色优先，否则副手优先、主手其次 */
    private String currentMaterial() {
        ItemStack hand = materialItem();
        String material = BrushMaterials.fromItem(hand);
        return switch (tool) {
            case INK, ERASER -> {
                if (forcedColor == null && !hand.isEmpty() && material.startsWith("dye:")) {
                    ink = BrushColors.byName(material.substring(4));
                }
                yield "ink:" + ink.getName();
            }
            case BLOCK -> material.startsWith("block:") ? material : BrushMaterials.DEFAULT;
            case ITEM -> BrushMaterials.itemMaterial(hand);
            case AUTO -> material;
        };
    }

    /**
     * 笔尖一次定位（同一更新内复用）：沿准星探测最远 depth 格，命中碰撞面时
     * 贴在表面朝玩家一侧（沿法线偏移半个截面加安全间隙）；未命中按原距离空中定位。
     */
    private BrushGeometry.Cursor cursorNow() {
        Vec3 eye = player.eye();
        Vec3 max = BrushGeometry.cursor(eye, player.view(), depth);
        if (state == PenState.DRAWING) max = max.add(joinOffset);
        try {
            BrushPlayerView.Surface hit = player.probe(eye, max);
            if (hit != null) {
                Vec3 point = BrushGeometry.surfacePoint(hit.point(), hit.normal(), tool == Tool.INK ? width * 0.2f : width);
                return new BrushGeometry.Cursor(point, hit.normal());
            }
        } catch (RuntimeException e) {
            // 探测异常按原有空中定位回退，不中断绘画
            return BrushGeometry.Cursor.air(max);
        }
        return BrushGeometry.Cursor.air(max);
    }

    /** 笔尖是否仍在本笔贴面区域（空中与空中恒同区） */
    private boolean sameRegion(BrushGeometry.Cursor cursor) {
        double plane = cursor.normal() == null
                ? 0
                : BrushGeometry.planeOffset(cursor.normal(), cursor.point());
        return BrushGeometry.sameSurface(strokeNormal, strokePlaneOffset,
                cursor.normal(), plane);
    }

    /**
     * 连线检查：lastSample 到笔尖的直杆是否被碰撞方块穿过（墙角、窄柱）。
     * 只有准备连接采样点时才调用；命中点必须严格落在两点之间。
     */
    private boolean connectorBlocked(Vec3 from, Vec3 to) {
        double dist = from.distanceTo(to);
        if (dist < 1.0e-4) {
            return false;
        }
        try {
            BrushPlayerView.Surface hit = player.probe(from, to);
            if (hit == null) {
                return false;
            }
            return hit.point().distanceTo(from) < dist - 1.0e-4;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * 跨界/阻挡分笔：旧笔按已确认点静默提交（不补入新区域点，两个区域间没有
     * 连接线），新笔从当前笔尖续起并保持落笔状态。保存失败补发失败提示。
     */
    private boolean splitStroke(BrushGeometry.Cursor cursor) {
        // 跨面：旧尾段由新笔接手，旧笔立即显示（延后等待会留下空档）
        FinishResult result = finishStroke(true, false, 0);
        if (result == FinishResult.FAILED) {
            player.message(ServerI18n.tr(hasDraft() ? "carpetprimaryuan.magicbrush.draft.pending" : "carpetprimaryuan.magicbrush.stroke.save_failed"));
            return false;
        }
        if (!startPen(false)) {
            return false;
        }
        seedStroke(cursor);
        return true;
    }

    /** 新笔从指定笔尖起步（自动续笔与换材续笔共用） */
    private void seedStroke(BrushGeometry.Cursor cursor) {
        currentPoints.add(cursor.point());
        lastSample = cursor.point();
        strokeNormal = cursor.normal();
        strokePlaneOffset = cursor.normal() == null
                ? 0
                : BrushGeometry.planeOffset(cursor.normal(), cursor.point());
    }

    /**
     * 每 tick（主线程，玩家移动已处理）：状态检查、断笔保护、笔尖与采样。
     * 结束会话（死亡/旁观/骑乘/换维度）时返回 ENDED，管理器负责移除。
     */
    public TickOutcome tick() {
        if (!player.isAlive() || player.isSpectator() || player.isPassenger()
                || !player.dimension().equals(dimension)) {
            end(true);
            return TickOutcome.ENDED;
        }

        Vec3 eye = player.eye();
        // 异常速度保护：相邻 tick 眼睛位移超过 4 格时断笔——只提交已确认的点，
        // 不补入跳跃后的笔尖位置（否则会保存一根贯穿远处的长线）
        if (lastEye != null && state == PenState.DRAWING
                && eye.distanceToSqr(lastEye) > BrushLimits.EYE_JUMP_PROTECTION * BrushLimits.EYE_JUMP_PROTECTION) {
            breakStroke(false);
        }
        lastEye = eye;

        // 同一更新内只探测一次，预览/活动线头/采样共用同一贴面定位
        BrushGeometry.Cursor cursor = cursorNow();
        boolean selecting = state == PenState.READY && (snap || tool == Tool.ERASER);
        if (!selecting) lastIndex = null;
        selection = selecting ? previewTarget() : null;
        if (selection != null) {
            cursor = new BrushGeometry.Cursor(selection.point(), selection.stroke().normal());
            if (previewTicks++ % 6 == 0) player.preview(selection.stroke(), selection.point(), tool == Tool.ERASER);
        } else previewTicks = 0;
        tipOnWall = cursor.wall();
        releaseTails();

        if (state == PenState.DRAWING) {
            // 先按平滑度释放到期的固定段；最新采样仍由活动前端表现
            releaseSealedBatches();
            boolean seeded = !currentPoints.isEmpty();
            boolean boundary = seeded && !sameRegion(cursor);
            boolean blocked = false;
            if (!boundary && seeded) {
                // 只有准备连接采样点时才做穿墙检查
                double step = Math.max(BrushLimits.MIN_SAMPLE_STEP,
                        Math.min(width * 0.5, BrushLimits.MAX_SAMPLE_STEP));
                blocked = cursor.point().distanceTo(lastSample) >= step
                        && connectorBlocked(lastSample, cursor.point());
            }
            if (boundary || blocked) {
                if (!splitStroke(cursor)) {
                    // 保存失败或预算不足：保持抬笔（提示已发出），笔尖仍跟随
                    updateTip(cursor);
                    return TickOutcome.CONTINUE;
                }
            } else if (seeded) {
                host.updateLiveSegment(player, lastSample, cursor.point(),
                        strokeMaterial, width, strokeNormal, smooth);
            }
            if (state == PenState.DRAWING) {
                sample(cursor);
                sealHeldSegments();
                // 落笔中有效取材变化：提交本笔并立即以新材质续笔（固定颜色时不拆）。
                // 跨界分笔同 tick 发生时新笔已按当前取材起步，这里不再二次提交。
                if (state == PenState.DRAWING && forcedColor == null) {
                    String now = currentMaterial();
                    if (!now.equals(strokeMaterial)) {
                        if (!endPen()) {
                            // 保存失败已提示；不继续以新材质制造更多必然失败的笔画
                            return TickOutcome.CONTINUE;
                        }
                        if (startPen(false)) {
                            // 换材边界点同时作为新笔起点，保证下一 tick 从 B 继续采样到 C
                            seedStroke(cursor);
                        }
                    }
                }
            }
            if (state == PenState.DRAWING) {
                // 绘制中笔尖仍在前端；与活动段使用同一 cursor 和同一插值
                updateTip(cursor);
            }
        } else {
            boolean holdLive = false;
            if (liveHoldTicks > 0) {
                liveHoldTicks--;
                holdLive = true;
            }
            if (!holdLive && handoffStrokeId != null) {
                if (handoffWaitTicks > 0 && !handoffRangeDisplayed()) {
                    handoffWaitTicks--;
                    holdLive = true;
                } else {
                    clearHandoff();
                }
            }
            if (!holdLive) {
                host.clearLiveSegment(player.uuid());
            }
            updateTip(cursor);
        }
        return TickOutcome.CONTINUE;
    }

    /**
     * 固定段按平滑度延迟释放：活动线头插值 smooth tick，固定段晚同样 tick 数进入
     * 显示队列，客户端看到的线头进度与固定段接上时刻一致（默认 1 tick 与旧行为相同，
     * 下限 1 tick 保证采样批次至少跨一帧交接）。
     */
    private void updateTip(BrushGeometry.Cursor cursor) {
        DyeColor color = selection != null ? DyeColor.LIME : forcedColor;
        if (color == null && tool == Tool.INK) {
            currentMaterial();
            color = ink;
        }
        host.updateTip(player, cursor.point(), materialItem(), color, width, smooth);
    }

    private void releaseSealedBatches() {
        if (sealedBatches.isEmpty()) {
            return;
        }
        Iterator<SealedBatch> it = sealedBatches.iterator();
        while (it.hasNext()) {
            SealedBatch batch = it.next();
            if (--batch.remaining > 0) {
                continue;
            }
            lastReleasedSegments = batch.refs;
            for (BrushSegmentRef ref : batch.refs) {
                host.addSegment(ref);
            }
            it.remove();
        }
    }

    /** 请求渲染器冻结旧尾段并纳入有界跟踪（超出上限时最旧先回收） */
    private void holdTail(TailSource source) {
        host.holdTail(player, source.strokeId, source.from, source.to,
                source.material, source.width, source.normal, smooth,
                source.firstSegment, source.lastSegment);
        tails.add(new TailRef(source.strokeId, source.firstSegment, source.lastSegment,
                BrushLimits.HANDOFF_MAX_WAIT_TICKS));
        while (tails.size() > MAX_TAILS) {
            host.removeTail(tails.remove(0).strokeId);
        }
    }

    /**
     * 抬笔补点成功后扩展交接范围：小幅移动（低于采样间距）时活动线头已更新到
     * B→C，但 liveTail 仍记录上一批 A→B。补点会把 B→C 写入存档，尾段必须
     * 一并等到 B→C 实际创建，否则最后一小截会被提前回收。
     */
    private void extendLiveTail() {
        if (liveTail == null || currentPoints.size() < 2) {
            return;
        }
        int lastSeg = currentPoints.size() - 2;
        if (lastSeg <= liveTail.lastSegment) {
            return;
        }
        liveTail = new TailSource(liveTail.strokeId, liveTail.from,
                currentPoints.get(currentPoints.size() - 1),
                liveTail.material, liveTail.width, liveTail.normal,
                liveTail.firstSegment, lastSeg);
    }

    /** 尾段覆盖的整段固定段是否全部实际创建（只创建末段不够） */
    private boolean tailRangeDisplayed(TailRef tail) {
        for (int seg = tail.firstSegment; seg <= tail.lastSegment; seg++) {
            if (!host.isSegmentDisplayed(tail.strokeId, seg)) {
                return false;
            }
        }
        return true;
    }

    /** 覆盖段已实际创建或等待超时后回收尾段 */
    private void releaseTails() {
        if (tails.isEmpty()) {
            return;
        }
        Iterator<TailRef> it = tails.iterator();
        while (it.hasNext()) {
            TailRef tail = it.next();
            if (tailRangeDisplayed(tail) || --tail.wait <= 0) {
                host.removeTail(tail.strokeId);
                it.remove();
            }
        }
    }

    /** 把本 tick 采样批次封存，等待平滑度对应的 tick 数后释放 */
    private void sealHeldSegments() {
        if (heldSegments.isEmpty()) {
            return;
        }
        int delay = Math.max(1, smooth);
        sealedBatches.add(new SealedBatch(List.copyOf(heldSegments), delay));
        heldSegments.clear();
    }

    private void sample(BrushGeometry.Cursor cursor) {
        Vec3 p = cursor.point();
        strokeTicks++;
        if (strokeTicks > BrushLimits.MAX_STROKE_TICK_COUNT) {
            endPen();
            player.message(ServerI18n.tr("carpetprimaryuan.magicbrush.stroke.limit"));
            return;
        }
        if (!BrushLimits.pointInLimits(p)) {
            breakStroke(false);
            player.message(ServerI18n.tr("carpetprimaryuan.magicbrush.stroke.out_of_range"));
            return;
        }
        if (currentPoints.isEmpty()) {
            currentPoints.add(p);
            strokeNormal = cursor.normal();
            strokePlaneOffset = cursor.normal() == null
                    ? 0
                    : BrushGeometry.planeOffset(cursor.normal(), p);
            lastSample = p;
            return;
        }
        Vec3 last = currentPoints.get(currentPoints.size() - 1);
        double dist = p.distanceTo(last);
        // 间距随粗细放大但有上限：粗笔弧线不因采样变疏而明显变折
        double step = Math.max(BrushLimits.MIN_SAMPLE_STEP,
                Math.min(width * 0.5, BrushLimits.MAX_SAMPLE_STEP));
        if (dist < step) {
            return;
        }
        int segments = (int) Math.floor(dist / step);
        if (segments > BrushLimits.MAX_SEGMENTS_PER_TICK) {
            // 移动过快：不生成贯穿远处的长线，只提交已确认点
            breakStroke(false);
            player.message(ServerI18n.tr("carpetprimaryuan.magicbrush.stroke.too_fast"));
            return;
        }
        int strokeRoom = BrushLimits.MAX_STROKE_SEGMENTS - (currentPoints.size() - 1);
        if (segments > strokeRoom) {
            breakStroke(false);
            player.message(ServerI18n.tr("carpetprimaryuan.magicbrush.stroke.limit"));
            return;
        }
        if (!budgetOk(segments)) {
            breakStroke(false);
            player.message(ServerI18n.tr("carpetprimaryuan.magicbrush.stroke.budget"));
            return;
        }
        Vec3 dir = p.subtract(last).scale(1.0 / dist);
        // 先追加全部点，再用完整快照逐段登记显示（实际创建由渲染器预算队列完成）
        int oldSize = currentPoints.size();
        for (int i = 1; i <= segments; i++) {
            Vec3 point = i == segments ? p : last.add(dir.scale(step * i));
            if (!BrushLimits.pointInLimits(point)) {
                breakStroke(false);
                player.message(ServerI18n.tr("carpetprimaryuan.magicbrush.stroke.out_of_range"));
                return;
            }
            currentPoints.add(point);
        }
        // 活动线头本 tick 覆盖 from→to，对应这次新采的全部小段：整段记录下来，
        // 切换笔时尾段必须覆盖这一整段，而不只是最后两个点。
        liveTail = new TailSource(currentStrokeId,
                currentPoints.get(oldSize - 1), currentPoints.get(currentPoints.size() - 1),
                strokeMaterial, width, strokeNormal,
                oldSize - 1, currentPoints.size() - 2);
        for (int seg = oldSize - 1; seg < currentPoints.size() - 1; seg++) {
            heldSegments.add(BrushSegmentRef.active(currentStrokeId, player.uuid(), dimension, seg,
                    currentPoints.get(seg), currentPoints.get(seg + 1), strokeMaterial, width,
                    strokeNormal));
        }
        lastSample = p;
    }

    /**
     * 抬笔时补最终点：只用已确认的当前位置，不越过单笔/本人/世界/坐标/段长约束。
     * 笔尖已离开本笔区域或连线被阻挡时不补入跨面点（两个区域间没有连接线）。
     * 补不下时返回 TRUNCATED，调用方保存已有的有效点，不追加半截点。
     */
    private FinalAppend appendFinalPoint() {
        BrushGeometry.Cursor cursor;
        try {
            cursor = cursorNow();
            if (snap && lastSample != null) {
                BrushTarget target = BrushTarget.pick(repository, player, true);
                Vec3 end = target == null ? null : target.point();
                if (currentPoints.size() > 2 && currentPoints.stream().anyMatch(point ->
                        point.distanceToSqr(currentPoints.get(0)) > 0.4 * 0.4)) {
                    Vec3 start = currentPoints.get(0);
                    if (lastSample.distanceToSqr(start) > 1e-8
                            && (end == null || start.distanceToSqr(cursor.point()) < end.distanceToSqr(cursor.point()))
                            && !connectorBlocked(player.eye(), start)) end = start;
                }
                if (end != null && end.distanceToSqr(cursor.point()) <= 0.15 * 0.15) {
                    cursor = new BrushGeometry.Cursor(end, cursor.normal());
                }
            }
        } catch (RuntimeException e) {
            return FinalAppend.TRUNCATED;
        }
        Vec3 p = cursor.point();
        if (currentPoints.isEmpty()) {
            if (BrushLimits.pointInLimits(p)) {
                currentPoints.add(p);
                return FinalAppend.APPENDED;
            }
            return FinalAppend.TRUNCATED;
        }
        if (!sameRegion(cursor) || connectorBlocked(lastSample, p)) {
            return FinalAppend.NONE;
        }
        Vec3 last = currentPoints.get(currentPoints.size() - 1);
        double dist = p.distanceTo(last);
        if (dist <= 1.0e-4) {
            return FinalAppend.NONE;
        }
        if (!BrushLimits.pointInLimits(p)) {
            return FinalAppend.TRUNCATED;
        }
        int needed = Math.max(1, (int) Math.ceil(dist / BrushLimits.MAX_ROD_LENGTH));
        int allowed = Math.min(needed, Math.min(BrushLimits.MAX_SEGMENTS_PER_TICK, remainingSegments()));
        if (allowed < needed) {
            return FinalAppend.TRUNCATED;
        }
        Vec3 dir = p.subtract(last).scale(1.0 / dist);
        for (int i = 1; i <= needed; i++) {
            Vec3 point = i == needed ? p : last.add(dir.scale(dist * i / needed));
            if (!BrushLimits.pointInLimits(point)) {
                return FinalAppend.TRUNCATED;
            }
            currentPoints.add(point);
        }
        return FinalAppend.APPENDED;
    }

    /** 剩余可追加段数：单笔、本人当前维度、世界总预算三者取最小，含其他活动会话 */
    private int remainingSegments() {
        int ownSegments = currentPoints.size() - 1;
        int strokeRoom = BrushLimits.MAX_STROKE_SEGMENTS - ownSegments;
        int playerRoom = BrushLimits.MAX_PLAYER_SEGMENTS_PER_DIM
                - repository.savedSegments(player.uuid(), dimension)
                - host.activeSegments(player.uuid(), player.uuid(), dimension)
                - ownSegments;
        int worldRoom = BrushLimits.MAX_TOTAL_SEGMENTS
                - repository.totalSegments()
                - host.activeSegments(player.uuid())
                - ownSegments;
        return Math.max(0, Math.min(strokeRoom, Math.min(playerRoom, worldRoom)));
    }

    /** 段数预算：已保存 + 本笔已采 + 其他活动会话 + 本批新增 */
    private boolean budgetOk(int extraSegments) {
        return extraSegments <= remainingSegments();
    }

    private FinishResult finishStroke(boolean silent, boolean truncated) {
        return finishStroke(silent, truncated, -1);
    }

    /**
     * @param revealDelayTicks 固定跨度最早显示时间；-1 表示按未释放批次计算，
     *                         0 表示立即显示（跨面分笔：旧尾段已被新笔接手）
     */
    private FinishResult finishStroke(boolean silent, boolean truncated, int revealDelayTicks) {
        state = PenState.READY;
        // 活动尾段可能由多个固定段组成；记录本次尚未释放的尾段范围
        // （本 tick 采样、延迟批次与最近一次已释放批次都要覆盖）。
        List<BrushSegmentRef> handoffRefs = new ArrayList<>();
        if (!lastReleasedSegments.isEmpty()) {
            handoffRefs.addAll(lastReleasedSegments);
        }
        // 未释放批次还欠客户端若干 tick 的线头过渡：合并跨度不得早于最晚批次显示
        int revealDelay = revealDelayTicks >= 0 ? revealDelayTicks : Math.max(1, smooth);
        for (SealedBatch batch : sealedBatches) {
            handoffRefs.addAll(batch.refs);
            if (revealDelayTicks < 0) {
                revealDelay = Math.max(revealDelay, batch.remaining);
            }
        }
        handoffRefs.addAll(heldSegments);
        // 切换笔时转成交接尾段：优先活动线头实际覆盖的整段（可能含多个小段），
        // 没有活动线头记录（例如只靠抬笔补点成笔）时退化为最后一段。
        TailSource tail = liveTail != null && liveTail.strokeId.equals(currentStrokeId)
                ? liveTail
                : (currentPoints.size() >= 2
                ? new TailSource(currentStrokeId,
                currentPoints.get(currentPoints.size() - 2),
                currentPoints.get(currentPoints.size() - 1),
                strokeMaterial, width, strokeNormal,
                currentPoints.size() - 2, currentPoints.size() - 2)
                : null);
        // 这些段由提交后的合并跨度统一登记，不再逐段释放
        heldSegments.clear();
        sealedBatches.clear();
        clearHandoff();
        if (currentPoints.size() < 2) {
            lastTail = null;
            currentPoints.clear();
            lastSample = null;
            liveHoldTicks = 0;
            host.clearLiveSegment(player.uuid());
            return FinishResult.EMPTY;
        }
        BrushStroke stroke = new BrushStroke(currentStrokeId, player.uuid(), dimension,
                System.currentTimeMillis(), strokeMaterial, width, strokeNormal, currentPoints);
        BrushRepository.CommitResult result = repository.commit(stroke);
        currentPoints.clear();
        lastSample = null;
        if (result.ok()) {
            // 合并跨度按“最晚未释放批次”的显示时间延后登记：刚采样就抬笔时
            // 固定笔迹不得早于旧线头完成过渡。跨面分笔传 0，旧尾段随即被新笔
            // 接手，立即显示可避免等待期间出现空档。
            host.ensureStroke(stroke, revealDelay);
            lastTail = tail;
            // 保留与平滑度一致的插值 tick；之后以最后一段是否实际创建作为交接条件，
            // 避免队列/预算延迟时尾段提前消失。等待有上限，防止预览长期滞留。
            liveHoldTicks = Math.max(0, smooth);
            handoffStrokeId = stroke.id();
            handoffLastSegment = stroke.segmentCount() - 1;
            handoffFirstSegment = handoffRefs.isEmpty()
                    ? handoffLastSegment
                    : Math.min(handoffRefs.get(0).segIdx(), handoffLastSegment);
            handoffWaitTicks = BrushLimits.HANDOFF_MAX_WAIT_TICKS;
            if (!silent) {
                player.actionBar(ServerI18n.tr("carpetprimaryuan.magicbrush.stroke.saved",
                        stroke.segmentCount()));
                if (truncated) {
                    player.message(ServerI18n.tr("carpetprimaryuan.magicbrush.stroke.truncated"));
                }
            }
            return FinishResult.COMMITTED;
        }
        if (result.failed(BrushRepository.Failure.IO_FAILURE)) failedDraft = stroke;
        // 保存失败：预览回收，已保存画作不变
        lastTail = null;
        liveHoldTicks = 0;
        clearHandoff();
        host.clearLiveSegment(player.uuid());
        host.removePreview(currentStrokeId);
        LOGGER.warn("magicbrush commit failed owner={} stroke={} failure={} detail={}",
                player.uuid(), currentStrokeId, result.failure(), result.detail());
        if (!silent) {
            player.message(ServerI18n.tr(hasDraft() ? "carpetprimaryuan.magicbrush.draft.pending" : messageKey(result.failure())));
        }
        return FinishResult.FAILED;
    }

    /** 活动尾段覆盖的固定段是否全部实际创建（pending 不算） */
    private boolean handoffRangeDisplayed() {
        for (int segment = handoffFirstSegment; segment <= handoffLastSegment; segment++) {
            if (!host.isSegmentDisplayed(handoffStrokeId, segment)) {
                return false;
            }
        }
        return true;
    }

    private void clearHandoff() {
        handoffStrokeId = null;
        handoffFirstSegment = -1;
        handoffLastSegment = -1;
        handoffWaitTicks = 0;
    }

    private static String messageKey(BrushRepository.Failure failure) {
        return switch (failure) {
            case READ_ONLY -> "carpetprimaryuan.magicbrush.readonly";
            case OVER_BUDGET -> "carpetprimaryuan.magicbrush.stroke.budget";
            case INVALID_DATA -> "carpetprimaryuan.magicbrush.stroke.invalid";
            case IO_FAILURE -> "carpetprimaryuan.magicbrush.stroke.save_failed";
            case NO_HISTORY, NONE -> "carpetprimaryuan.magicbrush.stroke.save_failed";
        };
    }
}
