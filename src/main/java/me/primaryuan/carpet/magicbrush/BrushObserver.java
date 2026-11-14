package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/** 距离维护所需的观察者快照，不依赖在线 ServerPlayer，便于真实渲染队列测试。 */
public record BrushObserver(UUID id, String dimension, Vec3 position) {}
