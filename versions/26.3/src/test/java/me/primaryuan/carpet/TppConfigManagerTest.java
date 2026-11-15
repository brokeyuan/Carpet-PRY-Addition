package me.primaryuan.carpet;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static me.primaryuan.carpet.TppConfigManager.MutationResult.ALREADY_EXISTS;
import static me.primaryuan.carpet.TppConfigManager.MutationResult.NOT_FOUND;
import static me.primaryuan.carpet.TppConfigManager.MutationResult.SAVED;
import static me.primaryuan.carpet.TppConfigManager.MutationResult.SAVE_FAILED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TppConfigManagerTest {
    @TempDir
    Path temp;

    @Test
    void failedMutationsLeaveMemoryAndDiskUnchanged() throws Exception {
        Path file = temp.resolve("tpp.json");
        TestStore store = new TestStore(file);
        store.attach(null);
        assertEquals(SAVED, store.addStation("farm", null));
        assertTrue(store.setAlias("farmer", "alias"));
        assertTrue(store.setGlobalUseCount(2));
        assertTrue(store.setStationUseCount("farm", 3));
        JsonObject saved = store.collectData();
        String savedFile = Files.readString(file);

        store.failWrites = true;
        assertEquals(ALREADY_EXISTS, store.addStation("farm", "replacement"));
        assertEquals(SAVE_FAILED, store.addStation("new", null));
        assertFalse(store.removeStation("farm"));
        assertFalse(store.setAlias("farmer", "replacement"));
        assertEquals(SAVE_FAILED, store.removeAlias("farmer"));
        assertEquals(NOT_FOUND, store.removeAlias("stranger"));
        assertFalse(store.setGlobalUseCount(4));
        assertFalse(store.setStationUseCount("farm", 5));
        assertEquals(saved, store.collectData());
        assertEquals(savedFile, Files.readString(file));

        store.failWrites = false;
        assertEquals(SAVED, store.addStation("new", null));
        assertTrue(store.removeStation("farm"));
        assertEquals(SAVED, store.removeAlias("farmer"));
        TestStore reloaded = new TestStore(file);
        reloaded.attach(null);
        assertEquals(store.collectData(), reloaded.collectData());
        assertTrue(reloaded.collectData().getAsJsonObject("stations").get("new").isJsonNull());
        assertFalse(reloaded.collectData().getAsJsonObject("stationUseCount").has("farm"));
    }

    @Test
    void stationWithoutDisplayNameReloads() throws Exception {
        Path file = temp.resolve("tpp.json");
        TestStore store = new TestStore(file);
        store.attach(null);
        assertEquals(SAVED, store.addStation("farm", null));
        JsonObject document = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        assertTrue(document.getAsJsonObject("data").getAsJsonObject("stations").get("farm").isJsonNull());

        TestStore reloaded = new TestStore(file);
        reloaded.attach(null);
        assertEquals(ALREADY_EXISTS, reloaded.addStation("farm", "replacement"));
    }

    private static final class TestStore extends TppConfigManager.TppStore {
        private final Path path;
        private boolean failWrites;

        private TestStore(Path path) {
            this.path = path;
        }

        @Override
        protected Path filePath() {
            return path;
        }

        @Override
        protected Path legacyPath() {
            return null;
        }

        @Override
        protected boolean writeFileAtomic(Path file, JsonObject root) {
            return !failWrites && super.writeFileAtomic(file, root);
        }
    }
}
