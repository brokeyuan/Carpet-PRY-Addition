package me.primaryuan.carpet.handler.playerScale;

import com.google.gson.JsonObject;
import me.primaryuan.carpet.config.PryJsonStore;

import java.util.UUID;

/** 当前存档有效的缩放批次。规则关闭时作废，离线玩家重新加入时也能识别旧缩放。 */
public final class PlayerScaleState extends PryJsonStore {
    private UUID generation;

    public PlayerScaleState() {
        super("PlayerScale", "player-scale.json", Scope.WORLD, 1, null);
    }

    public UUID generation() {
        return generation;
    }

    public UUID ensureGeneration() {
        if (generation == null) {
            UUID next = UUID.randomUUID();
            JsonObject data = new JsonObject();
            data.addProperty("generation", next.toString());
            if (saveData(data)) {
                generation = next;
            }
        }
        return generation;
    }

    public void invalidate() {
        if (generation != null) {
            generation = null;
            save();
        }
    }

    @Override
    protected void clearData() {
        generation = null;
    }

    @Override
    protected void applyData(JsonObject data) {
        generation = data.has("generation") ? UUID.fromString(data.get("generation").getAsString()) : null;
    }

    @Override
    protected JsonObject collectData() {
        JsonObject data = new JsonObject();
        if (generation != null) {
            data.addProperty("generation", generation.toString());
        }
        return data;
    }
}
