package me.primaryuan.carpet.magicbrush;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.function.Consumer;

/** ChunkMap 虚拟实体追踪接口（由 ChunkMapMixin 实现） */
public interface VirtualSenders {
    void pry$magicBrush$trackVirtual(Entity entity, Consumer<ServerPlayer> pairingHook);

    void pry$magicBrush$untrackVirtual(Entity entity);
}
