package me.primaryuan.carpet.handler.fakegames;

import me.primaryuan.carpet.handler.fakegames.games.HotPotatoGame;
import me.primaryuan.carpet.handler.fakegames.games.TagGame;
import me.primaryuan.carpet.util.TestRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 会话级行为：同批淘汰顺序、离线成员回调、加入资格与等待期清理。 */
class GameSessionEliminationTest {

    @BeforeAll
    static void bootstrap() {
        TestRegistries.bootstrap();
    }

    @Test
    void batchEliminationUpdatesAllStatesBeforeCallbacks() throws Exception {
        Fixture fixture = new Fixture(GameType.GRASS_IS_LAVA, 3);
        RecordingLogic logic = new RecordingLogic();
        GameSession session = fixture.session(logic);
        fixture.joinAll(session);
        session.phase = SessionPhase.RUNNING;

        session.eliminateBatch(List.of(fixture.players.get(1), fixture.players.get(2)),
                "carpetprimaryuan.fakegames.reason.hazard", "grass_block");

        assertEquals(MemberState.ELIMINATED, fixture.member(session, 1).state);
        assertEquals(MemberState.ELIMINATED, fixture.member(session, 2).state);
        assertEquals(MemberState.ACTIVE, fixture.member(session, 0).state);
        assertEquals(1, logic.endCount);
        assertEquals(2, logic.leaves.size());
        for (Leave leave : logic.leaves) {
            assertEquals(1, leave.activeAtCallback);
            assertEquals(2, leave.eliminatedStatesAtCallback);
        }
        assertEquals("end", logic.events.get(logic.events.size() - 1));
    }

    @Test
    void cleanupCannotRewriteSettlementOrRunTwice(@TempDir Path directory) throws Exception {
        Fixture fixture = new Fixture(GameType.GRASS_IS_LAVA, 2);
        UUID winner = fixture.players.get(0).id;
        GameLogic logic = new GameLogic() {
            @Override
            public void onEnd(GameSession session) {
                GameMember member = session.member(winner);
                member.score++;
                member.name = "changed";
                session.options.clear();
                fixture.online.clear();
                if (member.score == 8) {
                    session.shutdown();
                }
            }
        };
        GameSession session = fixture.session(logic);
        fixture.joinAll(session);
        session.phase = SessionPhase.COUNTDOWN;
        session.phaseTicks = GameSession.COUNTDOWN_TICKS;
        session.tick(null);
        assertEquals(SessionPhase.RUNNING, session.phase);
        session.member(winner).score = 7;
        String key = session.resultKey();
        String name = session.nameOf(winner);
        Map<String, String> options = Map.copyOf(session.options);
        ResultsServer server = unsafe(ResultsServer.class);
        server.world = directory;
        FakeGameResults.onServerLoaded(server);
        try {
            session.finish(winner);
            session.shutdown();
            assertFalse(session.tick(null));
            assertEquals(session.resultTicks(), session.phaseTicks);
            assertEquals(8, session.member(winner).score);
            assertEquals(7, session.finalScore(winner));
            var resume = FakeGameManager.get().resume(session.id);
            assertEquals(options, resume.options());
            assertEquals(name, resume.names().get(winner));
            assertEquals(7, resume.scores().get(winner));
            var entry = FakeGameResults.personal(winner, key);
            assertEquals(name, entry.name());
            assertEquals(7, entry.best());
            assertEquals(1, entry.plays());
        } finally {
            FakeGameResults.onServerClosed();
            FakeGameManager.get().clearServerState();
        }
    }

    @Test
    void stoppingWorldInvalidatesPreviousResultsAndResumeButtons() throws Exception {
        Fixture fixture = new Fixture(GameType.GRASS_IS_LAVA, 2);
        GameSession session = fixture.session(new RecordingLogic());
        fixture.joinAll(session);
        session.phase = SessionPhase.RUNNING;
        session.finish(fixture.players.get(0).id);
        FakeGameManager manager = FakeGameManager.get();
        assertEquals(session.id, manager.finishedSessionId());
        manager.clearServerState();
        assertNull(manager.finishedSessionId());
        assertNull(manager.resume(session.id));
        assertEquals("stale_session", manager.again(session.id, fixture.players.get(0)));
    }

