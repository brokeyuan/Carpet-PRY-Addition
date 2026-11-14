package me.primaryuan.carpet.handler.fakegames;

import me.primaryuan.carpet.i18n.ServerI18n;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 一局小游戏的会话：阶段推进、成员管理、区域判定与虚拟淘汰全部收口于此。
 *
 * <p>阶段流：WAITING（准备，发起者点击开始）→ COUNTDOWN（3 秒，条件失效回到准备）
 * → RUNNING → FINISHED。成员有效性每 tick 即时校验；真实死亡仅使玩家退出本局，
 * 死亡流程完全交给原版与现有模块。</p>
 *
 * <p>虚拟淘汰 = 实体事件 35 图腾动画 + Title 原因 + 成员聊天通报，随后停止该成员
 * 的本局判定；血量、背包、经验、模式均不受影响。结束流程先冻结成绩快照，再逐段
 * 隔离异常执行表现与玩法清理，任何表现层失败都不会阻止玩法清理与战绩入账。</p>
 */
public final class GameSession {
    private static final Logger LOGGER = LogManager.getLogger("CarpetPrimaryuan");

    /** 默认游戏区域半径（管理员预设缺失时的兜底） */
    public static final int DEFAULT_RADIUS = 32;
    /** 准备阶段无操作最长等待（tick），超时取消 */
    public static final int WAITING_TIMEOUT_TICKS = 20 * 600;
    /** 开局倒计时时长（tick） */
    public static final int COUNTDOWN_TICKS = 60;
    /** 成员区域校验周期（tick）；成员有效性每 tick 校验 */
    private static final int VALIDATE_INTERVAL = 10;
    /** 越界宽限（tick），期间每 2 秒警告一次 */
    private static final int OUT_OF_BOUNDS_GRACE_TICKS = 100;
    /** 准备页预览刷新周期（tick） */
    private static final int PREVIEW_INTERVAL = 20;

    /** 专用输入归属结果：局外不接管、局内拒绝但消费、局内已处理。 */
    public enum InputResult {
        NOT_CLAIMED,
        REJECTED,
        HANDLED;

        public boolean consumed() {
            return this != NOT_CLAIMED;
        }
    }

    /** 本局唯一 ID：所有聊天按钮都携带，旧按钮不会命中新一局 */
    public final String id;
    public final GameType type;
    /** 发起者；退出后在存活成员间转移（开始/结束权限随之转移） */
    public UUID host;
    public final ServerLevel level;
    public final BlockPos center;
    public final int radius;
    public final int minY;
    public final int maxY;
    public final boolean checkHeight;
    public final String presetName;
    /** 统一场地几何：判定与显示共用 */
    public final GameArea area;

    public SessionPhase phase = SessionPhase.WAITING;
    public int phaseTicks;
    /** 玩家在准备阶段指定的关键点（如木头人终点），未指定为 null */
    public BlockPos goalPos;
    /** 兼容旧调用的附加参数；新代码统一读取 options */
    public String option;
    /** 最近一次开始检查的失败原因；begin 返回 not_ready 时供面板显示。 */
    public Component lastStartIssue;

    /** 本局设置（由 GameType.settings 的默认值初始化，准备阶段可调） */
    public final Map<String, String> options = new LinkedHashMap<>();

    final Map<UUID, GameMember> members = new LinkedHashMap<>();
    private final Set<UUID> participants = new LinkedHashSet<>();
    private final Set<UUID> abandoned = new LinkedHashSet<>();
    private final GameLogic logic;
    private final PlayerLookup playerLookup;

    private final Map<UUID, Integer> finalScores = new LinkedHashMap<>();
    private List<UUID> finalWinners = List.of();
    private boolean finalDraw;
    private boolean finalCancelled;
    private int resultTicks;

    private int validateCounter;
    private final Map<UUID, Integer> outOfBoundsTicks = new LinkedHashMap<>();
    /** 同一攻击者同一 tick 只接受一次游戏攻击，避免多回调重复触发。 */
    private final Map<UUID, Integer> lastAttackTick = new LinkedHashMap<>();
    private boolean ended;

    /** 仅本规则内部使用的玩家查找入口；测试可注入轻量映射。 */
    @FunctionalInterface
    interface PlayerLookup {
        ServerPlayer get(UUID id);
    }

    GameSession(GameType type, ServerPlayer host, GameLogic logic) {
        this(type, host, logic, id -> {
            MinecraftServer server = host.level().getServer();
            return server == null ? null : server.getPlayerList().getPlayer(id);
        }, null, null, null, null);
    }

    GameSession(GameType type, ServerPlayer host, GameLogic logic, PlayerLookup playerLookup) {
        this(type, host, logic, playerLookup, null, null, null, null);
    }

    GameSession(GameType type, ServerPlayer host, GameLogic logic, PlayerLookup playerLookup,
                String presetName, FakeGameSettings.Preset preset, Map<String, String> initialOptions) {
        this(type, host, logic, playerLookup, presetName, preset, initialOptions, null);
    }

    GameSession(GameType type, ServerPlayer host, GameLogic logic, PlayerLookup playerLookup,
                String presetName, FakeGameSettings.Preset preset, Map<String, String> initialOptions,
                BlockPos centerOverride) {
        this.id = UUID.randomUUID().toString().substring(0, 8);
        this.type = type;
        this.host = host.getUUID();
        this.level = (ServerLevel) host.level();
        this.center = centerOverride != null ? centerOverride : host.blockPosition();
        this.logic = logic;
        this.playerLookup = playerLookup;
        FakeGameSettings.Preset resolved = preset != null
                ? preset : FakeGameSettings.preset(presetName);
        this.presetName = resolved.name();
        this.radius = FakeGameSettings.clampRadius(resolved.radius());
        this.minY = center.getY() + resolved.minY();
        this.maxY = center.getY() + resolved.maxY();
        this.checkHeight = type == GameType.ELYTRA;
        this.area = buildArea(type, resolved, center);
        for (GameType.Setting setting : type.settings()) {
            options.put(setting.key(), setting.def());
        }
        if (initialOptions != null) {
            for (Map.Entry<String, String> entry : initialOptions.entrySet()) {
                if (options.containsKey(entry.getKey())) {
                    options.put(entry.getKey(), entry.getValue());
                }
            }
        }
        this.option = options.get("mode");
        refreshPreparation();
    }

