# Carpet-PRY-Addition

[![License](https://img.shields.io/badge/license-LGPL--3.0-blue)](https://choosealicense.com/licenses/lgpl-3.0/)
[![Modrinth](https://img.shields.io/modrinth/dt/carpet-pry-addition?color=00AF5C&label=Modrinth%20downloads&logo=modrinth)](https://modrinth.com/mod/carpet-pry-addition)
[![CurseForge](https://img.shields.io/curseforge/dt/1619008?logo=curseforge&label=CurseForge%20downloads&color=f16436)](https://www.curseforge.com/minecraft/mc-mods/carpet-pry-addition)
[![MC Versions](https://img.shields.io/badge/MC-1.21%20~%2026.3-blue)](https://github.com/brokeyuan/Carpet-PRY-Addition)
[![Github](https://img.shields.io/github/downloads/brokeyuan/Carpet-PRY-Addition/total?color=161616&label=Github%20downloads&logo=github)](https://github.com/brokeyuan/Carpet-PRY-Addition/releases)
[![QQGroup:450108190](https://img.shields.io/badge/Chat-QQGroup-12B7F5?style=flat&logo=qq&logoColor=white)](https://qm.qq.com/q/Ez582Z5P0c)

**中文** | [English](README_en.md)

## 简介

**Carpet-PRY-Addition** 是一个基于 [Fabric Carpet](https://github.com/gnembon/fabric-carpet) 的服务端扩展模组，主要为 PRY 服务器（Primaryuan Server）开发，在客户端安装时能增加使用体验。新增 **43 条**主规则（另含 2 项配套规则）和 **22 个**根命令（另含 /fg 别名及 /player 子命令扩展），涵盖假人管理增强、玩家缩放、服务器管理、模组兼容性修复、功能移植、玩家交互和生存特性扩展。

服务端功能默认关闭，客户端的 `ridingPlayersClientInteract` 默认开启。启用所需规则和 `pryPanel` 后，输入 `/pry` 打开总面板。计时器和神笔马良也可直接用 `/timer` 和 `/magicbrush` 打开。

## 文档

- [规则](docs/rules.md) | [Rules](docs/rules_en.md)
- [命令](docs/commands.md) | [Commands](docs/commands_en.md)

## 下载

- [GitHub Release](https://github.com/brokeyuan/Carpet-PRY-Addition/releases/latest)
- [Modrinth](https://modrinth.com/mod/carpet-pry-addition)
- [CurseForge](https://www.curseforge.com/minecraft/mc-mods/carpet-pry-addition)

## 安装

1. 确保服务器已安装 **Fabric Loader >= 0.16.0**
2. 安装必需前置：**[Fabric Carpet](https://modrinth.com/mod/carpet)** + **[Fabric API](https://fabricmc.net/)**
3. 可选前置：[skinrestorer](https://modrinth.com/mod/skinrestorer)（仅假人皮肤功能需要）
4. 将 mod JAR 文件放入服务器的 `mods/` 文件夹
5. 本模组为**服务端模组**，玩家无需安装；客户端可选安装，提供两项客户端功能——`ridingPlayersClientInteract`（头上有乘客时仍可交互）与玩家缩放的视野（FOV）补偿
6. 使用 `/carpet` 按需开启服务端功能。带指令的规则可直接选择 OP 等级

## 配置存储

- 规则值随存档存于 `<存档>/carpet.conf`（carpet 原生），含规则里的指令权限
- `/tppset` 站点、`/pvp` 和平名单、`/patnod` 偏好随存档存于 `<存档>/carpet-pry-addition/`，旧版 `config/carpet-pry-*.json` 首次启动自动迁移
- `serverTransfer` 服务器列表跟随服务器，存于 `config/carpet-pry-addition/tpto.json`
- JSON 配置带格式版本。珍珠站、画作和战绩跟随存档，跨服列表跟随服务端。

## 依赖

| 名称 | 类型 | 链接 |
|------|------|------|
| Carpet | 必须 | [Modrinth](https://modrinth.com/mod/carpet) · [MC百科](https://www.mcmod.cn/class/2361.html) |
| Fabric API | 必须 | [官方](https://fabricmc.net/) · [MC百科](https://www.mcmod.cn/class/3124.html) |
| skinrestorer | 可选 | [Modrinth](https://modrinth.com/mod/skinrestorer) |

## 版本支持

| 游戏版本 | 开发状态 |
|----------|----------|
| 1.21 | 维护中 |
| 1.21.1 | 维护中 |
| 1.21.3 | 维护中 |
| 1.21.4 | 维护中 |
| 1.21.5 | 维护中 |
| 1.21.8 | 维护中 |
| 1.21.10 | 维护中 |
| 1.21.11（主版本） | 维护中 |
| 26.1.2 | 维护中 |
| 26.2 | 维护中 |
| 26.3 | 维护中 |

## 主要功能特性

### 漏洞修复

- `fixXaeroLib`：修复 Xaero 地图 + LuckPerms 导致假人数据丢失的问题
- `fixBlueMap`：修复假人不触发 Fabric API 连接事件导致 BlueMap 等模组追踪异常
- `fixEndCrystalSync`：修复活塞推动末地水晶后客户端位置不同步的问题
- `fixStandingOnAir`：修复 26.3 站空恢复时误发脚下方块，并取消站空 INFO 日志

### 移植规则

- `fakePlayerNameSuggestions`：自定义 `/player` 命令的补全建议（移植自 Ivan-Carpet-Addition）
- `unicodeArgumentsSupport`：允许命令参数使用非 ASCII 字符，可召唤中文名假人（移植自 YACA）

### 假人增强

- `fakePlayerTpp`：假人珍珠传送站，附 `/tpp` / `/tppset` 命令，支持内部名补全显示名
- `fakePlayerSkinMode` / `fakePlayerSkinSet`：假人皮肤模式（默认 / 召唤时 / 统一皮肤）与统一皮肤玩家名；皮肤就绪时在出生前应用，解析中可能短暂显示默认皮肤，不影响真人
- `fakePlayerDropAll`：`/player dropall` 按设定节奏持续丢出假人背包物品
- `fakePlayerSendto`：`/player sendto` 建立假人间单向背包物品流

- `fakePlayerBrain`：`/player <name> brain` 为假人注入 24 种原版生物式 AI（僵尸/骷髅/猪灵/狼/末影人/村民农民/悦灵/狐狸/女巫/铜傀儡…），纯服务端、零额外实体；支持中文名、`keep` 在本次服务器运行内重上保持与名牌后缀着色；`brain team` 战斗队伍实现跨模式敌我分组
- `fakePlayerClones`：同 UUID 假人分身——多个真正的 Carpet 假人共享同一身份与皮肤同时在线，独立位置/Entity ID、整组槽位级共享背包（原地消耗不复制）、真实区块加载；spawn 增量 / kill 全组退出 / rejoin 跨重启恢复，真人登录保护

- `playerReplay`：通过 `/playerrecord` 录制自己或受邀玩家，通过 `/playereplay` 召唤幻影按共同时间轴重演。支持准备页选人、管理员直接录制、公开/私有访问与独立观看实例；幻影纯数据包、不改动世界；停服保存并结束，崩溃只恢复最近检查点
- `fakePlayerScript`：从录像中选择参与者，把其操作交给自动召唤的 Carpet 假人重演（不复制结果、不寻路、轮内不纠偏）；离线空档顺接、片段边界重建基线；自动下线、次数/无限循环、轮间回起点；1.21/1.21.1 仅骑乘输入需 force

### 玩家缩放

- `playerScale`：为玩家注册 `minecraft:scale` 属性，`/scale set|reset|info` 调整体型，含 FOV 补偿（需客户端安装）
- `playerScaleMin` / `playerScaleMax`：`/scale set` 的软边界
- `playerScalePhysics`：物理随体型联动（平缓 / 平缓+小体型保底 / 严格等比），重力 √scale
- `playerScaleLinkedEntities`：玩家用物品直接生成的生物实体继承玩家体型

### 玩家交互

- `ridingPlayers` / `pickupPlayers`：主手持不死图腾右键其他玩家——点头部骑到对方头上 / 点腿脚把对方捡起骑到自己头上（点躯干无反应，假人不参与）
- `ridingPlayersStackLimit`：骑乘与捡起共用的堆叠人数上限
- `ridingPlayersAutoDismount`：游戏模式变更时乘客自动下车
- `ridingPlayersClientInteract`：头上有乘客时仍可交互方块/实体（需客户端安装）
- `peacefulPlayers`：`/pvp` 按玩家开关 PVP，`@a` 为全服总开关
- `patPatPlayers`：右键真人玩家头部产生爱心、轻响与短暂蹲起（`true` 随手摸，`sneak` 潜行摸）；`/patnod off` 可拒绝被摸
- `whoCalledMe`：聊天点名时用提示音与标题提醒，自己提到自己也生效；`mention` 仅匹配 @名字。`whoCalledMeSound` 与 `whoCalledMeHighlight` 控制音效和颜色
- `chatPunishment`：`/chatpunish` 聊天惩罚——禁言/胶带/猫娘/呆子/屏蔽词/村民/结巴/反转八种模式（每玩家一种，支持限时），按 UUID 与真实时间持久化，只改写公共聊天显示，不影响命令与私聊
- `clickThrough`：右键墙告示牌/挂墙木牌/展示框/画等直接打开背后贴挂的容器（潜行保持原版交互）

### 生存功能

- `sleepingDuringTheDay`：白天睡觉，睡醒切换至夜晚
- `playerHat`：`/hat` 或主手对空气右键整组换帽；右键入口排除工具、功能物品和副手非空，头部已有正常头盔、海龟壳或不死图腾时右键不触发（/hat 不受限），保留头部图腾保护
- `playerHeadSkin`：真人与假人戴玩家头颅切换全身皮肤，摘下恢复原皮肤，纯服务端
- `betterSnowball`：雪球对玩家造成击退与伤害
- `invisibleInTallGrass`：头部位于高草丛时自动隐身
- `moreEndCrystalTypes`：允许把末地水晶放在哭泣的黑曜石上（`invulnerable` 放出无敌水晶）
- `textAnimation`：`/text @a|玩家名 <文本>` 播放米塔字幕，原版客户端可用；前 12 名接收者显示实体字幕，其余使用 actionbar 打字机
- `countdown`：`/timer down 60s` 倒计时、`/timer up` 正计时，统一暂停/恢复/停止与四种展示位置、三档效果；旧 /countdown 语法保留兼容，默认关闭
- `fakeGames`：`/fg` 小游戏（草地是岩浆、123木头人、鬼抓人、热土豆、射击、鞘翅、贪吃蛇等十六种），纯服务端虚拟判定，失败只是虚拟图腾淘汰，不改世界不清背包；创建/调整/开始权限分开并可管理员在线接管，准备页与开局共用检查，结束后可续局；`/fg goal` 仅发起者或管理员可在本局区域内设置
- `magicBrush`：`/magicbrush on|off|pen|color|width|depth|smooth|undo|redo|clear` 绘制立体笔触，笔尖贴第一个碰撞方块表面、同平面画过砖缝、出墙自动续笔，副手非空时优先、否则主手物品决定外观（染料定色/方块即材质/物品条痕），自由移动转视角，F 落笔/抬笔，抬笔时潜行+F/滚轮调参，管理员 `admin clear` 按玩家/维度/全局清画，画作持久化；共线固定段显示层合并，显示缓存 4096，按距离分批回收

### 服务器管理

- `serverTransfer`：`/tpto` 支持地址、展示名、标识与拼音前缀补全，点击展示名即以本人身份转移；`/tptoset` 以地址为主键，`display` 设展示名、`alias`/`unalias` 管理多个标识；目标服需开启 `accepts-transfers=true`

## 致谢

- **BlueMap 修复** — 参考 [fabric-carpet PR #2142](https://github.com/gnembon/fabric-carpet/pull/2142)
- **XaeroLib 修复** — 感谢 [Wzp-2008](https://github.com/Wzp-2008) 在 [LuckPerms #4232](https://github.com/LuckPerms/LuckPerms/issues/4232) 提供的补丁方案
- **假人名称建议（fakePlayerNameSuggestions）** — 移植自 [Ivan-Carpet-Addition](https://github.com/Ivan-1F/Ivan-Carpet-Addition)
- **白日做梦（sleepingDuringTheDay）** — 参考 [plusls-carpet-addition](https://github.com/Nyan-Work/plusls-carpet-addition) (PCA)
- **Unicode 参数支持（unicodeArgumentsSupport）** — 移植自 [YetAnotherCarpetAddition](https://github.com/hotpad100c/yetanothercarpetaddition) (YACA)
- 感谢 [Liuyue_awa](https://github.com/liuyuexiaoyu1) 及其项目 [Carpet-Igny-Addition](https://github.com/liuyuexiaoyu1/Carpet-Igny-Addition)
- **跨服传送拼音补全** — 使用 [pinyin4j](https://github.com/belerweb/pinyin4j)（BSD 许可）
- 基于 [fabric-carpet](https://github.com/gnembon/fabric-carpet) 构建
