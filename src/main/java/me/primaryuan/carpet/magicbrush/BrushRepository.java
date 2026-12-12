package me.primaryuan.carpet.magicbrush;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 正式画作仓库：按维度持有的笔画集合、撤销/重做历史、资源预算。
 *
 * <p>所有变更走事务：先由 {@link BrushStore#writeCandidate} 写盘成功，
 * 再变更内存。写失败时数据与历史保持原样。维度键为维度 ID 字符串；
 * 插入顺序稳定（LinkedHashMap），撤销按同序倒查。</p>
 */
public class BrushRepository {

    public enum Failure { NONE, NO_HISTORY, READ_ONLY, OVER_BUDGET, INVALID_DATA, IO_FAILURE }

    /** affected 为本次实际改变的笔画（undo/clear 为被删笔画，redo/commit 为写入笔画） */
    public record CommitResult(boolean ok, Failure failure, String detail, List<BrushStroke> affected,
                               boolean historyOnly) {
        public CommitResult(boolean ok, Failure failure, String detail, List<BrushStroke> affected) {
            this(ok, failure, detail, affected, false);
        }

        static CommitResult clearedWithoutStrokes(boolean clearedHistory) {
            return new CommitResult(true, Failure.NONE, clearedHistory ? "cleared history" : "nothing to clear",
                    List.of(), clearedHistory);
        }

        static CommitResult success(String detail, List<BrushStroke> affected) {
            return new CommitResult(true, Failure.NONE, detail, List.copyOf(affected));
        }

        static CommitResult failure(Failure failure, String detail) {
            return new CommitResult(false, failure, detail, List.of());
        }

        public boolean failed(Failure expected) {
            return !ok && failure == expected;
        }
    }

    private static final Logger LOGGER = LogManager.getLogger("MagicBrush");

    private final BrushStore store;
    private record OwnerDimension(UUID owner, String dimension) {}
    private final Map<OwnerDimension, Integer> segmentsByOwner = new HashMap<>();
    private int totalSegments;
    private BrushNeighborhood neighborhood;
    private final Map<String, BrushStroke> erased = new HashMap<>();

    BrushNeighborhood neighborhood() {
        if (neighborhood == null) neighborhood = new BrushNeighborhood(strokes);
        return neighborhood;
    }

    public CommitResult erase(UUID actor, String dimension, UUID id, boolean admin) {
        var entries = strokes.get(dimension);
        BrushStroke target = entries == null ? null : entries.get(id);
        if (target == null || (!admin && !actor.equals(target.owner()))) {
            return CommitResult.failure(Failure.NO_HISTORY, "not available");
        }
        var save = store.writeCandidate(fullSnapshotWithout(id));
        if (save.status() != BrushStore.SaveStatus.SUCCESS) return fromSaveFailure(save);
        entries.remove(id);
        count(target, -target.segmentCount());
        neighborhood = null;
        erased.put(key(actor, dimension), target);
        return CommitResult.success("erased", List.of(target));
    }

    public CommitResult restoreErased(UUID actor, String dimension, boolean admin, UUID expected) {
        String key = key(actor, dimension);
        BrushStroke stroke = erased.get(key);
        if (stroke == null || (expected != null && !expected.equals(stroke.id())) || (!admin && !actor.equals(stroke.owner()))) {
            return CommitResult.failure(Failure.NO_HISTORY, "not available");
        }
        var result = insert(stroke, false);
        if (result.ok()) erased.remove(key);
        return result;
    }

    /** 维度 ID →（插入序）笔画表 */
    private final Map<String, LinkedHashMap<UUID, BrushStroke>> strokes = new LinkedHashMap<>();
    /** 键 dim|owner → 最近撤销的笔画（redo 候选，按撤销序） */
    private final Map<String, List<BrushStroke>> redoStacks = new HashMap<>();

    public BrushRepository(BrushStore store) {
        this.store = store;
    }

    /** 从存档加载；BROKEN/READ_ONLY 时仓库进入只读 */
    public void load() {
        release();
        BrushStore.LoadResult result = store.load();
        if (result.status() == BrushStore.LoadStatus.OK) {
            for (BrushStroke stroke : result.strokes()) {
                strokes.computeIfAbsent(stroke.dimension(), k -> new LinkedHashMap<>())
                        .put(stroke.id(), stroke);
                count(stroke, stroke.segmentCount());
            }
            LOGGER.info("magicbrush loaded {} strokes: {}", result.strokes().size(), result.detail());
        } else {
            LOGGER.error("magicbrush store {} ({}): strokes will not persist",
                    result.status(), result.detail());
        }
    }

    public boolean isReadOnly() {
        return store.isReadOnly();
    }

    /** 指定维度已保存笔画（插入序快照） */
    public List<BrushStroke> strokesIn(String dimension) {
        LinkedHashMap<UUID, BrushStroke> map = strokes.get(dimension);
        return map == null ? List.of() : List.copyOf(map.values());
    }

    /** 全部已加载维度 */
    public List<String> dimensions() {
        return List.copyOf(strokes.keySet());
    }

    public int savedSegments(UUID owner, String dimension) {
        return segmentsByOwner.getOrDefault(new OwnerDimension(owner, dimension), 0);
    }

    public int totalSegments() {
        return totalSegments;
    }

    private void count(BrushStroke stroke, int delta) {
        OwnerDimension key = new OwnerDimension(stroke.owner(), stroke.dimension());
        int next = segmentsByOwner.getOrDefault(key, 0) + delta;
        if (next == 0) segmentsByOwner.remove(key);
        else segmentsByOwner.put(key, next);
        totalSegments += delta;
    }

    /** 追加一笔前的额度检查：本维度本人与全存档段数预算 */
    public boolean hasRoomFor(UUID owner, String dimension, int extraSegments) {
        return savedSegments(owner, dimension) + extraSegments <= BrushLimits.MAX_PLAYER_SEGMENTS_PER_DIM
                && totalSegments() + extraSegments <= BrushLimits.MAX_TOTAL_SEGMENTS;
    }

    /** 提交新笔（追加快照已在显示缓存中，键为 strokeId:segIdx） */
    public CommitResult commit(BrushStroke stroke) {
        return insert(stroke, true);
    }

    private CommitResult insert(BrushStroke stroke, boolean clearRedo) {
        if (stroke == null) {
            return CommitResult.failure(Failure.INVALID_DATA, "null stroke");
        }
        if (containsId(stroke.id())) {
            return CommitResult.failure(Failure.INVALID_DATA, "duplicate stroke id " + stroke.id());
        }
        // 最终复核：不信任 Session 之前的预检（其他会话/undo/redo 都可能改变余额）
        if (!hasRoomFor(stroke.owner(), stroke.dimension(), stroke.segmentCount())) {
            return CommitResult.failure(Failure.OVER_BUDGET, "over budget");
        }
        List<BrushStroke> candidate = fullSnapshotPlus(stroke);
        BrushStore.SaveResult save = store.writeCandidate(candidate);
        if (save.status() != BrushStore.SaveStatus.SUCCESS) {
            return fromSaveFailure(save);
        }
        strokes.computeIfAbsent(stroke.dimension(), k -> new LinkedHashMap<>())
                .put(stroke.id(), stroke);
        count(stroke, stroke.segmentCount());
        neighborhood = null;
        if (clearRedo) redoStacks.remove(key(stroke.owner(), stroke.dimension()));
        return CommitResult.success(save.detail(), List.of(stroke));
    }

    /** 撤销本人当前维度最近一笔 */
    public CommitResult undo(UUID owner, String dimension) {
        LinkedHashMap<UUID, BrushStroke> map = strokes.get(dimension);
        if (map == null) {
            return CommitResult.failure(Failure.NO_HISTORY, "no strokes");
        }
        BrushStroke last = null;
        for (BrushStroke s : map.values()) {
            if (s.owner().equals(owner)) {
                last = s;
            }
        }
        if (last == null) {
            return CommitResult.failure(Failure.NO_HISTORY, "no strokes");
        }
        List<BrushStroke> candidate = fullSnapshotWithout(last.id());
        BrushStore.SaveResult save = store.writeCandidate(candidate);
        if (save.status() != BrushStore.SaveStatus.SUCCESS) {
            return fromSaveFailure(save);
        }
        neighborhood = null;
        map.remove(last.id());
        count(last, -last.segmentCount());
        List<BrushStroke> redo = redoStacks.computeIfAbsent(key(owner, dimension), k -> new ArrayList<>());
        redo.add(last);
        while (redo.size() > BrushLimits.REDO_PER_PLAYER_DIM) {
            redo.remove(0);
        }
        return CommitResult.success("undone " + last.id(), List.of(last));
    }

    /** 恢复本人最近撤销的一笔（重新检查额度） */
    public CommitResult redo(UUID owner, String dimension) {
        List<BrushStroke> redo = redoStacks.get(key(owner, dimension));
        if (redo == null || redo.isEmpty()) {
            return CommitResult.failure(Failure.NO_HISTORY, "nothing to redo");
        }
        BrushStroke stroke = redo.get(redo.size() - 1);
        if (!hasRoomFor(owner, dimension, stroke.segmentCount())) {
            return CommitResult.failure(Failure.OVER_BUDGET, "over budget");
        }
        List<BrushStroke> candidate = fullSnapshotPlus(stroke);
        BrushStore.SaveResult save = store.writeCandidate(candidate);
        if (save.status() != BrushStore.SaveStatus.SUCCESS) {
            return fromSaveFailure(save);
        }
        strokes.computeIfAbsent(dimension, k -> new LinkedHashMap<>()).put(stroke.id(), stroke);
        count(stroke, stroke.segmentCount());
        neighborhood = null;
        redo.remove(redo.size() - 1);
        if (redo.isEmpty()) redoStacks.remove(key(owner, dimension));
        return CommitResult.success("redone " + stroke.id(), List.of(stroke));
    }

    /**
     * 清除本人当前维度的全部笔画，成功后清空该范围 redo。
     * 没有已保存笔画但存在 redo 候选时同样清空 redo（否则玩家可用重做找回画作），
     * 此时无须写盘，返回成功且 affected 为空。
     */
    public CommitResult clear(UUID owner, String dimension) {
        LinkedHashMap<UUID, BrushStroke> map = strokes.get(dimension);
        List<BrushStroke> removed = new ArrayList<>();
        if (map != null) {
            for (BrushStroke s : map.values()) {
                if (s.owner().equals(owner)) {
                    removed.add(s);
                }
            }
        }
        if (removed.isEmpty()) {
            boolean erasedCleared = erased.values().removeIf(s -> s.owner().equals(owner) && s.dimension().equals(dimension));
            boolean redoCleared = redoStacks.remove(key(owner, dimension)) != null;
            return CommitResult.clearedWithoutStrokes(redoCleared || erasedCleared);
        }
        List<BrushStroke> candidate = new ArrayList<>();
        for (LinkedHashMap<UUID, BrushStroke> m : strokes.values()) {
            for (BrushStroke s : m.values()) {
                if (s.owner().equals(owner) && s.dimension().equals(dimension)) {
                    continue;
                }
                candidate.add(s);
            }
        }
        BrushStore.SaveResult save = store.writeCandidate(candidate);
        if (save.status() != BrushStore.SaveStatus.SUCCESS) {
            return fromSaveFailure(save);
        }
        for (BrushStroke stroke : removed) {
            map.remove(stroke.id());
            count(stroke, -stroke.segmentCount());
        }
        redoStacks.remove(key(owner, dimension));
        neighborhood = null;
        erased.values().removeIf(s -> s.owner().equals(owner) && s.dimension().equals(dimension));
        return CommitResult.success("cleared " + removed.size(), removed);
    }

    /**
     * 管理员：清除某维度全部玩家的笔画，成功后清空该维度全部 redo。
     * 仅剩 redo 候选时同样清空（不写盘），避免重做把画作带回来。
     */
    public CommitResult clearDimension(String dimension) {
        LinkedHashMap<UUID, BrushStroke> map = strokes.get(dimension);
        List<BrushStroke> removed = new ArrayList<>();
        if (map != null) {
            removed.addAll(map.values());
        }
        if (removed.isEmpty()) {
            boolean erasedCleared = erased.values().removeIf(s -> s.dimension().equals(dimension));
            boolean redoCleared = redoStacks.keySet().removeIf(undoKey -> undoKey.startsWith(dimension + "|"));
            return CommitResult.clearedWithoutStrokes(redoCleared || erasedCleared);
        }
        List<BrushStroke> candidate = new ArrayList<>();
        for (Map.Entry<String, LinkedHashMap<UUID, BrushStroke>> entry : strokes.entrySet()) {
            if (entry.getKey().equals(dimension)) {
                continue;
            }
            candidate.addAll(entry.getValue().values());
        }
        BrushStore.SaveResult save = store.writeCandidate(candidate);
        if (save.status() != BrushStore.SaveStatus.SUCCESS) {
            return fromSaveFailure(save);
        }
        strokes.remove(dimension);
        for (BrushStroke stroke : removed) count(stroke, -stroke.segmentCount());
        redoStacks.keySet().removeIf(undoKey -> undoKey.startsWith(dimension + "|"));
        neighborhood = null;
        erased.values().removeIf(s -> s.dimension().equals(dimension));
        return CommitResult.success("cleared " + removed.size(), removed);
    }

    /**
     * 管理员：清除所有维度、所有玩家的笔画，成功后清空全部 redo。
     * 仅剩 redo 候选时同样清空（不写盘）。
     */
    public CommitResult clearAll() {
        List<BrushStroke> removed = new ArrayList<>();
        for (LinkedHashMap<UUID, BrushStroke> m : strokes.values()) {
            removed.addAll(m.values());
        }
        if (removed.isEmpty()) {
            boolean erasedCleared = !erased.isEmpty();
            erased.clear();
            boolean redoCleared = !redoStacks.isEmpty();
            redoStacks.clear();
            return CommitResult.clearedWithoutStrokes(redoCleared || erasedCleared);
        }
        BrushStore.SaveResult save = store.writeCandidate(List.of());
        if (save.status() != BrushStore.SaveStatus.SUCCESS) {
            return fromSaveFailure(save);
        }
        strokes.clear();
        totalSegments = 0;
        segmentsByOwner.clear();
        redoStacks.clear();
        neighborhood = null;
        erased.clear();
        return CommitResult.success("cleared " + removed.size(), removed);
    }

    /** 撤销/重做后的显示键集合（渲染器据此回收/重建） */
    public List<String> displayKeysFor(List<BrushStroke> strokes) {
        List<String> keys = new ArrayList<>();
        for (BrushStroke s : strokes) {
            for (int i = 0; i < s.segmentCount(); i++) {
                keys.add(displayKey(s.id(), i));
            }
        }
        return keys;
    }

    public static String displayKey(UUID strokeId, int segmentIndex) {
        return strokeId + ":" + segmentIndex;
    }

    public boolean containsId(UUID strokeId) {
        for (LinkedHashMap<UUID, BrushStroke> m : strokes.values()) {
            if (m.containsKey(strokeId)) {
                return true;
            }
        }
        return false;
    }

    private static CommitResult fromSaveFailure(BrushStore.SaveResult save) {
        Failure failure = switch (save.status()) {
            case READ_ONLY -> Failure.READ_ONLY;
            case INVALID_DATA -> Failure.INVALID_DATA;
            case IO_FAILURE -> Failure.IO_FAILURE;
            case SUCCESS -> Failure.NONE;
        };
        return CommitResult.failure(failure, save.detail());
    }

    private static String key(UUID owner, String dimension) {
        return dimension + "|" + owner;
    }

    private List<BrushStroke> fullSnapshotPlus(BrushStroke extra) {
        List<BrushStroke> all = new ArrayList<>();
        for (LinkedHashMap<UUID, BrushStroke> m : strokes.values()) {
            all.addAll(m.values());
        }
        all.add(extra);
        return all;
    }

    private List<BrushStroke> fullSnapshotWithout(UUID removedId) {
        List<BrushStroke> all = new ArrayList<>();
        for (LinkedHashMap<UUID, BrushStroke> m : strokes.values()) {
            for (BrushStroke s : m.values()) {
                if (!s.id().equals(removedId)) {
                    all.add(s);
                }
            }
        }
        return all;
    }

    /** 迭代全部笔画（渲染器用） */
    public Iterable<BrushStroke> all() {
        List<BrushStroke> all = new ArrayList<>();
        for (LinkedHashMap<UUID, BrushStroke> m : strokes.values()) {
            all.addAll(m.values());
        }
        return all;
    }

    /** 清空内存（停服/切存档），不动磁盘 */
    public void release() {
        neighborhood = null;
        erased.clear();
        strokes.clear();
        totalSegments = 0;
        segmentsByOwner.clear();
        redoStacks.clear();
    }
}
