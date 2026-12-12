package me.primaryuan.carpet.handler.fakegames;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import me.primaryuan.carpet.config.PryJsonStore;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 假游戏战绩与排行榜（存档级，&lt;存档&gt;/carpet-pry-addition/fake-game-results.json）。
 *
 * <p>按游戏与全部影响可比性的设置分榜；使用 UUID 作为身份，显示名只作在线时快照。
 * 每局只入账一次；取消局不入正常胜负。积分、用时、并列与弃权分别记录，退出不会
 * 抹去已完成成绩。文件读取失败保留原文件并用空表运行，写入走基类原子写。</p>
 */
public final class FakeGameResults extends PryJsonStore {

    private static final FakeGameResults INSTANCE = new FakeGameResults();
    private static final int MAX_RECORDED_SESSIONS = 512;
    private static final int SAVE_RETRY_TICKS = 600;

    private final Map<String, Map<UUID, Entry>> games = new LinkedHashMap<>();
    private final Set<String> recordedSessions = new LinkedHashSet<>();
    private boolean active;
    private boolean dirty;
    private long nextSaveAttempt;

    private FakeGameResults() {
        super("FakeGameResults", "fake-game-results.json", Scope.WORLD, 1, null);
    }

    public static void onServerLoaded(MinecraftServer server) {
        INSTANCE.attach(server);
        INSTANCE.active = true;
    }

    public static void onServerClosed() {
        if (INSTANCE.dirty && !INSTANCE.flush()) {
            LOGGER.error("[FakeGameResults] Server closed with unsaved results");
        }
        INSTANCE.active = false;
        INSTANCE.detach();
    }

    public static void tick(MinecraftServer server) {
        if (INSTANCE.active && INSTANCE.server() == server && INSTANCE.dirty
                && server.getTickCount() >= INSTANCE.nextSaveAttempt) {
            INSTANCE.flush();
        }
    }

    private boolean flush() {
        if (save()) {
            dirty = false;
            return true;
        }
        nextSaveAttempt = (long) server().getTickCount() + SAVE_RETRY_TICKS;
        return false;
    }

    public record TopEntry(UUID id, String name, int plays, int wins, int draws, int abandons,
                           int best, int total, int bestTimeTicks) {}

    /** 结算入账；中途取消不记正常胜负，也不生成“取消”排行榜记录。 */
    public static boolean record(GameSession session, boolean cancelled, List<UUID> winners) {
        if (session == null || cancelled) {
            return false;
        }
        GameOutcome frozen = session.outcome();
        return frozen != null && frozen.winners().equals(winners) && record(frozen);
    }

    static boolean record(GameOutcome outcome) {
        if (!INSTANCE.active || outcome.cancelled() || outcome.scores().isEmpty()) {
            return false;
        }
        if (INSTANCE.isReadOnly()) {
            LOGGER.error("[FakeGameResults] Result {} cannot be recorded: results file is read-only", outcome.sessionId());
            return false;
        }
        if (!INSTANCE.recordedSessions.add(outcome.sessionId())) {
            return false;
        }
        while (INSTANCE.recordedSessions.size() > MAX_RECORDED_SESSIONS) {
            String oldest = INSTANCE.recordedSessions.iterator().next();
            INSTANCE.recordedSessions.remove(oldest);
        }
        String key = outcome.resultKey();
        Map<UUID, Entry> board = INSTANCE.games.computeIfAbsent(key, ignored -> new LinkedHashMap<>());
        Set<UUID> winSet = new LinkedHashSet<>(outcome.winners());
        Set<UUID> abandoned = outcome.abandoned();
        for (UUID id : outcome.scores().keySet()) {
            Entry entry = board.computeIfAbsent(id, ignored -> new Entry());
            entry.name = outcome.names().get(id);
            entry.plays = safeAdd(entry.plays, 1);
            if (winSet.contains(id)) {
                entry.wins = safeAdd(entry.wins, 1);
                if (outcome.metric() == GameType.Metric.TIME && outcome.ticks() > 0) {
                    int ticks = outcome.ticks();
                    entry.bestTimeTicks = entry.bestTimeTicks <= 0
                            ? ticks : Math.min(entry.bestTimeTicks, ticks);
                }
            }
            if (outcome.draw()) {
                entry.draws = safeAdd(entry.draws, 1);
            }
            if (abandoned.contains(id)) {
                entry.abandons = safeAdd(entry.abandons, 1);
            }
            int score = outcome.scores().get(id);
            entry.best = Math.max(entry.best, score);
            entry.total = safeAdd(entry.total, score);
        }
        boolean alreadyPending = INSTANCE.dirty;
        INSTANCE.dirty = true;
        if (alreadyPending && INSTANCE.server().getTickCount() < INSTANCE.nextSaveAttempt) {
            return false;
        }
        if (INSTANCE.flush()) {
            return true;
        }
        LOGGER.warn("[FakeGameResults] Result {} is in memory; retrying persistence after {} ticks",
                outcome.sessionId(), SAVE_RETRY_TICKS);
        return false;
    }

