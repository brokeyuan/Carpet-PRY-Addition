package me.primaryuan.carpet;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link TptoConfigManager} 的 v4 地址主键契约：地址唯一、展示名可选、标识多个、
 * v1/v2/v3 迁移、候选写入、失败保留与写保护。磁盘流使用临时目录，不触碰 fabric loader。
 */
class TptoConfigManagerTest {

    @TempDir
    Path temp;

    private static final String HOST = "survival.example.com";

    private static TptoConfigManager.TptoStore newStore(Path file) {
        TptoConfigManager.TptoStore store = new TptoConfigManager.TptoStore();
        store.testPath = file;
        return store;
    }

    private static TptoConfigManager.TptoStore newStoreWriteFails(Path file) {
        TptoConfigManager.TptoStore store = new TptoConfigManager.TptoStore() {
            @Override
            protected boolean writeFileAtomic(Path file, JsonObject root) {
                return false;
            }
        };
        store.testPath = file;
        return store;
    }

    private static TptoConfigManager.TptoStore newStoreBackupFails(Path file) {
        TptoConfigManager.TptoStore store = new TptoConfigManager.TptoStore() {
            @Override
            protected boolean backupOriginalFile(String label) {
                return false;
            }
        };
        store.testPath = file;
        return store;
    }

    private static JsonObject serverJson(String host, int port, String displayName, String... aliases) {
        JsonObject obj = new JsonObject();
        obj.addProperty("host", host);
        obj.addProperty("port", port);
        if (displayName != null) {
            obj.addProperty("displayName", displayName);
        }
        if (aliases.length > 0) {
            JsonArray array = new JsonArray();
            for (String alias : aliases) {
                array.add(alias);
            }
            obj.add("aliases", array);
        }
        return obj;
    }

    private static JsonObject v4Data(JsonObject... servers) {
        JsonObject data = new JsonObject();
        JsonArray array = new JsonArray();
        for (JsonObject server : servers) {
            array.add(server);
        }
        data.add("servers", array);
        return data;
    }

    private static JsonObject envelope(int version, JsonObject data) {
        JsonObject root = new JsonObject();
        root.addProperty("version", version);
        root.add("data", data);
        return root;
    }

    private static void write(Path file, String content) throws IOException {
        Files.writeString(file, content);
    }

    private static JsonObject readRoot(Path file) throws IOException {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }

    private static List<Path> backups(Path dir) throws IOException {
        try (Stream<Path> list = Files.list(dir)) {
            return list.filter(p -> p.getFileName().toString().endsWith(".bak")).toList();
        }
    }

    private static int count(TptoConfigManager.TptoStore store) {
        return store.size();
    }

    // ===== v4 round-trip =====

    @Test
    void v4RoundTripKeepsOrderAndOmitsEmptyFields() throws IOException {
        Path file = temp.resolve("tpto.json");
        write(file, envelope(4, v4Data(
                serverJson("cz.example.com", 25565, "创造", "cz", "creative"),
                serverJson(HOST, 25566, null))).toString());

        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();

        assertEquals(2, count(store));
        List<TptoConfigManager.ServerView> views = store.views();
        assertEquals("cz.example.com:25565", views.get(0).address());
        assertEquals("创造", views.get(0).displayName());
        assertEquals(List.of("cz", "creative"), views.get(0).aliases());
        assertEquals(HOST + ":25566", views.get(1).address());
        assertEquals(HOST + ":25566", views.get(1).displayName());
        assertTrue(views.get(1).aliases().isEmpty());

        JsonArray out = store.collectData().getAsJsonArray("servers");
        assertEquals(2, out.size());
        assertFalse(out.get(1).getAsJsonObject().has("displayName"));
        assertFalse(out.get(1).getAsJsonObject().has("aliases"));
        assertEquals("创造", out.get(0).getAsJsonObject().get("displayName").getAsString());
    }

    @Test
    void displayClearFallsBackToAddress() throws IOException {
        Path file = temp.resolve("tpto.json");
        write(file, envelope(4, v4Data(serverJson(HOST, 25565, "生存服"))).toString());
        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();

        assertEquals(TptoConfigManager.MutationStatus.OK,
                store.setDisplay(HOST + ":25565", null));
        assertEquals(HOST + ":25565", store.views().get(0).displayName());
        assertNull(store.resolve(HOST + ":25565").entry().displayName());
    }

    // ===== v3 migration =====

