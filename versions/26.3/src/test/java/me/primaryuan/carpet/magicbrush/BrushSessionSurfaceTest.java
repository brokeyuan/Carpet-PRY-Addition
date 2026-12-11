package me.primaryuan.carpet.magicbrush;

import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import me.primaryuan.carpet.util.TestRegistries;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 贴面定位、跨界自动分笔、连线阻挡与平滑度（假玩家驱动，无 Unsafe） */
class BrushSessionSurfaceTest {

    /** 脚本化墙面：z = WALL_Z 的竖直平面，法线朝 -Z（朝向玩家一侧） */
    private static final double WALL_Z = 1.5;
    private static final Vec3 WALL_NORMAL = new Vec3(0, 0, -1);

    @TempDir
    Path tempDir;

    private BrushRepository repo;
    private TestHost host;
    private TestPlayer player;

    @BeforeAll
    static void bootstrap() {
        TestRegistries.bootstrap();
    }

    /** 测试用假玩家：贴面探测按真实射线-平面相交脚本化（默认全部空中） */
    private static class TestPlayer implements BrushPlayerView {
        UUID id = UUID.randomUUID();
        Vec3 eye = new Vec3(0, 64, 0);
        Vec3 view = new Vec3(0, 0, 1);
        String dim = "minecraft:overworld";
        List<Component> messages = new ArrayList<>();
        /** from→to 探测是否命中墙面 */
        boolean probeHit = false;
        /** 连线探测是否命中（阻挡检查），按窄柱 x=0.7 脚本化 */
        java.util.function.BiPredicate<Vec3, Vec3> connectorHit = (from, to) -> false;

        @Override public UUID uuid() { return id; }
        @Override public String name() { return "TestPlayer"; }
        @Override public boolean isAlive() { return true; }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isPassenger() { return false; }
        @Override public String dimension() { return dim; }
        @Override public Vec3 eye() { return eye; }
        @Override public Vec3 view() { return view; }
        net.minecraft.world.item.ItemStack hand = net.minecraft.world.item.ItemStack.EMPTY;
        net.minecraft.world.item.ItemStack offhand = net.minecraft.world.item.ItemStack.EMPTY;
        @Override public net.minecraft.world.item.ItemStack mainHandItem() { return hand; }
        @Override public net.minecraft.world.item.ItemStack offhandItem() { return offhand; }
        @Override public Surface probe(Vec3 from, Vec3 to) {
            if (connectorHit.test(from, to)) {
                // 连线命中点取两端点中点，严格落在两点之间
                return new Surface(from.add(to).scale(0.5), new Vec3(0, 1, 0));
            }
            if (probeHit) {
                Vec3 hit = planeHit(from, to);
                if (hit != null) {
                    return new Surface(hit, WALL_NORMAL);
                }
            }
            return null;
        }

        /** 探测线段与墙面平面 z=WALL_Z 的相交（不含端点越过的情况） */
        private Vec3 planeHit(Vec3 from, Vec3 to) {
            Vec3 dir = to.subtract(from);
            if (Math.abs(dir.z) < 1.0e-9 || dir.z < 0) {
                return null;
            }
            double t = (WALL_Z - from.z) / dir.z;
            if (t < 0 || t > 1) {
                return null;
            }
            return from.add(dir.scale(t));
        }

        @Override public void actionBar(Component msg) {}
        @Override public void message(Component msg) { messages.add(msg); }
    }

    private static class TestHost implements BrushSession.Host {
        Vec3 lastTipPos;
        int lastTipSmooth;
        Vec3 liveFrom;
        Vec3 liveTo;
        Vec3 liveNormal;
        int lastLiveSmooth;
        int liveClears;
        int addedSegments;
        int lastRevealDelay = -1;
        final List<UUID> revealedStrokes = new ArrayList<>();
        final List<UUID> removedPreviews = new ArrayList<>();

        @Override public BrushSession.SegmentDisplay addSegment(BrushSegmentRef ref) {
            addedSegments++;
            return BrushSession.SegmentDisplay.QUEUED;
        }

        @Override public void ensureStroke(BrushStroke stroke, int delayTicks) {
            revealedStrokes.add(stroke.id());
            lastRevealDelay = delayTicks;
        }

        @Override public void removePreview(UUID strokeId) {
            removedPreviews.add(strokeId);
        }

