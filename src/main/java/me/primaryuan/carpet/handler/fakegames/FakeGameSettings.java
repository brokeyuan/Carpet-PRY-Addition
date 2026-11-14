package me.primaryuan.carpet.handler.fakegames;

import carpet.CarpetServer;
import carpet.api.settings.CarpetRule;
import carpet.api.settings.RuleHelper;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import me.primaryuan.carpet.config.PryJsonStore;
import net.minecraft.server.MinecraftServer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 假游戏管理员配置（服务器级，config/carpet-pry-addition/fake-games.json）。
 *
 * <p>保存管理员策略：局内临时规则总开关、区域半径上限、边界刷新周期、场地预设
 * 与创建/调整/开始权限。读取失败保留磁盘文件并用默认值运行，下一次写入前先备份
 * 损坏文件；版本超前只读；写入使用基类原子写并返回真实结果。</p>
 */
public final class FakeGameSettings extends PryJsonStore {

    private static final FakeGameSettings INSTANCE = new FakeGameSettings();

    /** 硬上限：无论配置文件写多少，区域半径不得超过该值 */
    public static final int HARD_MAX_RADIUS = 128;
    public static final int MIN_RADIUS = 8;

    /** 场地预设：圆形使用 radius，矩形使用 width/length。 */
    public record Preset(String name, int radius, int minY, int maxY,
                         String shape, int width, int length) {
        public Preset(String name, int radius, int minY, int maxY) {
            this(name, radius, minY, maxY, "circle", radius * 2, radius * 2);
        }

        public boolean rect() {
            return "rect".equals(shape);
        }
    }

    public enum Access {
        ALL,
        MEMBERS,
        HOST,
        ADMIN;

        public static Access parse(String value, Access fallback) {
            if (value == null) {
                return fallback;
            }
            for (Access access : values()) {
                if (access.name().equalsIgnoreCase(value)) {
                    return access;
                }
            }
            return fallback;
        }
    }

    private static final Preset BUILTIN_STANDARD = new Preset("standard", 32, -8, 32);

    private boolean allowTemporaryRules;
    private int maxRadius = 64;
    private int defaultRadius = 32;
    private int boundaryIntervalTicks = 10;
    private final Map<String, Preset> presets = new LinkedHashMap<>();
    private Access createAccess = Access.ALL;
    private Access adjustAccess = Access.HOST;
    private Access startAccess = Access.HOST;
    private boolean takeoverCreate;
    private boolean takeoverAdjust;
    private boolean takeoverStart;

    private boolean active;

    private FakeGameSettings() {
        super("FakeGames", "fake-games.json", Scope.GLOBAL, 1, null);
        resetDefaults();
    }

