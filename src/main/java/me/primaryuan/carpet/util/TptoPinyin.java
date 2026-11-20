package me.primaryuan.carpet.util;

import net.sourceforge.pinyin4j.PinyinHelper;
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType;
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat;
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType;
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 展示名的拼音匹配键：全拼、首字母与任意音节起点。
 *
 * <p>例如“创造服”生成 `chuangzaofu`、`czf`、`zaofu`、`fu`；
 * 玩家输入 `chu`、`cz`、`zao` 或 `fu` 都能在前缀匹配中命中。
 * 多音字取首个读音作为主键，并把其余读音作为独立音节键加入（避免组合爆炸）。
 * 非中文连续字母/数字视为一个音节，空格与标点只作为分隔。
 */
public final class TptoPinyin {
    private static final HanyuPinyinOutputFormat FORMAT = createFormat();
    private static final Map<String, List<String>> CACHE = new ConcurrentHashMap<>();

    private TptoPinyin() {}

    /** 展示名的匹配键（已去重，小写）；空名返回空列表 */
    public static List<String> keys(String displayName) {
        if (displayName == null || displayName.isBlank()) {
            return List.of();
        }
        return CACHE.computeIfAbsent(displayName, TptoPinyin::buildKeys);
    }

    private static HanyuPinyinOutputFormat createFormat() {
        HanyuPinyinOutputFormat format = new HanyuPinyinOutputFormat();
        format.setCaseType(HanyuPinyinCaseType.LOWERCASE);
        format.setToneType(HanyuPinyinToneType.WITHOUT_TONE);
        format.setVCharType(HanyuPinyinVCharType.WITH_V);
        return format;
    }

    private static List<String> buildKeys(String displayName) {
        List<String> syllables = new ArrayList<>();
        Set<String> alternateReadings = new LinkedHashSet<>();
        StringBuilder ascii = new StringBuilder();

        for (int i = 0; i < displayName.length(); i++) {
            char c = displayName.charAt(i);
            if (Character.isLetterOrDigit(c) && c < 0x2E80) {
                ascii.append(Character.toLowerCase(c));
                continue;
            }
            flushAscii(ascii, syllables);
            if (c >= 0x2E80) {
                String primary = addChinese(c, syllables, alternateReadings);
                if (primary == null) {
                    // 无声调拼音不可用（生僻字等）：按原字符分组，至少保留可输入前缀
                    syllables.add(String.valueOf(Character.toLowerCase(c)));
                }
            }
        }
        flushAscii(ascii, syllables);

        Set<String> keys = new LinkedHashSet<>();
        if (!syllables.isEmpty()) {
            StringBuilder full = new StringBuilder();
            StringBuilder initials = new StringBuilder();
            for (String syllable : syllables) {
                full.append(syllable);
                initials.append(syllable.charAt(0));
            }
            keys.add(full.toString());
            keys.add(initials.toString());
            // 任意音节起点：zao / fu 等非首音节前缀也能命中
            for (int i = 1; i < syllables.size(); i++) {
                StringBuilder suffix = new StringBuilder();
                for (int j = i; j < syllables.size(); j++) {
                    suffix.append(syllables.get(j));
                }
                keys.add(suffix.toString());
            }
        }
        keys.addAll(alternateReadings);
        keys.remove("");
        return List.copyOf(keys);
    }

    private static void flushAscii(StringBuilder ascii, List<String> syllables) {
        if (ascii.length() > 0) {
            syllables.add(ascii.toString());
            ascii.setLength(0);
        }
    }

    /** 追加中文音节，返回主读音；拼音不可用时返回 null */
    private static String addChinese(char c, List<String> syllables, Set<String> alternateReadings) {
        String[] readings;
        try {
            readings = PinyinHelper.toHanyuPinyinStringArray(c, FORMAT);
        } catch (Exception e) {
            return null;
        }
        if (readings == null || readings.length == 0) {
            return null;
        }
        String primary = readings[0].toLowerCase(Locale.ROOT);
        syllables.add(primary);
        for (int i = 1; i < readings.length; i++) {
            alternateReadings.add(readings[i].toLowerCase(Locale.ROOT));
        }
        return primary;
    }
}