        @Override public void updateLiveSegment(BrushPlayerView p, Vec3 from, Vec3 to,
                                                String m, float w, Vec3 normal, int smooth) {
            lastLiveSmooth = smooth;
            liveFrom = from;
            liveTo = to;
            liveNormal = normal;
        }

        @Override public void clearLiveSegment(UUID playerId) {
            liveClears++;
        }

        @Override public void updateTip(BrushPlayerView p, Vec3 pos,
                                        net.minecraft.world.item.ItemStack hand,
                                        net.minecraft.world.item.DyeColor color, float width, int smooth) {
            lastTipPos = pos;
            lastTipSmooth = smooth;
        }

        @Override public void holdTail(BrushPlayerView p, UUID strokeId, Vec3 from, Vec3 to,
                                       String m, float w, Vec3 normal, int smooth,
                                       int firstSeg, int lastSeg) {}

        @Override public void removeTail(UUID strokeId) {}

        @Override public void removeTip(UUID playerId) {}

        @Override public boolean isSegmentDisplayed(UUID strokeId, int segmentIndex) {
            return false;
        }

        @Override public int activeSegments(UUID exclude, UUID owner, String dim) {
            return 0;
        }

        @Override public int activeSegments(UUID exclude) {
            return 0;
        }
    }

    @BeforeEach
    void setup() {
        Path file = tempDir.resolve("test.json");
        BrushStore store = new BrushStore(file, BrushStore.realIO(file));
        repo = new BrushRepository(store);
        repo.load();
        host = new TestHost();
        player = new TestPlayer();
    }

    private BrushSession session() {
        var session = new BrushSession(player, player.dim, repo, host);
        session.setTool(BrushSession.Tool.AUTO);
        return session;
    }

    /** 贴面中心线的 z 坐标：墙面减去半截面加安全间隙 */
    private static double wallOffsetZ(float width) {
        return WALL_Z - (width / 2 + BrushLimits.SURFACE_EPSILON);
    }

    /** 墙面命中时的笔尖：表面沿法线偏移半宽加安全间隙 */
    @Test
    void wallCursorSnapsToSurface() {
        player.probeHit = true;
        var s = session();
        s.tick();
        assertEquals(wallOffsetZ(s.width()), host.lastTipPos.z, 1.0e-9, "笔尖应贴在墙面朝玩家一侧");
        assertEquals(0, host.lastTipPos.x, 1.0e-9);
        assertTrue(s.tipOnWall(), "笔尖贴墙状态应为真");
    }

    /** 空中探测落空时按原距离定位，贴墙状态为假 */
    @Test
    void airCursorKeepsSphericalPosition() {
        var s = session();
        s.tick();
        assertEquals(new Vec3(0, 64, 2), host.lastTipPos, "未命中按原有距离在空中定位");
        assertFalse(s.tipOnWall());
    }

    /** 墙面采样：点全部落在贴面平行平面上，笔画带法线保存 */
    @Test
    void wallStrokeSamplesAlongSurface() {
        player.probeHit = true;
        var s = session();
        assertTrue(s.startPen());
        for (int i = 0; i < 8; i++) {
            player.eye = new Vec3(i * 0.4, 64, 0);
            s.tick();
        }
        assertTrue(s.endPen());
        var strokes = repo.strokesIn(player.dim);
        assertEquals(1, strokes.size());
        var stroke = strokes.get(0);
        assertTrue(stroke.wall(), "贴面笔画应带法线");
        assertEquals(WALL_NORMAL, stroke.normal());
        for (Vec3 p : stroke.points()) {
            assertEquals(wallOffsetZ(s.width()), p.z, 1.0e-6, "中心线应保持在同一平行平面");
        }
    }

    /** 同面相邻方块（砖缝）一笔画过：同一平面不拆笔 */
    @Test
    void samePlanePassesOverBrickGaps() {
        player.probeHit = true;
        var s = session();
        assertTrue(s.startPen());
        for (int i = 0; i < 10; i++) {
            player.eye = new Vec3(i * 0.3, 64, 0);
            s.tick();
        }
        assertTrue(s.endPen());
        assertEquals(1, repo.strokesIn(player.dim).size(), "同平面相邻方块不拆笔");
    }

