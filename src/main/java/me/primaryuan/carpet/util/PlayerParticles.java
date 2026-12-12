package me.primaryuan.carpet.util;

import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.level.ServerPlayer;

public final class PlayerParticles {
    private PlayerParticles() {}

    /** 只发给指定玩家的粒子；供各玩法复用同一跨版本调用。 */
    public static void sendTo(ServerPlayer player, ParticleOptions particle,
                              double x, double y, double z, int count,
                              double dx, double dy, double dz, double speed) {
        //#if MC >= 12104
        ((net.minecraft.server.level.ServerLevel) player.level()).sendParticles(player, particle, true, true, x, y, z, count, dx, dy, dz, speed);
        //#else
        //$$ ((net.minecraft.server.level.ServerLevel) player.level()).sendParticles(player, particle, true, x, y, z, count, dx, dy, dz, speed);
        //#endif
    }
}
