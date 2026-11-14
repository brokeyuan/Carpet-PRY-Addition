package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** F02：AABB 缓存与轻量段引用，避免每段长期持有整笔历史快照 */
class BrushStrokeCacheTest {

    @TempDir
    Path tempDir;

    private static BrushStroke stroke(UUID id, long createdAt, int segments) {
        List<Vec3> points = new ArrayList<>(segments + 1);
        for (int i = 0; i <= segments; i++) {
            points.add(new Vec3(i * 0.1, 64, 0));
        }
        return new BrushStroke(id, UUID.randomUUID(), "minecraft:overworld",
                createdAt, "dye:white", 0.08f, points);
    }

    @Test
    void aabbIsComputedOnceAndReused() {
        BrushStroke stroke = stroke(UUID.randomUUID(), 1L, 1024);
        assertSame(stroke.aabbMin(), stroke.aabbMin(), "AABB 必须缓存，不得每次调用重新遍历");
        assertSame(stroke.aabbMax(), stroke.aabbMax());
        assertEquals(0, stroke.aabbMin().x);
        assertEquals(102.4, stroke.aabbMax().x, 1.0e-9);
        assertEquals(64, stroke.aabbMin().y);
    }

    @Test
    void pendingCacheHoldsOnlySegmentRefsAndCommitReplacesThem() throws Exception {
        Path file = tempDir.resolve("magicbrush.json");
        BrushStore store = new BrushStore(file, BrushStore.realIO(file));
        BrushRepository repo = new BrushRepository(store);
        repo.load();
        BrushRenderer renderer = new BrushRenderer(repo);
        UUID id = UUID.randomUUID();
        BrushStroke preview = stroke(id, 0L, 1024);
        for (int i = 0; i < preview.segmentCount(); i++) {
            renderer.addSegment(null, BrushSegmentRef.active(id, preview.owner(), preview.dimension(),
                    i, preview.segmentStart(i), preview.segmentEnd(i), preview.material(), preview.width()));
        }
        List<BrushSegmentRef> refs = renderer.pendingRefs();
        assertEquals(1024, refs.size());
        // 每段只保留起止点和 AABB 引用，不保留 1024 份整笔点列表
        assertEquals(2048, refs.size() * 2);
        for (BrushSegmentRef ref : refs) {
            assertTrue(ref.preview());
            assertTrue(ref.strokeMin() == null, "活动段不保留整笔 AABB/点列表");
        }
        for (Field field : BrushSegmentRef.class.getDeclaredFields()) {
            assertFalse(field.getType() == List.class, "段引用不得持有整笔点列表");
        }

        BrushStroke finalStroke = stroke(id, System.currentTimeMillis(), 1024);
        renderer.ensureStroke(null, finalStroke);
        List<BrushSegmentRef> replaced = renderer.pendingRefs();
        // 直线笔画按共线容差合并为单个跨度，但覆盖表仍覆盖全部原始段
        assertEquals(1, replaced.size());
        BrushSegmentRef span = replaced.get(0);
        assertFalse(span.preview(), "提交后应使用最终笔画跨度");
        assertSame(finalStroke.aabbMin(), span.strokeMin());
        assertEquals(finalStroke.segmentCount(), span.segCount(), "跨度应覆盖全部原始段");
        assertEquals(finalStroke.segmentCount(), renderer.pendingSegmentsFor(id));
        for (int i = 0; i < finalStroke.segmentCount(); i++) {
            assertFalse(renderer.isSegmentCommitted(id, i), "pending 覆盖段不算已创建");
        }
    }
}
