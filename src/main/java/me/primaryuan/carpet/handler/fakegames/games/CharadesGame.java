package me.primaryuan.carpet.handler.fakegames.games;

import me.primaryuan.carpet.handler.fakegames.FakeGameUi;
import me.primaryuan.carpet.handler.fakegames.GameMember;
import me.primaryuan.carpet.handler.fakegames.GameSession;
import me.primaryuan.carpet.handler.fakegames.MemberState;
import me.primaryuan.carpet.handler.fakegames.SessionPhase;
import me.primaryuan.carpet.i18n.ServerI18n;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 你演我猜：内置双语题库，每轮随机一名表演者私发题目，表演者用原版动作
 * 表达，其他参与者用 /fg guess &lt;词&gt; 提交猜测（只处理参与者的明确猜测，
 * 不拦截公共聊天）。首位猜对者 +1 分并提前结束本轮，轮空则公布答案。
 * 表演者按成员顺序轮换，实际轮数按人数取整保证每人机会相同，最终按真实积分结算。
 */
public final class CharadesGame implements me.primaryuan.carpet.handler.fakegames.GameLogic {

    private record Word(String zh, String en, List<String> aliases) {
        Word(String zh, String en) {
            this(zh, en, List.of());
        }
    }

    /** 内置题库：日常事物，zh 为主答案、en 为可接受别名 */
    private static final Word[] WORDS = {
            new Word("猫", "cat"), new Word("狗", "dog"), new Word("大象", "elephant"),
            new Word("兔子", "rabbit"), new Word("企鹅", "penguin"), new Word("猴子", "monkey"),
            new Word("游泳", "swim"), new Word("睡觉", "sleep"), new Word("钓鱼", "fishing"),
            new Word("挖掘", "dig"), new Word("爬树", "climb"), new Word("跳舞", "dance"),
            new Word("僵尸", "zombie"), new Word("苦力怕", "creeper"), new Word("末影人", "enderman"),
            new Word("铁傀儡", "iron golem"), new Word("龙", "dragon"), new Word("蜜蜂", "bee"),
            new Word("降落伞", "parachute"), new Word("宇航员", "astronaut"),
            new Word("机器人", "robot"), new Word("吸血鬼", "vampire"),
            new Word("打篮球", "basketball"), new Word("弹吉他", "guitar"),
            new Word("开飞机", "pilot"), new Word("照相", "photo"),
            new Word("理发", "haircut"), new Word("刷牙", "brush teeth"),
            new Word("地震", "earthquake"), new Word("彩虹", "rainbow"),
            new Word("火箭", "rocket"), new Word("风筝", "kite"),
    };

    private static final int ROUND_TICKS = 20 * 60;

    private int totalRounds = 8;

    private final List<UUID> performers = new ArrayList<>();
    private int performerCursor;
    private int round;
    private int roundLeft;
    private Word current;
    private UUID performer;
    private boolean roundClosed;
    /** 上一轮结束所在的 tick；同 tick 迟到的猜题输入不能作用于新轮 */
    private int roundEndedTick = -1;

