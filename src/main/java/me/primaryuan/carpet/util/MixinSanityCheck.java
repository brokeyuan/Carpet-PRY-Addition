package me.primaryuan.carpet.util;

import carpet.patches.EntityPlayerMPFake;
import com.mojang.authlib.GameProfile;
import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * require=0 注入点的启动自检。
 *
 * <p>require=0 的注入在目标方法缺失/签名漂移时会被 Mixin 静默跳过：
 * 规则开关照常、无任何日志，功能悄悄变成摆设。本类在启动与规则变更时
 * 对这些注入点做运行时核验，失效即以 ERROR 点名具体规则——既不无反馈，
 * 也不至于为可跳过的注入点牺牲启动。</p>
 *
 * <p>核验方式：在目标类 {@code getDeclaredMethods()} 里按<b>参数类型形状 +
 * static 性</b>匹配（类型用本模组代码里的 Class 字面量比较——构建期 loom 已把
 * 类引用重映射到运行时命名空间，类型相等性在 dev/生产 intermediary/26.x
 * 未混淆下均成立，无需按方法名跨命名空间换算）。这能覆盖现实失败模式
 * （MC 更新移除/移动方法、参数增删、实例化）；@Local ordinal 一类的深漂移
 * 无法静态检出，不在此列。</p>
 *
 * <p>每个站点每次启动至多报一次（reported 去重）；规则关闭时不核验
 * （注入跳过与否此时无差别）。</p>
 */
public final class MixinSanityCheck {

    private static final Logger LOGGER = LogManager.getLogger("CarpetPrimaryuan");

    /** 已报过问题的站点（每次启动至多报一次） */
    private static final Set<String> reported = new HashSet<>();
    private static boolean initialized = false;

    private MixinSanityCheck() {}

    /** CarpetPrimaryuanServer.onGameStarted 调用 */
    public static void init() {
        if (initialized) return;
        initialized = true;
        checkAll();
    }

    /** 规则变更时回调（只需关心本类核验涉及的规则名） */
    public static void onRuleChanged(String ruleName) {
        if (ruleName.equals("fakePlayerClones")) {
            checkFakePlayerClones();
        }
        if (ruleName.equals("playerHat") || ruleName.equals("ridingPlayers")
                || ruleName.equals("pickupPlayers")
                || ruleName.equals("ridingPlayersClientInteract") || ruleName.equals("fixXaeroLib")
                || ruleName.equals("fakePlayerSkinMode") || ruleName.equals("fakePlayerSkinSet")
                || ruleName.equals("playerScale") || ruleName.equals("playerScalePhysics")
                || ruleName.equals("playerScaleLinkedEntities")
                || ruleName.equals("playerReplay") || ruleName.equals("fakePlayerScript")) {
            checkAll();
        }
        if (ruleName.equals("fakePlayerSkinMode") || ruleName.equals("fakePlayerSkinSet")) {
            FakePlayerSkinManager.onRuleChanged(ruleName);
        }
    }

    private static void checkAll() {
        checkFakePlayerClones();
        checkPlayerHat();
        checkRidingClientInteract();
        checkTowerCrossDimensionCarry();
        checkFixXaeroLib();
        checkFakePlayerSkin();
        checkPlayerScale();
        checkPlayerReplay();
        checkFakePlayerScript();
    }

