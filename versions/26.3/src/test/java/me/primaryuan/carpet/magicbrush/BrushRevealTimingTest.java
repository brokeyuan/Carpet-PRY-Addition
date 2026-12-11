package me.primaryuan.carpet.magicbrush;

import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import me.primaryuan.carpet.util.TestRegistries;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 延迟显示走真实渲染器：附近扫描、撤销与清画都不得让未到显示时间的笔画提前出现，
 * 也不能在取消后把它重新登记。
 */
class BrushRevealTimingTest {

    private static final double WALL_Z = 1.5;

    @TempDir
    Path tempDir;

    private BrushRepository repo;
    private BrushRenderer renderer;
    private BrushSession session;
    private TestPlayer player;

    @BeforeAll
    static void bootstrap() {
        TestRegistries.bootstrap();
    }

    /** 假玩家：贴面探测按 z=WALL_Z 平面脚本化 */
    private static class TestPlayer implements BrushPlayerView {
        UUID id = UUID.randomUUID();
        Vec3 eye = new Vec3(0, 64, 0);
        Vec3 view = new Vec3(0, 0, 1);
        String dim = "minecraft:overworld";
        boolean probeHit = false;
        List<Component> messages = new ArrayList<>();

        @Override public UUID uuid() { return id; }
        @Override public String name() { return "TestPlayer"; }
        @Override public boolean isAlive() { return true; }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isPassenger() { return false; }
        @Override public String dimension() { return dim; }
        @Override public Vec3 eye() { return eye; }
        @Override public Vec3 view() { return view; }
        @Override public net.minecraft.world.item.ItemStack mainHandItem() {
            return net.minecraft.world.item.ItemStack.EMPTY;
        }
        @Override public net.minecraft.world.item.ItemStack offhandItem() {
            return net.minecraft.world.item.ItemStack.EMPTY;
        }
        @Override public Surface probe(Vec3 from, Vec3 to) {
            if (!probeHit) {
                return null;
            }
            Vec3 dir = to.subtract(from);
            if (Math.abs(dir.z) < 1.0e-9 || dir.z < 0) {
                return null;
            }
            double t = (WALL_Z - from.z) / dir.z;
            if (t < 0 || t > 1) {
                return null;
            }
            return new Surface(from.add(dir.scale(t)), new Vec3(0, 0, -1));
        }
        @Override public void actionBar(Component msg) {}
        @Override public void message(Component msg) { messages.add(msg); }
    }

    /** 会话 → 真实渲染器的桥接 */
    private final class RendererHost implements BrushSession.Host {
        @Override public BrushSession.SegmentDisplay addSegment(BrushSegmentRef ref) {
            return renderer.addSegment(null, ref);
        }

        @Override public void ensureStroke(BrushStroke stroke, int delayTicks) {
            renderer.ensureStroke(null, stroke, delayTicks);
        }

        @Override public void removePreview(UUID strokeId) {
            renderer.removeStrokeDisplays(strokeId);
        }

        @Override public void updateLiveSegment(BrushPlayerView p, Vec3 from, Vec3 to,
                                                String m, float w, Vec3 normal, int smooth) {
            // 无服务端 level 时不创建活动显示；这里只验证固定跨度的显示时间
        }

        @Override public void clearLiveSegment(UUID playerId) {
            renderer.clearLiveSegment(playerId);
        }

        @Override public void updateTip(BrushPlayerView p, Vec3 pos,
                                        net.minecraft.world.item.ItemStack hand,
                                        net.minecraft.world.item.DyeColor color,
                                        float width, int smooth) {
        }

        @Override public void holdTail(BrushPlayerView p, UUID strokeId, Vec3 from, Vec3 to,
                                       String m, float w, Vec3 normal, int smooth,
                                       int firstSeg, int lastSeg) {
            renderer.holdTail(null, p, strokeId, from, to, m, w, normal, smooth,
                    firstSeg, lastSeg);
        }

        @Override public void removeTail(UUID strokeId) {
            renderer.removeTail(strokeId);
        }

        @Override public void removeTip(UUID playerId) {
            renderer.discardTip(playerId);
        }

        @Override public boolean isSegmentDisplayed(UUID strokeId, int segmentIndex) {
            return renderer.isSegmentCommitted(strokeId, segmentIndex);
        }

        @Override public int activeSegments(UUID exclude, UUID owner, String dim) {
            return 0;
        }