    private static GameArea buildArea(GameType type, FakeGameSettings.Preset preset, BlockPos center) {
        double cx = center.getX() + 0.5;
        double cz = center.getZ() + 0.5;
        int minY = center.getY() + preset.minY();
        int maxY = center.getY() + preset.maxY();
        if (!type.requiresArea()) {
            return GameArea.none();
        }
        if (type == GameType.ELYTRA) {
            return GameArea.box(cx, cz, FakeGameSettings.clampRadius(preset.radius()), minY, maxY);
        }
        if (preset.rect()) {
            return GameArea.rect(cx, cz, preset.width(), preset.length(), minY, maxY);
        }
        return GameArea.circle(cx, cz, FakeGameSettings.clampRadius(preset.radius()), minY, maxY);
    }

    // ==================== 成员管理 ====================

    /** WAITING 阶段加入（发起者创建时即加入；曾退出者允许重新加入） */
    public boolean addPlayer(ServerPlayer player) {
        if (phase != SessionPhase.WAITING) {
            return false;
        }
        GameMember existing = members.get(player.getUUID());
        if (existing != null && existing.state != MemberState.LEFT) {
            return false;
        }
        if (joinRejection(player) != null) {
            return false;
        }
        if (activeCount() >= type.maxPlayers) {
            return false;
        }
        if (existing != null) {
            existing.state = MemberState.ACTIVE;
            existing.name = player.getName().getString();
            existing.clearElimination();
            broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.player_joined_chat",
                    player.getName().getString(), activeCount(), members.size()));
            playJoinSound();
            refreshPreparation();
            return true;
        }
        GameMember member = new GameMember(player.getUUID());
        member.name = player.getName().getString();
        members.put(player.getUUID(), member);
        broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.player_joined_chat",
                player.getName().getString(), activeCount(), members.size()));
        playJoinSound();
        refreshPreparation();
        return true;
    }

    private void playJoinSound() {
        soundToActive(SoundEvents.NOTE_BLOCK_PLING, 0.6f, 1.5f);
    }

    /** 加入资格检查；返回拒绝原因的 lang 键片段，合格返回 null。 */
    public String joinRejection(ServerPlayer player) {
        if (player.level() != level) {
            return "join_dimension";
        }
        if (player.isSpectator()) {
            return "join_spectator";
        }
        if (!player.isAlive() || player.isDeadOrDying()) {
            return "join_dead";
        }
        if (phase != SessionPhase.WAITING) {
            return "join_too_late";
        }
        if (type.requiresArea() && !inRegion(player)) {
            return "join_region";
        }
        return null;
    }

    /** 退出本局（主动离开或客观原因），返回是否确有退出发生 */
    public boolean removePlayer(ServerPlayer player, String reasonChatKey, Object... args) {
        Map<UUID, Component> messages = new LinkedHashMap<>();
        if (reasonChatKey != null) {
            messages.put(player.getUUID(), ServerI18n.tr(reasonChatKey, args));
        }
        return removeMembers(List.of(player.getUUID()), messages);
    }

    /**
     * 同批移出成员：先更新全部状态，再逐个通报并回调玩法，最后统一结算。
     * 离线成员没有 ServerPlayer，玩法按 UUID 清理，不伪造实体。
     */
    private boolean removeMembers(Collection<UUID> ids, Map<UUID, Component> selfMessages) {
        List<UUID> removing = new ArrayList<>();
        for (UUID id : new LinkedHashSet<>(ids)) {
            GameMember member = members.get(id);
            if (member != null && member.state != MemberState.LEFT) {
                removing.add(id);
            }
        }
        if (removing.isEmpty()) {
            return false;
        }
        boolean wasActive = false;
        for (UUID id : removing) {
            GameMember member = members.get(id);
            if (member.state == MemberState.ACTIVE) {
                wasActive = true;
                if (phase == SessionPhase.RUNNING) {
                    abandoned.add(id);
                }
            }
            member.state = MemberState.LEFT;
            outOfBoundsTicks.remove(id);
        }
        for (UUID id : removing) {
            ServerPlayer player = player(id);
            Component message = selfMessages.get(id);
            if (player != null && message != null) {
                player.sendSystemMessage(message);
            }
            broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.player_left_chat", nameOf(id)));
            try {
                logic.onPlayerLeave(this, id, player, false);
            } catch (Throwable t) {
                LOGGER.error("[FakeGames] onPlayerLeave failed for {}", id, t);
            }
        }
        boolean hostRemoved = removing.contains(host);
        if (hostRemoved) {
            if (phase == SessionPhase.WAITING || phase == SessionPhase.COUNTDOWN) {
                cancel("cancel_host");
                return true;
            }
            if (phase == SessionPhase.RUNNING) {
                transferHost();
            }
        }
        if (phase == SessionPhase.RUNNING && activeCount() == 0) {
            cancel("cancel_all_left");
            return true;
        }
        if (wasActive && phase == SessionPhase.RUNNING && type.autoLastStanding) {
            checkRemaining();
        }
        // 运行期成员变化不重跑准备逻辑（避免重建靶位/点位等一次性数据）
        if (phase == SessionPhase.WAITING) {
            refreshPreparation();
        }
        return true;
    }

    private void transferHost() {
        for (GameMember member : members.values()) {
            if (member.state == MemberState.ACTIVE) {
                host = member.id;
                broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.host_changed", nameOf(member.id)));
                return;
            }
        }
    }

    public GameMember member(UUID id) {
        return members.get(id);
    }

    public ServerPlayer player(UUID id) {
        return playerLookup.get(id);
    }

    public String nameOf(UUID id) {
        ServerPlayer player = player(id);
        if (player != null) {
            GameMember member = members.get(id);
            if (member != null) {
                member.name = player.getName().getString();
            }
            return player.getName().getString();
        }
        GameMember member = members.get(id);
        if (member != null && member.name != null && !member.name.isBlank()) {
            return member.name;
        }
        return id.toString().substring(0, 8);
    }

    /** 指定状态且在线的成员（表现层使用，含死亡/旁观过渡态）。 */
    public List<ServerPlayer> players(MemberState state) {
        List<ServerPlayer> result = new ArrayList<>();
        for (GameMember member : members.values()) {
            if (member.state != state) {
                continue;
            }
            ServerPlayer player = player(member.id);
            if (player != null) {
                result.add(player);
            }
        }
        return result;
    }

    /**
     * 有效成员即时快照：状态 ACTIVE、实体仍是当前在线实体、存活、非旁观、同维度。
     * 输入入口与每 tick 判定都使用这一份，不等 10 tick 巡检窗口。
     */
    public boolean isEffective(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        GameMember member = members.get(player.getUUID());
        if (member == null || member.state != MemberState.ACTIVE) {
            return false;
        }
        if (playerLookup.get(member.id) != player) {
            return false;
        }
        return player.isAlive() && !player.isDeadOrDying() && !player.isSpectator()
                && player.level() == level;
    }

    public List<ServerPlayer> activePlayers() {
        List<ServerPlayer> result = new ArrayList<>();
        for (GameMember member : members.values()) {
            if (member.state != MemberState.ACTIVE) {
                continue;
            }
            ServerPlayer player = player(member.id);
            if (isEffective(player)) {
                result.add(player);
            }
        }
        return result;
    }

    public int activeCount() {
        int count = 0;
        for (GameMember member : members.values()) {
            if (member.state == MemberState.ACTIVE && isEffective(player(member.id))) {
                count++;
            }
        }
        return count;
    }

    public Set<UUID> participants() {
        return Set.copyOf(participants);
    }

    public Set<UUID> abandoned() {
        return Set.copyOf(abandoned);
    }

    /** ACTIVE 成员 UUID 快照；离线成员也包含在内，用于成员校验。 */
    private List<UUID> activeMemberIds() {
        List<UUID> ids = new ArrayList<>();
        for (GameMember member : members.values()) {
            if (member.state == MemberState.ACTIVE) {
                ids.add(member.id);
            }
        }
        return ids;
    }

    // ==================== 设置与开始 ====================

    public String option(String key) {
        return options.getOrDefault(key, "");
    }

    public int intOption(String key, int fallback) {
        try {
            return Integer.parseInt(options.getOrDefault(key, Integer.toString(fallback)));
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    public double doubleOption(String key, double fallback) {
        try {
            return Double.parseDouble(options.getOrDefault(key, Double.toString(fallback)));
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    public boolean boolOption(String key, boolean fallback) {
        String value = options.get(key);
        return value == null ? fallback : Boolean.parseBoolean(value);
    }

    /** 准备阶段修改设置；只接受 GameType 声明的键与选项。 */
    public boolean setOption(String key, String value) {
        if (phase != SessionPhase.WAITING) {
            return false;
        }
        for (GameType.Setting setting : type.settings()) {
            if (!setting.key().equals(key)) {
                continue;
            }
            if (!setting.accepts(value)) {
                return false;
            }
            options.put(key, value);
            if ("mode".equals(key)) {
                option = value;
            }
            refreshPreparation();
            return true;
        }
        return false;
    }

    /** 让玩法在准备阶段生成/校验场地数据；可重复调用。 */
    public void refreshPreparation() {
        try {
            logic.onPrepare(this);
        } catch (Throwable t) {
            LOGGER.error("[FakeGames] onPrepare failed", t);
        }
    }

    /** 发起者/管理员点击开始；返回 null 表示进入倒计时，否则返回错误代码。 */
    public String begin(ServerPlayer actor, boolean admin) {
        if (phase != SessionPhase.WAITING) {
            return "not_waiting";
        }
        if (actor == null || (!admin && !host.equals(actor.getUUID()))) {
            return "not_host";
        }
        lastStartIssue = null;
        refreshPreparation();
        String issue = startIssueCode();
        if (issue != null) {
            return issue;
        }
        phase = SessionPhase.COUNTDOWN;
        phaseTicks = 0;
        validateCounter = 0;
        broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.countdown_started",
                type.minPlayers, activeCount()));
        for (ServerPlayer player : activePlayers()) {
            FakeGameEffects.title(player,
                    ServerI18n.tr("carpetprimaryuan.fakegames.get_ready"),
                    Component.empty(), 0, 40, 10);
        }
        return null;
    }

    /**
     * 准备与开始共用的校验：人数、有效成员、依赖、场地与玩法准备。
     * 返回错误代码；具体原因写入 lastStartIssue。
     */
    public String startIssueCode() {
        if (type.unavailableKey() != null) {
            return "unavailable";
        }
        if (activeCount() < type.minPlayers) {
            return "min_players";
        }
        if (activeCount() > type.maxPlayers) {
            return "max_players";
        }
        for (GameMember member : members.values()) {
            if (member.state != MemberState.ACTIVE) {
                continue;
            }
            if (!isEffective(player(member.id))) {
                return "invalid_member";
            }
        }
        if (type.requiresArea()) {
            for (ServerPlayer player : activePlayers()) {
                if (!inRegion(player)) {
                    return "invalid_member";
                }
            }
        }
        String dependency = dependencyIssue();
        if (dependency != null) {
            lastStartIssue = ServerI18n.tr(dependency);
            return "not_ready";
        }
        Component gameIssue = prepareIssue();
        if (gameIssue != null) {
            lastStartIssue = gameIssue;
            return "not_ready";
        }
        return null;
    }

    /** 局内临时能力依赖：规则开启或管理员允许临时应用。 */
    private String dependencyIssue() {
        if (type != GameType.HIDE_AND_SEEK) {
            return null;
        }
        String mode = option("mode");
        if ("shrink".equals(mode) && !FakeGameSettings.ruleEnabled("playerScale")
                && !FakeGameSettings.temporaryRulesAllowed()) {
            return "carpetprimaryuan.fakegames.error.unavailable";
        }
        if ("herb".equals(mode) && !FakeGameSettings.ruleEnabled("invisibleInTallGrass")
                && !FakeGameSettings.temporaryRulesAllowed()) {
            return "carpetprimaryuan.fakegames.error.unavailable";
        }
        return null;
    }

    /** 玩法侧准备检查；返回 null 表示就绪，否则返回给玩家看的原因。 */
    public Component prepareIssue() {
        try {
            return logic.prepareIssue(this);
        } catch (Throwable t) {
            LOGGER.error("[FakeGames] prepareIssue failed", t);
            return ServerI18n.tr("carpetprimaryuan.fakegames.error.internal");
        }
    }

    /** 倒计时中条件失效：回到准备阶段并说明原因。 */
    private void backToWaiting(Component reason) {
        if (phase != SessionPhase.COUNTDOWN) {
            return;
        }
        phase = SessionPhase.WAITING;
        phaseTicks = 0;
        validateCounter = 0;
        broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.countdown_back", reason.getString()));
        soundToActive(SoundEvents.NOTE_BLOCK_BASS, 0.8f, 0.7f);
        refreshPreparation();
    }

    // ==================== 淘汰与结算 ====================

    /** 虚拟淘汰：图腾动画 + Title 原因 + 聊天通报，随后停止该成员的本局判定。 */
    public void eliminate(ServerPlayer player, String reasonKey, Object... reasonArgs) {
        eliminateBatch(List.of(player), reasonKey, reasonArgs);
    }

    /** 同批淘汰：先更新全部成员状态，再逐个播放表现并回调玩法，最后只结算一次。 */
    public void eliminateBatch(Collection<ServerPlayer> players, String reasonKey, Object... reasonArgs) {
        if (phase != SessionPhase.RUNNING) {
            return;
        }
        List<UUID> ids = new ArrayList<>();
        Map<UUID, ServerPlayer> online = new LinkedHashMap<>();
        for (ServerPlayer player : players) {
            ids.add(player.getUUID());
            online.putIfAbsent(player.getUUID(), player);
            outOfBoundsTicks.remove(player.getUUID());
        }
        Component reason = ServerI18n.tr(reasonKey, reasonArgs);
        List<GameMember> eliminated = EliminationBatch.apply(members, ids, reason, member -> {
            member.eliminationKey = reasonKey;
            ServerPlayer player = online.get(member.id);
            if (player == null) {
                player = player(member.id);
            }
            if (player != null) {
                try {
                    FakeGameEffects.playTotemAnimation(player);
                    FakeGameEffects.title(player,
                            ServerI18n.tr("carpetprimaryuan.fakegames.eliminated_title"),
                            reason, 5, 40, 15);
                    player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.fakegames.eliminated_self"));
                } catch (Throwable t) {
                    LOGGER.error("[FakeGames] elimination effect failed", t);
                }
            }
            outOfBoundsTicks.remove(member.id);
            broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.eliminated_chat",
                    nameOf(member.id), reason.getString()));
            try {
                logic.onPlayerLeave(this, member.id, player, true);
            } catch (Throwable t) {
                LOGGER.error("[FakeGames] onPlayerLeave(eliminated) failed for {}", member.id, t);
            }
        });
        if (!eliminated.isEmpty() && phase == SessionPhase.RUNNING && type.autoLastStanding) {
            checkRemaining();
        }
    }

    private void checkRemaining() {
        if (phase != SessionPhase.RUNNING) {
            return;
        }
        int active = activeCount();
        if (active <= 1) {
            List<ServerPlayer> left = activePlayers();
            finish(left.isEmpty() ? null : left.get(0).getUUID());
        }
    }

    public void finish(UUID winner) {
        finish(winner, null);
    }

    public void finish(UUID winner, Component customSubtitle) {
        List<UUID> winners = winner == null ? List.of() : List.of(winner);
        finishWinners(winners, customSubtitle);
    }

    /** 阵营/多人获胜：所有给出 UUID 都记胜场。 */
    public void finishTeam(Collection<UUID> winners, Component customSubtitle) {
        finishWinners(new ArrayList<>(winners), customSubtitle);
    }

    /** 平局：没有胜者，但正常入账参与场次。 */
    public void finishDraw(Component customSubtitle) {
        finishWinners(List.of(), customSubtitle);
    }

    /**
     * 按当前有效成员的积分结算：最高分唯一才产生胜者，并列或全零按平局。
     * 已退出成员不参与排名，其成绩仍按弃权保留。
     */
    public void finishTop(Component customSubtitle) {
        if (phase != SessionPhase.RUNNING) {
            return;
        }
        int best = Integer.MIN_VALUE;
        List<UUID> bestIds = new ArrayList<>();
        for (ServerPlayer player : activePlayers()) {
            GameMember member = members.get(player.getUUID());
            int score = member == null ? 0 : member.score;
            if (score > best) {
                best = score;
                bestIds.clear();
                bestIds.add(player.getUUID());
            } else if (score == best) {
                bestIds.add(player.getUUID());
            }
        }
        if (best <= 0 || bestIds.size() != 1) {
            finishDraw(customSubtitle);
        } else {
            finish(bestIds.get(0), customSubtitle);
        }
    }

    private void finishWinners(List<UUID> winners, Component customSubtitle) {
        if (phase != SessionPhase.RUNNING) {
            return;
        }
        boolean scored = members.values().stream().anyMatch(m -> m.score != 0);
        Component subtitle;
        if (customSubtitle != null) {
            subtitle = customSubtitle;
        } else if (winners.size() == 1 && !scored) {
            subtitle = ServerI18n.tr("carpetprimaryuan.fakegames.winner_subtitle", nameOf(winners.get(0)));
        } else if (scored) {
            subtitle = ServerI18n.tr("carpetprimaryuan.fakegames.final_score", scoreboardText());
        } else {
            subtitle = ServerI18n.tr("carpetprimaryuan.fakegames.draw_subtitle");
        }
        endSession(false, winners,
                ServerI18n.tr("carpetprimaryuan.fakegames.finished_title"), subtitle);
    }

    /** 异常终止（人数不足/超时/规则关闭/发起者退出/强制结束等） */
    public void cancel(String reasonKey, Object... reasonArgs) {
        if (phase == SessionPhase.FINISHED) {
            return;
        }
        endSession(true, List.of(),
                ServerI18n.tr("carpetprimaryuan.fakegames.cancelled_title"),
                ServerI18n.tr("carpetprimaryuan.fakegames.cancelled_reason",
                        ServerI18n.tr("carpetprimaryuan.fakegames." + reasonKey, reasonArgs).getString()));
    }

    private void endSession(boolean cancelled, List<UUID> winners, Component title, Component subtitle) {
        if (phase == SessionPhase.FINISHED) {
            return;
        }
        // 先冻结本局成绩：之后的清理、回调或离线变化都不再改写结算数据
        finalScores.clear();
        for (GameMember member : members.values()) {
            if (participants.contains(member.id)) {
                finalScores.put(member.id, member.score);
            }
        }
        finalWinners = List.copyOf(winners);
        finalDraw = !cancelled && winners.isEmpty();
        finalCancelled = cancelled;
        resultTicks = phaseTicks;
        phase = SessionPhase.FINISHED;
        try {
            for (ServerPlayer player : players(MemberState.ACTIVE)) {
                try {
                    FakeGameEffects.title(player, title, subtitle, 5, 60, 20);
                    FakeGameEffects.sound(player, SoundEvents.NOTE_BLOCK_BELL, 1.0f,
                            cancelled ? 0.6f : 1.2f);
                } catch (Throwable t) {
                    LOGGER.error("[FakeGames] finish effect failed", t);
                }
            }
            for (ServerPlayer player : players(MemberState.ELIMINATED)) {
                try {
                    player.sendSystemMessage(subtitle);
                } catch (Throwable t) {
                    LOGGER.error("[FakeGames] finish message failed", t);
                }
            }
            if (!cancelled && scored()) {
                broadcast(Component.literal("§e" + scoreboardText()));
            }
            broadcast(subtitle);
        } catch (Throwable t) {
            LOGGER.error("[FakeGames] finish broadcast failed", t);
        } finally {
            try {
                logic.onEnd(this);
            } catch (Throwable t) {
                LOGGER.error("[FakeGames] logic.onEnd failed", t);
            } finally {
                ended = true;
                try {
                    FakeGameResults.record(this, cancelled, winners);
                } catch (Throwable t) {
                    LOGGER.error("[FakeGames] result recording failed", t);
                }
                FakeGameManager.get().onSessionFinished(this);
                sendResultPanel(title, subtitle, cancelled);
            }
        }
    }

    /** 结束后给在线成员发续局面板；按钮携带旧场次 id，执行时再复核。 */
    private void sendResultPanel(Component title, Component subtitle, boolean cancelled) {
        for (GameMember member : members.values()) {
            ServerPlayer player = player(member.id);
            if (player == null) {
                continue;
            }
            try {
                player.sendSystemMessage(FakeGameUi.separator());
                player.sendSystemMessage(FakeGameUi.line(
                        Component.literal("§6§l" + title.getString() + " ").append(subtitle)));
                player.sendSystemMessage(FakeGameUi.line(
                        FakeGameUi.button(tr("result.again"), "/fakegame again " + id,
                                tr("result.again_hover")),
                        Component.literal("  "),
                        FakeGameUi.button(tr("result.change"), "/fakegame list",
                                tr("result.change_hover"), ChatFormatting.AQUA),
                        Component.literal("  "),
                        FakeGameUi.button(tr("result.scores"), "/fakegame results " + id,
                                tr("result.scores_hover"), ChatFormatting.YELLOW)));
                player.sendSystemMessage(FakeGameUi.separator());
            } catch (Throwable t) {
                LOGGER.error("[FakeGames] result panel failed", t);
            }
        }
        if (!cancelled && !finalScores.isEmpty()) {
            LOGGER.info("[FakeGames] session {} finished, winners={}, scores={}",
                    id, finalWinners, finalScores);
        }
    }

    private static String tr(String key) {
        return ServerI18n.tr("carpetprimaryuan.fakegames." + key).getString();
    }

    /** 停服清理：即使取消流程抛异常也必须执行玩法清理；可重复调用。 */
    public void shutdown() {
        if (phase != SessionPhase.FINISHED) {
            try {
                cancel("cancel_server_stop");
            } catch (Throwable t) {
                LOGGER.error("[FakeGames] shutdown cancel failed", t);
            }
        }
        if (!ended) {
            ended = true;
            try {
                logic.onEnd(this);
            } catch (Throwable t) {
                LOGGER.error("[FakeGames] shutdown cleanup failed", t);
            }
        }
        phase = SessionPhase.FINISHED;
    }

    private boolean scored() {
        return members.values().stream().anyMatch(m -> m.score != 0);
    }

    private String scoreboardText() {
        List<GameMember> ranked = new ArrayList<>(members.values());
        ranked.sort(Comparator.comparingInt((GameMember m) -> m.score).reversed());
        StringBuilder sb = new StringBuilder();
        for (GameMember member : ranked) {
            if (sb.length() > 0) {
                sb.append("§7, §f");
            }
            sb.append(nameOf(member.id));
            if (member.score != 0) {
                sb.append("§7: ").append(member.score);
            }
        }
        return sb.toString();
    }

    // ==================== 成绩快照 ====================

    public int finalScore(UUID id) {
        return finalScores.getOrDefault(id, 0);
    }

    public Map<UUID, Integer> finalScores() {
        return Map.copyOf(finalScores);
    }

    public List<UUID> finalWinners() {
        return finalWinners;
    }

    public boolean finalDraw() {
        return finalDraw;
    }

    public boolean finalCancelled() {
        return finalCancelled;
    }

    public int resultTicks() {
        return resultTicks;
    }

    // ==================== 消息与表现 ====================

    /** 发给全部在线成员（含已淘汰/已退出，便于观战了解进展） */
    public void broadcast(Component message) {
        for (GameMember member : members.values()) {
            ServerPlayer player = player(member.id);
            if (player != null) {
                player.sendSystemMessage(message);
            }
        }
    }

    /** 只发给存活成员 */
    public void chatActive(Component message) {
        for (ServerPlayer player : activePlayers()) {
            player.sendSystemMessage(message);
        }
    }

    /** 存活成员 ActionBar（当前规则/积分等持续提示） */
    public void actionbarActive(Component message) {
        for (ServerPlayer player : activePlayers()) {
            FakeGameEffects.actionbar(player, message);
        }
    }

    public void titleActive(Component title, Component subtitle, int fadeIn, int stay, int fadeOut) {
        for (ServerPlayer player : activePlayers()) {
            FakeGameEffects.title(player, title, subtitle, fadeIn, stay, fadeOut);
        }
    }

    public void soundToActive(net.minecraft.core.Holder<net.minecraft.sounds.SoundEvent> sound,
                              float volume, float pitch) {
        for (ServerPlayer player : activePlayers()) {
            FakeGameEffects.sound(player, sound, volume, pitch);
        }
    }

    /** 全部成员视图（跨包只读遍历用） */
    public Collection<GameMember> allMembers() {
        return java.util.Collections.unmodifiableCollection(members.values());
    }

    public boolean isHost(UUID id) {
        return host.equals(id);
    }

    /** 你演我猜：表演者回看本轮题目；旧轮次按钮不会命中新题。 */
    public boolean showWord(ServerPlayer player) {
        return logic instanceof me.primaryuan.carpet.handler.fakegames.games.CharadesGame charades
                && charades.showWord(this, player, id);
    }

    /** /fg guess 的转发入口（玩法侧 onGuess） */
    public InputResult tryGuess(ServerPlayer player, String message) {
        if (phase != SessionPhase.RUNNING || player == null) {
            return InputResult.NOT_CLAIMED;
        }
        GameMember member = members.get(player.getUUID());
        if (member == null) {
            return InputResult.NOT_CLAIMED;
        }
        if (!isEffective(player)) {
            // 已淘汰/离线/旁观成员的猜测不属于有效输入，交给命令层给出统一提示
            return InputResult.NOT_CLAIMED;
        }
        try {
            return logic.onGuess(this, player, message) ? InputResult.HANDLED : InputResult.REJECTED;
        } catch (Throwable t) {
            LOGGER.error("[FakeGames] onGuess failed", t);
            return InputResult.REJECTED;
        }
    }

    /**
     * 有效攻击命中的转发入口。三态：
     * 先由玩法声明这次攻击是否属于专用操作，未声明的保持原版 PVP；
     * 已声明的攻击即使因成员/距离/视线/冷却被拒绝也消费，只有真正处理成功才推进冷却。
     */
    public InputResult tryAttack(ServerPlayer attacker, ServerPlayer victim) {
        if (phase != SessionPhase.RUNNING || attacker == null || victim == null
                || attacker == victim) {
            return InputResult.NOT_CLAIMED;
        }
        GameMember attackerMember = members.get(attacker.getUUID());
        GameMember victimMember = members.get(victim.getUUID());
        if (attackerMember == null || victimMember == null) {
            return InputResult.NOT_CLAIMED;
        }
        // 归属规则：双方都必须是当前有效参与者，否则保持原版 PVP（含已退出/已淘汰目标）
        if (!isEffective(attacker) || victimMember.state != MemberState.ACTIVE
                || !isEffective(victim)) {
            return InputResult.NOT_CLAIMED;
        }
        // 再判断这次攻击是否属于本玩法的专用操作；普通游戏与不相关目标保持原版 PVP
        boolean claimed;
        try {
            claimed = logic.claimsAttack(this, attacker, victim);
        } catch (Throwable t) {
            LOGGER.error("[FakeGames] claimsAttack failed", t);
            return InputResult.REJECTED;
        }
        if (!claimed) {
            return InputResult.NOT_CLAIMED;
        }
        // 已归属的专用操作：距离/视线/冷却/角色条件拒绝时消费输入，但不推进成功冷却
        if (attacker.level() != level || victim.level() != level) {
            return InputResult.REJECTED;
        }
        if (!FakeGameCombat.isWithinAttackRange(attacker, victim)
                || !attacker.hasLineOfSight(victim)) {
            return InputResult.REJECTED;
        }
        if (lastAttackTick.getOrDefault(attacker.getUUID(), Integer.MIN_VALUE) == phaseTicks
                || attacker.getAttackStrengthScale(0.5f) < 0.9f) {
            return InputResult.REJECTED;
        }
        boolean handled;
        try {
            handled = logic.onAttack(this, attacker, victim);
        } catch (Throwable t) {
            LOGGER.error("[FakeGames] onAttack failed", t);
            return InputResult.REJECTED;
        }
        if (!handled) {
            // 局内未处理的攻击同样消费，避免真实伤害、击退、着火与耐久损耗
            return InputResult.REJECTED;
        }
        lastAttackTick.put(attacker.getUUID(), phaseTicks);
        // 输入阶段取消原版 attack 后，需要自行推进攻击冷却，防止连点刷游戏操作
        attacker.resetAttackStrengthTicker();
        return InputResult.HANDLED;
    }

    /** 原版换手动作转发入口；局内成员的换手一律消费，玩法不处理也不执行原版交换。 */
    public InputResult trySwap(ServerPlayer player) {
        if (phase != SessionPhase.RUNNING || player == null) {
            return InputResult.NOT_CLAIMED;
        }
        GameMember member = members.get(player.getUUID());
        if (member == null || !isEffective(player)) {
            // 局外/已淘汰/旁观成员保留原版换手，不接管
            return InputResult.NOT_CLAIMED;
        }
        try {
            return logic.onSwap(this, player) ? InputResult.HANDLED : InputResult.REJECTED;
        } catch (Throwable t) {
            LOGGER.error("[FakeGames] onSwap failed", t);
            return InputResult.REJECTED;
        }
    }

    // ==================== 区域与校验 ====================

    /** 同维度且位于本局场地内；无场地玩法不做位置限制。 */
    public boolean inRegion(ServerPlayer player) {
        if (player.level() != level) {
            return false;
        }
        return area.contains(player.getX(), player.getY(), player.getZ());
    }

    /** 接近边界（用于提示，不参与判定）。 */
    public boolean nearBoundary(ServerPlayer player) {
        if (!area.finite() || player.level() != level) {
            return false;
        }
        if (area.horizontalMargin(player.getX(), player.getZ()) < 4.0) {
            return true;
        }
        return area.shape() == GameArea.Shape.BOX
                && (player.getY() - minY < 4.0 || maxY - player.getY() < 4.0);
    }

    public Component regionText() {
        return switch (area.shape()) {
            case NONE -> ServerI18n.tr("carpetprimaryuan.fakegames.region.none");
            case RECT -> ServerI18n.tr("carpetprimaryuan.fakegames.region.rect",
                    presetName, area.maxX() - area.minX() + 1, area.maxZ() - area.minZ() + 1);
            case BOX -> ServerI18n.tr("carpetprimaryuan.fakegames.region.height",
                    presetName, radius, minY, maxY);
            case CIRCLE -> ServerI18n.tr("carpetprimaryuan.fakegames.region.ground",
                    presetName, radius);
        };
    }

    /** 准备页检查项；ok=false 时 detail 说明原因。 */
    public record CheckItem(String key, boolean ok, String detail) {}

    public List<CheckItem> checklist() {
        List<CheckItem> checks = new ArrayList<>();
        checks.add(new CheckItem("players_min", activeCount() >= type.minPlayers,
                activeCount() + "/" + type.minPlayers));
        checks.add(new CheckItem("players_max", activeCount() <= type.maxPlayers,
                activeCount() + "/" + type.maxPlayers));
        int invalid = 0;
        for (GameMember member : members.values()) {
            if (member.state == MemberState.ACTIVE && !isEffective(player(member.id))) {
                invalid++;
            }
        }
        for (ServerPlayer player : activePlayers()) {
            if (type.requiresArea() && !inRegion(player)) {
                invalid++;
            }
        }
        checks.add(new CheckItem("members_valid", invalid == 0, Integer.toString(invalid)));
        String unavailable = type.unavailableKey();
        checks.add(new CheckItem("available", unavailable == null,
                unavailable == null ? "" : ServerI18n.tr(unavailable).getString()));
        String dependency = dependencyIssue();
        if (dependency != null) {
            checks.add(new CheckItem("rule_dependency", false,
                    ServerI18n.tr(dependency).getString()));
        } else if (type == GameType.HIDE_AND_SEEK && "shrink".equals(option("mode"))) {
            checks.add(new CheckItem("rule_playerScale",
                    FakeGameSettings.ruleEnabled("playerScale"), "playerScale"));
        } else if (type == GameType.HIDE_AND_SEEK && "herb".equals(option("mode"))) {
            checks.add(new CheckItem("rule_invisibleInTallGrass",
                    FakeGameSettings.ruleEnabled("invisibleInTallGrass"), "invisibleInTallGrass"));
        }
        Component gameIssue = prepareIssue();
        checks.add(new CheckItem("game_ready", gameIssue == null,
                gameIssue == null ? "" : gameIssue.getString()));
        return checks;
    }

    /** 本局成绩指标；射击速度赛等按模式区分。 */
    public GameType.Metric metric() {
        return type.metric(options.get("mode"));
    }

    /** 排行榜/战绩分组键：游戏 + 全部影响可比性的设置。 */
    public String resultKey() {
        StringBuilder key = new StringBuilder(type.id);
        for (String optionKey : type.scoreKeys()) {
            String value = options.getOrDefault(optionKey, "");
            if (!value.isEmpty()) {
                key.append('|').append(value);
            }
        }
        return key.toString();
    }

    // ==================== tick 推进 ====================

    /** 由 FakeGameManager 每服务端 tick 调用；返回 false 表示会话已结束 */
    boolean tick(MinecraftServer server) {
        phaseTicks++;
        switch (phase) {
            case WAITING -> tickWaiting();
            case COUNTDOWN -> tickCountdown();
            case RUNNING -> tickRunning();
            case FINISHED -> {
                return false;
            }
        }
        return phase != SessionPhase.FINISHED;
    }

    private void tickWaiting() {
        if (++validateCounter >= VALIDATE_INTERVAL) {
            validateCounter = 0;
            validateLobbyMembers();
            if (phase != SessionPhase.WAITING) {
                return;
            }
        }
        if (phaseTicks > WAITING_TIMEOUT_TICKS) {
            cancel("cancel_timeout");
            return;
        }
        if (phaseTicks % PREVIEW_INTERVAL == 0) {
            renderPreview();
        }
        FakeGameBoundary.tick(this);
    }

    private void tickCountdown() {
        // 倒计时期间每 tick 复核成员，失败立刻记录退出并回到准备
        validateLobbyMembers();
        if (phase != SessionPhase.COUNTDOWN) {
            return;
        }
        if (activeCount() < type.minPlayers) {
            backToWaiting(ServerI18n.tr("carpetprimaryuan.fakegames.error.min_players"));
            return;
        }
        Component issue;
        try {
            issue = logic.countdownIssue(this);
        } catch (Throwable t) {
            LOGGER.error("[FakeGames] countdownIssue failed", t);
            issue = ServerI18n.tr("carpetprimaryuan.fakegames.error.internal");
        }
        if (issue != null) {
            backToWaiting(issue);
            return;
        }
        int remaining = COUNTDOWN_TICKS - phaseTicks;
        int seconds = (remaining + 19) / 20;
        if (remaining % 20 == 0 && seconds > 0) {
            for (ServerPlayer player : players(MemberState.ACTIVE)) {
                FakeGameEffects.title(player,
                        Component.literal("§e" + seconds).withStyle(ChatFormatting.BOLD),
                        Component.empty(), 0, 20, 5);
                FakeGameEffects.sound(player, SoundEvents.NOTE_BLOCK_HAT, 1.0f, 1.0f);
            }
        }
        if (phaseTicks % PREVIEW_INTERVAL == 0) {
            renderPreview();
        }
        FakeGameBoundary.tick(this);
        if (remaining <= 0) {
            beginRunning();
        }
    }

    private void renderPreview() {
        try {
            logic.renderPreview(this);
        } catch (Throwable t) {
            LOGGER.error("[FakeGames] renderPreview failed", t);
        }
    }

    private void beginRunning() {
        validateLobbyMembers();
        if (phase != SessionPhase.COUNTDOWN) {
            return;
        }
        refreshPreparation();
        String issue = startIssueCode();
        if (issue != null) {
            Component reason = lastStartIssue != null ? lastStartIssue
                    : ServerI18n.tr("carpetprimaryuan.fakegames.error." + issue);
            backToWaiting(reason);
            return;
        }
        phase = SessionPhase.RUNNING;
        phaseTicks = 0;
        validateCounter = 0;
        outOfBoundsTicks.clear();
        lastAttackTick.clear();
        participants.clear();
        abandoned.clear();
        for (GameMember member : members.values()) {
            if (member.state == MemberState.ACTIVE) {
                participants.add(member.id);
            }
        }
        for (ServerPlayer player : players(MemberState.ACTIVE)) {
            FakeGameEffects.title(player,
                    ServerI18n.tr("carpetprimaryuan.fakegames.go_title"),
                    Component.empty(), 0, 20, 10);
        }
        soundToActive(SoundEvents.NOTE_BLOCK_PLING, 1.0f, 1.8f);
        try {
            logic.onStart(this);
        } catch (Throwable t) {
            LOGGER.error("[FakeGames] logic.onStart failed", t);
            cancel("cancel_error");
        }
    }

    private void tickRunning() {
        // 有效成员每 tick 复核：死亡/换维度/旁观在输入与计分前即时失效
        validateMembers();
        if (phase != SessionPhase.RUNNING) {
            return;
        }
        validateCounter++;
        if (validateCounter >= VALIDATE_INTERVAL) {
            validateCounter = 0;
            validateBounds();
            if (phase != SessionPhase.RUNNING) {
                return;
            }
        }
        try {
            logic.onTick(this);
        } catch (Throwable t) {
            LOGGER.error("[FakeGames] logic.onTick failed", t);
            cancel("cancel_error");
            return;
        }
        FakeGameBoundary.tick(this);
    }

    /** WAITING/COUNTDOWN：死亡、离线、跨维度、旁观立即移出；不校验区域（等待期允许走动）。 */
    private void validateLobbyMembers() {
        Map<UUID, Component> messages = new LinkedHashMap<>();
        for (UUID id : activeMemberIds()) {
            ServerPlayer player = player(id);
            if (player == null) {
                messages.put(id, ServerI18n.tr("carpetprimaryuan.fakegames.left_offline"));
            } else if (player.isDeadOrDying()) {
                messages.put(id, ServerI18n.tr("carpetprimaryuan.fakegames.left_death"));
            } else if (player.level() != level) {
                messages.put(id, ServerI18n.tr("carpetprimaryuan.fakegames.left_dimension"));
            } else if (player.isSpectator()) {
                messages.put(id, ServerI18n.tr("carpetprimaryuan.fakegames.left_spectator"));
            }
        }
        if (!messages.isEmpty()) {
            removeMembers(messages.keySet(), messages);
        }
    }

    /** 掉线/真实死亡/跨维度/旁观 → 退出本局；每 tick 执行，消除巡检窗口。 */
    private void validateMembers() {
        Map<UUID, Component> messages = new LinkedHashMap<>();
        for (UUID id : activeMemberIds()) {
            ServerPlayer player = player(id);
            if (player == null) {
                messages.put(id, ServerI18n.tr("carpetprimaryuan.fakegames.left_offline"));
            } else if (player.isDeadOrDying()) {
                messages.put(id, ServerI18n.tr("carpetprimaryuan.fakegames.left_death"));
            } else if (player.level() != level) {
                messages.put(id, ServerI18n.tr("carpetprimaryuan.fakegames.left_dimension"));
            } else if (player.isSpectator()) {
                messages.put(id, ServerI18n.tr("carpetprimaryuan.fakegames.left_spectator"));
            }
        }
        if (!messages.isEmpty()) {
            removeMembers(messages.keySet(), messages);
        }
    }

    /** 越界判定：每 10 tick 一次，给予宽限后按同批结算淘汰。 */
    private void validateBounds() {
        if (!type.requiresArea() || !area.finite()) {
            return;
        }
        List<ServerPlayer> outOfBounds = new ArrayList<>();
        for (ServerPlayer player : activePlayers()) {
            if (!inRegion(player)) {
                int ticks = outOfBoundsTicks.merge(player.getUUID(), VALIDATE_INTERVAL, Integer::sum);
                if (ticks == VALIDATE_INTERVAL) {
                    FakeGameEffects.actionbar(player, ServerI18n.tr(
                            "carpetprimaryuan.fakegames.out_of_bounds_warn",
                            OUT_OF_BOUNDS_GRACE_TICKS / 20));
                } else if (ticks >= OUT_OF_BOUNDS_GRACE_TICKS) {
                    outOfBounds.add(player);
                }
            } else {
                outOfBoundsTicks.remove(player.getUUID());
                if (nearBoundary(player) && phaseTicks % 20 == 0) {
                    FakeGameEffects.actionbar(player, ServerI18n.tr(
                            "carpetprimaryuan.fakegames.boundary_near",
                            Math.max(0, (int) area.horizontalMargin(player.getX(), player.getZ()))));
                }
            }
        }
        if (!outOfBounds.isEmpty()) {
            eliminateBatch(outOfBounds, "carpetprimaryuan.fakegames.reason.out_of_bounds");
        }
    }
}
