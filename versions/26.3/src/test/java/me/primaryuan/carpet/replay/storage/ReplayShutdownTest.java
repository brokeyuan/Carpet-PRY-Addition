package me.primaryuan.carpet.replay.storage;

import com.mojang.authlib.GameProfile;
import me.primaryuan.carpet.brain.BrainTestStubs;
import me.primaryuan.carpet.replay.common.ReplayData;
import me.primaryuan.carpet.replay.common.ReplayLimits;
import me.primaryuan.carpet.replay.recorder.RecordingTask;
import me.primaryuan.carpet.replay.recorder.ReplayRecorder;
import me.primaryuan.carpet.util.TestRegistries;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.world.level.storage.LevelResource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ReplayShutdownTest {
    @TempDir Path world;

    @BeforeAll
    static void bootstrap() {
        TestRegistries.bootstrap();
    }

    @Test
    void successfulPendingSaveSurvivesShutdownWithoutRunningServerCallbacks() throws Exception {
        checkShutdown(false, false);
    }

    @Test
    void failedPendingSaveRecoversFinalFramesFromCheckpoint() throws Exception {
        checkShutdown(true, false);
    }

    @Test
    void bothWritesFailWithoutMarkingRecordingComplete() throws Exception {
        checkShutdown(true, true);
    }

    @Test
    void duplicateCheckpointSkipsCopyAndCanRetryAfterFlush() throws Exception {
        TestServer server = BrainTestStubs.allocate(TestServer.class);
        server.world = world;
        ReplayData live = ReplayCodecTest.sampleMulti();
        String id = live.metadata.recordingId;
        byte[] original = ReplayCodec.encode(live);
        synchronized (ReplayStorage.class) {
            assertTrue(ReplayStorage.saveCheckpointAsync(server, live, live::copy));
            live.metadata.name = "updated";
            assertFalse(ReplayStorage.saveCheckpointAsync(server, live, () -> fail("duplicate snapshot copied")));
        }
        assertTrue(ReplayStorage.flushBlocking());
        Path path = ReplayStorage.dir(server, "checkpoints").resolve(id + ".repry");
        assertArrayEquals(original, Files.readAllBytes(path));
        assertTrue(ReplayStorage.saveCheckpointAsync(server, live, live::copy));
        assertTrue(ReplayStorage.flushBlocking());
        assertArrayEquals(ReplayCodec.encode(live), Files.readAllBytes(path));
    }

    @Test
    void checkpointBudgetAndCopyFailureLeaveNoPendingReservation() throws Exception {
        TestServer server = BrainTestStubs.allocate(TestServer.class);
        server.world = world;
        ReplayData live = ReplayCodecTest.sampleMulti();
        var segment = live.participants.get(0).segments.get(0);
        int endTick = segment.endTick;
        segment.endTick = Integer.MAX_VALUE;
        assertFalse(ReplayStorage.saveCheckpointAsync(server, live, () -> fail("over-budget snapshot copied")));
        segment.endTick = endTick;
        assertThrows(IllegalStateException.class, () -> ReplayStorage.saveCheckpointAsync(server, live, () -> {
            throw new IllegalStateException("snapshot failed");
        }));
        assertTrue(ReplayStorage.saveCheckpointAsync(server, live, live::copy));
        assertTrue(ReplayStorage.flushBlocking());
        Path path = ReplayStorage.dir(server, "checkpoints").resolve(live.metadata.recordingId + ".repry");
        assertArrayEquals(ReplayCodec.encode(live), Files.readAllBytes(path));
    }

    @Test
    void saturatedQueueSkipsCopyAndAcceptsWorkAfterDrain() throws Exception {
        TestServer server = BrainTestStubs.allocate(TestServer.class);
        server.world = world;
        ReplayData live = ReplayCodecTest.sampleMulti();
        assertTrue(ReplayStorage.flushBlocking());
        var started = new java.util.concurrent.CountDownLatch(1);
        var resume = new java.util.concurrent.CountDownLatch(1);
        try {
            synchronized (ReplayStorage.class) {
                var first = ReplayStorage.saveAsync(server, live.copy());
                assertTrue(first.accepted());
                first.result().thenRun(() -> {
                    started.countDown();
                    try {
                        resume.await(10, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS));
            for (int i = 0; i < ReplayLimits.MAX_PENDING_SAVES; i++) {
                live.metadata.recordingId = "pending-" + i;
                assertTrue(ReplayStorage.saveCheckpointAsync(server, live, live::copy));
            }
            live.metadata.recordingId = "retry";
            live.metadata.name = "retry";
            assertFalse(ReplayStorage.saveCheckpointAsync(server, live, () -> fail("full queue copied a snapshot")));
            assertEquals("IO 队列已满", ReplayStorage.saveAsync(server, live).result().get().note());
        } finally {
            resume.countDown();
        }
        assertTrue(ReplayStorage.flushBlocking());
        assertTrue(ReplayStorage.saveAsync(server, live).result().get().saved());
        assertTrue(ReplayStorage.flushBlocking());
    }

    @Test
    void cancellingResultDoesNotBypassShutdownBarrier() throws Exception {
        TestServer server = BrainTestStubs.allocate(TestServer.class);
        server.world = world;
        ReplayData data = ReplayCodecTest.sampleMulti();
        synchronized (ReplayStorage.class) {
            var request = ReplayStorage.saveAsync(server, data);
            assertTrue(request.accepted());
            assertTrue(request.result().cancel(false));
            assertFalse(ReplayStorage.flushBlocking(java.time.Duration.ofMillis(10)));
        }
        assertTrue(ReplayStorage.flushBlocking());
        assertArrayEquals(ReplayCodec.encode(data), Files.readAllBytes(ReplayStorage.file(server, data.metadata.recordingId)));
    }

    @Test
    void discardedCheckpointCannotBePublishedByAQueuedWrite() throws Exception {
        TestServer server = BrainTestStubs.allocate(TestServer.class);
        server.world = world;
        TestOwner player = BrainTestStubs.FakePlayer.createFakeOf(TestOwner.class, UUID.randomUUID());
        RecordingTask task = ReplayRecorder.prepare(player, "discard");
        ReplayData data = ReplayCodecTest.sampleMulti();
        data.metadata.recordingId = task.id().toString();
        assertTrue(ReplayStorage.saveCheckpointBlocking(server, data));
        synchronized (ReplayStorage.class) {
            // The writer cannot publish its replacement until discard releases the move lock.
            ReplayStorage.saveCheckpointAsync(server, data);
            assertTrue(ReplayRecorder.discard(server, task));
        }
        ReplayStorage.flushBlocking();
        Path checkpoints = ReplayStorage.dir(server, "checkpoints");
        Path recordings = ReplayStorage.dir(server, "recordings");
        assertFalse(Files.exists(checkpoints.resolve(task.id() + ".repry")));
        assertEquals(0, ReplayStorage.recoverCheckpoints(checkpoints, recordings));
        assertNull(ReplayRecorder.taskById(task.id()));
    }

    @Test
    void disablingRulesLeavesPendingSaveOnTheWorker() throws Exception {
        TestServer server = BrainTestStubs.allocate(TestServer.class);
        server.world = world;
        server.callbacks = new ArrayDeque<>();
        TestOwner player = BrainTestStubs.FakePlayer.createFakeOf(TestOwner.class, UUID.randomUUID());
        RecordingTask task = ReplayRecorder.prepare(player, "rule disable");
        ReplayData sample = ReplayCodecTest.sampleMulti();
        sample.metadata.recordingId = task.id().toString();
        sample.metadata.ownerUuid = player.getStringUUID();
        task.data().metadata.copyFrom(sample.metadata);
        task.data().participants.addAll(sample.participants);
        task.markSaveFailed("retry");

        synchronized (ReplayStorage.class) {
            ReplayRecorder.finishAfterRuleDisable(server);
            assertTrue(task.saving());
            assertSame(task, ReplayRecorder.taskById(task.id()));
            assertFalse(ReplayStorage.flushBlocking(java.time.Duration.ofMillis(10)));
            assertFalse(Files.exists(ReplayStorage.file(server, task.id().toString())));
        }
        ReplayRecorder.shutdownAndSave(server);
        assertEquals(RecordingTask.State.COMPLETED, task.state());
        assertArrayEquals(ReplayCodec.encode(task.data()), Files.readAllBytes(ReplayStorage.file(server, task.id().toString())));
    }

    @Test
    void timeoutProtectsEveryRecordingAgainstOlderQueuedSnapshots() throws Exception {
        TestServer server = BrainTestStubs.allocate(TestServer.class);
        server.world = world;
        server.callbacks = new ArrayDeque<>();
        RecordingTask pending = createTask();
        RecordingTask other = createTask();
        ReplayData older = ReplayCodecTest.sampleMulti();
        older.metadata.recordingId = other.id().toString();
        older.metadata.ownerUuid = other.ownerUuid();
        older.metadata.name = "older";
        Path checkpoints = ReplayStorage.dir(server, "checkpoints");
        Path recordings = ReplayStorage.dir(server, "recordings");
        synchronized (ReplayStorage.class) {
            assertTrue(ReplayStorage.saveCheckpointAsync(server, older));
            assertTrue(ReplayRecorder.stopAndSave(server, pending, null));
            ReplayRecorder.shutdownAndSave(server, java.time.Duration.ofMillis(10));
            for (RecordingTask task : java.util.List.of(pending, other)) {
                assertNull(ReplayRecorder.taskById(task.id()));
                assertEquals(RecordingTask.State.COMPLETED, task.state());
                assertArrayEquals(ReplayCodec.encode(task.data()),
                        Files.readAllBytes(checkpoints.resolve(task.id() + ".repry")));
            }
        }
        assertTrue(ReplayStorage.flushBlocking());
        assertEquals(1, ReplayStorage.recoverCheckpoints(checkpoints, recordings));
        assertEquals(0, ReplayStorage.recoverCheckpoints(checkpoints, recordings));
        assertEquals(other.data().metadata.name, ReplayStorage.load(server, other.id().toString()).metadata.name);
        assertFalse(ReplayStorage.load(server, pending.id().toString()).metadata.recoveredFromCrash);
        assertTrue(ReplayStorage.load(server, other.id().toString()).metadata.recoveredFromCrash);
    }

    @Test
    void corruptFormalRecordingDoesNotDestroyRecoverableCheckpoint() throws Exception {
        TestServer server = BrainTestStubs.allocate(TestServer.class);
        server.world = world;
        ReplayData data = ReplayCodecTest.sampleMulti();
        data.metadata.recordingId = UUID.randomUUID().toString();
        assertTrue(ReplayStorage.saveCheckpointBlocking(server, data));
        Path target = ReplayStorage.file(server, data.metadata.recordingId);
        Files.createDirectories(target.getParent());
        Files.writeString(target, "corrupt");
        Path checkpoints = ReplayStorage.dir(server, "checkpoints");
        assertEquals(0, ReplayStorage.recoverCheckpoints(checkpoints, target.getParent()));
        assertEquals("corrupt", Files.readString(target));
        assertArrayEquals(ReplayCodec.encode(data), Files.readAllBytes(checkpoints.resolve(target.getFileName())));
    }

    @Test
    void startChecksFullFavoritesBeforeChangingRoster() throws Exception {
        TestServer server = BrainTestStubs.allocate(TestServer.class);
        server.world = world;
        TestOwner player = BrainTestStubs.FakePlayer.createFakeOf(TestOwner.class, UUID.randomUUID());
        RecordingTask task = ReplayRecorder.prepare(player, "new");
        String owner = task.ownerUuid();
        try {
            Path recordings = Files.createDirectories(ReplayStorage.dir(server, "recordings"));
            ReplayData data = ReplayCodecTest.sampleMulti();
            data.metadata.ownerUuid = owner;
            for (int i = 0; i < 20; i++) {
                String id = UUID.randomUUID().toString();
                data.metadata.recordingId = id;
                data.metadata.name = "Clip" + i;
                Files.write(recordings.resolve(id + ".repry"), ReplayCodec.encode(data));
                assertTrue(ReplayFavorites.add(server, owner, id));
            }
            ReplayStorage.recoverCheckpoints(server);
            assertNotNull(ReplayRecorder.start(task, server));
            assertTrue(task.preparing());
            assertTrue(ReplayFavorites.remove(server, owner, data.metadata.recordingId));
            assertNull(ReplayStorage.startBlockReason(server, owner));
            Files.writeString(ReplayStorage.dir(server, "favorites").resolve(owner + "-favorites.json"), "{");
            assertNotNull(ReplayRecorder.start(task, server));
            assertTrue(task.preparing());
        } finally {
            ReplayRecorder.discard(server, task);
            ReplayStorage.closeCatalog();
        }
    }

    private RecordingTask createTask() {
        TestOwner player = BrainTestStubs.FakePlayer.createFakeOf(TestOwner.class, UUID.randomUUID());
        RecordingTask task = ReplayRecorder.prepare(player, "shutdown");
        ReplayData sample = ReplayCodecTest.sampleMulti();
        sample.metadata.recordingId = task.id().toString();
        sample.metadata.ownerUuid = player.getStringUUID();
        task.data().metadata.copyFrom(sample.metadata);
        task.data().participants.addAll(sample.participants);
        task.markSaveFailed("retry");
        return task;
    }

    private void checkShutdown(boolean failRecording, boolean failCheckpoint) throws Exception {
        TestServer server = BrainTestStubs.allocate(TestServer.class);
        server.world = world;
        server.callbacks = new ArrayDeque<>();
        RecordingTask task = createTask();
        Path recordings = ReplayStorage.dir(server, "recordings");
        Path checkpoints = ReplayStorage.dir(server, "checkpoints");
        Files.createDirectories(recordings.getParent());
        if (failRecording) Files.createFile(recordings);
        if (failCheckpoint) Files.createFile(checkpoints);
        assertTrue(ReplayRecorder.stopAndSave(server, task, null));
        assertTrue(task.saving());
        assertFalse(ReplayRecorder.discard(server, task));
        ReplayRecorder.shutdownAndSave(server);
        assertNull(ReplayRecorder.taskById(task.id()));
        String file = task.id() + ".repry";
        if (failCheckpoint) {
            assertTrue(task.failed());
        } else {
            Path written = (failRecording ? checkpoints : recordings).resolve(file);
            assertArrayEquals(ReplayCodec.encode(task.data()), Files.readAllBytes(written));
            assertEquals(RecordingTask.State.COMPLETED, task.state());
        }
        for (Runnable callback : server.callbacks) callback.run();
        assertEquals(failCheckpoint, task.failed());
    }

    private static final class TestOwner extends BrainTestStubs.FakePlayer {
        @Override public GameProfile getGameProfile() {
            return new GameProfile(getUUID(), "Owner");
        }
    }

    private static final class TestServer extends DedicatedServer {
        Path world;
        ArrayDeque<Runnable> callbacks;

        private TestServer() {
            super(null, null, null, null, Optional.empty(), null, null, null, null, null);
        }

        @Override public Path getWorldPath(LevelResource resource) {
            return world;
        }

        @Override public void execute(Runnable task) {
            callbacks.add(task);
        }
    }
}
