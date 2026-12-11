package me.primaryuan.carpet.handler.playerHead;

import com.google.common.collect.LinkedHashMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import me.primaryuan.carpet.util.TestRegistries;
import net.minecraft.SystemReport;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.debugchart.SampleLogger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.io.IOException;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** 共享查询的消费者隔离、代际失效与“入队后取消”复核。 */
class HeadSkinResolverTest {
    @BeforeAll static void bootstrap() { TestRegistries.bootstrap(); }

    @BeforeEach void reset() {
        HeadSkinResolver.clear();
        HeadSkinResolver.profileLookup = (server, name) -> {
            if (!(server instanceof TestServer test)) return null;
            try {
                test.gate.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException problem) {
                Thread.currentThread().interrupt();
            }
            test.fetches.incrementAndGet();
            return test.textured ? TestServer.texturedProfile() : null;
        };
    }

    @AfterEach void restoreLookup() {
        HeadSkinResolver.profileLookup = (server, name) -> null;
    }

    @Test void activeRequestReceivesResultOnServerThread() throws Exception {
        TestServer server = TestServer.withProfile();
        AtomicReference<HeadSkin> got = new AtomicReference<>();
        HeadSkinResolver.resolve(server, "Notch", got::set, problem -> fail(problem));

        server.awaitQueued(1);
        server.drain();
        assertNotNull(got.get());
        assertEquals("Notch", got.get().name());
    }

    @Test void cancelAfterCallbackWasQueuedStillDropsIt() throws Exception {
        TestServer server = TestServer.withProfile();
        AtomicInteger calls = new AtomicInteger();
        HeadSkinResolver.Request request = HeadSkinResolver.resolve(server, "Notch",
                skin -> calls.incrementAndGet(), problem -> fail(problem));

        server.awaitQueued(1);
        request.cancel();
        server.drain();
        assertEquals(0, calls.get(), "已入队的回调在取消后不得执行");
    }

    @Test void clearAfterCallbackWasQueuedDropsOldGeneration() throws Exception {
        TestServer server = TestServer.withProfile();
        AtomicInteger calls = new AtomicInteger();
        HeadSkinResolver.resolve(server, "Notch", skin -> calls.incrementAndGet(), problem -> fail(problem));

        server.awaitQueued(1);
        HeadSkinResolver.clear();
        server.drain();
        assertEquals(0, calls.get());
    }

    @Test void requestAfterClearStillWorksAndOldOneStaysDead() throws Exception {
        TestServer server = TestServer.withProfile();
        AtomicInteger oldCalls = new AtomicInteger();
        HeadSkinResolver.resolve(server, "Notch", skin -> oldCalls.incrementAndGet(), problem -> fail(problem));
        server.awaitQueued(1);

        HeadSkinResolver.clear();
        AtomicInteger newCalls = new AtomicInteger();
        HeadSkinResolver.resolve(server, "Notch", skin -> newCalls.incrementAndGet(), problem -> fail(problem));
        server.awaitQueued(2);

        server.drain();
        assertEquals(0, oldCalls.get(), "clear 前的旧请求不得复活");
        assertEquals(1, newCalls.get());
        assertEquals(2, server.fetches.get(), "clear 后同名查询应重新取得皮肤而不是复用旧缓存");
    }

    @Test void sameNameConsumersCancelIndependently() throws Exception {
        TestServer server = TestServer.blockedProfile();
        AtomicInteger first = new AtomicInteger();
        AtomicInteger second = new AtomicInteger();
        HeadSkinResolver.Request firstRequest = HeadSkinResolver.resolve(server, "Notch",
                skin -> first.incrementAndGet(), problem -> fail(problem));
        HeadSkinResolver.Request secondRequest = HeadSkinResolver.resolve(server, "Notch",
                skin -> second.incrementAndGet(), problem -> fail(problem));
        server.release();

        server.awaitQueued(2);
        firstRequest.cancel();
        server.drain();

        assertEquals(0, first.get(), "取消一方只丢弃该消费者");
        assertEquals(1, second.get(), "另一消费者仍应收到结果");
        assertTrue(secondRequest.isActive());
        assertEquals(1, server.fetches.get(), "同名请求共用一次查询");
    }

    @Test void serverSwitchInvalidatesOldRequests() throws Exception {
        TestServer firstServer = TestServer.withProfile();
        AtomicInteger firstCalls = new AtomicInteger();
        HeadSkinResolver.resolve(firstServer, "Notch", skin -> firstCalls.incrementAndGet(), problem -> fail(problem));
        firstServer.awaitQueued(1);

        TestServer secondServer = TestServer.withProfile();
        AtomicInteger secondCalls = new AtomicInteger();
        HeadSkinResolver.resolve(secondServer, "Notch", skin -> secondCalls.incrementAndGet(), problem -> fail(problem));
        secondServer.awaitQueued(1);

        firstServer.drain();
        secondServer.drain();
        assertEquals(0, firstCalls.get(), "服务器实例切换后旧结果不得交付");
        assertEquals(1, secondCalls.get());
    }

