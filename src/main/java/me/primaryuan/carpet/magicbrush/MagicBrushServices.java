package me.primaryuan.carpet.magicbrush;

import net.minecraft.server.MinecraftServer;
import me.primaryuan.carpet.config.PryJsonStore;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Path;

/** 神笔马良服务定位：当前服务器实例、存档仓库与渲染器（单人切世界时整体换绑） */
public final class MagicBrushServices {

    private static MinecraftServer server;
    private static BrushRepository repository;
    private static BrushRenderer renderer;

    private MagicBrushServices() {}

    public static MinecraftServer server() {
        return server;
    }

    public static BrushRepository repository() {
        return repository;
    }

    public static BrushRenderer renderer() {
        return renderer;
    }

    /**
     * 服务器加载（attach）：加载存档并准备渲染器，但不创建显示。
     * 显示只在规则开启沿由 manager 触发一次重建；规则关闭启动时虚拟追踪为 0。
     */
    public static void onServerLoaded(MinecraftServer current) {
        MagicBrushManager.resetState();
        server = current;
        Path file = current.getWorldPath(LevelResource.ROOT)
                .resolve(PryJsonStore.FOLDER)
                .resolve("magicbrush.json");
        BrushStore store = new BrushStore(file, BrushStore.realIO(file));
        repository = new BrushRepository(store);
        repository.load();
        renderer = new BrushRenderer(repository);
    }

    /** 停止前：尽力提交活动笔，之后由调用方回收实体 */
    public static void onServerStopping(MinecraftServer current) {
        MagicBrushManager.endAll();
    }

    static BrushRenderer getRenderer() {
        return renderer;
    }

    /** 维度 ID 字符串（26.x 起 identifier，javap 实证） */
    public static String dimensionId(net.minecraft.server.level.ServerLevel level) {
        //#if MC < 12111
        //$$ return level.dimension().location().toString();
        //#else
        return level.dimension().identifier().toString();
        //#endif
    }

    /** 服务器关闭：释放全部引用并复位规则边沿（单人切世界不残留） */
    public static void onServerClosed(MinecraftServer current) {
        if (renderer != null) {
            renderer.clearAll();
        }
        if (repository != null) {
            repository.release();
        }
        MagicBrushManager.resetState();
        server = null;
        repository = null;
        renderer = null;
    }
}
