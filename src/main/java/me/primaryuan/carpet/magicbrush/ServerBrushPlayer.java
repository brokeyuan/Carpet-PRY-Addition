package me.primaryuan.carpet.magicbrush;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.Direction;

import java.util.UUID;

/** ServerPlayer 适配：会话逻辑只经 BrushPlayerView 访问玩家 */
public record ServerBrushPlayer(ServerPlayer player) implements BrushPlayerView {

    @Override
    public UUID uuid() {
        return player.getUUID();
    }

    @Override
    public String name() {
        return player.getName().getString();
    }

    @Override
    public boolean isAlive() {
        return player.isAlive();
    }

    @Override
    public boolean isSpectator() {
        return player.isSpectator();
    }

    @Override
    public boolean isPassenger() {
        return player.isPassenger();
    }

    @Override
    public String dimension() {
        //#if MC < 12111
        //$$ return player.level().dimension().location().toString();
        //#else
        return player.level().dimension().identifier().toString();
        //#endif
    }

    @Override
    public Vec3 eye() {
        return player.getEyePosition();
    }

    @Override
    public Vec3 view() {
        return player.getViewVector(1.0f);
    }

    @Override
    public ItemStack mainHandItem() {
        return player.getMainHandItem();
    }

    @Override
    public ItemStack offhandItem() {
        return player.getOffhandItem();
    }

    @Override
    public Surface probe(Vec3 from, Vec3 to) {
        BlockHitResult hit = player.level().clip(new ClipContext(from, to,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (hit.getType() != HitResult.Type.BLOCK) {
            return null;
        }
        Direction face = hit.getDirection();
        Vec3 normal = new Vec3(face.getStepX(), face.getStepY(), face.getStepZ());
        return new Surface(hit.getLocation(), normal);
    }

    @Override
    public void message(Component msg) {
        player.sendSystemMessage(msg);
    }

    public ServerPlayer raw() {
        return player;
    }
}
