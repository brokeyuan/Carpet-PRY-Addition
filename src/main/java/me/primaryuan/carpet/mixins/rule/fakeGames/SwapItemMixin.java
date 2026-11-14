package me.primaryuan.carpet.mixins.rule.fakeGames;

import me.primaryuan.carpet.handler.fakegames.FakeGameManager;
import me.primaryuan.carpet.magicbrush.MagicBrushManager;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在服务端主线程分发换手动作：射击玩法优先，其余交给绘画会话。
 * 两者都未消费时执行原版换手。
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class SwapItemMixin {

    @Shadow
    public ServerPlayer player;

    @Inject(method = "handlePlayerAction",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/network/protocol/PacketUtils;"
                            + "ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;"
                            + "Lnet/minecraft/network/PacketListener;"
                            + "Lnet/minecraft/server/level/ServerLevel;)V",
                    shift = At.Shift.AFTER),
            cancellable = true)
    private void pry$handleModeSwap(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        if (packet.getAction() != ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND) {
            return;
        }
        if (FakeGameManager.get().handleSwap(player) || MagicBrushManager.onSwapKey(player)) {
            ci.cancel();
        }
    }
}
