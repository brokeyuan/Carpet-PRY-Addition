package me.primaryuan.carpet.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import me.primaryuan.carpet.replay.common.ReplayPermissions;
import me.primaryuan.carpet.replay.phantom.PhantomEntityTracker;
import me.primaryuan.carpet.replay.recorder.RecordingRoster;
import me.primaryuan.carpet.replay.recorder.RecordingTask;
import me.primaryuan.carpet.replay.recorder.ReplayRecorder;
import me.primaryuan.carpet.replay.storage.ReplayStorage;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

final class ReplayArguments
{
    private ReplayArguments() {}

    static UUID parseUuid(String value)
    {
        if (value == null) return null;
        try
        {
            return UUID.fromString(value);
        }
        catch (IllegalArgumentException e)
        {
            return null;
        }
    }

    private static String argumentOrNull(CommandContext<CommandSourceStack> ctx, String name)
    {
        try
        {
            return StringArgumentType.getString(ctx, name);
        }
        catch (IllegalArgumentException e)
        {
            return null;
        }
    }

    private static boolean matchesPrefix(String value, String prefix)
    {
        return value != null && value.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    private static String namePrefix(SuggestionsBuilder builder)
    {
        String prefix = builder.getRemainingLowerCase();
        return prefix.startsWith("\"") || prefix.startsWith("'") ? prefix.substring(1) : prefix;
    }

    static List<String> recordingCandidates(List<ReplayStorage.ReplayEntry> entries, String prefix)
    {
        Map<String, Integer> aliasCounts = new HashMap<>();
        var ids = new HashSet<String>();
        for (ReplayStorage.ReplayEntry entry : entries)
        {
            String title = entry.name().toLowerCase(Locale.ROOT);
            String owner = entry.ownerName().toLowerCase(Locale.ROOT);
            ids.add(entry.recordingId().toLowerCase(Locale.ROOT));
            aliasCounts.merge(title, 1, Integer::sum);
            if (!title.equals(owner))
            {
                aliasCounts.merge(owner, 1, Integer::sum);
            }
        }
        List<String> out = new ArrayList<>();
        for (ReplayStorage.ReplayEntry entry : entries)
        {
            if (matchesPrefix(entry.recordingId(), prefix) || matchesPrefix(entry.name(), prefix)
                    || matchesPrefix(entry.ownerName(), prefix))
            {
                String title = entry.name().toLowerCase(Locale.ROOT);
                boolean unique = aliasCounts.get(title) == 1 && !ids.contains(title);
                out.add(unique ? entry.name() : entry.recordingId());
            }
        }
        return out;
    }

    static CompletableFuture<Suggestions> suggestRecordingIds(CommandContext<CommandSourceStack> ctx,
                                                              SuggestionsBuilder builder)
    {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null)
        {
            return builder.buildFuture();
        }
        List<ReplayStorage.ReplayEntry> entries = ReplayStorage.listVisible(
                ctx.getSource().getServer(), player.getStringUUID(), ReplayPermissions.isAdmin(player));
        if (entries != null)
        {
            List<String> candidates = recordingCandidates(entries, namePrefix(builder));
            for (String candidate : candidates)
            {
                builder.suggest(StringArgumentType.escapeIfRequired(candidate));
            }
        }
        return builder.buildFuture();
    }

