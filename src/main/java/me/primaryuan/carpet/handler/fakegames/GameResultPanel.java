package me.primaryuan.carpet.handler.fakegames;

import me.primaryuan.carpet.i18n.ServerI18n;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;

final class GameResultPanel {
    private static final Logger LOGGER = LogManager.getLogger("CarpetPrimaryuan");

    private GameResultPanel() {}

    static void send(GameSession session, GameOutcome outcome, Component customSubtitle) {
        Component title = ServerI18n.tr(outcome.cancelled() ? "carpetprimaryuan.fakegames.cancelled_title"
                : "carpetprimaryuan.fakegames.finished_title");
        String scores = scoreboard(outcome);
        Component subtitle = customSubtitle != null ? customSubtitle : defaultSubtitle(outcome, scores);
        Component summary = FakeGameUi.line(Component.literal("§6§l" + title.getString() + " ").append(subtitle));
        Component extraScores = customSubtitle != null && !scores.isEmpty() ? Component.literal("§e" + scores) : null;
        Component buttons = outcome.canResume() ? buttons(outcome.sessionId()) : null;
        Component separator = FakeGameUi.separator();
        for (UUID id : outcome.names().keySet()) {
            try {
                ServerPlayer player = session.player(id);
                if (player == null) {
                    continue;
                }
                GameMember member = session.member(id);
                if (member != null && member.state == MemberState.ACTIVE) {
                    showTitle(player, title, subtitle, outcome.cancelled());
                }
                player.sendSystemMessage(separator);
                player.sendSystemMessage(summary);
                if (extraScores != null) {
                    player.sendSystemMessage(extraScores);
                }
                if (buttons != null) {
                    player.sendSystemMessage(buttons);
                }
                player.sendSystemMessage(separator);
            } catch (Throwable t) {
                LOGGER.error("[FakeGames] result panel failed for {}", id, t);
            }
        }
    }

    private static void showTitle(ServerPlayer player, Component title, Component subtitle, boolean cancelled) {
        try {
            FakeGameEffects.title(player, title, subtitle, 5, 60, 20);
            FakeGameEffects.sound(player, SoundEvents.NOTE_BLOCK_BELL, 1.0f, cancelled ? 0.6f : 1.2f);
        } catch (Throwable t) {
            LOGGER.error("[FakeGames] finish effect failed", t);
        }
    }

    private static Component defaultSubtitle(GameOutcome outcome, String scores) {
        if (!scores.isEmpty()) {
            return ServerI18n.tr("carpetprimaryuan.fakegames.final_score", scores);
        }
        if (outcome.winners().size() == 1) {
            UUID winner = outcome.winners().get(0);
            return ServerI18n.tr("carpetprimaryuan.fakegames.winner_subtitle", outcome.names().get(winner));
        }
        return ServerI18n.tr("carpetprimaryuan.fakegames.draw_subtitle");
    }

    private static String scoreboard(GameOutcome outcome) {
        if (outcome.cancelled() || outcome.scores().values().stream().allMatch(score -> score == 0)) {
            return "";
        }
        var ranked = new ArrayList<>(outcome.scores().entrySet());
        ranked.sort(Map.Entry.<UUID, Integer>comparingByValue().reversed());
        StringJoiner scores = new StringJoiner("§7, §f");
        for (var entry : ranked) {
            int score = entry.getValue();
            scores.add(outcome.names().get(entry.getKey()) + (score == 0 ? "" : "§7: " + score));
        }
        return scores.toString();
    }

    private static Component buttons(String id) {
        return FakeGameUi.line(
                FakeGameUi.button(tr("result.again"), "/fakegame again " + id, tr("result.again_hover")),
                Component.literal("  "),
                FakeGameUi.button(tr("result.change"), "/fakegame list", tr("result.change_hover"), ChatFormatting.AQUA),
                Component.literal("  "),
                FakeGameUi.button(tr("result.scores"), "/fakegame results " + id,
                        tr("result.scores_hover"), ChatFormatting.YELLOW));
    }

    private static String tr(String key) {
        return ServerI18n.tr("carpetprimaryuan.fakegames." + key).getString();
    }
}
