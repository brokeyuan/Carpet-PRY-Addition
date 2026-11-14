package me.primaryuan.carpet.magicbrush;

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

/** 显示层合并：共线固定段合并为跨度，曲线与物品条痕保留细节，覆盖表按原段判断 */
class BrushRendererMergeTest {

    @TempDir
    Path tempDir;

    private BrushRepository repo;
    private BrushRenderer renderer;

    @BeforeAll
    static void bootstrap() {
        TestRegistries.bootstrap();
    }

    @BeforeEach
    void setup() {
        Path file = tempDir.resolve("magicbrush.json");
        BrushStore store = new BrushStore(file, BrushStore.realIO(file));
        repo = new BrushRepository(store);
        repo.load();
        renderer = new BrushRenderer(repo);
    }

    /** 一条沿 X 轴的直线笔画 */
    private static BrushStroke straightStroke(UUID id, UUID owner, int segments, float width) {
        List<Vec3> points = new ArrayList<>(segments + 1);
        for (int i = 0; i <= segments; i++) {
            points.add(new Vec3(i * 0.1, 64, 0));
        }
        return new BrushStroke(id, owner, "minecraft:overworld", 1L, "dye:white", width, points);
    }

    /** 90 度直角折线：两段直线方向不同 */
    private static BrushStroke cornerStroke(UUID id, UUID owner) {
        List<Vec3> points = new ArrayList<>();
        for (int i = 0; i <= 10; i++) {
            points.add(new Vec3(i * 0.1, 64, 0));
        }
        for (int i = 1; i <= 10; i++) {
            points.add(new Vec3(1.0, 64, i * 0.1));
        }
        return new BrushStroke(id, owner, "minecraft:overworld", 1L, "dye:red", 0.08f, points);
    }

    /** 圆弧曲线：逐点转向 */
    private static BrushStroke arcStroke(UUID id, UUID owner) {
        List<Vec3> points = new ArrayList<>();
        for (int i = 0; i <= 40; i++) {
            double angle = Math.PI * i / 40.0;
            points.add(new Vec3(2 + Math.cos(angle) * 0.5, 64, 2 + Math.sin(angle) * 0.5));
        }
        return new BrushStroke(id, owner, "minecraft:overworld", 1L, "dye:blue", 0.08f, points);
    }

    /** 物品条痕笔画 */
    private static BrushStroke itemStroke(UUID id, UUID owner, int segments) {
        List<Vec3> points = new ArrayList<>(segments + 1);
        for (int i = 0; i <= segments; i++) {
            points.add(new Vec3(i * 0.1, 64, 0));
        }
        return new BrushStroke(id, owner, "minecraft:overworld", 1L, "item:minecraft:stick", 0.08f, points);
    }

    private static BrushObserver observer(double x) {
        return new BrushObserver(UUID.randomUUID(), "minecraft:overworld", new Vec3(x, 64, 0));
    }

    /** 直线笔画合并为单个跨度，覆盖表仍覆盖全部原始段 */
    @Test
    void straightStrokeMergesIntoSingleSpan() {
        BrushStroke stroke = straightStroke(UUID.randomUUID(), UUID.randomUUID(), 100, 0.08f);
        assertTrue(repo.commit(stroke).ok());
        renderer.ensureStroke(null, stroke);
        List<BrushSegmentRef> refs = renderer.pendingRefs();
        assertEquals(1, refs.size(), "共线段应合并为一个待创建跨度");
        assertEquals(100, refs.get(0).segCount());
        assertEquals(100, renderer.pendingSegmentsFor(stroke.id()));
    }

    /** 直角折线在转角断开，两段各成一个跨度 */
    @Test
    void cornerKeepsTwoSpans() {
        BrushStroke stroke = cornerStroke(UUID.randomUUID(), UUID.randomUUID());
        assertTrue(repo.commit(stroke).ok());
        renderer.ensureStroke(null, stroke);
        List<BrushSegmentRef> refs = renderer.pendingRefs();
        assertEquals(2, refs.size(), "转角处应断开为两个跨度");
        assertEquals(10, refs.get(0).segCount());
        assertEquals(10, refs.get(1).segCount());
        assertEquals(20, renderer.pendingSegmentsFor(stroke.id()));
    }

    /** 曲线超出共线容差自然断开，原始段全部有覆盖 */
    @Test
    void arcBreaksIntoDetailsAndKeepsCoverage() {
        BrushStroke stroke = arcStroke(UUID.randomUUID(), UUID.randomUUID());
        assertTrue(repo.commit(stroke).ok());
        renderer.ensureStroke(null, stroke);
        List<BrushSegmentRef> refs = renderer.pendingRefs();
        assertTrue(refs.size() > 1, "曲线应保留多个跨度");
        int covered = 0;
        for (BrushSegmentRef ref : refs) {
            covered += ref.segCount();
        }
        assertEquals(stroke.segmentCount(), covered, "合并不得丢失任何原始段");
        assertEquals(stroke.segmentCount(), renderer.pendingSegmentsFor(stroke.id()));
    }

