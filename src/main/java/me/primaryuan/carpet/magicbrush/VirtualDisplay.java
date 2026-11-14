package me.primaryuan.carpet.magicbrush;

import com.mojang.math.Transformation;
import me.primaryuan.carpet.mixins.rule.magicBrush.BlockDisplayAccessor;
import me.primaryuan.carpet.mixins.rule.magicBrush.DisplayAccessor;
import me.primaryuan.carpet.mixins.rule.magicBrush.ItemDisplayAccessor;
import me.primaryuan.carpet.magicbrush.VirtualSenders;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * 虚拟展示实体（Block/Item Display）：仅通过网络包可见，不进入服务端实体列表。
 *
 * <p>零服务端 tick 开销，不依赖区块加载，不持久化到存档。
 * 移除时发送 despawn 包，对象直接丢弃。TrackedEntity 自动管理
 * 玩家进出可见范围（基于 clientTrackingRange）。</p>
 */
public final class VirtualDisplay implements BrushDisplayHandle {

    private final ServerLevel level;
    private final Display entity;
    private boolean tracked;

    private VirtualDisplay(ServerLevel level, Display entity) {
        this.level = level;
        this.entity = entity;
        this.entity.setNoGravity(true);
        ((DisplayAccessor) this.entity).pry$magicBrush$setViewRange(2.0F);
    }

    public static VirtualDisplay block(ServerLevel level, double x, double y, double z, BlockState state) {
        Display.BlockDisplay display = createBlockEntity(level);
        display.setPos(x, y, z);
        ((BlockDisplayAccessor) display).pry$magicBrush$setBlockState(state);
        return new VirtualDisplay(level, display);
    }

    /** 物品外观：NONE 上下文保证模型在 [0,1]³ 原始空间，变换完全由 transform 控制 */
    public static VirtualDisplay item(ServerLevel level, double x, double y, double z, ItemStack stack) {
        Display.ItemDisplay display = createItemEntity(level);
        display.setPos(x, y, z);
        ((ItemDisplayAccessor) display).pry$magicBrush$setItemStack(stack);
        ((ItemDisplayAccessor) display).pry$magicBrush$setItemTransform(ItemDisplayContext.NONE);
        return new VirtualDisplay(level, display);
    }

    public VirtualDisplay transform(@Nullable Transformation transformation) {
        if (transformation != null) {
            ((DisplayAccessor) this.entity).pry$magicBrush$setTransformation(transformation);
            this.entity.setPos(this.entity.getX(), this.entity.getY(), this.entity.getZ());
        }
        return this;
    }

    public VirtualDisplay transformInterpolation(int ticks) {
        ((DisplayAccessor) this.entity).pry$magicBrush$setTransformationInterpolationDuration(ticks);
        return this;
    }

    /** 变换插值起点由 delay 数据触发，仅设置 duration 不会重置起点。 */
    public VirtualDisplay restartTransformInterpolation() {
        ((DisplayAccessor) this.entity).pry$magicBrush$setTransformationInterpolationDelay(0);
        return this;
    }

    public VirtualDisplay posInterpolation(int ticks) {
        ((DisplayAccessor) this.entity).pry$magicBrush$setPosRotInterpolationDuration(ticks);
        return this;
    }

    public VirtualDisplay bright() {
        ((DisplayAccessor) this.entity).pry$magicBrush$setBrightnessOverride(Brightness.FULL_BRIGHT);
        return this;
    }

    /** 更新方块外观（元数据脏标记由 sendChanges 自动广播） */
    public void blockState(BlockState state) {
        ((BlockDisplayAccessor) this.entity).pry$magicBrush$setBlockState(state);
    }

    /** 更新物品外观（物品 ID 变化时由调用方重建实体） */
    public void itemStack(ItemStack stack) {
        ((ItemDisplayAccessor) this.entity).pry$magicBrush$setItemStack(stack);
    }

    public void setPos(double x, double y, double z) {
        this.entity.setPos(x, y, z);
    }

    public void setPos(Vec3 pos) {
        this.entity.setPos(pos.x, pos.y, pos.z);
    }

    /** 开始追踪：向附近玩家发送生成包，此后 ChunkMap tick 自动同步位置与元数据 */
    public void sync() {
        if (this.tracked) {
            return;
        }
        this.tracked = true;
        ((VirtualSenders) this.level.getChunkSource().chunkMap)
                .pry$magicBrush$trackVirtual(this.entity, player -> {});
    }

    /** 停止追踪：向可见玩家发送 despawn 包；重复清理为无操作 */
    public void remove() {
        if (!this.tracked) {
            return;
        }
        this.tracked = false;
        ((VirtualSenders) this.level.getChunkSource().chunkMap)
                .pry$magicBrush$untrackVirtual(this.entity);
    }

    private static Display.BlockDisplay createBlockEntity(ServerLevel level) {
        //#if MC >= 260200
        //$$ return new Display.BlockDisplay(net.minecraft.world.entity.EntityTypes.BLOCK_DISPLAY, level);
        //#else
        return new Display.BlockDisplay(net.minecraft.world.entity.EntityType.BLOCK_DISPLAY, level);
        //#endif
    }

    private static Display.ItemDisplay createItemEntity(ServerLevel level) {
        //#if MC >= 260200
        //$$ return new Display.ItemDisplay(net.minecraft.world.entity.EntityTypes.ITEM_DISPLAY, level);
        //#else
        return new Display.ItemDisplay(net.minecraft.world.entity.EntityType.ITEM_DISPLAY, level);
        //#endif
    }
}
