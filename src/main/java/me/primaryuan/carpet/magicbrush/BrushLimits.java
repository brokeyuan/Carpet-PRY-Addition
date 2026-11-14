package me.primaryuan.carpet.magicbrush;

import java.util.Locale;

/** 默认预算与参数范围（工程默认值，非性能承诺） */
public final class BrushLimits {
    public static final int MAX_SESSIONS = 16;
    public static final int MAX_STROKE_SEGMENTS = 1024;
    public static final int MAX_PLAYER_SEGMENTS_PER_DIM = 2048;
    public static final int MAX_TOTAL_SEGMENTS = 8192;
    public static final int MAX_DISPLAYS = 4096;
    public static final int MAX_STROKE_TICKS = 1200;
    public static final int REDO_PER_PLAYER_DIM = 20;
    /** 每 tick 最多追加段数，超出视为移动过快 */
    public static final int MAX_SEGMENTS_PER_TICK = 48;
    /** 每 tick 最多新建/回收的显示实体数 */
    public static final int MAX_DISPLAYS_CREATED_PER_TICK = 64;
    public static final int MAX_DISPLAYS_DISCARDED_PER_TICK = 128;
    /** 显示缓存距离迟滞：进入 64，退出 80 */
    public static final double DISPLAY_ENTER_DISTANCE = 64.0;
    public static final double DISPLAY_EXIT_DISTANCE = 80.0;
    /**
     * 活动前端/笔尖的客户端插值 tick 数，也是与固定段交接的显示进度约定。
     * 固定段在采样后下一 tick 才释放，因此取 1 tick，避免活动段按多 tick
     * 插值长期滞后于固定段。实际客户端同帧仍受收包和渲染时序影响，不能由该值单独保证。
     */
    public static final int DISPLAY_INTERPOLATION_TICKS = 1;
    /** 抬笔后等待最后固定段实际创建的上限；超过后清理活动尾段，避免无限保留 */
    public static final int HANDOFF_MAX_WAIT_TICKS = 20;
    /** 单笔时长上限（tick） */
    public static final int MAX_STROKE_TICK_COUNT = 1200;
    /** 相邻 tick 眼睛位移超过该值触发抬笔保护（异常速度，不区分传送） */
    public static final double EYE_JUMP_PROTECTION = 4.0;
    /** 采样基础间距下限 */
    public static final double MIN_SAMPLE_STEP = 0.1;
    /** 采样间距上限：粗笔也不放大间距，避免弧线明显变折 */
    public static final double MAX_SAMPLE_STEP = 0.25;
    /** 线段细分上限长度 */
    public static final double MAX_ROD_LENGTH = 1.0;
    /** 存档文件大小上限（字节） */
    public static final long MAX_FILE_BYTES = 8L * 1024 * 1024;
    /** 坐标/段长约束：读、写、采样共用 */
    public static final double MAX_COORD = 3.0e7;
    public static final double MAX_Y = 2048.0;
    public static final double MAX_SEGMENT_LENGTH = 16.0;
    /** 参数范围（宽度全程使用 float，命令参数与存档读写同一精度域） */
    public static final float MIN_WIDTH = 0.03f;
    public static final float MAX_WIDTH = 1.0f;
    public static final double MIN_DEPTH = 0.5;
    public static final double MAX_DEPTH = 16.0;
    public static final float DEFAULT_WIDTH = 0.08f;
    public static final double DEFAULT_DEPTH = 2.0;
    /** 笔尖插值平滑度范围与默认（tick；0 为立即更新的对照） */
    public static final int MIN_SMOOTH = 0;
    public static final int MAX_SMOOTH = 3;
    public static final int DEFAULT_SMOOTH = 1;
    /** 贴面偏移在半宽之外再加的安全间隙，防止与墙面共面闪烁 */
    public static final double SURFACE_EPSILON = 0.005;
    /** 贴面区域判定：法线夹角余弦下限与平面偏移差上限 */
    public static final double SURFACE_NORMAL_DOT = 0.999;
    public static final double SURFACE_PLANE_EPSILON = 0.005;
    /** 快捷调节步长：远近（格）、粗细（格）、平滑度（tick） */
    public static final double ADJUST_DEPTH_STEP = 0.25;
    public static final float ADJUST_WIDTH_STEP = 0.05f;
    /** 显示层合并：跨度内采样点偏离首尾连线的容差（随半宽放大，下限防细线折角） */
    public static final double MERGE_DEVIATION_MIN = 0.015;

    private BrushLimits() {}

    public static boolean isFinite(double v) {
        return Double.isFinite(v);
    }

    /** 宽度只按 float 域判定：命令参数、写入候选、存档读取共用 */
    public static boolean widthInLimits(float w) {
        return Float.isFinite(w) && w >= MIN_WIDTH && w <= MAX_WIDTH;
    }

    public static boolean pointInLimits(net.minecraft.world.phys.Vec3 p) {
        return p != null
                && isFinite(p.x) && isFinite(p.y) && isFinite(p.z)
                && Math.abs(p.x) <= MAX_COORD && Math.abs(p.z) <= MAX_COORD && Math.abs(p.y) <= MAX_Y;
    }

    public static boolean depthInLimits(double d) {
        return Double.isFinite(d) && d >= MIN_DEPTH && d <= MAX_DEPTH;
    }

    /** 平滑度按整数 tick 判定：命令参数与快捷调节共用 */
    public static boolean smoothInLimits(int s) {
        return s >= MIN_SMOOTH && s <= MAX_SMOOTH;
    }

    /** 规范化颜色名：小写，供命令与存档比较 */
    public static String normalizeColor(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