        @Override public int activeSegments(UUID exclude) {
            return 0;
        }
    }

    @BeforeEach
    void setup() {
        Path file = tempDir.resolve("magicbrush.json");
        BrushStore store = new BrushStore(file, BrushStore.realIO(file));
        repo = new BrushRepository(store);
        repo.load();
        renderer = new BrushRenderer(repo);
        player = new TestPlayer();
        session = new BrushSession(player, player.dim, repo, new RendererHost());
    }

    private List<BrushObserver> nearObservers() {
        return List.of(new BrushObserver(player.uuid(), player.dim, new Vec3(0, 64, 0)));
    }

    /** 画两 tick 产生可提交的笔画 */
    private void drawBriefly() {
        assertTrue(session.startPen());
        player.eye = new Vec3(0, 64, 0);
        session.tick();
        player.eye = new Vec3(0.4, 64, 0);
        session.tick();
    }

    /** 抬笔后附近扫描不得抢先：到期前无待创建项，到期后才入队 */
    @Test
    void nearbyScanCannotBypassRevealDelay() {
        assertTrue(session.setSmooth(3));
        drawBriefly();
        assertTrue(session.endPen());
        UUID strokeId = repo.strokesIn(player.dim).get(0).id();

        renderer.maintain(nearObservers());
        renderer.maintain(nearObservers());
        renderer.maintain(nearObservers());
        assertEquals(0, renderer.pendingCount(), "到期前附近扫描不得入队");
        assertFalse(renderer.isSegmentCommitted(strokeId, 0));

        // smooth=3：登记当 tick 不扣数，第 3 个后续维护 tick 才到期
        renderer.maintain(nearObservers());
        int segments = repo.strokesIn(player.dim).get(0).segmentCount();
        assertTrue(renderer.pendingCount() > 0, "到期后应由合并跨度入队");
        assertEquals(segments, renderer.pendingSegmentsFor(strokeId),
                "合并跨度覆盖全部原始段");
    }

    /** 跨面分笔立即显示旧笔（旧尾段已被新笔接手，等待会留下空档） */
    @Test
    void splitRevealsOldStrokeImmediately() {
        assertTrue(session.setSmooth(3));
        player.probeHit = true;
        drawBriefly();
        player.probeHit = false;
        player.eye = new Vec3(0.8, 64, 0);
        session.tick();
        assertEquals(BrushSession.PenState.DRAWING, session.penState());
        var strokes = repo.strokesIn(player.dim);
        assertEquals(1, strokes.size());
        assertEquals(strokes.get(0).segmentCount(),
                renderer.pendingSegmentsFor(strokes.get(0).id()),
                "跨面旧笔应立即入队，不等平滑度");
        renderer.maintain(nearObservers());
        assertTrue(renderer.pendingSegmentsFor(strokes.get(0).id()) > 0,
                "到位的跨度保持待创建，不被距离清理");
    }

    /** 落笔中撤销：延迟项必须按笔画取消，等待过期后也不会回来 */
    @Test
    void undoCancelsDeferredDisplayAfterExpiry() {
        assertTrue(session.setSmooth(3));
        drawBriefly();
        assertTrue(session.endPen());
        UUID strokeId = repo.strokesIn(player.dim).get(0).id();

        assertTrue(repo.undo(player.uuid(), player.dim).ok());
        renderer.removeStrokeDisplays(strokeId);
        for (int i = 0; i < 6; i++) {
            renderer.maintain(nearObservers());
        }
        assertEquals(0, renderer.pendingCount(), "撤销后延迟项不得在到期时重新登记");
        assertFalse(renderer.isSegmentCommitted(strokeId, 0));
        assertTrue(repo.strokesIn(player.dim).isEmpty());

        session.end(true);
        for (int i = 0; i < 3; i++) {
            renderer.maintain(nearObservers());
        }
        assertEquals(0, renderer.pendingCount(), "退出会话也不得把撤销的笔画带回来");
    }

    /** 落笔中撤销后立即退出会话：同样不得重新登记 */
    @Test
    void undoThenImmediateExitKeepsStrokeHidden() {
        assertTrue(session.setSmooth(3));
        drawBriefly();
        assertTrue(session.endPen());
        UUID strokeId = repo.strokesIn(player.dim).get(0).id();
        assertTrue(repo.undo(player.uuid(), player.dim).ok());
        renderer.removeStrokeDisplays(strokeId);
        session.end(true);
        for (int i = 0; i < 6; i++) {
            renderer.maintain(nearObservers());
        }
        assertEquals(0, renderer.pendingCount());
        assertFalse(renderer.isSegmentCommitted(strokeId, 0));
    }

