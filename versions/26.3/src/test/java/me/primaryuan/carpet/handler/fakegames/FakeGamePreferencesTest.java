package me.primaryuan.carpet.handler.fakegames;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 个人参数不做静默淘汰：大量玩家/游戏组合后仍能读回早期保存。 */
class FakeGamePreferencesTest {

    @Test
    void manyEntriesDoNotEvictEarlierPlayers() {
        UUID first = UUID.randomUUID();
        assertTrue(FakeGamePreferences.remember(first, GameType.CHARADES, "rounds", "8"));
        for (int i = 0; i < 400; i++) {
            UUID player = UUID.randomUUID();
            for (GameType type : GameType.values()) {
                if (type.settings().isEmpty()) {
                    continue;
                }
                GameType.Setting setting = type.settings().get(0);
                assertTrue(FakeGamePreferences.remember(player, type,
                                setting.key(), setting.def()),
                        type.id + "." + setting.key());
            }
        }
        assertEquals("8", FakeGamePreferences.load(first, GameType.CHARADES).get("rounds"),
                "早期保存不应被容量策略静默删除");
    }
}
