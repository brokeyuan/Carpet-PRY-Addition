package me.primaryuan.carpet.magicbrush;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.world.phys.Vec3;
import me.primaryuan.carpet.util.TestRegistries;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 状态机测试：OFF/READY/DRAWING 转换、F 切换、断笔、预算（假玩家驱动，无 Unsafe） */
class BrushSessionStateTest {

    private BrushRepository repo;
    private TestHost host;
    private TestPlayer player;

    @TempDir
    Path tempDir;

    @BeforeAll
    static void bootstrap() {
        TestRegistries.bootstrap();
    }

    /** 测试用假玩家（实现窄接口，无 Unsafe） */
    private static class TestPlayer implements BrushPlayerView {
        UUID id = UUID.randomUUID();
        Vec3 eye = new Vec3(0, 64, 0);
        Vec3 view = new Vec3(0, 0, 1);
        boolean alive = true;
        boolean spectator = false;
        boolean passenger = false;
        String dim = "minecraft:overworld";
        List<Component> messages = new ArrayList<>();
        List<Component> actionBar = new ArrayList<>();
        /** 贴面探测脚本：from→to 命中表面；null = 空中 */
        java.util.function.BiPredicate<Vec3, Vec3> wallHit = (from, to) -> false;
        Vec3 wallPoint = new Vec3(0, 64, 2);
        Vec3 wallNormal = new Vec3(0, 0, -1);

        @Override public UUID uuid() { return id; }
        @Override public String name() { return "TestPlayer"; }
        @Override public boolean isAlive() { return alive; }
        @Override public boolean isSpectator() { return spectator; }
        @Override public boolean isPassenger() { return passenger; }
        @Override public String dimension() { return dim; }
        @Override public Vec3 eye() { return eye; }
        @Override public Vec3 view() { return view; }
        net.minecraft.world.item.ItemStack hand = net.minecraft.world.item.ItemStack.EMPTY;
        net.minecraft.world.item.ItemStack offhand = net.minecraft.world.item.ItemStack.EMPTY;
        @Override public net.minecraft.world.item.ItemStack mainHandItem() { return hand; }
        @Override public net.minecraft.world.item.ItemStack offhandItem() { return offhand; }
        @Override public Surface probe(Vec3 from, Vec3 to) {
            return wallHit.test(from, to) ? new Surface(wallPoint, wallNormal) : null;
        }
        @Override public void actionBar(Component msg) { actionBar.add(msg); }
        @Override public void message(Component msg) { messages.add(msg); }
    }

    private static class TestHost implements BrushSession.Host {
        List<String> addedKeys = new ArrayList<>();
        Set<String> displayedKeys = new HashSet<>();
        boolean deferDisplays;
        List<UUID> removedPreviews = new ArrayList<>();
        List<double[]> segmentEndpoints = new ArrayList<>();
        int tipRemovals;
        int tipUpdates;
        final List<UUID> heldTails = new ArrayList<>();
        final List<UUID> removedTails = new ArrayList<>();
        Vec3 lastTailFrom;
        Vec3 lastTailTo;
        int lastTailFirstSeg = -1;
        int lastTailLastSeg = -1;
        int liveClears;
        net.minecraft.world.item.ItemStack lastTipHand = net.minecraft.world.item.ItemStack.EMPTY;
        net.minecraft.world.item.DyeColor lastTipForcedColor;
        float lastTipWidth;
        int lastTipSmooth;
        Vec3 lastTipPos;
        Vec3 liveFrom;
        Vec3 liveTo;
        Vec3 liveNormal;
                @Override
        public BrushSession.SegmentDisplay addSegment(BrushSegmentRef ref) {
            addedKeys.add(ref.key());
            if (!deferDisplays) {
                displayedKeys.add(ref.key());
            }
            Vec3 a = ref.start();
            Vec3 b = ref.end();
            segmentEndpoints.add(new double[]{a.x, a.y, a.z, b.x, b.y, b.z});
            return BrushSession.SegmentDisplay.QUEUED;
        }

        void releaseDisplays() {
            displayedKeys.addAll(addedKeys);
        }

        void displaySegment(UUID strokeId, int segmentIndex) {
            displayedKeys.add(BrushRepository.displayKey(strokeId, segmentIndex));
        }

        @Override
        public boolean isSegmentDisplayed(UUID strokeId, int segmentIndex) {
            return displayedKeys.contains(BrushRepository.displayKey(strokeId, segmentIndex));
        }

        @Override
        public void ensureStroke(BrushStroke stroke, int delayTicks) {
            for (int i = 0; i < stroke.segmentCount(); i++) {
                addSegment(BrushSegmentRef.from(stroke, i));
            }
        }

        @Override
        public void removePreview(UUID strokeId) {
            removedPreviews.add(strokeId);
        }

        @Override
        public void updateLiveSegment(BrushPlayerView player, Vec3 from, Vec3 to,
                                      String material, float width, Vec3 normal, int smooth) {
            liveFrom = from;
            liveTo = to;
            liveNormal = normal;
        }

        @Override
        public void clearLiveSegment(UUID playerId) {
            liveClears++;
        }

        @Override
        public void updateTip(BrushPlayerView player, Vec3 pos,
                              net.minecraft.world.item.ItemStack hand,
                              net.minecraft.world.item.DyeColor forcedColor, float width, int smooth) {
            tipUpdates++;
            lastTipHand = hand;
            lastTipForcedColor = forcedColor;
            lastTipWidth = width;
            lastTipSmooth = smooth;
            lastTipPos = pos;
        }

        @Override
        public void holdTail(BrushPlayerView p, UUID strokeId, Vec3 from, Vec3 to,
                             String m, float w, Vec3 normal, int smooth,
                             int firstSeg, int lastSeg) {
            heldTails.add(strokeId);
            lastTailFrom = from;
            lastTailTo = to;
            lastTailFirstSeg = firstSeg;
            lastTailLastSeg = lastSeg;
        }

        @Override
        public void removeTail(UUID strokeId) {
            removedTails.add(strokeId);
        }

        @Override
        public void removeTip(UUID playerId) {
            tipRemovals++;
        }

        @Override
        public int activeSegments(UUID excludePlayerId, UUID owner, String dimension) {
            return 0;
        }

        @Override
        public int activeSegments(UUID excludePlayerId) {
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
        return new BrushSession(player, player.dim, repo, host);
    }

    /** READY → F 开笔 → DRAWING → F 抬笔 → READY */
    @Test
    void readyDrawingTransition() {
        var s = session();
        assertEquals(BrushSession.PenState.READY, s.penState());
        s.togglePen();
        assertEquals(BrushSession.PenState.DRAWING, s.penState());
        s.togglePen();
        assertEquals(BrushSession.PenState.READY, s.penState());
    }

