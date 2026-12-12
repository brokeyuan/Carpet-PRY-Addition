package me.primaryuan.carpet.replay.storage;

import me.primaryuan.carpet.replay.common.ReplayAccess;
import me.primaryuan.carpet.replay.common.ReplayData;
import me.primaryuan.carpet.replay.common.ReplayFormatException;
import me.primaryuan.carpet.replay.common.ReplayLimits;
import me.primaryuan.carpet.replay.common.ReplayMetadata;
import me.primaryuan.carpet.replay.common.ReplayNames;
import me.primaryuan.carpet.replay.common.ReplayPermissions;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 录像文件存储：{@code <存档>/carpet-pry-addition/replay/recordings/<recordingId>.repry}。
 * 文件名使用稳定录像 ID，名称只存在于元数据，因此同名并发不会覆盖另一份录像；
 * 写入走有界 IO 队列 + 原子替换；读取与写入资源预算一致。
 * 自动轮换只保护创作者自己的收藏，不把任意访问者的收藏变成永久占位授权。
 */
public final class ReplayStorage
{
    private static final Logger LOGGER = LogManager.getLogger("CarpetPrimaryuan");
    private static final String ROOT_FOLDER = "carpet-pry-addition";
    private static final String REPLAY_FOLDER = "replay";
    private static final String RECORDINGS = "recordings";
    private static final String CHECKPOINTS = "checkpoints";
    private static final String FAVORITES = "favorites";
    private static final String SUFFIX = ".repry";

    private static final AtomicInteger PENDING_SAVES = new AtomicInteger();
    private static final AtomicLong PENDING_BYTES = new AtomicLong();
    private static final java.util.concurrent.ConcurrentHashMap<String, AtomicInteger> PENDING_BY_OWNER =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<Path, CheckpointWrite> CHECKPOINT_WRITING =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static final class CheckpointWrite
    {
        volatile boolean cancelled;
    }

    private static final ThreadPoolExecutor IO = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(ReplayLimits.MAX_PENDING_SAVES),
            r ->
            {
                Thread t = new Thread(r, "pry-replay-io");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.AbortPolicy());

    private ReplayStorage() {}

    public static String ROOT_FOLDER()
    {
        return ROOT_FOLDER;
    }

    public static String REPLAY_FOLDER()
    {
        return REPLAY_FOLDER;
    }

    public static String FAVORITES_FOLDER()
    {
        return FAVORITES;
    }

    /** 录像元信息（列表/定位/悬停用） */
    public record ReplayEntry(String name, String recordingId, long createdAt, int durationTicks,
                              String ownerUuid, String ownerName, ReplayAccess access,
                              String initialDimension, double initialX, double initialY, double initialZ,
                              boolean recovered)
    {
    }

    public static Path file(MinecraftServer server, String recordingId)
    {
        return recordingFile(dir(server, RECORDINGS), recordingId);
    }

    private static Path recordingFile(Path directory, String recordingId)
    {
        if (!ReplayNames.isValidId(recordingId))
        {
            throw new IllegalArgumentException("录像标识非法");
        }
        return directory.resolve(recordingId + SUFFIX);
    }

    public static Path dir(MinecraftServer server, String child)
    {
        return server.getWorldPath(LevelResource.ROOT)
                .resolve(ROOT_FOLDER)
                .resolve(REPLAY_FOLDER)
                .resolve(child);
    }

    // ==================== 列表 ====================

    public static List<ReplayEntry> listAll(MinecraftServer server)
    {
        return listAll(dir(server, RECORDINGS));
    }

    public static List<ReplayEntry> listVisible(MinecraftServer server, String viewerUuid, boolean admin)
    {
        return listVisible(listAll(server), viewerUuid, admin);
    }

    static List<ReplayEntry> listVisible(List<ReplayEntry> entries, String viewerUuid, boolean admin)
    {
        return entries.stream()
                .filter(entry -> ReplayPermissions.canView(entry.access(), entry.ownerUuid(), viewerUuid, admin))
                .toList();
    }

