package me.primaryuan.carpet.config;

import carpet.api.settings.CarpetRule;
import carpet.api.settings.InvalidRuleValueException;
import carpet.api.settings.SettingsManager;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** Imports the former two-rule command configuration once per save. */
public final class CommandRuleMigration extends PryJsonStore {
    private record LegacyPermission(String rule, String key, String defaultLevel) {}

    private static final List<String> LEGACY_LEVELS = List.of("true", "false", "ops", "0", "1", "2", "3", "4");
    private static final List<LegacyPermission> PERMISSIONS = List.of(
            new LegacyPermission("fakePlayerTpp", "commandTpp", "true"),
            new LegacyPermission("playerReplay", "commandReplay", "true"),
            new LegacyPermission("fakePlayerScript", "commandPlayerScript", "ops"),
            new LegacyPermission("playerHat", "commandHat", "true"),
            new LegacyPermission("universalHead", "commandPlayerHead", "4"),
            new LegacyPermission("ridingPlayers", "commandRiding", "true"),
            new LegacyPermission("pickupPlayers", "commandPicking", "true"),
            new LegacyPermission("fakePlayerDropAll", "commandDropAll", "true"),
            new LegacyPermission("fakePlayerSendto", "commandSendto", "true"),
            new LegacyPermission("fakePlayerBrain", "commandBrain", "true"),
            new LegacyPermission("fakePlayerClones", "commandFakeClone", "ops"),
            new LegacyPermission("playerScale", "commandScale", "true"),
            new LegacyPermission("peacefulPlayers", "commandPvp", "true"),
            new LegacyPermission("patPatPlayers", "commandPatNod", "true"),
            new LegacyPermission("chatPunishment", "commandChatPunishment", "4"),
            new LegacyPermission("textAnimation", "commandTextAnimation", "true"),
            new LegacyPermission("countdown", "commandTimer", "ops"),
            new LegacyPermission("serverTransfer", "commandTpto", "true"),
            new LegacyPermission("fakeGames", "commandFakeGame", "true"),
            new LegacyPermission("magicBrush", "commandMagicBrush", "true"));

    private boolean completed;

    private CommandRuleMigration() {
        super("PryCommandRules", "command-rule-migration.json", Scope.WORLD, 1, null);
    }

    public static void run(MinecraftServer server, SettingsManager settings) {
        if (settings.locked()) {
            return;
        }
        var migration = new CommandRuleMigration();
        migration.attach(server);
        if (migration.completed || migration.isReadOnly()) {
            return;
        }
        migration.importPermissions(server, settings);
    }

    private void importPermissions(MinecraftServer server, SettingsManager settings) {
        Path legacy = FabricLoader.getInstance().getConfigDir().resolve(FOLDER).resolve("server-rules.json");
        Path worldConfig = server.getWorldPath(LevelResource.ROOT).resolve(settings.identifier() + ".conf");
        JsonObject previous = Files.notExists(legacy) ? new JsonObject() : readFileOrNull(legacy);
        JsonObject levels = previous != null && previous.get("data") instanceof JsonObject data
                && "1".equals(primitiveString(previous.get("version"))) ? data : new JsonObject();
        try {
            List<String> before = Files.notExists(worldConfig) ? List.of() : Files.readAllLines(worldConfig);
            List<String> after = new ArrayList<>(before.size());
            for (String line : before) {
                String[] parts = line.split("\\s+", 2);
                LegacyPermission old = PERMISSIONS.stream()
                        .filter(permission -> permission.rule().equals(parts[0]) || permission.key().equals(parts[0]))
                        .findFirst().orElse(null);
                if (old == null || parts.length < 2) {
                    after.add(line);
                } else if (old.rule().equals(parts[0])) {
                    after.add(old.rule() + " " + mergeValue(parts[1], levels.get(old.key()), old.defaultLevel()));
                }
            }
            if (!before.equals(after)) {
                // Leave the old global file available for other saves that have yet to be upgraded.
                writeWorldConfig(worldConfig, after);
                for (String line : after) {
                    String[] parts = line.split("\\s+", 2);
                    if (parts.length == 2 && PERMISSIONS.stream().anyMatch(old -> old.rule().equals(parts[0]))) {
                        CarpetRule<?> rule = settings.getCarpetRule(parts[0]);
                        try {
                            rule.set(server.createCommandSourceStack(), parts[1]);
                        } catch (InvalidRuleValueException e) {
                            LOGGER.warn("[PryCommandRules] Carpet rejected migrated value for '{}'", parts[0]);
                        }
                    }
                }
            }
            completed = true;
            save();
        } catch (IOException e) {
            LOGGER.error("[PryCommandRules] Failed to migrate {}", worldConfig, e);
            throw new IllegalStateException("Cannot safely migrate the world's command permissions", e);
        }
    }

    static String mergeValue(String feature, JsonElement savedLevel, String defaultLevel) {
        if (!List.of("true", "self", "everyone", "sneak").contains(feature)) {
            return feature;
        }
        String level = primitiveString(savedLevel);
        if (level == null || !LEGACY_LEVELS.contains(level)) {
            level = defaultLevel;
        }
        return "true".equals(level) ? feature : level;
    }

    private static String primitiveString(JsonElement value) {
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    private static void writeWorldConfig(Path file, List<String> lines) throws IOException {
        Path temporary = Files.createTempFile(file.getParent(), "pry-command-rules-", ".tmp");
        try {
            Files.write(temporary, lines);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    @Override
    protected void applyData(JsonObject data) {
        completed = "true".equals(primitiveString(data.get("completed")));
    }

    @Override
    protected JsonObject collectData() {
        JsonObject data = new JsonObject();
        data.addProperty("completed", completed);
        return data;
    }

    @Override
    protected void clearData() {
        completed = false;
    }
}
