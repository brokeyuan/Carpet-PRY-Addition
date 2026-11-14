package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * F02 量测：1024/4096/8192 保存段与 1/8/16 同维度观察者下的队列维护。
 * 只记录本机数据，不作为跨机器性能承诺。
 */
class BrushRendererPerfTest {

    @TempDir
    Path tempDir;

    @Test
    void queueMaintenanceMeasurements() {
        for (int segments : new int[]{1024, 4096, 8192}) {
            Path file = tempDir.resolve("perf-" + segments + ".json");
            BrushStore store = new BrushStore(file, BrushStore.realIO(file));
            BrushRepository repo = new BrushRepository(store);
            repo.load();
            int remaining = segments;
            int index = 0;
            while (remaining > 0) {
                int count = Math.min(1024, remaining);
                List<Vec3> points = new ArrayList<>(count + 1);
                for (int i = 0; i <= count; i++) {
                    points.add(new Vec3(i * 0.1, 64, 0));
                }
                assertTrue(repo.commit(new BrushStroke(UUID.randomUUID(), UUID.randomUUID(),
                        "minecraft:overworld", 1L, "dye:white", 0.08f, points)).ok());
                remaining -= count;
                index++;
            }
            BrushRenderer renderer = new BrushRenderer(repo);
            renderer.maintain(observers(1));
            for (int observers : new int[]{1, 8, 16}) {
                List<BrushObserver> list = observers(observers);
                renderer.maintain(list); // warm
                com.sun.management.ThreadMXBean bean = allocationBean();
                long before = bean == null ? 0 : bean.getCurrentThreadAllocatedBytes();
                long start = System.nanoTime();
                for (int i = 0; i < 10; i++) {
                    renderer.maintain(list);
                }
                long elapsed = System.nanoTime() - start;
                long allocated = bean == null ? -1 : bean.getCurrentThreadAllocatedBytes() - before;
                System.out.printf("F02_PERF segments=%d observers=%d avg_ns=%.0f alloc_bytes_per_op=%.0f pending=%d%n",
                        segments, observers, elapsed / 10.0,
                        allocated < 0 ? -1.0 : allocated / 10.0, renderer.pendingCount());
            }
            assertTrue(renderer.pendingCount() <= BrushLimits.MAX_DISPLAYS);
            assertEquals(index, repo.strokesIn("minecraft:overworld").size());
        }
    }

    private static List<BrushObserver> observers(int count) {
        List<BrushObserver> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(new BrushObserver(UUID.randomUUID(), "minecraft:overworld", new Vec3(0, 64, 0)));
        }
        return list;
    }

    private static com.sun.management.ThreadMXBean allocationBean() {
        try {
            var bean = ManagementFactory.getThreadMXBean();
            return bean instanceof com.sun.management.ThreadMXBean allocation ? allocation : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
