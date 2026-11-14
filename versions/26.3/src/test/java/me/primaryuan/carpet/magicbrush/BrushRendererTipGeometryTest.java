package me.primaryuan.carpet.magicbrush;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.mojang.math.Transformation;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 笔尖与笔触共用 width；测试包含 26.3 客户端的物品居中与 ItemDisplay 旋转 */
class BrushRendererTipGeometryTest {

    private static Vector3f applyBlock(Transformation transform, float x, float y, float z) {
        return transform.getMatrix().transformPosition(new Vector3f(x, y, z));
    }

    /**
     * 模拟 ItemDisplay 客户端路径：Display transformation → ItemDisplay 绕 Y 转 180°
     * → ItemTransform.NO_TRANSFORM 将 [0,1]³ 平移 -0.5 居中。
     */
    private static Vector3f applyItem(Transformation transform, float x, float y, float z) {
        PoseStack pose = new PoseStack();
        pose.mulPose(transform);
        pose.rotate(Axis.YP, (float) Math.PI);
        ItemTransform.NO_TRANSFORM.apply(false, pose.last());
        return pose.last().pose().transformPosition(new Vector3f(x, y, z));
    }

    /**
     * 1.21～1.21.4 的完整链：ItemTransform.apply 不居中，随后由
     * ItemRenderer/LayerRenderState 追加 translate(-0.5,-0.5,-0.5)。
     */
    private static Vector3f applyItemLegacy(Transformation transform, float x, float y, float z) {
        PoseStack pose = new PoseStack();
        pose.mulPose(transform);
        pose.rotate(Axis.YP, (float) Math.PI);
        pose.translate(-0.5f, -0.5f, -0.5f);
        return pose.last().pose().transformPosition(new Vector3f(x, y, z));
    }

    private static void assertOrigin(Vector3f point) {
        assertEquals(0, point.x, 1.0e-5);
        assertEquals(0, point.y, 1.0e-5);
        assertEquals(0, point.z, 1.0e-5);
    }

    @Test
    void itemTipIsCenteredAfterClientItemTransformAndUsesWidth() {
        for (float width : new float[]{0.03f, 0.08f, 0.5f}) {
            Transformation tip = BrushRenderer.itemTipTransform(width);
            assertOrigin(applyItem(tip, 0.5f, 0.5f, 0.5f));

            Vector3f x0 = applyItem(tip, 0, 0.5f, 0.5f);
            Vector3f x1 = applyItem(tip, 1, 0.5f, 0.5f);
            Vector3f y0 = applyItem(tip, 0.5f, 0, 0.5f);
            Vector3f y1 = applyItem(tip, 0.5f, 1, 0.5f);
            Vector3f z0 = applyItem(tip, 0.5f, 0.5f, 0);
            Vector3f z1 = applyItem(tip, 0.5f, 0.5f, 1);
            assertEquals(width, x0.distance(x1), 1.0e-5);
            assertEquals(width, y0.distance(y1), 1.0e-5);
            assertEquals(width, z0.distance(z1), 1.0e-5);
        }
    }

    @Test
    void legacyItemTipUsesWidthAfterFullClientCenteringChain() {
        for (float width : new float[]{0.03f, 0.08f, 0.5f}) {
            Transformation tip = BrushRenderer.itemTipTransform(width);
            assertOrigin(applyItemLegacy(tip, 0.5f, 0.5f, 0.5f));
            Vector3f x0 = applyItemLegacy(tip, 0, 0.5f, 0.5f);
            Vector3f x1 = applyItemLegacy(tip, 1, 0.5f, 0.5f);
            Vector3f y0 = applyItemLegacy(tip, 0.5f, 0, 0.5f);
            Vector3f y1 = applyItemLegacy(tip, 0.5f, 1, 0.5f);
            Vector3f z0 = applyItemLegacy(tip, 0.5f, 0.5f, 0);
            Vector3f z1 = applyItemLegacy(tip, 0.5f, 0.5f, 1);
            assertEquals(width, x0.distance(x1), 1.0e-5);
            assertEquals(width, y0.distance(y1), 1.0e-5);
            assertEquals(width, z0.distance(z1), 1.0e-5);
        }
    }

    @Test
    void legacyItemStreakMatchesFullClientCenteringChain() {
        assertItemStreakLegacy(new Vec3(0, 64, 0), new Vec3(0, 64, 4), 0.08f);
        assertItemStreakLegacy(new Vec3(-3, 70, 1), new Vec3(2, 65, -5), 0.5f);
        assertItemStreakLegacy(new Vec3(8, 64, 8), new Vec3(8.2, 64, 8), 0.03f);
    }