    /** 墙面进入空中：结束旧笔并在空中自动续画，两个区域间没有连接线 */
    @Test
    void wallToAirSplitsAndKeepsPenDown() {
        player.probeHit = true;
        var s = session();
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        s.tick();
        assertEquals(BrushSession.PenState.DRAWING, s.penState());

        // 视线越过墙缘：探测落空，空中定位
        player.probeHit = false;
        player.eye = new Vec3(0.8, 64, 0);
        s.tick();
        assertEquals(BrushSession.PenState.DRAWING, s.penState(), "墙面进入空中应保持落笔状态");
        assertEquals(1, repo.strokesIn(player.dim).size(), "旧笔应在跨界时提交");

        player.eye = new Vec3(1.2, 64, 0);
        s.tick();
        assertTrue(s.endPen());
        var strokes = repo.strokesIn(player.dim);
        assertEquals(2, strokes.size(), "空中续画后应保存两笔");
        var wallStroke = strokes.get(0);
        var airStroke = strokes.get(1);
        assertTrue(wallStroke.wall());
        assertNull(airStroke.normal(), "空中笔画无法线");
        // 两个区域间没有连接线：旧笔止于最后贴面采样点，新笔从空中笔尖起步
        assertFalse(wallStroke.lastPoint().equals(airStroke.firstPoint()),
                "跨界两笔不得共享边界点");
        assertEquals(wallOffsetZ(s.width()), wallStroke.lastPoint().z, 1.0e-6);
        assertEquals(new Vec3(0.8, 64, 2), airStroke.firstPoint());
        assertEquals(new Vec3(1.2, 64, 2), airStroke.lastPoint());
    }

    /** 空中进入墙面：同样自动分开 */
    @Test
    void airToWallSplitsStroke() {
        var s = session();
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        s.tick();

        player.probeHit = true;
        player.eye = new Vec3(0.8, 64, 0);
        s.tick();
        assertEquals(BrushSession.PenState.DRAWING, s.penState());
        assertEquals(1, repo.strokesIn(player.dim).size(), "旧空中笔应在跨界时提交");
        player.eye = new Vec3(1.2, 64, 0);
        s.tick();
        assertTrue(s.endPen());
        var strokes = repo.strokesIn(player.dim);
        assertEquals(2, strokes.size(), "墙面续画后应保存两笔");
        assertNull(strokes.get(0).normal(), "第一笔应在空中");
        assertTrue(strokes.get(1).wall(), "第二笔应落在墙面上");
        assertEquals(wallOffsetZ(s.width()), strokes.get(1).firstPoint().z, 1.0e-6);
    }

    /** 连线被窄柱阻挡：两个目标点都合法也要分开，不保存穿墙的连接段 */
    @Test
    void blockedConnectorSplitsStroke() {
        player.probeHit = true;
        player.connectorHit = (from, to) -> from.x < 0.7 && to.x > 0.7;
        var s = session();
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        s.tick();
        player.eye = new Vec3(1.0, 64, 0);
        s.tick();
        assertEquals(BrushSession.PenState.DRAWING, s.penState());
        assertEquals(1, repo.strokesIn(player.dim).size(), "阻挡处旧笔应已提交");
        player.eye = new Vec3(1.4, 64, 0);
        s.tick();
        assertTrue(s.endPen());
        var strokes = repo.strokesIn(player.dim);
        assertEquals(2, strokes.size(), "连线穿窄柱应拆笔");
        assertTrue(strokes.get(0).lastPoint().x <= 0.4 + 1.0e-9);
        assertEquals(new Vec3(1.0, 64, wallOffsetZ(s.width())), strokes.get(1).firstPoint(),
                "新笔应从柱另一侧笔尖起步");
        assertEquals(new Vec3(1.4, 64, wallOffsetZ(s.width())), strokes.get(1).lastPoint());
    }

    /** 抬笔补点：笔尖仍在墙面时沿面补入，离开区域时不补跨面点 */
    @Test
    void finalAppendStaysInRegion() {
        player.probeHit = true;
        var s = session();
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        // 视线微移使笔尖沿墙移动少量距离（补点使用同一贴面定位）
        player.view = new Vec3(0.05, 0, 1).normalize();
        assertTrue(s.endPen());
        var strokes = repo.strokesIn(player.dim);
        assertEquals(1, strokes.size());
        var stroke = strokes.get(0);
        for (Vec3 p : stroke.points()) {
            assertEquals(wallOffsetZ(s.width()), p.z, 1.0e-6, "补点也必须贴在同一平行平面");
        }
        assertTrue(stroke.points().size() >= 2, "补点后应有至少两段点");

        // 笔尖离开墙面（探测落空）时抬笔：不补入跨面点，空笔不保存
        var s2 = session();
        assertTrue(s2.startPen());
        player.view = new Vec3(0, 0, 1).normalize();
        player.eye = new Vec3(0, 64, 0);
        s2.tick();
        player.probeHit = false;
        int before = repo.strokesIn(player.dim).size();
        assertTrue(s2.endPen());
        assertEquals(before, repo.strokesIn(player.dim).size(),
                "跨面末点不得补入：旧笔止于最后贴面采样点，新区域单点不保存");
    }

