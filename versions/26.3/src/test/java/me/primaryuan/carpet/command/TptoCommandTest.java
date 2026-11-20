package me.primaryuan.carpet.command;

import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import me.primaryuan.carpet.TptoConfigManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TptoCommand 纯解析：目标解码、display/alias 参数拆分、前缀匹配与补全插入展示名 */
class TptoCommandTest {

    @TempDir
    Path temp;

    // ===== 目标解析 =====

    @Test
    void targetParsing() {
        assertEquals("sc", TptoCommand.parseTarget("sc"));
        assertEquals("sc", TptoCommand.parseTarget("  sc  "));
        assertEquals("生存服", TptoCommand.parseTarget("生存服"));
        assertEquals("生存 服", TptoCommand.parseTarget("生存 服"));
        assertEquals("生存 服", TptoCommand.parseTarget("\"生存 服\""));
        assertEquals("sc", TptoCommand.parseTarget("\"sc\""));
        assertEquals("a\"b", TptoCommand.parseTarget("\"a\\\"b\""));
        assertNull(TptoCommand.parseTarget("\"生存 服"));
        assertNull(TptoCommand.parseTarget("\"a\" b"));
        assertEquals("", TptoCommand.parseTarget("   "));
    }

    // ===== display 参数拆分 =====

    @Test
    void displayArgsParsing() {
        TptoCommand.DisplayArgs full = TptoCommand.parseDisplayArgs("cz.example.com:25565 创造 服");
        assertEquals("cz.example.com:25565", full.address());
        assertEquals("创造 服", full.displayName());

        TptoCommand.DisplayArgs clear = TptoCommand.parseDisplayArgs("cz.example.com:25565");
        assertEquals("cz.example.com:25565", clear.address());
        assertNull(clear.displayName());

        assertNull(TptoCommand.parseDisplayArgs(""));
        assertNull(TptoCommand.parseDisplayArgs("   "));
        assertNull(TptoCommand.parseDisplayArgs(null));
    }

    // ===== alias 参数拆分 =====

    @Test
    void aliasArgsParsing() {
        TptoCommand.AliasArgs spaced = TptoCommand.parseAliasArgs("创造 服 creative");
        assertEquals("创造 服", spaced.target());
        assertEquals("creative", spaced.alias());

        TptoCommand.AliasArgs simple = TptoCommand.parseAliasArgs("cz.example.com:25565 cz");
        assertEquals("cz.example.com:25565", simple.target());
        assertEquals("cz", simple.alias());

        assertNull(TptoCommand.parseAliasArgs("creative"));
        assertNull(TptoCommand.parseAliasArgs(""));
        assertNull(TptoCommand.parseAliasArgs(null));
    }

    // ===== 前缀匹配：地址/展示名/标识/拼音 =====

    @Test
    void targetPrefixMatchingIncludesAddressDisplayAliasAndPinyin() {
        List<TptoConfigManager.ServerView> views = List.of(
                new TptoConfigManager.ServerView("cz.example.com:25565", "创造", "cz.example.com", 25565,
                        List.of("cz", "creative")),
                new TptoConfigManager.ServerView("survival.example.com:25566", "Survival", "survival.example.com",
                        25566, List.of("sv")));

        assertEquals(List.of("cz.example.com:25565"), addresses(TptoCommand.matchTargets("cz", views)));
        assertEquals(List.of("cz.example.com:25565"), addresses(TptoCommand.matchTargets("创造", views)));
        assertEquals(List.of("cz.example.com:25565"), addresses(TptoCommand.matchTargets("chu", views)));
        assertEquals(List.of("cz.example.com:25565"), addresses(TptoCommand.matchTargets("zao", views)));
        assertEquals(List.of("cz.example.com:25565"), addresses(TptoCommand.matchTargets("creat", views)));
        assertEquals(List.of("cz.example.com:25565"), addresses(TptoCommand.matchTargets("CREATIVE", views)));
        assertEquals(List.of("survival.example.com:25566"), addresses(TptoCommand.matchTargets("sur", views)));
        assertTrue(TptoCommand.matchTargets("x", views).isEmpty());
        assertEquals(2, TptoCommand.matchTargets("", views).size());
    }

    private static List<String> addresses(List<TptoConfigManager.ServerView> views) {
        return views.stream().map(TptoConfigManager.ServerView::address).toList();
    }

    // ===== 补全：插入展示名并保留命令前缀 =====

    @Test
    void suggestionsInsertDisplayNameAndKeepCommandPrefix() throws Exception {
        Path file = temp.resolve("tpto.json");
        seedStore(file);
        try {
            Method suggest = TptoCommand.class.getDeclaredMethod("suggestTargets",
                    com.mojang.brigadier.context.CommandContext.class, SuggestionsBuilder.class);
            suggest.setAccessible(true);

            String input = "/tpto 生";
            Suggestions suggestions = suggest(suggest, input);
            assertTrue(suggestions.getList().stream().anyMatch(s ->
                            s.apply(input).equals("/tpto 生存服")),
                    () -> "补全应插入展示名并保留命令前缀: " + suggestions.getList());

            String pinyin = "/tpto chu";
            Suggestions byPinyin = suggest(suggest, pinyin);
            assertTrue(byPinyin.getList().stream().anyMatch(s ->
                            s.apply(pinyin).equals("/tpto 创造")),
                    () -> "拼音前缀应补全到展示名: " + byPinyin.getList());

            String alias = "/tpto creat";
            Suggestions byAlias = suggest(suggest, alias);
            assertTrue(byAlias.getList().stream().anyMatch(s ->
                    s.apply(alias).equals("/tpto 创造")));
        } finally {
            cleanupStore();
        }
    }

    private static Suggestions suggest(Method method, String input) throws Exception {
        Object future = method.invoke(null, null, new SuggestionsBuilder(input, 6));
        return (Suggestions) ((java.util.concurrent.CompletableFuture<?>) future).get();
    }

    /** 借 STORE 单例注入临时路径并写入两台服务器，供补全快照使用 */
    private static void seedStore(Path file) throws Exception {
        TptoConfigManager.onServerClosed();
        Field storeField = TptoConfigManager.class.getDeclaredField("STORE");
        storeField.setAccessible(true);
        Object store = storeField.get(null);
        Field pathField = storeField.getType().getDeclaredField("testPath");
        pathField.setAccessible(true);
        pathField.set(store, file);

        assertEquals(TptoConfigManager.MutationStatus.OK,
                TptoConfigManager.addServer("a.example.com", 25565));
        assertEquals(TptoConfigManager.MutationStatus.OK,
                TptoConfigManager.setDisplayName("a.example.com:25565", "生存服"));
        assertEquals(TptoConfigManager.MutationStatus.OK,
                TptoConfigManager.addServer("cz.example.com", 25566));
        assertEquals(TptoConfigManager.MutationStatus.OK,
                TptoConfigManager.setDisplayName("cz.example.com:25566", "创造"));
        assertEquals(TptoConfigManager.MutationStatus.OK,
                TptoConfigManager.addAlias("cz.example.com:25566", "creative"));
        assertEquals(TptoConfigManager.MutationStatus.OK,
                TptoConfigManager.addAlias("cz.example.com:25566", "cz"));
    }

    private static void cleanupStore() throws Exception {
        Field storeField = TptoConfigManager.class.getDeclaredField("STORE");
        storeField.setAccessible(true);
        Object store = storeField.get(null);
        Field pathField = storeField.getType().getDeclaredField("testPath");
        pathField.setAccessible(true);
        pathField.set(store, null);
        TptoConfigManager.onServerClosed();
    }
}
