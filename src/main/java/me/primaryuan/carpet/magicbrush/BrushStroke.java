package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

/**
 * 一笔不可变笔画：数据唯一真相，与显示实体无关。
 * 点列表构造后不可变；段数 = 点数 - 1。
 * 材质见 {@link BrushMaterials}：dye:颜色 / block:方块ID / item:物品ID。
 * 贴面笔画记录面法线（朝玩家一侧），空中笔画为 null；同一笔只在同一贴面区域。
 */
public final class BrushStroke {
    private final UUID id;
    private final UUID owner;
    private final String dimension;
    private final long createdAt;
    private final String material;
    private final float width;
    /** 贴面法线（归一化，朝玩家一侧）；null = 空中笔画 */
    private final Vec3 normal;
    private final List<Vec3> points;
    /** 构造时一次计算的包围盒，距离维护不再按段遍历整笔点列表 */
    private final Vec3 aabbMin;
    private final Vec3 aabbMax;

    public BrushStroke(UUID id, UUID owner, String dimension, long createdAt,
                       String material, float width, List<Vec3> points) {
        this(id, owner, dimension, createdAt, material, width, null, points);
    }

    public BrushStroke(UUID id, UUID owner, String dimension, long createdAt,
                       String material, float width, Vec3 normal, List<Vec3> points) {
        this.id = id;
        this.owner = owner;
        this.dimension = dimension;
        this.createdAt = createdAt;
        this.material = material;
        this.width = width;
        this.normal = normal;
        this.points = List.copyOf(points);
        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxY = -Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;
        for (Vec3 p : this.points) {
            minX = Math.min(minX, p.x);
            minY = Math.min(minY, p.y);
            minZ = Math.min(minZ, p.z);
            maxX = Math.max(maxX, p.x);
            maxY = Math.max(maxY, p.y);
            maxZ = Math.max(maxZ, p.z);
        }
        this.aabbMin = new Vec3(minX, minY, minZ);
        this.aabbMax = new Vec3(maxX, maxY, maxZ);
    }

    public UUID id() {
        return id;
    }

    public UUID owner() {
        return owner;
    }

    /** 维度 ID 字符串，如 minecraft:overworld */
    public String dimension() {
        return dimension;
    }

    public long createdAt() {
        return createdAt;
    }

    /** 笔触材质，如 dye:white、block:minecraft:oak_planks、item:minecraft:stick */
    public String material() {
        return material;
    }

    public float width() {
        return width;
    }

    /** 贴面法线（归一化，朝玩家一侧）；null = 空中笔画 */
    public Vec3 normal() {
        return normal;
    }

    /** 是否贴面笔画 */
    public boolean wall() {
        return normal != null;
    }

    /** 不可变点列表，至少 2 点 */
    public List<Vec3> points() {
        return points;
    }

    public int segmentCount() {
        return points.size() - 1;
    }

    public Vec3 firstPoint() {
        return points.get(0);
    }

    public Vec3 lastPoint() {
        return points.get(points.size() - 1);
    }

    /** 线段原点所属方块坐标（实体创建位置） */
    public Vec3 segmentOrigin(int segmentIndex) {
        Vec3 a = points.get(segmentIndex);
        Vec3 b = points.get(segmentIndex + 1);
        return new Vec3((a.x + b.x) / 2.0, (a.y + b.y) / 2.0, (a.z + b.z) / 2.0);
    }

    /** 该笔某段的起止点 */
    public Vec3 segmentStart(int segmentIndex) {
        return points.get(segmentIndex);
    }

    public Vec3 segmentEnd(int segmentIndex) {
        return points.get(segmentIndex + 1);
    }

    /** 包围盒最小角（构造时缓存） */
    public Vec3 aabbMin() {
        return aabbMin;
    }

    /** 包围盒最大角（构造时缓存） */
    public Vec3 aabbMax() {
        return aabbMax;
    }

    /** 点到笔画 AABB 的最近距离平方（不是只用中心点，长笔近端也判近） */
    public double distanceToSqr(Vec3 pos) {
        double dx = pos.x < aabbMin.x ? aabbMin.x - pos.x : (pos.x > aabbMax.x ? pos.x - aabbMax.x : 0);
        double dy = pos.y < aabbMin.y ? aabbMin.y - pos.y : (pos.y > aabbMax.y ? pos.y - aabbMax.y : 0);
        double dz = pos.z < aabbMin.z ? aabbMin.z - pos.z : (pos.z > aabbMax.z ? pos.z - aabbMax.z : 0);
        return dx * dx + dy * dy + dz * dz;
    }

    public double distanceToSqrCenter(Vec3 pos) {
        double cx = (aabbMin.x + aabbMax.x) / 2.0;
        double cy = (aabbMin.y + aabbMax.y) / 2.0;
        double cz = (aabbMin.z + aabbMax.z) / 2.0;
        double dx = cx - pos.x;
        double dy = cy - pos.y;
        double dz = cz - pos.z;
        return dx * dx + dy * dy + dz * dz;
    }
}