    @Test
    void v3MigrationTurnsIdIntoAliasAndKeepsDisplayName() throws IOException {
        Path file = temp.resolve("tpto.json");
        String json = "{\"version\":3,\"data\":{\"servers\":{"
                + "\"cz\":{\"host\":\"cz.example.com\",\"port\":25565,\"displayName\":\"创造\"},"
                + "\"survival\":{\"host\":\"" + HOST + "\",\"port\":25566}}}}";
        write(file, json);
        byte[] before = Files.readAllBytes(file);

        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();

        assertEquals(2, count(store));
        assertEquals("创造", store.views().get(0).displayName());
        assertEquals(List.of("cz"), store.views().get(0).aliases());
        assertEquals(HOST + ":25566", store.views().get(1).displayName());
        assertEquals(List.of("survival"), store.views().get(1).aliases());

        assertEquals("cz.example.com:25565", store.resolve("cz").address());
        assertEquals("cz.example.com:25565", store.resolve("创造").address());
        assertEquals(HOST + ":25566", store.resolve("survival").address());
        assertArrayEquals(before, Files.readAllBytes(file));

        assertEquals(TptoConfigManager.MutationStatus.OK, store.insert("extra.example.com", 25560));
        assertEquals(4, readRoot(file).get("version").getAsInt());
        assertEquals(1, backups(temp).size());
        assertEquals(TptoConfigManager.MutationStatus.OK, store.insert("third.example.com", 25561));
        assertEquals(1, backups(temp).size());
    }

    @Test
    void v3IdEqualToDisplayDoesNotCreateDuplicateAlias() throws IOException {
        Path file = temp.resolve("tpto.json");
        write(file, "{\"version\":3,\"data\":{\"servers\":{\"line\":{"
                + "\"host\":\"" + HOST + "\",\"port\":25565,\"displayName\":\"line\"}}}}");
        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();

        assertEquals(1, count(store));
        assertTrue(store.views().get(0).aliases().isEmpty());
        assertEquals(HOST + ":25565", store.resolve("line").address());
    }

    @Test
    void v3InvalidDisplayNamesRejectMigrationBeforeV4Write() throws IOException {
        Path file = temp.resolve("tpto.json");
        JsonObject servers = new JsonObject();
        JsonObject data = new JsonObject();
        data.add("servers", servers);

        for (String display : List.of("x".repeat(65), "bad\"name", "bad\u0001name")) {
            servers.add("legacy", serverJson(HOST, 25565, display));
            write(file, envelope(3, data).toString());
            byte[] before = Files.readAllBytes(file);

            TptoConfigManager.TptoStore store = newStore(file);
            store.loadInitial();

            assertEquals(0, count(store));
            assertEquals(TptoConfigManager.ReloadResult.Status.INVALID, store.reloadFromDisk().status());
            assertEquals(TptoConfigManager.MutationStatus.WRITE_PROTECTED, store.insert(HOST, 25566));
            assertEquals(3, readRoot(file).get("version").getAsInt());
            assertArrayEquals(before, Files.readAllBytes(file));
            assertEquals(0, backups(temp).size());
        }
    }

