package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** F05：committed 显示维护必须实际调用 remove，并释放后续创建槽位 */
class BrushRendererCommittedTest {

    private static final int MAX_COMMITTED = BrushLimits.MAX_DISPLAYS - BrushLimits.MAX_SESSIONS * 2;

    @TempDir
    Path tempDir;

    private static final class CountingHandle implements BrushDisplayHandle {
        int removals;

        @Override
        public void remove() {
            removals++;
        }
    }

    private static BrushStroke stroke(UUID id, UUID owner, String dim, double x, int segments) {
        List<Vec3> points = new ArrayList<>(segments + 1);
        for (int i = 0; i <= segments; i++) {
            points.add(new Vec3(x + i * 0.001, 64, 0));
        }
        return new BrushStroke(id, owner, dim, 1L, "dye:white", 0.08f, points);
    }

    private static BrushObserver observer(String dim, double x) {
        return new BrushObserver(UUID.randomUUID(), dim, new Vec3(x, 64, 0));
    }

    @Test
    void fullCommittedCacheIsPrunedAndFreesNearbyCreation() {
        Path file = tempDir.resolve("committed.json");
        BrushStore store = new BrushStore(file, BrushStore.realIO(file));
        BrushRepository repo = new BrushRepository(store);
        repo.load();
        BrushRenderer renderer = new BrushRenderer(repo);
        CountingHandle handle = new CountingHandle();

        String dim = "minecraft:overworld";
        int remaining = 4064;
        while (remaining > 0) {
            int segments = Math.min(1016, remaining);
            BrushStroke old = stroke(UUID.randomUUID(), UUID.randomUUID(), dim, 0, segments);
            assertTrue(repo.commit(old).ok());
            for (int i = 0; i < old.segmentCount(); i++) {
                renderer.putCommittedForTest(BrushSegmentRef.from(old, i), handle);
            }
            remaining -= segments;
        }
        assertEquals(MAX_COMMITTED, renderer.committedCount());

        BrushStroke fresh = stroke(UUID.randomUUID(), UUID.randomUUID(), dim, 1000, 1);
        assertTrue(repo.commit(fresh).ok());
        renderer.maintain(List.of(observer(dim, 1000)));
        assertEquals(BrushLimits.MAX_DISPLAYS_DISCARDED_PER_TICK, handle.removals,
                "超过退出距离的已创建显示应按批调用 remove");
        assertEquals(MAX_COMMITTED - BrushLimits.MAX_DISPLAYS_DISCARDED_PER_TICK,
                renderer.committedCount());
        assertTrue(renderer.pendingSegmentsFor(fresh.id()) > 0, "回收出的槽位应允许附近作品进入创建链");
        assertEquals(5, repo.strokesIn(dim).size(), "缓存回收不得删除作品");

        for (int i = 0; i < 40; i++) {
            renderer.maintain(List.of(observer(dim, 1000)));
        }
        assertEquals(0, renderer.committedCount());
        assertEquals(4064, handle.removals);
        assertEquals(5, repo.strokesIn(dim).size());
    }

    @Test
    void committedWithinExitDistanceIsKept() {
        Path file = tempDir.resolve("hysteresis.json");
        BrushStore store = new BrushStore(file, BrushStore.realIO(file));
        BrushRepository repo = new BrushRepository(store);
        repo.load();
        BrushRenderer renderer = new BrushRenderer(repo);
        CountingHandle handle = new CountingHandle();
        BrushStroke near = stroke(UUID.randomUUID(), UUID.randomUUID(),
                "minecraft:overworld", 70, 1);
        renderer.putCommittedForTest(BrushSegmentRef.from(near, 0), handle);

        renderer.maintain(List.of(observer("minecraft:overworld", 0)));
        assertEquals(0, handle.removals, "70 格在 80 格退出距离内，不应被回收");
        assertEquals(1, renderer.committedCount());

        renderer.maintain(List.of(observer("minecraft:overworld", 1000)));
        assertEquals(1, handle.removals);
        assertEquals(0, renderer.committedCount());
    }

    @Test
    void noObserverAndCrossDimensionAlsoDrainCommitted() {
        Path file = tempDir.resolve("drain.json");
        BrushStore store = new BrushStore(file, BrushStore.realIO(file));
        BrushRepository repo = new BrushRepository(store);
        repo.load();
        BrushRenderer renderer = new BrushRenderer(repo);
        CountingHandle handle = new CountingHandle();
        String overworld = "minecraft:overworld";
        BrushStroke stroke = stroke(UUID.randomUUID(), UUID.randomUUID(), overworld, 0, 300);
        for (int i = 0; i < stroke.segmentCount(); i++) {
            renderer.putCommittedForTest(BrushSegmentRef.from(stroke, i), handle);
        }

        renderer.maintain(List.of());
        assertEquals(128, handle.removals);
        renderer.maintain(List.of(observer("minecraft:the_nether", 0)));
        assertEquals(256, handle.removals);
        renderer.maintain(List.of());
        assertEquals(300, handle.removals);
        assertEquals(0, renderer.committedCount());
    }
}