    private static int safeAdd(int a, int b) {
        long sum = (long) a + b;
        return sum > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) sum;
    }

    public static List<TopEntry> top(String key, int limit) {
        Map<UUID, Entry> board = INSTANCE.games.get(key);
        if (board == null || board.isEmpty()) {
            return List.of();
        }
        List<TopEntry> entries = new ArrayList<>();
        for (Map.Entry<UUID, Entry> e : board.entrySet()) {
            Entry entry = e.getValue();
            entries.add(new TopEntry(e.getKey(), entry.name, entry.plays, entry.wins,
                    entry.draws, entry.abandons, entry.best, entry.total, entry.bestTimeTicks));
        }
        entries.sort(Comparator.comparingInt(TopEntry::wins).reversed()
                .thenComparing(Comparator.comparingInt(TopEntry::best).reversed())
                .thenComparing(entry -> entry.bestTimeTicks() <= 0
                        ? Integer.MAX_VALUE : entry.bestTimeTicks())
                .thenComparing(TopEntry::name, String.CASE_INSENSITIVE_ORDER));
        return entries.size() > limit ? entries.subList(0, limit) : entries;
    }

    public static TopEntry personal(UUID id, String key) {
        Map<UUID, Entry> board = INSTANCE.games.get(key);
        if (board == null) {
            return null;
        }
        Entry entry = board.get(id);
        return entry == null ? null : new TopEntry(id, entry.name, entry.plays, entry.wins,
                entry.draws, entry.abandons, entry.best, entry.total, entry.bestTimeTicks);
    }

    /** 有无该榜数据（面板据此显示“暂无战绩”）。 */
    public static boolean hasBoard(String key) {
        Map<UUID, Entry> board = INSTANCE.games.get(key);
        return board != null && !board.isEmpty();
    }

    /** 全部已产生的榜单键（游戏|模式|难度），供排行面板按前缀筛选。 */
    public static List<String> keys() {
        return List.copyOf(INSTANCE.games.keySet());
    }

    @Override
    protected void applyData(JsonObject data) {
        Map<String, Map<UUID, Entry>> parsed = new LinkedHashMap<>();
        JsonElement gamesElement = data.get("games");
        if (gamesElement == null || !gamesElement.isJsonObject()) {
            requireBackupBeforeSave("games");
        } else {
            for (Map.Entry<String, JsonElement> gameEntry : gamesElement.getAsJsonObject().entrySet()) {
                if (!gameEntry.getValue().isJsonObject()) {
                    requireBackupBeforeSave("games/" + gameEntry.getKey());
                    continue;
                }
                JsonObject boardObject = gameEntry.getValue().getAsJsonObject();
                Map<UUID, Entry> board = new LinkedHashMap<>();
                JsonElement entriesElement = boardObject.get("entries");
                if (entriesElement == null || !entriesElement.isJsonObject()) {
                    requireBackupBeforeSave("games/" + gameEntry.getKey() + "/entries");
                } else {
                    for (Map.Entry<String, JsonElement> entry : entriesElement.getAsJsonObject().entrySet()) {
                        try {
                            UUID id = UUID.fromString(entry.getKey());
                            JsonObject object = entry.getValue().getAsJsonObject();
                            Entry record = new Entry();
                            record.name = object.has("name") ? object.get("name").getAsString() : "";
                            record.plays = counter(object, "plays");
                            record.wins = counter(object, "wins");
                            record.draws = counter(object, "draws");
                            record.abandons = counter(object, "abandons");
                            record.best = counter(object, "best");
                            record.total = counter(object, "total");
                            record.bestTimeTicks = counter(object, "bestTimeTicks");
                            board.put(id, record);
                        } catch (RuntimeException invalidEntry) {
                            requireBackupBeforeSave("games/" + gameEntry.getKey() + "/entries/" + entry.getKey());
                        }
                    }
                }
                parsed.put(gameEntry.getKey(), board);
            }
        }
        games.clear();
        games.putAll(parsed);
    }

    private static int counter(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null) {
            return 0;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("counter " + key + " is not numeric");
        }
        int value = element.getAsBigDecimal().intValueExact();
        if (value < 0) {
            throw new IllegalArgumentException("counter " + key + " is negative");
        }
        return value;
    }

    @Override
    protected JsonObject collectData() {
        JsonObject data = new JsonObject();
        JsonObject gamesObject = new JsonObject();
        for (Map.Entry<String, Map<UUID, Entry>> gameEntry : games.entrySet()) {
            JsonObject boardObject = new JsonObject();
            JsonObject entriesObject = new JsonObject();
            for (Map.Entry<UUID, Entry> entry : gameEntry.getValue().entrySet()) {
                Entry record = entry.getValue();
                JsonObject object = new JsonObject();
                object.addProperty("name", record.name);
                object.addProperty("plays", record.plays);
                object.addProperty("wins", record.wins);
                object.addProperty("draws", record.draws);
                object.addProperty("abandons", record.abandons);
                object.addProperty("best", record.best);
                object.addProperty("total", record.total);
                object.addProperty("bestTimeTicks", record.bestTimeTicks);
                entriesObject.add(entry.getKey().toString(), object);
            }
            boardObject.add("entries", entriesObject);
            gamesObject.add(gameEntry.getKey(), boardObject);
        }
        data.add("games", gamesObject);
        return data;
    }

    @Override
    protected void clearData() {
        games.clear();
        recordedSessions.clear();
        dirty = false;
        nextSaveAttempt = 0;
    }

    private static final class Entry {
        String name = "";
        int plays;
        int wins;
        int draws;
        int abandons;
        int best;
        int total;
        int bestTimeTicks;
    }
}
