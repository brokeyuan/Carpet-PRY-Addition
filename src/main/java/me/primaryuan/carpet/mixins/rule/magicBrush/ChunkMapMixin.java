package me.primaryuan.carpet.mixins.rule.magicBrush;

import me.primaryuan.carpet.magicbrush.VirtualSenders;
import me.primaryuan.carpet.magicbrush.VirtualTracked;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Tracks Magic Brush display entities using an implementation adapted with permission
 * from Liuyue_awa's Carpet-Igny-Addition. Thanks to Liuyue_awa for sharing this work.
 *
 * @see <a href="https://github.com/liuyuexiaoyu1/Carpet-Igny-Addition">Carpet-Igny-Addition</a>
 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapMixin implements VirtualSenders {
    @Shadow @Final ServerLevel level;

    @Unique
    private final Map<Entity, ChunkMap.TrackedEntity> pry$magicBrush$virtualTracked = new IdentityHashMap<>();

    @Unique
    private int pry$magicBrush$knownPlayerCount = -1;

    @Override
    public void pry$magicBrush$trackVirtual(Entity entity, Consumer<ServerPlayer> pairingHook) {
        if (this.pry$magicBrush$virtualTracked.containsKey(entity)) {
            return;
        }
        EntityType<?> type = entity.getType();
        int range = type.clientTrackingRange() * 16;
        if (range == 0) {
            return;
        }
        //#if MC >= 260300
        //$$ var interval = net.minecraft.world.entity.UpdateInterval.periodic(type.updateInterval());
        //$$ ChunkMap.TrackedEntity tracked = ((ChunkMap) (Object) this).new TrackedEntity(
        //$$         entity, range, interval, type.trackDeltas());
        //#else
        ChunkMap.TrackedEntity tracked = ((ChunkMap) (Object) this).new TrackedEntity(
                entity, range, type.updateInterval(), type.trackDeltas());
        //#endif
        ((VirtualTracked) tracked).pry$magicBrush$setPairingHook(pairingHook);
        this.pry$magicBrush$virtualTracked.put(entity, tracked);
        tracked.updatePlayers(this.level.players());
    }

    @Override
    public void pry$magicBrush$untrackVirtual(Entity entity) {
        ChunkMap.TrackedEntity tracked = this.pry$magicBrush$virtualTracked.remove(entity);
        if (tracked != null) {
            tracked.broadcastRemoved();
        }
    }

    @Inject(method = "move(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("RETURN"))
    private void pry$magicBrush$onPlayerMoved(ServerPlayer player, CallbackInfo ci) {
        for (ChunkMap.TrackedEntity tracked : this.pry$magicBrush$virtualTracked.values()) {
            tracked.updatePlayer(player);
        }
    }

    /**
     * 玩家实体离开本维度（下线、跨维度、死亡重生替换）时，原版只清理 entityMap，
     * 不会碰独立虚拟表。这里对每个虚拟追踪器移除旧玩家，覆盖非绘画观察者。
     * 11 个目标版本均实证存在 ChunkMap.removeEntity(Entity)V。
     */
    @Inject(method = "removeEntity(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"))
    private void pry$magicBrush$removePlayerFromVirtual(Entity entity, CallbackInfo ci) {
        if (!(entity instanceof ServerPlayer player)) {
            return;
        }
        for (ChunkMap.TrackedEntity tracked : this.pry$magicBrush$virtualTracked.values()) {
            tracked.removePlayer(player);
        }
    }

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;)V", at = @At("RETURN"))
    private void pry$magicBrush$tickVirtualDisplays(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        if (this.pry$magicBrush$virtualTracked.isEmpty()) {
            return;
        }
        List<ServerPlayer> players = this.level.players();
        boolean rosterChanged = players.size() != this.pry$magicBrush$knownPlayerCount;
        this.pry$magicBrush$knownPlayerCount = players.size();

        for (Map.Entry<Entity, ChunkMap.TrackedEntity> entry : this.pry$magicBrush$virtualTracked.entrySet()) {
            Entity entity = entry.getKey();
            ChunkMap.TrackedEntity tracked = entry.getValue();
            VirtualTracked virtual = (VirtualTracked) tracked;

            SectionPos now = SectionPos.of(entity);
            if (rosterChanged || !now.equals(virtual.pry$magicBrush$lastSectionPos())) {
                virtual.pry$magicBrush$setLastSectionPos(now);
                tracked.updatePlayers(players);
            }
            virtual.pry$magicBrush$sendChanges();
        }
    }
}