    @Test
    void replayingFinishedGameRechecksCreatePermission() throws Exception {
        Fixture fixture = new Fixture(GameType.GRASS_IS_LAVA, 2);
        GameSession session = fixture.session(new RecordingLogic());
        fixture.joinAll(session);
        session.cancel("cancel_stop");
        FakeGameManager manager = FakeGameManager.get();
        var previousAccess = FakeGameSettings.createAccess();
        boolean previousTakeover = FakeGameSettings.takeoverCreate();
        try {
            setCreateAccess(FakeGameSettings.Access.ADMIN, false);
            assertEquals("create_denied", manager.again(session.id, fixture.players.get(0), false));
            assertNull(manager.current());
            assertEquals(session.id, manager.finishedSessionId());
        } finally {
            manager.clearServerState();
            setCreateAccess(previousAccess, previousTakeover);
        }
    }

    private static void setCreateAccess(FakeGameSettings.Access access, boolean takeover) {
        FakeGameSettings.setAccess(access, FakeGameSettings.adjustAccess(), FakeGameSettings.startAccess(),
                takeover, FakeGameSettings.takeoverAdjust(), FakeGameSettings.takeoverStart());
    }

    @Test
    void failedExitMessageDoesNotSkipLeaveOrSettlement() throws Exception {
        Fixture fixture = new Fixture(GameType.GRASS_IS_LAVA, 2);
        RecordingLogic logic = new RecordingLogic();
        GameSession session = fixture.session(logic);
        fixture.joinAll(session);
        session.phase = SessionPhase.RUNNING;
        StubPlayer leaving = fixture.players.get(0);
        leaving.failMessages = true;
        assertTrue(session.removePlayer(leaving, "carpetprimaryuan.fakegames.left"));
        assertEquals(1, logic.leaves.size());
        assertEquals(1, logic.endCount);
        assertEquals(List.of(fixture.players.get(1).id), session.finalWinners());
    }

    @Test
    void resultPanelSendsCustomSubtitleAndScoresOnceDespiteBrokenRecipient() throws Exception {
        Fixture fixture = new Fixture(GameType.GRASS_IS_LAVA, 2);
        GameSession session = fixture.session(new RecordingLogic());
        fixture.joinAll(session);
        session.phase = SessionPhase.COUNTDOWN;
        session.phaseTicks = GameSession.COUNTDOWN_TICKS;
        session.tick(null);
        StubPlayer winner = fixture.players.get(1);
        session.member(winner.id).score = 739;
        winner.messages = new ArrayList<>();
        fixture.players.get(0).failMessages = true;
        session.finish(winner.id, Component.literal("unique subtitle"));
        assertEquals(1, winner.messages.stream().filter(line -> line.contains("unique subtitle")).count());
        assertEquals(1, winner.messages.stream().filter(line -> line.contains("739")).count());
    }

    @Test
    void failedResultWriteRetriesWithoutCountingTheSessionTwice(@TempDir Path directory) throws Exception {
        Fixture fixture = new Fixture(GameType.GRASS_IS_LAVA, 2);
        GameSession session = fixture.session(new RecordingLogic());
        fixture.joinAll(session);
        session.phase = SessionPhase.COUNTDOWN;
        session.phaseTicks = GameSession.COUNTDOWN_TICKS;
        session.tick(null);
        assertEquals(SessionPhase.RUNNING, session.phase);
        UUID winner = fixture.players.get(0).id;

        ResultsServer server = unsafe(ResultsServer.class);
        server.world = directory;
        Path data = directory.resolve("carpet-pry-addition");
        Path blocker = data.resolve("fake-game-results.json.tmp");
        Path file = data.resolve("fake-game-results.json");
        Files.createDirectories(blocker);
        FakeGameResults.onServerLoaded(server);
        try {
            session.finish(winner);
            assertFalse(Files.exists(file));
            assertEquals(1, FakeGameResults.personal(winner, session.resultKey()).wins());
            assertFalse(FakeGameResults.record(session, false, List.of(winner)));

            Files.delete(blocker);
            FakeGameResults.onServerClosed();
            FakeGameResults.onServerLoaded(server);
            assertEquals(1, FakeGameResults.personal(winner, session.resultKey()).wins());
            assertEquals(1, FakeGameResults.personal(winner, session.resultKey()).plays());
        } finally {
            FakeGameResults.onServerClosed();
        }
    }

