package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 笔尖定位与线段变换的几何测试（纯 JVM，无实体参与） */
class BrushGeometryTest {
    private static final float W = 0.08f;

    /** 眼睛平移，笔尖同量平移 */
    @Test
    void cursorTranslatesWithEye() {
        Vec3 eye = new Vec3(10.5, 64.0, -3.25);
        Vec3 dir = new Vec3(0, 0, 1);
        Vec3 a = BrushGeometry.cursor(eye, dir, 2.0);
        Vec3 b = BrushGeometry.cursor(eye.add(3, 1, -2), dir, 2.0);
        assertEquals(3, b.x - a.x, 1e-9);
        assertEquals(1, b.y - a.y, 1e-9);
        assertEquals(-2, b.z - a.z, 1e-9);
    }

    /** yaw=0 对应前方 +Z，深度沿 +Z */
    @Test
    void cursorAlongZ() {
        Vec3 p = BrushGeometry.cursor(Vec3.ZERO, new Vec3(0, 0, 1), 2.0);
        assertEquals(0, p.x, 1e-9);
        assertEquals(0, p.y, 1e-9);
        assertEquals(2.0, p.z, 1e-9);
    }

    /** pitch 向下，笔尖 y 降低 */
    @Test
    void cursorPitchDownLowersY() {
        Vec3 dir = new Vec3(0, -0.5, 0.5).normalize();
        Vec3 p = BrushGeometry.cursor(Vec3.ZERO, dir, 2.0);
        assertTrue(p.y < 0, "俯视时笔尖 y 应为负");
        assertEquals(2.0, p.length(), 1e-9);
    }

    /** 六个轴向线段两端中心精确映射 A/B，截面宽度正确 */
    @Test
    void segmentEndpointsMappedExactlyOnSixAxes() {
        Vec3[][] cases = {
                {new Vec3(0, 0, 1), new Vec3(0, 0, -1)},
                {new Vec3(0, 0, -1), new Vec3(0, 0, 1)},
                {new Vec3(1, 0, 0), new Vec3(-1, 0, 0)},
                {new Vec3(-1, 0, 0), new Vec3(1, 0, 0)},
                {new Vec3(0, 1, 0), new Vec3(0, -1, 0)},
                {new Vec3(0, -1, 0), new Vec3(0, 1, 0)},
        };
        for (Vec3[] c : cases) {
            Vec3 a = new Vec3(100.5, 64.0, -200.25);
            Vec3 b = a.add(c[0].scale(2.0));
            BrushGeometry.Rod rod = BrushGeometry.segment(a, b, W);
            assertEnds(rod, a, b, W, c[0]);
        }
    }

    /** 任意斜向线段正确 */
    @Test
    void segmentDiagonal() {
        Vec3 a = new Vec3(-5.0, 70.0, 8.0);
        Vec3 b = new Vec3(12.5, 64.0, -30.0);
        BrushGeometry.Rod rod = BrushGeometry.segment(a, b, W);
        assertEnds(rod, a, b, W, b.subtract(a));
    }

    /** 反平行方向（与参考 +Z 恰好反向）不产生 NaN */
    @Test
    void segmentAntiparallelNoNaN() {
        BrushGeometry.Rod rod = BrushGeometry.segment(
                new Vec3(0, 64, 0), new Vec3(0, 64, -2), W);
        Vec3 mappedA = rod.apply(BrushGeometry.LOCAL_A);
        Vec3 mappedB = rod.apply(BrushGeometry.LOCAL_B);
        assertFalse(Double.isNaN(mappedA.x) || Double.isNaN(mappedA.y) || Double.isNaN(mappedA.z));
        assertFalse(Double.isNaN(mappedB.x) || Double.isNaN(mappedB.y) || Double.isNaN(mappedB.z));
        assertEquals(0, mappedA.z, 1e-6);
        assertEquals(-2, mappedB.z, 1e-6);
    }

