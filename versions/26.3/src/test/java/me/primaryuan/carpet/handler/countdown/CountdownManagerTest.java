package me.primaryuan.carpet.handler.countdown;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CountdownManagerTest {
    @Test
    void idleAdjustmentsReportNoActiveTimer() {
        CountdownManager manager = CountdownManager.get();
        for (CountdownManager.Adjustment adjustment : CountdownManager.Adjustment.values()) {
            assertEquals(CountdownManager.AdjustmentResult.NO_ACTIVE,
                    manager.adjustTime(null, adjustment, 5), adjustment.name());
        }
    }
}
