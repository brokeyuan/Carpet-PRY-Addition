package me.primaryuan.carpet.clones;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CloneSnapshotVersionTest {
    @TempDir
    Path directory;

    @Test
    void futureSnapshotCannotBeLoadedOrReplaced() throws Exception {
        Path file = directory.resolve("Bot-clones.json");
        String future = """
                {"schemaVersion": 3, "name": "Bot", "members": [{}], "futureData": ["keep"]}
                """;
        Files.writeString(file, future);

        assertNull(CloneSnapshotManager.load(file));
        assertFalse(CloneSnapshotManager.save(file, new CloneSnapshotManager.GroupSnapshot()));
        assertEquals(future, Files.readString(file));
    }

    @Test
    void legacySnapshotKeepsAssignedMemberIdsAndCanBeUpgraded() throws Exception {
        Path file = directory.resolve("Bot-clones.json");
        Files.writeString(file, """
                {"name": "Bot", "members": [{"dimension": "minecraft:overworld"}, {"cloneId": 4}]}
                """);

        CloneSnapshotManager.GroupSnapshot old = CloneSnapshotManager.load(file);
        assertNotNull(old);
        assertEquals(1, old.members.get(0).cloneId);
        assertEquals(4, old.members.get(1).cloneId);
        assertEquals(5, old.nextCloneId);
        assertTrue(CloneSnapshotManager.save(file, old));
        assertEquals(2, CloneSnapshotManager.load(file).schemaVersion);
    }

    @Test
    void malformedVersionCannotBeMisreadAsAnOlderVersion() throws Exception {
        Path file = directory.resolve("Bot-clones.json");
        String invalid = """
                {"schemaVersion": 4294967298, "members": [{}]}
                """;
        Files.writeString(file, invalid);

        assertNull(CloneSnapshotManager.load(file));
        assertFalse(CloneSnapshotManager.save(file, new CloneSnapshotManager.GroupSnapshot()));
        assertEquals(invalid, Files.readString(file));
    }
}
