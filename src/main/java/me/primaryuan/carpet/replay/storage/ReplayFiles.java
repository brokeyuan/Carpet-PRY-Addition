package me.primaryuan.carpet.replay.storage;

import me.primaryuan.carpet.replay.common.ReplayData;
import me.primaryuan.carpet.replay.common.ReplayFormatException;
import me.primaryuan.carpet.replay.common.ReplayLimits;
import me.primaryuan.carpet.replay.common.ReplayNames;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.function.Predicate;

/** 录像文件定位、有界读取和启动恢复。恢复成功后才移除原检查点。 */
final class ReplayFiles
{
    private static final Logger LOGGER = LogManager.getLogger("CarpetPrimaryuan");
    static final String SUFFIX = ".repry";

    private ReplayFiles() {}

    static Path recordingFile(Path directory, String recordingId)
    {
        if (!ReplayNames.isValidId(recordingId))
        {
            throw new IllegalArgumentException("录像标识非法");
        }
        return directory.resolve(recordingId + SUFFIX);
    }

    static ReplayData readRecording(Path file) throws IOException, ReplayFormatException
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

    static int recover(Path checkpoints, Path recordings, Predicate<ReplayData> publish)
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
                    if (publish.test(data))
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
}
