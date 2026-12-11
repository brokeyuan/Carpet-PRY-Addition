package me.primaryuan.carpet.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import me.primaryuan.carpet.handler.playerHead.HeadItems;
import me.primaryuan.carpet.handler.playerHead.HeadSkin;
import me.primaryuan.carpet.handler.playerHead.HeadSkinResolver;
import me.primaryuan.carpet.i18n.ServerI18n;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * /playerhead：管理员发放可继续换肤的通用头颅。
 *
 * <p>皮肤来源、数量和接收玩家分开：来源经异步查询后确定初始皮肤，取不到时依次
 * 回退 {@code Brokeyuan} 皮肤与空白头颅；回退只影响外观，接收人和数量不变。
 * 异步完成时复核规则、发起者当前权限与接收人在线状态，背包不足整单拒绝。</p>
 */
public final class HeadCommand {
    /** 发放回退链的第二级；两级都取不到纹理时发空白通用头颅。 */
    private static final String FALLBACK_SOURCE = "Brokeyuan";

    private static final class Receiver {
        final UUID id;
        final String name;

        Receiver(ServerPlayer player) {
            this.id = player.getUUID();
            this.name = CommandSupport.profileName(player);
        }
    }

    /** 一次发放的固定上下文；取消后迟到回调不得继续发放。 */
    private static final class Grant {
        final MinecraftServer server;
        final CommandSourceStack source;
        final Authority authority;
        final String requestedSource;
        final int count;
        final List<Receiver> receivers;
        HeadSkinResolver.Request request;
        int requestSeq;
        boolean active = true;

        Grant(MinecraftServer server, CommandSourceStack source, Authority authority,
              String requestedSource, int count, List<Receiver> receivers) {
            this.server = server;
            this.source = source;
            this.authority = authority;
            this.requestedSource = requestedSource;
            this.count = count;
            this.receivers = receivers;
        }
    }

    private static final List<Grant> PENDING = new ArrayList<>();

