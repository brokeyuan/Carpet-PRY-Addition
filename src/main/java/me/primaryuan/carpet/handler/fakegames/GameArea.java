package me.primaryuan.carpet.handler.fakegames;

/**
 * 场地模型：圆形、矩形、三维空域与无场地。
 *
 * <p>判定与显示共用同一份几何数据：圆形只限制水平半径，矩形限制四边，
 * 三维空域同时限制水平半径与高度，无场地不做位置限制（猜词类）。
 * 坐标使用世界方块坐标，矩形边界按方块中心归一化到 [minX, maxX+1)。</p>
 */
public record GameArea(Shape shape, double centerX, double centerZ,
                       int minX, int maxX, int minZ, int maxZ,
                       int minY, int maxY, double radius) {

    public enum Shape {
        CIRCLE,
        RECT,
        BOX,
        NONE
    }

    public static GameArea circle(double centerX, double centerZ, double radius, int minY, int maxY) {
        return new GameArea(Shape.CIRCLE, centerX, centerZ,
                0, 0, 0, 0, minY, maxY, Math.max(1.0, radius));
    }

    public static GameArea rect(double centerX, double centerZ, int width, int length,
                                int minY, int maxY) {
        int halfWidth = Math.max(1, width / 2);
        int halfLength = Math.max(1, length / 2);
        int blockX = (int) Math.floor(centerX);
        int blockZ = (int) Math.floor(centerZ);
        return new GameArea(Shape.RECT, centerX, centerZ,
                blockX - halfWidth, blockX + halfWidth, blockZ - halfLength, blockZ + halfLength,
                minY, maxY, Math.max(halfWidth, halfLength));
    }

    public static GameArea box(double centerX, double centerZ, double radius, int minY, int maxY) {
        return new GameArea(Shape.BOX, centerX, centerZ,
                0, 0, 0, 0, minY, maxY, Math.max(1.0, radius));
    }

    public static GameArea none() {
        return new GameArea(Shape.NONE, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    public boolean finite() {
        return shape != Shape.NONE;
    }

    public boolean contains(double x, double y, double z) {
        if (!finite()) {
            return true;
        }
        if (shape == Shape.BOX && (y < minY || y > maxY)) {
            return false;
        }
        if (shape == Shape.RECT) {
            return x >= minX && x < maxX + 1.0 && z >= minZ && z < maxZ + 1.0;
        }
        double dx = x - centerX;
        double dz = z - centerZ;
        return dx * dx + dz * dz <= radius * radius;
    }

    /** 到边界的水平剩余距离；无场地返回正无穷。 */
    public double horizontalMargin(double x, double z) {
        if (!finite()) {
            return Double.POSITIVE_INFINITY;
        }
        if (shape == Shape.RECT) {
            return Math.min(Math.min(x - minX, maxX + 1.0 - x),
                    Math.min(z - minZ, maxZ + 1.0 - z));
        }
        double dx = x - centerX;
        double dz = z - centerZ;
        return radius - Math.sqrt(dx * dx + dz * dz);
    }
}