    /** 同 tick 双 F 顺序产生 down/up */
    @Test
    void doubleFToggle() {
        var s = session();
        s.togglePen();
        assertEquals(BrushSession.PenState.DRAWING, s.penState());
        s.togglePen();
        assertEquals(BrushSession.PenState.READY, s.penState());
        s.togglePen();
        assertEquals(BrushSession.PenState.DRAWING, s.penState());
    }

    /** pen down/up 幂等 */
    @Test
    void penDownUpIdempotent() {
        var s = session();
        assertTrue(s.startPen());
        assertTrue(s.startPen(), "重复 pen down 幂等");
        assertTrue(s.endPen());
        assertTrue(s.endPen(), "重复 pen up 幂等");
    }

    /** DRAWING 时 tick 采样：微小视线变化产生段 */
    @Test
    void drawingSamplesSegments() {
        var s = session();
        s.startPen();
        // 微调视线：采样间距 0.04，depth 2，微调 0.01 弧度 → 位移 ~0.02 → 累积后采样
        for (int i = 0; i < 10; i++) {
            player.view = new Vec3(0.01 * (i + 1), 0, 1).normalize();
            s.tick();
        }
        assertTrue(s.currentPoints().size() >= 2, "采样应产生至少 2 个点，实际 " + s.currentPoints().size());
    }

    /** 静止不动不增长笔迹 */
    @Test
    void stationaryNoGrowth() {
        var s = session();
        s.startPen();
        s.tick();
        int count = s.currentPoints().size();
        s.tick();
        s.tick();
        assertEquals(count, s.currentPoints().size(), "静止时不应新增采样点");
    }

    /** 抬笔时补最终点 */
    @Test
    void endPenAppendsFinalPoint() {
        var s = session();
        s.startPen();
        for (int i = 0; i < 5; i++) {
            player.view = new Vec3(0.01 * (i + 1), 0, 1).normalize();
            s.tick();
        }
        // 移动视角使笔尖偏离最后采样点
        player.view = new Vec3(0.2, 0, 1).normalize();
        s.endPen();
        assertFalse(repo.strokesIn("minecraft:overworld").isEmpty(), "抬笔应提交本笔");
    }

    /** 死亡结束会话 */
    @Test
    void deathEndsSession() {
        var s = session();
        s.startPen();
        player.alive = false;
        assertEquals(BrushSession.TickOutcome.ENDED, s.tick());
    }

    /** 旁观结束会话 */
    @Test
    void spectatorEndsSession() {
        var s = session();
        s.startPen();
        player.spectator = true;
        assertEquals(BrushSession.TickOutcome.ENDED, s.tick());
    }

    /** 骑乘结束会话 */
    @Test
    void passengerEndsSession() {
        var s = session();
        s.startPen();
        player.passenger = true;
        assertEquals(BrushSession.TickOutcome.ENDED, s.tick());
    }

    /** 换维度结束会话 */
    @Test
    void dimensionChangeEndsSession() {
        var s = session();
        s.startPen();
        player.dim = "minecraft:the_nether";
        assertEquals(BrushSession.TickOutcome.ENDED, s.tick());
    }

    /** 异常速度保护：断笔不保存贯穿远处的长线 */
    @Test
    void eyeJumpBreaksWithoutSavingLongLine() {
        var s = session();
        s.startPen();
        player.view = new Vec3(0, 0, 1).normalize();
        s.tick();
        player.eye = new Vec3(10, 64, 10);
        s.tick();
        assertEquals(BrushSession.PenState.READY, s.penState(), "异常速度应触发抬笔");
        var strokes = repo.strokesIn("minecraft:overworld");
        for (var stroke : strokes) {
            for (int i = 1; i < stroke.points().size(); i++) {
                double segLen = stroke.points().get(i).distanceTo(stroke.points().get(i - 1));
                assertTrue(segLen <= BrushLimits.MAX_ROD_LENGTH + 0.01,
                        "段长 " + segLen + " 超过上限");
            }
        }
        assertEquals(BrushSession.TickOutcome.CONTINUE, s.tick());
    }

    /** 修改颜色先提交本笔 */
    @Test
    void setColorCommitsFirst() {
        var s = session();
        s.startPen();
        for (int i = 0; i < 5; i++) {
            player.view = new Vec3(0.01 * (i + 1), 0, 1).normalize();
            s.tick();
        }
        assertEquals(BrushSession.PenState.DRAWING, s.penState());
        s.setColor(net.minecraft.world.item.DyeColor.RED);
        assertEquals(BrushSession.PenState.READY, s.penState(), "修改颜色后应抬笔");
        // 空笔（无足够位移）不保存，但状态已回到 READY
    }

    /** 最新采样段保持由活动前端表现，下一 tick 才交接为固定段 */
    @Test
    void latestFixedSegmentHeldForHandoff() {
        var s = session();
        s.startPen();
        s.tick();
        player.view = new Vec3(0.3, 0, 1).normalize();
        s.tick();
        assertEquals(0, host.addedKeys.size(), "当前目标段不得先于活动前端交给固定队列");
        s.tick();
        int released = host.addedKeys.size();
        assertTrue(released > 0, "上一批目标段应在下一 tick 交接");
        player.view = new Vec3(0.9, 0, 1).normalize();
        s.tick();
        assertEquals(released, host.addedKeys.size(), "最新目标段仍应由活动前端表现");
    }

    /** 笔尖、活动线头与下一 tick 释放的固定段共享同一采样边界 */
    @Test
    void tipLiveAndReleasedFixedShareBoundary() {
        var s = session();
        s.tick();
        Vec3 p0 = host.lastTipPos;
        assertTrue(p0 != null, "READY 应产生笔尖位置");

        s.startPen();
        s.tick();
        player.eye = new Vec3(0.3, 64, 0);
        s.tick();
        Vec3 p1 = new Vec3(0.3, 64, 2);
        assertEquals(p0, host.liveFrom, "落笔后活动段起点应接在刚消失的笔尖位置");
        assertEquals(p1, host.liveTo);

        player.eye = new Vec3(0.6, 64, 0);
        s.tick();
        Vec3 p2 = new Vec3(0.6, 64, 2);
        assertEquals(p1, host.liveFrom, "固定段释放后活动段起点应为固定段终点");
        assertEquals(p2, host.liveTo);
        boolean releasedStart = false;
        boolean releasedEnd = false;
        for (double[] endpoints : host.segmentEndpoints) {
            releasedStart |= endpoints[0] == p0.x;
            releasedEnd |= endpoints[3] == p1.x;
        }
        assertTrue(releasedStart && releasedEnd,
                "上一 tick 的活动段覆盖范围应在下一 tick 由固定段完整接续");

        assertTrue(s.endPen());
        s.tick();
        assertEquals(p2, host.lastTipPos, "抬笔后笔尖应回到活动段最后端点");
    }

