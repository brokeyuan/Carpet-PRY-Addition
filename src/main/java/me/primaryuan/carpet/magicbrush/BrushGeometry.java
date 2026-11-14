package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * 笔尖定位与线段变换的纯几何计算，不依赖在线玩家。
 *
 * <p>世界坐标与方向用 double 计算；只有局部尺寸和局部偏移进入 float 的
 * Transformation，世界绝对坐标不进 float，保证远坐标不丢精度。</p>
 *
 * <p>贴面定位：笔尖停在第一个有碰撞的方块表面朝玩家一侧，沿面法线偏移
 * 半个笔触截面再留安全间隙；同一面（法线同向、平面偏移一致）的中心线
 * 保持同一平行平面，相邻方块砖缝可一笔画过。</p>
 */
public final class BrushGeometry {

    /** 原版方块模型局部坐标下的两端采样点（模型占 [0,1]^3） */
    public static final Vector3f LOCAL_A = new Vector3f(0.5f, 0.5f, 0.0f);
    public static final Vector3f LOCAL_B = new Vector3f(0.5f, 0.5f, 1.0f);

    /** 笔尖一次定位的结果：命中墙面时带朝玩家的面法线，空中为 null */
    public record Cursor(Vec3 point, Vec3 normal) {
        public static Cursor air(Vec3 point) {
            return new Cursor(point, null);
        }

        public boolean wall() {
            return normal != null;
        }
    }

    private BrushGeometry() {}

    /** 笔尖位置：眼睛沿视线方向推 depth 格（未贴面的原始球面定位） */
    public static Vec3 cursor(Vec3 eye, Vec3 direction, double depth) {
        if (!BrushLimits.isFinite(depth) || depth <= 0) {
            throw new IllegalArgumentException("depth must be finite positive: " + depth);
        }
        Vec3 dir = requireFiniteUnit(direction);
        return eye.add(dir.scale(depth));
    }

    /**
     * 贴面笔尖：命中点沿面法线偏移半个截面加安全间隙，粗笔可见不埋入墙。
     * 截面与墙面平行（{@link #wallSegmentTransform}），偏移半宽即贴合表面。
     */
    public static Vec3 surfacePoint(Vec3 hit, Vec3 normal, float width) {
        double offset = width / 2.0 + BrushLimits.SURFACE_EPSILON;
        return hit.add(normal.scale(offset));
    }

    /** 两个贴面区域是否同一笔可连续：同向法线且同一平行平面；空中与空中恒同区 */
    public static boolean sameSurface(Vec3 normalA, double planeA, Vec3 normalB, double planeB) {
        if (normalA == null || normalB == null) {
            return normalA == null && normalB == null;
        }
        if (normalA.dot(normalB) < BrushLimits.SURFACE_NORMAL_DOT) {
            return false;
        }
        return Math.abs(planeA - planeB) <= BrushLimits.SURFACE_PLANE_EPSILON;
    }

    /** 贴面平面偏移：法线与面上一点的点积，用于区域比较 */
    public static double planeOffset(Vec3 normal, Vec3 point) {
        return normal.dot(point);
    }

    /** 法线是否为有限且大致归一的非零向量（存档读取校验用） */
    public static boolean isValidNormal(Vec3 normal) {
        if (normal == null) {
            return false;
        }
        double length = normal.length();
        return BrushLimits.isFinite(length) && length > 0.5 && length < 1.5;
    }

    /** 归一化面法线；非法输入返回 null（调用方回退空中语义） */
    public static Vec3 normalizeNormal(Vec3 normal) {
        if (!isValidNormal(normal)) {
            return null;
        }
        return normal.scale(1.0 / normal.length());
    }

    /** 与线段 AB 共线的点相对首尾连线的最大允许偏差 */
    public static double mergeDeviation(float width) {
        return Math.max(BrushLimits.MERGE_DEVIATION_MIN, width * 0.5);
    }

    /**
     * 点 p 是否可并入 A→B 的直杆跨度：p 在 B 前方且偏离 AB 连线不超过容差。
     * 曲线、转角处偏差超限，自然断开保留细节。
     */
    public static boolean canMerge(Vec3 a, Vec3 b, Vec3 p, double tolerance) {
        Vec3 chord = b.subtract(a);
        double length = chord.length();
        if (length < 1.0e-6 || !BrushLimits.isFinite(length)) {
            return false;
        }
        Vec3 dir = chord.scale(1.0 / length);
        Vec3 delta = p.subtract(a);
        double progress = delta.dot(dir);
        if (progress <= length) {
            return false;
        }
        Vec3 projected = dir.scale(progress);
        return delta.subtract(projected).length() <= tolerance;
    }

    /**
     * 整段复核：跨度内所有中间点相对首尾连线的偏差都不超过容差。
     * 逐段检查只能看到相邻点，缓弯会逐步累积偏离；合并前用它整段确认。
     *
     * @param points   完整点列表（段 i 连接 points[i] 与 points[i+1]）
     * @param firstSeg 跨度首段号
     * @param lastSeg  跨度末段号
     */
    public static boolean spanWithinChord(java.util.List<Vec3> points, int firstSeg, int lastSeg,
                                          double tolerance) {
        if (firstSeg < 0 || lastSeg < firstSeg || lastSeg + 1 >= points.size()) {
            return false;
        }
        Vec3 a = points.get(firstSeg);
        Vec3 b = points.get(lastSeg + 1);
        Vec3 chord = b.subtract(a);
        double length = chord.length();
        if (length < 1.0e-6 || !BrushLimits.isFinite(length)) {
            return firstSeg == lastSeg;
        }
        Vec3 dir = chord.scale(1.0 / length);
        for (int i = firstSeg + 1; i <= lastSeg; i++) {
            Vec3 delta = points.get(i).subtract(a);
            double progress = delta.dot(dir);
            Vec3 projected = dir.scale(progress);
            if (delta.subtract(projected).length() > tolerance) {
                return false;
            }
        }
        return true;
    }

