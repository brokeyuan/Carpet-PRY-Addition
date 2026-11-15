package me.primaryuan.carpet;

import carpet.api.settings.Rule;
import carpet.api.settings.RuleCategory;

import static carpet.api.settings.RuleCategory.*;

public class CarpetPrimaryuanSettings {
    public static final String PRIMARYUAN = "PRIMARYUAN";
    public static final String BOT = "BOT";
    public static final String PORTING = "PORTING";
    public static final String COMMAND = "COMMAND";
    public static final String BUGFIX = "BUGFIX";

    public static boolean isEnabled(String value) {
        return !"false".equals(value);
    }

    @Rule(
            categories = {PRIMARYUAN, BOT, COMMAND, RuleCategory.COMMAND}
    )
    public static String fakePlayerTpp = "false";

    // 玩家回放：录制行为并召唤纯数据包幻影按轨迹重演，不参与真实世界模拟
    @Rule(
            categories = {PRIMARYUAN, COMMAND, RuleCategory.COMMAND}
    )
    public static String playerReplay = "false";

    // 假人脚本：把录制的操作时间轴交给 Carpet 假人重演操作（不重现结果）
    @Rule(
            categories = {PRIMARYUAN, BOT, COMMAND, RuleCategory.COMMAND}
    )
    public static String fakePlayerScript = "false";

    // 假人名补全建议列表（逗号分隔），空 = 关闭（保持 Carpet 原版建议）
    @Rule(
            options = {"Steve,Alex", "Pry,hsds", "Pry,hsds,Firework,Food", ""},
            strict = false,
            categories = {PRIMARYUAN, BOT}
    )
    public static String fakePlayerNameSuggestions = "";

    @Rule(
            options = {"default", "summon", "same_skin"},
            strict = false,
            categories = {PRIMARYUAN, BOT}
    )
    public static String fakePlayerSkinMode = "default";

    @Rule(
            options = {"Brokeyuan", "hsds", ""},
            strict = false,
            categories = {PRIMARYUAN, BOT}
    )
    public static String fakePlayerSkinSet = "Brokeyuan";

    @Rule(
            categories = {PRIMARYUAN, BUGFIX}
    )
    public static boolean fixXaeroLib = false;

    @Rule(
            categories = {PRIMARYUAN, BUGFIX}
    )
    public static boolean fixBlueMap = false;

    @Rule(
            categories = {PRIMARYUAN, SURVIVAL, FEATURE}
    )
    public static boolean invisibleInTallGrass = false;

    @Rule(
            categories = {PRIMARYUAN, SURVIVAL, COMMAND, RuleCategory.COMMAND}
    )
    public static String playerHat = "false";

    @Rule(
            categories = {PRIMARYUAN, SURVIVAL, FEATURE}
    )
    public static boolean playerHeadSkin = false;

    // 通用头颅：管理员用 /playerhead 发放，优先使用指定玩家皮肤，取不到时回退
    // Brokeyuan 皮肤或空白头颅；铁砧改名可再次换肤，佩戴换肤仍由 playerHeadSkin 决定
    @Rule(
            categories = {PRIMARYUAN, SURVIVAL, FEATURE, COMMAND, RuleCategory.COMMAND}
    )
    public static String universalHead = "false";

    @Rule(
            categories = {PRIMARYUAN, SURVIVAL, FEATURE, RuleCategory.COMMAND}
    )
    public static String ridingPlayers = "false";

    @Rule(
            categories = {PRIMARYUAN, SURVIVAL, FEATURE, RuleCategory.COMMAND}
    )
    public static String pickupPlayers = "false";

    @Rule(
            categories = {PRIMARYUAN, SURVIVAL, FEATURE}
    )
    public static boolean betterSnowball = false;

    @Rule(
            options = {"16", "32"},
            strict = false,
            categories = {PRIMARYUAN, SURVIVAL, FEATURE}
    )
    public static int ridingPlayersStackLimit = 16;

    @Rule(
            categories = {PRIMARYUAN, SURVIVAL, FEATURE}
    )
    public static boolean ridingPlayersAutoDismount = false;

    @Rule(
            categories = {PRIMARYUAN, SURVIVAL, FEATURE, CLIENT}
    )
    public static boolean ridingPlayersClientInteract = true;

