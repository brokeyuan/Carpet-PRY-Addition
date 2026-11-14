package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** F01：真实 Renderer 的 pending 维护、轮转发现与跨维度行为 */
class BrushRendererQueueTest {

    private static final int MAX_COMMITTED = BrushLimits.MAX_DISPLAYS - BrushLimits.MAX_SESSIONS * 2;

    @TempDir
    Path tempDir;

    private BrushRepository repo;
    private BrushRenderer renderer;

    @BeforeEach
    void setup() {
        Path file = tempDir.resolve("magicbrush.json");
        BrushStore store = new BrushStore(file, BrushStore.realIO(file));
        repo = new BrushRepository(store);
        repo.load();
        renderer = new BrushRenderer(repo);
    }

    private static BrushStroke stroke(UUID id, UUID owner, String dim, double startX, int segments) {
        List<Vec3> points = new ArrayList<>(segments + 1);
        for (int i = 0; i <= segments; i++) {
            points.add(new Vec3(startX + i * 0.1, 64, 0));
        }
        return new BrushStroke(id, owner, dim, 1L, "dye:white", 0.08f, points);
    }

    private static BrushObserver observer(String dim, double x) {
        return new BrushObserver(UUID.randomUUID(), dim, new Vec3(x, 64, 0));
    }

    private void queue(BrushStroke stroke) {
        for (int i = 0; i < stroke.segmentCount(); i++) {
            assertEquals(BrushSession.SegmentDisplay.QUEUED, renderer.addSegment(null, stroke, i));
        }
    }

    @Test
    void farPendingDoesNotBlockNewAreaDiscovery() {
        String dim = "minecraft:overworld";
        List<BrushStroke> old = new ArrayList<>();
        int remaining = 4128;
        while (remaining > 0) {
            int segments = Math.min(1024, remaining);
            BrushStroke stroke = stroke(UUID.randomUUID(), UUID.randomUUID(), dim, 0, segments);
            assertTrue(repo.commit(stroke).ok());
            old.add(stroke);
            queue(stroke);
            remaining -= segments;
        }
        assertEquals(4128, renderer.pendingCount());

        BrushStroke fresh = stroke(UUID.randomUUID(), UUID.randomUUID(), dim, 1000, 2);
        assertTrue(repo.commit(fresh).ok());
        renderer.maintain(List.of(observer(dim, 1000)));

        assertTrue(renderer.pendingSegmentsFor(fresh.id()) > 0,
                "附近新作品必须能在旧 pending 积压时进入队列");
        assertTrue(renderer.pendingCount() <= MAX_COMMITTED,
                "pending 维护后必须保持上限");
        assertEquals(old.size() + 1, repo.strokesIn(dim).size(), "队列清理不得删除作品");

        for (int i = 0; i < 40; i++) {
            renderer.maintain(List.of(observer(dim, 1000)));
        }
        for (BrushStroke stroke : old) {
            assertEquals(0, renderer.pendingSegmentsFor(stroke.id()),
                    "旧区域候选最终应被淘汰，不能永久阻塞");
        }
        assertTrue(renderer.pendingSegmentsFor(fresh.id()) > 0);
    }

    @Test
    void revisitingOldAreaRediscoversFromRepository() {
        String dim = "minecraft:overworld";
        BrushStroke old = stroke(UUID.randomUUID(), UUID.randomUUID(), dim, 0, 1024);
        assertTrue(repo.commit(old).ok());
        queue(old);
        for (int i = 0; i < 10; i++) {
            renderer.maintain(List.of(observer(dim, 1000)));
        }
        assertEquals(0, renderer.pendingSegmentsFor(old.id()));

        renderer.maintain(List.of(observer(dim, 0)));
        assertTrue(renderer.pendingSegmentsFor(old.id()) > 0,
                "回访旧区域应通过 Repository 轮转重新发现");
    }

    @Test
    void crossDimensionPendingIsPrunedIndependently() {
        String overworld = "minecraft:overworld";
        String nether = "minecraft:the_nether";
        BrushStroke old = stroke(UUID.randomUUID(), UUID.randomUUID(), overworld, 0, 1024);
        assertTrue(repo.commit(old).ok());
        queue(old);
        for (int i = 0; i < 8; i++) {
            renderer.maintain(List.of(observer(nether, 0)));
        }
        assertEquals(0, renderer.pendingSegmentsFor(old.id()));

        BrushStroke fresh = stroke(UUID.randomUUID(), UUID.randomUUID(), nether, 0, 2);
        assertTrue(repo.commit(fresh).ok());
        renderer.maintain(List.of(observer(nether, 0)));
        assertEquals(2, renderer.pendingSegmentsFor(fresh.id()));
    }

    @Test
    void noObserversDrainsPendingInsteadOfAccumulating() {
        BrushStroke old = stroke(UUID.randomUUID(), UUID.randomUUID(),
                "minecraft:overworld", 0, 500);
        assertTrue(repo.commit(old).ok());
        queue(old);
        for (int i = 0; i < 4; i++) {
            renderer.maintain(List.of());
        }
        assertEquals(0, renderer.pendingCount(), "无观察者时不应保留无效 pending");
    }