    @Test
    void damagedResultIsBackedUpBeforeTheNextSettlement(@TempDir Path directory) throws Exception {
        ResultsServer server = unsafe(ResultsServer.class);
        server.world = directory;
        Fixture fixture = new Fixture(GameType.GRASS_IS_LAVA, 2);
        GameSession session = fixture.session(new RecordingLogic());
        fixture.joinAll(session);
        session.phase = SessionPhase.COUNTDOWN;
        session.phaseTicks = GameSession.COUNTDOWN_TICKS;
        session.tick(null);
        UUID winner = fixture.players.get(0).id;
        UUID overflow = UUID.randomUUID();
        UUID fraction = UUID.randomUUID();
        UUID negative = UUID.randomUUID();
        String original = """
                {"version":1,"data":{"games":{"history":{"entries":{
                    "%s":{"wins":7.0,"total":2147483647},
                    "%s":{"wins":2147483648},
                    "%s":{"plays":1.9},
                    "%s":{"draws":-1},
                    "bad-id":{"wins":2}
                }},"%s":{"entries":{
                    "%s":{"plays":2147483647,"wins":2147483646}
                }}}}}
                """.formatted(winner, overflow, fraction, negative, session.resultKey(), winner);
        Path data = Files.createDirectories(directory.resolve("carpet-pry-addition"));
        Path file = data.resolve("fake-game-results.json");
        Files.writeString(file, original);
        FakeGameResults.onServerLoaded(server);
        try {
            var history = FakeGameResults.personal(winner, "history");
            assertEquals(7, history.wins());
            assertEquals(Integer.MAX_VALUE, history.total());
            assertNull(FakeGameResults.personal(overflow, "history"));
            assertNull(FakeGameResults.personal(fraction, "history"));
            assertNull(FakeGameResults.personal(negative, "history"));
            assertEquals(original, Files.readString(file));
            session.finish(winner);
            try (var backups = Files.newDirectoryStream(data, "*.bak")) {
                assertEquals(original, Files.readString(backups.iterator().next()));
            }
            FakeGameResults.onServerClosed();
            FakeGameResults.onServerLoaded(server);
            assertEquals(7, FakeGameResults.personal(winner, "history").wins());
            var settled = FakeGameResults.personal(winner, session.resultKey());
            assertEquals(Integer.MAX_VALUE, settled.wins());
            assertEquals(Integer.MAX_VALUE, settled.plays());
            assertEquals(1, FakeGameResults.personal(fixture.players.get(1).id, session.resultKey()).plays());
        } finally {
            FakeGameResults.onServerClosed();
        }
    }

    @Test
    void allViolatorsProduceDrawNotATraversalOrderWinner() throws Exception {
        Fixture fixture = new Fixture(GameType.GRASS_IS_LAVA, 3);
        RecordingLogic logic = new RecordingLogic();
        GameSession session = fixture.session(logic);
        fixture.joinAll(session);
        session.phase = SessionPhase.RUNNING;

        session.eliminateBatch(List.of(fixture.players.get(0), fixture.players.get(1),
                fixture.players.get(2)), "carpetprimaryuan.fakegames.reason.hazard");

        assertEquals(0, session.activeCount());
        assertEquals(3, logic.leaves.size());
        for (Leave leave : logic.leaves) {
            assertEquals(0, leave.activeAtCallback);
            assertEquals(3, leave.eliminatedStatesAtCallback);
        }
        assertEquals(1, logic.endCount);
        assertEquals("end", logic.events.get(logic.events.size() - 1));
    }

    @Test
    void singleEliminationKeepsGameRunning() throws Exception {
        Fixture fixture = new Fixture(GameType.GRASS_IS_LAVA, 3);
        RecordingLogic logic = new RecordingLogic();
        GameSession session = fixture.session(logic);
        fixture.joinAll(session);
        session.phase = SessionPhase.RUNNING;

        session.eliminate(fixture.players.get(1), "carpetprimaryuan.fakegames.reason.hazard");

        assertEquals(SessionPhase.RUNNING, session.phase);
        assertEquals(2, session.activeCount());
        assertEquals(1, logic.leaves.size());
        assertEquals(0, logic.endCount);
    }

