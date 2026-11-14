package me.primaryuan.carpet.handler.fakegames;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 统一场地模型：圆形、矩形、三维空域与无场地的判定边界。 */
class GameAreaTest {

    @Test
    void circleUsesHorizontalRadiusOnly() {
        GameArea area = GameArea.circle(0.5, 0.5, 10, -60, 300);
        assertTrue(area.contains(0.5, 200, 0.5));
        assertTrue(area.contains(10.4, -100, 0.5));
        assertFalse(area.contains(10.6, 64, 0.5));
        assertFalse(area.contains(-10, 64, 0.5));
    }

    @Test
    void boxAddsVerticalLimit() {
        GameArea area = GameArea.box(0.5, 0.5, 10, 60, 80);
        assertTrue(area.contains(0.5, 70, 0.5));
        assertFalse(area.contains(0.5, 59, 0.5));
        assertFalse(area.contains(0.5, 81, 0.5));
    }

    @Test
    void rectUsesBlockAlignedEdges() {
        GameArea area = GameArea.rect(0.5, 0.5, 20, 10, 60, 80);
        assertTrue(area.contains(0.5, 64, 0.5));
        assertTrue(area.contains(10.9, 64, 0.5));
        assertFalse(area.contains(11.0, 64, 0.5));
        assertTrue(area.contains(0.5, 64, 5.9));
        assertFalse(area.contains(0.5, 64, 6.0));
    }

    @Test
    void noneAcceptsEveryPosition() {
        GameArea area = GameArea.none();
        assertTrue(area.contains(1000, -1000, 1000));
        assertFalse(area.finite());
    }

    @Test
    void marginReportsDistanceToNearestEdge() {
        GameArea area = GameArea.rect(0.5, 0.5, 10, 10, 60, 80);
        assertTrue(area.horizontalMargin(0.5, 0.5) > 4.0);
        assertTrue(area.horizontalMargin(5.5, 0.5) <= 1.0);
        assertTrue(GameArea.none().horizontalMargin(0, 0) > 1.0E9);
    }
}