    /** 抬笔后保留活动尾段一个交接 tick，固定段同 tick 创建后即回收活动尾段 */
    @Test
    void liveTailHeldForFixedHandoff() {
        var s = session();
        s.startPen();
        s.tick();
        player.view = new Vec3(0.3, 0, 1).normalize();
        s.tick();
        int clearsBefore = host.liveClears;
        assertTrue(s.endPen());
        assertEquals(clearsBefore, host.liveClears, "抬笔后不得立刻断开活动尾段");
        s.tick();
        assertEquals(clearsBefore, host.liveClears, "插值交接 tick 内保留活动尾段");
        s.tick();
        assertEquals(clearsBefore + 1, host.liveClears, "固定段已创建后才回收活动尾段");
    }

    /** P2：活动尾段覆盖多个固定段时，仅最后一段创建不得提前回收尾段 */
    @Test
    void liveTailWaitsForWholeDelayedRange() {
        host.deferDisplays = true;
        var s = session();
        s.startPen();
        s.tick();
        player.view = new Vec3(0.3, 0, 1).normalize();
        s.tick();
        int clearsBefore = host.liveClears;
        assertTrue(s.endPen());

        var strokes = repo.strokesIn(player.dim);
        assertEquals(1, strokes.size());
        var stroke = strokes.get(0);
        host.displaySegment(stroke.id(), stroke.segmentCount() - 1);

        for (int i = 0; i < 4; i++) {
            s.tick();
        }
        assertEquals(clearsBefore, host.liveClears,
                "仅最后一段创建、其余尾段仍在排队时不得回收活动尾段");

        host.releaseDisplays();
        s.tick();
        assertTrue(host.liveClears > clearsBefore, "尾段范围全部创建后才交接");
    }

    /** P2：固定段被队列/预算延迟时，活动尾段不得提前删除；超时后仍有界清理 */
    @Test
    void liveTailWaitsForDelayedFixedSegment() {
        host.deferDisplays = true;
        var s = session();
        s.startPen();
        s.tick();
        player.view = new Vec3(0.3, 0, 1).normalize();
        s.tick();
        int clearsBefore = host.liveClears;
        assertTrue(s.endPen());

        for (int i = 0; i < 4; i++) {
            s.tick();
        }
        assertEquals(clearsBefore, host.liveClears,
                "固定段尚未实际创建，活动尾段必须保留");

        host.releaseDisplays();
        s.tick();
        assertTrue(host.liveClears > clearsBefore, "固定段创建后应回收活动尾段");

        // 另一笔：固定段一直不创建时，等待必须有界
        player.view = new Vec3(0.6, 0, 1).normalize();
        assertTrue(s.startPen());
        s.tick();
        player.view = new Vec3(0.9, 0, 1).normalize();
        s.tick();
        assertTrue(s.endPen());
        for (int i = 0; i <= BrushLimits.HANDOFF_MAX_WAIT_TICKS + 2; i++) {
            s.tick();
        }
        assertTrue(host.liveClears > clearsBefore + 1,
                "等待超时后必须清理活动尾段，不能无限保留");
    }

    @Test
    void savingAStrokeConfirmsInTheActionBarOnly() {
        var s = session();
        s.startPen();
        s.tick();
        player.view = new Vec3(0.3, 0, 1).normalize();
        s.tick();
        assertTrue(s.endPen());

        assertEquals(1, player.actionBar.size());
        assertTrue(player.messages.isEmpty());
        assertEquals(1, repo.strokesIn("minecraft:overworld").size());
    }

    /** 空笔不保存（起点=终点） */
    @Test
    void emptyStrokeNotSaved() {
        var s = session();
        s.startPen();
        // 不动鼠标，直接抬笔 → 单点 → 不保存
        s.endPen();
        assertTrue(repo.strokesIn("minecraft:overworld").isEmpty(), "空笔不保存");
    }

    /** 不同玩家行为互不影响 */
    @Test
    void playersDontInterfere() {
        var s1 = session();
        s1.startPen();
        s1.setColor(net.minecraft.world.item.DyeColor.RED);

        // 另一个玩家的会话
        TestPlayer player2 = new TestPlayer();
        player2.id = UUID.randomUUID();
        var s2 = new BrushSession(player2, player2.dim, repo, host);
        s2.startPen();
        s2.setColor(net.minecraft.world.item.DyeColor.BLUE);

        assertEquals("ink:red", s1.strokeMaterial(), "s1 材质不受 s2 影响");
        assertEquals("ink:blue", s2.strokeMaterial(), "s2 材质不受 s1 影响");
    }

    /** color auto 恢复跟随手持，固定色时不被手持覆盖 */
    @Test
    void colorAutoRestoresHeldItemFollow() {
        var s = session();
        s.setColor(net.minecraft.world.item.DyeColor.RED);
        assertEquals("ink:red", s.strokeMaterial());
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS);
        s.setColor(null);
        assertEquals("block:minecraft:oak_planks", s.strokeMaterial());
    }

    /** 空手且未固定颜色时材质为白色染料 */
    @Test
    void emptyHandDefaultsToWhite() {
        var s = session();
        s.startPen();
        assertEquals("ink:white", s.strokeMaterial());
    }

