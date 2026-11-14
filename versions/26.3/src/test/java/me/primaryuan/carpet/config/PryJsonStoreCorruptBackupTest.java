package me.primaryuan.carpet.config;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 坏文件保护：备份失败不能被视为已备份，下一次保存必须重试。 */
class PryJsonStoreCorruptBackupTest {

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
        boolean backupSucceeds = true;
        int backupCalls;

        TestStore(Path path) {
            super("TestStore", "store.json", Scope.GLOBAL, 1, null);
            this.path = path;
        }

        @Override
        protected Path filePath() {
            return path;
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