    @Rule(
            categories = {PRIMARYUAN, PORTING, SURVIVAL}
    )
    public static boolean sleepingDuringTheDay = false;

    @Rule(
            categories = {PRIMARYUAN, PORTING}
    )
    public static boolean unicodeArgumentsSupport = false;

    @Rule(
            categories = {PRIMARYUAN, BOT, COMMAND, RuleCategory.COMMAND}
    )
    public static String fakePlayerDropAll = "false";

    // 控制假人物品流链接功能（/player <name> sendto <target>）及其命令的可用性，默认关闭
    @Rule(
            categories = {PRIMARYUAN, BOT, COMMAND, RuleCategory.COMMAND}
    )
    public static String fakePlayerSendto = "false";

    // 假人脑子：为假人注入原版生物 AI（/player <name> brain
    // <zombie|skeleton|irongolem|spider|wolf|villager|off>），策略模式按假人切换
    // 不同"大脑"，纯服务端实现、零额外实体、零凭空造物，客户端无需安装任何模组
    @Rule(
            categories = {PRIMARYUAN, BOT, COMMAND, RuleCategory.COMMAND}
    )
    public static String fakePlayerBrain = "false";

    // 同 UUID 假人分身：多个真正的 Carpet 假人共享同一 UUID/GameProfile，
    // 分身拥有独立位置、EntityId 和连接，整组共享背包。
    @Rule(
            categories = {PRIMARYUAN, BOT, RuleCategory.COMMAND},
            validators = {me.primaryuan.carpet.clones.FakePlayerClonesValidator.class}
    )
    public static String fakePlayerClones = "false";

    @Rule(
            options = {"true", "false", "ops", "0", "1", "2", "3", "4", "self", "everyone"},
            categories = {PRIMARYUAN, SURVIVAL, FEATURE, COMMAND}
    )
    public static String playerScale = "false";

    @Rule(
            options = {"0.1", "0.01", "0.25", "0.5"},
            strict = false,
            categories = {PRIMARYUAN, SURVIVAL, COMMAND}
    )
    public static double playerScaleMin = 0.1;

    @Rule(
            options = {"1.5", "2.0", "5.0", "10.0", "16.0"},
            strict = false,
            categories = {PRIMARYUAN, SURVIVAL, COMMAND}
    )
    public static double playerScaleMax = 1.5;

    @Rule(
            options = {"true", "false", "safety", "strict"},
            strict = false,
            categories = {PRIMARYUAN, SURVIVAL, FEATURE}
    )
    public static String playerScalePhysics = "false";

    @Rule(
            categories = {PRIMARYUAN, SURVIVAL, FEATURE}
    )
    public static boolean playerScaleLinkedEntities = false;

    // 和平的玩家：启用 /pvp 指令，按玩家开关 PVP
    @Rule(
            options = {"true", "false", "ops", "0", "1", "2", "3", "4", "self", "everyone"},
            categories = {PRIMARYUAN, SURVIVAL, COMMAND}
    )
    public static String peacefulPlayers = "false";

    // 更多种类的末地水晶：允许把末地水晶放在哭泣的黑曜石上（invulnerable=放出的为无敌水晶）
    @Rule(
            options = {"true", "false", "invulnerable"},
            strict = false,
            categories = {PRIMARYUAN, SURVIVAL, FEATURE}
    )
    public static String moreEndCrystalTypes = "false";

    // 修复活塞推动末地水晶后客户端位置不同步
    @Rule(
            categories = {PRIMARYUAN, BUGFIX}
    )
    public static boolean fixEndCrystalSync = false;

    // 修复 26.3 方块重发时序，并取消站空 INFO 日志
    // （回移植 26.4 Snapshot 1 官方修复，仅 26.3 生效）
    @Rule(
            categories = {PRIMARYUAN, BUGFIX}
    )
    public static boolean fixStandingOnAir = false;

    // 摸摸头：右键其他玩家的头部摸摸头（爱心粒子+轻响+被摸提示），纯服务端实现；
    // 不要求空手、恒不消费交互（火后不管，原版行为不受影响）
    @Rule(
            options = {"true", "false", "ops", "0", "1", "2", "3", "4", "sneak"},
            categories = {PRIMARYUAN, SURVIVAL, FEATURE, COMMAND}
    )
    public static String patPatPlayers = "false";