    /** 落笔中换手持物：提交本笔并立即以新材质续笔；固定颜色时不拆 */
    @Test
    void materialChangeSplitsStroke() {
        var s = session();
        s.setTool(BrushSession.Tool.AUTO);
        s.startPen();
        assertEquals("dye:white", s.strokeMaterial());
        player.view = new Vec3(0.3, 0, 1).normalize();
        s.tick();
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS);
        player.view = new Vec3(0.6, 0, 1).normalize();
        s.tick();
        assertEquals(BrushSession.PenState.DRAWING, s.penState(), "换物后应以新材质继续落笔");
        assertEquals("block:minecraft:oak_planks", s.strokeMaterial());
        assertFalse(repo.strokesIn("minecraft:overworld").isEmpty(), "换物前本笔应已提交");
        // 固定颜色时不拆段
        s.setColor(net.minecraft.world.item.DyeColor.RED);
        s.startPen();
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK);
        player.view = new Vec3(0.9, 0, 1).normalize();
        s.tick();
        assertEquals(BrushSession.PenState.DRAWING, s.penState(), "固定颜色时换物不拆段");
        assertEquals("ink:red", s.strokeMaterial());
    }

    /** 副手非空时优先作为材质与 READY 笔尖来源 */
    @Test
    void offhandHasPriorityForMaterialAndPreview() {
        var s = session();
        s.setTool(BrushSession.Tool.AUTO);
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK);
        net.minecraft.world.item.ItemStack offhand =
                new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS);
        player.offhand = offhand;

        assertEquals("block:minecraft:oak_planks", s.statusMaterial());
        s.tick();
        assertEquals(1, host.tipUpdates);
        assertSame(offhand, host.lastTipHand);
        assertNull(host.lastTipForcedColor);

        assertTrue(s.startPen());
        assertEquals("block:minecraft:oak_planks", s.strokeMaterial());
    }

    /** 副手支持染料、方块、其他物品三类现有材质 */
    @Test
    void offhandSupportsDyeBlockAndItemMaterials() {
        var s = session();
        s.setTool(BrushSession.Tool.AUTO);
        player.offhand = new net.minecraft.world.item.ItemStack(
                net.minecraft.world.item.Items.DYE.red());
        assertTrue(s.startPen());
        assertEquals("dye:red", s.strokeMaterial());
        s.endPen();

        player.offhand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS);
        assertTrue(s.startPen());
        assertEquals("block:minecraft:oak_planks", s.strokeMaterial());
        s.endPen();

        player.offhand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK);
        assertTrue(s.startPen());
        assertEquals("item:minecraft:stick", s.strokeMaterial());
    }

    /** 双手均空为白色；清空副手回退主手 */
    @Test
    void emptyHandsPaintWhiteAndClearingOffhandFallsBackToMain() {
        var s = session();
        s.setTool(BrushSession.Tool.AUTO);
        assertEquals("dye:white", s.statusMaterial());

        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK);
        player.offhand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS);
        assertEquals("block:minecraft:oak_planks", s.statusMaterial());

        player.offhand = net.minecraft.world.item.ItemStack.EMPTY;
        assertEquals("item:minecraft:stick", s.statusMaterial());

        player.hand = net.minecraft.world.item.ItemStack.EMPTY;
        assertEquals("dye:white", s.statusMaterial());
    }

    /** 固定颜色始终优先，换任一手物品都不变色不拆笔 */
    @Test
    void fixedColorIgnoresBothHandsAndNeverSplits() {
        var s = session();
        s.setColor(net.minecraft.world.item.DyeColor.RED);
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS);
        player.offhand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK);

        assertTrue(s.startPen());
        assertEquals("ink:red", s.strokeMaterial());
        s.tick();
        player.eye = new Vec3(0.3, 64, 0);
        player.offhand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS);
        s.tick();

        assertEquals(BrushSession.PenState.DRAWING, s.penState());
        assertEquals("ink:red", s.strokeMaterial());
        assertTrue(repo.strokesIn(player.dim).isEmpty(), "固定颜色时换物不应拆笔");
        assertTrue(s.endPen());
        assertEquals(1, repo.strokesIn(player.dim).size());
    }

    /** 有效材质不变时不拆笔：换手、数量或同材质的主手变化都不影响本笔 */
    @Test
    void sameResolvedMaterialDoesNotSplitStroke() {
        var s = session();
        s.setTool(BrushSession.Tool.AUTO);
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS);
        assertTrue(s.startPen());
        s.tick();
        player.eye = new Vec3(0.3, 64, 0);
        s.tick();
        UUID strokeId = s.currentStrokeId();

        // 副手加入同材质，有效材质仍为 oak_planks
        player.offhand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS);
        player.eye = new Vec3(0.6, 64, 0);
        s.tick();
        assertEquals(strokeId, s.currentStrokeId(), "同材质不应拆笔");
        assertTrue(repo.strokesIn(player.dim).isEmpty());

        // 副手优先时单独更换主手，不影响有效材质
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK);
        player.eye = new Vec3(0.9, 64, 0);
        s.tick();
        assertEquals(strokeId, s.currentStrokeId(), "副手材质未变，不应拆笔");
        assertTrue(repo.strokesIn(player.dim).isEmpty());

        // 清空副手后主手材质不同，才应拆笔
        player.offhand = net.minecraft.world.item.ItemStack.EMPTY;
        player.eye = new Vec3(1.2, 64, 0);
        s.tick();
        assertNotEquals(strokeId, s.currentStrokeId(), "有效材质变化应拆笔");
        assertEquals("item:minecraft:stick", s.strokeMaterial());
        assertFalse(repo.strokesIn(player.dim).isEmpty());
    }

    /** 自动换材续笔：旧笔终点与新笔起点重合，后续采样覆盖边界到 C */
    @Test
    void autoMaterialChangeKeepsBoundaryPointConnected() {
        var s = session();
        s.setTool(BrushSession.Tool.AUTO);
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK);
        assertTrue(s.startPen());
        s.tick();

        Vec3 boundary = new Vec3(0.5, 64, 2);
        player.eye = new Vec3(0.5, 64, 0);
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS);
        s.tick();

        assertEquals(BrushSession.PenState.DRAWING, s.penState(), "换材后应继续落笔");
        assertEquals("block:minecraft:oak_planks", s.strokeMaterial());
        var committed = repo.strokesIn(player.dim);
        assertEquals(1, committed.size());
        assertEquals(boundary, committed.get(0).lastPoint(), "旧笔应止于换材边界点");

        player.eye = new Vec3(1.0, 64, 0);
        s.tick();
        assertTrue(s.endPen());
        var strokes = repo.strokesIn(player.dim);
        assertEquals(2, strokes.size());
        BrushStroke oldStroke = strokes.get(0);
        BrushStroke newStroke = strokes.get(1);
        assertEquals(boundary, oldStroke.lastPoint());
        assertEquals(boundary, newStroke.firstPoint(), "新笔必须从换材边界点开始");
        assertEquals(new Vec3(1.0, 64, 2), newStroke.lastPoint());
        assertTrue(newStroke.points().size() > 2, "新笔应覆盖 B→C");
    }

    /** 自动换材保存失败：保持抬笔，不开启新笔 */
    @Test
    void autoMaterialChangeSaveFailureLeavesPenUp() {
        BrushStore failingStore = new BrushStore(tempDir.resolve("auto-fail.json"), new FailIO());
        BrushRepository failingRepo = new BrushRepository(failingStore);
        failingRepo.load();
        var s = new BrushSession(player, player.dim, failingRepo, host);
        s.setTool(BrushSession.Tool.AUTO);
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK);
        assertTrue(s.startPen());
        s.tick();

        player.eye = new Vec3(0.5, 64, 0);
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS);
        s.tick();

        assertEquals(BrushSession.PenState.READY, s.penState(), "保存失败后应保持抬笔");
        assertEquals(0, s.currentPoints().size());
        assertTrue(failingRepo.strokesIn(player.dim).isEmpty());
        assertFalse(player.messages.isEmpty(), "应提示保存失败");
    }

    /** 状态材质：绘制中显示本笔捕获，抬笔时显示当前取材 */
    @Test
    void statusMaterialShowsReadySelectionAndDrawingCapture() {
        var s = session();
        s.setTool(BrushSession.Tool.AUTO);
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK);
        assertEquals("item:minecraft:stick", s.statusMaterial());

        assertTrue(s.startPen());
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS);
        assertEquals("item:minecraft:stick", s.statusMaterial(), "绘制中不得显示未捕获的新材质");

        s.endPen();
        assertEquals("block:minecraft:oak_planks", s.statusMaterial(), "抬笔后应显示当前取材");

        player.offhand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DYE.red());
        assertEquals("dye:red", s.statusMaterial());

        s.setColor(net.minecraft.world.item.DyeColor.WHITE);
        assertEquals("ink:white", s.statusMaterial());
        player.offhand = net.minecraft.world.item.ItemStack.EMPTY;
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK);
        assertEquals("ink:white", s.statusMaterial(), "固定颜色不受双手影响");

        s.setColor(null);
        assertEquals("item:minecraft:stick", s.statusMaterial());
    }

    /** READY 预览收到当前笔触宽度，粗细变化不依赖重建 */
    @Test
    void readyTipReceivesStrokeWidth() {
        var s = session();
        s.setTool(BrushSession.Tool.AUTO);
        s.setWidth(0.5f);
        s.tick();
        assertEquals(0.5f, host.lastTipWidth);
        s.setWidth(0.03f);
        s.tick();
        assertEquals(0.03f, host.lastTipWidth);
    }

    /** READY 预览随副手放入、替换、清空和双手空更新 */
    @Test
    void readyPreviewFollowsOffhandChanges() {
        var s = session();
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK);
        net.minecraft.world.item.ItemStack first =
                new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DYE.red());
        player.offhand = first;
        s.tick();
        assertSame(first, host.lastTipHand);

        net.minecraft.world.item.ItemStack replacement =
                new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS);
        player.offhand = replacement;
        s.tick();
        assertSame(replacement, host.lastTipHand);

        player.offhand = net.minecraft.world.item.ItemStack.EMPTY;
        s.tick();
        assertSame(player.hand, host.lastTipHand);

        player.hand = net.minecraft.world.item.ItemStack.EMPTY;
        s.tick();
        assertTrue(host.lastTipHand.isEmpty());
    }


    /** 落笔不删除笔尖；绘制中笔尖随前端更新，会话结束才回收 */
    @Test
    void penStateKeepsTipAtDrawingFront() {
        var s = session();
        s.tick();
        Vec3 p0 = host.lastTipPos;
        s.startPen();
        assertEquals(0, host.tipRemovals, "落笔不得删除笔尖");

        s.tick();
        assertEquals(0, host.tipRemovals);
        assertEquals(p0, host.lastTipPos, "绘制首 tick 笔尖应停在起笔点");

        player.view = new Vec3(0.3, 0, 1).normalize();
        s.tick();
        Vec3 p1 = BrushGeometry.cursor(player.eye(), player.view(), 2.0);
        assertEquals(p1, host.lastTipPos, "绘制中笔尖应跟随当前前端");

        assertTrue(s.endPen());
        s.tick();
        assertEquals(0, host.tipRemovals, "抬笔不得回收笔尖");
        s.end(true);
        assertEquals(1, host.tipRemovals, "结束会话才回收笔尖");
    }

    /** R08：只读存档在落笔前拒绝，不允许先画后失败 */
    @Test
    void readOnlyRejectsPenDown() throws Exception {
        Path file = tempDir.resolve("readonly.json");
        Files.writeString(file, "{{{invalid json");
        BrushStore broken = new BrushStore(file, BrushStore.realIO(file));
        BrushRepository brokenRepo = new BrushRepository(broken);
        brokenRepo.load();
        TestHost brokenHost = new TestHost();
        var s = new BrushSession(player, player.dim, brokenRepo, brokenHost);
        assertFalse(s.startPen());
        assertEquals(BrushSession.PenState.READY, s.penState());
        assertFalse(player.messages.isEmpty(), "应给出只读提示");
        assertInstanceOf(PlainTextContents.class, player.messages.getFirst().getContents(),
                "客户端应收到由服务端解析的普通文本");
    }

    /** R03：保存失败时 Session→Repository→Renderer 的待创建预览全部回收且不抛异常 */
    @Test
    void saveFailureCleansQueuedPreview() {
        BrushStore failingStore = new BrushStore(tempDir.resolve("fail.json"), new FailIO());
        BrushRepository failingRepo = new BrushRepository(failingStore);
        failingRepo.load();
        BrushRenderer renderer = new BrushRenderer(failingRepo);
        BrushSession.Host rendererHost = new BrushSession.Host() {
            @Override
            public BrushSession.SegmentDisplay addSegment(BrushSegmentRef ref) {
                return renderer.addSegment(null, ref);
            }

            @Override public void ensureStroke(BrushStroke stroke, int delayTicks) { renderer.ensureStroke(null, stroke, delayTicks); }
            @Override public void removePreview(UUID strokeId) { renderer.removeStrokeDisplays(strokeId); }
            @Override public void updateLiveSegment(BrushPlayerView p, Vec3 from, Vec3 to, String m, float w, Vec3 n, int s) {}
            @Override public void clearLiveSegment(UUID playerId) {}
            @Override public void updateTip(BrushPlayerView p, Vec3 pos,
                                            net.minecraft.world.item.ItemStack hand,
                                            net.minecraft.world.item.DyeColor color, float width, int smooth) {}
            @Override public void holdTail(BrushPlayerView p, UUID strokeId, Vec3 from, Vec3 to,
                                           String m, float w, Vec3 normal, int smooth,
                                           int firstSeg, int lastSeg) {}

            @Override public void removeTail(UUID strokeId) {}

            @Override public void removeTip(UUID playerId) {}
            @Override public boolean isSegmentDisplayed(UUID strokeId, int segmentIndex) {
                return renderer.isSegmentCommitted(strokeId, segmentIndex);
            }
            @Override public int activeSegments(UUID exclude, UUID owner, String dim) { return 0; }
            @Override public int activeSegments(UUID exclude) { return 0; }
        };
        var s = new BrushSession(player, player.dim, failingRepo, rendererHost);
        assertTrue(s.startPen());
        s.tick();
        player.view = new Vec3(0.3, 0, 1).normalize();
        s.tick();
        s.tick(); // 最新段保留给活动前端，下一 tick 才进入渲染队列
        assertTrue(renderer.pendingCount() > 0, "预览段应已登记待创建");
        assertFalse(s.endPen(), "写盘失败应返回失败");
        assertEquals(0, renderer.pendingCount(), "失败后待创建预览必须全部回收");
        assertTrue(failingRepo.strokesIn(player.dim).isEmpty());
    }

    /** F01：活动笔预览被驱逐后，提交成功必须完整重新登记本笔段 */
    @Test
    void commitReregistersEvictedActiveSegments() {
        BrushRenderer renderer = new BrushRenderer(repo);
        BrushSession.Host rendererHost = new BrushSession.Host() {
            @Override public BrushSession.SegmentDisplay addSegment(BrushSegmentRef ref) {
                return renderer.addSegment(null, ref);
            }
            @Override public void ensureStroke(BrushStroke stroke, int delayTicks) { renderer.ensureStroke(null, stroke, delayTicks); }
            @Override public void removePreview(UUID strokeId) { renderer.removeStrokeDisplays(strokeId); }
            @Override public void updateLiveSegment(BrushPlayerView p, Vec3 from, Vec3 to, String m, float w, Vec3 n, int s) {}
            @Override public void clearLiveSegment(UUID playerId) {}
            @Override public void updateTip(BrushPlayerView p, Vec3 pos,
                                            net.minecraft.world.item.ItemStack hand,
                                            net.minecraft.world.item.DyeColor color, float width, int smooth) {}
            @Override public void holdTail(BrushPlayerView p, UUID strokeId, Vec3 from, Vec3 to,
                                           String m, float w, Vec3 normal, int smooth,
                                           int firstSeg, int lastSeg) {}

            @Override public void removeTail(UUID strokeId) {}

            @Override public void removeTip(UUID playerId) {}
            @Override public boolean isSegmentDisplayed(UUID strokeId, int segmentIndex) {
                return renderer.isSegmentCommitted(strokeId, segmentIndex);
            }
            @Override public int activeSegments(UUID exclude, UUID owner, String dim) { return 0; }
            @Override public int activeSegments(UUID exclude) { return 0; }
        };
        var s = new BrushSession(player, player.dim, repo, rendererHost);
        assertTrue(s.startPen());
        s.tick();
        player.view = new Vec3(0.3, 0, 1).normalize();
        s.tick();
        s.tick(); // 交接后才能在 Renderer pending 中看到已采样段
        UUID strokeId = s.currentStrokeId();
        assertTrue(renderer.pendingSegmentsFor(strokeId) > 0);
        renderer.removeStrokeDisplays(strokeId);
        assertEquals(0, renderer.pendingSegmentsFor(strokeId));

        assertTrue(s.endPen());
        // 固定跨度按平滑度延迟一 tick 登记；附近观察者保证待创建项不被距离清理。
        // 登记当 tick 不扣数，因此 smooth=1 在第二个维护 tick 才入队。
        renderer.maintain(List.of(new BrushObserver(player.uuid(), player.dim,
                new Vec3(0, 64, 0))));
        renderer.maintain(List.of(new BrushObserver(player.uuid(), player.dim,
                new Vec3(0, 64, 0))));
        var strokes = repo.strokesIn(player.dim);
        assertEquals(1, strokes.size());
        assertEquals(strokes.get(0).segmentCount(), renderer.pendingSegmentsFor(strokeId),
                "提交后应通过最终笔画补齐全部段");
    }

    /** R02：1024 段上限处补终点不得写出 1025 段 */
    @Test
    void finalPointNeverExceedsSegmentCap() {
        var s = session();
        s.startPen();
        // 首 tick 只落起点，之后每 tick 位移 0.15：floor(0.15/0.1)=1
        for (int i = 1; i <= 1024; i++) {
            player.eye = new Vec3(i * 0.15, 64, 0);
            s.tick();
        }
        player.view = new Vec3(0.2, 0, 1).normalize();
        assertTrue(s.endPen());
        var strokes = repo.strokesIn(player.dim);
        assertEquals(1, strokes.size());
        assertEquals(BrushLimits.MAX_STROKE_SEGMENTS, strokes.get(0).segmentCount());
        assertEquals(BrushLimits.MAX_STROKE_SEGMENTS + 1, strokes.get(0).points().size());
    }

    /** P2：小幅移动后抬笔立即重落笔，补点产生的新段也必须纳入交接范围 */
    @Test
    void penUpAfterSmallNudgeWaitsForAppendedSegment() {
        host.deferDisplays = true;
        var s = session();
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        s.tick(); // A→B 已采样
        UUID id = s.currentStrokeId();

        // 0.05 格低于采样间距：活动线头更新为 B→C，但不产生固定段
        player.eye = new Vec3(0.45, 64, 0);
        s.tick();
        assertEquals(5, s.currentPoints().size(), "低于采样间距不新增固定段");

        assertTrue(s.endPen()); // 补点把 C 写入存档
        assertTrue(s.startPen());
        assertTrue(host.heldTails.contains(id));
        int lastSeg = host.lastTailLastSeg;
        assertEquals(4, lastSeg, "尾段必须包含补点产生的末段");

        for (int seg = 0; seg < lastSeg; seg++) {
            host.displaySegment(id, seg);
        }
        s.tick();
        assertEquals(0, host.removedTails.size(),
                "A→B 已创建、B→C 未创建时尾段不得提前回收");

        host.displaySegment(id, lastSeg);
        s.tick();
        assertTrue(host.removedTails.contains(id), "含补点末段的整段创建后才回收");
    }

    /** P1：尾段必须覆盖活动线头的整段范围，而不是最后两个采样点 */
    @Test
    void tailCoversWholeLiveRange() {
        host.deferDisplays = true;
        player.wallHit = (from, to) -> true;
        var s = session();
        s.setTool(BrushSession.Tool.AUTO);
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        player.wallPoint = new Vec3(0.4, 64, 2);
        s.tick();
        UUID oldId = s.currentStrokeId();

        player.wallHit = (from, to) -> false;
        player.eye = new Vec3(0.8, 64, 0);
        s.tick();

        assertTrue(host.heldTails.contains(oldId));
        assertEquals(0, host.lastTailFirstSeg, "尾段应从活动线头起点段开始");
        assertTrue(host.lastTailLastSeg >= 3,
                "0.4 格移动产生多段，尾段应覆盖整段，实际末段 " + host.lastTailLastSeg);
        assertEquals(new Vec3(0, 64, 2 - (s.width() / 2 + BrushLimits.SURFACE_EPSILON)),
                host.lastTailFrom, "尾段起点应是活动线头起点");
        assertEquals(new Vec3(0.4, 64, 2 - (s.width() / 2 + BrushLimits.SURFACE_EPSILON)),
                host.lastTailTo, "尾段终点应是活动线头终点");
    }

    /** P1：只创建尾段末段时不得回收，整段创建后才回收 */
    @Test
    void tailWaitsForWholeRange() {
        host.deferDisplays = true;
        player.wallHit = (from, to) -> true;
        var s = session();
        s.setTool(BrushSession.Tool.AUTO);
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        player.wallPoint = new Vec3(0.4, 64, 2);
        s.tick();
        UUID oldId = s.currentStrokeId();
        player.wallHit = (from, to) -> false;
        player.eye = new Vec3(0.8, 64, 0);
        s.tick();
        int lastSeg = host.lastTailLastSeg;

        host.displaySegment(oldId, lastSeg);
        s.tick();
        assertEquals(0, host.removedTails.size(),
                "仅末段创建时，前面几段仍由尾段覆盖，不得回收");

        for (int seg = host.lastTailFirstSeg; seg <= lastSeg; seg++) {
            host.displaySegment(oldId, seg);
        }
        s.tick();
        assertTrue(host.removedTails.contains(oldId), "整段创建后才回收尾段");
    }

    /** P1：撤销后立即重落笔，不得为已撤销笔画重新生成尾段 */
    @Test
    void undoThenImmediatePenDownDoesNotRecreateTail() {
        host.deferDisplays = true;
        var s = session();
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        s.tick();
        UUID oldId = s.currentStrokeId();
        assertTrue(s.endPen());
        int clearsBefore = host.liveClears;

        s.cancelStrokeHandoff(java.util.Set.of(oldId));
        assertEquals(clearsBefore + 1, host.liveClears, "交接中的活动线头应立即结束");

        assertTrue(s.startPen());
        assertFalse(host.heldTails.contains(oldId), "不得为已撤销笔画生成临时尾段");
    }

    /** P1：抬笔等待交接时清画，活动线头立即消失而不是等到超时 */
    @Test
    void clearWhileReadyEndsHandoffLive() {
        host.deferDisplays = true;
        var s = session();
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        s.tick();
        assertTrue(s.endPen());
        int clearsBefore = host.liveClears;

        s.discardActiveStroke();
        assertEquals(clearsBefore + 1, host.liveClears,
                "抬笔等待交接时清画也必须立即结束活动线头");
        int tailsBefore = host.heldTails.size();
        s.tick();
        assertEquals(tailsBefore, host.heldTails.size(), "清画后空闲 tick 不得重新生成尾段");
    }

    /** P1：跨面分笔时旧线头转成交接尾段，固定段未创建前不得断开覆盖 */
    @Test
    void splitKeepsOldTailUntilFixedSegmentsExist() {
        host.deferDisplays = true;
        player.wallHit = (from, to) -> true;
        var s = session();
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        player.wallPoint = new Vec3(0.4, 64, 2);
        s.tick();
        UUID oldId = s.currentStrokeId();

        player.wallHit = (from, to) -> false;
        player.eye = new Vec3(0.8, 64, 0);
        s.tick();
        assertEquals(BrushSession.PenState.DRAWING, s.penState());
        assertTrue(host.heldTails.contains(oldId), "旧笔应转成独立交接尾段");
        assertEquals(0, host.removedTails.size(), "固定段未创建前尾段不得回收");

        s.tick();
        assertEquals(0, host.removedTails.size(), "等待期间继续保留尾段");
        host.releaseDisplays();
        s.tick();
        assertTrue(host.removedTails.contains(oldId), "覆盖段实际创建后才回收尾段");
    }

    /** P1：自动换材同样保留旧尾段，新笔继续采样 */
    @Test
    void materialChangeKeepsOldTail() {
        host.deferDisplays = true;
        var s = session();
        s.setTool(BrushSession.Tool.AUTO);
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK);
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        s.tick();
        UUID oldId = s.currentStrokeId();

        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS);
        player.eye = new Vec3(0.8, 64, 0);
        s.tick();
        assertEquals(BrushSession.PenState.DRAWING, s.penState(), "换材后继续落笔");
        assertTrue(host.heldTails.contains(oldId), "换材旧笔应保留交接尾段");
        assertEquals(0, host.removedTails.size(), "固定段未创建前不得回收");
    }

    /** P1：抬笔后立即重落笔，同样保留旧尾段而不是直接清掉线头 */
    @Test
    void penUpThenImmediatePenDownKeepsTail() {
        host.deferDisplays = true;
        var s = session();
        s.setTool(BrushSession.Tool.AUTO);
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        player.eye = new Vec3(0.4, 64, 0);
        s.tick();
        UUID firstId = s.currentStrokeId();
        assertTrue(s.endPen());
        assertTrue(s.startPen());
        assertTrue(host.heldTails.contains(firstId), "重新落笔时旧笔应有交接尾段");
        assertEquals(0, host.removedTails.size());
    }

    /** P1：尾段数量有上限，连续切换时最旧的先回收 */
    @Test
    void tailCountIsBoundedAcrossRapidSwitches() {
        host.deferDisplays = true;
        var s = session();
        assertTrue(s.startPen());
        player.eye = new Vec3(0, 64, 0);
        s.tick();
        int step = 1;
        for (int i = 0; i < 5; i++) {
            player.hand = new net.minecraft.world.item.ItemStack(
                    i % 2 == 0 ? net.minecraft.world.item.Items.STICK
                            : net.minecraft.world.item.Items.OAK_PLANKS);
            player.eye = new Vec3(step++ * 0.3, 64, 0);
            s.tick();
        }
        int active = host.heldTails.size() - host.removedTails.size();
        assertTrue(active <= 2, "活动尾段数量必须有界，实际 " + active);
    }

    @Test
    void failedDraftCanBeRetriedExactlyOnceAndReloaded() {
        Path file = tempDir.resolve("retry.json");
        var io = new FailIO() {
            boolean full = true;
            @Override public void write(Path target, byte[] data) throws IOException {
                if (full) {
                    full = false;
                    throw new IOException("disk full");
                }
                java.nio.file.Files.write(target, data);
            }
            @Override public void atomicMove(Path from, Path to) throws IOException {
                java.nio.file.Files.move(from, to);
            }
        };
        var repository = new BrushRepository(new BrushStore(file, io));
        var session = new BrushSession(player, player.dim, repository, host);
        assertTrue(session.startPen());
        session.tick();
        player.view = new Vec3(0.3, 0, 1).normalize();
        session.tick();
        assertFalse(session.endPen());
        assertTrue(session.hasDraft());
        assertFalse(session.startPen());
        assertEquals(0, repository.totalSegments());
        assertTrue(session.resolveDraft(true));
        assertFalse(session.resolveDraft(true));
        var reloaded = new BrushRepository(new BrushStore(file, BrushStore.realIO(file)));
        reloaded.load();
        assertEquals(1, reloaded.strokesIn(player.dim).size());
        assertEquals(repository.totalSegments(), reloaded.savedSegments(player.id, player.dim));
        assertEquals(repository.strokesIn(player.dim).get(0).id(), reloaded.strokesIn(player.dim).get(0).id());
    }

    @Test
    void pickUsesCrosshairForJoiningAndOwnershipForErasing() {
        var near = new BrushStroke(UUID.randomUUID(), player.id, player.dim, 1, "ink:red", 0.08f,
                List.of(new Vec3(0.06, 64, 3), new Vec3(1, 64, 3)));
        var far = new BrushStroke(UUID.randomUUID(), UUID.randomUUID(), player.dim, 1, "ink:red", 0.08f,
                List.of(new Vec3(0, 64, 7), new Vec3(1, 64, 7)));
        assertTrue(repo.commit(near).ok());
        assertTrue(repo.commit(far).ok());
        assertSame(far, BrushTarget.pick(repo, player, true).stroke());
        assertSame(near, BrushTarget.pick(repo, player, false).stroke());
        player.wallPoint = new Vec3(0, 64, 4);
        player.wallHit = (eye, end) -> end.z > 4;
        assertSame(near, BrushTarget.pick(repo, player, true).stroke());
    }

    @Test
    void nearlyCoincidentEndpointsPreferTheVisibleFrontEndpoint() {
        Vec3 front = new Vec3(0, 101.62, 6);
        Vec3 back = front.add(-3, 0, 0);
        var stroke = new BrushStroke(UUID.randomUUID(), player.id, player.dim, 1, "ink:lime", 0.15f,
                List.of(back, front));
        assertTrue(repo.commit(stroke).ok());
        player.eye = new Vec3(8, 101.62000000476837, 6);
        player.view = new Vec3(-1, 0, 0);
        assertEquals(front, BrushTarget.pick(repo, player, true).point());
    }

    private static class FailIO implements BrushStore.IO {
        @Override public boolean exists() { return false; }
        @Override public long size() { return 0; }
        @Override public byte[] read() { return new byte[0]; }
        @Override public void write(Path target, byte[] data) throws IOException {
            throw new IOException("disk full");
        }
        @Override public void atomicMove(Path from, Path to) throws IOException {}
    }

    /** 多段快照越界回归：单 tick 移动多步时，渲染器读取端点不越界 */
    @Test
    void multiSegmentNoOutOfBounds() {
        var s = session();
        s.startPen();
        player.view = new Vec3(0.3, 0, 1).normalize();
        s.tick();
        player.view = new Vec3(0.6, 0, 1).normalize();
        s.tick();
        s.tick(); // 当前段先由活动前端表现，下一 tick 才登记固定显示
        assertTrue(s.currentPoints().size() >= 2, "应产生多个采样点");
        assertFalse(host.segmentEndpoints.isEmpty(), "应创建至少一段显示");
        for (double[] ep : host.segmentEndpoints) {
            for (double v : ep) {
                assertTrue(Double.isFinite(v), "端点坐标必须是有限数");
            }
        }
    }
    @Test
    void sideViewSnapsBeyondConfiguredDepthAndNextPointStaysNearJoin() {
        var s = session();
        Vec3 joint = new Vec3(0,64,6);
        var stroke = new BrushStroke(UUID.randomUUID(), player.id, player.dim, 1,
                "dye:red", 0.08f, List.of(joint.add(0,0,-1), joint));
        assertTrue(repo.commit(stroke).ok());
        player.eye = joint.add(-8,0,0);
        player.view = new Vec3(1,0,0);
        assertTrue(s.setDepth(2));
        s.tick();
        assertEquals(joint, host.lastTipPos);
        assertTrue(s.startPen());
        assertEquals(joint, s.currentPoints().get(0));
        assertEquals(8, s.depth(), 1e-6);
        player.view = new Vec3(1,0.02,0).normalize();
        s.tick();
        assertTrue(s.currentPoints().size() >= 2);
        assertTrue(s.currentPoints().get(1).distanceTo(joint) < 0.2);
    }

    @Test
    void erasingRechecksOwnerAndRestoresOriginalDataOnlyOnce() {
        var stroke = new BrushStroke(UUID.randomUUID(), player.id, player.dim, 1,
                "item:minecraft:stick", 0.08f, List.of(new Vec3(3,64,6), new Vec3(5,64,6)));
        assertTrue(repo.commit(stroke).ok());
        UUID admin = UUID.randomUUID();
        assertFalse(repo.erase(admin, player.dim, stroke.id(), false).ok());
        assertTrue(repo.erase(admin, player.dim, stroke.id(), true).ok());
        assertFalse(repo.restoreErased(admin, player.dim, false, stroke.id()).ok());
        assertFalse(repo.restoreErased(admin, player.dim, true, UUID.randomUUID()).ok());
        assertTrue(repo.restoreErased(admin, player.dim, true, stroke.id()).ok());
        assertSame(stroke, repo.strokesIn(player.dim).get(0));
        assertFalse(repo.restoreErased(admin, player.dim, true, stroke.id()).ok());
    }

    @Test
    void inkKeepsLastDyeWhenHoldingATool() {
        var s = session();
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DYE.red());
        assertEquals("ink:red", s.statusMaterial());
        player.hand = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK);
        assertEquals("ink:red", s.statusMaterial());
        s.setTool(BrushSession.Tool.ITEM);
        assertEquals("item:minecraft:stick", s.statusMaterial());
    }

    @Test
    void distantGalleryIsAbsentFromCachedLocalCandidates() {
        var dim = player.dim;
        var farPoint = new Vec3(1200,64,0);
        var far = new BrushStroke(UUID.randomUUID(), player.id, dim, 1,
                "dye:red", 0.08f, List.of(farPoint, farPoint.add(1,0,0)));
        assertTrue(repo.commit(far).ok());
        var cell = BrushNeighborhood.Cell.at(dim, player.eye());
        var old = repo.neighborhood();
        assertTrue(old.around(cell).isEmpty());
        assertSame(old.around(cell), old.around(cell));
        var edge = new Vec3(31,64,0);
        var near = new BrushStroke(UUID.randomUUID(), player.id, dim, 2,
                "ink:white", 0.08f, List.of(edge, edge.add(2,0,0)));
        assertTrue(repo.commit(near).ok());
        assertEquals(List.of(near), repo.neighborhood().around(cell));
        assertTrue(repo.undo(player.id, dim).ok());
        assertTrue(repo.neighborhood().around(cell).isEmpty());
    }

    @Test
    void activityGetsAnAvailableSlotBeforeCloserHistory() {
        var live = new BrushDisplayBudget.Candidate("live", 16, true);
        var old = new BrushDisplayBudget.Candidate("old", 1);
        assertEquals(List.of(live), BrushDisplayBudget.chooseCreates(List.of(old, live), 1, 64));
    }

    @Test
    void saveAndReloadPreserveLegacyRodAndNewInk() {
        var a = new Vec3(0,64,2);
        for (String material : List.of("dye:red", "ink:red", "item:minecraft:stick")) {
            assertTrue(repo.commit(new BrushStroke(UUID.randomUUID(), player.id, player.dim, 1,
                    material, 0.08f, new Vec3(0,0,-1), List.of(a, a.add(1,0,0)))).ok());
        }
        var file = tempDir.resolve("test.json");
        var loaded = new BrushRepository(new BrushStore(file, BrushStore.realIO(file)));
        loaded.load();
        assertEquals(List.of("dye:red", "ink:red", "item:minecraft:stick"),
                loaded.strokesIn(player.dim).stream().map(BrushStroke::material).toList());
    }

}
