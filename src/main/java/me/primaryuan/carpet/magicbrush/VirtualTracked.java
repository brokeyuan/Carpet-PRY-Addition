package me.primaryuan.carpet.magicbrush;

import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerPlayer;

import java.util.function.Consumer;

/** TrackedEntity 虚拟扩展接口（由 TrackedEntityMixin 实现） */
public interface VirtualTracked {
    void pry$magicBrush$sendChanges();

    void pry$magicBrush$setPairingHook(Consumer<ServerPlayer> hook);

    SectionPos pry$magicBrush$lastSectionPos();

    void pry$magicBrush$setLastSectionPos(SectionPos pos);
}
