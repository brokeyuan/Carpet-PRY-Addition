package me.primaryuan.carpet.magicbrush;

import me.primaryuan.carpet.i18n.ServerI18n;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
//#if MC >= 12103
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
//#else
//$$ import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
//#endif
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 神笔马良管理器：会话注册、tick 与生命周期。
 *
 * <p>tick 由 CarpetPrimaryuanServer.onTick 驱动（不是 END_SERVER_TICK，不保证位于
 * 所有移动处理之后），会话状态只在主线程读写。输入仅接管会话玩家的换手键
 * 与抬笔调参状态的快捷栏槽位包（ensureRunningOnSameThread 之后注入，主线程
 * 处理）；传送经 ServerPlayerMixin 断笔；死亡、跨维度、旁观、骑乘由会话 tick
 * 检测结束会话。</p>
 *
 * <p>快捷调节：抬笔且潜行时，F 循环选择调节项（远近→粗细→平滑度），滚轮与
 * 数字键的快捷栏槽位包被接管为参数增减（按实际槽位变化处理方向及 1↔9 绕回），
 * 每包一步并恢复原槽位；松开潜行、落笔或会话结束即退出并还原槽位。</p>
 */
public class MagicBrushManager {

    public static final Logger LOGGER = LogManager.getLogger("MagicBrush");

    private static final Map<UUID, BrushSession> SESSIONS = new ConcurrentHashMap<>();

    /** 快捷调节状态：进入会话默认选远近，调节开始时记住原快捷栏槽位 */
    private static final class AdjustState {
        enum Knob { DEPTH, WIDTH, SMOOTH }

        final ServerPlayer player;
        Knob knob = Knob.DEPTH;
        /** 调节开始时的原槽位；-1 = 尚未开始调节 */
        int savedSlot = -1;

        AdjustState(ServerPlayer player) {
            this.player = player;
        }
    }

    private static final Map<UUID, AdjustState> ADJUST = new ConcurrentHashMap<>();

    private static boolean ruleWasEnabled;

    private MagicBrushManager() {}

    /** 每 tick：规则边沿处理 + 会话采样 + 调节状态退出检查 + 显示预算维护 */
    public static void tick(MinecraftServer server, boolean ruleEnabled) {
        if (!ruleEnabled) {
            // 关闭沿：无论有没有会话都回收；持续关闭时不采样、不维护显示
            if (ruleWasEnabled) {
                ruleWasEnabled = false;
                endAll();
            }
            return;
        }
        if (!ruleWasEnabled) {
            // 开启沿：只重建一次，实际创建由渲染器预算队列分批完成
            ruleWasEnabled = true;
            var r = MagicBrushServices.getRenderer();
            if (r != null) {
                r.rebuildAll(MagicBrushServices.server(), MagicBrushServices.repository());
            }
        }
        for (UUID id : SESSIONS.keySet().toArray(new UUID[0])) {
            BrushSession session = SESSIONS.get(id);
            if (session == null) {
                continue;
            }
            if (session.tick() == BrushSession.TickOutcome.ENDED) {
                SESSIONS.remove(id);
                ADJUST.remove(id);
            }
        }
        // 调节状态只在“抬笔 + 潜行”期间保持；落笔、松开潜行或会话结束即退出还原
        for (UUID id : ADJUST.keySet().toArray(new UUID[0])) {
            AdjustState state = ADJUST.get(id);
            BrushSession session = SESSIONS.get(id);
            boolean keep = session != null
                    && session.penState() == BrushSession.PenState.READY
                    && state.player.isShiftKeyDown();
            if (!keep) {
                endAdjust(id);
            }
        }
        var renderer = MagicBrushServices.getRenderer();
        if (renderer != null) {
            renderer.tick(server);
        }
    }

    public static BrushSession get(ServerPlayer player) {
        return SESSIONS.get(player.getUUID());
    }

