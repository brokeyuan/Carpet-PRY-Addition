package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * 显示缓存中的轻量跨度引用：保存跨度起点（首段号）、覆盖段数、端点、外观、
 * 贴面法线与所属笔画的缓存 AABB，不持有整笔点列表。活动笔按单段登记；
 * 已保存笔画的共线短段可合并为一个跨度（segCount &gt; 1）。
 */
record BrushSegmentRef(UUID strokeId, UUID owner, String dimension, int segIdx, int segCount,
                       Vec3 start, Vec3 end, String material, float width,
                       Vec3 normal, Vec3 strokeMin, Vec3 strokeMax, boolean preview) {

    static BrushSegmentRef from(BrushStroke stroke, int segIdx) {
        return new BrushSegmentRef(stroke.id(), stroke.owner(), stroke.dimension(), segIdx, 1,
                stroke.segmentStart(segIdx), stroke.segmentEnd(segIdx),
                stroke.material(), stroke.width(), stroke.normal(),
                stroke.aabbMin(), stroke.aabbMax(),
                false);
    }

    /** 活动笔段：只用两端点做距离判断，不保留整笔点列表或快照。 */
    static BrushSegmentRef active(UUID strokeId, UUID owner, String dimension, int segIdx,
                                  Vec3 start, Vec3 end, String material, float width) {
        return new BrushSegmentRef(strokeId, owner, dimension, segIdx, 1, start, end,
                material, width, null, null, null, true);
    }

    /** 活动笔段（贴面）：带面法线，渲染端用它对齐截面。 */
    static BrushSegmentRef active(UUID strokeId, UUID owner, String dimension, int segIdx,
                                  Vec3 start, Vec3 end, String material, float width, Vec3 normal) {
        return new BrushSegmentRef(strokeId, owner, dimension, segIdx, 1, start, end,
                material, width, normal, null, null, true);
    }

    /** 合并跨度：覆盖同一笔画的 [firstSeg..lastSeg]，几何为两端点直杆 */
    static BrushSegmentRef span(BrushStroke stroke, int firstSeg, int lastSeg) {
        return new BrushSegmentRef(stroke.id(), stroke.owner(), stroke.dimension(), firstSeg,
                lastSeg - firstSeg + 1,
                stroke.segmentStart(firstSeg), stroke.segmentEnd(lastSeg),
                stroke.material(), stroke.width(), stroke.normal(),
                stroke.aabbMin(), stroke.aabbMax(), false);
    }

    /** 跨度末段号 */
    int lastSegment() {
        return segIdx + segCount - 1;
    }

    String key() {
        return BrushRepository.displayKey(strokeId, segIdx);
    }

    /** 使用笔画 AABB 的 O(1) 距离；活动段用两端点包围盒，不遍历点列表。 */
    double distanceToSqr(Vec3 pos) {
        double minX;
        double minY;
        double minZ;
        double maxX;
        double maxY;
        double maxZ;
        if (strokeMin != null && strokeMax != null) {
            minX = strokeMin.x;
            minY = strokeMin.y;
            minZ = strokeMin.z;
            maxX = strokeMax.x;
            maxY = strokeMax.y;
            maxZ = strokeMax.z;
        } else {
            minX = Math.min(start.x, end.x);
            minY = Math.min(start.y, end.y);
            minZ = Math.min(start.z, end.z);
            maxX = Math.max(start.x, end.x);
            maxY = Math.max(start.y, end.y);
            maxZ = Math.max(start.z, end.z);
        }
        double dx = pos.x < minX ? minX - pos.x : (pos.x > maxX ? pos.x - maxX : 0);
        double dy = pos.y < minY ? minY - pos.y : (pos.y > maxY ? pos.y - maxY : 0);
        double dz = pos.z < minZ ? minZ - pos.z : (pos.z > maxZ ? pos.z - maxZ : 0);
        return dx * dx + dy * dy + dz * dz;
    }
}