    /** 物品条痕不合并，避免贴图拉伸 */
    @Test
    void itemStreaksStayPerSegment() {
        BrushStroke stroke = itemStroke(UUID.randomUUID(), UUID.randomUUID(), 20);
        assertTrue(repo.commit(stroke).ok());
        renderer.ensureStroke(null, stroke);
        List<BrushSegmentRef> refs = renderer.pendingRefs();
        assertEquals(20, refs.size(), "物品条痕应保持逐段");
        for (BrushSegmentRef ref : refs) {
            assertEquals(1, ref.segCount());
        }
    }

    /** 扫描发现按合并跨度登记，附近作品进入队列 */
    @Test
    void scanNearbyRegistersMergedRuns() {
        BrushStroke stroke = straightStroke(UUID.randomUUID(), UUID.randomUUID(), 64, 0.08f);
        assertTrue(repo.commit(stroke).ok());
        renderer.maintain(List.of(observer(3.0)));
        assertTrue(renderer.pendingSegmentsFor(stroke.id()) > 0, "附近作品应被发现");
        assertEquals(1, renderer.pendingRefs().size(), "扫描发现应登记合并跨度");
        assertEquals(64, renderer.pendingSegmentsFor(stroke.id()));
    }

    /** 已创建跨度的覆盖、回收与按所有者/维度清理（测试句柄注入） */
    @Test
    void committedSpanCoverageAndRemoval() {
        CountingHandle handle = new CountingHandle();
        BrushStroke stroke = straightStroke(UUID.randomUUID(), UUID.randomUUID(), 8, 0.08f);
        List<BrushSegmentRef> runs = BrushRenderer.mergedRefs(stroke);
        assertEquals(1, runs.size());
        renderer.putCommittedForTest(runs.get(0), handle);
        for (int i = 0; i < 8; i++) {
            assertTrue(renderer.isSegmentCommitted(stroke.id(), i), "跨度覆盖的每个原始段都算已创建");
        }
        renderer.removeStrokeDisplays(stroke.id());
        assertEquals(1, handle.removals, "按笔画回收应删除跨度实体");
        for (int i = 0; i < 8; i++) {
            assertFalse(renderer.isSegmentCommitted(stroke.id(), i));
        }
        assertEquals(0, renderer.committedCount());
    }

    /** 按所有者/维度清理：跨人跨维度的跨度保留 */
    @Test
    void discardOwnerDimensionKeepsOthers() {
        CountingHandle kept = new CountingHandle();
        CountingHandle removed = new CountingHandle();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        BrushStroke aliceStroke = straightStroke(UUID.randomUUID(), alice, 6, 0.08f);
        BrushStroke bobStroke = straightStroke(UUID.randomUUID(), bob, 6, 0.08f);
        renderer.putCommittedForTest(BrushRenderer.mergedRefs(aliceStroke).get(0), removed);
        renderer.putCommittedForTest(BrushRenderer.mergedRefs(bobStroke).get(0), kept);

        renderer.discardOwnerDimension(alice, "minecraft:overworld");
        assertEquals(1, removed.removals);
        assertEquals(0, kept.removals);
        assertEquals(1, renderer.committedCount());
        assertFalse(renderer.isSegmentCommitted(aliceStroke.id(), 0));
        assertTrue(renderer.isSegmentCommitted(bobStroke.id(), 0));
    }

    /** 提交时附近笔画同步创建：committed 即刻可见，交接判断通过 */
    @Test
    void ensureStrokeQueuesWhenNoServer() {
        BrushStroke stroke = straightStroke(UUID.randomUUID(), UUID.randomUUID(), 4, 0.08f);
        assertTrue(repo.commit(stroke).ok());
        renderer.ensureStroke(null, stroke);
        assertEquals(0, renderer.committedCount(), "无 server 时不得直接创建");
        assertEquals(4, renderer.pendingSegmentsFor(stroke.id()));
        assertFalse(renderer.isSegmentCommitted(stroke.id(), 0), "pending 不算已创建");
    }