    /**
     * 线段细杆：原点为中点 C，变换把方块局部 (0.5,0.5,0) 映射到 A、(0.5,0.5,1) 映射到 B，
     * 截面为 w×w。d 与参考 +Z 反平行时 rotationTo 选取正交轴，不产生 NaN。
     */
    public static Rod segment(Vec3 a, Vec3 b, float width) {
        if (!BrushLimits.isFinite(width) || width <= 0) {
            throw new IllegalArgumentException("width must be finite positive: " + width);
        }
        Vec3 v = requireFinite(b.subtract(a), "segment");
        double length = v.length();
        if (length < 1.0e-4) {
            throw new IllegalArgumentException("zero-length segment");
        }
        Vec3 dir = v.scale(1.0 / length);
        Vector3f dirF = new Vector3f((float) dir.x, (float) dir.y, (float) dir.z);
        Quaternionf q = new Quaternionf().rotationTo(new Vector3f(0, 0, 1), dirF);
        float halfW = width / 2.0f;
        float halfL = (float) (length / 2.0);
        Vector3f translation = q.transform(new Vector3f(-halfW, -halfW, -halfL), new Vector3f());
        org.joml.Vector3f scale = new org.joml.Vector3f(width, width, halfL * 2.0f);
        // 原点保持 double：世界绝对坐标不进 float（float 只承载局部尺寸与局部偏移）
        Vec3 origin = new Vec3((a.x + b.x) / 2.0, (a.y + b.y) / 2.0, (a.z + b.z) / 2.0);
        return new Rod(
                origin,
                new com.mojang.math.Transformation(translation, q, scale, new Quaternionf()),
                a, b);
    }

    /**
     * 贴面线段细杆：截面局部 X 轴对齐墙面法线（局部 Z 对齐段方向），
     * 中心线两端沿法线各偏移半宽后恰好贴合墙面表面。
     * a、b 已在贴面平行平面上（同面段的连线必与法线垂直）。
     */
    public static Rod wallSegment(Vec3 a, Vec3 b, Vec3 normal, float width) {
        Vec3 dir = requireFinite(b.subtract(a), "wall segment");
        double length = dir.length();
        Vec3 unitDir = dir.scale(1.0 / length);
        Vec3 targetX = normal.subtract(unitDir.scale(normal.dot(unitDir)));
        double xLength = targetX.length();
        Vector3f dirF = new Vector3f((float) unitDir.x, (float) unitDir.y, (float) unitDir.z);
        if (xLength < 1.0e-4) {
            // 方向与法线平行（理论不出现的兜底）：退回默认正交基
            Quaternionf fallback = new Quaternionf().rotationTo(new Vector3f(0, 0, 1), dirF);
            return rodFromRotation(fallback, a, b, width, length);
        }
        targetX = targetX.scale(1.0 / xLength);
        // 先把局部 +Z 转到段方向，再绕段方向滚转，使局部 +X 指向墙面法线
        Quaternionf q = new Quaternionf().rotationTo(new Vector3f(0, 0, 1), dirF);
        Vector3f currentX = q.transform(new Vector3f(1, 0, 0), new Vector3f());
        Vector3f cross = currentX.cross(new Vector3f(
                (float) targetX.x, (float) targetX.y, (float) targetX.z), new Vector3f());
        double dot = Math.clamp(currentX.dot(
                new Vector3f((float) targetX.x, (float) targetX.y, (float) targetX.z)), -1.0, 1.0);
        float roll = (float) Math.atan2(dirF.dot(cross), dot);
        Quaternionf rolled = new Quaternionf().rotationAxis(roll,
                dirF.x, dirF.y, dirF.z).mul(q);
        return rodFromRotation(rolled, a, b, width, length);
    }

    /** 按既定旋转构造细杆：实体基点取段起点，局部 (0.5,0.5,0) → A */
    private static Rod rodFromRotation(Quaternionf q, Vec3 a, Vec3 b, float width, double length) {
        float halfW = width / 2.0f;
        Vector3f translation = q.transform(new Vector3f(-halfW, -halfW, 0), new Vector3f());
        org.joml.Vector3f scale = new org.joml.Vector3f(width, width, (float) length);
        return new Rod(
                a,
                new com.mojang.math.Transformation(translation, q, scale, new Quaternionf()),
                a, b);
    }

    private static Vec3 requireFiniteUnit(Vec3 dir) {
        if (!BrushLimits.isFinite(dir.x) || !BrushLimits.isFinite(dir.y) || !BrushLimits.isFinite(dir.z)) {
            throw new IllegalArgumentException("direction must be finite");
        }
        double len = dir.length();
        if (len < 1.0e-9) {
            throw new IllegalArgumentException("direction must be non-zero");
        }
        return dir.scale(1.0 / len);
    }

    private static Vec3 requireFinite(Vec3 v, String what) {
        if (!BrushLimits.isFinite(v.x) || !BrushLimits.isFinite(v.y) || !BrushLimits.isFinite(v.z)) {
            throw new IllegalArgumentException(what + " must be finite");
        }
        return v;
    }

    /** 一根细杆的实体原点与变换；apply 供测试校验端点映射 */
    public record Rod(Vec3 origin, com.mojang.math.Transformation transformation, Vec3 a, Vec3 b) {
        public Vec3 apply(Vector3f local) {
            org.joml.Vector3f v = new org.joml.Vector3f(local);
            transformation.getMatrix().transformPosition(v);
            return new Vec3(origin.x + v.x, origin.y + v.y, origin.z + v.z);
        }
    }
}
