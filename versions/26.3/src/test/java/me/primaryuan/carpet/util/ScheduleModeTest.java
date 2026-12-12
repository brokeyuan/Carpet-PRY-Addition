package me.primaryuan.carpet.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ScheduleModeTest {
    @Test
    void perTickMatchesEveryRateWithoutDrift() {
        for (int rate = 1; rate <= 20; rate++) {
            var schedule = new ScheduleMode.Schedule(ScheduleMode.PERTICK, rate, 0, 0);
            int attempts = 0;
            for (int tick = 1; tick <= 200; tick++) {
                if (schedule.due()) attempts++;
                assertEquals(tick * rate / 20, attempts, "rate=" + rate + ", tick=" + tick);
                assertFalse(schedule.finished(false));
            }
        }
    }

    @Test
    void schedulesHaveIndependentProgress() {
        var first = new ScheduleMode.Schedule(ScheduleMode.PERTICK, 19, 0, 0);
        assertFalse(first.due());
        var second = new ScheduleMode.Schedule(ScheduleMode.PERTICK, 19, 0, 0);
        assertTrue(first.due());
        assertFalse(second.due());
    }

    @Test
    void afterRetriesEmptyInventoryUntilSuccess() {
        var schedule = new ScheduleMode.Schedule(ScheduleMode.AFTER, 2, 0, 0);
        assertFalse(schedule.due());
        assertTrue(schedule.due());
        assertFalse(schedule.finished(false));
        assertTrue(schedule.due());
        assertTrue(schedule.finished(true));
    }

    @Test
    void continuousAndPaused() {
        var continuous = new ScheduleMode.Schedule(ScheduleMode.CONTINUOUS, 1, 0, 0);
        var paused = new ScheduleMode.Schedule(ScheduleMode.NONE, 1, 0, 0);
        for (int i = 0; i < 10; i++) {
            assertTrue(continuous.due());
            assertFalse(continuous.finished(true));
            assertFalse(paused.due());
        }
    }

    @Test
    void intervalIncludesInitialWait() {
        var schedule = new ScheduleMode.Schedule(ScheduleMode.INTERVAL, 40, 0, 0);
        for (int tick = 1; tick <= 120; tick++) {
            assertEquals(tick % 40 == 0, schedule.due());
            assertFalse(schedule.finished(true));
        }
    }

    @Test
    void randomlyHonorsMinimumFirstAndBoundsThereafter() {
        var schedule = new ScheduleMode.Schedule(ScheduleMode.RANDOMLY, 5, 5, 9);
        int last = 0;
        for (int tick = 1; tick <= 500; tick++) {
            assertTrue(tick - last <= 9);
            if (schedule.due()) {
                if (last == 0) assertEquals(5, tick);
                assertTrue(tick - last >= 5);
                last = tick;
            }
        }
    }

    @Test
    void randomlyAllowsEqualBounds() {
        var schedule = new ScheduleMode.Schedule(ScheduleMode.RANDOMLY, 7, 7, 7);
        for (int tick = 1; tick <= 35; tick++) assertEquals(tick % 7 == 0, schedule.due());
    }
}
