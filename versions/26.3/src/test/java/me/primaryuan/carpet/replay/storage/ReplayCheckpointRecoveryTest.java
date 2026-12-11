package me.primaryuan.carpet.replay.storage;

import me.primaryuan.carpet.replay.common.ReplayData;
import me.primaryuan.carpet.replay.common.ReplayLimits;
import me.primaryuan.carpet.replay.common.ReplayMetadata;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplayCheckpointRecoveryTest {
    @TempDir
    Path root;
    private Path checkpoints;
    private Path recordings;

    @BeforeEach
    void makeDirectories() throws IOException {
        checkpoints = Files.createDirectory(root.resolve("checkpoints"));
        recordings = Files.createDirectory(root.resolve("recordings"));
    }

    @Test
    void unsafeIdCannotEscapeTheRecordingsDirectory() throws Exception {
        ReplayData data = ReplayCodecTest.sampleMulti();
        data.metadata.recordingId = "../outside";
        Path checkpoint = writeCheckpoint(data);

        assertEquals(0, ReplayStorage.recoverCheckpoints(checkpoints, recordings));
        assertTrue(Files.isRegularFile(checkpoint), "非法检查点应保留供诊断");
        assertFalse(Files.exists(root.resolve("outside.repry")));
    }

    @Test
    void oversizedDamagedAndUnknownVersionCheckpointsStayUntouched() throws Exception {
        Path oversized = checkpoints.resolve("oversized.repry");
        try (FileChannel channel = FileChannel.open(oversized,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            channel.position(ReplayLimits.MAX_FILE_BYTES);
            channel.write(ByteBuffer.wrap(new byte[]{0}));
        }
        Path future = checkpoints.resolve("future.repry");
        try (var out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(future)))) {
            out.writeInt(ReplayMetadata.FORMAT_VERSION + 1);
        }
        byte[] futureData = Files.readAllBytes(future);
        byte[] validData = ReplayCodec.encode(ReplayCodecTest.sampleMulti());
        byte[] truncatedData = java.util.Arrays.copyOf(validData, validData.length - 1);
        Path damaged = Files.write(checkpoints.resolve("damaged.repry"), truncatedData);

        assertEquals(0, ReplayStorage.recoverCheckpoints(checkpoints, recordings));
        assertEquals(ReplayLimits.MAX_FILE_BYTES + 1L, Files.size(oversized));
        assertArrayEquals(futureData, Files.readAllBytes(future));
        assertArrayEquals(truncatedData, Files.readAllBytes(damaged));
    }

    @Test
    void validCheckpointIsRecoveredAndRemoved() throws Exception {
        Path checkpoint = writeCheckpoint(ReplayCodecTest.sampleMulti());
        assertEquals(1, ReplayStorage.recoverCheckpoints(checkpoints, recordings));

        ReplayData recovered = ReplayCodec.decode(Files.readAllBytes(recordings.resolve("multi-id.repry")));
        assertTrue(recovered.metadata.recoveredFromCrash);
        assertFalse(Files.exists(checkpoint));
    }

    @Test
    void completedRecordingIsNeverReplacedByCheckpoint() throws Exception {
        ReplayData checkpointData = ReplayCodecTest.sampleMulti();
        Path checkpoint = writeCheckpoint(checkpointData);
        ReplayData completed = ReplayCodecTest.sampleMulti();
        completed.metadata.name = "完整录像";
        byte[] completedData = ReplayCodec.encode(completed);
        Path target = Files.write(recordings.resolve("multi-id.repry"), completedData);

        assertEquals(0, ReplayStorage.recoverCheckpoints(checkpoints, recordings));
        assertArrayEquals(completedData, Files.readAllBytes(target));
        assertFalse(Files.exists(checkpoint));
    }

    @Test
    void recoveryReservesUniqueBoundedNamesAndPublishesEachEntry() throws Exception {
        ReplayData data = ReplayCodecTest.sampleMulti();
        String base = "A".repeat(ReplayLimits.MAX_NAME_LENGTH);
        data.metadata.name = base;
        data.metadata.recordingId = "original";
        Files.write(recordings.resolve("original.repry"), ReplayCodec.encode(data));
        data.metadata.recordingId = "first";
        Files.write(checkpoints.resolve("first.repry"), ReplayCodec.encode(data));
        data.metadata.recordingId = "second";
        Files.write(checkpoints.resolve("second.repry"), ReplayCodec.encode(data));

        ReplayStorage.openCatalog(recordings);
        try {
            var before = ReplayStorage.listAll(recordings);
            assertEquals(1, before.size());
            assertEquals(2, ReplayStorage.recoverCheckpoints(checkpoints, recordings));
            var after = ReplayStorage.listAll(recordings);
            assertEquals(1, before.size());
            assertEquals(3, after.size());
            assertEquals(3, after.stream().map(ReplayStorage.ReplayEntry::name).distinct().count());
            assertTrue(after.stream().allMatch(entry ->
                    me.primaryuan.carpet.replay.common.ReplayNames.isValid(entry.name())));
            org.junit.jupiter.api.Assertions.assertSame(after, ReplayStorage.listAll(recordings));
        } finally {
            ReplayStorage.closeCatalog();
        }
    }

    private Path writeCheckpoint(ReplayData data) throws IOException {
        return Files.write(checkpoints.resolve("multi-id.repry"), ReplayCodec.encode(data));
    }
}
