package me.primaryuan.carpet.handler.playerHead;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Util;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

//#if MC < 12110
//$$ import net.minecraft.world.level.block.entity.SkullBlockEntity;
//#endif

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * 皮肤来源查询：按玩家名异步解析皮肤纹理，带容量、过期与并发合并。
 *
 * <p>每个调用方得到独立的 {@link Request}。共享 Future 只在缓存/网络层复用，
 * 某个调用方取消只丢弃自己的回调，不影响同名请求的其它消费者。查询结果统一
 * 投递到发起查询的服务器线程，并在<b>真正执行回调时</b>再次核对请求、代际与
 * 服务器实例；服务器切换、停服或全局清理后旧代际结果不会交付。</p>
 */
public final class HeadSkinResolver {
    private static final Logger LOGGER = LogManager.getLogger("CarpetPrimaryuan");
    private static final int CACHE_LIMIT = 128;
    private static final long POSITIVE_TTL_MS = 10 * 60 * 1000L;
    private static final long NEGATIVE_TTL_MS = 60 * 1000L;
    private static final long TIMEOUT_MS = 10_000L;

    /** 一次调用方的查询凭据；取消后即使回调已排队也不会执行。 */
    public static final class Request {
        private final long generation;
        private volatile boolean active = true;

        private Request(long generation) {
            this.generation = generation;
        }

        /** @return 取消前是否仍有效 */
        public boolean cancel() {
            boolean wasActive = active;
            active = false;
            return wasActive;
        }

        public boolean isActive() {
            return active;
        }
    }

    private static final Object LOCK = new Object();
    private static final Map<String, Entry> CACHE = new LinkedHashMap<>(32, 0.75f, true);
    private static final Map<String, CompletableFuture<HeadSkin>> IN_FLIGHT = new HashMap<>();
    private static MinecraftServer boundServer;
    private static long generation;

    private HeadSkinResolver() {}

    /** 查询指定玩家名的皮肤；成功/失败回调都在服务器线程执行。 */
    public static Request resolve(MinecraftServer server, String name,
                                  Consumer<HeadSkin> success, Consumer<Throwable> failure) {
        if (server == null || name == null) return new Request(-1);
        String trimmed = name.trim();
        String key = trimmed.toLowerCase(Locale.ROOT);
        Request request;
        CompletableFuture<HeadSkin> future;
        Entry cached;
        synchronized (LOCK) {
            if (boundServer != server) {
                CACHE.clear();
                IN_FLIGHT.clear();
                boundServer = server;
                generation++;
            }
            request = new Request(generation);
            long now = System.currentTimeMillis();
            cached = CACHE.get(key);
            if (cached != null && cached.expiresAt <= now) {
                CACHE.remove(key);
                cached = null;
            }
            if (cached == null) {
                future = IN_FLIGHT.get(key);
                if (future == null) {
                    long startGeneration = generation;
                    future = start(server, trimmed);
                    IN_FLIGHT.put(key, future);
                    registerCleanup(server, key, trimmed, future, startGeneration);
                }
            } else {
                future = null;
            }
        }

        if (cached != null) {
            if (cached.skin != null) success.accept(cached.skin);
            else failure.accept(new IllegalStateException("皮肤来源不存在或没有纹理: " + trimmed));
            return request;
        }
        if (future == null) return request;
        future.whenComplete((skin, problem) -> runOnServer(request, server, () -> {
            if (skin != null) success.accept(skin);
            else failure.accept(problem != null ? problem : new IllegalStateException("皮肤查询结果为空"));
        }));
        return request;
    }

    /** 服务器切换、停服或整组功能下线时清空，旧代际请求永久失效。 */
    public static void clear() {
        synchronized (LOCK) {
            CACHE.clear();
            IN_FLIGHT.clear();
            boundServer = null;
            generation++;
        }
    }

