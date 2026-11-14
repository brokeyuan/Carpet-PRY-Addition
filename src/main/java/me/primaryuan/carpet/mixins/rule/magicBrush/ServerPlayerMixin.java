package me.primaryuan.carpet.mixins.rule.magicBrush;

import me.primaryuan.carpet.magicbrush.MagicBrushManager;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 传送断笔：任何服务端位置同步（短距离 /tp、命令传送）在内部重载 HEAD
 * 结束当前笔（提交已有部分），不依赖距离阈值。
 * 跨维度与重生走会话 tick 的维度/存活检测。
 *
 * <p>1.21/1.21.1：teleportTo(ServerLevel,DDD,Set,FF) 返回 boolean；
 * 1.21.3+：teleportTo(ServerLevel,DDD,Set,FF,Z) 返回 boolean（javap 实证）。
 * 根 src（1.21.11）使用 boolean 额外参数版本。</p>
 */
@Mixin(ServerPlayer.class)
public class ServerPlayerMixin {

    //#if MC < 12103
    //$$ @Inject(
    //$$         method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FF)Z",
    //$$         at = @At("HEAD")
    //$$ )
    //$$ private void pry$magicBrushTeleport(CallbackInfoReturnable<Boolean> cir) {
    //$$     MagicBrushManager.onTeleport((ServerPlayer) (Object) this);
    //$$ }
    //#else
    @Inject(
            method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FFZ)Z",
            at = @At("HEAD")
    )
    private void pry$magicBrushTeleport(CallbackInfoReturnable<Boolean> cir) {
        MagicBrushManager.onTeleport((ServerPlayer) (Object) this);
    }
    //#endif
}
