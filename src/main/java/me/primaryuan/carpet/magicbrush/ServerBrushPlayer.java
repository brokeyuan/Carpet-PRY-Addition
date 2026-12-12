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
    public void actionBar(Component msg) {
        //#if MC >= 260102
        player.sendSystemMessage(msg, true);
        //#else
        //$$ player.displayClientMessage(msg, true);
        //#endif
    }

    @Override
    public void message(Component msg) {
        player.sendSystemMessage(msg);
    }

    @Override
    public boolean canEraseOthers() {
        return me.primaryuan.carpet.command.CommandSupport.isAdmin(player.createCommandSourceStack());
    }

    @Override
    public void preview(BrushStroke stroke, Vec3 point, boolean erasing) {
        particle(point);
        if (!erasing) return;
        if (!stroke.owner().equals(uuid()) && !canEraseOthers()) {
            actionBar(me.primaryuan.carpet.i18n.ServerI18n.tr("carpetprimaryuan.magicbrush.erase.denied"));
            return;
        }
        int segments = stroke.segmentCount();
        for (int i = 0; i <= Math.min(segments, 12); i++) {
            particle(stroke.points().get(i * segments / Math.min(segments, 12)));
        }
        var owner = ((net.minecraft.server.level.ServerLevel)player.level()).getServer()
                .getPlayerList().getPlayer(stroke.owner());
        var msg = me.primaryuan.carpet.i18n.ServerI18n.tr(
                "carpetprimaryuan.magicbrush.erase.target",
                owner == null ? stroke.owner().toString() : owner.getName().getString());
        //#if MC >= 260102
        //$$ player.sendSystemMessage(msg, true);
        //#else
        player.displayClientMessage(msg, true);
        //#endif
    }

    private void particle(Vec3 point) {
        me.primaryuan.carpet.util.PlayerParticles.sendTo(player,
                net.minecraft.core.particles.ParticleTypes.END_ROD,
                point.x, point.y, point.z, 1, 0, 0, 0, 0);
    }

    public ServerPlayer raw() {
        return player;
    }
}
