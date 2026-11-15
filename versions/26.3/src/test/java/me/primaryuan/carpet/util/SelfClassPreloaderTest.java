package me.primaryuan.carpet.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SelfClassPreloaderTest {
    @TempDir
    Path tempDir;

    private static Path ownCodeSource() throws Exception {
        return Path.of(SelfClassPreloader.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI());
    }

    @Test
    void preloadsClassesFromDirectoryRoot() throws Exception {
        var stats = SelfClassPreloader.preloadFrom(ownCodeSource());
        assertTrue(stats.loaded() > 0, "测试环境的类目录应至少加载一个类");
        assertEquals(0, stats.failed(), () -> "主类目录应全部可加载: " + stats.failures());
        assertTrue(stats.failures().isEmpty());
    }

    @Test
    void missingOrEmptyRootLoadsNothing() throws Exception {
        var missing = SelfClassPreloader.preloadFrom(tempDir.resolve("does-not-exist"));
        assertEquals(0, missing.loaded());
        assertEquals(0, missing.failed());
        var emptyDir = SelfClassPreloader.preloadFrom(Files.createDirectory(tempDir.resolve("empty")));
        assertEquals(0, emptyDir.loaded());
        assertEquals(0, emptyDir.failed());
    }

    @Test
    void fingerprintIsStableAndSensitiveToChanges() throws Exception {
        Path file = tempDir.resolve("mod.jar");
        Files.write(file, "payload".getBytes(StandardCharsets.UTF_8));
        String first = SelfClassPreloader.fingerprintOf(file);
        assertNotNull(first);
        assertTrue(first.contains(":"));
        assertEquals(first, SelfClassPreloader.fingerprintOf(file));
        Files.write(file, "payload!".getBytes(StandardCharsets.UTF_8));
        assertNotEquals(first, SelfClassPreloader.fingerprintOf(file));
    }

    @Test
    void classNameEnumerationSkipsNonClassEntries() throws Exception {
        Path dir = Files.createDirectories(tempDir.resolve("classes").resolve("me").resolve("test"));
        Files.writeString(dir.resolve("Dummy.class"), "not-real-bytecode");
        Files.writeString(tempDir.resolve("classes").resolve("me").resolve("package-info.class"), "meta");
        Files.writeString(tempDir.resolve("classes").resolve("README.txt"), "ignored");
        var stats = SelfClassPreloader.preloadFrom(tempDir.resolve("classes"));
        // Dummy.class 不是真实类字节码：逐类容错应计入失败而非抛出
        assertEquals(0, stats.loaded());
        assertEquals(1, stats.failed());
        assertEquals(1, stats.failures().size());
        assertTrue(stats.failures().get(0).startsWith("me.test.Dummy"), stats.failures().toString());
    }

    @Test
    void mixinPackageClassesAreExcludedRegardlessOfPathSeparator() {
        // 回归：排除判断必须作用在统一后的点号类名上（斜杠/反斜杠输入同样生效）
        List<String> names = new ArrayList<>();
        SelfClassPreloader.addClassName(names, "me/primaryuan/carpet/mixins/rule/FooMixin.class");
        SelfClassPreloader.addClassName(names, "me\\primaryuan\\carpet\\mixins\\rule\\BarMixin.class");
        SelfClassPreloader.addClassName(names, "me/primaryuan/carpet/util/Real.class");
        SelfClassPreloader.addClassName(names, "me/primaryuan/carpet/util/package-info.class");
        assertEquals(List.of("me.primaryuan.carpet.util.Real"), names);
    }

    @Test
    void warningHookToleratesMissingJarShape() {
        // 开发目录/纯 JVM 环境无 JAR 形态代码源：不得抛出
        SelfClassPreloader.warnIfJarReplaced();
        assertTrue(true);
    }
}
