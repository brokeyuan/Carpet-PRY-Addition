package me.primaryuan.carpet.handler.peacefulPlayers;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PvpStoreTest {
    @TempDir
    Path directory;

    @Test
    void failedWritesPreserveDefaultAndPlayerOverrides() throws IOException {
        Path file = directory.resolve("pvp.json");
        var store = new TestStore(file);
        store.attach(null);
        assertTrue(store.setPlayerState("Alice", PvpManager.STATE_OFF));
        JsonObject previous = store.collectData();
        String saved = Files.readString(file);

        store.rejectWrites = true;
        assertFalse(store.setPlayerState("Alice", PvpManager.STATE_ON));
        assertFalse(store.setGlobalState(PvpManager.STATE_OFF));
        assertEquals(previous, store.collectData());
        assertEquals(saved, Files.readString(file));

        store.rejectWrites = false;
        assertTrue(store.setGlobalState(PvpManager.STATE_OFF));
        var reopened = new TestStore(file);
        reopened.attach(null);
        assertEquals(PvpManager.STATE_OFF, reopened.collectData().get("default").getAsString());
        assertTrue(reopened.collectData().getAsJsonObject("players").isEmpty());
    }

    private static final class TestStore extends PvpManager.PvpStore {
        private final Path file;
        private boolean rejectWrites;

        TestStore(Path file) {
            this.file = file;
        }

        @Override
        protected Path filePath() {
            return file;
        }

        @Override
        protected Path legacyPath() {
            return null;
        }

        @Override
        protected boolean writeFileAtomic(Path target, JsonObject root) {
            return !rejectWrites && super.writeFileAtomic(target, root);
        }
    }
}
