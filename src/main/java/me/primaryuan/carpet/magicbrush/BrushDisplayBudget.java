package me.primaryuan.carpet.magicbrush;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 显示缓存的纯预算逻辑：按距离回收、按距离优先创建。
 * 只操作键和距离，不接触作品数据；缓存驱逐不会删除任何笔画。
 */
public final class BrushDisplayBudget {

    public record Candidate(String key, double distanceSqr, boolean active) {
        public Candidate(String key, double distanceSqr) {
            this(key, distanceSqr, false);
        }
    }

    private BrushDisplayBudget() {}

    /**
     * 选择本批要回收的显示键：先回收超出退出距离的，再按由远到近补到 maxKeep。
     * 返回顺序为远到近，单批不超过 maxDiscard。
     */
    public static List<String> chooseDiscards(Map<String, Double> distanceSqrByKey, int maxKeep,
                                              double exitDistanceSqr, int maxDiscard) {
        if (distanceSqrByKey.isEmpty() || maxDiscard <= 0) {
            return List.of();
        }
        List<Map.Entry<String, Double>> entries = new ArrayList<>(distanceSqrByKey.entrySet());
        entries.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        LinkedHashSet<String> selected = new LinkedHashSet<>();
        for (Map.Entry<String, Double> entry : entries) {
            if (entry.getValue() > exitDistanceSqr) {
                selected.add(entry.getKey());
            }
        }
        int remaining = distanceSqrByKey.size() - selected.size();
        for (Map.Entry<String, Double> entry : entries) {
            if (remaining <= maxKeep || selected.size() >= maxDiscard) {
                break;
            }
            if (selected.add(entry.getKey())) {
                remaining--;
            }
        }
        List<String> result = new ArrayList<>(selected);
        if (result.size() > maxDiscard) {
            return List.copyOf(result.subList(0, maxDiscard));
        }
        return List.copyOf(result);
    }

    /** 按键前缀安全删除：消费值后由迭代器移除，不在 removeIf 谓词内改同一 map。 */
    public static <T> void removeByPrefix(Map<String, T> map, String prefix, Consumer<T> remover) {
        Iterator<Map.Entry<String, T>> iterator = map.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, T> entry = iterator.next();
            if (entry.getKey().startsWith(prefix)) {
                remover.accept(entry.getValue());
                iterator.remove();
            }
        }
    }

    /** 进入距离内的候选按由近到远排序，最多取 slots 个。 */
    public static List<Candidate> chooseCreates(Collection<Candidate> candidates, int slots,
                                                double enterDistanceSqr) {
        if (slots <= 0 || candidates.isEmpty()) {
            return List.of();
        }
        List<Candidate> inside = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (candidate.distanceSqr() <= enterDistanceSqr) {
                inside.add(candidate);
            }
        }
        inside.sort(Comparator.comparing(Candidate::active).reversed().thenComparingDouble(Candidate::distanceSqr));
        if (inside.size() <= slots) {
            return List.copyOf(inside);
        }
        return List.copyOf(inside.subList(0, slots));
    }

    /**
     * 普通创建名额：同时受固定缓存余量、显示总余量（静态跨度 + 活动段 + 笔尖 + 尾段）
     * 与每 tick 创建预算限制。尾段先占用的名额不会再被固定队列重复使用。
     */
    public static int regularCreationSlots(int staticRoom, int totalRoom, int perTickBudget) {
        return Math.max(0, Math.min(perTickBudget, Math.min(staticRoom, totalRoom)));
    }

    /**
     * 缓存已满时的替换候选：只接受会退休同笔旧显示的键（净实体数不增），
     * 按距离由近到远，最多 allowance 个。这样合并替换不会因为名额满而长期卡住，
     * 仍受调用方每 tick 的创建预算约束。
     */
    public static List<Candidate> chooseReplacements(Collection<Candidate> candidates,
                                                     Collection<String> replacementKeys,
                                                     int allowance, double enterDistanceSqr) {
        if (allowance <= 0 || candidates.isEmpty() || replacementKeys.isEmpty()) {
            return List.of();
        }
        List<Candidate> inside = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (candidate.distanceSqr() <= enterDistanceSqr && replacementKeys.contains(candidate.key())) {
                inside.add(candidate);
            }
        }
        inside.sort(Comparator.comparing(Candidate::active).reversed().thenComparingDouble(Candidate::distanceSqr));
        if (inside.size() <= allowance) {
            return List.copyOf(inside);
        }
        return List.copyOf(inside.subList(0, allowance));
    }
}