    @Test
    void v3DisplayNameEquivalentToAnotherAddressRejectsMigration() throws IOException {
        Path file = temp.resolve("tpto.json");
        JsonObject servers = new JsonObject();
        servers.add("first", serverJson("a.example.com", 25565, HOST + ":025566"));
        servers.add("second", serverJson(HOST, 25566, null));
        JsonObject data = new JsonObject();
        data.add("servers", servers);
        write(file, envelope(3, data).toString());
        byte[] before = Files.readAllBytes(file);

        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();

        assertEquals(0, count(store));
        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID, store.reloadFromDisk().status());
        assertEquals(TptoConfigManager.MutationStatus.WRITE_PROTECTED, store.insert(HOST, 25567));
        assertEquals(3, readRoot(file).get("version").getAsInt());
        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(0, backups(temp).size());
    }

    @Test
    void v3DuplicateAddressMergesAliasesAndRejectsDisplayConflict() throws IOException {
        Path file = temp.resolve("tpto.json");
        write(file, "{\"version\":3,\"data\":{\"servers\":{"
                + "\"cz\":{\"host\":\"" + HOST + "\",\"port\":25565,\"displayName\":\"创造\"},"
                + "\"create\":{\"host\":\"" + HOST + "\",\"port\":25565}}}}");
        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();
        assertEquals(1, count(store));
        assertEquals(List.of("cz", "create"), store.views().get(0).aliases());

        write(file, "{\"version\":3,\"data\":{\"servers\":{"
                + "\"a\":{\"host\":\"" + HOST + "\",\"port\":25565,\"displayName\":\"创造\"},"
                + "\"b\":{\"host\":\"" + HOST + "\",\"port\":25565,\"displayName\":\"生存\"}}}}");
        TptoConfigManager.TptoStore conflict = newStore(file);
        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID, conflict.reloadFromDisk().status());
    }

    // ===== v1/v2 migration =====

    @Test
    void v1MigratesToAddressEntryAndBacksUpBeforeFirstWrite() throws IOException {
        Path file = temp.resolve("tpto.json");
        write(file, "{\"version\":1,\"data\":{\"servers\":{\"main\":{"
                + "\"host\":\"primaryuan.top\",\"port\":25565,\"displayName\":\"主服\"}}}}");
        byte[] before = Files.readAllBytes(file);

        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();
        assertEquals(1, count(store));
        TptoConfigManager.ServerView view = store.views().get(0);
        assertEquals("primaryuan.top:25565", view.address());
        assertEquals("主服", view.displayName());
        assertEquals(List.of("main"), view.aliases());
        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(0, backups(temp).size());
        assertEquals(TptoConfigManager.ReloadResult.Status.OK, store.reloadFromDisk().status());

        assertEquals(TptoConfigManager.MutationStatus.OK, store.insert(HOST, 25566));
        assertEquals(4, readRoot(file).get("version").getAsInt());
        List<Path> bak = backups(temp);
        assertEquals(1, bak.size());
        assertArrayEquals(before, Files.readAllBytes(bak.get(0)));
        assertEquals(TptoConfigManager.MutationStatus.OK, store.insert("c.example.com", 25567));
        assertEquals(1, backups(temp).size());
    }

    @Test
    void v2MigratesDefaultLineAndDropsPlayerLines() throws IOException {
        Path file = temp.resolve("tpto.json");
        write(file, "{\"version\":2,\"data\":{\"servers\":{\"main\":{"
                + "\"port\":25565,\"displayName\":\"主服\",\"defaultLine\":\"线路1\","
                + "\"lines\":{\"线路1\":{\"host\":\"primaryuan.top\"},\"BGP\":{\"host\":\"bgp.primaryuan.top\"}}},"
                + "\"survival\":{\"port\":25566,\"lines\":{\"默认\":{\"host\":\"" + HOST + "\"}}}},"
                + "\"playerLines\":{\"Steve\":\"BGP\"}}}");
        byte[] before = Files.readAllBytes(file);

        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();

        assertEquals(2, count(store));
        assertEquals("primaryuan.top:25565", store.views().get(0).address());
        assertEquals(List.of("main"), store.views().get(0).aliases());
        assertEquals(HOST + ":25566", store.views().get(1).address());
        assertArrayEquals(before, Files.readAllBytes(file));

        assertEquals(TptoConfigManager.MutationStatus.OK, store.insert("lobby.example.com", 25560));
        List<Path> bak = backups(temp);
        assertEquals(1, bak.size());
        assertArrayEquals(before, Files.readAllBytes(bak.get(0)));
        JsonObject out = readRoot(file);
        assertEquals(4, out.get("version").getAsInt());
        assertEquals(3, out.getAsJsonObject("data").getAsJsonArray("servers").size());
        assertFalse(out.getAsJsonObject("data").has("playerLines"));
    }

    @Test
    void v2InvalidDefaultLineFallsBackToFirstEntry() throws IOException {
        Path file = temp.resolve("tpto.json");
        write(file, "{\"version\":2,\"data\":{\"servers\":{\"main\":{"
                + "\"port\":25565,\"defaultLine\":\"不存在\","
                + "\"lines\":{\"A\":{\"host\":\"a.example.com\"},\"B\":{\"host\":\"b.example.com\"}}}}}}");

        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();

        assertEquals("a.example.com:25565", store.views().get(0).address());
    }

    @Test
    void v2WithoutValidLinesFailsWholeLoad() throws IOException {
        Path file = temp.resolve("tpto.json");
        write(file, "{\"version\":2,\"data\":{\"servers\":{\"main\":{"
                + "\"port\":25565,\"lines\":{\"A\":{\"host\":\"\"}}},"
                + "\"good\":{\"port\":25566,\"lines\":{\"默认\":{\"host\":\"a.example.com\"}}}}}}");

        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();

        assertEquals(0, count(store));
        assertEquals(TptoConfigManager.MutationStatus.WRITE_PROTECTED, store.insert(HOST, 1));
    }

    // ===== v4 strict validation =====

    private static TptoConfigManager.ReloadResult reloadOf(Path file, String content) throws IOException {
        write(file, content);
        TptoConfigManager.TptoStore store = newStore(file);
        return store.reloadFromDisk();
    }

    @Test
    void strictRejections() throws IOException {
        Path file = temp.resolve("tpto.json");
        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID,
                reloadOf(file, envelope(4, new JsonObject()).toString()).status());

        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID,
                reloadOf(file, "{\"version\":4,\"data\":{\"servers\":{\"a\":{\"host\":\"" + HOST
                        + "\",\"port\":25565}}}}").status());

        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID,
                reloadOf(file, "{\"version\":4,\"data\":{\"servers\":[{\"host\":\"" + HOST
                        + "\",\"port\":\"25565\"}]}}").status());

        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID,
                reloadOf(file, "{\"version\":4,\"data\":{\"servers\":[{\"host\":\"" + HOST
                        + "\",\"port\":4294992861}]}}").status());

        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID,
                reloadOf(file, "{\"version\":4,\"data\":{\"servers\":[{\"host\":\" \",\"port\":25565}]}}")
                        .status());

        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID,
                reloadOf(file, "{\"version\":4,\"data\":{\"servers\":[{\"host\":\"" + HOST
                        + "\",\"port\":25565,\"displayName\":5}]}}").status());

        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID,
                reloadOf(file, "{\"version\":4,\"data\":{\"servers\":[{\"host\":\"" + HOST
                        + "\",\"port\":25565,\"aliases\":[\"中文\"]}]}}").status());

        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID,
                reloadOf(file, "{\"version\":4,\"data\":{\"servers\":[{\"host\":\"" + HOST
                        + "\",\"port\":25565},{\"host\":\"" + HOST + "\",\"port\":25565}]}}").status());

        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID,
                reloadOf(file, "{\"version\":4,\"data\":{\"servers\":["
                        + "{\"host\":\"a.example.com\",\"port\":25565,\"displayName\":\"生存\"},"
                        + "{\"host\":\"b.example.com\",\"port\":25566,\"displayName\":\"生存\"}]}}").status());

        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID,
                reloadOf(file, "{\"version\":4,\"data\":{\"servers\":["
                        + "{\"host\":\"a.example.com\",\"port\":25565,\"aliases\":[\"sc\"]},"
                        + "{\"host\":\"b.example.com\",\"port\":25566,\"displayName\":\"SC\"}]}}").status());

        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID,
                reloadOf(file, "{\"version\":4,\"data\":{\"servers\":[],\"playerLines\":{}}}").status());

        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID,
                reloadOf(file, "{\"version\":3,\"data\":{\"servers\":{},\"playerLines\":{}}}").status());
    }

    // ===== mutations =====

    @Test
    void mutationsEnforceUniqueNamesAndAliases() {
        Path file = temp.resolve("tpto.json");
        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();

        assertEquals(TptoConfigManager.MutationStatus.OK, store.insert("a.example.com", 25565));
        assertEquals(TptoConfigManager.MutationStatus.DUPLICATE_ADDRESS,
                store.insert("a.example.com", 25565));
        assertEquals(TptoConfigManager.MutationStatus.OK,
                store.setDisplay("a.example.com:25565", "创造"));
        assertEquals(TptoConfigManager.MutationStatus.OK,
                store.setDisplay("创造", "创造服"));
        assertEquals(TptoConfigManager.MutationStatus.OK,
                store.addAlias("创造服", "creative"));
        assertEquals(TptoConfigManager.MutationStatus.OK,
                store.addAlias("创造服", "cz"));

        assertEquals(TptoConfigManager.MutationStatus.ALIAS_EXISTS,
                store.addAlias("创造服", "CZ"));
        assertEquals(TptoConfigManager.MutationStatus.INVALID_ALIAS,
                store.addAlias("创造服", "中文"));

        assertEquals(TptoConfigManager.MutationStatus.OK, store.insert("b.example.com", 25566));
        assertEquals(TptoConfigManager.MutationStatus.DISPLAY_CONFLICT,
                store.setDisplay("b.example.com:25566", "creative"));
        assertEquals(TptoConfigManager.MutationStatus.ALIAS_CONFLICT,
                store.addAlias("b.example.com:25566", "cz"));

        assertEquals(TptoConfigManager.MutationStatus.OK,
                store.removeAlias("创造服", "cz"));
        assertEquals(TptoConfigManager.MutationStatus.ALIAS_NOT_FOUND,
                store.removeAlias("创造服", "cz"));
        assertEquals(TptoConfigManager.MutationStatus.OK, store.addAlias("创造服", "cz"));

        assertEquals("a.example.com:25565", store.resolve("cz").address());
        assertEquals("a.example.com:25565", store.resolve("creative").address());
        assertEquals("a.example.com:25565", store.resolve("创造服").address());
        assertEquals("a.example.com:25565", store.resolve("a.example.com:25565").address());

        assertEquals(TptoConfigManager.MutationStatus.OK, store.delete("cz"));
        assertEquals(1, count(store));
        assertEquals(TptoConfigManager.MutationStatus.NOT_FOUND, store.delete("cz"));
    }

    @Test
    void startupWithoutFileStartsEmptyAndWritable() {
        TptoConfigManager.TptoStore store = newStore(temp.resolve("tpto.json"));
        store.loadInitial();
        assertEquals(0, count(store));
        assertFalse(Files.exists(temp.resolve("tpto.json")));
        assertEquals(TptoConfigManager.MutationStatus.OK, store.insert(HOST, 25565));
        assertEquals(1, count(store));
    }

    @Test
    void addingAddressUsedAsDisplayNamePreservesReloadableList() throws IOException {
        Path file = temp.resolve("tpto.json");
        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();
        String originalAddress = HOST + ":25565";
        assertEquals(TptoConfigManager.MutationStatus.OK, store.insert(HOST, 25565));

        for (String display : List.of("I.Example.com:25565", "I.Example.com:025565", "İ.Example.com:25565")) {
            assertEquals(TptoConfigManager.MutationStatus.OK, store.setDisplay(originalAddress, display));
            byte[] before = Files.readAllBytes(file);

            assertEquals(TptoConfigManager.MutationStatus.ADDRESS_DISPLAY_CONFLICT,
                    store.insert("i.example.com", 25565));
            assertEquals(originalAddress, store.resolve(display).address());
            assertArrayEquals(before, Files.readAllBytes(file));
            assertEquals(TptoConfigManager.ReloadResult.Status.OK, store.reloadFromDisk().status());
            TptoConfigManager.TptoStore restarted = newStore(file);
            restarted.loadInitial();
            assertEquals(1, count(restarted));
            assertEquals(originalAddress, restarted.resolve(display).address());
        }
    }

    @Test
    void settingAddressEquivalentDisplayNameIsRejectedOnMutationAndReload() throws IOException {
        Path file = temp.resolve("tpto.json");
        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();
        String originalAddress = HOST + ":25565";
        String display = "I.Example.com:025565";

        assertEquals(TptoConfigManager.MutationStatus.OK, store.insert(HOST, 25565));
        assertEquals(TptoConfigManager.MutationStatus.OK, store.insert("i.example.com", 25565));
        byte[] before = Files.readAllBytes(file);
        assertEquals(TptoConfigManager.MutationStatus.DISPLAY_CONFLICT, store.setDisplay(originalAddress, display));
        assertArrayEquals(before, Files.readAllBytes(file));

        write(file, envelope(4, v4Data(
                serverJson(HOST, 25565, display),
                serverJson("i.example.com", 25565, null))).toString());
        byte[] conflicting = Files.readAllBytes(file);
        assertEquals(TptoConfigManager.ReloadResult.Status.INVALID, store.reloadFromDisk().status());
        assertEquals(2, count(store));
        assertEquals(TptoConfigManager.MutationStatus.WRITE_PROTECTED, store.insert(HOST, 25566));
        assertArrayEquals(conflicting, Files.readAllBytes(file));
    }

    // ===== bad files / reload / future version =====

    @Test
    void futureVersionIsReadOnly() throws IOException {
        Path file = temp.resolve("tpto.json");
        write(file, envelope(5, v4Data(serverJson(HOST, 25565, "生存服"))).toString());
        byte[] before = Files.readAllBytes(file);
        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();
        assertEquals(0, count(store));
        assertEquals(TptoConfigManager.MutationStatus.WRITE_PROTECTED, store.insert(HOST, 25566));
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void oversizedVersionKeepsActiveListAndFileWriteProtected() throws IOException {
        Path file = temp.resolve("tpto.json");
        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();
        assertEquals(TptoConfigManager.MutationStatus.OK, store.insert(HOST, 25565));

        write(file, "{\"version\":4294967300,\"data\":{\"servers\":[]}}");
        byte[] before = Files.readAllBytes(file);
        assertEquals(TptoConfigManager.ReloadResult.Status.FUTURE_VERSION, store.reloadFromDisk().status());
        assertEquals(1, count(store));
        assertEquals(TptoConfigManager.MutationStatus.WRITE_PROTECTED, store.insert(HOST, 25566));
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void nonIntegerAndNegativeVersionsKeepExistingFile() throws IOException {
        Path file = temp.resolve("tpto.json");
        for (String version : List.of("0", "-1", "4.5", "\"4\"")) {
            write(file, "{\"version\":" + version + ",\"data\":{\"servers\":[]}}");
            byte[] before = Files.readAllBytes(file);
            TptoConfigManager.TptoStore store = newStore(file);
            assertEquals(TptoConfigManager.ReloadResult.Status.INVALID, store.reloadFromDisk().status());
            assertEquals(TptoConfigManager.MutationStatus.WRITE_PROTECTED, store.insert(HOST, 25565));
            assertArrayEquals(before, Files.readAllBytes(file));
        }
    }

    @Test
    void badJsonAtStartupKeepsEmptyListAndBlocksWrites() throws IOException {
        Path file = temp.resolve("tpto.json");
        write(file, "{oops");
        byte[] before = Files.readAllBytes(file);
        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();
        assertEquals(0, count(store));
        assertEquals(TptoConfigManager.MutationStatus.WRITE_PROTECTED, store.insert(HOST, 1));
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void failedReloadKeepsListAndBlocksWritesUntilFixed() throws IOException {
        Path file = temp.resolve("tpto.json");
        write(file, envelope(4, v4Data(serverJson(HOST, 25565, "生存服"))).toString());
        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();
        assertEquals(1, count(store));

        write(file, "{oops");
        assertEquals(TptoConfigManager.ReloadResult.Status.READ_FAILED, store.reloadFromDisk().status());
        assertEquals(1, count(store));
        assertEquals(TptoConfigManager.MutationStatus.WRITE_PROTECTED, store.insert(HOST, 1));

        write(file, envelope(4, v4Data(serverJson(HOST, 25565, "生存服"),
                serverJson("x.example.com", 2, null))).toString());
        assertEquals(TptoConfigManager.ReloadResult.Status.OK, store.reloadFromDisk().status());
        assertEquals(TptoConfigManager.MutationStatus.OK, store.insert("y.example.com", 3));
        assertEquals(3, count(store));
    }

    @Test
    void reloadWithMissingFileKeepsListAndBlocksWrites() throws IOException {
        Path file = temp.resolve("tpto.json");
        write(file, envelope(4, v4Data(serverJson(HOST, 25565, "生存服"))).toString());
        TptoConfigManager.TptoStore store = newStore(file);
        store.loadInitial();
        assertEquals(1, count(store));

        Files.delete(file);
        assertEquals(TptoConfigManager.ReloadResult.Status.MISSING, store.reloadFromDisk().status());
        assertEquals(1, count(store));
        assertEquals(TptoConfigManager.MutationStatus.WRITE_PROTECTED, store.insert(HOST, 1));
    }

    // ===== save failures =====

    @Test
    void writeFailureKeepsMemoryAndFile() throws IOException {
        Path file = temp.resolve("tpto.json");
        write(file, envelope(4, v4Data(serverJson(HOST, 25565, "生存服"))).toString());
        byte[] before = Files.readAllBytes(file);

        TptoConfigManager.TptoStore store = newStoreWriteFails(file);
        store.loadInitial();
        assertEquals(1, count(store));

        assertEquals(TptoConfigManager.MutationStatus.SAVE_FAILED, store.insert("x.example.com", 2));
        assertEquals(1, count(store));
        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(TptoConfigManager.MutationStatus.SAVE_FAILED, store.delete(HOST + ":25565"));
        assertEquals(1, count(store));
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void backupFailureBlocksFirstWriteOfLegacyFile() throws IOException {
        Path file = temp.resolve("tpto.json");
        write(file, "{\"version\":2,\"data\":{\"servers\":{\"main\":{"
                + "\"port\":25565,\"lines\":{\"默认\":{\"host\":\"primaryuan.top\"}}}}}}");
        byte[] before = Files.readAllBytes(file);

        TptoConfigManager.TptoStore store = newStoreBackupFails(file);
        store.loadInitial();
        assertEquals(1, count(store));

        assertEquals(TptoConfigManager.MutationStatus.SAVE_FAILED, store.insert(HOST, 1));
        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(0, backups(temp).size());
    }
}
