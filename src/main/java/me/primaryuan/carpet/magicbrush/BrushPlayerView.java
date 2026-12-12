package me.primaryuan.carpet.magicbrush;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * 会话所见的玩家窄接口：纯 JVM 测试用假实现驱动状态机，
 * 服务端由 ServerBrushPlayer 适配 ServerPlayer。
 */
public interface BrushPlayerView {
    UUID uuid();

    String name();

    boolean isAlive();

    boolean isSpectator();

    /** 是否骑乘（绘画中上载具须结束会话） */
    boolean isPassenger();

    /** 当前维度 ID，如 minecraft:overworld */
    String dimension();

    Vec3 eye();

    Vec3 view();

    /** 主手物品（副手为空时的笔触与笔尖外观来源） */
    ItemStack mainHandItem();

    /** 副手物品（非空时优先作为笔触与笔尖外观来源） */
    ItemStack offhandItem();

    /**
     * 贴面探测：from 沿直线到 to，返回第一个有碰撞方块表面朝玩家一侧的
     * 命中点与面法线；范围内无碰撞（空中）返回 null。
     * 只认实际碰撞形状：玻璃可挡笔，流体与无碰撞植物不充当墙面。
     */
    Surface probe(Vec3 from, Vec3 to);

    /** 贴面探测结果：命中点在方块表面，法线朝向玩家一侧 */
    record Surface(Vec3 point, Vec3 normal) {
    }

    default boolean canEraseOthers() { return false; }

    default void preview(BrushStroke stroke, Vec3 point, boolean erasing) {}

    void actionBar(Component msg);

    void message(Component msg);
}