    @Test
    void offlineMemberIsRemovedAndCallbackGetsNullPlayer() throws Exception {
        Fixture fixture = new Fixture(GameType.GRASS_IS_LAVA, 3);
        RecordingLogic logic = new RecordingLogic();
        GameSession session = fixture.session(logic);
        fixture.joinAll(session);
        session.phase = SessionPhase.RUNNING;
        fixture.online.remove(fixture.players.get(1).getUUID());

        session.removePlayer(fixture.players.get(1), "carpetprimaryuan.fakegames.left_death");

        assertEquals(MemberState.LEFT, fixture.member(session, 1).state);
        assertEquals(1, logic.leaves.size());
        assertTrue(logic.leaves.get(0).playerWasNull);
        assertEquals(SessionPhase.RUNNING, session.phase);
    }

    @Test
    void joinRejectionChecksAliveSpectatorDimensionAndRegion() throws Exception {
        Fixture fixture = new Fixture(GameType.GRASS_IS_LAVA, 2);
        GameSession session = fixture.session(new RecordingLogic());
        StubPlayer player = fixture.players.get(1);

        player.dead = true;
        assertEquals("join_dead", session.joinRejection(player));
        player.dead = false;
        player.spectator = true;
        assertEquals("join_spectator", session.joinRejection(player));
        player.spectator = false;
        player.stubLevel = fixture.otherLevel;
        assertEquals("join_dimension", session.joinRejection(player));
        player.stubLevel = fixture.level;
        setPosition(player, 1000, 64, 0);
        assertEquals("join_region", session.joinRejection(player));
        setPosition(player, 0, 64, 0);
        assertNull(session.joinRejection(player));
    }

    @Test
    @SuppressWarnings("unchecked")
    void frozenMovementBatchDoesNotMutateIterationTable() throws Exception {
        Fixture fixture = new Fixture(GameType.TAG, 5);
        TagGame tag = new TagGame();
        GameSession session = fixture.session(tag);
        fixture.joinAll(session);
        session.phase = SessionPhase.RUNNING;

        Field ghostsField = TagGame.class.getDeclaredField("ghosts");
        ghostsField.setAccessible(true);
        ((List<UUID>) ghostsField.get(tag)).add(fixture.players.get(0).getUUID());
        Field firstGhostField = TagGame.class.getDeclaredField("firstGhost");
        firstGhostField.setAccessible(true);
        firstGhostField.set(tag, fixture.players.get(0).getUUID());

        Field frozenField = TagGame.class.getDeclaredField("frozen");
        frozenField.setAccessible(true);
        Map<UUID, Vec3> frozen = (Map<UUID, Vec3>) frozenField.get(tag);
        frozen.put(fixture.players.get(1).getUUID(), new Vec3(1, 64, 0));
        frozen.put(fixture.players.get(2).getUUID(), new Vec3(2, 64, 0));
        setPosition(fixture.players.get(1), 10, 64, 0);
        setPosition(fixture.players.get(2), 10, 64, 0);

        Method check = TagGame.class.getDeclaredMethod("checkFrozenMovement", GameSession.class);
        check.setAccessible(true);
        assertDoesNotThrow(() -> check.invoke(tag, session));
        assertEquals(MemberState.ELIMINATED, fixture.member(session, 1).state);
        assertEquals(MemberState.ELIMINATED, fixture.member(session, 2).state);
        assertTrue(frozen.isEmpty());
    }

