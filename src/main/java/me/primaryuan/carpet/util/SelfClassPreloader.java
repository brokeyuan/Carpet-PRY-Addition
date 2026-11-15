package me.primaryuan.carpet.util;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * 停服加固第一层：启动期把模组自身的全部类预读进内存——
 * {@code Class.forName(name, false)} 只加载不执行静态初始化，零行为副作用。
 *
 * <p>动机：运行期 mods JAR 被覆盖后，停服回调首次引用的类（如头颅换肤的
 * WornHead、无分身会话时的 CloneInstanceRegistry）会按类加载器缓存的旧偏移
 * 去读新文件内容，抛 ZipException 打断优雅停服。Igny 等模组靠"停服路径零懒
 * 加载"的架构天然免疫；本类用全量预加载达到同样效果——预加载完成后，本模组
 * 的任何类都常驻内存，停服与运行期都不再读 JAR。</p>
 *
 * <p>逐类容错：个别类加载失败（可选依赖解析等）只记录数量与名单，不阻断启动；
 * 这类类到停服也一样加载不了，不会更差。</p>
 *
 * <p>第二层：启动时记录自身 JAR 指纹（大小 + SHA-256），停服时以新句柄重读比对；
 * 运行期被覆盖则告警——预加载后停服不炸，但本次运行的仍是旧代码，需要显式提醒，
 * 避免换包错误悄悄失效。开发目录与纯 JVM 测试环境无 JAR 形态代码源，跳过比对。</p>
 */
public final class SelfClassPreloader {
    private static final Logger LOGGER = LogManager.getLogger("CarpetPrimaryuan");

    private static boolean preloaded;
    /** 停服比对用指纹（大小:SHA-256）；null 表示代码源非 JAR 文件，不检查 */
    private static volatile String fingerprint;

    private SelfClassPreloader() {}

    /** 预加载统计：成功数、失败数与失败名单（最多记 10 条） */
    record PreloadStats(int loaded, int failed, List<String> failures) {}

    /** 模组初始化调用；同一 JVM 只执行一次 */
    public static synchronized void preloadOwnClasses() {
        if (preloaded) return;
        preloaded = true;
        Path codeSource = ownCodeSource();
        if (codeSource == null) {
            LOGGER.info("停服加固：未定位到模组代码源，跳过类预加载");
            return;
        }
        if (Files.isRegularFile(codeSource)) {
            try {
                fingerprint = fingerprintOf(codeSource);
            } catch (IOException e) {
                LOGGER.warn("停服加固：读取自身 JAR 指纹失败，停服替换检测降级", e);
            }
        }
        PreloadStats stats = preloadFrom(codeSource);
        if (stats.failed() == 0) {
            LOGGER.info("停服加固v2：已预加载模组类 {} 个，运行期 JAR 被覆盖不再影响优雅停服", stats.loaded());
        } else {
            LOGGER.warn("停服加固v2：预加载模组类 {} 个，失败 {} 个：{}；失败类若在停服首次使用仍可能报错",
                    stats.loaded(), stats.failed(), String.join(", ", stats.failures()));
        }
    }

    /** 停服时以新句柄重读自身 JAR 并比对启动指纹；被覆盖或不可读则告警 */
    public static void warnIfJarReplaced() {
        if (fingerprint == null) return;
        Path codeSource = ownCodeSource();
        if (codeSource == null || !Files.isRegularFile(codeSource)) return;
        String current;
        try {
            current = fingerprintOf(codeSource);
        } catch (IOException e) {
            LOGGER.warn("停服加固：无法读取当前模组 JAR 指纹，怀疑文件在运行期间被替换", e);
            return;
        }
        if (!fingerprint.equals(current)) {
            LOGGER.warn("停服加固：模组 JAR 已在运行期间被替换，本次运行的仍是旧代码，"
                    + "新版本将在下次启动生效（换包请遵循：停服 → 确认进程退出 → 覆盖 → 启动）");
        }
    }

    private static Path ownCodeSource() {
        try {
            return Path.of(SelfClassPreloader.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
        } catch (Throwable t) {
            return null;
        }
    }

    static PreloadStats preloadFrom(Path codeSource) {
        int loaded = 0;
        int failed = 0;
        List<String> failures = new ArrayList<>();
        if (codeSource == null || !Files.exists(codeSource)) {
            return new PreloadStats(0, 0, failures);
        }
        List<String> names;
        try {
            names = ownClassNames(codeSource);
        } catch (IOException e) {
            LOGGER.warn("停服加固：枚举模组类失败，停服保护降级", e);
            return new PreloadStats(0, 0, failures);
        }
        ClassLoader loader = SelfClassPreloader.class.getClassLoader();
        for (String name : names) {
            try {
                Class.forName(name, false, loader);
                loaded++;
            } catch (Throwable t) {
                failed++;
                if (failures.size() < 10) {
                    failures.add(name + " (" + t.getClass().getSimpleName() + ")");
                }
            }
        }
        return new PreloadStats(loaded, failed, failures);
    }

    private static List<String> ownClassNames(Path codeSource) throws IOException {
        List<String> names = new ArrayList<>();
        if (Files.isDirectory(codeSource)) {
            try (Stream<Path> stream = Files.walk(codeSource)) {
                stream.filter(file -> file.getFileName().toString().endsWith(".class"))
                        .map(file -> codeSource.relativize(file).toString())
                        .forEach(relative -> addClassName(names, relative));
            }
        } else {
            try (JarFile jar = new JarFile(codeSource.toFile())) {
                var entries = jar.entries();
                while (entries.hasMoreElements()) {
                    addClassName(names, entries.nextElement().getName());
                }
            }
        }
        return names;
    }

    static void addClassName(List<String> names, String classPath) {
        String normalized = classPath.replace('\\', '/');
        if (!normalized.endsWith(".class")) return;
        // 先统一为点号类名，再做排除判断——排除前缀按点号形式书写
        String name = normalized.substring(0, normalized.length() - ".class".length()).replace('/', '.');
        if (name.endsWith("package-info") || name.endsWith("module-info")) return;
        // Mixin 类由 Mixin 系统在启动期加载与转换，普通 forName 按设计失败；
        // 它们也不在停服回调引用路径上，排除以避免误导性的失败名单
        if (name.startsWith("me.primaryuan.carpet.mixins.")) return;
        names.add(name);
    }

    /** 大小:SHA-256 指纹；读取失败向上抛，由调用方决定降级口径 */
    static String fingerprintOf(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
        long size = 0;
        try (var in = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
                size += read;
            }
        }
        return size + ":" + HexFormat.of().formatHex(digest.digest());
    }
}