    // 谁在叫我：聊天里出现玩家名字时提醒被点名者（连响三声+title）；
    // true=子串匹配（最长名优先），mention=仅 @名字 触发
    @Rule(
            options = {"true", "false", "mention"},
            strict = false,
            categories = {PRIMARYUAN, SURVIVAL, FEATURE}
    )
    public static String whoCalledMe = "false";

    // 谁在叫我提示音（三连叮结构不变，title 与聊天高亮不受影响）；false=无音效，
    // true 为旧开关兼容值等同 ding
    @Rule(
            options = {"true", "false", "ding", "levelup", "bell", "pling", "hit"},
            strict = false,
            categories = {PRIMARYUAN, SURVIVAL, FEATURE}
    )
    public static String whoCalledMeSound = "ding";

    // 谁在叫我名字高亮色（title 与聊天框一致）；false=不改变颜色，
    // rainbow=名字逐字符彩虹渐变
    @Rule(
            options = {"false", "rainbow", "gold", "yellow", "aqua", "green", "red", "blue", "light_purple",
                    "dark_aqua", "dark_green", "dark_red", "dark_blue", "dark_purple", "white",
                    "black", "gray", "dark_gray"},
            strict = false,
            categories = {PRIMARYUAN, SURVIVAL, FEATURE}
    )
    public static String whoCalledMeHighlight = "aqua";

    // 聊天惩罚：管理员经 /chatpunish 对指定玩家施加聊天限制（禁言/胶带/猫娘/
    // 呆子/屏蔽词/村民/结巴/反转，每玩家一种，支持限时）；规则关闭不改聊天、
    // 不清已存记录
    @Rule(
            categories = {PRIMARYUAN, COMMAND, FEATURE, RuleCategory.COMMAND}
    )
    public static String chatPunishment = "false";

    // 米塔字幕：/text 在执行者眼前逐字弹出对话文本，停留后整句坠落消散（米塔游戏的文字显示效果）；
    // 原版 text_display 实体逐字驱动，纯服务端实现，客户端无需安装任何模组
    @Rule(
            categories = {PRIMARYUAN, FEATURE, COMMAND, RuleCategory.COMMAND}
    )
    public static String textAnimation = "false";

    // 计时器：/timer 正计时与倒计时统一入口，四种展示位置（顶部/中央/动作栏/组合）
    // 与三档效果（简洁/标准/华丽）；旧 /countdown 语法保留兼容，共用同一会话；
    // 纯服务端数据包实现
    @Rule(
            categories = {PRIMARYUAN, COMMAND, RuleCategory.COMMAND}
    )
    public static String countdown = "false";

    // 跨服传送：提供 /tpto 与 /tptoset，玩家点击列表以本人身份走原版 transfer 协议
    // 转移到他服；目标服需在 server.properties 开启 accepts-transfers=true
    @Rule(
            categories = {PRIMARYUAN, COMMAND, RuleCategory.COMMAND}
    )
    public static String serverTransfer = "false";

    // 穿透点击：右键墙告示牌/挂墙木牌/墙横幅/展示框/画直接打开背后贴挂的容器；
    // 潜行时保持原版交互（编辑/染色告示牌、旋转展示框），背后无容器也走原版
    @Rule(
            categories = {PRIMARYUAN, SURVIVAL, FEATURE}
    )
    public static boolean clickThrough = false;

    // 假游戏：/fakegame（/fg 别名）小游戏统一入口，含主面板、准备、区域边界、
    // 排行榜与十六种玩法；纯服务端虚拟判定，失败仅虚拟图腾淘汰，不改世界方块与真实死亡
    @Rule(
            categories = {PRIMARYUAN, SURVIVAL, COMMAND, RuleCategory.COMMAND}
    )
    public static String fakeGames = "false";
    // 神笔马良：/magicbrush 在空中绘制彩色立体线条，自由移动转视角，
    // F 落笔/抬笔；纯服务端 BlockDisplay 渲染，客户端无需装模组
    @Rule(
            categories = {PRIMARYUAN, FEATURE, COMMAND, RuleCategory.COMMAND}
    )
    public static String magicBrush = "false";

    @Rule(categories = {PRIMARYUAN, COMMAND, RuleCategory.COMMAND})
    public static String pryPanel = "false";
}