    @Test
    void hotPotatoPassesOnlyByEffectiveAttackAndBlocksImmediateBackPass() throws Exception {
        Fixture fixture = new Fixture(GameType.HOT_POTATO, 3);
        HotPotatoGame potato = new HotPotatoGame();
        GameSession session = fixture.session(potato);
        fixture.joinAll(session);
        session.phase = SessionPhase.RUNNING;
        setPosition(fixture.players.get(0), 0, 64, 0);
        setPosition(fixture.players.get(1), 1, 64, 0);
        setPosition(fixture.players.get(2), 10, 64, 0);

        Field holderField = HotPotatoGame.class.getDeclaredField("holder");
        holderField.setAccessible(true);
        holderField.set(potato, fixture.players.get(0).getUUID());
        Field lockField = HotPotatoGame.class.getDeclaredField("passLockTicks");
        lockField.setAccessible(true);
        lockField.setInt(potato, 0);

        assertTrue(potato.onAttack(session, fixture.players.get(0), fixture.players.get(1)));
        assertEquals(fixture.players.get(1).getUUID(), holderField.get(potato));

        // 刚传出的上一名持有者不能被立即传回
        assertTrue(potato.onAttack(session, fixture.players.get(1), fixture.players.get(0)));
        assertEquals(fixture.players.get(1).getUUID(), holderField.get(potato));

        // 其他合法目标仍然可以接收
        assertTrue(potato.onAttack(session, fixture.players.get(1), fixture.players.get(2)));
        assertEquals(fixture.players.get(2).getUUID(), holderField.get(potato));
    }

    @Test
    void beginRunningRevalidatesAndCancelsWhenBelowMinimum() throws Exception {
        Fixture fixture = new Fixture(GameType.CHARADES, 3);
        RecordingLogic logic = new RecordingLogic();
        GameSession session = fixture.session(logic);
        fixture.joinAll(session);
        fixture.online.remove(fixture.players.get(1).getUUID());
        session.phase = SessionPhase.COUNTDOWN;
        session.phaseTicks = GameSession.COUNTDOWN_TICKS;

        session.tick(null);

        assertEquals(SessionPhase.WAITING, session.phase);
        assertEquals(2, session.activeCount());
        assertEquals(MemberState.LEFT, fixture.member(session, 1).state);
    }

    @Test
    void waitingTickRemovesOfflineActiveMemberById() throws Exception {
        Fixture fixture = new Fixture(GameType.GRASS_IS_LAVA, 3);
        RecordingLogic logic = new RecordingLogic();
        GameSession session = fixture.session(logic);
        fixture.joinAll(session);
        fixture.online.remove(fixture.players.get(2).getUUID());

        for (int i = 0; i < 10; i++) {
            session.tick(null);
        }

        assertEquals(MemberState.LEFT, fixture.member(session, 2).state);
        assertEquals(2, session.activeCount());
        assertEquals(1, logic.leaves.size());
        assertTrue(logic.leaves.get(0).playerWasNull);
    }

    private record Leave(UUID id, int activeAtCallback, long eliminatedStatesAtCallback,
                         boolean playerWasNull) {}

    @Test
    void attackRequiresRunningActiveMembersAndDeduplicatesSameTick() throws Exception {
        Fixture fixture = new Fixture(GameType.HOT_POTATO, 3);
        RecordingLogic logic = new RecordingLogic();
        logic.handleAttacks = true;
        logic.claimAttacks = true;
        GameSession session = fixture.session(logic);
        fixture.joinAll(session);

        assertEquals(GameSession.InputResult.NOT_CLAIMED,
                session.tryAttack(fixture.players.get(0), fixture.players.get(1)));
        session.phase = SessionPhase.RUNNING;
        assertEquals(GameSession.InputResult.HANDLED,
                session.tryAttack(fixture.players.get(0), fixture.players.get(1)));
        assertEquals(1, logic.attacks);
        assertEquals(GameSession.InputResult.REJECTED,
                session.tryAttack(fixture.players.get(0), fixture.players.get(1)),
                "同一 tick 的重复回调不能重复触发，但仍要消费输入");
        assertEquals(1, logic.attacks);

        session.phaseTicks++;
        assertEquals(GameSession.InputResult.HANDLED,
                session.tryAttack(fixture.players.get(0), fixture.players.get(2)));
        assertEquals(2, logic.attacks);

        fixture.member(session, 1).state = MemberState.LEFT;
        assertEquals(GameSession.InputResult.NOT_CLAIMED,
                session.tryAttack(fixture.players.get(0), fixture.players.get(1)),
                "已退出目标不属于专用输入，保持原版 PVP");
        fixture.member(session, 1).state = MemberState.ACTIVE;
        fixture.players.get(0).stubLevel = fixture.otherLevel;
        assertEquals(GameSession.InputResult.NOT_CLAIMED,
                session.tryAttack(fixture.players.get(0), fixture.players.get(1)),
                "无效参与者不属于专用输入");
    }