    private HeadCommand() {}

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(Commands.literal("playerhead")
                        .requires(CommandSupport.requirement(HeadCommand::visible))
                        .then(CommandSupport.argument("source", StringArgumentType.word())
                                .suggests(CommandSupport.suggestion(CommandSupport::suggestOnlinePlayers))
                                .executes(ctx -> give(ctx, 1, null))
                                .then(CommandSupport.argument("count", IntegerArgumentType.integer(1, 64))
                                        .suggests(CommandSupport.suggestion((context, builder) -> {
                                            CommandSupport.suggestMatching(builder,
                                                    List.of("1", "8", "16", "32", "64"));
                                            return builder.buildFuture();
                                        }))
                                        .executes(ctx -> give(ctx,
                                                IntegerArgumentType.getInteger(ctx, "count"), null))
                                        .then(CommandSupport.argument("targets", EntityArgument.players())
                                                .executes(ctx -> give(ctx,
                                                        IntegerArgumentType.getInteger(ctx, "count"),
                                                        EntityArgument.getPlayers(ctx, "targets")))))
                                .then(CommandSupport.argument("targets", EntityArgument.players())
                                        .executes(ctx -> give(ctx, 1,
                                                EntityArgument.getPlayers(ctx, "targets")))))));
    }

    static boolean visible(CommandSourceStack source) {
        return CommandSupport.allowed(source, CarpetPrimaryuanSettings.universalHead);
    }

    private static int give(CommandContext<CommandSourceStack> ctx, int count,
                            Collection<ServerPlayer> targets) {
        CommandSourceStack source = ctx.getSource();
        if (!visible(source)) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.playerhead.no_permission"));
            return 0;
        }
        String skinSource = StringArgumentType.getString(ctx, "source").trim();
        MinecraftServer server = source.getServer();
        if (server == null || skinSource.isEmpty()) return 0;

        Map<UUID, Receiver> unique = new LinkedHashMap<>();
        if (targets != null) {
            for (ServerPlayer player : targets) {
                unique.put(player.getUUID(), new Receiver(player));
            }
        } else {
            ServerPlayer player = server.getPlayerList().getPlayerByName(skinSource);
            if (player == null) {
                source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.playerhead.target_not_found", skinSource));
                return 0;
            }
            unique.put(player.getUUID(), new Receiver(player));
        }
        if (unique.isEmpty()) {
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.playerhead.target_not_found", skinSource));
            return 0;
        }

        Authority authority = captureAuthority(source);
        if (authority == null) {
            // 无法在发起时确定授权来源，完成时也无从复核。
            source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.playerhead.no_permission"));
            return 0;
        }

        Grant grant = new Grant(server, source, authority, skinSource, count,
                new ArrayList<>(unique.values()));
        PENDING.add(grant);
        source.sendSuccess(() -> ServerI18n.tr("carpetprimaryuan.command.playerhead.looking_up", skinSource), false);
        startLookup(grant, skinSource, true);
        return 1;
    }

    private static void startLookup(Grant grant, String name, boolean first) {
        if (!grant.active) return;
        int seq = ++grant.requestSeq;
        HeadSkinResolver.Request request = HeadSkinResolver.resolve(grant.server, name,
                skin -> onSkin(grant, name, skin),
                problem -> onFailure(grant, name, first));
        // 同步命中缓存时回调可能已经完成（甚至已启动回退查询），不要覆盖更新的请求。
        if (grant.active && grant.requestSeq == seq && PENDING.contains(grant)) {
            grant.request = request;
        }
    }

    private static void onSkin(Grant grant, String name, HeadSkin skin) {
        if (!grant.active || !PENDING.remove(grant)) return;
        if (!stillAllowed(grant)) return;
        deliver(grant, skin);
    }

    private static void onFailure(Grant grant, String name, boolean first) {
        if (!grant.active) return;
        if (!stillAllowed(grant)) {
            grant.active = false;
            PENDING.remove(grant);
            return;
        }
        if (first && !FALLBACK_SOURCE.equalsIgnoreCase(name)) {
            // 第一级没有有效纹理：保留同一发放上下文，只换回退来源继续查询。
            startLookup(grant, FALLBACK_SOURCE, false);
            return;
        }
        if (!PENDING.remove(grant)) return;
        // Brokeyuan 也取不到：发空白通用头颅，接收人与数量不变。
        deliver(grant, null);
    }

    /** 异步完成时复核规则与发起者当前权限；失败即终止并反馈。 */
    private static boolean stillAllowed(Grant grant) {
        if (!CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.universalHead)) {
            grant.source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.playerhead.rule_off"));
            return false;
        }
        ServerPlayer current = grant.authority.playerSource()
                ? grant.server.getPlayerList().getPlayer(grant.authority.playerId) : null;
        if (!authorityStillValid(grant.authority, current, grant.source)) {
            grant.source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.playerhead.no_permission"));
            return false;
        }
        return true;
    }

    private static void deliver(Grant grant, HeadSkin skin) {
        ItemStack prototype = HeadItems.universal(1, skin);
        String label = skin == null ? null : skin.name();
        int delivered = 0;
        for (Receiver receiver : grant.receivers) {
            ServerPlayer online = grant.server.getPlayerList().getPlayer(receiver.id);
            if (online == null || online.isRemoved() || !online.isAlive()) {
                grant.source.sendFailure(ServerI18n.tr(
                        "carpetprimaryuan.command.playerhead.target_offline", receiver.name));
                continue;
            }
            // 整单检查后写入：容量不足时该接收人背包一个槽都不改。
            if (!insertAll(online, prototype.copy(), grant.count)) {
                grant.source.sendFailure(ServerI18n.tr(
                        "carpetprimaryuan.command.playerhead.no_space", CommandSupport.profileName(online)));
                continue;
            }
            online.containerMenu.broadcastChanges();
            delivered++;
            String name = CommandSupport.profileName(online);
            int count = grant.count;
            if (grant.receivers.size() == 1) {
                grant.source.sendSuccess(() -> label == null
                        ? ServerI18n.tr("carpetprimaryuan.command.playerhead.given_blank", name, count)
                        : ServerI18n.tr("carpetprimaryuan.command.playerhead.given", name, count, label), false);
            }
        }
        if (grant.receivers.size() > 1 && delivered > 0) {
            int total = delivered;
            int count = grant.count;
            grant.source.sendSuccess(() -> label == null
                    ? ServerI18n.tr("carpetprimaryuan.command.playerhead.given_many_blank", total, count)
                    : ServerI18n.tr("carpetprimaryuan.command.playerhead.given_many", total, count, label), false);
        }
    }

    /** 关闭发放入口时取消未完成的请求。 */
    public static void onRuleChanged() {
        if (PENDING.isEmpty()) return;
        if (CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.universalHead)) {
            return;
        }
        List<Grant> grants = new ArrayList<>(PENDING);
        PENDING.clear();
        for (Grant grant : grants) {
            grant.active = false;
            if (grant.request != null) grant.request.cancel();
            grant.source.sendFailure(ServerI18n.tr("carpetprimaryuan.command.playerhead.rule_off"));
        }
    }

    /** 停服或切换世界：清理未完成发放，不跨世界残留。 */
    public static void onServerClosed() {
        PENDING.clear();
    }

    /**
     * 按原版可插入位置完整写入指定数量：先算容量，容量不足时一个槽都不改。
     *
     * <p>容量与原版 {@code Inventory.add} 一致：主背包空格各计整组上限，主背包
     * 与副手中同组件且未满的堆叠只计剩余量；写入顺序沿用原版（当前选中槽 →
     * 副手 → 主背包堆叠 → 主背包空格）。</p>
     */
    static boolean insertAll(ServerPlayer player, ItemStack prototype, int count) {
        if (player == null || prototype == null || prototype.isEmpty() || count <= 0) return false;
        Inventory inventory = player.getInventory();
        int max = prototype.getMaxStackSize();
        if (max <= 0) return false;
        if (insertCapacity(player, prototype, max) < count) return false;

        int remaining = count;
        //#if MC >= 12105
        int selected = inventory.getSelectedSlot();
        //#else
        //$$ int selected = inventory.selected;
        //#endif
        remaining = mergeInto(inventory.getItem(selected), prototype, remaining);
        if (remaining > 0) remaining = mergeInto(player.getOffhandItem(), prototype, remaining);
        List<ItemStack> main = mainItems(inventory);
        for (ItemStack existing : main) {
            if (remaining == 0) break;
            remaining = mergeInto(existing, prototype, remaining);
        }
        for (int slot = 0; slot < main.size() && remaining > 0; slot++) {
            if (!main.get(slot).isEmpty()) continue;
            int amount = Math.min(remaining, max);
            inventory.setItem(slot, prototype.copyWithCount(amount));
            remaining -= amount;
        }
        inventory.setChanged();
        return remaining == 0;
    }

    private static long insertCapacity(ServerPlayer player, ItemStack prototype, int max) {
        long capacity = 0L;
        for (ItemStack existing : mainItems(player.getInventory())) {
            if (existing.isEmpty()) {
                capacity += max;
            } else if (canMerge(existing, prototype)) {
                capacity += existing.getMaxStackSize() - existing.getCount();
            }
        }
        ItemStack offhand = player.getOffhandItem();
        if (canMerge(offhand, prototype)) {
            capacity += offhand.getMaxStackSize() - offhand.getCount();
        }
        return capacity;
    }

    static boolean canMerge(ItemStack existing, ItemStack prototype) {
        return existing != null && !existing.isEmpty() && existing.isStackable()
                && ItemStack.isSameItemSameComponents(existing, prototype)
                && existing.getCount() < existing.getMaxStackSize();
    }

    private static int mergeInto(ItemStack existing, ItemStack prototype, int remaining) {
        if (!canMerge(existing, prototype)) return remaining;
        int amount = Math.min(remaining, existing.getMaxStackSize() - existing.getCount());
        existing.grow(amount);
        return remaining - amount;
    }

    private static List<ItemStack> mainItems(Inventory inventory) {
        //#if MC >= 12105
        return inventory.getNonEquipmentItems();
        //#else
        //$$ return inventory.items;
        //#endif
    }

    /**
     * 完成时复核授权：玩家发起者必须仍在线且符合当前发放权限；离线或无法
     * 确认一律拒绝，不再使用发起命令时的权限快照。
     */
    static boolean authorityStillValid(Authority authority, ServerPlayer currentPlayer,
                                       CommandSourceStack source) {
        return authorityStillValid(authority, currentPlayer, source, origin(source));
    }

    static boolean authorityStillValid(Authority authority, ServerPlayer currentPlayer,
                                       CommandSourceStack source, CommandSource currentOrigin) {
        if (authority == null || currentOrigin != authority.origin) return false;
        if (!authority.playerSource()) {
            return visible(source);
        }
        return currentPlayer != null && currentlyAllowed(currentPlayer);
    }

    /**
     * 发起命令时确定授权来源：玩家来源记录 UUID，完成时按当前实例复核权限；
     * 来源无法读取时返回 null，调用方直接拒绝，不回退到命令来源快照。
     */
    static Authority captureAuthority(CommandSourceStack source) {
        return captureAuthority(source, authorizer(source));
    }

    static Authority captureAuthority(CommandSourceStack source, ServerPlayer resolvedAuthorizer) {
        CommandSource origin = origin(source);
        if (origin == null) return null;
        return new Authority(resolvedAuthorizer == null ? null : resolvedAuthorizer.getUUID(), origin);
    }

    /** 一条异步命令的固定授权来源。 */
    static final class Authority {
        final UUID playerId;
        final CommandSource origin;

        Authority(UUID playerId, CommandSource origin) {
            this.playerId = playerId;
            this.origin = origin;
        }

        boolean playerSource() {
            return playerId != null;
        }
    }

    static boolean currentlyAllowed(ServerPlayer player) {
        return visible(player.createCommandSourceStack());
    }

    /**
     * 找出真正的命令发起者：普通玩家命令的来源就是本人的 command source；
     * execute as 时来源仍是发起者，而实体是目标，因此按来源对象反查在线玩家。
     */
    static ServerPlayer authorizer(CommandSourceStack source) {
        CommandSource origin = origin(source);
        if (origin == null) return null;
        ServerPlayer entity = source.getPlayer();
        if (entity != null && isOriginOf(origin, entity)) return entity;
        MinecraftServer server = source.getServer();
        if (server == null) return null;
        return authorizerIn(origin, server.getPlayerList().getPlayers());
    }

    static ServerPlayer authorizerIn(CommandSource origin, List<ServerPlayer> online) {
        if (origin == null || online == null) return null;
        for (ServerPlayer player : online) {
            if (isOriginOf(origin, player)) return player;
        }
        return null;
    }

    static boolean isOriginOf(CommandSource origin, ServerPlayer player) {
        //#if MC >= 12103
        return player != null && origin == player.commandSource();
        //#else
        //$$ return origin == player;
        //#endif
    }

    private static final Logger LOGGER = LogManager.getLogger("CarpetPrimaryuan");
    private static final Field ORIGIN_FIELD = findOriginField();
    private static boolean originFieldReported;

    /** CommandSourceStack 没有公开的来源访问器；按字段类型定位，dev 与 intermediary 均成立。 */
    private static Field findOriginField() {
        for (Field field : CommandSourceStack.class.getDeclaredFields()) {
            if (field.getType() != CommandSource.class) continue;
            try {
                field.setAccessible(true);
                return field;
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        return null;
    }

    private static CommandSource origin(CommandSourceStack stack) {
        if (ORIGIN_FIELD == null) {
            if (!originFieldReported) {
                originFieldReported = true;
                LOGGER.error("[pry] 无法读取命令来源字段，异步权限复核退回来源快照");
            }
            return null;
        }
        try {
            return (CommandSource) ORIGIN_FIELD.get(stack);
        } catch (IllegalAccessException problem) {
            if (!originFieldReported) {
                originFieldReported = true;
                LOGGER.error("[pry] 无法读取命令来源字段，异步权限复核退回来源快照", problem);
            }
            return null;
        }
    }
}
