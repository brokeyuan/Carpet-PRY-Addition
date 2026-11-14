package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** R04：规则关闭不建显示、开启沿重建一次、反复切换与关闭清理 */
class MagicBrushLifecycleTest {

    @TempDir
    Path tempDir;

    private BrushRepository repo;
    private BrushRenderer renderer;

    @BeforeEach
    void setup() throws Exception {
        Path file = tempDir.resolve("magicbrush.json");
        BrushStore store = new BrushStore(file, BrushStore.realIO(file));
        repo = new BrushRepository(store);
        repo.load();
        renderer = new BrushRenderer(repo);
        setStatic(MagicBrushServices.class, "repository", repo);
        setStatic(MagicBrushServices.class, "renderer", renderer);
        MagicBrushManager.resetState();
    }

    @AfterEach
    void cleanup() {
        MagicBrushServices.onServerClosed(null);
    }

    @Test
    void disabledRuleDoesNotCreateDisplaysAndEdgesReset() {
        BrushStroke stroke = new BrushStroke(UUID.randomUUID(), UUID.randomUUID(),
                "minecraft:overworld", 1L, "dye:white", 0.08f,
                List.of(new Vec3(0, 64, 0), new Vec3(0, 64, 1)));
        assertEquals(BrushSession.SegmentDisplay.QUEUED, renderer.addSegment(null, stroke, 0));
        MagicBrushManager.tick(null, false);
        assertEquals(0, renderer.displayCount(), "规则关闭启动不得创建显示");
        assertEquals(1, renderer.pendingCount(), "规则关闭时也不应处理待创建队列");

        MagicBrushManager.tick(null, true);
        assertEquals(0, renderer.pendingCount(), "开启沿应重建并清空旧队列");

        renderer.addSegment(null, stroke, 0);
        assertEquals(1, renderer.pendingCount());
        MagicBrushManager.tick(null, false);
        assertEquals(0, renderer.pendingCount(), "无人会话时关闭也必须清理");
        assertEquals(0, renderer.displayCount());

        for (int i = 0; i < 3; i++) {
            MagicBrushManager.tick(null, true);
            MagicBrushManager.tick(null, false);
        }
        assertEquals(0, renderer.displayCount(), "反复开关不得残留显示");
        assertEquals(0, renderer.pendingCount());
    }

    @Test
    void serverClosedReleasesReferencesAndRuleState() {
        MagicBrushServices.onServerClosed(null);
        assertNull(MagicBrushServices.repository());
        assertNull(MagicBrushServices.renderer());
    }

    private static void setStatic(Class<?> type, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }
}