    /**
     * P2：按管理器真实顺序（会话先 tick，渲染器后 tick）驱动，
     * 登记延迟的当 tick 不扣数：smooth=d 在登记后的第 d 个 tick 才显示。
     */
    @Test
    void revealWaitsFullTicksInManagerOrder() {
        for (int smooth = 1; smooth <= 3; smooth++) {
            resetWorld();
            assertTrue(session.setSmooth(smooth));
            drawBriefly();
            assertTrue(session.endPen());
            var strokes = repo.strokesIn(player.dim);
            UUID strokeId = strokes.get(strokes.size() - 1).id();

            for (int tick = 1; tick <= smooth; tick++) {
                session.tick();
                renderer.tick(null); // 管理器同 tick 的渲染器维护
                assertEquals(0, renderer.pendingCount(),
                        "smooth=" + smooth + " 第 " + tick + " tick 不应提前入队");
                assertFalse(renderer.isSegmentCommitted(strokeId, 0));
            }
            session.tick();
            renderer.tick(null);
            assertTrue(renderer.pendingCount() > 0,
                    "smooth=" + smooth + " 应在登记后第 " + smooth + " tick 显示");
        }
    }

    /** 延迟 0 立即入队（跨面/换材路径），不等 tick */
    @Test
    void zeroDelayQueuesImmediately() {
        player.eye = new Vec3(0, 64, 0);
        List<Vec3> points = new ArrayList<>();
        points.add(new Vec3(0, 64, 0));
        points.add(new Vec3(0.5, 64, 0));
        BrushStroke stroke = new BrushStroke(UUID.randomUUID(), player.uuid(), player.dim,
                1L, "dye:white", 0.08f, points);
        renderer.ensureStroke(null, stroke, 0);
        assertEquals(stroke.segmentCount(), renderer.pendingSegmentsFor(stroke.id()));
    }

    private void resetWorld() {
        renderer.clearAll();
        session = new BrushSession(player, player.dim, repo, new RendererHost());
    }

    /** 交接尾段计入显示总数，撤销/清画/超时都会回收 */
    @Test
    void tailsCountAndAreReclaimedByScopeAndTimeout() {
        CountingHandle handle = new CountingHandle();
        UUID strokeId = UUID.randomUUID();
        renderer.putTailForTest(strokeId, player.uuid(), player.dim, handle);
        assertEquals(1, renderer.tailCount());
        assertEquals(1, renderer.displayCount(), "尾段必须计入显示预算");

        for (int i = 0; i <= BrushLimits.HANDOFF_MAX_WAIT_TICKS; i++) {
            renderer.maintain(List.of());
        }
        assertEquals(0, renderer.tailCount(), "尾段必须有界超时");
        assertEquals(1, handle.removals);

        CountingHandle other = new CountingHandle();
        UUID otherId = UUID.randomUUID();
        renderer.putTailForTest(otherId, UUID.randomUUID(), "minecraft:the_nether", other);
        renderer.discardOwnerDimension(player.uuid(), player.dim);
        assertEquals(1, renderer.tailCount(), "不同所有者/维度的尾段不受影响");
        renderer.removeStrokeDisplays(otherId);
        assertEquals(0, renderer.tailCount(), "按笔画撤销应回收尾段");
        assertEquals(1, other.removals);
    }

    private static final class CountingHandle implements BrushDisplayHandle {
        int removals;

        @Override
        public void remove() {
            removals++;
        }
    }

    /** 管理员按范围清画：该范围的延迟项一并取消 */
    @Test
    void adminClearCancelsDeferredInScope() {
        assertTrue(session.setSmooth(3));
        drawBriefly();
        assertTrue(session.endPen());
        session.end(true);

        // 与命令同一顺序：先事务清除仓库，再回收该范围显示与延迟项
        assertTrue(repo.clear(player.uuid(), player.dim).ok());
        renderer.discardOwnerDimension(player.uuid(), player.dim);
        for (int i = 0; i < 6; i++) {
            renderer.maintain(nearObservers());
        }
        assertEquals(0, renderer.pendingCount(), "清画后延迟项不得到期重新显示");
    }
}
