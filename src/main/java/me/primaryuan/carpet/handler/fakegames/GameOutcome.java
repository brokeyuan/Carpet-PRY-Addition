package me.primaryuan.carpet.handler.fakegames;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 在玩法清理前冻结成绩、成员姓名和场次配置，供排行榜和续局面板共用。 */
record GameOutcome(String sessionId, String resultKey, GameType.Metric metric, int ticks,
                   Map<String, String> options, Map<UUID, String> names, Map<UUID, Integer> scores,
                   Set<UUID> abandoned, List<UUID> winners, End end) {
    enum End { COMPLETED, CANCELLED, SHUTDOWN }

    static GameOutcome capture(GameSession session, List<UUID> winners, End end) {
        Map<UUID, String> names = new LinkedHashMap<>();
        Map<UUID, Integer> scores = new LinkedHashMap<>();
        Set<UUID> participants = session.participants();
        for (GameMember member : session.allMembers()) {
            String name = member.name;
            names.put(member.id, name == null || name.isBlank() ? member.id.toString().substring(0, 8) : name);
            if (participants.contains(member.id)) {
                scores.put(member.id, member.score);
            }
        }
        return new GameOutcome(session.id, session.resultKey(), session.metric(), session.phaseTicks,
                Map.copyOf(session.options), Collections.unmodifiableMap(names), Collections.unmodifiableMap(scores),
                session.abandoned(), List.copyOf(winners), end);
    }

    boolean cancelled() {
        return end != End.COMPLETED;
    }

    boolean canResume() {
        return end != End.SHUTDOWN;
    }

    boolean draw() {
        return !cancelled() && winners.isEmpty();
    }
}
