package me.primaryuan.carpet.mixins.rule.magicBrush;

import me.primaryuan.carpet.magicbrush.MagicBrushManager;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 神笔马良在抬笔调参状态下接管
 * 快捷栏槽位包（潜行+滚轮/数字键调参）。换手动作由 SwapItemMixin 统一分发。
 *
 * <p>在 ensureRunningOnSameThread 调用之后注入：原版先完成主线程调度（网络线程
 * 排队到主线程），本注入在主线程执行，会话状态无跨线程访问。其他动作与非会话
 * 玩家完全走原版。</p>
 */
@Mixin(ServerGamePacketListenerImpl.class)
public class ServerGamePacketListenerMixin {

    @Shadow
    public ServerPlayer player;

    @Inject(
            method = "handleSetCarriedItem",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V",
                    shift = At.Shift.AFTER
            ),
            cancellable = true
    )
    private void pry$magicBrushAdjustSlot(ServerboundSetCarriedItemPacket packet, CallbackInfo ci) {
        if (MagicBrushManager.onSlotChange(this.player, packet.getSlot())) {
            ci.cancel();
        }
    }
}