    @Override
    public void onStart(GameSession session) {
        round = 0;
        performerCursor = 0;
        int configured = Math.max(1, session.intOption("rounds", 8));
        performers.clear();
        performers.addAll(activePerformers(session.allMembers()));
        // 每人表演机会相同：轮数向上取整到人数的整数倍
        int players = Math.max(2, performers.size());
        totalRounds = Math.max(configured, players);
        if (totalRounds % players != 0) {
            totalRounds += players - totalRounds % players;
        }
        session.broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.charades.start",
                totalRounds));
        nextRound(session);
    }

    /** 只允许 ACTIVE 成员进入表演名单；退出者不得在开局时被重新加入。 */
    static List<UUID> activePerformers(java.util.Collection<GameMember> members) {
        List<UUID> result = new ArrayList<>();
        for (GameMember member : members) {
            if (member.state == MemberState.ACTIVE) {
                result.add(member.id);
            }
        }
        return result;
    }

    private void nextRound(GameSession session) {
        performers.removeIf(id -> {
            GameMember member = session.member(id);
            return member == null || member.state != MemberState.ACTIVE || session.player(id) == null;
        });
        if (phaseNotRunning(session) || round >= totalRounds
                || performers.size() < 2 || session.activeCount() < 2) {
            session.finishTop(null);
            return;
        }
        round++;
        roundLeft = ROUND_TICKS;
        roundClosed = false;
        performer = performers.get(performerCursor % performers.size());
        performerCursor = (performerCursor + 1) % performers.size();
        current = WORDS[session.level.getRandom().nextInt(WORDS.length)];
        ServerPlayer performerPlayer = session.player(performer);
        session.broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.charades.round",
                round, totalRounds,
                performerPlayer == null ? "?" : performerPlayer.getName().getString()));
        sendWord(session, performerPlayer);
    }

    private void sendWord(GameSession session, ServerPlayer performerPlayer) {
        if (performerPlayer == null || current == null) {
            return;
        }
        performerPlayer.sendSystemMessage(FakeGameUi.line(
                ServerI18n.tr("carpetprimaryuan.fakegames.charades.you_perform",
                        current.zh, current.en),
                Component.literal(" "),
                FakeGameUi.button(tr("charades.review"), "/fakegame word " + session.id,
                        tr("charades.review_hover"), ChatFormatting.AQUA)));
    }

    private static String tr(String key) {
        return ServerI18n.tr("carpetprimaryuan.fakegames." + key).getString();
    }

    /** 表演者用 [回看] 重新查看本轮题目；旧轮次按钮不会命中新题。 */
    public boolean showWord(GameSession session, ServerPlayer player, String sessionId) {
        if (phaseNotRunning(session) || !session.id.equals(sessionId)
                || !player.getUUID().equals(performer)) {
            return false;
        }
        sendWord(session, player);
        return true;
    }

    private static boolean phaseNotRunning(GameSession session) {
        return session.phase != SessionPhase.RUNNING;
    }

    @Override
    public void onTick(GameSession session) {
        roundLeft--;
        if (roundLeft <= 0) {
            session.broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.charades.reveal",
                    current == null ? "?" : current.zh));
            nextRound(session);
            return;
        }
        if (roundLeft % 20 == 0) {
            session.actionbarActive(ServerI18n.tr(
                    "carpetprimaryuan.fakegames.charades.hud", round, totalRounds,
                    roundLeft / 20, session.nameOf(performer)));
        }
    }

    @Override
    public boolean onGuess(GameSession session, ServerPlayer guesser, String message) {
        if (current == null || session.phase != SessionPhase.RUNNING) {
            return false;
        }
        // 只有存活成员的猜测参与判定；局外/已淘汰玩家仅收到提示
        GameMember member = session.member(guesser.getUUID());
        if (member == null || member.state != MemberState.ACTIVE) {
            guesser.sendSystemMessage(ServerI18n.tr(
                    "carpetprimaryuan.fakegames.not_member"));
            return true;
        }
        if (guesser.getUUID().equals(performer)) {
            guesser.sendSystemMessage(ServerI18n.tr(
                    "carpetprimaryuan.fakegames.charades.performer_no_guess"));
            return true;
        }
        if (roundClosed || roundEndedTick == session.phaseTicks) {
            // 本轮已有首位正确答案，旧猜题输入不能作用到下一轮
            guesser.sendSystemMessage(ServerI18n.tr(
                    "carpetprimaryuan.fakegames.charades.round_closed"));
            return true;
        }
        if (!matches(message)) {
            // 错误猜测只反馈本人，不广播刷屏
            guesser.sendSystemMessage(ServerI18n.tr(
                    "carpetprimaryuan.fakegames.charades.wrong"));
            return true;
        }
        roundClosed = true;
        roundEndedTick = session.phaseTicks;
        member.score++;
        session.broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.charades.correct",
                guesser.getName().getString(), current.zh));
        nextRound(session);
        return true;
    }

    /** 词匹配纯判定：trim + 小写归一后与中/英文答案及登记别名比对（供单测复用） */
    static boolean wordMatches(String input, String zh, String en) {
        return wordMatches(input, zh, en, List.of());
    }

    static boolean wordMatches(String input, String zh, String en, List<String> aliases) {
        String normalized = input.trim().toLowerCase(Locale.ROOT);
        if (normalized.equals(zh) || normalized.equals(en.toLowerCase(Locale.ROOT))) {
            return true;
        }
        for (String alias : aliases) {
            if (normalized.equals(alias.trim().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private boolean matches(String message) {
        return wordMatches(message, current.zh, current.en, current.aliases);
    }

    @Override
    public void onPlayerLeave(GameSession session, UUID playerId, ServerPlayer player, boolean eliminated) {
        performers.remove(playerId);
        if (session.phase != SessionPhase.RUNNING) {
            return;
        }
        // 活跃人数不足两人时无法继续猜词，直接按积分结算
        if (session.activeCount() < 2 || performers.size() < 2) {
            session.finishTop(null);
            return;
        }
        // 表演者离开：公布答案并立即换人开新一轮
        if (playerId.equals(performer)) {
            session.broadcast(ServerI18n.tr("carpetprimaryuan.fakegames.charades.reveal",
                    current == null ? "?" : current.zh));
            nextRound(session);
        }
    }

    @Override
    public void onEnd(GameSession session) {
        performers.clear();
        current = null;
    }
}