    @Test
    void unhandledAttackIsConsumedWithoutAdvancingSuccessCooldown() throws Exception {
        Fixture fixture = new Fixture(GameType.HOT_POTATO, 2);
        RecordingLogic logic = new RecordingLogic();
        logic.claimAttacks = true;
        GameSession session = fixture.session(logic);
        fixture.joinAll(session);
        session.phase = SessionPhase.RUNNING;

        assertEquals(GameSession.InputResult.REJECTED,
                session.tryAttack(fixture.players.get(0), fixture.players.get(1)));
        assertEquals(GameSession.InputResult.REJECTED,
                session.tryAttack(fixture.players.get(0), fixture.players.get(1)));
        assertEquals(2, logic.attacks, "未处理不等于成功，不能推进成功冷却");
    }

    @Test
    void hotPotatoOnlyHolderClaimsAndRejectsInvalidTargets() throws Exception {
        Fixture fixture = new Fixture(GameType.HOT_POTATO, 3);
        HotPotatoGame potato = new HotPotatoGame();
        GameSession session = fixture.session(potato);
        fixture.joinAll(session);
        session.phase = SessionPhase.RUNNING;
        setPosition(fixture.players.get(0), 0, 64, 0);
        setPosition(fixture.players.get(1), 1, 64, 0);
        setPosition(fixture.players.get(2), 2, 64, 0);

        Field holderField = HotPotatoGame.class.getDeclaredField("holder");
        holderField.setAccessible(true);
        holderField.set(potato, fixture.players.get(0).getUUID());

        // 非持有者的攻击不属于传递操作，保留原版 PVP
        assertEquals(GameSession.InputResult.NOT_CLAIMED,
                session.tryAttack(fixture.players.get(1), fixture.players.get(2)));
        // 持有者攻击已淘汰成员：目标不再参与，保持原版 PVP，不按传递处理
        fixture.member(session, 1).state = MemberState.ELIMINATED;
        assertEquals(GameSession.InputResult.NOT_CLAIMED,
                session.tryAttack(fixture.players.get(0), fixture.players.get(1)));
        assertEquals(fixture.players.get(0).getUUID(), holderField.get(potato));

        // 有效目标：持有者的攻击才被接管并完成传递
        fixture.member(session, 1).state = MemberState.ACTIVE;
        assertEquals(GameSession.InputResult.HANDLED,
                session.tryAttack(fixture.players.get(0), fixture.players.get(1)));
        assertEquals(fixture.players.get(1).getUUID(), holderField.get(potato));
    }

    @Test
    void ordinaryGameAttackKeepsVanillaPvp() throws Exception {
        Fixture fixture = new Fixture(GameType.GRASS_IS_LAVA, 2);
        RecordingLogic logic = new RecordingLogic();
        GameSession session = fixture.session(logic);
        fixture.joinAll(session);
        session.phase = SessionPhase.RUNNING;

        assertEquals(GameSession.InputResult.NOT_CLAIMED,
                session.tryAttack(fixture.players.get(0), fixture.players.get(1)));
        assertEquals(0, logic.attacks, "未声明专用攻击的玩法不能消费 PVP");
    }

    private static final class RecordingLogic implements GameLogic {
        final List<String> events = new ArrayList<>();
        final List<Leave> leaves = new ArrayList<>();
        int endCount;
        int attacks;
        boolean handleAttacks;
        boolean claimAttacks;

        @Override
        public boolean claimsAttack(GameSession session, ServerPlayer attacker, ServerPlayer victim) {
            return claimAttacks;
        }

        @Override
        public boolean onAttack(GameSession session, ServerPlayer attacker, ServerPlayer victim) {
            attacks++;
            return handleAttacks;
        }

        @Override
        public void onPlayerLeave(GameSession session, UUID playerId, ServerPlayer player, boolean eliminated) {
            long eliminatedStates = session.allMembers().stream()
                    .filter(member -> member.state == MemberState.ELIMINATED)
                    .count();
            leaves.add(new Leave(playerId, session.activeCount(), eliminatedStates, player == null));
            events.add("leave");
        }

