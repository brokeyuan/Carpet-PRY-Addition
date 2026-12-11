package me.primaryuan.carpet.command;

import me.primaryuan.carpet.replay.common.ReplayAccess;
import me.primaryuan.carpet.replay.common.ReplayData;
import me.primaryuan.carpet.replay.common.ReplayParticipant;
import me.primaryuan.carpet.replay.storage.ReplayStorage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ReplayAliasResolutionTest {
    private static ReplayStorage.ReplayEntry entry(String name, String id, String ownerName) {
        return new ReplayStorage.ReplayEntry(name, id, 0L, 0, "owner-uuid", ownerName,
                ReplayAccess.PUBLIC, "minecraft:overworld", 0, 64, 0, false);
    }

    @Test
    void recordingResolvesIdNameAndOwnerAlias() {
        List<ReplayStorage.ReplayEntry> entries = List.of(
                entry("Alpha", "id-1", "Owner"),
                entry("Beta", "id-2", "Other"));

        assertEquals("id-1", PlayerReplayCommand.resolveEntry(entries, "id-1").recordingId());
        assertEquals("id-1", PlayerReplayCommand.resolveEntry(entries, "alpha").recordingId());
        assertEquals("id-1", PlayerReplayCommand.resolveEntry(entries, "OWNER").recordingId());
        assertNull(PlayerReplayCommand.resolveEntry(entries, "missing"));
    }

    @Test
    void duplicateRecordingNameIsAmbiguous() {
        List<ReplayStorage.ReplayEntry> entries = List.of(
                entry("Same", "id-1", "Owner"),
                entry("Same", "id-2", "Other"));

        assertNull(PlayerReplayCommand.resolveEntry(entries, "Same"));
    }

    @Test
    void completionUsesDisplayNameAndFallsBackToIdOnDuplicates() {
        List<ReplayStorage.ReplayEntry> entries = List.of(
                entry("Alpha", "id-1", "Owner"),
                entry("Same", "id-2", "Owner"),
                entry("Same", "id-3", "Other"));

        assertEquals(List.of("Alpha"), PlayerReplayCommand.recordingCandidates(entries, "a"));
        assertEquals(List.of("id-2", "id-3"), PlayerReplayCommand.recordingCandidates(entries, "Same"));
        assertEquals(List.of("Alpha", "id-2", "id-3"), PlayerReplayCommand.recordingCandidates(entries, "id"));
        assertEquals(List.of("Alpha", "id-2"), PlayerReplayCommand.recordingCandidates(entries, "Owner"));
    }

    @Test
    void everyCompletionSelectsTheIntendedRecordingEvenAcrossAliases() {
        List<ReplayStorage.ReplayEntry> entries = List.of(
                entry("Alpha", "id-1", "Owner"),
                entry("alpha", "id-2", "Other"),
                entry("Owner", "id-3", "Third"),
                entry("id-1", "id-4", "Fourth"),
                entry("Solo", "id-5", "Solo"));

        List<String> completions = PlayerReplayCommand.recordingCandidates(entries, "");
        assertEquals(List.of("id-1", "id-2", "id-3", "id-4", "Solo"), completions);
        assertEquals(entries, completions.stream()
                .map(completion -> PlayerReplayCommand.resolveEntry(entries, completion)).toList());
    }

    @Test
    void participantResolvesUuidNameAndDuplicateNameIsAmbiguous() {
        ReplayData data = new ReplayData();
        data.participants.add(new ReplayParticipant("uuid-1", "Alice", ReplayParticipant.JoinMethod.OWNER));
        data.participants.add(new ReplayParticipant("uuid-2", "Bob", ReplayParticipant.JoinMethod.INVITE));
        data.participants.add(new ReplayParticipant("uuid-3", "aLIcE", ReplayParticipant.JoinMethod.INVITE));

        assertEquals("uuid-1", PlayerScriptCommand.resolveParticipant(data.participants, "uuid-1").uuid);
        assertEquals("uuid-2", PlayerScriptCommand.resolveParticipant(data.participants, "bob").uuid);
        assertNull(PlayerScriptCommand.resolveParticipant(data.participants, "Alice"));
    }
}