    /** 进入绘画；成功返回 true。旁观、骑乘、额度满、规则关闭时拒绝 */
    public static boolean start(ServerPlayer raw, boolean ruleEnabled) {
        if (!ruleEnabled) {
            raw.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.disabled"));
            return false;
        }
        if (SESSIONS.containsKey(raw.getUUID())) {
            raw.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.already"));
            return false;
        }
        if (raw.isSpectator()) {
            raw.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.spectator"));
            return false;
        }
        if (raw.isPassenger()) {
            raw.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.riding"));
            return false;
        }
        if (MagicBrushServices.repository() == null) {
            raw.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.disabled"));
            return false;
        }
        if (SESSIONS.size() >= BrushLimits.MAX_SESSIONS) {
            raw.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.sessions_full"));
            return false;
        }
        ServerBrushPlayer player = new ServerBrushPlayer(raw);
        BrushSession session = new BrushSession(player,
                player.dimension(), MagicBrushServices.repository(), ManagerHost.INSTANCE);
        SESSIONS.put(player.uuid(), session);
        ADJUST.remove(player.uuid());
        raw.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.on",
                String.format("%.1f", session.depth())));
        if (MagicBrushServices.repository().isReadOnly()) {
            raw.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.readonly"));
        }
        return true;
    }

    /** 退出绘画：尽力提交当前笔，回收笔尖并还原调节槽位 */
    public static boolean stop(ServerPlayer raw) {
        BrushSession session = SESSIONS.get(raw.getUUID());
        if (session == null) {
            return false;
        }
        if (session.hasDraft()) {
            raw.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.draft.pending"));
            return false;
        }
        if (!session.endPen() && session.hasDraft()) return false;
        SESSIONS.remove(raw.getUUID());
        endAdjust(raw.getUUID());
        session.end(false);
        raw.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.off"));
        return true;
    }

    /** 换手键：落笔/抬笔切换；抬笔潜行时改为循环选择调节项。返回是否取消原版换手 */
    public static boolean onSwapKey(ServerPlayer player) {
        BrushSession session = SESSIONS.get(player.getUUID());
        if (session == null) {
            return false;
        }
        if (session.penState() == BrushSession.PenState.READY && player.isShiftKeyDown()) {
            AdjustState state = ADJUST.computeIfAbsent(player.getUUID(), k -> new AdjustState(player));
            state.knob = cycleKnob(state.knob);
            beginCapture(state);
            sendAdjustHint(player, session, state);
            return true;
        }
        if (session.tool() == BrushSession.Tool.ERASER) {
            BrushTarget target = session.eraseTarget();
            if (target == null) {
                player.sendSystemMessage(ServerI18n.tr("carpetprimaryuan.magicbrush.erase.aim"));
                return true;
            }
            boolean admin = me.primaryuan.carpet.command.CommandSupport.isAdmin(player.createCommandSourceStack());
            var result = MagicBrushServices.repository().erase(player.getUUID(), session.dimension(),
                    target.stroke().id(), admin);
            if (result.ok()) {
                MagicBrushServices.renderer().removeStrokeDisplays(target.stroke().id());
                onStrokesRemoved(result.affected());
                player.sendSystemMessage(me.primaryuan.carpet.util.ChatButtons.button(
                        ServerI18n.tr("carpetprimaryuan.command.pry.panel.restore_erase").getString(),
                        "/magicbrush restore " + target.stroke().id(), null, net.minecraft.ChatFormatting.AQUA));
            } else {
                String key = result.failed(BrushRepository.Failure.NO_HISTORY)
                        ? "carpetprimaryuan.magicbrush.erase.denied" : "carpetprimaryuan.magicbrush.stroke.save_failed";
                player.sendSystemMessage(ServerI18n.tr(key));
            }
            return true;
        }
        session.togglePen();
        return true;
    }

    /**
     * 快捷栏槽位包：抬笔且潜行时接管为参数增减（滚轮与数字键同包）。
     * 返回是否取消原版槽位切换。方向按实际槽位变化判断，1↔9 绕回取最短方向。
     */
    public static boolean onSlotChange(ServerPlayer player, int slot) {
        BrushSession session = SESSIONS.get(player.getUUID());
        if (session == null || session.penState() != BrushSession.PenState.READY
                || !player.isShiftKeyDown() || slot < 0 || slot > 8) {
            return false;
        }
        AdjustState state = ADJUST.computeIfAbsent(player.getUUID(), k -> new AdjustState(player));
        beginCapture(state);
        nudge(session, state.knob, slotDirection(slot, state.savedSlot));
        restoreSlot(state);
        sendAdjustHint(player, session, state);
        return true;
    }

    /**
     * 槽位变化方向：滚轮与数字键都发目标槽位，按实际槽位变化判断方向，
     * 1↔9 绕回取最短方向；相同槽位为 0（不调整）。
     */
    static int slotDirection(int slot, int baseSlot) {
        int delta = Math.floorMod(slot - baseSlot, 9);
        if (delta == 0) {
            return 0;
        }
        return delta <= 4 ? 1 : -1;
    }

    private static AdjustState.Knob cycleKnob(AdjustState.Knob knob) {
        return switch (knob) {
            case DEPTH -> AdjustState.Knob.WIDTH;
            case WIDTH -> AdjustState.Knob.SMOOTH;
            case SMOOTH -> AdjustState.Knob.DEPTH;
        };
    }

    /** 调节开始：记住原快捷栏槽位，之后所有槽位变化都会被还原 */
    private static void beginCapture(AdjustState state) {
        if (state.savedSlot < 0) {
            //#if MC >= 12105
            state.savedSlot = state.player.getInventory().getSelectedSlot();
            //#else
            //$$ state.savedSlot = state.player.getInventory().selected;
            //#endif
        }
    }

    /** 按步长增减对应参数；到达范围边界时不再变化（按对应范围截断） */
    private static void nudge(BrushSession session, AdjustState.Knob knob, int direction) {
        switch (knob) {
            case DEPTH -> session.setDepth(clamp(
                    session.depth() + direction * BrushLimits.ADJUST_DEPTH_STEP,
                    BrushLimits.MIN_DEPTH, BrushLimits.MAX_DEPTH));
            case WIDTH -> session.setWidth((float) clamp(
                    session.width() + direction * BrushLimits.ADJUST_WIDTH_STEP,
                    BrushLimits.MIN_WIDTH, BrushLimits.MAX_WIDTH));
            case SMOOTH -> session.setSmooth(
                    session.smooth() + direction);
        }
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    /** 还原调节开始时的槽位并同步给客户端，避免滚动过程意外换颜料 */
    private static void restoreSlot(AdjustState state) {
        if (state.savedSlot < 0) {
            return;
        }
        //#if MC >= 12105
        if (state.player.getInventory().getSelectedSlot() != state.savedSlot) {
            state.player.getInventory().setSelectedSlot(state.savedSlot);
        }
        //#else
        //$$ if (state.player.getInventory().selected != state.savedSlot) {
        //$$     state.player.getInventory().selected = state.savedSlot;
        //$$ }
        //#endif
        //#if MC >= 12103
        state.player.connection.send(new ClientboundSetHeldSlotPacket(state.savedSlot));
        //#else
        //$$ state.player.connection.send(new ClientboundSetCarriedItemPacket(state.savedSlot));
        //#endif
    }

    /** 动作栏短提示：当前调节项、数值和贴墙状态 */
    private static void sendAdjustHint(ServerPlayer player, BrushSession session, AdjustState state) {
        String knobKey = switch (state.knob) {
            case DEPTH -> "carpetprimaryuan.magicbrush.adjust.knob.depth";
            case WIDTH -> "carpetprimaryuan.magicbrush.adjust.knob.width";
            case SMOOTH -> "carpetprimaryuan.magicbrush.adjust.knob.smooth";
        };
        String value = switch (state.knob) {
            case DEPTH -> String.format("%.2f", session.depth());
            case WIDTH -> String.format("%.2f", session.width());
            case SMOOTH -> String.valueOf(session.smooth());
        };
        String surfaceKey = session.tipOnWall()
                ? "carpetprimaryuan.magicbrush.adjust.wall"
                : "carpetprimaryuan.magicbrush.adjust.air";
        var hint = ServerI18n.tr("carpetprimaryuan.magicbrush.adjust.hint",
                ServerI18n.tr(knobKey).getString(), value, ServerI18n.tr(surfaceKey).getString());
        player.connection.send(new ClientboundSetActionBarTextPacket(hint));
    }

    /** 退出调节并还原槽位（松开潜行、落笔、退出会话共用） */
    private static void endAdjust(UUID playerId) {
        AdjustState state = ADJUST.remove(playerId);
        if (state != null) {
            restoreSlot(state);
        }
    }

    /** 撤销/清画后按笔画 ID 取消各会话的交接状态与尾段 */
    public static void onStrokesRemoved(List<BrushStroke> strokes) {
        if (strokes == null || strokes.isEmpty()) {
            return;
        }
        java.util.Set<UUID> ids = new java.util.HashSet<>();
        for (BrushStroke stroke : strokes) {
            if (stroke != null) {
                ids.add(stroke.id());
            }
        }
        for (BrushSession session : SESSIONS.values()) {
            session.cancelStrokeHandoff(ids);
        }
    }

    /** 管理员清画联动：丢弃范围内活动会话的进行中笔迹（不提交、不提示） */
    public static void discardActiveStrokes(UUID owner, String dimension, boolean global) {
        for (BrushSession session : SESSIONS.values()) {
            boolean inScope = global
                    || ((owner == null || session.player().uuid().equals(owner))
                    && session.dimension().equals(dimension));
            if (inScope) {
                session.discardActiveStroke();
            }
        }
    }

    /** 服务端位置同步（传送/跨维度）：保护断笔，不补入传送后的位置 */
    public static void onTeleport(ServerPlayer player) {
        BrushSession session = SESSIONS.get(player.getUUID());
        if (session != null) {
            session.breakStroke(false);
        }
    }

    /** 玩家下线：尽力提交，移除会话、笔尖与调节状态 */
    public static void onLogOut(ServerPlayer player) {
        BrushSession session = SESSIONS.remove(player.getUUID());
        endAdjust(player.getUUID());
        if (session != null) {
            session.end(true);
        }
    }

    /** 停服或规则关闭：提交全部可提交的当前笔，回收显示缓存，保留已保存数据 */
    public static void endAll() {
        for (BrushSession session : SESSIONS.values()) {
            try {
                session.end(true);
            } catch (RuntimeException e) {
                LOGGER.error("magicbrush session cleanup failed: {}", session.player().uuid(), e);
            }
        }
        SESSIONS.clear();
        ADJUST.clear();
        var r = MagicBrushServices.getRenderer();
        if (r != null) {
            try {
                r.clearAll();
            } catch (RuntimeException e) {
                LOGGER.error("magicbrush display cleanup failed", e);
            }
        }
    }

    /** 服务端 attach/closed：单人切世界时复位规则边沿与会话引用 */
    public static void resetState() {
        SESSIONS.clear();
        ADJUST.clear();
        ruleWasEnabled = false;
    }

    /** 会话显示交互桥：桥接到渲染器 */
    private enum ManagerHost implements BrushSession.Host {
        INSTANCE;

        @Override
        public BrushSession.SegmentDisplay addSegment(BrushSegmentRef ref) {
            MinecraftServer server = MagicBrushServices.server();
            BrushRenderer renderer = MagicBrushServices.getRenderer();
            if (server == null || renderer == null) {
                return BrushSession.SegmentDisplay.FAILED;
            }
            return renderer.addSegment(server, ref);
        }

        @Override
        public void ensureStroke(BrushStroke stroke, int delayTicks) {
            MinecraftServer server = MagicBrushServices.server();
            BrushRenderer renderer = MagicBrushServices.getRenderer();
            if (renderer != null) {
                renderer.ensureStroke(server, stroke, delayTicks);
            }
        }

        @Override
        public void removePreview(UUID strokeId) {
            BrushRenderer renderer = MagicBrushServices.getRenderer();
            if (renderer != null) {
                renderer.removeStrokeDisplays(strokeId);
            }
        }

        @Override
        public void updateLiveSegment(BrushPlayerView player, Vec3 from, Vec3 to,
                                      String material, float width, Vec3 normal, int smooth) {
            MinecraftServer server = MagicBrushServices.server();
            BrushRenderer renderer = MagicBrushServices.getRenderer();
            if (server != null && renderer != null) {
                renderer.updateLiveSegment(server, player, from, to, material, width, normal, smooth);
            }
        }

        @Override
        public void clearLiveSegment(UUID playerId) {
            BrushRenderer renderer = MagicBrushServices.getRenderer();
            if (renderer != null) {
                renderer.clearLiveSegment(playerId);
            }
        }

        @Override
        public void updateTip(BrushPlayerView player, Vec3 pos, ItemStack hand, DyeColor forcedColor,
                              float width, int smooth) {
            MinecraftServer server = MagicBrushServices.server();
            BrushRenderer renderer = MagicBrushServices.getRenderer();
            if (server != null && renderer != null) {
                renderer.updateTip(player, pos, hand, forcedColor, width, smooth);
            }
        }

        @Override
        public void holdTail(BrushPlayerView player, UUID strokeId, Vec3 from, Vec3 to,
                             String material, float width, Vec3 normal, int smooth,
                             int firstSegment, int lastSegment) {
            MinecraftServer server = MagicBrushServices.server();
            BrushRenderer renderer = MagicBrushServices.getRenderer();
            if (renderer != null) {
                renderer.holdTail(server, player, strokeId, from, to, material, width, normal,
                        smooth, firstSegment, lastSegment);
            }
        }

        @Override
        public void removeTail(UUID strokeId) {
            BrushRenderer renderer = MagicBrushServices.getRenderer();
            if (renderer != null) {
                renderer.removeTail(strokeId);
            }
        }

        @Override
        public void removeTip(UUID playerId) {
            BrushRenderer renderer = MagicBrushServices.getRenderer();
            if (renderer != null) {
                renderer.discardTip(playerId);
            }
        }

        @Override
        public boolean isSegmentDisplayed(UUID strokeId, int segmentIndex) {
            BrushRenderer renderer = MagicBrushServices.getRenderer();
            return renderer != null && renderer.isSegmentCommitted(strokeId, segmentIndex);
        }

        @Override
        public int activeSegments(UUID excludePlayerId, UUID owner, String dimension) {
            int n = 0;
            for (BrushSession session : SESSIONS.values()) {
                if (!session.player().uuid().equals(excludePlayerId)
                        && session.player().uuid().equals(owner)
                        && session.dimension().equals(dimension)) {
                    n += session.currentPoints().size() - 1;
                }
            }
            return Math.max(0, n);
        }

        @Override
        public int activeSegments(UUID excludePlayerId) {
            int n = 0;
            for (BrushSession session : SESSIONS.values()) {
                if (!session.player().uuid().equals(excludePlayerId)) {
                    n += Math.max(0, session.currentPoints().size() - 1);
                }
            }
            return n;
        }
    }
}
