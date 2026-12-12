package me.primaryuan.carpet.replay.storage;

import me.primaryuan.carpet.replay.common.ReplayData;
import me.primaryuan.carpet.replay.common.ReplayLimits;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/** 正式录像和检查点共享单线程 FIFO 与内存预算，只有正式录像占用所有者名额。 */
final class ReplayWriteQueue
{
    private static final Logger LOGGER = LogManager.getLogger("CarpetPrimaryuan");
    private final Map<String, Integer> pendingByOwner = new HashMap<>();
    private final Map<Path, Checkpoint> checkpoints = new HashMap<>();
    private long pendingBytes;
    private CompletableFuture<?> lastWrite = CompletableFuture.completedFuture(null);

    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(ReplayLimits.MAX_PENDING_SAVES),
            r ->
            {
                Thread t = new Thread(r, "pry-replay-io");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.AbortPolicy());

    static final class Checkpoint
    {
        private volatile boolean cancelled;

        boolean cancelled()
        {
            return cancelled;
        }
    }

    synchronized int pendingFor(String owner)
    {
        return pendingByOwner.getOrDefault(owner, 0);
    }

    synchronized <T> CompletableFuture<T> save(ReplayData data, Supplier<T> write)
    {
        long bytes = estimateBytes(data);
        if (pendingBytes + bytes > ReplayLimits.MAX_PENDING_SAVE_BYTES)
        {
            throw new RejectedExecutionException("保存队列内存已达上限");
        }
        String owner = data.metadata.ownerUuid;
        CompletableFuture<T> result = new CompletableFuture<>();
        pendingByOwner.merge(owner, 1, Integer::sum);
        pendingBytes += bytes;
        try
        {
            // 调用方取消结果订阅不能取消写盘或提前解除停服等待。
            lastWrite = CompletableFuture.supplyAsync(() -> {
                try
                {
                    return write.get();
                }
                finally
                {
                    releaseSave(owner, bytes);
                }
            }, worker).whenComplete((outcome, error) -> {
                if (error == null)
                {
                    result.complete(outcome);
                }
                else
                {
                    result.completeExceptionally(error);
                }
            });
            return result;
        }
        catch (RejectedExecutionException error)
        {
            releaseSave(owner, bytes);
            throw new RejectedExecutionException("IO 队列已满", error);
        }
    }

    private synchronized void releaseSave(String owner, long bytes)
    {
        pendingBytes -= bytes;
        pendingByOwner.compute(owner, (key, count) -> count == 1 ? null : count - 1);
    }

    synchronized boolean checkpoint(Path path, ReplayData live, Supplier<ReplayData> snapshot,
                                    BiConsumer<ReplayData, Checkpoint> write)
    {
        if (checkpoints.containsKey(path) || worker.getQueue().remainingCapacity() == 0)
        {
            return false;
        }
        long bytes = estimateBytes(live);
        if (pendingBytes + bytes > ReplayLimits.MAX_PENDING_SAVE_BYTES)
        {
            return false;
        }
        // 录制线程冻结可变轨道，后台只接收已经独立的快照。
        ReplayData frozen = snapshot.get();
        Checkpoint token = new Checkpoint();
        checkpoints.put(path, token);
        pendingBytes += bytes;
        try
        {
            lastWrite = CompletableFuture.runAsync(() -> {
                try
                {
                    if (!token.cancelled())
                    {
                        write.accept(frozen, token);
                    }
                }
                catch (RuntimeException error)
                {
                    LOGGER.warn("[replay] 检查点写入失败: {}", path, error);
                }
                finally
                {
                    releaseCheckpoint(path, bytes);
                }
            }, worker);
            return true;
        }
        catch (RejectedExecutionException error)
        {
            releaseCheckpoint(path, bytes);
            return false;
        }
    }

    private synchronized void releaseCheckpoint(Path path, long bytes)
    {
        checkpoints.remove(path);
        pendingBytes -= bytes;
    }

    /** 调用方在文件发布锁内执行，确保旧快照无法覆盖同步写入或撤销删除。 */
    synchronized void cancelCheckpoint(Path path)
    {
        Checkpoint token = checkpoints.get(path);
        if (token != null)
        {
            token.cancelled = true;
        }
    }

    boolean flush(Duration timeout)
    {
        CompletableFuture<?> barrier;
        synchronized (this)
        {
            barrier = lastWrite;
        }
        try
        {
            barrier.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        }
        catch (ExecutionException error)
        {
            LOGGER.error("[replay] 后台写入异常", error.getCause());
        }
        catch (TimeoutException error)
        {
            return false;
        }
        catch (InterruptedException error)
        {
            Thread.currentThread().interrupt();
            return false;
        }
        synchronized (this)
        {
            // 等待期间可能已有新写入，不能丢掉它的停服等待凭据。
            if (lastWrite == barrier)
            {
                lastWrite = CompletableFuture.completedFuture(null);
            }
        }
        return true;
    }

    private static long estimateBytes(ReplayData data)
    {
        long ticks = 0;
        for (var p : data.participants)
        {
            for (var seg : p.segments)
            {
                ticks += Math.max(0, seg.duration());
            }
        }
        return 4096L + data.participants.size() * 512L + ticks * 24L;
    }
}
