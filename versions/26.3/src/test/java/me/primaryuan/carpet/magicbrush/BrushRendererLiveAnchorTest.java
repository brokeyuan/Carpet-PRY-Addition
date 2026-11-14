package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 活动段统一锚点：基点不动，位置和形状都由同一 transformation 表达 */
class BrushRendererLiveAnchorTest {

    private static Vec3 localToWorld(Vec3 base, TransformationAdapter transform, Vector3f local) {
        Vector3f world = new Vector3f(local);
        transform.value().getMatrix().transformPosition(world);
        return new Vec3(base.x + world.x, base.y + world.y, base.z + world.z);
    }

    private static void assertEndpoints(Vec3 base, Vec3 from, Vec3 to) {
        var shape = BrushRenderer.liveSegmentTransform(base, from, to, "dye:white", 0.08f, null);
        assertEquals(from.x, localToWorld(base, new TransformationAdapter(shape), BrushGeometry.LOCAL_A).x, 1.0e-5);
        assertEquals(from.y, localToWorld(base, new TransformationAdapter(shape), BrushGeometry.LOCAL_A).y, 1.0e-5);
        assertEquals(from.z, localToWorld(base, new TransformationAdapter(shape), BrushGeometry.LOCAL_A).z, 1.0e-5);
        assertEquals(to.x, localToWorld(base, new TransformationAdapter(shape), BrushGeometry.LOCAL_B).x, 1.0e-5);
        assertEquals(to.y, localToWorld(base, new TransformationAdapter(shape), BrushGeometry.LOCAL_B).y, 1.0e-5);
        assertEquals(to.z, localToWorld(base, new TransformationAdapter(shape), BrushGeometry.LOCAL_B).z, 1.0e-5);
    }

    /** 同一锚点下，直行和急转弯的活动段端点都必须映射到目标 from/to */
    @Test
    void liveAnchorMapsEndpointsThroughTurns() {
        Vec3 base = new Vec3(0, 64, 0);
        assertEndpoints(base, new Vec3(1, 64, 0), new Vec3(2, 64, 0));
        assertEndpoints(base, new Vec3(2, 64, 0), new Vec3(2, 64, 1));
        assertEndpoints(base, new Vec3(2, 64, 1), new Vec3(-3, 70, -8));
    }

    /** 简化包装，避免测试直接依赖 Minecraft Transformation 类型签名 */
    private record TransformationAdapter(com.mojang.math.Transformation value) {}
}
