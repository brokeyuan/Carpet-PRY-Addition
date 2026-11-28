package me.primaryuan.carpet;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import me.primaryuan.carpet.config.PryJsonStore;
import net.minecraft.server.MinecraftServer;

import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 跨服传送（/tpto /tptoset）的服务器配置：地址是主键，展示名可选，标识可多个。
 *
 * <p>数据跟随服务器：config/carpet-pry-addition/tpto.json（GLOBAL 作用域）。
 * 数据版本 4；v3 的英文 key 迁移为标识，v1/v2 先扁平化为单地址再迁移，
 * 首次回写前先备份原文件。所有状态仅在服务器主线程访问，普通集合即可。</p>
 */
public final class TptoConfigManager {

    /**
     * 单台目标服配置。
     *
     * @param host        主机（IPv6 为不带方括号的字面量）
     * @param port        端口 1–65535
     * @param displayName 展示名；null 表示无展示名（展示时回退地址）
     * @param aliases     标识（ASCII），可多个；不包含展示名与地址
     */
    public record ServerEntry(String host, int port, String displayName, List<String> aliases) {
        public ServerEntry {
            aliases = aliases == null ? List.of() : List.copyOf(aliases);
        }

        /** 标准地址 host:port（IPv6 带方括号） */
        public String address() {
            return TptoAddress.format(host, port);
        }

        /** 有效展示名：无展示名时回退地址 */
        public String effectiveDisplayName() {
            return displayName == null || displayName.isBlank() ? address() : displayName;
        }
    }

    /** 列表/管理界面渲染用的只读视图；displayName 为有效展示名 */
    public record ServerView(String address, String displayName, String host, int port, List<String> aliases) {
        public ServerView {
            aliases = aliases == null ? List.of() : List.copyOf(aliases);
        }

        /** 列表点击与补全插入的文本：优先展示名，无展示名用地址 */
        public String commandTarget() {
            return displayName == null || displayName.isBlank() ? address : displayName;
        }
    }

    /** 解析结果：地址（配置主键）+ 记录 */
    public record ResolvedServer(String address, ServerEntry entry) {}

    /** 变更结果 */
    public enum MutationStatus {
        OK, NOT_FOUND, DUPLICATE_ADDRESS, ADDRESS_DISPLAY_CONFLICT, DISPLAY_CONFLICT, ALIAS_CONFLICT,
        ALIAS_EXISTS, ALIAS_NOT_FOUND, INVALID_DISPLAY, INVALID_ALIAS,
        WRITE_PROTECTED, SAVE_FAILED
    }

    /** reload 结果；detail 为技术性错误说明，仅日志与提示用 */
    public record ReloadResult(Status status, String detail) {
        public enum Status { OK, MISSING, READ_FAILED, FUTURE_VERSION, INVALID }
    }

    private static final int MAX_DISPLAY_LENGTH = 64;
    private static final TptoStore STORE = new TptoStore();

    private TptoConfigManager() {}

    /**
     * 包内可见以便单测直接驱动纯函数与 JSON 层（不触碰 fabric loader）。
     *
     * <p>不走基类 attach/save（那套对失败只清空内存且照常回写），改用候选快照流：
     * 读盘先解析校验、成功才提交内存；任何加载失败保留现有列表并写保护，
     * 首次对旧格式文件回写前先备份原文件。</p>
     */
    static class TptoStore extends PryJsonStore {

        private static final int VERSION = 4;

        /** 地址 → 服务器配置；LinkedHashMap 保持添加顺序（列表展示顺序） */
        private final LinkedHashMap<String, ServerEntry> servers = new LinkedHashMap<>();

        /** 磁盘状态未确认（坏文件/超前格式/读失败）时阻止写入，直到成功 reload */
        private boolean writeProtect;
        /** 盘上仍是 v1/v2/v3 原始格式：首次回写前须备份 */
        private boolean needsBackup;

        /** 单测注入：无 fabric loader 环境下固定数据文件路径 */
        Path testPath;

        TptoStore() {
            super("TPTO", "tpto.json", Scope.GLOBAL, VERSION, null);
        }

        @Override
        protected Path filePath() {
            return testPath != null ? testPath : super.filePath();
        }

        /** 服务器启动读盘：无文件 → 空列表可写；坏文件 → 空列表并写保护 */
        synchronized void loadInitial() {
            writeProtect = false;
            needsBackup = false;
            Path file = filePath();
            if (file == null || Files.notExists(file)) {
                servers.clear();
                return;
            }
            loadCandidate(file, true);
        }

