package me.primaryuan.carpet;

import carpet.CarpetExtension;
import carpet.CarpetServer;
import carpet.utils.CommandHelper;
import com.google.common.collect.Maps;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.primaryuan.carpet.brain.BrainManager;
import me.primaryuan.carpet.brain.BrainTeams;
import me.primaryuan.carpet.command.FakeCloneCommand;
import me.primaryuan.carpet.command.CountdownCommand;
import me.primaryuan.carpet.command.FgCommand;
import me.primaryuan.carpet.command.ChatPunishmentCommand;
import me.primaryuan.carpet.command.HatCommand;
import me.primaryuan.carpet.command.HeadCommand;
import me.primaryuan.carpet.command.MagicBrushCommand;
import me.primaryuan.carpet.command.PvpCommand;
import me.primaryuan.carpet.command.PryCommand;
import me.primaryuan.carpet.command.PatNodCommand;
import me.primaryuan.carpet.command.RidingCommand;
import me.primaryuan.carpet.command.ScaleCommand;
import me.primaryuan.carpet.command.TextCommand;
import me.primaryuan.carpet.command.TimerCommand;
import me.primaryuan.carpet.command.TppCommand;
import me.primaryuan.carpet.command.TptoCommand;
import me.primaryuan.carpet.command.PlayerReplayCommand;
import me.primaryuan.carpet.command.PlayerScriptCommand;
import me.primaryuan.carpet.replay.ReplayLifecycle;
import me.primaryuan.carpet.handler.clickThrough.ClickThroughHandler;
import me.primaryuan.carpet.handler.chatPunishment.ChatPunishmentManager;
import me.primaryuan.carpet.handler.countdown.CountdownManager;
import me.primaryuan.carpet.handler.fakegames.FakeGameManager;
import me.primaryuan.carpet.handler.fakegames.FakeGameResults;
import me.primaryuan.carpet.handler.fakegames.FakeGameSettings;
import me.primaryuan.carpet.handler.entitiesRidingPlayers.EntitiesRidingPlayersHandler;
import me.primaryuan.carpet.handler.patPatPlayers.PatPatPlayersHandler;
import me.primaryuan.carpet.handler.peacefulPlayers.PvpManager;
import me.primaryuan.carpet.handler.playerHead.HeadAnvilHandler;
import me.primaryuan.carpet.handler.playerHeadSkin.PlayerHeadSkinHandler;
import me.primaryuan.carpet.handler.textAnimation.TextAnimationHandler;
import me.primaryuan.carpet.handler.whoCalledMe.WhoCalledMeHandler;
import me.primaryuan.carpet.config.CommandRuleMigration;
import me.primaryuan.carpet.magicbrush.MagicBrushManager;
import me.primaryuan.carpet.magicbrush.MagicBrushServices;
import me.primaryuan.carpet.util.FakePlayerSessionManager;
import me.primaryuan.carpet.util.MixinSanityCheck;
import me.primaryuan.carpet.util.SendtoLinkManager;
//#if MC < 12111
//$$ import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
//#endif
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionResult;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class CarpetPrimaryuanServer implements CarpetExtension {
    private static final CarpetPrimaryuanServer INSTANCE = new CarpetPrimaryuanServer();
    private static MinecraftServer CURRENT_SERVER;
    public static final String shortName = "pry";
    public static final String name = CarpetPrimaryuanMod.getModId();
    public static final String fancyName = "Carpet Primaryuan";
    public static final Logger LOGGER = LogManager.getLogger(fancyName);

    /**
     * 控制命令可见性的规则名集合（规则名 = Settings 字段名）。
     * 这些规则变更时需要刷新玩家命令树，使命令"不开启则不显示"立即生效。
     */
    private static final Set<String> COMMAND_VISIBILITY_RULES = Set.of(
            "pryPanel",                       // /pry /pry docx
            "fakePlayerTpp",                  // /tpp /tppset
            "playerHat",                      // /hat
            "ridingPlayers",                  // /riding
            "pickupPlayers",                  // /picking
            "fakePlayerDropAll",   // /player <name> dropall
            "fakePlayerSendto",               // /player <name> sendto
            "fakePlayerBrain",                // /player <name> brain
            "playerScale",                    // /scale
            "patPatPlayers",                  // /patnod
            "peacefulPlayers",                // /pvp
            "chatPunishment",                 // /chatpunish
            "textAnimation",                  // /text
            "serverTransfer",                 // /tpto /tptoset
            "fakeGames",                      // /fg /fakegame
            "playerReplay",                   // /playereplay /playerrecord
            "fakePlayerScript",               // /playerscript /playerrecord
            "universalHead",                  // /playerhead
            "magicBrush",                     // /magicbrush
            "countdown",                      // /timer /countdown
            "fakePlayerClones"                // /fakeclone
    );

    @Override
    public String version() {
        return name;
    }

    public static CarpetPrimaryuanServer getInstance() {
        return INSTANCE;
    }

    public static MinecraftServer currentServer() {
        return CURRENT_SERVER;
    }

    public static void init() {
        CarpetServer.manageExtension(INSTANCE);
    }

    @Override
    public void onGameStarted() {
        // 停服加固：先把模组全部类预读进内存，运行期 JAR 被覆盖也不影响优雅停服
        me.primaryuan.carpet.util.SelfClassPreloader.preloadOwnClasses();
        LOGGER.info(fancyName + " " + CarpetPrimaryuanMod.getVersion() + " loaded");
        // 规则注册走 carpet 官方注解解析（carpet.api.settings.Rule），挂默认
        // settingsManager：命令为 /carpet，持久值随存档写入 carpet.conf
        CarpetServer.settingsManager.parseSettingsClass(CarpetPrimaryuanSettings.class);
        TppCommand.register();
        HatCommand.register();
        HeadCommand.register();
        RidingCommand.register();
        ScaleCommand.register();
        PvpCommand.register();
        PatNodCommand.register();
        TextCommand.register();
        TimerCommand.register();
        CountdownCommand.register();
        FgCommand.register();
        TptoCommand.register();
        ChatPunishmentCommand.register();
        // 同 UUID 假人分身
        FakeCloneCommand.register();
        me.primaryuan.carpet.clones.CloneSnapshotManager.init();
        PlayerReplayCommand.register();
        PlayerScriptCommand.register();
        MagicBrushCommand.register();
        PryCommand.register();
        // 神笔马良：停服前尽早提交活动笔（在存档覆盖前）
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> MagicBrushServices.onServerStopping(server));

        // 和平的玩家（pvp）：加载持久化状态、注册 PVP 伤害拦截与玩家加入登记
        PvpManager.init();

        // 骑乘/捡起许可表的下线清理兜底扫描（假人在默认配置下不触发 DISCONNECT）
        EntitiesRidingPlayersHandler.init();

        // 摸摸头：过期冷却条目的周期清理
        PatPatPlayersHandler.init();

        // 谁在叫我：注册聊天监听（聊天中出现其他玩家名字时提示音+title 点名）
        WhoCalledMeHandler.init();

        // 聊天惩罚：注册禁言广播拦截；文本改写走公共聊天回调 Mixin
        ChatPunishmentManager.init();

        // 米塔字幕：孤儿实体清扫（启动）与停服清理
        TextAnimationHandler.init();

        // 通用倒计时：停服清理与玩家加入/退出观众维护（规则关闭清理走规则观察者）
        CountdownManager.get().init();

        // 假游戏（/fg）：停服清理与玩家掉线退出（规则关闭清理走规则观察者）
        FakeGameManager.get().init();

        // 假人背包链接（sendto）：初始化 tick 转移调度、假人下线清理与服务器停止清空监听
        SendtoLinkManager.init();

        // 假人脑子（brain）：初始化会话周期扫描与停服清理
        // （跨维度不在此处重挂——由 MobFields 检测维度变化重建寻路器并作废旧路径）
        BrainManager.init();

        // 假人战斗队伍（brain team）：停服清空运行期队伍（跨重启不持久化）
        BrainTeams.init();

        // 玩家头部皮肤：头颅变化检测、皮肤还原与异步会话清理
        PlayerHeadSkinHandler.init();

        // 通用头颅：铁砧换肤防抖、异步查询缓存与停服清理
        HeadAnvilHandler.init();

        // 玩家回放/假人脚本：tick 与生命周期锚点
        ReplayLifecycle.init();

        // require=0 注入点自检：规则开启但注入被静默跳过时以 error 点名（MixinSanityCheck）
        MixinSanityCheck.init();

        // 不按规则门控：onLogOut 除骑乘下车外还清理骑乘/捡起两张许可表，
        // 只开 pickupPlayers 的服务器同样需要下线清理，否则同名重进继承旧许可
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            EntitiesRidingPlayersHandler.onLogOut(handler.player);
            MagicBrushManager.onLogOut(handler.player);
        });

        // 穿透点击：右键墙告示牌/挂墙木牌/墙横幅直接打开背后容器（展示框/画在下方 UseEntityCallback 内）
        UseBlockCallback.EVENT.register(ClickThroughHandler::useBlock);

        UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            // 穿透点击最先处理：展示框/发光展示框/画命中且背后有容器时消费交互（打开背后容器），
            // 原版旋转/放置不再走、其余监听短路；PASS 时自然落到骑乘/摸摸头（目标类型互斥）
            if (CarpetPrimaryuanSettings.clickThrough) {
                InteractionResult clickResult = ClickThroughHandler.useEntity(player, level, hand, entity, hitResult);
                if (clickResult != InteractionResult.PASS) {
                    return clickResult;
                }
            }

            if (CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.ridingPlayers) || CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.pickupPlayers)) {
                InteractionResult rideResult =
                        EntitiesRidingPlayersHandler.rideOrPickUp(player, entity, level, hand, hitResult);
                // 仅在真正处理了交互（非 PASS）时短路；PASS 必须放行，
                // 否则任一规则开启时后续监听（摸摸头）永远不可达
                if (rideResult != InteractionResult.PASS) {
                    return rideResult;
                }
            }

            // 摸摸头最后处理：只做效果、恒不消费交互（火后不管），原版行为与其它模组的
            // 同名事件监听不受影响；骑乘/捡起在前面已按点击部位（头/腿脚/躯干）自然分流
            PatPatPlayersHandler.patPlayer(player, level, hand, entity, hitResult);

            return InteractionResult.PASS;
        });

        //#if MC < 12111
        //$$ // 白日做梦（1.21~1.21.10）：白天入睡检查由 fabric-entity-events-v1 的
        //$$ // ALLOW_SLEEP_TIME 钩子接管（该检查点在旧版本分别位于 Level.isDay /
        //$$ // (Server)Level.isBrightOutside，fabric 已按版本适配注入点，本模组直接
        //$$ // @Redirect 同一调用会冲突）。规则开启时返回 SUCCESS 放行白天入睡，
        //$$ // 关闭时 PASS 走原版；怪物检测等其他入睡条件不受影响。
        //$$ // 1.21.11+ 由 sleepingDuringTheDay.MixinPlayer 的 BedRule.canSleep
        //$$ // redirect 处理（fabric 在该版本段未占用此调用点）。
        //$$ EntitySleepEvents.ALLOW_SLEEP_TIME.register((player, sleepingPos, vanillaResult) ->
        //$$         CarpetPrimaryuanSettings.sleepingDuringTheDay
        //$$                 ? InteractionResult.SUCCESS
        //$$                 : InteractionResult.PASS);
        //#endif

        // 规则变更时刷新命令树，使所有受控命令的可见性立即随对应规则切换
        CarpetServer.settingsManager.registerRuleObserver((source, changedRule, userInput) -> {
            if (source != null && COMMAND_VISIBILITY_RULES.contains(changedRule.name())) {
                CommandHelper.notifyPlayersCommandsChanged(source.getServer());
            }
            if (changedRule.name().equals("playerReplay") && !CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.playerReplay)) {
                ReplayLifecycle.onPlayerReplayDisabled();
            }
            if (changedRule.name().equals("fakePlayerScript") && !CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.fakePlayerScript)) {
                ReplayLifecycle.onFakePlayerScriptDisabled();
            }
            if (changedRule.name().equals("countdown")) {
                // 关闭时清理当前计时会话。
                CountdownManager.onRuleChanged();
            }
            if (changedRule.name().equals("fakeGames")) {
                // 规则关闭时安全结束进行中的游戏并清空状态
                FakeGameManager.onRuleChanged();
            }
            if (changedRule.name().equals("universalHead")) {
                // 关闭时作废未完成的发放与铁砧换肤请求，并恢复普通改名结果
                HeadAnvilHandler.onRuleChanged();
                HeadCommand.onRuleChanged();
            }
            if (changedRule.name().equals("textAnimation")) {
                TextAnimationHandler.onRuleChanged();
            }
            if (changedRule.name().equals("fakePlayerTpp")) {
                FakePlayerSessionManager.onRuleChanged();
            }
            if (source != null) {
                MinecraftServer server = source.getServer();
                if (changedRule.name().equals("playerScale") && !CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.playerScale)) {
                    ScaleCommand.onRuleDisabled(server);
                }
                if (changedRule.name().equals("ridingPlayers") && !CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.ridingPlayers)) {
                    EntitiesRidingPlayersHandler.onRuleDisabled(server, EntitiesRidingPlayersHandler.Permission.RIDE);
                }
                if (changedRule.name().equals("pickupPlayers") && !CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.pickupPlayers)) {
                    EntitiesRidingPlayersHandler.onRuleDisabled(server, EntitiesRidingPlayersHandler.Permission.PICKUP);
                }
            }
            MixinSanityCheck.onRuleChanged(changedRule.name());
        });
    }

    @Override
    public void onServerLoaded(MinecraftServer server) {
        CURRENT_SERVER = server;
        CommandRuleMigration.run(server, CarpetServer.settingsManager);
        ScaleCommand.onServerLoaded(server);
        // 存档级数据加载：此时 carpet 已读入存档 carpet.conf（attachServer 先于扩展
        // 回调）、getWorldPath 可用；单人多次进出世界各自加载、互不残留
        MagicBrushServices.onServerLoaded(server);
        TppConfigManager.onServerLoaded(server);
        TptoConfigManager.onServerLoaded(server);
        PvpManager.onServerLoaded(server);
        PatPatPlayersHandler.onServerLoaded(server);
        ChatPunishmentManager.onServerLoaded(server);
        FakeGameSettings.onServerLoaded(server);
        FakeGameResults.onServerLoaded(server);
        me.primaryuan.carpet.handler.fakegames.FakeGamePreferences.onServerLoaded(server);
    }

    @Override
    public void onServerClosed(MinecraftServer server) {
        // 停服收尾逐个隔离（ShutdownGuard）：一步失败只记日志，不影响世界保存与后续收尾
        me.primaryuan.carpet.util.ShutdownGuard.run("JAR 替换检测", me.primaryuan.carpet.util.SelfClassPreloader::warnIfJarReplaced);
        // 存档级内存态清空：单人切换世界不残留上一世界数据
        me.primaryuan.carpet.util.ShutdownGuard.run("当前服务器引用", () -> CURRENT_SERVER = null);
        me.primaryuan.carpet.util.ShutdownGuard.run("珍珠站配置", TppConfigManager::onServerClosed);
        me.primaryuan.carpet.util.ShutdownGuard.run("跨服列表", TptoConfigManager::onServerClosed);
        me.primaryuan.carpet.util.ShutdownGuard.run("PVP 状态", PvpManager::onServerClosed);
        me.primaryuan.carpet.util.ShutdownGuard.run("骑乘状态", EntitiesRidingPlayersHandler::onServerClosed);
        me.primaryuan.carpet.util.ShutdownGuard.run("玩家缩放状态", ScaleCommand::onServerClosed);
        me.primaryuan.carpet.util.ShutdownGuard.run("摸摸头状态", PatPatPlayersHandler::onServerClosed);
        me.primaryuan.carpet.util.ShutdownGuard.run("聊天惩罚状态", ChatPunishmentManager::onServerClosed);
        me.primaryuan.carpet.util.ShutdownGuard.run("假游戏设置", FakeGameSettings::onServerClosed);
        me.primaryuan.carpet.util.ShutdownGuard.run("假游戏战绩", FakeGameResults::onServerClosed);
        me.primaryuan.carpet.util.ShutdownGuard.run("假游戏偏好",
                () -> me.primaryuan.carpet.handler.fakegames.FakeGamePreferences.onServerClosed());
        // 通用头颅：清理未完成的异步发放请求，不跨世界残留
        me.primaryuan.carpet.util.ShutdownGuard.run("头颅发放请求", HeadCommand::onServerClosed);
        // 分身注册表/显示 UUID/退出上下文/允许名单全部随本次服务端会话结束
        me.primaryuan.carpet.util.ShutdownGuard.run("分身显示 UUID",
                me.primaryuan.carpet.clones.CloneDisplayIds::clear);
        me.primaryuan.carpet.util.ShutdownGuard.run("分身实例注册表",
                me.primaryuan.carpet.clones.CloneInstanceRegistry::clear);
        me.primaryuan.carpet.util.ShutdownGuard.run("分身组注册表",
                me.primaryuan.carpet.clones.CloneGroupRegistry::clear);
        me.primaryuan.carpet.util.ShutdownGuard.run("分身允许名单",
                me.primaryuan.carpet.clones.CloneAllowlist::clear);
        me.primaryuan.carpet.util.ShutdownGuard.run("神笔马良收尾", () -> MagicBrushServices.onServerClosed(server));
    }

    @Override
    public void onTick(MinecraftServer server) {
        FakeGameResults.tick(server);
        // 神笔马良：会话采样与可见性（END_SERVER_TICK 不适用于 Carpet 扩展回调，
        // 但 onTick 在 carpet 的 tick 钩子中被调用，玩家移动已完成）；
        // 笔尖定位读当前 eye/view，时序见 BrushSession.tick
        MagicBrushManager.tick(server, CarpetPrimaryuanSettings.isEnabled(CarpetPrimaryuanSettings.magicBrush));
    }

    /** 语言翻译缓存：canHasTranslations 会被反复调用，按语言缓存解析结果 */
    private static final Map<String, Map<String, String>> TRANSLATION_CACHE = new ConcurrentHashMap<>();

    @Override
    public Map<String, String> canHasTranslations(String lang) {
        return TRANSLATION_CACHE.computeIfAbsent(lang.toLowerCase(), this::loadTranslations);
    }

    private Map<String, String> loadTranslations(String lang) {
        Map<String, String> translations = Maps.newHashMap();
        String langFile = "/assets/" + CarpetPrimaryuanMod.getModId() + "/lang/" + lang.toLowerCase() + ".json";
        try (InputStream is = CarpetPrimaryuanServer.class.getResourceAsStream(langFile)) {
            if (is == null) {
                return translations;
            }
            String content = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            JsonObject json = JsonParser.parseString(content).getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
                translations.put(entry.getKey(), entry.getValue().getAsString());
            }
        } catch (Exception e) {
            LOGGER.debug("No translation found for language: " + lang);
        }
        return translations;
    }
}
