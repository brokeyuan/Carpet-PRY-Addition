package me.primaryuan.carpet.replay.storage;

import me.primaryuan.carpet.replay.common.ReplayAccess;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReplayVisibleLibraryTest {
    @Test
    void libraryShowsPrivateTitlesOnlyToTheirOwnerAndAdministrators() {
        var shared = entry("shared", "alice", ReplayAccess.PUBLIC);
        var privateRecording = entry("private", "alice", ReplayAccess.PRIVATE);
        var ownRecording = entry("my-private", "bob", ReplayAccess.PRIVATE);
        var entries = List.of(shared, privateRecording, ownRecording);

        assertEquals(List.of(shared, ownRecording), ReplayStorage.listVisible(entries, "bob", false));
        assertEquals(List.of(shared, privateRecording), ReplayStorage.listVisible(entries, "alice", false));
        assertEquals(entries, ReplayStorage.listVisible(entries, "admin", true));
    }

    @Test
    void unreadableFavoritesRemainDistinctFromAnEmptySelection() {
        var recording = entry("visible", "alice", ReplayAccess.PUBLIC);
        var visible = List.of(recording);
        assertEquals(java.util.Optional.empty(), ReplayLibrary.filterFavorites(visible, null));
        assertEquals(List.of(), ReplayLibrary.filterFavorites(visible, List.of("hidden")).orElseThrow());
        assertEquals(visible, ReplayLibrary.filterFavorites(visible, List.of("visible", "visible")).orElseThrow());
    }

    private static ReplayStorage.ReplayEntry entry(String id, String owner, ReplayAccess access) {
        return new ReplayStorage.ReplayEntry(id, id, 0L, 1, owner, owner, access,
                "minecraft:overworld", 0, 64, 0, false);
    }
}