    @Test void cancelledFailureIsDropped() throws Exception {
        TestServer server = TestServer.withoutProfile();
        AtomicInteger failures = new AtomicInteger();
        HeadSkinResolver.Request request = HeadSkinResolver.resolve(server, "Missing",
                skin -> fail("不应成功"), problem -> failures.incrementAndGet());

        server.awaitQueued(1);
        request.cancel();
        server.drain();
        assertEquals(0, failures.get());
    }

    @Test void failureIsDeliveredWhileActive() throws Exception {
        TestServer server = TestServer.withoutProfile();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        HeadSkinResolver.resolve(server, "Missing", skin -> fail("不应成功"), failure::set);

        server.awaitQueued(1);
        server.drain();
        assertNotNull(failure.get());
    }

    /** 用 Unsafe 跳过复杂构造；只使用自行覆盖的线程/服务/状态方法。 */
    static final class TestServer extends MinecraftServer {
        // Unsafe 跳过字段初始化，实例字段在 create() 中显式赋值。
        private Queue<Runnable> queued;
        private AtomicInteger fetches;
        private volatile boolean stopped;
        private volatile CountDownLatch gate;
        private volatile boolean textured;

        TestServer() {
            //#if MC >= 260400
            //$$ super(null, null, null, null, Optional.empty(), null, null, null, null, false, null, 0L);
            //#else
            super(null, null, null, null, Optional.empty(), null, null, null, null, false, null);
            //#endif
        }

        static TestServer withProfile() throws Exception {
            return create(true, false);
        }

        static TestServer blockedProfile() throws Exception {
            return create(true, true);
        }

        static TestServer withoutProfile() throws Exception {
            return create(false, false);
        }

        private static TestServer create(boolean textured, boolean blocked) throws Exception {
            var unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
            unsafeField.setAccessible(true);
            TestServer server = (TestServer) ((Unsafe) unsafeField.get(null)).allocateInstance(TestServer.class);
            server.queued = new ConcurrentLinkedQueue<>();
            server.fetches = new AtomicInteger();
            server.gate = new CountDownLatch(blocked ? 1 : 0);
            server.textured = textured;
            return server;
        }

        static GameProfile texturedProfile() {
            LinkedHashMultimap<String, Property> properties = LinkedHashMultimap.create();
            properties.put("textures", new Property("textures", "texture-value", "signature-value"));
            return new GameProfile(UUID.nameUUIDFromBytes("Notch".getBytes()), "Notch",
                    new PropertyMap(properties));
        }

        void awaitQueued(int expected) throws InterruptedException {
            long deadline = System.currentTimeMillis() + 5000;
            while (queued.size() < expected && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(expected, queued.size(), "回调应已投递到服务器任务队列");
        }

        void release() {
            gate.countDown();
        }

        void drain() {
            Runnable task;
            while ((task = queued.poll()) != null) {
                task.run();
            }
        }

        @Override public boolean isStopped() {
            return stopped;
        }

        @Override public boolean isSameThread() {
            return false;
        }

        @Override public void execute(Runnable task) {
            queued.add(task);
        }

        @Override protected boolean initServer() throws IOException {
            return false;
        }

        @Override public LevelBasedPermissionSet operatorUserPermissions() {
            return null;
        }

        @Override public PermissionSet getFunctionCompilationPermissions() {
            return null;
        }

        @Override public boolean shouldRconBroadcast() {
            return false;
        }

        @Override protected SampleLogger getTickTimeLogger() {
            return null;
        }

        @Override public boolean isTickTimeLoggingEnabled() {
            return false;
        }

        @Override public SystemReport fillServerSystemReport(SystemReport report) {
            return report;
        }

        @Override public boolean isDedicatedServer() {
            return false;
        }

        @Override public int getRateLimitPacketsPerSecond() {
            return 0;
        }

        @Override public int getCommandSpamThresholdSeconds() {
            return 0;
        }

        @Override public int getChatSpamThresholdSeconds() {
            return 0;
        }

        @Override public boolean useNativeTransport() {
            return false;
        }

        @Override public boolean isPublished() {
            return false;
        }

        @Override public boolean shouldInformAdmins() {
            return false;
        }

        @Override public boolean isSingleplayerOwner(NameAndId nameAndId) {
            return false;
        }

        @Override public String getMotd() {
            return "test";
        }

        @Override public String getServerVersion() {
            return "test";
        }

        @Override public int getPlayerCount() {
            return 0;
        }

        @Override public int getMaxPlayers() {
            return 20;
        }
    }
}
