package me.primaryuan.carpet.magicbrush;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 快捷调节的槽位方向判断：滚轮与数字键同包，1↔9 绕回取最短方向 */
class MagicBrushSlotDirectionTest {

    @Test
    void sameSlotIsNoOp() {
        assertEquals(0, MagicBrushManager.slotDirection(3, 3));
    }

    @Test
    void forwardScrollIncreases() {
        assertEquals(1, MagicBrushManager.slotDirection(4, 3));
        assertEquals(1, MagicBrushManager.slotDirection(0, 8), "8→9(0) 绕回向上");
    }

    @Test
    void backwardScrollDecreases() {
        assertEquals(-1, MagicBrushManager.slotDirection(2, 3));
        assertEquals(-1, MagicBrushManager.slotDirection(8, 0), "1(0)→9 绕回向下");
    }

    @Test
    void shortestWrapDirectionWins() {
        assertEquals(1, MagicBrushManager.slotDirection(3, 0), "0→4 之内按向上");
        assertEquals(-1, MagicBrushManager.slotDirection(0, 4), "4→9 之外按向下");
        assertEquals(1, MagicBrushManager.slotDirection(4, 0), "恰为半圈按向上");
        assertEquals(-1, MagicBrushManager.slotDirection(5, 0), "超过半圈按向下");
    }

    @Test
    void numberKeyJumpUsesActualSlotChange() {
        assertEquals(1, MagicBrushManager.slotDirection(6, 2), "数字键跳槽按实际变化取方向");
        assertEquals(-1, MagicBrushManager.slotDirection(1, 4), "4→1 绕回向下");
    }
}
