package me.primaryuan.carpet.mixins.rule.magicBrush;

import me.primaryuan.carpet.magicbrush.VirtualTracked;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

import java.util.function.Consumer;

/**
 * Bridges the vanilla entity tracker for Magic Brush display entities.
 *
 * @see ChunkMapMixin for the upstream implementation and attribution
 */
@Mixin(ChunkMap.TrackedEntity.class)
public abstract class TrackedEntityMixin implements VirtualTracked {
    @Shadow @Final ServerEntity serverEntity;

    @Shadow SectionPos lastSectionPos;

    @Unique
    private Consumer<ServerPlayer> pry$magicBrush$pairingHook = player -> {};

    @Override
    public void pry$magicBrush$sendChanges() {
        this.serverEntity.sendChanges();
    }

    @Override
    public void pry$magicBrush$setPairingHook(Consumer<ServerPlayer> hook) {
        this.pry$magicBrush$pairingHook = hook;
    }

    @Override
    public SectionPos pry$magicBrush$lastSectionPos() {
        return this.lastSectionPos;
    }

    @Override
    public void pry$magicBrush$setLastSectionPos(SectionPos pos) {
        this.lastSectionPos = pos;
    }
}
