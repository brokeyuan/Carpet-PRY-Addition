package me.primaryuan.carpet.mixins.rule.magicBrush;

import com.mojang.math.Transformation;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Display.class)
public interface DisplayAccessor {
    @Invoker("setTransformation")
    void pry$magicBrush$setTransformation(Transformation transformation);

    @Invoker("setGlowColorOverride")
    void pry$magicBrush$setGlowColorOverride(int rgb);

    @Invoker("setBrightnessOverride")
    void pry$magicBrush$setBrightnessOverride(Brightness brightness);

    @Invoker("setViewRange")
    void pry$magicBrush$setViewRange(float range);

    @Invoker("setPosRotInterpolationDuration")
    void pry$magicBrush$setPosRotInterpolationDuration(int ticks);

    @Invoker("setTransformationInterpolationDuration")
    void pry$magicBrush$setTransformationInterpolationDuration(int ticks);

    @Invoker("setTransformationInterpolationDelay")
    void pry$magicBrush$setTransformationInterpolationDelay(int ticks);
}