    /** playerReplay：ServerGamePacketListenerImpl.handlePlayerInput(ServerboundPlayerInputPacket)V（捕获入口） */
    private static void checkPlayerReplay() {
        if (!CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.playerReplay)) {
            return;
        }
        if (methodExists(net.minecraft.server.network.ServerGamePacketListenerImpl.class,
                new Class<?>[]{net.minecraft.network.protocol.game.ServerboundPlayerInputPacket.class}, false)) {
            return;
        }
        if (reported.add("playerReplay")) {
            LOGGER.error("[pry] playerReplay 规则无效：handlePlayerInput 签名漂移，"
                    + "输入捕获被静默跳过，请向模组作者反馈");
        }
    }

    /** fakePlayerScript：同款捕获入口 + EntityPlayerActionPack.look(FF) 驱动面 */
    private static void checkFakePlayerScript() {
        if (!CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.fakePlayerScript)) {
            return;
        }
        boolean capture = methodExists(net.minecraft.server.network.ServerGamePacketListenerImpl.class,
                new Class<?>[]{net.minecraft.network.protocol.game.ServerboundPlayerInputPacket.class}, false);
        boolean pack = methodExists(carpet.helpers.EntityPlayerActionPack.class,
                new Class<?>[]{float.class, float.class}, false);
        if (capture && pack) {
            return;
        }
        if (reported.add("fakePlayerScript")) {
            LOGGER.error("[pry] fakePlayerScript 规则无效：捕获或 ActionPack 签名漂移（capture="
                    + capture + ", pack=" + pack + "），脚本执行被静默跳过，请向模组作者反馈");
        }
    }

    /** playerHat：LivingEntity.isEquippableInSlot(ItemStack, EquipmentSlot)Z（实例方法） */
    private static void checkPlayerHat() {
        if (!CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.playerHat)) {
            return;
        }
        if (methodExists(LivingEntity.class,
                new Class<?>[]{ItemStack.class, EquipmentSlot.class}, false)) {
            return;
        }
        if (reported.add("playerHat")) {
            LOGGER.error("[pry] playerHat 规则无效：LivingEntity.isEquippableInSlot 签名漂移，"
                    + "头部装备槽注入被静默跳过，请向模组作者反馈");
        }
    }

    /** ridingPlayers：ProjectileUtil.getEntityHitResult 6 参静态方法（仅客户端注入） */
    private static void checkRidingClientInteract() {
        if (!CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.ridingPlayers) || !CarpetPrimaryuanSettings.ridingPlayersClientInteract) {
            return;
        }
        if (FabricLoader.getInstance().getEnvironmentType() != EnvType.CLIENT) {
            return;
        }
        if (methodExists(ProjectileUtil.class,
                new Class<?>[]{Entity.class, Vec3.class, Vec3.class, AABB.class, Predicate.class, double.class},
                true)) {
            return;
        }
        if (reported.add("ridingPlayersClientInteract")) {
            LOGGER.error("[pry] ridingPlayers 规则的客户端交互修正无效：ProjectileUtil.getEntityHitResult "
                    + "签名漂移，注入被静默跳过，请向模组作者反馈");
        }
    }

    /**
     * ridingPlayers/pickupPlayers：玩家塔跨维度跟随（ServerPlayerMixin 两段 require=0 注入）——
     * 跨维度分流入口 ServerPlayer.teleport(TeleportTransition)（1.21.3+）或
     * ServerPlayer.changeDimension(DimensionTransition)（1.21/1.21.1）。两段注入共用同一
     * 目标方法，方法缺失时成对跳过。载具落位重组点的 @At INVOKE（ServerLevel.addDuringTeleport）
     * 与 addPlayer 等同形状方法无法按参数形状区分，与 @Local 深漂移同列静态不可检出。
     */
    private static void checkTowerCrossDimensionCarry() {
        if (!CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.ridingPlayers) && !CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.pickupPlayers)) {
            return;
        }
        boolean entryExists;
        //#if MC >= 12103
        entryExists = methodExists(ServerPlayer.class,
                new Class<?>[]{net.minecraft.world.level.portal.TeleportTransition.class}, false);
        //#else
        //$$ entryExists = methodExists(ServerPlayer.class,
        //$$         new Class<?>[]{net.minecraft.world.level.portal.DimensionTransition.class}, false);
        //#endif
        if (entryExists) {
            return;
        }
        if (reported.add("ridingPlayers:crossDimCarry")) {
            LOGGER.error("[pry] ridingPlayers/pickupPlayers 规则的玩家塔跨维度跟随无效："
                    + "ServerPlayer 跨维度传送入口签名漂移，注入被静默跳过（塔会被甩在原维度），请向模组作者反馈");
        }
    }

    /**
     * fixXaeroLib：xaero.lib 的 handle 方法须为静态双参。
     * 目标类缺失视为未安装，以 warn 提示。
     */
    private static void checkFixXaeroLib() {
        if (!CarpetPrimaryuanSettings.fixXaeroLib) {
            return;
        }
        Class<?> target;
        try {
            target = Class.forName(
                    "xaero.lib.common.player.config.permission.PlayerConfigChannelPermissionUpdater",
                    false, MixinSanityCheck.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            if (reported.add("fixXaeroLib:absent")) {
                LOGGER.warn("[pry] fixXaeroLib 已开启但未检测到 xaero.lib（未安装时本规则不起作用）");
            }
            return;
        }
        Method handle = null;
        for (Method m : target.getDeclaredMethods()) {
            if (m.getName().equals("handle") && m.getParameterCount() == 2) {
                handle = m;
                break;
            }
        }
        if (handle == null || !Modifier.isStatic(handle.getModifiers())) {
            if (reported.add("fixXaeroLib")) {
                LOGGER.error("[pry] fixXaeroLib 规则无效：xaero.lib 的 handle 方法缺失或非静态，"
                        + "注入被静默跳过，请向模组作者反馈");
            }
        }
    }

    /**
     * fakePlayerSkin：两处 require=0 注入点——
     * <ul>
     *   <li>Carpet EntityPlayerMPFake 构造器（出生前注入皮肤）：缺失时退化为出生后
     *       换肤（有闪皮），规则失效报 error；</li>
     *   <li>SkinRestorer SkinService.applySkin 三参静态（压制存储皮覆盖）：未安装
     *       属"未安装"而非失效，降为 warn；已安装但方法漂移同样降为 warn（换肤
     *       主链路仍可用，仅历史落库残留可能盖回注入皮肤）。</li>
     * </ul>
     */
    private static void checkFakePlayerSkin() {
        if ("default".equals(CarpetPrimaryuanSettings.fakePlayerSkinMode)) {
            return;
        }
        try {
            EntityPlayerMPFake.class.getDeclaredConstructor(
                    MinecraftServer.class, ServerLevel.class, GameProfile.class,
                    ClientInformation.class, boolean.class);
        } catch (NoSuchMethodException e) {
            if (reported.add("fakePlayerSkin:ctor")) {
                LOGGER.error("[pry] fakePlayerSkinMode 规则无效：Carpet EntityPlayerMPFake 构造器签名漂移，"
                        + "出生前注入被静默跳过（退化为出生后换肤），请向模组作者反馈");
            }
        }
        // Player.gameProfile 字段（accessor 替换目标）：按类型形状匹配，不依赖运行时字段名
        boolean profileFieldFound = false;
        for (java.lang.reflect.Field f : Player.class.getDeclaredFields()) {
            if (f.getType() == GameProfile.class) {
                profileFieldFound = true;
                break;
            }
        }
        if (!profileFieldFound && reported.add("fakePlayerSkin:field")) {
            LOGGER.error("[pry] fakePlayerSkinMode 规则无效：Player.gameProfile 字段漂移，"
                    + "出生前注入被静默跳过（退化为出生后换肤），请向模组作者反馈");
        }
        Class<?> skinService;
        try {
            skinService = Class.forName("net.lionarius.skinrestorer.skin.SkinService",
                    false, MixinSanityCheck.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            if (reported.add("fakePlayerSkin:absent")) {
                LOGGER.warn("[pry] fakePlayerSkinMode 已开启但未检测到 skinrestorer（未安装时本规则不起作用）");
            }
            return;
        }
        boolean applySkinFound = false;
        for (Method m : skinService.getDeclaredMethods()) {
            if (m.getName().equals("applySkin") && m.getParameterCount() == 3
                    && Modifier.isStatic(m.getModifiers())) {
                applySkinFound = true;
                break;
            }
        }
        if (!applySkinFound && reported.add("fakePlayerSkin:applySkin")) {
            LOGGER.warn("[pry] fakePlayerSkinMode 规则：skinrestorer 的 SkinService.applySkin 签名漂移，"
                    + "存储皮覆盖压制失效（历史落库残留可能盖回注入皮肤），请向模组作者反馈");
        }
    }

    /**
     * playerScale：Player.createAttributes() 静态无参且返回 AttributeSupplier.Builder（幂等兜底注入）。
     * minecraft:scale 自 1.20.5 起已由原版注册且 base 为 1.0，注入被跳过不影响功能，故缺失只告警；
     * scale 相关规则全关时不核验。
     */
    private static void checkPlayerScale() {
        boolean scaleActive = !"false".equals(CarpetPrimaryuanSettings.playerScale)
                || !"false".equals(CarpetPrimaryuanSettings.playerScalePhysics)
                || CarpetPrimaryuanSettings.playerScaleLinkedEntities;
        if (!scaleActive) {
            return;
        }
        for (Method m : Player.class.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 0
                    && m.getReturnType() == AttributeSupplier.Builder.class) {
                return;
            }
        }
        if (reported.add("playerScale")) {
            LOGGER.warn("[pry] playerScale 规则：Player.createAttributes 缺失，scale 属性兜底注入被跳过"
                    + "（原版自带该属性时不影响功能）");
        }
    }

    /**
     * fakePlayerClones：关键站点核验。显示包/库存 tick 等稳定入口已改为
     * require=1（缺方法直接启动失败）；这里覆盖仍为 require=0 的生命周期入口
     * 与访问器目标，并避免“同参数形状方法”造成的假阳性。
     */
    private static void checkFakePlayerClones() {
        if (!CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.fakePlayerClones)) {
            return;
        }
        // 三处 UUID 拦截点
        if (!methodExists(net.minecraft.world.level.entity.PersistentEntitySectionManager.class,
                new Class<?>[]{net.minecraft.world.level.entity.EntityAccess.class}, false)
                && reported.add("fakePlayerClones:addEntityUuid")) {
            LOGGER.error("[pry] fakePlayerClones 无效：PersistentEntitySectionManager.addEntityUuid 签名漂移，"
                    + "同 UUID 分身无法进入世界，请向模组作者反馈");
        }
        if (!methodExists(net.minecraft.world.level.entity.EntityLookup.class,
                new Class<?>[]{net.minecraft.world.level.entity.EntityAccess.class}, false)
                && reported.add("fakePlayerClones:lookupAdd")) {
            LOGGER.error("[pry] fakePlayerClones 无效：EntityLookup.add 签名漂移，"
                    + "第二个分身会被静默拒绝，请向模组作者反馈");
        }
        if (!methodExists(net.minecraft.server.level.ServerLevel.class,
                new Class<?>[]{net.minecraft.world.entity.Entity.class}, false)
                && reported.add("fakePlayerClones:addEntity")) {
            LOGGER.warn("[pry] fakePlayerClones：ServerLevel.addEntity 形状未匹配（addPlayer 入口需人工复核），"
                    + "同 UUID 旧实例可能被 DISCARD，请向模组作者反馈");
        }

        // placeNewPlayer：3 参
        boolean placeNew = false;
        for (Method m : net.minecraft.server.players.PlayerList.class.getDeclaredMethods()) {
            if (m.getParameterCount() == 3
                    && m.getParameterTypes()[0] == net.minecraft.network.Connection.class
                    && m.getParameterTypes()[1] == net.minecraft.server.level.ServerPlayer.class
                    && m.getParameterTypes()[2] == net.minecraft.server.network.CommonListenerCookie.class) {
                placeNew = true;
                break;
            }
        }
        if (!placeNew && reported.add("fakePlayerClones:placeNewPlayer")) {
            LOGGER.error("[pry] fakePlayerClones 无效：PlayerList.placeNewPlayer 签名漂移，"
                    + "分身预注册与入组失效，请向模组作者反馈");
        }

        // save 与 remove 形状相同：要求至少两个 1 参 void 方法，避免相互冒充
        int singlePlayerVoid = 0;
        for (Method m : net.minecraft.server.players.PlayerList.class.getDeclaredMethods()) {
            if (m.getParameterCount() == 1
                    && m.getParameterTypes()[0] == net.minecraft.server.level.ServerPlayer.class
                    && m.getReturnType() == void.class
                    && !java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
                singlePlayerVoid++;
            }
        }
        if (singlePlayerVoid < 2 && reported.add("fakePlayerClones:saveRemove")) {
            LOGGER.error("[pry] fakePlayerClones：PlayerList.save/remove(ServerPlayer) 入口不完整，"
                    + "退出保存或成员注销会静默失效，请向模组作者反馈");
        }

        // 库存访问器目标：items 字段 + 1.21.5+ 的 EntityEquipment
        boolean hasItems = fieldOfType(net.minecraft.world.entity.player.Inventory.class,
                net.minecraft.core.NonNullList.class);
        if (!hasItems && reported.add("fakePlayerClones:inventoryItems")) {
            LOGGER.error("[pry] fakePlayerClones 无效：Inventory.items 字段漂移，"
                    + "共享库存无法接管，请向模组作者反馈");
        }
        //#if MC >= 12105
        if (!fieldOfType(net.minecraft.world.entity.player.Inventory.class,
                net.minecraft.world.entity.EntityEquipment.class)
                && reported.add("fakePlayerClones:inventoryEquipment")) {
            LOGGER.error("[pry] fakePlayerClones 无效：Inventory.equipment 字段漂移，"
                    + "共享装备无法接管，请向模组作者反馈");
        }
        if (!fieldOfType(net.minecraft.world.entity.EntityEquipment.class,
                java.util.EnumMap.class)
                && reported.add("fakePlayerClones:equipmentMap")) {
            LOGGER.error("[pry] fakePlayerClones 无效：EntityEquipment.items 字段漂移，"
                    + "共享装备 map 无法接管，请向模组作者反馈");
        }
        //#endif
        if (!voidNoArgMethod(net.minecraft.world.entity.player.Inventory.class)
                && reported.add("fakePlayerClones:inventoryTick")) {
            LOGGER.error("[pry] fakePlayerClones：Inventory.tick 缺失，"
                    + "物品 tick 去重注入失效（require=1 应已阻止启动）");
        }

        // 显示包构造点（require=1，缺失会在启动期直接报错；这里给出规则级提示）
        boolean addPacketCtor = false;
        for (java.lang.reflect.Constructor<?> c : net.minecraft.network.protocol.game.ClientboundAddEntityPacket.class.getDeclaredConstructors()) {
            if (c.getParameterCount() == 2
                    && c.getParameterTypes()[0] == net.minecraft.world.entity.Entity.class) {
                addPacketCtor = true;
                break;
            }
        }
        if (!addPacketCtor && reported.add("fakePlayerClones:addEntityPacket")) {
            LOGGER.error("[pry] fakePlayerClones 无效：ClientboundAddEntityPacket 构造器漂移，"
                    + "分身显示 UUID 改写失效，请向模组作者反馈");
        }
        boolean infoCtor = false;
        for (java.lang.reflect.Constructor<?> c : net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.class.getDeclaredConstructors()) {
            if (c.getParameterCount() == 2
                    && c.getParameterTypes()[0] == net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.Action.class) {
                infoCtor = true;
                break;
            }
        }
        if (!infoCtor && reported.add("fakePlayerClones:playerInfoPacket")) {
            LOGGER.error("[pry] fakePlayerClones 无效：ClientboundPlayerInfoUpdatePacket(Action, ServerPlayer) 构造器漂移，"
                    + "分身 Tab/皮肤显示失效，请向模组作者反馈");
        }

        // 组命令入口（Carpet 方法名不重映射）
        if (!hasNamedMethod(carpet.commands.PlayerCommand.class, "spawn")
                || !hasNamedMethod(carpet.commands.PlayerCommand.class, "kill")
                || !hasNamedMethod(carpet.commands.PlayerCommand.class, "manipulate")) {
            if (reported.add("fakePlayerClones:playerCommand")) {
                LOGGER.error("[pry] fakePlayerClones：Carpet PlayerCommand spawn/kill/manipulate 缺失，"
                        + "整组命令注入失效，请向模组作者反馈");
            }
        }

        // 选择器出口（共享资源命令去重）
        if (!methodExists(net.minecraft.commands.arguments.EntityArgument.class,
                new Class<?>[]{com.mojang.brigadier.context.CommandContext.class, String.class}, true)
                && reported.add("fakePlayerClones:entityArgument")) {
            LOGGER.warn("[pry] fakePlayerClones：EntityArgument.getPlayers 签名漂移，"
                    + "共享资源命令去重失效（give 等会对每个分身各执行一次），请向模组作者反馈");
        }
    }

    private static boolean fieldOfType(Class<?> owner, Class<?> type) {
        try {
            for (java.lang.reflect.Field f : owner.getDeclaredFields()) {
                if (f.getType() == type) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean voidNoArgMethod(Class<?> owner) {
        for (Method m : owner.getDeclaredMethods()) {
            if (m.getParameterCount() == 0 && m.getReturnType() == void.class
                    && !Modifier.isStatic(m.getModifiers())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasNamedMethod(Class<?> owner, String name) {
        for (Method m : owner.getDeclaredMethods()) {
            if (m.getName().equals(name) && Modifier.isStatic(m.getModifiers())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 按参数类型形状 + static 性在 owner 的声明方法中匹配；
     * 类型比较用 Class 引用（运行时同命名空间，跨版本/跨映射环境成立）。
     */
    private static boolean methodExists(Class<?> owner, Class<?>[] paramTypes, boolean expectStatic) {
        try {
            for (Method m : owner.getDeclaredMethods()) {
                if (m.getParameterCount() != paramTypes.length) {
                    continue;
                }
                if (Modifier.isStatic(m.getModifiers()) != expectStatic) {
                    continue;
                }
                Class<?>[] actual = m.getParameterTypes();
                boolean allMatch = true;
                for (int i = 0; i < actual.length; i++) {
                    if (actual[i] != paramTypes[i]) {
                        allMatch = false;
                        break;
                    }
                }
                if (allMatch) {
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }
}
