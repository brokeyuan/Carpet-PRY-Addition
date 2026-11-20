package me.primaryuan.carpet.util;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TptoPinyinTest {

    @Test
    void chineseNameProvidesFullPinyinInitialsAndSyllableStarts() {
        List<String> keys = TptoPinyin.keys("创造服");
        assertTrue(keys.contains("chuangzaofu"), keys::toString);
        assertTrue(keys.contains("czf"), keys::toString);
        assertTrue(keys.contains("zaofu"), keys::toString);
        assertTrue(keys.contains("fu"), keys::toString);
    }

    @Test
    void englishNameIsItsOwnKey() {
        List<String> keys = TptoPinyin.keys("Survival");
        assertTrue(keys.contains("survival"), keys::toString);
        assertTrue(keys.contains("s"), keys::toString);
    }

    @Test
    void mixedNameKeepsAsciiSegmentsAndChineseSyllables() {
        List<String> keys = TptoPinyin.keys("创造 Creative");
        assertTrue(keys.contains("chuangzaocreative"), keys::toString);
        assertTrue(keys.contains("czc"), keys::toString);
        assertTrue(keys.contains("creative"), keys::toString);
    }

    @Test
    void blankNameHasNoKeysAndCacheIsStable() {
        assertTrue(TptoPinyin.keys("").isEmpty());
        assertTrue(TptoPinyin.keys("   ").isEmpty());
        List<String> first = TptoPinyin.keys("创造");
        assertSame(first, TptoPinyin.keys("创造"));
        assertFalse(first.isEmpty());
    }
}