        @Override
        public void onEnd(GameSession session) {
            endCount++;
            events.add("end");
        }
    }

    private static final class Fixture {
        final AirLevel level = unsafe(AirLevel.class);
        final AirLevel otherLevel = unsafe(AirLevel.class);
        final GameType type;
        final List<StubPlayer> players = new ArrayList<>();
        final Map<UUID, ServerPlayer> online = new LinkedHashMap<>();

        Fixture(GameType type, int count) throws Exception {
            this.type = type;
            for (int i = 0; i < count; i++) {
                StubPlayer player = unsafe(StubPlayer.class);
                player.id = UUID.randomUUID();
                player.stubLevel = level;
                setPosition(player, i, 64, 0);
                players.add(player);
                online.put(player.id, player);
            }
        }

        GameSession session(GameLogic logic) {
            return new GameSession(type, players.get(0), logic,
                    id -> online.get(id));
        }

        void joinAll(GameSession session) {
            for (StubPlayer player : players) {
                assertTrue(session.addPlayer(player));
            }
        }

        GameMember member(GameSession session, int index) {
            return session.member(players.get(index).id);
        }
    }

    private static final class StubPlayer extends ServerPlayer {
        UUID id;
        ServerLevel stubLevel;
        boolean dead;
        boolean spectator;

        @SuppressWarnings("unused")
        private StubPlayer() { super(null, null, null, null); }

        @Override public UUID getUUID() { return id; }
        @Override public ServerLevel level() { return stubLevel; }
        @Override public BlockPos blockPosition() { return BlockPos.ZERO; }
        @Override public boolean isAlive() { return !dead; }
        @Override public boolean isDeadOrDying() { return dead; }
        @Override public boolean isSpectator() { return spectator; }
        @Override public boolean onGround() { return true; }
        @Override public boolean isInWater() { return false; }
        @Override public boolean isInLava() { return false; }
        @Override public boolean isPassenger() { return false; }
        @Override public net.minecraft.world.item.ItemStack getMainHandItem() {
            return net.minecraft.world.item.ItemStack.EMPTY;
        }
        @Override public boolean hasLineOfSight(net.minecraft.world.entity.Entity entity) { return true; }
        @Override public boolean isWithinAttackRange(net.minecraft.world.item.ItemStack stack,
                                                     net.minecraft.world.phys.AABB box, double margin) {
            return true;
        }
        @Override public float getAttackStrengthScale(float adjustTicks) { return 1.0f; }
        @Override public void resetAttackStrengthTicker() { }
        @Override public Component getName() { return Component.literal("p-" + id.toString().substring(0, 4)); }
        List<String> messages;
        boolean failMessages;

        @Override public void sendSystemMessage(Component message) {
            if (failMessages) {
                throw new IllegalStateException("disconnected");
            }
            if (messages != null) {
                messages.add(message.getString());
            }
        }
    }

    @SuppressWarnings("unused")
    private static final class ResultsServer extends DedicatedServer {
        Path world;

        ResultsServer() {
            super(null, null, null, null, java.util.Optional.empty(), null, null, null, null, null);
        }

        @Override
        public Path getWorldPath(LevelResource resource) {
            return world;
        }
    }

    private static final class AirLevel extends ServerLevel {
        private AirLevel() {
            //#if MC >= 260400
            //$$ super(null, null, null, null, null, null, null, false);
            //#else
            super(null, null, null, null, null, null, false, 0L, null, false);
            //#endif
        }
        @Override public void broadcastEntityEvent(net.minecraft.world.entity.Entity entity, byte event) { }
    }

    private static void setPosition(ServerPlayer player, double x, double y, double z) throws Exception {
        Field field = net.minecraft.world.entity.Entity.class.getDeclaredField("position");
        field.setAccessible(true);
        field.set(player, new Vec3(x, y, z));
    }

    @SuppressWarnings("unchecked")
    private static <T> T unsafe(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        Unsafe unsafe = (Unsafe) field.get(null);
        return (T) unsafe.allocateInstance(type);
    }
}
