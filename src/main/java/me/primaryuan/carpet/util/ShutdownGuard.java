package me.primaryuan.carpet.util;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * 停服加固第二层：停服收尾逐个隔离。单个收尾失败只记日志、不外抛——
 * 保证世界保存、其它模组的停服收尾继续执行，而不是让一个回调的异常
 * 沿停服链向外传播（本次停服异常曾从 beforeShutdownServer 抛向 stopServer）。
 */
public final class ShutdownGuard {
    private static final Logger LOGGER = LogManager.getLogger("CarpetPrimaryuan");

    private ShutdownGuard() {}

    /** 执行单个停服收尾步骤；任何异常只记 ERROR，不向上传播 */
    public static void run(String name, Runnable action) {
        try {
            action.run();
        } catch (Throwable t) {
            LOGGER.error("停服收尾 {} 失败，已跳过该步以继续其余收尾", name, t);
        }
    }
}
