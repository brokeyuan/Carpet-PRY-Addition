package me.primaryuan.carpet.command;

import com.mojang.brigadier.context.CommandContext;
import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import me.primaryuan.carpet.handler.countdown.CountdownManager;
import me.primaryuan.carpet.handler.countdown.CountdownManager.Adjustment;
import me.primaryuan.carpet.handler.countdown.CountdownTargets;
import me.primaryuan.carpet.handler.countdown.CountdownTime;
import me.primaryuan.carpet.i18n.ServerI18n;
import net.minecraft.commands.CommandSourceStack;

enum TimerControls {
    TIMER("carpetprimaryuan.command.timer."),
    COUNTDOWN("carpetprimaryuan.command.countdown.");

    private final String prefix;

    TimerControls(String prefix) {
        this.prefix = prefix;
    }

    boolean disabled(CommandSourceStack source) {
        if (CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.countdown)) {
            return false;
        }
        source.sendFailure(ServerI18n.tr(prefix + "disabled"));
        return true;
    }

    int adjust(CommandContext<CommandSourceStack> ctx, Adjustment adjustment) {
        CommandSourceStack source = ctx.getSource();
        if (disabled(source)) {
            return 0;
        }
        Long seconds = TimerArguments.timeSeconds(ctx);
        if (seconds == null) {
            return 0;
        }
        CountdownManager manager = CountdownManager.get();
        var result = manager.adjustTime(source.getServer(), adjustment, seconds);
        switch (result) {
            case NO_ACTIVE -> source.sendFailure(ServerI18n.tr(prefix + "no_active"));
            case COUNTING_UP -> source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.timer.up_no_time"));
            case LIMIT_EXCEEDED -> source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.time_cap"));
            case CHANGED -> {
                String time = CountdownTime.formatClock(seconds);
                int remaining = manager.remainingCeilSeconds();
                source.sendSuccess(() -> switch (adjustment) {
                    case SET -> ServerI18n.tr(prefix + "time_set", time);
                    case ADD -> ServerI18n.tr(prefix + "time_added", time, CountdownTime.formatClock(remaining));
                    case REMOVE -> ServerI18n.tr(prefix + "time_removed", time, CountdownTime.formatClock(remaining));
                }, false);
                return 1;
            }
        }
        return 0;
    }

    int players(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (disabled(source)) {
            return 0;
        }
        CountdownTargets.Resolved resolved = TimerArguments.players(ctx);
        if (!resolved.dynamicAll() && resolved.realCount() == 0) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.countdown.no_match"));
            return 0;
        }
        if (CountdownManager.get().setTargets(source.getServer(), resolved.dynamicAll(), resolved.targets()) != 0) {
            source.sendFailure(ServerI18n.tr(prefix + "no_active"));
            return 0;
        }
        String targets = resolved.dynamicAll()
                ? ServerI18n.tr("carpetprimaryuan.command.countdown.targets_all").getString()
                : ServerI18n.tr("carpetprimaryuan.command.countdown.targets_players", resolved.realCount()).getString();
        source.sendSuccess(() -> ServerI18n.tr(prefix + "players_set", targets), false);
        return 1;
    }

    int sound(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (disabled(source)) {
            return 0;
        }
        Boolean on = TimerArguments.onOff(ctx);
        if (on == null) {
            return 0;
        }
        if (CountdownManager.get().setSound(on) != 0) {
            source.sendFailure(ServerI18n.tr(prefix + "no_active"));
            return 0;
        }
        source.sendSuccess(() -> ServerI18n.tr(prefix + (on ? "sound_on" : "sound_off")), false);
        return 1;
    }

    int pause(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (disabled(source)) {
            return 0;
        }
        var manager = CountdownManager.get();
        return report(source, manager.pause(source.getServer()), "paused", "already_paused");
    }

    int resume(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (disabled(source)) {
            return 0;
        }
        var manager = CountdownManager.get();
        return report(source, manager.resume(source.getServer()), "resumed", "running_now");
    }

    private int report(CommandSourceStack source, CountdownManager.Transition result, String changed, String already) {
        return switch (result) {
            case CHANGED -> {
                source.sendSuccess(() -> this == TIMER ? ServerI18n.tr(prefix + changed)
                        : ServerI18n.tr(prefix + changed, CountdownTime.formatClock(CountdownManager.get().remainingCeilSeconds())), false);
                yield 1;
            }
            case ALREADY_IN_STATE, NO_ACTIVE -> {
                source.sendFailure(ServerI18n.tr(prefix + (result == CountdownManager.Transition.NO_ACTIVE ? "no_active" : already)));
                yield 0;
            }
        };
    }
}
