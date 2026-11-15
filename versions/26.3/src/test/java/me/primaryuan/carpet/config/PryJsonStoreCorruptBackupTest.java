package me.primaryuan.carpet.config;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 坏文件保护：备份失败不能被视为已备份，下一次保存必须重试。 */
class PryJsonStoreCorruptBackupTest {

    @TempDir
    Path temp;

    @Test
    void failedMigrationKeepsLegacyFileAndExistingBackup() throws Exception {
        Path current = temp.resolve("store.json");
        Path legacy = temp.resolve("legacy.json");
        Path existingBackup = temp.resolve("legacy.json.bak");
        String original = "{\"legacy\":true}";
        Files.writeString(legacy, original);
        Files.writeString(existingBackup, "previous backup");

        TestStore store = new TestStore(current, legacy);
        store.writeSucceeds = false;
        store.attach(null);
        assertFalse(Files.exists(current));
        assertEquals(original, Files.readString(legacy));
        assertEquals("previous backup", Files.readString(existingBackup));

        store.writeSucceeds = true;
        store.attach(null);
        JsonObject root = JsonParser.parseString(Files.readString(current)).getAsJsonObject();
        assertEquals(1, root.get("version").getAsInt());
        assertTrue(root.getAsJsonObject("data").get("legacy").getAsBoolean());
        assertFalse(Files.exists(legacy));
        assertEquals("previous backup", Files.readString(existingBackup));
        assertEquals(original, Files.readString(temp.resolve("legacy.json.1.bak")));
    }

    @Test
    void candidateSaveCannotOverwriteFutureFormat() throws Exception {
        Path current = temp.resolve("future.json");
        String future = "{\"version\":2147483648,\"data\":{\"newField\":true}}";
        Files.writeString(current, future);

        TestStore store = new TestStore(current);
        store.attach(null);
        assertTrue(store.isReadOnly());
        assertFalse(store.saveData(new JsonObject()));
        assertFalse(store.save());
        assertEquals(future, Files.readString(current));
    }

    @Test
    void nextSuccessfulSaveCompletesPendingMigration() throws Exception {
        Path current = temp.resolve("store.json");
        Path legacy = temp.resolve("legacy.json");
        String original = "{\"legacy\":true}";
        Files.writeString(legacy, original);

        TestStore store = new TestStore(current, legacy);
        store.writeSucceeds = false;
        store.attach(null);
        assertFalse(store.saveData(new JsonObject()));
        assertEquals(original, Files.readString(legacy));

        store.writeSucceeds = true;
        JsonObject candidate = new JsonObject();
        candidate.addProperty("legacy", true);
        candidate.addProperty("updated", true);
        assertTrue(store.saveData(candidate));
        JsonObject root = JsonParser.parseString(Files.readString(current)).getAsJsonObject();
        assertEquals(candidate, root.getAsJsonObject("data"));
        assertFalse(Files.exists(legacy));
        assertEquals(original, Files.readString(temp.resolve("legacy.json.bak")));
    }

    @Test
    void failedBackupIsRetriedBeforeOverwritingCorruptFile() throws Exception {
        Path directory = Files.createTempDirectory("pry-json-store-test");
        Path file = directory.resolve("store.json");
        try {
            Files.writeString(file, "{broken", StandardCharsets.UTF_8);
            TestStore store = new TestStore(file);
            store.attach(null);
            assertTrue(store.lastLoadFailed(), "坏 JSON 应记录加载失败");

            store.backupSucceeds = false;
            assertFalse(store.save(), "备份失败时保存必须中止");
            assertEquals(1, store.backupCalls);
            assertEquals("{broken", Files.readString(file, StandardCharsets.UTF_8),
                    "备份失败不能覆盖原文件");

            store.backupSucceeds = true;
            assertTrue(store.save(), "第二次保存应重试备份并成功");
            assertEquals(2, store.backupCalls, "备份失败后下一次保存必须再次备份");
            JsonObject root = JsonParser.parseString(
                    Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals(1, root.get("version").getAsInt());
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(directory);
        }
    }

    private static final class TestStore extends PryJsonStore {
        private final Path path;
        private final Path legacy;
        boolean writeSucceeds = true;
        boolean backupSucceeds = true;
        int backupCalls;

        TestStore(Path path) {
            this(path, null);
        }

        TestStore(Path path, Path legacy) {
            super("TestStore", "store.json", Scope.GLOBAL, 1, null);
            this.path = path;
            this.legacy = legacy;
        }

        @Override
        protected Path filePath() {
            return path;
        }

        @Override
        protected Path legacyPath() {
            return legacy;
        }

        @Override
        protected boolean writeFileAtomic(Path file, JsonObject root) {
            return writeSucceeds && super.writeFileAtomic(file, root);
        }

        @Override
        protected JsonObject fromLegacy(JsonObject data) {
            return data;
        }

        @Override
        protected boolean backupOriginalFile(String label) {
            backupCalls++;
            return backupSucceeds;
        }

        @Override
        protected void applyData(JsonObject data) {
        }

        @Override
        protected JsonObject collectData() {
            return new JsonObject();
        }

        @Override
        protected void clearData() {
        }
    }
}
