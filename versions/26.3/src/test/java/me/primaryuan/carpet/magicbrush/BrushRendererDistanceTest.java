package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** F03：活动段距离不得按 strokeId 共享首个段的缓存 */
class BrushRendererDistanceTest {

    @TempDir
    Path tempDir;

    @Test
    void activeSegmentsUseTheirOwnDistanceInBothOrders() {
        UUID id = UUID.randomUUID();
        BrushObserver observer = new BrushObserver(UUID.randomUUID(),
                "minecraft:overworld", new Vec3(0, 64, 0));
        BrushSegmentRef far = BrushSegmentRef.active(id, UUID.randomUUID(), "minecraft:overworld", 0,
                new Vec3(999, 64, 0), new Vec3(1000, 64, 0), "dye:white", 0.08f);
        BrushSegmentRef near = BrushSegmentRef.active(id, UUID.randomUUID(), "minecraft:overworld", 1,
                new Vec3(0, 64, 0), new Vec3(1, 64, 0), "dye:white", 0.08f);

        Map<UUID, Double> cache = new HashMap<>();
        double farFirst = BrushRenderer.nearestDistanceSqr(far, List.of(observer), cache);
        double nearAfter = BrushRenderer.nearestDistanceSqr(near, List.of(observer), cache);
        assertEquals(998001.0, farFirst, 1.0e-9);
        assertEquals(0.0, nearAfter, 1.0e-9);

        cache.clear();
        double nearFirst = BrushRenderer.nearestDistanceSqr(near, List.of(observer), cache);
        double farAfter = BrushRenderer.nearestDistanceSqr(far, List.of(observer), cache);
        assertEquals(0.0, nearFirst, 1.0e-9);
        assertEquals(998001.0, farAfter, 1.0e-9);
    }

    @Test
    void pendingPruneDoesNotDropNearActiveSegmentBecauseOfFarSegment() {
        Path file = tempDir.resolve("empty.json");
        BrushStore store = new BrushStore(file, BrushStore.realIO(file));
        BrushRepository repo = new BrushRepository(store);
        repo.load();
        BrushRenderer renderer = new BrushRenderer(repo);
        UUID id = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        BrushSegmentRef far = BrushSegmentRef.active(id, owner, "minecraft:overworld", 0,
                new Vec3(999, 64, 0), new Vec3(1000, 64, 0), "dye:white", 0.08f);
        BrushSegmentRef near = BrushSegmentRef.active(id, owner, "minecraft:overworld", 1,
                new Vec3(0, 64, 0), new Vec3(1, 64, 0), "dye:white", 0.08f);
        renderer.addSegment(null, far);
        renderer.addSegment(null, near);

        renderer.maintain(List.of(new BrushObserver(UUID.randomUUID(),
                "minecraft:overworld", new Vec3(0, 64, 0))));

        List<BrushSegmentRef> refs = renderer.pendingRefs();
        assertFalse(refs.stream().anyMatch(ref -> ref.segIdx() == 0), "80 格外远段应被回收");
        assertTrue(refs.stream().anyMatch(ref -> ref.segIdx() == 1), "64 格内近段不得被远段缓存误删");
        assertEquals(0, repo.strokesIn("minecraft:overworld").size(), "隔离仓库不应掩盖队列问题");
    }
}
