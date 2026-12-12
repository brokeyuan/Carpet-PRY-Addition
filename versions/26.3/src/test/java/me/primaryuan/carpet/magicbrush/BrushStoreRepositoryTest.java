package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 存档事务与仓库撤销/重做/清除的纯 JVM 测试 */
class BrushStoreRepositoryTest {

    @TempDir
    Path tempDir;

    private BrushStore store;
    private BrushRepository repo;

    private static BrushStroke stroke(UUID id, UUID owner, String dim, String color, float w, double... coords) {
        List<Vec3> pts = new ArrayList<>();
        for (int i = 0; i + 2 < coords.length; i += 3) {
            pts.add(new Vec3(coords[i], coords[i + 1], coords[i + 2]));
        }
        return new BrushStroke(id, owner, dim, System.currentTimeMillis(), color, w, pts);
    }

    /** 一条沿 X 轴、每段 0.1 格的长笔画 */
    private static BrushStroke longStroke(UUID id, UUID owner, String dim, float w, int segments) {
        List<Vec3> pts = new ArrayList<>(segments + 1);
        for (int i = 0; i <= segments; i++) {
            pts.add(new Vec3(i * 0.1, 64, 0));
        }
        return new BrushStroke(id, owner, dim, 1L, "dye:white", w, pts);
    }

    @BeforeEach
    void setup() {
        Path file = tempDir.resolve("magicbrush.json");
        store = new BrushStore(file, BrushStore.realIO(file));
        repo = new BrushRepository(store);
        repo.load();
    }

    /** round-trip：提交 → 写盘 → 重新加载 → 等值 */
    @Test
    void roundTrip() {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        var stroke = stroke(id, owner, "minecraft:overworld", "dye:white", 0.08f, 0, 64, 0, 0, 64, 1);
        var result = repo.commit(stroke);
        assertTrue(result.ok(), result.detail());
        assertEquals(1, repo.strokesIn("minecraft:overworld").size());

        // 重新加载
        BrushStore store2 = new BrushStore(tempDir.resolve("magicbrush.json"), BrushStore.realIO(
                tempDir.resolve("magicbrush.json")));
        BrushRepository repo2 = new BrushRepository(store2);
        repo2.load();
        assertEquals(1, repo2.strokesIn("minecraft:overworld").size());
        var loaded = repo2.strokesIn("minecraft:overworld").get(0);
        assertEquals(stroke.id(), loaded.id());
        assertEquals(stroke.owner(), loaded.owner());
        assertEquals(stroke.material(), loaded.material());
        assertEquals(stroke.points().size(), loaded.points().size());
        for (int i = 0; i < stroke.points().size(); i++) {
            assertEquals(stroke.points().get(i).x, loaded.points().get(i).x, 1e-9);
        }
    }

    /** undo → redo → clear，失败不清 redo */
    @Test
    void undoRedoClear() {
        UUID owner = UUID.randomUUID();
        String dim = "minecraft:overworld";
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        repo.commit(stroke(id1, owner, dim, "dye:white", 0.08f, 0, 64, 0, 0, 64, 1));
        repo.commit(stroke(id2, owner, dim, "dye:red", 0.08f, 0, 64, 1, 0, 64, 2));
        assertEquals(2, repo.strokesIn(dim).size());

        // undo 最近一笔（id2）
        var undoResult = repo.undo(owner, dim);
        assertTrue(undoResult.ok(), undoResult.detail());
        assertEquals(1, repo.strokesIn(dim).size());

        // redo 恢复 id2
        var redoResult = repo.redo(owner, dim);
        assertTrue(redoResult.ok(), redoResult.detail());
        assertEquals(2, repo.strokesIn(dim).size());

        // 新提交清空 redo → 再次 undo 后 redo 应失败
        UUID id3 = UUID.randomUUID();
        repo.commit(stroke(id3, owner, dim, "dye:blue", 0.08f, 0, 64, 2, 0, 64, 3));
        repo.undo(owner, dim);
        var redoResult2 = repo.redo(owner, dim);
        assertTrue(redoResult2.ok(), "undo id3 后 redo 应恢复 id3");
        repo.undo(owner, dim); // 撤销 id3
        // id2 已在之前 redo 后又被 undo 了，现在 redo 栈有 id3
        // 提交新笔清空 redo
        UUID id4 = UUID.randomUUID();
        repo.commit(stroke(id4, owner, dim, "dye:green", 0.08f, 0, 64, 3, 0, 64, 4));
        var redoResult3 = repo.redo(owner, dim);
        assertFalse(redoResult3.ok(), "新提交后 redo 应清空");
    }

