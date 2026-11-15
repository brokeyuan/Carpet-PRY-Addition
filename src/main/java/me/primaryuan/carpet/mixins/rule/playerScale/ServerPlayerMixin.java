package me.primaryuan.carpet.mixins.rule.playerScale;

import me.primaryuan.carpet.command.ScaleCommand;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMixin {
    // Carpet 假人可在登录回调之后再次加载存档，因此以属性实际读完为准。
    @Inject(method = "readAdditionalSaveData", at = @At("RETURN"))
    private void pry$clearExpiredScale(CallbackInfo ci) {
        ScaleCommand.onPlayerDataLoaded((ServerPlayer) (Object) this);
    }
}
