package me.primaryuan.carpet.replay.storage;

import net.minecraft.server.MinecraftServer;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;

public final class ReplayLibrary {
    private ReplayLibrary() {}

    /** 收藏文件读取失败时返回 empty，空列表表示筛选成功但没有可显示的录像。 */
    public static Optional<List<ReplayStorage.ReplayEntry>> entries(MinecraftServer server, String viewer,
                                                                       boolean admin, String source) {
        var visible = ReplayStorage.listVisible(server, viewer, admin);
        if ("mine".equals(source)) {
            return Optional.of(visible.stream().filter(e -> viewer.equals(e.ownerUuid())).toList());
        }
        if ("fav".equals(source)) {
            var favorites = ReplayFavorites.list(server, viewer);
            return filterFavorites(visible, favorites);
        }
        return Optional.of(visible);
    }

    static Optional<List<ReplayStorage.ReplayEntry>> filterFavorites(List<ReplayStorage.ReplayEntry> visible,
                                                                    List<String> favorites) {
        if (favorites == null) return Optional.empty();
        var ids = new HashSet<>(favorites);
        return Optional.of(visible.stream().filter(entry -> ids.contains(entry.recordingId())).toList());
    }
}