    static CompletableFuture<Suggestions> suggestLeaveTaskIds(CommandContext<CommandSourceStack> ctx,
                                                              SuggestionsBuilder builder)
    {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player != null)
        {
            for (RecordingTask task : ReplayRecorder.leaveableTasks(player.getStringUUID()))
            {
                String id = task.id().toString();
                if (id.startsWith(builder.getRemainingLowerCase()))
                {
                    builder.suggest(id, Component.literal(task.ownerName() + " · " + task.name()));
                }
            }
        }
        return builder.buildFuture();
    }

    static CompletableFuture<Suggestions> suggestTaskIds(CommandContext<CommandSourceStack> ctx,
                                                         SuggestionsBuilder builder)
    {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null)
        {
            return builder.buildFuture();
        }
        List<RecordingRoster> visible = new ArrayList<>();
        for (RecordingTask task : ReplayRecorder.allTasks())
        {
            if (canSeeTask(player, task))
            {
                visible.add(task.roster);
            }
        }
        suggestTasks(visible, builder);
        return builder.buildFuture();
    }

    private static boolean canSeeTask(ServerPlayer player, RecordingTask task)
    {
        String uuid = player.getStringUUID();
        return task.roster.get(uuid) != null
                || ReplayPermissions.canManage(task.ownerUuid(), uuid, ReplayPermissions.isAdmin(player));
    }

    static void suggestTasks(List<RecordingRoster> tasks, SuggestionsBuilder builder)
    {
        Map<String, Integer> nameCounts = new HashMap<>();
        for (RecordingRoster task : tasks)
        {
            nameCounts.merge(task.name.toLowerCase(Locale.ROOT), 1, Integer::sum);
        }
        String prefix = namePrefix(builder);
        for (RecordingRoster task : tasks)
        {
            String id = task.taskId.toString();
            if (matchesPrefix(id, prefix) || matchesPrefix(task.name, prefix))
            {
                boolean unique = nameCounts.get(task.name.toLowerCase(Locale.ROOT)) == 1;
                builder.suggest(unique ? StringArgumentType.escapeIfRequired(task.name) : id);
            }
        }
    }

    static CompletableFuture<Suggestions> suggestTaskParticipants(CommandContext<CommandSourceStack> ctx,
                                                                  SuggestionsBuilder builder)
    {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null)
        {
            return builder.buildFuture();
        }
        String rawTask = argumentOrNull(ctx, "任务ID");
        RecordingTask task = rawTask == null
                ? ReplayRecorder.taskForOwner(player.getStringUUID())
                : resolveTask(player, rawTask);
        if (task != null)
        {
            Map<String, Integer> nameCounts = new HashMap<>();
            var entries = task.roster.entries().stream()
                    .filter(entry -> !entry.uuid.equals(player.getStringUUID()))
                    .toList();
            for (var entry : entries)
            {
                nameCounts.merge(entry.name.toLowerCase(Locale.ROOT), 1, Integer::sum);
            }
            String prefix = namePrefix(builder);
            for (var entry : entries)
            {
                if (matchesPrefix(entry.uuid, prefix) || matchesPrefix(entry.name, prefix))
                {
                    boolean unique = nameCounts.get(entry.name.toLowerCase(Locale.ROOT)) == 1;
                    builder.suggest(unique ? StringArgumentType.escapeIfRequired(entry.name) : entry.uuid);
                }
            }
        }
        return builder.buildFuture();
    }

    static String recordingId(CommandContext<CommandSourceStack> ctx)
    {
        String raw = argumentOrNull(ctx, "录像ID");
        ServerPlayer player = ctx.getSource().getPlayer();
        if (raw == null || player == null)
        {
            return raw;
        }
        ReplayStorage.ReplayEntry entry = resolveEntry(ctx.getSource().getServer(), player, raw);
        return entry == null ? raw : entry.recordingId();
    }

    static ReplayStorage.ReplayEntry resolveEntry(MinecraftServer server, ServerPlayer player, String input)
    {
        List<ReplayStorage.ReplayEntry> entries = ReplayStorage.listVisible(server, player.getStringUUID(), ReplayPermissions.isAdmin(player));
        return entries == null ? null : resolveEntry(entries, input);
    }

    static ReplayStorage.ReplayEntry resolveEntry(List<ReplayStorage.ReplayEntry> entries, String input)
    {
        if (input == null)
        {
            return null;
        }
        for (ReplayStorage.ReplayEntry entry : entries)
        {
            if (entry.recordingId().equalsIgnoreCase(input))
            {
                return entry;
            }
        }
        ReplayStorage.ReplayEntry found = null;
        for (ReplayStorage.ReplayEntry entry : entries)
        {
            if (entry.name().equalsIgnoreCase(input) || entry.ownerName().equalsIgnoreCase(input))
            {
                if (found != null)
                {
                    return null;
                }
                found = entry;
            }
        }
        return found;
    }

    static String taskIdString(CommandContext<CommandSourceStack> ctx)
    {
        String raw = argumentOrNull(ctx, "任务ID");
        ServerPlayer player = ctx.getSource().getPlayer();
        if (raw == null || player == null)
        {
            return raw;
        }
        RecordingTask task = resolveTask(player, raw);
        return task == null ? raw : task.id().toString();
    }

    private static RecordingTask resolveTask(ServerPlayer player, String input)
    {
        if (input == null)
        {
            return null;
        }
        UUID id = parseUuid(input);
        if (id != null)
        {
            RecordingTask task = ReplayRecorder.taskById(id);
            if (task != null && canSeeTask(player, task))
            {
                return task;
            }
        }
        RecordingTask found = null;
        for (RecordingTask task : ReplayRecorder.allTasks())
        {
            if (!canSeeTask(player, task))
            {
                continue;
            }
            if (task.name().equalsIgnoreCase(input))
            {
                if (found != null)
                {
                    return null;
                }
                found = task;
            }
        }
        return found;
    }

    static String taskParticipantUuid(CommandContext<CommandSourceStack> ctx)
    {
        String raw = argumentOrNull(ctx, "玩家UUID");
        ServerPlayer player = ctx.getSource().getPlayer();
        if (raw == null || player == null)
        {
            return raw;
        }
        RecordingTask task = resolveTask(player, argumentOrNull(ctx, "任务ID"));
        if (task == null)
        {
            task = ReplayRecorder.taskForOwner(player.getStringUUID());
        }
        if (task == null)
        {
            return raw;
        }
        RecordingRoster.Entry found = null;
        for (RecordingRoster.Entry entry : task.roster.entries())
        {
            if (entry.uuid.equalsIgnoreCase(raw))
            {
                return entry.uuid;
            }
            if (entry.name.equalsIgnoreCase(raw))
            {
                if (found != null)
                {
                    return raw;
                }
                found = entry;
            }
        }
        return found == null ? raw : found.uuid;
    }

    static CompletableFuture<Suggestions> suggestPlaybackIds(CommandContext<CommandSourceStack> ctx,
                                                             SuggestionsBuilder builder)
    {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null)
        {
            return builder.buildFuture();
        }
        List<String> ids = PhantomEntityTracker.listVisibleTo(player).stream()
                .map(instance -> Integer.toString(instance.playbackId)).toList();
        CommandSupport.suggestMatching(builder, ids);
        return builder.buildFuture();
    }

    static CompletableFuture<Suggestions> suggestSources(CommandContext<CommandSourceStack> ctx,
                                                         SuggestionsBuilder builder)
    {
        CommandSupport.suggestMatching(builder, List.of("all", "mine", "fav"));
        return builder.buildFuture();
    }
}