    private static void assertItemStreakLegacy(Vec3 a, Vec3 b, float width) {
        Vec3 delta = b.subtract(a);
        Transformation streak = BrushRenderer.itemStreakTransform(a, b, width);
        Vec3 center = vec(applyItemLegacy(streak, 0.5f, 0.5f, 0.5f));
        assertEquals(delta.x / 2, center.x, 1.0e-5);
        assertEquals(delta.y / 2, center.y, 1.0e-5);
        assertEquals(delta.z / 2, center.z, 1.0e-5);

        Vec3 end0 = vec(applyItemLegacy(streak, 0.5f, 0, 0.5f));
        Vec3 end1 = vec(applyItemLegacy(streak, 0.5f, 1, 0.5f));
        assertEnds(end0, end1, Vec3.ZERO, delta);

        Vec3 side0 = vec(applyItemLegacy(streak, 0, 0.5f, 0.5f));
        Vec3 side1 = vec(applyItemLegacy(streak, 1, 0.5f, 0.5f));
        assertEquals(width, side0.distanceTo(side1), 1.0e-5);
    }

    @Test
    void cubeTipIsCenteredAndUsesWidth() {
        for (float width : new float[]{0.03f, 0.08f, 0.5f}) {
            Transformation tip = BrushRenderer.cubeTipTransform(width);
            assertOrigin(applyBlock(tip, 0.5f, 0.5f, 0.5f));
            Vector3f min = applyBlock(tip, 0, 0, 0);
            Vector3f max = applyBlock(tip, 1, 1, 1);
            assertEquals(width, max.x - min.x, 1.0e-5);
            assertEquals(width, max.y - min.y, 1.0e-5);
            assertEquals(width, max.z - min.z, 1.0e-5);
        }
    }

    @Test
    void itemStreakMatchesSegmentCenterEndpointsAndWidth() {
        assertItemStreak(new Vec3(0, 64, 0), new Vec3(0, 64, 4), 0.08f);
        assertItemStreak(new Vec3(-3, 70, 1), new Vec3(2, 65, -5), 0.5f);
        assertItemStreak(new Vec3(8, 64, 8), new Vec3(8.2, 64, 8), 0.03f);
    }

    private static void assertItemStreak(Vec3 a, Vec3 b, float width) {
        Vec3 delta = b.subtract(a);
        Transformation streak = BrushRenderer.itemStreakTransform(a, b, width);
        Vec3 center = vec(applyItem(streak, 0.5f, 0.5f, 0.5f));
        assertEquals(delta.x / 2, center.x, 1.0e-5);
        assertEquals(delta.y / 2, center.y, 1.0e-5);
        assertEquals(delta.z / 2, center.z, 1.0e-5);

        Vec3 end0 = vec(applyItem(streak, 0.5f, 0, 0.5f));
        Vec3 end1 = vec(applyItem(streak, 0.5f, 1, 0.5f));
        assertEnds(end0, end1, Vec3.ZERO, delta);

        Vec3 side0 = vec(applyItem(streak, 0, 0.5f, 0.5f));
        Vec3 side1 = vec(applyItem(streak, 1, 0.5f, 0.5f));
        assertEquals(width, side0.distanceTo(side1), 1.0e-5);
    }

    private static void assertEnds(Vec3 p0, Vec3 p1, Vec3 expected0, Vec3 expected1) {
        boolean forward = near(p0, expected0) && near(p1, expected1);
        boolean reverse = near(p0, expected1) && near(p1, expected0);
        assertTrue(forward || reverse, "item streak endpoints must cover the segment");
    }

    private static boolean near(Vec3 actual, Vec3 expected) {
        return actual.distanceToSqr(expected) < 1.0e-8;
    }

    private static Vec3 vec(Vector3f value) {
        return new Vec3(value.x, value.y, value.z);
    }

    @Test
    void blockStreakCrossSectionUsesWidth() {
        for (float width : new float[]{0.03f, 0.08f, 0.5f}) {
            Vec3 a = new Vec3(0, 64, 0);
            Vec3 b = new Vec3(0, 64, 4);
            Vector3f min = applyBlock(BrushRenderer.segmentTransform(a, b, width), 0, 0, 0);
            Vector3f max = applyBlock(BrushRenderer.segmentTransform(a, b, width), 1, 1, 0);
            assertEquals(width, max.x - min.x, 1.0e-5);
            assertEquals(width, max.y - min.y, 1.0e-5);
        }
    }
}