    @Test
    void fullQueueReplacesFartherCandidate() {
        String dim = "minecraft:overworld";
        List<BrushStroke> old = new ArrayList<>();
        int remaining = MAX_COMMITTED;
        while (remaining > 0) {
            int segments = Math.min(1016, remaining);
            BrushStroke stroke = stroke(UUID.randomUUID(), UUID.randomUUID(), dim, 50, segments);
            assertTrue(repo.commit(stroke).ok());
            old.add(stroke);
            queue(stroke);
            remaining -= segments;
        }
        assertEquals(MAX_COMMITTED, renderer.pendingCount());

        BrushStroke fresh = stroke(UUID.randomUUID(), UUID.randomUUID(), dim, 0, 2);
        assertTrue(repo.commit(fresh).ok());
        renderer.maintain(List.of(observer(dim, 0)));
        assertEquals(2, renderer.pendingSegmentsFor(fresh.id()),
                "满额时应由更近候选替换更远 pending");
        assertTrue(renderer.pendingCount() <= MAX_COMMITTED);
        assertEquals(old.size() + 1, repo.strokesIn(dim).size());
    }

    @Test
    void scanReplacementHonorsSharedBudgetAndKeepsProgressing() {
        String dim = "minecraft:overworld";
        int remaining = MAX_COMMITTED;
        while (remaining > 0) {
            int segments = Math.min(1016, remaining);
            BrushStroke old = stroke(UUID.randomUUID(), UUID.randomUUID(), dim, 50, segments);
            assertTrue(repo.commit(old).ok());
            queue(old);
            remaining -= segments;
        }
        assertEquals(MAX_COMMITTED, renderer.pendingCount());

        List<BrushStroke> fresh = new ArrayList<>();
        for (int i = 0; i < 512; i++) {
            BrushStroke candidate = stroke(UUID.randomUUID(), UUID.randomUUID(), dim,
                    30.0 - i * 0.04, 1);
            assertTrue(repo.commit(candidate).ok());
            fresh.add(candidate);
        }
        BrushObserver observer = observer(dim, 0);

        renderer.maintain(List.of(observer));
        assertEquals(BrushLimits.MAX_DISPLAYS_DISCARDED_PER_TICK,
                renderer.pendingEvictionsLastMaintenance(),
                "一次维护的预清理与扫描替换合计不得超过淘汰预算");
        assertEquals(BrushLimits.MAX_DISPLAYS_DISCARDED_PER_TICK, countPending(fresh));
        assertEquals(MAX_COMMITTED, renderer.pendingCount());

        renderer.maintain(List.of(observer));
        assertEquals(BrushLimits.MAX_DISPLAYS_DISCARDED_PER_TICK,
                renderer.pendingEvictionsLastMaintenance());
        assertTrue(countPending(fresh) > BrushLimits.MAX_DISPLAYS_DISCARDED_PER_TICK,
                "后续 tick 应继续推进，而不是卡死在同一批候选");
    }

    @Test
    void fullyRegisteredNearerQueueDoesNotEvict() {
        String dim = "minecraft:overworld";
        int remaining = MAX_COMMITTED;
        while (remaining > 0) {
            int segments = Math.min(1016, remaining);
            BrushStroke old = stroke(UUID.randomUUID(), UUID.randomUUID(), dim, 50, segments);
            assertTrue(repo.commit(old).ok());
            queue(old);
            remaining -= segments;
        }
        renderer.maintain(List.of(observer(dim, 0)));
        assertEquals(0, renderer.pendingEvictionsLastMaintenance(),
                "全部段已登记且没有缺口时不得无故淘汰");
        assertEquals(MAX_COMMITTED, renderer.pendingCount());
    }

    @Test
    void precleanAndReplacementShareOneBudget() {
        String dim = "minecraft:overworld";
        int remaining = 5000;
        while (remaining > 0) {
            int segments = Math.min(1000, remaining);
            BrushStroke old = stroke(UUID.randomUUID(), UUID.randomUUID(), dim, 50, segments);
            assertTrue(repo.commit(old).ok());
            queue(old);
            remaining -= segments;
        }
        BrushStroke fresh = stroke(UUID.randomUUID(), UUID.randomUUID(), dim, 0, 1);
        assertTrue(repo.commit(fresh).ok());
        BrushObserver observer = observer(dim, 0);

        renderer.maintain(List.of(observer));
        assertEquals(BrushLimits.MAX_DISPLAYS_DISCARDED_PER_TICK,
                renderer.pendingEvictionsLastMaintenance(),
                "预清理用尽预算后扫描替换不得再额外淘汰");
        assertEquals(0, renderer.pendingSegmentsFor(fresh.id()));

        for (int i = 0; i < 10; i++) {
            renderer.maintain(List.of(observer));
        }
        assertTrue(renderer.pendingSegmentsFor(fresh.id()) > 0,
                "预算逐 tick 推进后附近候选应最终进入队列");
    }

    private int countPending(List<BrushStroke> strokes) {
        int count = 0;
        for (BrushStroke stroke : strokes) {
            count += renderer.pendingSegmentsFor(stroke.id());
        }
        return count;
    }

    @Test
    void ensureStrokeRebuildsAfterPreviewEviction() {
        BrushStroke stroke = stroke(UUID.randomUUID(), UUID.randomUUID(),
                "minecraft:overworld", 0, 64);
        queue(stroke);
        assertEquals(64, renderer.pendingSegmentsFor(stroke.id()));
        renderer.removeStrokeDisplays(stroke.id());
        assertEquals(0, renderer.pendingSegmentsFor(stroke.id()));
        renderer.ensureStroke(null, stroke);
        assertEquals(64, renderer.pendingSegmentsFor(stroke.id()));
    }
}