        /** /tptoset reload：候选成功才替换内存；任何失败保留现有列表并写保护 */
        synchronized ReloadResult reloadFromDisk() {
            Path file = filePath();
            if (file == null || Files.notExists(file)) {
                writeProtect = true;
                return new ReloadResult(ReloadResult.Status.MISSING, null);
            }
            return loadCandidate(file, false);
        }

        private ReloadResult loadCandidate(Path file, boolean initial) {
            try {
                JsonObject root = readFileOrNull(file);
                if (root == null) {
                    return fail(initial, ReloadResult.Status.READ_FAILED, null);
                }
                JsonElement versionElem = root.get("version");
                if (versionElem == null || !versionElem.isJsonPrimitive()
                        || !versionElem.getAsJsonPrimitive().isNumber()
                        || !versionElem.getAsString().matches("\\d+")) {
                    return fail(initial, ReloadResult.Status.INVALID, "missing or invalid 'version' envelope");
                }
                BigInteger declaredVersion = versionElem.getAsBigInteger();
                if (declaredVersion.signum() <= 0) {
                    return fail(initial, ReloadResult.Status.INVALID, "'version' must be between 1 and " + VERSION);
                }
                if (declaredVersion.compareTo(BigInteger.valueOf(VERSION)) > 0) {
                    LOGGER.error("[TPTO] Config version {} is newer than supported {} (downgraded mod?); "
                            + "current list kept, writes paused until a successful /tptoset reload",
                            declaredVersion, VERSION);
                    if (initial) {
                        servers.clear();
                    }
                    writeProtect = true;
                    return new ReloadResult(ReloadResult.Status.FUTURE_VERSION, null);
                }
                int fileVersion = declaredVersion.intValueExact();
                JsonElement dataElem = root.get("data");
                if (dataElem == null || !dataElem.isJsonObject()) {
                    return fail(initial, ReloadResult.Status.INVALID, "missing or invalid 'data' object");
                }
                JsonObject data = dataElem.getAsJsonObject();
                LinkedHashMap<String, ServerEntry> candidate;
                if (fileVersion < VERSION) {
                    if (fileVersion < 3) {
                        flattenLegacy(data, fileVersion);
                    }
                    candidate = migrateLegacyServers(data);
                } else {
                    candidate = parseServersV4(data);
                }
                validateCandidate(candidate);
                servers.clear();
                servers.putAll(candidate);
                needsBackup = fileVersion < VERSION;
                writeProtect = false;
                return new ReloadResult(ReloadResult.Status.OK, null);
            } catch (Exception e) {
                return fail(initial, ReloadResult.Status.INVALID, String.valueOf(e.getMessage()));
            }
        }

        /** 加载失败统一出口：首次启动给空列表，运行中保留现有列表；一律写保护 */
        private ReloadResult fail(boolean initial, ReloadResult.Status status, String detail) {
            if (initial) {
                servers.clear();
            }
            writeProtect = true;
            if (detail != null) {
                LOGGER.error("[TPTO] Config rejected ({}): {}", status, detail);
            }
            return new ReloadResult(status, detail);
        }

        /** v1/v2 → v3 内存扁平化（不回写盘）：v2 取默认入口或首条有效入口；playerLines 不导入 */
        private void flattenLegacy(JsonObject data, int fileVersion) {
            JsonElement playerElem = data.remove("playerLines");
            if (playerElem != null && playerElem.isJsonObject()) {
                LOGGER.warn("[TPTO] v2 playerLines ({} entries) not imported; "
                        + "original file will be kept in backup on first write",
                        playerElem.getAsJsonObject().size());
            }
            JsonElement serversElem = data.get("servers");
            if (serversElem == null || !serversElem.isJsonObject()) {
                return;
            }
            for (Map.Entry<String, JsonElement> entry : serversElem.getAsJsonObject().entrySet()) {
                JsonElement value = entry.getValue();
                if (!value.isJsonObject()) {
                    continue;
                }
                JsonObject server = value.getAsJsonObject();
                String defaultLine = server.has("defaultLine") && server.get("defaultLine").isJsonPrimitive()
                        && server.get("defaultLine").getAsJsonPrimitive().isString()
                        ? server.get("defaultLine").getAsString() : null;
                server.remove("defaultLine");
                JsonElement linesElem = server.remove("lines");
                if (linesElem == null) {
                    continue;
                }
                flattenLines(entry.getKey(), server, defaultLine, linesElem);
            }
        }

