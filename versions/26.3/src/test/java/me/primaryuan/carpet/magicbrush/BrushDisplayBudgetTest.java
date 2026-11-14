package me.primaryuan.carpet.magicbrush;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** R07：显示缓存预算的纯逻辑：超限驱逐远处、接近后按距离恢复 */
class BrushDisplayBudgetTest {

    @Test
    void discardsFarDisplaysFirstAndRespectsBatchLimit() {
        Map<String, Double> distances = new LinkedHashMap<>();
        for (int i = 0; i < 10; i++) {
            distances.put("k" + i, (double) i * 100.0);
        }
        List<String> discards = BrushDisplayBudget.chooseDiscards(distances, 4,
                80.0 * 80.0, 128);
        assertEquals(6, discards.size());
        assertEquals(List.of("k9", "k8", "k7", "k6", "k5", "k4"), discards,
                "应先驱逐超出退出距离且最远的显示");
    }

    @Test
    void batchDiscardIsBounded() {
        Map<String, Double> distances = new LinkedHashMap<>();
        for (int i = 0; i < 10; i++) {
            distances.put("k" + i, (double) i * 100.0);
        }
        assertEquals(2, BrushDisplayBudget.chooseDiscards(distances, 1, 1.0, 2).size());
    }

    @Test
    void createsNearestCandidatesOnly() {
        List<BrushDisplayBudget.Candidate> candidates = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            candidates.add(new BrushDisplayBudget.Candidate("k" + i, (double) i * 10.0));
        }
        List<BrushDisplayBudget.Candidate> chosen = BrushDisplayBudget.chooseCreates(candidates, 4,
                64.0 * 64.0);
        assertEquals(List.of("k0", "k1", "k2", "k3"),
                chosen.stream().map(BrushDisplayBudget.Candidate::key).toList());
    }

    /** R03：按键前缀删除不触发 ConcurrentModificationException，且只删目标笔 */
    @Test
    void prefixRemovalIsSafeAndScoped() {
        Map<String, List<String>> map = new HashMap<>();
        map.put("a:0", List.of("a0"));
        map.put("a:1", List.of("a1"));
        map.put("b:0", List.of("b0"));
        List<String> removed = new ArrayList<>();
        BrushDisplayBudget.removeByPrefix(map, "a:", removed::addAll);
        assertEquals(2, removed.size());
        assertEquals(1, map.size());
        assertTrue(map.containsKey("b:0"));
    }

    /** 普通创建名额同时受固定缓存余量、显示总余量与每 tick 预算限制 */
    @Test
    void regularSlotsRespectStaticAndTotalRoom() {
        assertEquals(64, BrushDisplayBudget.regularCreationSlots(100, 200, 64));
        assertEquals(30, BrushDisplayBudget.regularCreationSlots(30, 200, 64));
        assertEquals(10, BrushDisplayBudget.regularCreationSlots(100, 10, 64));
        assertEquals(0, BrushDisplayBudget.regularCreationSlots(100, 0, 64),
                "尾段/活动显示占满总数时不得继续创建");
        assertEquals(0, BrushDisplayBudget.regularCreationSlots(0, 100, 64));
        assertEquals(0, BrushDisplayBudget.regularCreationSlots(-5, 100, 64));
    }

    /** 缓存满时替换候选仍可落地：只取会退休旧显示的键，按距离与额度限制 */
    @Test
    void replacementsBypassFullCacheButStayBounded() {
        List<BrushDisplayBudget.Candidate> candidates = List.of(
                new BrushDisplayBudget.Candidate("new:0", 4.0),
                new BrushDisplayBudget.Candidate("other:1", 1.0),
                new BrushDisplayBudget.Candidate("far:2", 90.0 * 90.0));
        List<BrushDisplayBudget.Candidate> chosen = BrushDisplayBudget.chooseReplacements(
                candidates, java.util.Set.of("new:0", "far:2"), 1, 64.0 * 64.0);
        assertEquals(List.of("new:0"), chosen.stream()
                        .map(BrushDisplayBudget.Candidate::key).toList(),
                "只放行会退休旧显示的候选，并受额度与进入距离限制");
        assertTrue(BrushDisplayBudget.chooseReplacements(candidates,
                java.util.Set.of("new:0"), 0, 64.0 * 64.0).isEmpty(), "创建预算用尽时不得放行");
    }

    @Test
    void evictedDisplaysCanBeRestoredAfterApproach() {
        Map<String, Double> distances = new LinkedHashMap<>();
        distances.put("near-a", 4.0);
        distances.put("near-b", 9.0);
        distances.put("far-a", 90.0 * 90.0);
        distances.put("far-b", 100.0 * 100.0);
        List<String> evicted = BrushDisplayBudget.chooseDiscards(distances, 2,
                80.0 * 80.0, 128);
        assertEquals(List.of("far-b", "far-a"), evicted);
        // 数据仍在仓库；玩家接近后这些键重新进入创建候选
        List<BrushDisplayBudget.Candidate> candidates = List.of(
                new BrushDisplayBudget.Candidate("far-a", 25.0),
                new BrushDisplayBudget.Candidate("far-b", 36.0));
        List<BrushDisplayBudget.Candidate> restored = BrushDisplayBudget.chooseCreates(candidates,
                2, 64.0 * 64.0);
        assertEquals(2, restored.size());
        assertTrue(restored.stream().anyMatch(c -> c.key().equals("far-a")));
    }
}