    /** 缓弯：逐段检查看起来都平直，整段复核必须断开，不能拉直成一根长杆 */
    @Test
    void gentleArcBreaksByWholeSpanDeviation() {
        int segments = 200;
        double radius = 100.0;
        double stepAngle = 0.002;
        List<Vec3> points = new ArrayList<>(segments + 1);
        for (int i = 0; i <= segments; i++) {
            double a = i * stepAngle;
            points.add(new Vec3(radius * Math.sin(a), 64, radius - radius * Math.cos(a)));
        }
        BrushStroke arc = new BrushStroke(UUID.randomUUID(), UUID.randomUUID(),
                "minecraft:overworld", 1L, "dye:white", 0.08f, points);
        List<BrushSegmentRef> runs = BrushRenderer.mergedRefs(arc);
        assertTrue(runs.size() > 5, "缓弯不得合并为一根直杆，实际跨度 " + runs.size());
        double tolerance = BrushGeometry.mergeDeviation(arc.width());
        int covered = 0;
        for (BrushSegmentRef run : runs) {
            covered += run.segCount();
            assertTrue(BrushGeometry.spanWithinChord(arc.points(),
                            run.segIdx(), run.segIdx() + run.segCount() - 1, tolerance),
                    "每个跨度内所有中间点的偏差都必须落在容差内");
        }
        assertEquals(segments, covered, "合并不得丢失原始段");
    }

    /** 已对齐的跨度重复提交原地复用：不重建、不删除实体 */
    @Test
    void repeatedEnsureStrokeReusesCommittedSpan() {
        CountingHandle handle = new CountingHandle();
        BrushStroke stroke = straightStroke(UUID.randomUUID(), UUID.randomUUID(), 40, 0.08f);
        List<BrushSegmentRef> runs = BrushRenderer.mergedRefs(stroke);
        assertEquals(1, runs.size());
        renderer.putCommittedForTest(runs.get(0), handle);

        renderer.ensureStroke(null, stroke);
        assertEquals(0, handle.removals, "已对齐的跨度不得重建或删除");
        assertEquals(1, renderer.committedCount());
        assertEquals(0, renderer.pendingCount(), "无需重复排队");
        for (int i = 0; i < 40; i++) {
            assertTrue(renderer.isSegmentCommitted(stroke.id(), i));
        }
    }

    /** 分段不一致时旧显示保留到新跨度真正创建，才退休（先接后断，不空帧） */
    @Test
    void mismatchedOldSpanRetiresOnlyWhenReplacementCommits() {
        CountingHandle old = new CountingHandle();
        CountingHandle fresh = new CountingHandle();
        BrushStroke stroke = straightStroke(UUID.randomUUID(), UUID.randomUUID(), 8, 0.08f);
        BrushSegmentRef perSegment = BrushSegmentRef.from(stroke, 0);
        renderer.putCommittedForTest(perSegment, old);

        renderer.ensureStroke(null, stroke);
        assertEquals(0, old.removals, "替换尚未创建，旧显示必须保留");
        assertTrue(renderer.pendingSegmentsFor(stroke.id()) > 0, "合并跨度应进入队列");

        BrushSegmentRef merged = BrushRenderer.mergedRefs(stroke).get(0);
        renderer.putCommittedForTest(merged, fresh);
        assertEquals(1, old.removals, "新跨度落地后旧逐段显示才退休");
        assertEquals(1, renderer.committedCount(), "同一笔只保留合并跨度");
        assertEquals(0, renderer.pendingCount(), "替换完成后不再有重复待创建项");
    }

    /** 缓存满时，合并替换仍被识别为可落地候选（净实体数不增），不会永久卡住 */
    @Test
    void replacementCandidateIsIdentifiedWhenCacheFull() {
        BrushStroke stroke = straightStroke(UUID.randomUUID(), UUID.randomUUID(), 8, 0.08f);
        renderer.putCommittedForTest(BrushSegmentRef.from(stroke, 0), new CountingHandle());
        renderer.ensureStroke(null, stroke);
        java.util.Set<String> keys = renderer.replacementPendingKeys();
        assertTrue(keys.contains(BrushRenderer.mergedRefs(stroke).get(0).key()),
                "覆盖同笔旧跨度的待创建跨度应被识别为替换候选");
        assertEquals(1, keys.size());

        BrushSegmentRef merged = BrushRenderer.mergedRefs(stroke).get(0);
        renderer.putCommittedForTest(merged, new CountingHandle());
        assertTrue(renderer.replacementPendingKeys().isEmpty(), "替换落地后不再有待创建替换");
    }

    /** 无旧显示的普通待创建跨度不走替换通道（缓存满时仍受名额约束） */
    @Test
    void brandNewSpanIsNotAReplacement() {
        BrushStroke stroke = straightStroke(UUID.randomUUID(), UUID.randomUUID(), 4, 0.08f);
        renderer.ensureStroke(null, stroke);
        assertTrue(renderer.replacementPendingKeys().isEmpty(),
                "同笔没有已创建旧跨度时不得绕过缓存名额");
    }

    private static final class CountingHandle implements BrushDisplayHandle {
        int removals;

        @Override
        public void remove() {
            removals++;
        }
    }
}