        /** 多线路服务器收敛为单地址：选默认入口（不可用选首条有效入口），其余入口留在原文件备份 */
        private void flattenLines(String name, JsonObject server, String defaultLine, JsonElement linesElem) {
            if (!linesElem.isJsonObject()) {
                throw new IllegalArgumentException("server '" + name + "': 'lines' is not an object");
            }
            LinkedHashMap<String, String> entries = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> lineEntry : linesElem.getAsJsonObject().entrySet()) {
                JsonElement lineValue = lineEntry.getValue();
                if (!lineValue.isJsonObject()) {
                    LOGGER.warn("[TPTO] Server '{}': skipping line '{}': not an object", name, lineEntry.getKey());
                    continue;
                }
                JsonElement hostElem = lineValue.getAsJsonObject().get("host");
                if (hostElem == null || !hostElem.isJsonPrimitive() || !hostElem.getAsJsonPrimitive().isString()) {
                    LOGGER.warn("[TPTO] Server '{}': skipping line '{}': host is missing or not a string",
                            name, lineEntry.getKey());
                    continue;
                }
                String host = hostElem.getAsString();
                try {
                    TptoAddress.validateHost(host);
                } catch (IllegalArgumentException e) {
                    LOGGER.warn("[TPTO] Server '{}': skipping line '{}': {}", name, lineEntry.getKey(), e.getMessage());
                    continue;
                }
                entries.put(lineEntry.getKey(), host);
            }
            if (entries.isEmpty()) {
                throw new IllegalArgumentException("server '" + name + "': no valid line entries to migrate");
            }
            String chosenLabel = defaultLine != null && entries.containsKey(defaultLine)
                    ? defaultLine : null;
            if (chosenLabel == null) {
                if (defaultLine != null) {
                    LOGGER.warn("[TPTO] Server '{}': default line '{}' is invalid, using first entry",
                            name, defaultLine);
                }
                chosenLabel = entries.keySet().iterator().next();
            }
            server.addProperty("host", entries.get(chosenLabel));
            LOGGER.info("[TPTO] Server '{}': kept line '{}' ({}), {} other line entries remain in the original file",
                    name, chosenLabel, entries.get(chosenLabel), entries.size() - 1);
        }

