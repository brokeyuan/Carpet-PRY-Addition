package me.primaryuan.carpet.mixins.rule.playerHat;

/** 1.21 和 1.21.1 直接在 ArmorSlot 判断槽位，尚无 LivingEntity.isEquippableInSlot。 */
//#if MC < 12103
//$$ import me.primaryuan.carpet.handler.playerHat.PlayerHatHandler;
//$$ import net.minecraft.world.entity.EquipmentSlot;
//$$ import net.minecraft.world.entity.LivingEntity;
//$$ import net.minecraft.world.item.ItemStack;
//$$ import org.spongepowered.asm.mixin.Final;
//$$ import org.spongepowered.asm.mixin.Mixin;
//$$ import org.spongepowered.asm.mixin.Shadow;
//$$ import org.spongepowered.asm.mixin.injection.At;
//$$ import org.spongepowered.asm.mixin.injection.Inject;
//$$ import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

//$$ @Mixin(targets = "net.minecraft.world.inventory.ArmorSlot")
//$$ public abstract class LegacyArmorSlotMixin {
//$$     @Shadow @Final private LivingEntity owner;
//$$     @Shadow @Final private EquipmentSlot slot;

//$$     @Inject(method = "mayPlace", at = @At("HEAD"), cancellable = true, require = 1)
//$$     private void playerHat$allowHeadSlot(ItemStack stack, CallbackInfoReturnable<Boolean> cir) {
//$$         if (slot == EquipmentSlot.HEAD && PlayerHatHandler.canEquipHat(owner)) {
//$$             cir.setReturnValue(true);
//$$         }
//$$     }
//$$ }
//#endif