    /** 零长度与非有限输入拒绝 */
    @Test
    void segmentRejectsZeroAndNonFinite() {
        assertThrows(IllegalArgumentException.class,
                () -> BrushGeometry.segment(new Vec3(1, 2, 3), new Vec3(1, 2, 3), W));
        assertThrows(IllegalArgumentException.class,
                () -> BrushGeometry.segment(Vec3.ZERO, new Vec3(Double.NaN, 1, 1), W));
        assertThrows(IllegalArgumentException.class,
                () -> BrushGeometry.segment(Vec3.ZERO, new Vec3(1, 1, 1), Float.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> BrushGeometry.cursor(Vec3.ZERO, new Vec3(Double.POSITIVE_INFINITY, 0, 0), 2.0));
        assertThrows(IllegalArgumentException.class,
                () -> BrushGeometry.segment(new Vec3(1, 1, 1), new Vec3(2, 2, 2), 0.0f));
    }

    /** 远坐标不丢精度（世界绝对坐标不进 float） */
    @Test
    void segmentFarCoordinatesStable() {
        Vec3 a = new Vec3(30_000_000.0 - 1.0, 64.0, 0.0);
        Vec3 b = new Vec3(30_000_000.0 + 1.0, 64.0, 0.0);
        BrushGeometry.Rod rod = BrushGeometry.segment(a, b, W);
        assertEquals(30_000_000.0 - 1.0, rod.apply(BrushGeometry.LOCAL_A).x, 1e-6);
        assertEquals(30_000_000.0 + 1.0, rod.apply(BrushGeometry.LOCAL_B).x, 1e-6);
    }

    /** 贴面点：表面沿法线偏移半宽加安全间隙 */
    @Test
    void surfacePointOffsetsAlongNormal() {
        Vec3 hit = new Vec3(1.0, 64.0, 2.0);
        Vec3 normal = new Vec3(0, 0, -1);
        Vec3 p = BrushGeometry.surfacePoint(hit, normal, 1.0f);
        assertEquals(2.0 - (0.5 + BrushLimits.SURFACE_EPSILON), p.z, 1e-9);
        assertEquals(1.0, p.x, 1e-9);
        Vec3 thin = BrushGeometry.surfacePoint(hit, normal, 0.03f);
        assertEquals(2.0 - (0.015 + BrushLimits.SURFACE_EPSILON), thin.z, 1e-9);
    }

    /** 贴面区域判定：同向法线 + 同一平行平面（砖缝可连），转角/异面拆分 */
    @Test
    void sameSurfaceDistinguishesPlanes() {
        Vec3 normal = new Vec3(0, 0, -1);
        double planeA = BrushGeometry.planeOffset(normal, new Vec3(0, 64, 2));
        double planeB = BrushGeometry.planeOffset(normal, new Vec3(1, 64, 2));
        assertTrue(BrushGeometry.sameSurface(normal, planeA, normal, planeB),
                "同面相邻方块（砖缝）应同区");
        double planeC = BrushGeometry.planeOffset(normal, new Vec3(0, 64, 3));
        assertFalse(BrushGeometry.sameSurface(normal, planeA, normal, planeC),
                "不同平面应异区");
        Vec3 side = new Vec3(1, 0, 0);
        assertFalse(BrushGeometry.sameSurface(normal, planeA, side,
                BrushGeometry.planeOffset(side, new Vec3(0, 64, 2))), "转角异面应异区");
        assertTrue(BrushGeometry.sameSurface(null, 0, null, 0), "空中与空中同区");
        assertFalse(BrushGeometry.sameSurface(normal, planeA, null, 0), "墙与空中间异区");
    }

    /** 贴面细杆：端点精确映射，截面沿法线对齐，粗笔不越过墙面 */
    @Test
    void wallSegmentMapsEndsAndAlignsCrossSection() {
        Vec3 normal = new Vec3(0, 0, -1);
        // 表面 z=2.0，宽 1.0 的中心线 = 2.0 - (0.5 + ε)
        double centerZ = 2.0 - (0.5 + BrushLimits.SURFACE_EPSILON);
        Vec3 a = new Vec3(0, 64, centerZ);
        Vec3 b = new Vec3(2, 64, centerZ);
        BrushGeometry.Rod rod = BrushGeometry.wallSegment(a, b, normal, 1.0f);
        assertEquals(a.x, rod.apply(BrushGeometry.LOCAL_A).x, 1e-6);
        assertEquals(a.z, rod.apply(BrushGeometry.LOCAL_A).z, 1e-6);
        assertEquals(b.x, rod.apply(BrushGeometry.LOCAL_B).x, 1e-6);
        assertEquals(b.z, rod.apply(BrushGeometry.LOCAL_B).z, 1e-6);
        // 截面沿法线方向恰为宽：背面距墙面 ε，不埋入不闪烁
        Vec3 x0 = rod.apply(new org.joml.Vector3f(0.0f, 0.5f, 0.5f));
        Vec3 x1 = rod.apply(new org.joml.Vector3f(1.0f, 0.5f, 0.5f));
        assertEquals(1.0, x0.distanceTo(x1), 1e-5);
        assertEquals(centerZ - 0.5, Math.min(x0.z, x1.z), 1e-5, "截面背面应贴近墙面");
        assertEquals(centerZ + 0.5, Math.max(x0.z, x1.z), 1e-5);
    }

    /** 贴面细杆在斜向段方向下仍正交对齐，不产生 NaN */
    @Test
    void wallSegmentWithSlantedDirectionStaysOrthogonal() {
        Vec3 normal = new Vec3(0, 1, 0);
        Vec3 a = new Vec3(0, 64.04, 2);
        Vec3 b = new Vec3(2, 64.04, 4);
        BrushGeometry.Rod rod = BrushGeometry.wallSegment(a, b, normal, W);
        Vec3 mappedA = rod.apply(BrushGeometry.LOCAL_A);
        assertEquals(a.x, mappedA.x, 1e-5);
        assertEquals(a.z, mappedA.z, 1e-5);
        assertFalse(Double.isNaN(mappedA.y), "斜向段不得产生 NaN");
    }

    /** 共线合并判定：直行可并，转角/回折/超差不可并 */
    @Test
    void canMergeRespectsChordDeviation() {
        Vec3 a = new Vec3(0, 64, 0);
        Vec3 b = new Vec3(1, 64, 0);
        double tol = BrushGeometry.mergeDeviation(0.08f);
        assertTrue(BrushGeometry.canMerge(a, b, new Vec3(1.5, 64, 0), tol), "直行可并入");
        assertFalse(BrushGeometry.canMerge(a, b, new Vec3(1.5, 64, 0.1), tol), "偏出容差断开");
        assertFalse(BrushGeometry.canMerge(a, b, new Vec3(0.5, 64, 0), tol), "回折不可并入");
    }

    private static void assertEnds(BrushGeometry.Rod rod, Vec3 a, Vec3 b, float w, Vec3 dir) {
        Vec3 mappedA = rod.apply(BrushGeometry.LOCAL_A);
        Vec3 mappedB = rod.apply(BrushGeometry.LOCAL_B);
        // float 变换在长杆上的固有精度：容差随段长缩放（8.6e-6 @ L≈42，肉眼不可见）
        double tol = 1.0e-6 + 1.0e-5 * a.distanceToSqr(b) / Math.max(1.0, a.distanceTo(b));
        double tolEnds = 1.0e-6 + 1.0e-5 * a.distanceTo(b);
        assertEquals(a.x, mappedA.x, tolEnds);
        assertEquals(a.y, mappedA.y, tolEnds);
        assertEquals(a.z, mappedA.z, tolEnds);
        assertEquals(b.x, mappedB.x, tolEnds);
        assertEquals(b.y, mappedB.y, tolEnds);
        assertEquals(b.z, mappedB.z, tolEnds);
        // 截面宽度：局部垂直相对两点映射后的距离为 w（约定无关）
        Vec3 c0 = rod.apply(new org.joml.Vector3f(0.0f, 0.5f, 0.0f));
        Vec3 c1 = rod.apply(new org.joml.Vector3f(1.0f, 0.5f, 0.0f));
        assertEquals(w, Math.sqrt(c0.distanceToSqr(c1)), 1e-5);
        // 原点为中点
        assertEquals((a.x + b.x) / 2, rod.origin().x, 1e-9);
        assertEquals((a.y + b.y) / 2, rod.origin().y, 1e-9);
        assertEquals((a.z + b.z) / 2, rod.origin().z, 1e-9);
    }
}