        /**
         * v1/v2/v3 → v4：原英文 key 成为标识；展示名保留；同一地址的多条旧记录合并。
         * 旧记录没有展示名时，标识保留（仍可用英文/拼音缩写定位）。
         */
        private LinkedHashMap<String, ServerEntry> migrateLegacyServers(JsonObject data) {
            if (data.has("playerLines")) {
                throw new IllegalArgumentException("legacy 'playerLines' present in v3 data; "
                        + "fix the file manually, it will not be imported");
            }
            JsonElement serversElem = data.get("servers");
            if (serversElem == null || !serversElem.isJsonObject()) {
                throw new IllegalArgumentException("'servers' is missing or not an object");
            }
            LinkedHashMap<String, ServerEntry> migrated = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : serversElem.getAsJsonObject().entrySet()) {
                String legacyId = entry.getKey();
                if (!isValidAlias(legacyId)) {
                    throw new IllegalArgumentException("server '" + legacyId
                            + "': id must be non-empty ASCII [0-9A-Za-z_.+-]");
                }
                JsonObject obj = requireObject(legacyId, entry.getValue());
                if (obj.has("lines") || obj.has("defaultLine")) {
                    throw new IllegalArgumentException("server '" + legacyId
                            + "': legacy 'lines'/'defaultLine' present; fix the file manually");
                }
                String host = requireHost(legacyId, obj);
                int port = requirePort(legacyId, obj);
                String displayName = normalizeDisplayName(stringOrNull(legacyId, obj, "displayName"));
                String address = TptoAddress.format(host, port);
                String existingKey = findAddressKey(migrated, address);
                List<String> aliases = new ArrayList<>();
                if (displayName == null || !sameIgnoringCase(legacyId, displayName)) {
                    aliases.add(legacyId);
                }
                if (existingKey == null) {
                    migrated.put(address, new ServerEntry(host, port, displayName, aliases));
                    continue;
                }
                ServerEntry existing = migrated.get(existingKey);
                String mergedDisplay = mergeDisplayName(existingKey, existing.displayName(), displayName);
                LinkedHashSet<String> mergedAliases = new LinkedHashSet<>(existing.aliases());
                mergedAliases.addAll(aliases);
                migrated.put(existingKey, new ServerEntry(existing.host(), existing.port(),
                        mergedDisplay, List.copyOf(mergedAliases)));
                LOGGER.info("[TPTO] Merged legacy entries for address {}", existingKey);
            }
            return migrated;
        }

        /** v4 严格解析：servers 必须为数组；单条无效或名称冲突整体失败，不逐条吞错 */
        private LinkedHashMap<String, ServerEntry> parseServersV4(JsonObject data) {
            if (data.has("playerLines")) {
                throw new IllegalArgumentException("legacy 'playerLines' present in v4 data; "
                        + "fix the file manually, it will not be imported");
            }
            JsonElement serversElem = data.get("servers");
            if (serversElem == null || !serversElem.isJsonArray()) {
                throw new IllegalArgumentException("'servers' is missing or not an array");
            }
            LinkedHashMap<String, ServerEntry> parsed = new LinkedHashMap<>();
            JsonArray array = serversElem.getAsJsonArray();
            for (int i = 0; i < array.size(); i++) {
                JsonElement element = array.get(i);
                if (!element.isJsonObject()) {
                    throw new IllegalArgumentException("servers[" + i + "]: not an object");
                }
                JsonObject obj = element.getAsJsonObject();
                String label = "servers[" + i + "]";
                String host = requireHost(label, obj);
                int port = requirePort(label, obj);
                String displayName = normalizeDisplayName(stringOrNull(label, obj, "displayName"));
                List<String> aliases = parseAliases(label, obj);
                String address = TptoAddress.format(host, port);
                String existingKey = findAddressKey(parsed, address);
                if (existingKey != null) {
                    throw new IllegalArgumentException("duplicate server address '" + address
                            + "' (servers '" + existingKey + "' and '" + address + "')");
                }
                parsed.put(address, new ServerEntry(host, port, displayName, aliases));
            }
            return parsed;
        }

        private JsonObject requireObject(String label, JsonElement value) {
            if (value == null || !value.isJsonObject()) {
                throw new IllegalArgumentException("server '" + label + "': not an object");
            }
            return value.getAsJsonObject();
        }

        private String requireHost(String label, JsonObject obj) {
            JsonElement hostElem = obj.get("host");
            if (hostElem == null || !hostElem.isJsonPrimitive() || !hostElem.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("server '" + label + "': 'host' must be a string");
            }
            String host = hostElem.getAsString();
            try {
                TptoAddress.validateHost(host);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("server '" + label + "': " + e.getMessage());
            }
            return host;
        }

        private int requirePort(String label, JsonObject obj) {
            JsonElement portElem = obj.get("port");
            if (portElem == null || !portElem.isJsonPrimitive() || !portElem.getAsJsonPrimitive().isNumber()
                    || !portElem.getAsString().matches("\\d+")) {
                throw new IllegalArgumentException("server '" + label + "': 'port' must be an integer number");
            }
            BigInteger port = portElem.getAsBigInteger();
            if (port.signum() <= 0 || port.compareTo(BigInteger.valueOf(65535)) > 0) {
                throw new IllegalArgumentException("server '" + label + "': port " + port + " out of range 1-65535");
            }
            return port.intValueExact();
        }

        private String stringOrNull(String label, JsonObject obj, String field) {
            JsonElement elem = obj.get(field);
            if (elem == null || elem.isJsonNull()) {
                return null;
            }
            if (!elem.isJsonPrimitive() || !elem.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("server '" + label + "': '" + field + "' must be a string or null");
            }
            return elem.getAsString();
        }

        private List<String> parseAliases(String label, JsonObject obj) {
            JsonElement elem = obj.get("aliases");
            if (elem == null || elem.isJsonNull()) {
                return List.of();
            }
            if (!elem.isJsonArray()) {
                throw new IllegalArgumentException("server '" + label + "': 'aliases' must be an array");
            }
            LinkedHashSet<String> aliases = new LinkedHashSet<>();
            JsonArray array = elem.getAsJsonArray();
            for (int i = 0; i < array.size(); i++) {
                JsonElement aliasElem = array.get(i);
                if (!aliasElem.isJsonPrimitive() || !aliasElem.getAsJsonPrimitive().isString()) {
                    throw new IllegalArgumentException("server '" + label + "': aliases[" + i + "] must be a string");
                }
                String alias = aliasElem.getAsString().trim();
                if (!isValidAlias(alias)) {
                    throw new IllegalArgumentException("server '" + label + "': invalid alias '" + alias
                            + "' (ASCII [0-9A-Za-z_.+-])");
                }
                if (!aliases.add(alias)) {
                    throw new IllegalArgumentException("server '" + label + "': duplicate alias '" + alias + "'");
                }
            }
            return List.copyOf(aliases);
        }

        @Override
        protected JsonObject collectData() {
            return collectServers(servers);
        }

        /** 基类钩子：本类加载走 loadCandidate（候选解析+提交），常规 attach 路径不再调用 */
        @Override
        protected void applyData(JsonObject data) {
            LinkedHashMap<String, ServerEntry> candidate = parseServersV4(data);
            validateCandidate(candidate);
            servers.clear();
            servers.putAll(candidate);
        }

        private static JsonObject collectServers(Map<String, ServerEntry> servers) {
            JsonObject data = new JsonObject();
            JsonArray array = new JsonArray();
            for (ServerEntry server : servers.values()) {
                JsonObject obj = new JsonObject();
                obj.addProperty("host", server.host());
                obj.addProperty("port", server.port());
                if (server.displayName() != null) {
                    obj.addProperty("displayName", server.displayName());
                }
                if (!server.aliases().isEmpty()) {
                    JsonArray aliases = new JsonArray();
                    for (String alias : server.aliases()) {
                        aliases.add(alias);
                    }
                    obj.add("aliases", aliases);
                }
                array.add(obj);
            }
            data.add("servers", array);
            return data;
        }

        @Override
        protected void clearData() {
            servers.clear();
        }

        /** 新增/修改/删除的候选快照落盘：必要时先备份旧格式，写成功才算成功 */
        private boolean persist(Map<String, ServerEntry> candidate) {
            try {
                validateCandidate(candidate);
            } catch (IllegalArgumentException invalid) {
                LOGGER.error("[TPTO] Refusing to save an invalid server list: {}", invalid.getMessage());
                return false;
            }
            Path file = filePath();
            if (file == null) {
                LOGGER.error("[TPTO] Save skipped: not attached to a server");
                return false;
            }
            if (Files.exists(file) && needsBackup && !backupOriginalFile("pre-v4")) {
                return false;
            }
            JsonObject root = new JsonObject();
            root.addProperty("version", VERSION);
            root.add("data", collectServers(candidate));
            if (!writeFileAtomic(file, root)) {
                return false;
            }
            needsBackup = false;
            return true;
        }

        synchronized MutationStatus insert(String host, int port) {
            if (writeProtect) {
                return MutationStatus.WRITE_PROTECTED;
            }
            LinkedHashMap<String, ServerEntry> candidate = new LinkedHashMap<>(servers);
            MutationStatus validation = addServerTo(candidate, host, port);
            if (validation != MutationStatus.OK) {
                return validation;
            }
            if (!persist(candidate)) {
                return MutationStatus.SAVE_FAILED;
            }
            servers.clear();
            servers.putAll(candidate);
            return MutationStatus.OK;
        }

        synchronized MutationStatus setDisplay(String target, String displayName) {
            if (writeProtect) {
                return MutationStatus.WRITE_PROTECTED;
            }
            LinkedHashMap<String, ServerEntry> candidate = new LinkedHashMap<>(servers);
            MutationStatus validation = setDisplayTo(candidate, target, displayName);
            if (validation != MutationStatus.OK) {
                return validation;
            }
            if (!persist(candidate)) {
                return MutationStatus.SAVE_FAILED;
            }
            servers.clear();
            servers.putAll(candidate);
            return MutationStatus.OK;
        }

        synchronized MutationStatus addAlias(String target, String alias) {
            if (writeProtect) {
                return MutationStatus.WRITE_PROTECTED;
            }
            LinkedHashMap<String, ServerEntry> candidate = new LinkedHashMap<>(servers);
            MutationStatus validation = addAliasTo(candidate, target, alias);
            if (validation != MutationStatus.OK) {
                return validation;
            }
            if (!persist(candidate)) {
                return MutationStatus.SAVE_FAILED;
            }
            servers.clear();
            servers.putAll(candidate);
            return MutationStatus.OK;
        }

        synchronized MutationStatus removeAlias(String target, String alias) {
            if (writeProtect) {
                return MutationStatus.WRITE_PROTECTED;
            }
            LinkedHashMap<String, ServerEntry> candidate = new LinkedHashMap<>(servers);
            MutationStatus validation = removeAliasFrom(candidate, target, alias);
            if (validation != MutationStatus.OK) {
                return validation;
            }
            if (!persist(candidate)) {
                return MutationStatus.SAVE_FAILED;
            }
            servers.clear();
            servers.putAll(candidate);
            return MutationStatus.OK;
        }

        synchronized MutationStatus delete(String target) {
            if (writeProtect) {
                return MutationStatus.WRITE_PROTECTED;
            }
            ResolvedServer resolved = TptoConfigManager.resolve(servers, target);
            if (resolved == null) {
                return MutationStatus.NOT_FOUND;
            }
            LinkedHashMap<String, ServerEntry> candidate = new LinkedHashMap<>(servers);
            candidate.remove(resolved.address());
            if (!persist(candidate)) {
                return MutationStatus.SAVE_FAILED;
            }
            servers.remove(resolved.address());
            return MutationStatus.OK;
        }

        synchronized void onServerClosed() {
            super.detach();
            writeProtect = false;
            needsBackup = false;
        }

        /** 本实例的渲染快照（添加顺序）；包内可见以便单测驱动非 STORE 实例 */
        synchronized List<ServerView> views() {
            List<ServerView> list = new ArrayList<>(servers.size());
            for (Map.Entry<String, ServerEntry> entry : servers.entrySet()) {
                ServerEntry server = entry.getValue();
                list.add(new ServerView(entry.getKey(), server.effectiveDisplayName(),
                        server.host(), server.port(), server.aliases()));
            }
            return list;
        }

        /** 本实例的记录数 */
        synchronized int size() {
            return servers.size();
        }

        synchronized ResolvedServer resolve(String input) {
            return TptoConfigManager.resolve(servers, input);
        }
    }

    // ===== 服务器生命周期（CarpetPrimaryuanServer 调用） =====

    public static void onServerLoaded(MinecraftServer server) {
        STORE.loadInitial();
    }

    public static void onServerClosed() {
        STORE.onServerClosed();
    }

    /** 从盘重读（/tptoset reload）；失败保留现有列表并写保护 */
    public static ReloadResult reload() {
        return STORE.reloadFromDisk();
    }

    // ===== 领域方法：所有状态变更经由此处，写成功才提交内存 =====

    /** 添加一个只有地址的服务器；重复地址拒绝 */
    public static MutationStatus addServer(String host, int port) {
        return STORE.insert(host, port);
    }

    /** 设置/清除展示名；target 可为地址、展示名或标识 */
    public static MutationStatus setDisplayName(String target, String displayName) {
        return STORE.setDisplay(target, displayName);
    }

    /** 添加标识；target 可为地址、展示名或已有标识 */
    public static MutationStatus addAlias(String target, String alias) {
        return STORE.addAlias(target, alias);
    }

    /** 删除标识 */
    public static MutationStatus removeAlias(String target, String alias) {
        return STORE.removeAlias(target, alias);
    }

    /** 删除整台服务器（地址、展示名、全部标识） */
    public static MutationStatus removeServer(String target) {
        return STORE.delete(target);
    }

    /** 解析地址、标识或展示名；未找到返回 null */
    public static ResolvedServer resolve(String input) {
        return STORE.resolve(input);
    }

    /** 列表/管理界面渲染快照（添加顺序） */
    public static List<ServerView> getServerViews() {
        return STORE.views();
    }

    /** 全部有效展示名（未找到提示用，添加顺序） */
    public static List<String> getDisplayNames() {
        List<ServerView> views = STORE.views();
        List<String> names = new ArrayList<>(views.size());
        for (ServerView view : views) {
            names.add(view.displayName());
        }
        return names;
    }

    /** 服务器数量（reload 反馈用） */
    public static int count() {
        return STORE.size();
    }

    // ===== 纯函数（单测可独立驱动） =====

    /** 标识字符集：原版 word 参数允许的非空 ASCII（数字/字母/_-.+） */
    public static boolean isValidAlias(String alias) {
        if (alias == null || alias.isEmpty()) {
            return false;
        }
        for (int i = 0; i < alias.length(); i++) {
            char c = alias.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || c == '_' || c == '-' || c == '.' || c == '+')) {
                return false;
            }
        }
        return true;
    }

    /** 展示名：可含中文与空格，1–64 字符，不含控制字符与双引号 */
    public static boolean isValidDisplayName(String displayName) {
        return validateDisplayName(displayName, "display name") == null;
    }

    /** 返回校验错误说明；合法返回 null */
    static String validateDisplayName(String displayName, String label) {
        if (displayName == null || displayName.isBlank()) {
            return "server '" + label + "': display name is empty";
        }
        String trimmed = displayName.trim();
        if (trimmed.length() > MAX_DISPLAY_LENGTH) {
            return "server '" + label + "': display name is longer than " + MAX_DISPLAY_LENGTH;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isISOControl(c) || c == '"') {
                return "server '" + label + "': display name contains an invalid character";
            }
        }
        return null;
    }

    static String normalizeDisplayName(String displayName) {
        if (displayName == null) {
            return null;
        }
        String trimmed = displayName.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 添加地址到候选快照；地址不可与已有地址或展示名重名。 */
    static MutationStatus addServerTo(Map<String, ServerEntry> servers, String host, int port) {
        TptoAddress.validateHost(host);
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port out of range 1-65535: " + port);
        }
        String address = TptoAddress.format(host, port);
        if (findAddressKey(servers, address) != null) {
            return MutationStatus.DUPLICATE_ADDRESS;
        }
        for (ServerEntry server : servers.values()) {
            if (sameIgnoringCase(address, addressForm(server.displayName()))) {
                return MutationStatus.ADDRESS_DISPLAY_CONFLICT;
            }
        }
        servers.put(address, new ServerEntry(host, port, null, List.of()));
        return MutationStatus.OK;
    }

    /** 设置/清除展示名到候选快照 */
    static MutationStatus setDisplayTo(Map<String, ServerEntry> servers, String target, String displayName) {
        ResolvedServer resolved = resolve(servers, target);
        if (resolved == null) {
            return MutationStatus.NOT_FOUND;
        }
        String normalized = normalizeDisplayName(displayName);
        if (normalized != null) {
            String error = validateDisplayName(normalized, resolved.address());
            if (error != null) {
                return MutationStatus.INVALID_DISPLAY;
            }
            String address = addressForm(normalized);
            if ((address != null && findAddressKey(servers, address) != null)
                    || containsIgnoreCase(resolved.entry().aliases(), normalized)) {
                return MutationStatus.DISPLAY_CONFLICT;
            }
            for (Map.Entry<String, ServerEntry> entry : servers.entrySet()) {
                if (entry.getKey().equals(resolved.address())) {
                    continue;
                }
                ServerEntry other = entry.getValue();
                if (sameIgnoringCase(other.displayName(), normalized)
                        || containsIgnoreCase(other.aliases(), normalized)) {
                    return MutationStatus.DISPLAY_CONFLICT;
                }
            }
        }
        ServerEntry current = resolved.entry();
        servers.put(resolved.address(),
                new ServerEntry(current.host(), current.port(), normalized, current.aliases()));
        return MutationStatus.OK;
    }

    /** 添加标识到候选快照 */
    static MutationStatus addAliasTo(Map<String, ServerEntry> servers, String target, String alias) {
        ResolvedServer resolved = resolve(servers, target);
        if (resolved == null) {
            return MutationStatus.NOT_FOUND;
        }
        String normalized = alias == null ? null : alias.trim();
        if (!isValidAlias(normalized)) {
            return MutationStatus.INVALID_ALIAS;
        }
        if (containsIgnoreCase(resolved.entry().aliases(), normalized)) {
            return MutationStatus.ALIAS_EXISTS;
        }
        for (Map.Entry<String, ServerEntry> entry : servers.entrySet()) {
            ServerEntry other = entry.getValue();
            if (sameIgnoringCase(entry.getKey(), normalized)
                    || sameIgnoringCase(other.displayName(), normalized)
                    || containsIgnoreCase(other.aliases(), normalized)) {
                return MutationStatus.ALIAS_CONFLICT;
            }
        }
        List<String> aliases = new ArrayList<>(resolved.entry().aliases());
        aliases.add(normalized);
        servers.put(resolved.address(), new ServerEntry(resolved.entry().host(), resolved.entry().port(),
                resolved.entry().displayName(), aliases));
        return MutationStatus.OK;
    }

    /** 删除标识（只删标识，不删服务器） */
    static MutationStatus removeAliasFrom(Map<String, ServerEntry> servers, String target, String alias) {
        ResolvedServer resolved = resolve(servers, target);
        if (resolved == null) {
            return MutationStatus.NOT_FOUND;
        }
        String normalized = alias == null ? null : alias.trim();
        List<String> aliases = new ArrayList<>(resolved.entry().aliases());
        int index = indexOfIgnoreCase(aliases, normalized);
        if (index < 0) {
            return MutationStatus.ALIAS_NOT_FOUND;
        }
        aliases.remove(index);
        servers.put(resolved.address(), new ServerEntry(resolved.entry().host(), resolved.entry().port(),
                resolved.entry().displayName(), aliases));
        return MutationStatus.OK;
    }

    /** 按地址/展示名/标识解析；地址优先，其次标识，最后展示名 */
    static ResolvedServer resolve(Map<String, ServerEntry> servers, String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        String trimmed = input.trim();
        String formatted = addressForm(trimmed);
        if (formatted != null) {
            String key = findAddressKey(servers, formatted);
            if (key != null) {
                return new ResolvedServer(key, servers.get(key));
            }
        }
        for (Map.Entry<String, ServerEntry> entry : servers.entrySet()) {
            if (containsIgnoreCase(entry.getValue().aliases(), trimmed)) {
                return new ResolvedServer(entry.getKey(), entry.getValue());
            }
        }
        for (Map.Entry<String, ServerEntry> entry : servers.entrySet()) {
            String display = entry.getValue().displayName();
            if (sameIgnoringCase(display, trimmed)) {
                return new ResolvedServer(entry.getKey(), entry.getValue());
            }
        }
        return null;
    }

    /** 候选快照的统一校验：条目结构、地址唯一性及名称全局唯一性。 */
    static void validateCandidate(Map<String, ServerEntry> servers) {
        if (servers == null) {
            throw new IllegalArgumentException("server list is null");
        }
        Map<String, String> displayOwners = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, String> aliasOwners = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Set<String> addresses = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Map.Entry<String, ServerEntry> entry : servers.entrySet()) {
            String addressKey = entry.getKey();
            ServerEntry server = entry.getValue();
            if (addressKey == null || server == null) {
                throw new IllegalArgumentException("server address and entry are required");
            }
            TptoAddress.validateHost(server.host());
            if (server.port() < 1 || server.port() > 65535) {
                throw new IllegalArgumentException("server '" + addressKey + "': port out of range 1-65535");
            }
            String address = TptoAddress.format(server.host(), server.port());
            if (!addressKey.equals(address)) {
                throw new IllegalArgumentException("server key '" + addressKey
                        + "' does not match address '" + address + "'");
            }
            if (!addresses.add(address)) {
                throw new IllegalArgumentException("duplicate server address '" + address + "'");
            }
            String display = server.displayName();
            if (display != null) {
                String error = validateDisplayName(display, addressKey);
                if (error != null) {
                    throw new IllegalArgumentException(error);
                }
                String previous = displayOwners.putIfAbsent(display, addressKey);
                if (previous != null) {
                    throw new IllegalArgumentException("duplicate display name '" + display
                            + "' (servers '" + previous + "' and '" + addressKey + "')");
                }
            }
            for (String alias : server.aliases()) {
                if (!isValidAlias(alias)) {
                    throw new IllegalArgumentException("server '" + addressKey + "': invalid alias '"
                            + alias + "' (ASCII [0-9A-Za-z_.+-])");
                }
                String previous = aliasOwners.putIfAbsent(alias, addressKey);
                if (previous != null) {
                    throw new IllegalArgumentException("duplicate alias '" + alias
                            + "' (servers '" + previous + "' and '" + addressKey + "')");
                }
            }
        }
        for (Map.Entry<String, String> display : displayOwners.entrySet()) {
            String address = addressForm(display.getKey());
            if (address != null && addresses.contains(address)) {
                throw new IllegalArgumentException("display name '" + display.getKey() + "' of server '"
                        + display.getValue() + "' conflicts with a server address");
            }
        }
        for (Map.Entry<String, String> alias : aliasOwners.entrySet()) {
            String displayOwner = displayOwners.get(alias.getKey());
            if (displayOwner != null) {
                throw new IllegalArgumentException("alias '" + alias.getKey() + "' of server '"
                        + alias.getValue() + "' conflicts with the display name of server '"
                        + displayOwner + "'");
            }
        }
    }

    /** 展示名也可能被传送命令解释为地址，例如含前导零的端口。 */
    private static String addressForm(String input) {
        if (input == null) {
            return null;
        }
        try {
            return TptoAddress.parse(input).format();
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static String findAddressKey(Map<String, ServerEntry> servers, String address) {
        for (String key : servers.keySet()) {
            if (sameIgnoringCase(key, address)) {
                return key;
            }
        }
        return null;
    }

    private static String mergeDisplayName(String address, String first, String second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        if (sameIgnoringCase(first, second)) {
            return first;
        }
        throw new IllegalArgumentException("address '" + address + "' has conflicting display names '"
                + first + "' and '" + second + "'");
    }

    private static boolean containsIgnoreCase(List<String> values, String needle) {
        if (needle == null) {
            return false;
        }
        for (String value : values) {
            if (sameIgnoringCase(value, needle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sameIgnoringCase(String first, String second) {
        return first != null && second != null && String.CASE_INSENSITIVE_ORDER.compare(first, second) == 0;
    }

    private static int indexOfIgnoreCase(List<String> values, String needle) {
        if (needle == null) {
            return -1;
        }
        for (int i = 0; i < values.size(); i++) {
            if (sameIgnoringCase(values.get(i), needle)) {
                return i;
            }
        }
        return -1;
    }
}
