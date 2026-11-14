package me.primaryuan.carpet.handler.fakegames;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import me.primaryuan.carpet.config.PryJsonStore;
import net.minecraft.server.MinecraftServer;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 玩家个人假游戏参数（服务器级，config/carpet-pry-addition/fake-game-preferences.json）。
 *
 * <p>按“玩家 + 游戏”保存个人默认值；准备页修改后自动记忆，本局仍使用独立快照，
 * 不会影响其他玩家或管理员默认配置。只保存游戏声明过的键与合法选项。</p>
 */
public final class FakeGamePreferences extends PryJsonStore {

    private static final FakeGamePreferences INSTANCE = new FakeGamePreferences();

    private final Map<String, Map<String, String>> values = new LinkedHashMap<>();
    private boolean active;

    private FakeGamePreferences() {
        super("FakeGamePreferences", "fake-game-preferences.json", Scope.GLOBAL, 1, null);
    }

    public static FakeGamePreferences get() {
        return INSTANCE;
    }

    public static void onServerLoaded(MinecraftServer server) {
        INSTANCE.attach(server);
        INSTANCE.active = true;
    }

    public static void onServerClosed() {
        INSTANCE.active = false;
        INSTANCE.detach();
    }

    private static String key(UUID player, GameType type) {
        return player.toString() + "|" + type.id;
    }

    /** 读取玩家个人参数；返回值可直接作为会话初始设置。 */
    public static Map<String, String> load(UUID player, GameType type) {
        Map<String, String> stored = INSTANCE.values.get(key(player, type));
        if (stored == null) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (GameType.Setting setting : type.settings()) {
            String value = stored.get(setting.key());
            if (setting.accepts(value)) {
                result.put(setting.key(), value);
            }
        }
        return result;
    }

    /** 记忆一个合法设置；返回是否已保存。 */
    public static boolean remember(UUID player, GameType type, String settingKey, String value) {
        for (GameType.Setting setting : type.settings()) {
            if (!setting.key().equals(settingKey)) {
                continue;
            }
            if (!setting.accepts(value)) {
                return false;
            }
            // 不做静默淘汰：配置体量很小，删除“最早”条目会违背个人记忆预期
            String key = key(player, type);
            INSTANCE.values.computeIfAbsent(key, ignored -> new LinkedHashMap<>())
                    .put(settingKey, value);
            return !INSTANCE.active || INSTANCE.save();
        }
        return false;
    }

    @Override
    protected void applyData(JsonObject data) {
        Map<String, Map<String, String>> parsed = new LinkedHashMap<>();
        JsonElement players = data.get("players");
        if (players != null && players.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : players.getAsJsonObject().entrySet()) {
                if (!entry.getValue().isJsonObject()) {
                    continue;
                }
                Map<String, String> settings = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> setting
                        : entry.getValue().getAsJsonObject().entrySet()) {
                    if (setting.getValue().isJsonPrimitive()) {
                        settings.put(setting.getKey(), setting.getValue().getAsString());
                    }
                }
                parsed.put(entry.getKey(), settings);
            }
        }
        values.clear();
        values.putAll(parsed);
    }

    @Override
    protected JsonObject collectData() {
        JsonObject data = new JsonObject();
        JsonObject players = new JsonObject();
        for (Map.Entry<String, Map<String, String>> entry : values.entrySet()) {
            JsonObject settings = new JsonObject();
            for (Map.Entry<String, String> setting : entry.getValue().entrySet()) {
                settings.addProperty(setting.getKey(), setting.getValue());
            }
            players.add(entry.getKey(), settings);
        }
        data.add("players", players);
        return data;
    }

    @Override
    protected void clearData() {
        values.clear();
    }
}