    private static CompletableFuture<HeadSkin> start(MinecraftServer server, String name) {
        try {
            return raw(server, name)
                    .thenApply(skin -> {
                        if (skin == null || !skin.hasTexture()) {
                            throw new IllegalStateException("皮肤来源不存在或没有纹理: " + name);
                        }
                        return skin;
                    })
                    .orTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (RuntimeException problem) {
            CompletableFuture<HeadSkin> failed = new CompletableFuture<>();
            failed.completeExceptionally(problem);
            return failed;
        }
    }

    /** 完成后释放并发表并写入短时缓存；跨代际的旧结果不得污染新缓存。 */
    private static void registerCleanup(MinecraftServer server, String key, String name,
                                        CompletableFuture<HeadSkin> future, long startGeneration) {
        future.whenComplete((skin, problem) -> {
            synchronized (LOCK) {
                if (!IN_FLIGHT.remove(key, future)) return;
                if (boundServer == server && generation == startGeneration) remember(key, skin);
            }
            if (problem != null) {
                LOGGER.debug("[pry] 头颅皮肤解析失败: {}", name, problem);
            }
        });
    }

    private static CompletableFuture<HeadSkin> raw(MinecraftServer server, String name) {
        // 1.21.10+ 的 ProfileResolver 会先查服务端用户名缓存；离线模式会把名字映射到
        // 离线 UUID，查不到纹理。这里改为按名字查账号仓库并取会话档案，绕过离线缓存。
        //#if MC >= 12111
        return CompletableFuture.supplyAsync(() -> profileLookup.apply(server, name), Util.nonCriticalIoPool())
                .thenApply(HeadSkin::fromProfile);
        //#elseif MC >= 12110
        //$$ return CompletableFuture.supplyAsync(() -> profileLookup.apply(server, name))
        //$$         .thenApply(HeadSkin::fromProfile);
        //#else
        //$$ return SkullBlockEntity.fetchGameProfile(name)
        //$$         .thenApply(profile -> profile.map(HeadSkin::fromProfile).orElse(null));
        //#endif
    }

    //#if MC >= 12110
    /** 名称 → 账号档案；生产走账号仓库 + 会话服务，测试可替换为可控结果。 */
    static volatile BiFunction<MinecraftServer, String, GameProfile> profileLookup =
            HeadSkinResolver::lookupProfile;

    private static GameProfile lookupProfile(MinecraftServer server, String name) {
        try {
            var found = server.services().profileRepository().findProfileByName(name);
            if (found == null || found.isEmpty()) return null;
            var result = server.services().sessionService().fetchProfile(found.get().id(), true);
            return result == null ? null : result.profile();
        } catch (RuntimeException problem) {
            LOGGER.debug("[pry] 皮肤来源名称解析失败: {}", name, problem);
            return null;
        }
    }
    //#endif

    private static void remember(String key, HeadSkin skin) {
        long now = System.currentTimeMillis();
        long ttl = skin != null && skin.hasTexture() ? POSITIVE_TTL_MS : NEGATIVE_TTL_MS;
        CACHE.put(key, new Entry(skin, now + ttl));
        Iterator<Map.Entry<String, Entry>> iterator = CACHE.entrySet().iterator();
        while (CACHE.size() > CACHE_LIMIT && iterator.hasNext()) {
            iterator.next();
            iterator.remove();
        }
    }

    /**
     * 投递到服务器线程；判断放在实际执行体内，覆盖“已入队后又取消”的情况。
     */
    private static void runOnServer(Request request, MinecraftServer server, Runnable task) {
        Runnable guarded = () -> {
            if (server.isStopped() || !deliverable(request, server)) return;
            task.run();
        };
        if (server.isSameThread()) guarded.run();
        else server.execute(guarded);
    }

    private static boolean deliverable(Request request, MinecraftServer server) {
        synchronized (LOCK) {
            return request.active && request.generation == generation && boundServer == server;
        }
    }

    private record Entry(HeadSkin skin, long expiresAt) {}
}