    /** 活动线头携带贴面法线，空中为 null；跨界分笔后新线头从新区域起步 */
    @Test
    void liveSegmentCarriesSurfaceNormal() {
        player.probeHit = true;
        var s = session();
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        s.tick();
        assertEquals(WALL_NORMAL, host.liveNormal, "贴面线头应带法线");
        assertEquals(wallOffsetZ(s.width()), host.liveFrom.z, 1.0e-6);

        player.probeHit = false;
        player.eye = new Vec3(0.8, 64, 0);
        s.tick();
        player.eye = new Vec3(1.2, 64, 0);
        s.tick();
        assertNull(host.liveNormal, "空中线头无法线");
    }

    /** 平滑度：默认 1，抬笔可调 0–3，越界拒绝；笔尖立即收到新值 */
    @Test
    void smoothDefaultsAndAdjusts() {
        var s = session();
        assertEquals(BrushLimits.DEFAULT_SMOOTH, s.smooth());
        s.tick();
        assertEquals(BrushLimits.DEFAULT_SMOOTH, host.lastTipSmooth);
        assertTrue(s.setSmooth(0));
        s.tick();
        assertEquals(0, host.lastTipSmooth, "笔尖预览应立即使用新平滑度");
        assertTrue(s.setSmooth(3));
        assertFalse(s.setSmooth(4), "越界应拒绝");
        assertFalse(s.setSmooth(-1), "越界应拒绝");
        assertEquals(3, s.smooth());
    }

    /** 落笔中调整平滑度：先提交本笔，下一笔使用新值 */
    @Test
    void smoothChangeWhileDrawingCommitsStroke() {
        var s = session();
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        s.tick();
        assertTrue(s.setSmooth(2), "落笔中调整应先提交本笔");
        assertEquals(BrushSession.PenState.READY, s.penState());
        assertEquals(1, repo.strokesIn(player.dim).size());
        assertEquals(2, s.smooth());
    }

    /** 活动线头使用会话平滑度，不再固定 1 tick */
    @Test
    void liveSegmentUsesSessionSmoothness() {
        var s = session();
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        s.tick();
        assertEquals(BrushLimits.DEFAULT_SMOOTH, host.lastLiveSmooth, "默认 1 tick");

        assertTrue(s.endPen());
        assertTrue(s.setSmooth(3));
        assertTrue(s.startPen());
        player.eye = new Vec3(0.8, 64, 0);
        s.tick();
        player.eye = new Vec3(1.2, 64, 0);
        s.tick();
        assertEquals(3, host.lastLiveSmooth, "线头必须使用会话平滑度 3");
        assertEquals(3, host.lastTipSmooth, "笔尖与线头使用同一平滑度");
    }

    /** 固定段按平滑度延迟释放：smooth=3 时第 4 个 tick 才交接，smooth=0/1 保持 1 tick */
    @Test
    void fixedSegmentsReleaseFollowsSmoothness() {
        assertEquals(1, releaseDelay(0), "smooth=0 仍至少跨一帧交接");
        assertEquals(1, releaseDelay(1), "默认值与旧行为一致");
        assertEquals(2, releaseDelay(2));
        assertEquals(3, releaseDelay(3));
    }

    /** 采样一 tick 后连续 tick，返回固定段实际交给显示层的延迟 tick 数 */
    private int releaseDelay(int smooth) {
        var s = session();
        assertTrue(s.setSmooth(smooth));
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        s.tick();
        player.eye = new Vec3(0.8, 64, 0);
        int before = host.addedSegments;
        int delay = 0;
        for (int i = 1; i <= 6; i++) {
            s.tick();
            delay = i;
            if (host.addedSegments > before) {
                break;
            }
            player.eye = new Vec3(0.8 + i * 0.05, 64, 0);
        }
        assertTrue(host.addedSegments > before, "固定段必须在有界 tick 内释放");
        return delay;
    }
}