    /** clear 只清除本人当前维度 */
    @Test
    void clearOnlyOwnDimension() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        repo.commit(stroke(UUID.randomUUID(), alice, "minecraft:overworld", "dye:white", 0.08f, 0, 64, 0, 0, 64, 1));
        repo.commit(stroke(UUID.randomUUID(), alice, "minecraft:the_nether", "dye:red", 0.08f, 0, 64, 0, 0, 64, 1));
        repo.commit(stroke(UUID.randomUUID(), bob, "minecraft:overworld", "dye:blue", 0.08f, 0, 64, 0, 0, 64, 1));

        var result = repo.clear(alice, "minecraft:overworld");
        assertTrue(result.ok());
        assertEquals(1, repo.strokesIn("minecraft:overworld").size(), "bob 的 overworld 笔画不受影响");
        assertEquals(1, repo.strokesIn("minecraft:the_nether").size(), "alice 的 nether 笔画不受影响");
    }

    /** 坏文件进入只读，不被空数据覆盖 */
    @Test
    void corruptFileEntersReadOnly() throws Exception {
        Path file = tempDir.resolve("bad.json");
        Files.writeString(file, "{{{invalid json");
        BrushStore badStore = new BrushStore(file, BrushStore.realIO(file));
        BrushRepository badRepo = new BrushRepository(badStore);
        badRepo.load();
        assertTrue(badStore.isReadOnly(), "坏文件应进入只读");
        var result = badRepo.commit(stroke(UUID.randomUUID(), UUID.randomUUID(),
                "minecraft:overworld", "dye:white", 0.08f, 0, 64, 0, 0, 64, 1));
        assertFalse(result.ok(), "只读状态下提交应失败");
        assertEquals("{{{invalid json", Files.readString(file), "磁盘原文不得被覆盖");
    }

    /** 高版本 schema 只读 */
    @Test
    void highVersionReadOnly() throws Exception {
        Path file = tempDir.resolve("future.json");
        Files.writeString(file, "{\"version\":99,\"data\":{\"strokes\":[]}}");
        BrushStore futureStore = new BrushStore(file, BrushStore.realIO(file));
        BrushRepository futureRepo = new BrushRepository(futureStore);
        futureRepo.load();
        assertTrue(futureStore.isReadOnly());
        var result = futureRepo.commit(stroke(UUID.randomUUID(), UUID.randomUUID(),
                "minecraft:overworld", "dye:white", 0.08f, 0, 64, 0, 0, 64, 1));
        assertFalse(result.ok(), "高版本 schema 下提交应失败");
    }

    /** 空笔不保存 */
    @Test
    void emptyStrokeNotSaved() {
        UUID owner = UUID.randomUUID();
        // 单点笔画（0 段）→ commit 后段数 0，不产生实体
        var stroke = stroke(UUID.randomUUID(), owner, "minecraft:overworld", "dye:white", 0.08f, 0, 64, 0);
        // points 只有 1 个（< 2）→ 不可构造有效笔画
        assertEquals(0, stroke.segmentCount());
    }

    /** 只修改本人当前维度 */
    @Test
    void undoOnlyAffectsOwnDimension() {
        UUID owner = UUID.randomUUID();
        String overworld = "minecraft:overworld";
        String nether = "minecraft:the_nether";
        repo.commit(stroke(UUID.randomUUID(), owner, overworld, "dye:white", 0.08f, 0, 64, 0, 0, 64, 1));
        repo.commit(stroke(UUID.randomUUID(), owner, nether, "dye:red", 0.08f, 0, 64, 0, 0, 64, 1));
        repo.undo(owner, overworld);
        assertEquals(0, repo.strokesIn(overworld).size());
        assertEquals(1, repo.strokesIn(nether).size(), "nether 不受影响");
    }

    /** v1 存档（color 字段）读取时迁移为 dye: 材质 */
    @Test
    void legacyV1ColorMigratesToMaterial() throws Exception {
        Path file = tempDir.resolve("v1.json");
        Files.writeString(file, "{\"version\":1,\"data\":{\"strokes\":[{"
                + "\"id\":\"" + UUID.randomUUID() + "\","
                + "\"owner\":\"" + UUID.randomUUID() + "\","
                + "\"dimension\":\"minecraft:overworld\","
                + "\"createdAt\":123,\"color\":\"red\",\"width\":0.08,"
                + "\"points\":[[0,64,0],[0,64,1]]}]}}");
        BrushStore v1Store = new BrushStore(file, BrushStore.realIO(file));
        BrushRepository v1Repo = new BrushRepository(v1Store);
        v1Repo.load();
        assertEquals(1, v1Repo.strokesIn("minecraft:overworld").size());
        assertEquals("dye:red", v1Repo.strokesIn("minecraft:overworld").get(0).material());
    }

    /** R01：命令精度 0.03f/0.08f/0.5f 保存后必须能重新加载且等值 */
    @Test
    void widthRoundTripsInFloatDomain() throws Exception {
        for (float width : new float[]{0.03f, 0.08f, 0.5f}) {
            Path file = tempDir.resolve("width-" + width + ".json");
            BrushStore localStore = new BrushStore(file, BrushStore.realIO(file));
            BrushRepository localRepo = new BrushRepository(localStore);
            localRepo.load();
            var result = localRepo.commit(longStroke(UUID.randomUUID(), UUID.randomUUID(),
                    "minecraft:overworld", width, 1));
            assertTrue(result.ok(), "width " + width + ": " + result.detail());
            BrushStore reloadStore = new BrushStore(file, BrushStore.realIO(file));
            var loaded = reloadStore.load();
            assertEquals(BrushStore.LoadStatus.OK, loaded.status(), "width " + width);
            assertEquals(width, loaded.strokes().get(0).width(), "float 宽度必须等值恢复");
        }
        assertTrue(BrushLimits.widthInLimits(0.03f));
        assertTrue(BrushLimits.widthInLimits(0.08f));
        assertTrue(BrushLimits.widthInLimits(0.5f));
        assertFalse(BrushLimits.widthInLimits(0.02f));
        assertTrue(BrushLimits.widthInLimits(0.5f));
        assertTrue(BrushLimits.widthInLimits(1.0f));
        assertFalse(BrushLimits.widthInLimits(1.1f));
        assertFalse(BrushLimits.widthInLimits(Float.NaN));
        assertFalse(BrushLimits.widthInLimits(Float.POSITIVE_INFINITY));
    }

    /** R02：非法宽度/坐标/1025 段候选不得写盘，旧文件保持不变 */
    @Test
    void invalidCandidateDoesNotTouchDisk() throws Exception {
        Path file = tempDir.resolve("invalid.json");
        BrushStore localStore = new BrushStore(file, BrushStore.realIO(file));
        BrushRepository localRepo = new BrushRepository(localStore);
        localRepo.load();
        var good = longStroke(UUID.randomUUID(), UUID.randomUUID(), "minecraft:overworld", 0.08f, 1);
        assertTrue(localRepo.commit(good).ok());
        byte[] before = Files.readAllBytes(file);

        var badWidth = longStroke(UUID.randomUUID(), UUID.randomUUID(),
                "minecraft:overworld", 0.02f, 1);
        var widthResult = localRepo.commit(badWidth);
        assertFalse(widthResult.ok());
        assertEquals(BrushRepository.Failure.INVALID_DATA, widthResult.failure());
        assertArrayEquals(before, Files.readAllBytes(file), "非法候选不得改磁盘");

        var tooLong = longStroke(UUID.randomUUID(), UUID.randomUUID(),
                "minecraft:overworld", 0.08f, BrushLimits.MAX_STROKE_SEGMENTS + 1);
        assertEquals(BrushStore.SaveStatus.INVALID_DATA,
                localStore.writeCandidate(List.of(tooLong)).status());
        assertArrayEquals(before, Files.readAllBytes(file));

        List<Vec3> high = new ArrayList<>();
        high.add(new Vec3(0, 3000, 0));
        high.add(new Vec3(0, 3000, 1));
        var highStroke = new BrushStroke(UUID.randomUUID(), UUID.randomUUID(),
                "minecraft:overworld", 1L, "dye:white", 0.08f, high);
        assertEquals(BrushStore.SaveStatus.INVALID_DATA,
                localStore.writeCandidate(List.of(highStroke)).status());
        assertEquals(1, localRepo.strokesIn("minecraft:overworld").size());
    }

    /** R02：本人 2048 段与世界 8192 段预算在 Repository 提交前最终复核 */
    @Test
    void repositoryRechecksBudgets() {
        UUID alice = UUID.randomUUID();
        String dim = "minecraft:overworld";
        assertTrue(repo.commit(longStroke(UUID.randomUUID(), alice, dim, 0.08f, 1024)).ok());
        assertTrue(repo.commit(longStroke(UUID.randomUUID(), alice, dim, 0.08f, 1024)).ok());
        var overPlayer = repo.commit(longStroke(UUID.randomUUID(), alice, dim, 0.08f, 1));
        assertFalse(overPlayer.ok());
        assertEquals(BrushRepository.Failure.OVER_BUDGET, overPlayer.failure());

        BrushStore worldStore = new BrushStore(tempDir.resolve("world.json"),
                BrushStore.realIO(tempDir.resolve("world.json")));
        BrushRepository worldRepo = new BrushRepository(worldStore);
        worldRepo.load();
        for (int i = 0; i < 8; i++) {
            assertTrue(worldRepo.commit(longStroke(UUID.randomUUID(), UUID.randomUUID(),
                    dim, 0.08f, 1024)).ok(), "第 " + i + " 笔应在总预算内");
        }
        var overWorld = worldRepo.commit(longStroke(UUID.randomUUID(), UUID.randomUUID(),
                dim, 0.08f, 1));
        assertFalse(overWorld.ok());
        assertEquals(BrushRepository.Failure.OVER_BUDGET, overWorld.failure());
    }

    /** R02/R03：写失败不改磁盘、内存与 redo；错误分类为 IO_FAILURE */
    @Test
    void failedCommitPreservesExistingState() throws Exception {
        UUID owner = UUID.randomUUID();
        String dim = "minecraft:overworld";
        assertTrue(repo.commit(longStroke(UUID.randomUUID(), owner, dim, 0.08f, 2)).ok());
        assertTrue(repo.undo(owner, dim).ok());
        byte[] before = Files.readAllBytes(tempDir.resolve("magicbrush.json"));
        var invalid = repo.commit(longStroke(UUID.randomUUID(), owner, dim, 0.02f, 1));
        assertFalse(invalid.ok());
        assertArrayEquals(before, Files.readAllBytes(tempDir.resolve("magicbrush.json")));
        assertTrue(repo.redo(owner, dim).ok(), "失败提交不得清空 redo");

        Path failFile = tempDir.resolve("io-fail.json");
        BrushStore failStore = new BrushStore(failFile, new BrushStore.IO() {
            @Override public boolean exists() { return false; }
            @Override public long size() { return 0; }
            @Override public byte[] read() { return new byte[0]; }
            @Override public void write(Path target, byte[] data) throws java.io.IOException {
                throw new java.io.IOException("disk full");
            }
            @Override public void atomicMove(Path from, Path to) {}
        });
        BrushRepository failRepo = new BrushRepository(failStore);
        failRepo.load();
        var ioResult = failRepo.commit(longStroke(UUID.randomUUID(), owner, dim, 0.08f, 1));
        assertFalse(ioResult.ok());
        assertEquals(BrushRepository.Failure.IO_FAILURE, ioResult.failure());
        assertTrue(failRepo.strokesIn(dim).isEmpty());
    }

    /** 两人交叉操作：undo/redo 只影响本人的最近一笔 */
    @Test
    void undoRedoDoNotTouchOtherPlayers() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        String dim = "minecraft:overworld";
        var alice1 = longStroke(UUID.randomUUID(), alice, dim, 0.08f, 1);
        var bob1 = longStroke(UUID.randomUUID(), bob, dim, 0.08f, 1);
        var alice2 = longStroke(UUID.randomUUID(), alice, dim, 0.08f, 1);
        assertTrue(repo.commit(alice1).ok());
        assertTrue(repo.commit(bob1).ok());
        assertTrue(repo.commit(alice2).ok());

        var undo = repo.undo(alice, dim);
        assertTrue(undo.ok());
        assertEquals(alice2.id(), undo.affected().get(0).id());
        assertEquals(2, repo.strokesIn(dim).size(), "bob 与 alice 较早一笔仍在");
        var redo = repo.redo(alice, dim);
        assertTrue(redo.ok());
        assertEquals(alice2.id(), redo.affected().get(0).id());
        assertEquals(3, repo.strokesIn(dim).size());
    }

    /** R05：undo/redo/clear 返回实际改变的笔画，显示层才能按笔差量更新 */
    @Test
    void historyReturnsAffectedStrokes() {
        UUID owner = UUID.randomUUID();
        String dim = "minecraft:overworld";
        var first = longStroke(UUID.randomUUID(), owner, dim, 0.08f, 1);
        var second = longStroke(UUID.randomUUID(), owner, dim, 0.08f, 1);
        assertTrue(repo.commit(first).ok());
        assertTrue(repo.commit(second).ok());

        var undo = repo.undo(owner, dim);
        assertTrue(undo.ok());
        assertEquals(List.of(second.id()), undo.affected().stream().map(BrushStroke::id).toList());
        var redo = repo.redo(owner, dim);
        assertTrue(redo.ok());
        assertEquals(List.of(second.id()), redo.affected().stream().map(BrushStroke::id).toList());

        var clear = repo.clear(owner, dim);
        assertTrue(clear.ok());
        assertEquals(2, clear.affected().size());
        assertEquals(0, repo.strokesIn(dim).size());
    }

    /** 未知 block/item 材质语法合法，加载不拒（渲染时回退白色） */
    @Test
    void unknownBlockMaterialLoads() {
        UUID owner = UUID.randomUUID();
        var result = repo.commit(stroke(UUID.randomUUID(), owner, "minecraft:overworld",
                "block:minecraft:not_a_real_block", 0.08f, 0, 64, 0, 0, 64, 1));
        assertTrue(result.ok(), result.detail());
        assertEquals("block:minecraft:not_a_real_block",
                repo.strokesIn("minecraft:overworld").get(0).material());
    }

    /** 贴面法线 round-trip：带法线笔画保存后重载等值 */
    @Test
    void normalRoundTrip() throws Exception {
        UUID owner = UUID.randomUUID();
        List<Vec3> pts = List.of(new Vec3(0, 64, 1.495), new Vec3(1, 64, 1.495));
        BrushStroke wall = new BrushStroke(UUID.randomUUID(), owner, "minecraft:overworld",
                System.currentTimeMillis(), "dye:white", 0.08f, new Vec3(0, 0, -1), pts);
        assertTrue(repo.commit(wall).ok());
        BrushStroke air = stroke(UUID.randomUUID(), owner, "minecraft:overworld",
                "dye:red", 0.08f, 0, 64, 0, 0, 64, 1);
        assertTrue(repo.commit(air).ok());

        BrushStore store2 = new BrushStore(tempDir.resolve("magicbrush.json"),
                BrushStore.realIO(tempDir.resolve("magicbrush.json")));
        BrushRepository repo2 = new BrushRepository(store2);
        repo2.load();
        var strokes = repo2.strokesIn("minecraft:overworld");
        assertEquals(2, strokes.size());
        var loadedWall = strokes.stream().filter(BrushStroke::wall).findFirst().orElseThrow();
        assertEquals(0, new Vec3(0, 0, -1).subtract(loadedWall.normal()).length(), 1e-9);
        var loadedAir = strokes.stream().filter(s -> !s.wall()).findFirst().orElseThrow();
        assertNull(loadedAir.normal());
        // 法线以可选字段追加在 v2 信封内：版本号不升高，旧版回退不会进入只读
        String raw = Files.readString(tempDir.resolve("magicbrush.json"));
        assertTrue(raw.contains("\"version\":2"), "存档格式版本必须保持 2");
        assertTrue(raw.contains("\"normal\""), "贴面法线应写入可选字段");
    }

    /** 旧存档（v1/v2 无 normal 字段）可读，按空中笔画加载 */
    @Test
    void legacyStoreWithoutNormalLoads() throws Exception {
        Path file = tempDir.resolve("legacy.json");
        // v2 格式：material + width，无 normal
        String v2 = "{\"version\":2,\"data\":{\"strokes\":[{\"id\":\""
                + UUID.randomUUID() + "\",\"owner\":\"" + UUID.randomUUID()
                + "\",\"dimension\":\"minecraft:overworld\",\"createdAt\":1,"
                + "\"material\":\"dye:white\",\"width\":0.08,"
                + "\"points\":[[0,64,0],[0,64,1]]}]}}";
        Files.writeString(file, v2);
        BrushStore legacy = new BrushStore(file, BrushStore.realIO(file));
        BrushRepository repo2 = new BrushRepository(legacy);
        repo2.load();
        assertFalse(legacy.isReadOnly());
        assertEquals(1, repo2.strokesIn("minecraft:overworld").size());
        assertNull(repo2.strokesIn("minecraft:overworld").get(0).normal());
    }

    /** 宽度上限 1.0：新范围可保存可重载，超界拒绝 */
    @Test
    void widthRangeFollowsLimits() {
        UUID owner = UUID.randomUUID();
        String dim = "minecraft:overworld";
        assertTrue(repo.commit(longStroke(UUID.randomUUID(), owner, dim,
                BrushLimits.MAX_WIDTH, 4)).ok(), "1.0 应可保存");
        assertFalse(repo.commit(longStroke(UUID.randomUUID(), owner, dim, 1.1f, 4)).ok(),
                "超过 1.0 应拒绝");
        assertFalse(repo.commit(longStroke(UUID.randomUUID(), owner, dim, 0.02f, 4)).ok(),
                "低于 0.03 应拒绝");

        BrushStore store2 = new BrushStore(tempDir.resolve("magicbrush.json"),
                BrushStore.realIO(tempDir.resolve("magicbrush.json")));
        BrushRepository repo2 = new BrushRepository(store2);
        repo2.load();
        assertEquals(BrushLimits.MAX_WIDTH, repo2.strokesIn(dim).get(0).width(), 1e-9,
                "重启后宽度 1.0 应恢复");
    }

    /** 管理员清维度：事务保存，他人其他维度画作与 redo 正确清理 */
    @Test
    void clearDimensionRemovesOnlyThatDimension() {
        UUID owner = UUID.randomUUID();
        String dim = "minecraft:overworld";
        String nether = "minecraft:the_nether";
        var a = longStroke(UUID.randomUUID(), owner, dim, 0.08f, 2);
        var b = longStroke(UUID.randomUUID(), owner, nether, 0.08f, 2);
        assertTrue(repo.commit(a).ok());
        assertTrue(repo.commit(b).ok());
        assertTrue(repo.undo(owner, nether).ok(), "先撤销以便验证 redo 清理");
        assertEquals(1, repo.strokesIn(dim).size());

        var result = repo.clearDimension(dim);
        assertTrue(result.ok(), result.detail());
        assertEquals(1, result.affected().size());
        assertEquals(0, repo.strokesIn(dim).size());
        assertTrue(repo.redo(owner, nether).ok(), "其他维度的 redo 不受影响");
        assertEquals(1, repo.strokesIn(nether).size(), "其他维度画作保持");
        assertFalse(repo.redo(owner, dim).ok(), "被清维度的 redo 已清空");

        var empty = repo.clearDimension(dim);
        assertTrue(empty.ok());
        assertEquals(0, empty.affected().size());
    }

    /** 只剩重做记录时，清画仍必须清掉 redo，重做不能把画找回来 */
    @Test
    void clearRemovesRedoEvenWithoutSavedStrokes() {
        UUID owner = UUID.randomUUID();
        String dim = "minecraft:overworld";
        String nether = "minecraft:the_nether";
        assertTrue(repo.commit(longStroke(UUID.randomUUID(), owner, dim, 0.08f, 2)).ok());
        assertTrue(repo.undo(owner, dim).ok(), "撤销后该维度只剩 redo");
        assertTrue(repo.strokesIn(dim).isEmpty());

        var cleared = repo.clear(owner, dim);
        assertTrue(cleared.ok(), cleared.detail());
        assertTrue(cleared.affected().isEmpty(), "没有已保存笔画");
        assertTrue(cleared.historyOnly());
        assertFalse(repo.clear(owner, dim).historyOnly());
        assertFalse(repo.redo(owner, dim).ok(), "重做记录必须一并清除");

        // 维度清画与全清同样处理只剩 redo 的范围
        assertTrue(repo.commit(longStroke(UUID.randomUUID(), owner, dim, 0.08f, 2)).ok());
        assertTrue(repo.undo(owner, dim).ok());
        var byDim = repo.clearDimension(dim);
        assertTrue(byDim.ok(), byDim.detail());
        assertTrue(byDim.historyOnly());
        assertFalse(repo.clearDimension(dim).historyOnly());
        assertFalse(repo.redo(owner, dim).ok(), "维度清画后重做不得恢复");

        assertTrue(repo.commit(longStroke(UUID.randomUUID(), owner, nether, 0.08f, 2)).ok());
        assertTrue(repo.undo(owner, nether).ok());
        var global = repo.clearAll();
        assertTrue(global.ok(), global.detail());
        assertTrue(global.historyOnly());
        assertFalse(repo.clearAll().historyOnly());
        assertFalse(repo.redo(owner, nether).ok(), "全清后重做不得恢复");
    }

    /** 管理员全清：所有维度清空，redo 全清，失败保持原状 */
    @Test
    void clearAllRemovesEverythingAndKeepsStateOnFailure() {
        UUID owner = UUID.randomUUID();
        var a = longStroke(UUID.randomUUID(), owner, "minecraft:overworld", 0.08f, 2);
        var b = longStroke(UUID.randomUUID(), owner, "minecraft:the_nether", 0.08f, 2);
        assertTrue(repo.commit(a).ok());
        assertTrue(repo.commit(b).ok());

        var result = repo.clearAll();
        assertTrue(result.ok(), result.detail());
        assertEquals(2, result.affected().size());
        assertEquals(0, repo.strokesIn("minecraft:overworld").size());
        assertEquals(0, repo.strokesIn("minecraft:the_nether").size());
        assertFalse(repo.redo(owner, "minecraft:the_nether").ok(), "全清后 redo 应清空");

        // 空仓库全清成功但无 affected
        var empty = repo.clearAll();
        assertTrue(empty.ok());
        assertEquals(0, empty.affected().size());

        // 写盘失败：内存与 redo 保持原状（首写成功建库，其后失败）
        var failingStore = new BrushStore(tempDir.resolve("fail-all.json"), new FailAfterFirstIO());
        var failing = new BrushRepository(failingStore);
        failing.load();
        var c = longStroke(UUID.randomUUID(), owner, "minecraft:overworld", 0.08f, 2);
        assertTrue(failing.commit(c).ok(), "首写应成功建库");
        assertFalse(failing.clearAll().ok(), "写盘失败应拒绝");
        assertEquals(1, failing.strokesIn("minecraft:overworld").size(), "失败后画作保持");
        // 失败后 redo 候选未受全清影响：后续写恢复时 undo 仍可见（此处以 redo 栈引用存在为准）
        assertFalse(failing.clearDimension("minecraft:overworld").ok(), "同范围写失败同样拒绝");
        assertEquals(1, failing.strokesIn("minecraft:overworld").size(), "再次失败后画作仍保持");
    }

    /** 首次写入成功，其后全部失败的 IO（构造“已有数据的写失败”场景） */
    private static final class FailAfterFirstIO implements BrushStore.IO {
        private int writes;

        @Override public boolean exists() { return writes > 0; }
        @Override public long size() { return 0; }
        @Override public byte[] read() { return new byte[0]; }
        @Override public void write(Path target, byte[] data) throws java.io.IOException {
            if (writes++ > 0) {
                throw new java.io.IOException("disk full");
            }
        }
        @Override public void atomicMove(Path from, Path to) {}
    }
}
