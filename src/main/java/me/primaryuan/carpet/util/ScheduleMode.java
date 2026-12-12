package me.primaryuan.carpet.util;

import java.util.concurrent.ThreadLocalRandom;

/**
 * tick 调度模式与下一次触发延迟的统一计算。
 *
 * {@link DropSlotScheduler}（假人丢物品）与 {@link SendtoLinkManager}（假人背包链接转移）
 * 共用同一套调度语义：模式枚举与触发后的延迟计算在此统一维护，
 * 两个调度器只需实现"触发时做什么"。
 */
public enum ScheduleMode {
    /** 有任务/链接但暂停，不自动触发 */
    NONE,
    /** 每 tick 触发一次 */
    CONTINUOUS,
    /** 每 interval tick 触发一次 */
    INTERVAL,
    /** 延迟 interval tick 后触发一次，成功后结束（由调用方移除任务或转 NONE） */
    AFTER,
    /** 固定频率（每 20 tick 尝试 times 次） */
    PERTICK,
    /** 随机 min~max tick 触发一次 */
    RANDOMLY;

    /** 每个任务独立保存进度。切换模式时创建新进度，暂停规则时停止推进。 */
    static final class Schedule {
        private final ScheduleMode mode;
        private final int intervalOrRate;
        private final int min;
        private final int max;
        private int remaining;
        private int phase;

        Schedule(ScheduleMode mode, int intervalOrRate, int min, int max) {
            this.mode = mode;
            this.intervalOrRate = intervalOrRate;
            this.min = min;
            this.max = max;
            remaining = switch (mode) {
                case RANDOMLY -> min;
                case INTERVAL, AFTER -> intervalOrRate;
                default -> 1;
            };
        }

        boolean paused() {
            return mode == NONE;
        }

        boolean due() {
            if (paused()) return false;
            if (mode == PERTICK) {
                // 保留未满一次的余量，避免 19 次/20 tick 被取整为每 2 tick 一次。
                phase += intervalOrRate;
                if (phase < 20) return false;
                phase -= 20;
                return true;
            }
            if (--remaining > 0) return false;
            remaining = switch (mode) {
                case INTERVAL -> intervalOrRate;
                case RANDOMLY -> ThreadLocalRandom.current().nextInt(max - min + 1) + min;
                default -> 1;
            };
            return true;
        }

        boolean finished(boolean success) {
            return mode == AFTER && success;
        }
    }
}