    public static FakeGameSettings get() {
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

    // ==================== 查询 ====================

    public static boolean temporaryRulesAllowed() {
        return INSTANCE.allowTemporaryRules;
    }

    public static int maxRadius() {
        return Math.min(HARD_MAX_RADIUS, Math.max(MIN_RADIUS, INSTANCE.maxRadius));
    }

    public static int defaultRadius() {
        return clampRadius(INSTANCE.defaultRadius);
    }

    public static int boundaryIntervalTicks() {
        return Math.max(4, Math.min(40, INSTANCE.boundaryIntervalTicks));
    }

    /** 预设始终有值：名字缺失退回 standard，standard 缺失退回内置默认。 */
    public static Preset preset(String name) {
        Preset preset = INSTANCE.presets.get(name == null ? "" : name);
        if (preset != null) {
            return preset;
        }
        preset = INSTANCE.presets.get("standard");
        return preset != null ? preset : BUILTIN_STANDARD;
    }

    /** 创建时显式指定了不存在的预设，需要拒绝并提示，不能静默换标准场地。 */
    public static Preset namedPreset(String name) {
        return INSTANCE.presets.get(name == null ? "" : name);
    }

    public static Preset defaultPreset() {
        return preset("standard");
    }

    public static java.util.List<String> presetNames() {
        return java.util.List.copyOf(INSTANCE.presets.keySet());
    }

    public static java.util.List<Preset> presets() {
        return java.util.List.copyOf(INSTANCE.presets.values());
    }

    public static int clampRadius(int radius) {
        return Math.max(MIN_RADIUS, Math.min(maxRadius(), radius));
    }

    public static Access createAccess() {
        return INSTANCE.createAccess;
    }

    public static Access adjustAccess() {
        return INSTANCE.adjustAccess;
    }

    public static Access startAccess() {
        return INSTANCE.startAccess;
    }

    public static boolean takeoverCreate() {
        return INSTANCE.takeoverCreate;
    }

    public static boolean takeoverAdjust() {
        return INSTANCE.takeoverAdjust;
    }

    public static boolean takeoverStart() {
        return INSTANCE.takeoverStart;
    }

    /** 依赖规则是否开启；规则不存在按未开启处理（用于准备页检查）。 */
    public static boolean ruleEnabled(String ruleName) {
        try {
            CarpetRule<?> rule = CarpetServer.settingsManager.getCarpetRule(ruleName);
            if (rule == null) {
                return false;
            }
            String value = RuleHelper.toRuleString(rule.value());
            return value != null && !"false".equalsIgnoreCase(value);
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ==================== 管理员修改 ====================

    public static boolean setTemporaryRules(boolean allowed) {
        INSTANCE.allowTemporaryRules = allowed;
        return INSTANCE.saveIfActive();
    }

    public static boolean setMaxRadius(int radius) {
        if (radius < MIN_RADIUS || radius > HARD_MAX_RADIUS) {
            return false;
        }
        INSTANCE.maxRadius = radius;
        INSTANCE.defaultRadius = Math.min(INSTANCE.defaultRadius, radius);
        return INSTANCE.saveIfActive();
    }

    public static boolean setBoundaryInterval(int ticks) {
        if (ticks < 4 || ticks > 40) {
            return false;
        }
        INSTANCE.boundaryIntervalTicks = ticks;
        return INSTANCE.saveIfActive();
    }

    public static boolean addPreset(String name, int radius, int minY, int maxY) {
        return addPreset(name, radius, minY, maxY, false, radius * 2, radius * 2);
    }

    public static boolean addPreset(String name, int radius, int minY, int maxY,
                                    boolean rect, int width, int length) {
        if (name == null || !name.matches("[a-z0-9_]{1,16}")) {
            return false;
        }
        if (radius < MIN_RADIUS || radius > maxRadius() || minY >= maxY
                || minY < -64 || maxY > 128) {
            return false;
        }
        if (rect && (width < 2 || length < 2 || width > HARD_MAX_RADIUS * 2
                || length > HARD_MAX_RADIUS * 2)) {
            return false;
        }
        INSTANCE.presets.put(name, new Preset(name, clampRadius(radius), minY, maxY,
                rect ? "rect" : "circle", width, length));
        return INSTANCE.saveIfActive();
    }

    public static boolean setAccess(Access create, Access adjust, Access start,
                                    boolean takeoverCreate, boolean takeoverAdjust,
                                    boolean takeoverStart) {
        INSTANCE.createAccess = create;
        INSTANCE.adjustAccess = adjust;
        INSTANCE.startAccess = start;
        INSTANCE.takeoverCreate = takeoverCreate;
        INSTANCE.takeoverAdjust = takeoverAdjust;
        INSTANCE.takeoverStart = takeoverStart;
        return INSTANCE.saveIfActive();
    }

    /** 保存结果：未附着服务器时不落盘，视为成功（与旧行为一致）。 */
    private boolean saveIfActive() {
        if (!active) {
            return true;
        }
        return save();
    }

    // ==================== 存储 ====================

    private void resetDefaults() {
        allowTemporaryRules = false;
        maxRadius = 64;
        defaultRadius = 32;
        boundaryIntervalTicks = 10;
        createAccess = Access.ALL;
        adjustAccess = Access.HOST;
        startAccess = Access.HOST;
        takeoverCreate = false;
        takeoverAdjust = false;
        takeoverStart = false;
        presets.clear();
        presets.put("small", new Preset("small", 24, -8, 24));
        presets.put("standard", new Preset("standard", 32, -8, 32));
        presets.put("large", new Preset("large", 48, -8, 48));
    }

    @Override
    protected void applyData(JsonObject data) {
        boolean parsedAllow = false;
        int parsedMax = 64;
        int parsedDefault = 32;
        int parsedInterval = 10;
        Map<String, Preset> parsedPresets = new LinkedHashMap<>();
        JsonElement allow = data.get("allowTemporaryRules");
        if (allow != null && allow.isJsonPrimitive()) {
            parsedAllow = allow.getAsBoolean();
        }
        JsonElement max = data.get("maxRadius");
        if (max != null && max.isJsonPrimitive()) {
            try {
                parsedMax = Math.max(MIN_RADIUS, Math.min(HARD_MAX_RADIUS, max.getAsInt()));
            } catch (RuntimeException ignored) {
            }
        }
        JsonElement def = data.get("defaultRadius");
        if (def != null && def.isJsonPrimitive()) {
            try {
                parsedDefault = Math.max(MIN_RADIUS, Math.min(parsedMax, def.getAsInt()));
            } catch (RuntimeException ignored) {
            }
        }
        JsonElement interval = data.get("boundaryIntervalTicks");
        if (interval != null && interval.isJsonPrimitive()) {
            try {
                parsedInterval = Math.max(4, Math.min(40, interval.getAsInt()));
            } catch (RuntimeException ignored) {
            }
        }
        JsonElement list = data.get("presets");
        if (list != null && list.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : list.getAsJsonObject().entrySet()) {
                if (!entry.getValue().isJsonObject()) {
                    continue;
                }
                JsonObject object = entry.getValue().getAsJsonObject();
                try {
                    int radius = object.get("radius").getAsInt();
                    int minY = object.get("minY").getAsInt();
                    int maxY = object.get("maxY").getAsInt();
                    String shape = object.has("shape") ? object.get("shape").getAsString() : "circle";
                    int width = Math.max(2, Math.min(HARD_MAX_RADIUS * 2,
                            object.has("width") ? object.get("width").getAsInt() : radius * 2));
                    int length = Math.max(2, Math.min(HARD_MAX_RADIUS * 2,
                            object.has("length") ? object.get("length").getAsInt() : radius * 2));
                    if (radius >= MIN_RADIUS && radius <= HARD_MAX_RADIUS && minY < maxY) {
                        parsedPresets.put(entry.getKey(), new Preset(entry.getKey(),
                                Math.max(MIN_RADIUS, Math.min(parsedMax, radius)), minY, maxY,
                                "rect".equals(shape) ? "rect" : "circle", width, length));
                    }
                } catch (RuntimeException ignored) {
                }
            }
        }
        allowTemporaryRules = parsedAllow;
        maxRadius = parsedMax;
        defaultRadius = parsedDefault;
        boundaryIntervalTicks = parsedInterval;
        createAccess = Access.parse(data.has("createAccess")
                ? data.get("createAccess").getAsString() : null, Access.ALL);
        adjustAccess = Access.parse(data.has("adjustAccess")
                ? data.get("adjustAccess").getAsString() : null, Access.HOST);
        startAccess = Access.parse(data.has("startAccess")
                ? data.get("startAccess").getAsString() : null, Access.HOST);
        takeoverCreate = data.has("takeoverCreate") && data.get("takeoverCreate").getAsBoolean();
        takeoverAdjust = data.has("takeoverAdjust") && data.get("takeoverAdjust").getAsBoolean();
        takeoverStart = data.has("takeoverStart") && data.get("takeoverStart").getAsBoolean();
        presets.clear();
        if (parsedPresets.isEmpty()) {
            presets.put("small", new Preset("small", 24, -8, 24));
            presets.put("standard", new Preset("standard", 32, -8, 32));
            presets.put("large", new Preset("large", 48, -8, 48));
        } else {
            presets.putAll(parsedPresets);
        }
    }

    @Override
    protected JsonObject collectData() {
        JsonObject data = new JsonObject();
        data.addProperty("allowTemporaryRules", allowTemporaryRules);
        data.addProperty("maxRadius", maxRadius);
        data.addProperty("defaultRadius", defaultRadius);
        data.addProperty("boundaryIntervalTicks", boundaryIntervalTicks);
        data.addProperty("createAccess", createAccess.name().toLowerCase(java.util.Locale.ROOT));
        data.addProperty("adjustAccess", adjustAccess.name().toLowerCase(java.util.Locale.ROOT));
        data.addProperty("startAccess", startAccess.name().toLowerCase(java.util.Locale.ROOT));
        data.addProperty("takeoverCreate", takeoverCreate);
        data.addProperty("takeoverAdjust", takeoverAdjust);
        data.addProperty("takeoverStart", takeoverStart);
        JsonObject list = new JsonObject();
        for (Preset preset : presets.values()) {
            JsonObject object = new JsonObject();
            object.addProperty("radius", preset.radius());
            object.addProperty("minY", preset.minY());
            object.addProperty("maxY", preset.maxY());
            object.addProperty("shape", preset.shape());
            object.addProperty("width", preset.width());
            object.addProperty("length", preset.length());
            list.add(preset.name(), object);
        }
        data.add("presets", list);
        return data;
    }

    @Override
    protected void clearData() {
        resetDefaults();
    }
}