    private static Path indexedDirectory;
    private static List<ReplayEntry> indexedEntries;

    static synchronized void openCatalog(Path directory)
    {
        indexedDirectory = directory;
        indexedEntries = null;
        listAll(directory);
    }

    public static synchronized void closeCatalog()
    {
        indexedDirectory = null;
        indexedEntries = null;
    }

    static synchronized List<ReplayEntry> listAll(Path directory)
    {
        boolean indexed = directory.equals(indexedDirectory);
        if (indexed && indexedEntries != null)
        {
            return indexedEntries;
        }
        List<ReplayEntry> entries = new ArrayList<>();
        if (!Files.notExists(directory))
        {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory, "*" + SUFFIX))
            {
                for (Path path : stream)
                {
                    ReplayEntry entry = readEntry(path);
                    if (entry != null)
                    {
                        entries.add(entry);
                    }
                }
            }
            catch (IOException e)
            {
                LOGGER.error("[replay] 列出录像失败: {}", directory, e);
                return List.of();
            }
        }
        entries.sort(java.util.Comparator.comparingLong(ReplayEntry::createdAt).reversed());
        List<ReplayEntry> snapshot = List.copyOf(entries);
        if (indexed)
        {
            indexedEntries = snapshot;
        }
        return snapshot;
    }

    // Called under the same lock as the successful move or delete.
    private static void updateCatalog(Path path, String id, ReplayEntry replacement)
    {
        if (indexedEntries == null || !path.getParent().equals(indexedDirectory))
        {
            return;
        }
        List<ReplayEntry> entries = new ArrayList<>(indexedEntries);
        entries.removeIf(entry -> entry.recordingId().equals(id));
        if (replacement != null)
        {
            entries.add(replacement);
            entries.sort(java.util.Comparator.comparingLong(ReplayEntry::createdAt).reversed());
        }
        indexedEntries = List.copyOf(entries);
    }

    public static List<ReplayEntry> listOwned(MinecraftServer server, String ownerUuid)
    {
        List<ReplayEntry> out = new ArrayList<>();
        for (ReplayEntry e : listAll(server))
        {
            if (e.ownerUuid().equals(ownerUuid))
            {
                out.add(e);
            }
        }
        return out;
    }

    public static ReplayEntry entry(MinecraftServer server, String recordingId)
    {
        if (!ReplayNames.isValidId(recordingId))
        {
            return null;
        }
        Path p = file(server, recordingId);
        return Files.isRegularFile(p) ? readEntry(p) : null;
    }

    /** 只读文件头（gzip 流式），不整段解码 */
    private static ReplayEntry readEntry(Path file)
    {
        try (var gis = new java.util.zip.GZIPInputStream(Files.newInputStream(file), 1 << 14);
             var in = new DataInputStream(gis))
        {
            int fmt = in.readInt();
            if (fmt != ReplayMetadata.FORMAT_VERSION)
            {
                return null;
            }
            String id = in.readUTF();
            String ownerUuid = in.readUTF();
            String ownerName = in.readUTF();
            String name = in.readUTF();
            long createdAt = in.readLong();
            int duration = in.readInt();
            ReplayAccess access = ReplayAccess.byOrdinal(in.readByte());
            String dim = in.readUTF();
            double x = in.readDouble();
            double y = in.readDouble();
            double z = in.readDouble();
            in.readFloat();
            in.readFloat();
            boolean recovered = in.readBoolean();
            if (!ReplayNames.isValidId(id) || duration <= 0 || duration > ReplayLimits.MAX_DURATION_TICKS)
            {
                return null;
            }
            return new ReplayEntry(name, id, createdAt, duration, ownerUuid, ownerName, access,
                    dim, x, y, z, recovered);
        }
        catch (Exception e)
        {
            return null;
        }
    }

    // ==================== 保存 ====================

    public static String saveBlockReason(MinecraftServer server, ReplayData data)
    {
        if (data == null)
        {
            return "没有录像数据";
        }
        ReplayMetadata m = data.metadata;
        if (!ReplayNames.isValidId(m.recordingId))
        {
            return "录像标识非法";
        }
        if (!ReplayNames.isValid(m.name))
        {
            return "名称非法";
        }
        if (m.durationTicks <= 0)
        {
            return "没有有效录制内容";
        }
        if (m.durationTicks > ReplayLimits.MAX_DURATION_TICKS)
        {
            return "超过单段时长上限";
        }
        if (data.participants.isEmpty())
        {
            return "没有参与者";
        }
        if (Files.exists(file(server, m.recordingId)))
        {
            return "录像标识冲突（已存在同 ID 文件）";
        }
        if (nameExists(server, m.ownerUuid, m.name, m.recordingId))
        {
            return "同名录像已存在";
        }
        return null;
    }

    /** 保存时名称冲突的保守方案：换一个同所有者下唯一的名称，绝不覆盖另一份录像 */
    public static String uniqueName(MinecraftServer server, String ownerUuid, String base)
    {
        return availableName(listAll(server), ownerUuid, base, false);
    }

    private static String availableName(List<ReplayEntry> entries, String owner, String base, boolean recovered)
    {
        var occupied = new java.util.HashSet<String>();
        for (ReplayEntry entry : entries)
        {
            if (entry.ownerUuid().equals(owner))
            {
                occupied.add(entry.name());
            }
        }
        String stem = base == null || base.isEmpty() ? "录像" : base;
        for (int number = recovered ? 1 : 2; ; number++)
        {
            String suffix = recovered ? "-恢复" : "";
            if (number > 1)
            {
                suffix += "-" + number;
            }
            int length = Math.min(stem.length(), ReplayLimits.MAX_NAME_LENGTH - suffix.length());
            String candidate = stem.substring(0, length) + suffix;
            if (!occupied.contains(candidate))
            {
                return candidate;
            }
        }
    }

    public static boolean nameExists(MinecraftServer server, String ownerUuid, String name, String exceptId)
    {
        return nameExists(dir(server, RECORDINGS), ownerUuid, name, exceptId);
    }

    private static boolean nameExists(Path recordings, String ownerUuid, String name, String exceptId)
    {
        for (ReplayEntry e : listAll(recordings))
        {
            if (e.ownerUuid().equals(ownerUuid) && e.name().equals(name) && !e.recordingId().equals(exceptId))
            {
                return true;
            }
        }
        return false;
    }

    public static String startBlockReason(MinecraftServer server, String ownerUuid)
    {
        List<ReplayEntry> entries = listOwned(server, ownerUuid);
        int effective = entries.size() + pendingFor(ownerUuid);
        if (effective < ReplayLimits.MAX_PER_PLAYER)
        {
            return null;
        }
        List<String> favIds = ReplayFavorites.list(server, ownerUuid);
        if (favIds == null)
        {
            return "录像已满且收藏无法读取，请先检查收藏文件";
        }
        boolean allFavorited = entries.stream().allMatch(e -> favIds.contains(e.recordingId()));
        if (allFavorited)
        {
            return "录像已满（" + ReplayLimits.MAX_PER_PLAYER + " 段）且全部被收藏，请取消部分收藏或删除录像";
        }
        return null;
    }

    private static int pendingFor(String ownerUuid)
    {
        AtomicInteger n = PENDING_BY_OWNER.get(ownerUuid);
        return n == null ? 0 : n.get();
    }

    private static void changeOwnerPending(String ownerUuid, int delta)
    {
        if (ownerUuid == null)
        {
            return;
        }
        AtomicInteger n = PENDING_BY_OWNER.computeIfAbsent(ownerUuid, k -> new AtomicInteger());
        n.addAndGet(delta);
        if (n.get() <= 0)
        {
            PENDING_BY_OWNER.remove(ownerUuid, n);
        }
    }

    /**
     * 异步保存：主线程只做前置校验，编码与写盘在 IO 线程完成。
     * 保存结果由 IO 线程完成，停服时无需等待主线程回调。
     */
    public record SaveResult(boolean saved, String note) {}

    public record SaveRequest(boolean accepted, CompletableFuture<SaveResult> result)
    {
        static SaveRequest rejected(String reason)
        {
            return new SaveRequest(false, CompletableFuture.completedFuture(new SaveResult(false, reason)));
        }
    }

    // Writes are submitted by the server thread to one FIFO worker. Its last future also
    // covers every older checkpoint, independently of callbacks queued on the server thread.
    private static CompletableFuture<?> lastWrite = CompletableFuture.completedFuture(null);

    private static <T> CompletableFuture<T> submitWrite(java.util.function.Supplier<T> action)
    {
        CompletableFuture<T> result = CompletableFuture.supplyAsync(action, IO);
        lastWrite = result;
        return result;
    }

    public static SaveRequest saveAsync(MinecraftServer server, ReplayData data)
    {
        String reason = saveBlockReason(server, data);
        if (reason != null)
        {
            return SaveRequest.rejected(reason);
        }
        long estimate = estimateBytes(data);
        if (PENDING_BYTES.get() + estimate > ReplayLimits.MAX_PENDING_SAVE_BYTES)
        {
            return SaveRequest.rejected("保存队列内存已达上限");
        }
        String owner = data.metadata.ownerUuid;
        String id = data.metadata.recordingId;
        Path target = file(server, id);
        PENDING_SAVES.incrementAndGet();
        PENDING_BYTES.addAndGet(estimate);
        changeOwnerPending(owner, 1);
        try
        {
            return new SaveRequest(true, submitWrite(() -> {
                try
                {
                    if (!writeRecording(target, data, false))
                    {
                        return new SaveResult(false, "写入失败");
                    }
                    List<String> rotated = autoRotateOldest(server, owner, id);
                    String note = rotated.isEmpty() ? null : "已自动删除最早录像: " + String.join("、", rotated);
                    return new SaveResult(true, note);
                }
                finally
                {
                    releaseSaveBudget(owner, estimate);
                }
            }));
        }
        catch (RejectedExecutionException e)
        {
            releaseSaveBudget(owner, estimate);
            return SaveRequest.rejected("IO 队列已满");
        }
    }

    private static void releaseSaveBudget(String owner, long estimate)
    {
        PENDING_SAVES.decrementAndGet();
        PENDING_BYTES.addAndGet(-estimate);
        changeOwnerPending(owner, -1);
    }

    /** 停服保存失败的兜底：同步写一份检查点，开服按“异常恢复（非完整）”转换 */
    public static boolean saveCheckpointBlocking(MinecraftServer server, ReplayData data)
    {
        if (!ReplayNames.isValidId(data.metadata.recordingId))
        {
            return false;
        }
        return writeAtomic(checkpointFile(server, data.metadata.recordingId), data);
    }

    /** 同步保存（正常停服用）：直接编码落盘并等待结果，不依赖异步回调或守护线程 */
    public static boolean saveBlocking(MinecraftServer server, ReplayData data)
    {
        if (data != null && data.metadata.ownerUuid != null
                && nameExists(server, data.metadata.ownerUuid, data.metadata.name, data.metadata.recordingId))
        {
            data.metadata.name = uniqueName(server, data.metadata.ownerUuid, data.metadata.name);
        }
        String reason = saveBlockReason(server, data);
        if (reason != null)
        {
            LOGGER.error("[replay] 停服保存被拒绝: {} ({})", data == null ? "-" : data.metadata.name, reason);
            return false;
        }
        Path target = file(server, data.metadata.recordingId);
        boolean ok = writeAtomic(target, data);
        if (ok)
        {
            autoRotateOldest(server, data.metadata.ownerUuid, data.metadata.recordingId);
        }
        return ok;
    }

    /** 检查点异步写出：不参与数量轮换，不与正式保存争用同一路径 */
    public static boolean saveCheckpointAsync(MinecraftServer server, ReplayData data)
    {
        String id = data.metadata.recordingId;
        if (!ReplayNames.isValidId(id))
        {
            return false;
        }
        long estimate = estimateBytes(data);
        if (PENDING_BYTES.get() + estimate > ReplayLimits.MAX_PENDING_SAVE_BYTES)
        {
            return false;
        }
        Path target = checkpointFile(server, id);
        CheckpointWrite checkpoint = new CheckpointWrite();
        if (CHECKPOINT_WRITING.putIfAbsent(target, checkpoint) != null)
        {
            return false;
        }
        PENDING_BYTES.addAndGet(estimate);
        try
        {
            submitWrite(() ->
            {
                try
                {
                    return !checkpoint.cancelled && writeRecording(target, data, true, checkpoint);
                }
                catch (Exception e)
                {
                    LOGGER.warn("[replay] 检查点写入失败: {}", id, e);
                    return false;
                }
                finally
                {
                    PENDING_BYTES.addAndGet(-estimate);
                    CHECKPOINT_WRITING.remove(target, checkpoint);
                }
            });
            return true;
        }
        catch (RejectedExecutionException e)
        {
            PENDING_BYTES.addAndGet(-estimate);
            CHECKPOINT_WRITING.remove(target, checkpoint);
            return false;
        }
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

    /**
     * 自动轮换：数量超过上限时删除创作者最早且未被创作者自己收藏的录像。
     * 收藏文件不可读时宁可不删。
     */
    private static List<String> autoRotateOldest(MinecraftServer server, String ownerUuid, String keepId)
    {
        List<String> deleted = new ArrayList<>();
        List<ReplayEntry> entries = listOwned(server, ownerUuid);
        int over = Math.max(0, entries.size() - ReplayLimits.MAX_PER_PLAYER);
        if (over <= 0)
        {
            return deleted;
        }
        List<String> favIds = ReplayFavorites.list(server, ownerUuid);
        if (favIds == null)
        {
            LOGGER.error("[replay] 创作者收藏不可读，跳过自动轮换");
            return deleted;
        }
        for (ReplayEntry e : selectRotationCandidates(entries, favIds, keepId, over))
        {
            if (delete(server, e.recordingId()))
            {
                LOGGER.info("[replay] 自动轮换删除最早录像: {}", e.name());
                deleted.add(e.name());
            }
        }
        return deleted;
    }

    /** 已落盘数量超出上限的份数 */
    static int overCount(int entryCount)
    {
        return Math.max(0, entryCount - ReplayLimits.MAX_PER_PLAYER);
    }

    /** entries 按创建时间倒序；从最旧开始跳过刚写入 ID 与创作者收藏 */
    static List<ReplayEntry> selectRotationCandidates(List<ReplayEntry> entries, List<String> favIds,
                                                      String keepId, int over)
    {
        List<ReplayEntry> out = new ArrayList<>();
        for (int i = entries.size() - 1; i >= 0 && out.size() < over; i--)
        {
            ReplayEntry e = entries.get(i);
            if (e.recordingId().equals(keepId) || favIds.contains(e.recordingId()))
            {
                continue;
            }
            out.add(e);
        }
        return out;
    }

    // ==================== 载入/修改/删除 ====================

    public static ReplayData load(MinecraftServer server, String recordingId)
    {
        if (!ReplayNames.isValidId(recordingId))
        {
            return null;
        }
        Path target = file(server, recordingId);
        if (!Files.isRegularFile(target))
        {
            return null;
        }
        try
        {
            return readRecording(target);
        }
        catch (ReplayFormatException e)
        {
            LOGGER.error("[replay] 录像损坏，拒绝载入: {} ({})", target, e.getMessage());
            return null;
        }
        catch (IOException e)
        {
            LOGGER.error("[replay] 录像读取失败: {}", target, e);
            return null;
        }
    }

    public static boolean delete(MinecraftServer server, String recordingId)
    {
        if (!ReplayNames.isValidId(recordingId))
        {
            return false;
        }
        try
        {
            Path target = file(server, recordingId);
            synchronized (ReplayStorage.class)
            {
                boolean removed = Files.deleteIfExists(target);
                updateCatalog(target, recordingId, null);
                return removed;
            }
        }
        catch (IOException e)
        {
            LOGGER.error("[replay] 录像删除失败: {}", recordingId, e);
            return false;
        }
    }

    /** 改名只改元数据，文件名仍是稳定 ID */
    public static boolean rename(MinecraftServer server, String recordingId, String newName)
    {
        if (!ReplayNames.isValid(newName))
        {
            return false;
        }
        ReplayData data = load(server, recordingId);
        if (data == null || nameExists(server, data.metadata.ownerUuid, newName, recordingId))
        {
            return false;
        }
        data.metadata.name = newName;
        return writeAtomic(file(server, recordingId), data);
    }

    public static boolean setAccess(MinecraftServer server, String recordingId, ReplayAccess access)
    {
        ReplayData data = load(server, recordingId);
        if (data == null || access == null)
        {
            return false;
        }
        data.metadata.access = access;
        boolean ok = writeAtomic(file(server, recordingId), data);
        if (ok)
        {
            me.primaryuan.carpet.replay.phantom.PhantomEntityTracker.revalidateAccess(
                    server, recordingId, access, data.metadata.ownerUuid);
        }
        return ok;
    }

    // ==================== 检查点/恢复 ====================

    private static Path checkpointFile(MinecraftServer server, String id)
    {
        return recordingFile(dir(server, CHECKPOINTS), id);
    }

    public static synchronized boolean deleteCheckpoint(MinecraftServer server, String id)
    {
        if (!ReplayNames.isValidId(id))
        {
            return false;
        }
        Path target = checkpointFile(server, id);
        try
        {
            Files.deleteIfExists(target);
            CheckpointWrite checkpoint = CHECKPOINT_WRITING.get(target);
            if (checkpoint != null)
            {
                checkpoint.cancelled = true;
            }
            return true;
        }
        catch (IOException e)
        {
            LOGGER.warn("[replay] 检查点删除失败: {}", id, e);
            return false;
        }
    }

    /**
     * 开服恢复：崩溃遗留的检查点转成已结束录像，并明确标记 recovered。
     * 只恢复到最后可靠保存点；不恢复任务、不自动续录。
     */
    public static int recoverCheckpoints(MinecraftServer server)
    {
        Path recordings = dir(server, RECORDINGS);
        openCatalog(recordings);
        return recoverCheckpoints(dir(server, CHECKPOINTS), recordings);
    }

    static int recoverCheckpoints(Path checkpoints, Path recordings)
    {
        if (!Files.isDirectory(checkpoints))
        {
            return 0;
        }
        int recovered = 0;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(checkpoints, "*" + SUFFIX))
        {
            for (Path p : stream)
            {
                try
                {
                    if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    {
                        continue;
                    }
                    ReplayData data = readRecording(p);
                    Path target = recordingFile(recordings, data.metadata.recordingId);
                    // 正式录像已存在说明检查点只是迟到写入的旧快照，不能用它覆盖新内容
                    if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS))
                    {
                        ReplayData existing = readRecording(target);
                        if (!data.metadata.recordingId.equals(existing.metadata.recordingId)
                                || !data.metadata.ownerUuid.equals(existing.metadata.ownerUuid))
                        {
                            LOGGER.error("[replay] 正式录像与检查点身份不符，保留检查点: {}", p);
                            continue;
                        }
                        Files.deleteIfExists(p);
                        continue;
                    }
                    data.metadata.recoveredFromCrash = true;
                    data.diagnostics.captureLimitations.add(
                            "服务器异常中断：本录像恢复自最近一次自动检查点，可能缺少最后一段");
                    if (nameExists(recordings, data.metadata.ownerUuid, data.metadata.name, data.metadata.recordingId))
                    {
                        data.metadata.name = availableName(listAll(recordings), data.metadata.ownerUuid, data.metadata.name, true);
                    }
                    if (writeRecording(target, data, false))
                    {
                        Files.deleteIfExists(p);
                        recovered++;
                    }
                }
                catch (Exception e)
                {
                    LOGGER.error("[replay] 检查点恢复失败: {}", p, e);
                }
            }
        }
        catch (IOException e)
        {
            LOGGER.error("[replay] 检查点目录读取失败", e);
        }
        return recovered;
    }

    // ==================== IO 工具 ====================

    private static ReplayData readRecording(Path file) throws IOException, ReplayFormatException
    {
        if (Files.size(file) > ReplayLimits.MAX_FILE_BYTES)
        {
            throw new ReplayFormatException("录像超过大小上限");
        }
        try (var input = Files.newInputStream(file))
        {
            // 文件可能在检查大小后变更，读取本身也必须有界。
            ReplayData data = ReplayCodec.decode(input.readNBytes(ReplayLimits.MAX_FILE_BYTES + 1));
            if (!ReplayNames.isValidId(data.metadata.recordingId))
            {
                throw new ReplayFormatException("录像标识非法");
            }
            return data;
        }
    }

    /** 等待已排队写入完成（正常停服用，不依赖守护线程碰巧跑完） */
    public static boolean flushBlocking()
    {
        return flushBlocking(java.time.Duration.ofSeconds(15));
    }

    public static boolean flushBlocking(java.time.Duration timeout)
    {
        try
        {
            lastWrite.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        }
        catch (java.util.concurrent.ExecutionException error)
        {
            // The FIFO worker has completed every write, even if its final task failed.
            LOGGER.error("[replay] 后台写入异常", error.getCause());
        }
        catch (java.util.concurrent.TimeoutException error)
        {
            return false;
        }
        catch (InterruptedException error)
        {
            Thread.currentThread().interrupt();
            return false;
        }
        lastWrite = CompletableFuture.completedFuture(null);
        return true;
    }

    private static boolean writeAtomic(Path target, ReplayData data)
    {
        return writeRecording(target, data, true);
    }

    private static boolean writeRecording(Path target, ReplayData data, boolean replaceExisting)
    {
        return writeRecording(target, data, replaceExisting, null);
    }

    private static boolean writeRecording(Path target, ReplayData data, boolean replaceExisting,
                                          CheckpointWrite checkpoint)
    {
        Path tmp = null;
        try
        {
            byte[] bytes = ReplayCodec.encode(data);
            if (bytes.length > ReplayLimits.MAX_FILE_BYTES)
            {
                LOGGER.error("[replay] 编码超过大小上限: {} 字节", bytes.length);
                return false;
            }
            Files.createDirectories(target.getParent());
            tmp = Files.createTempFile(target.getParent(), target.getFileName() + ".tmp-", "");
            Files.write(tmp, bytes);
            synchronized (ReplayStorage.class)
            {
                // Discard can invalidate a checkpoint while it is being encoded.
                if (checkpoint != null && checkpoint.cancelled)
                {
                    return false;
                }
                if (replaceExisting)
                {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                }
                else
                {
                    // 恢复时禁止替换；ATOMIC_MOVE 在目标存在时允许覆盖，不能用于此分支。
                    Files.move(tmp, target);
                }
                tmp = null;
                if (checkpoint == null) {
                    // Only a successfully published replacement can supersede a queued snapshot.
                    CheckpointWrite older = CHECKPOINT_WRITING.get(target);
                    if (older != null) older.cancelled = true;
                }
                if (target.getParent().equals(indexedDirectory))
                {
                    updateCatalog(target, data.metadata.recordingId, readEntry(target));
                }
            }
            return true;
        }
        catch (IOException e)
        {
            LOGGER.error("[replay] 录像保存失败: {}", target, e);
            return false;
        }
        catch (Exception e)
        {
            LOGGER.error("[replay] 录像编码异常，保存放弃: {}", target, e);
            return false;
        }
        finally
        {
            if (tmp != null)
            {
                try
                {
                    Files.deleteIfExists(tmp);
                }
                catch (IOException e)
                {
                    LOGGER.warn("[replay] 录像临时文件删除失败: {}", tmp, e);
                }
            }
        }
    }
}
