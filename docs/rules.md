# Carpet Pry Addition 规则文档

> Mod ID: `carpet-pry-addition` | 版本: `1.3.1`
>
> 共 **43 条**主规则（`whoCalledMeSound` / `whoCalledMeHighlight` 为配套规则）
>
> **提示：可以使用 `Ctrl+F` 快速查找自己想要的规则**

---

## 规则作用域

| 位置 | 保存内容 |
| --- | --- |
| `<存档>/carpet.conf` | Carpet 规则值与指令权限。使用 `/carpet setDefault` 持久化。 |
| `config/carpet-pry-addition/` | 跨服目标 `tpto.json`、假游戏服务端预设与权限 `fake-games.json`、假游戏玩家偏好 `fake-game-preferences.json`。同一服务器的存档共用。 |
| `<存档>/carpet-pry-addition/` | 珍珠站、PvP 和摸头偏好、聊天惩罚、假游戏战绩、神笔马良画布、录像及其检查点、缩放记录的有效批次（`player-scale.json`）。随存档迁移。 |
| `<存档>/playerdata/` | 假人分身快照 `<玩家名>-clones.json` 与原版玩家数据。 |

本模组的 JSON 文件带格式版本。原版 Carpet 负责读写 `carpet.conf`。

## 指令权限

带指令的功能规则默认是 `false`。同一条规则按 Carpet 顺序提供 `true`、`false`、`ops`、`0`、`1`、`2`、`3`、`4`。例如 `/carpet playerHat false` 关闭帽子功能，`true` 或 `0` 对所有玩家开放，`ops` 等同于最低等级 `2`，数字设置最低等级。要保存跨重启的修改，可用 `/carpet setDefault playerHat ops`。各指令的管理子命令仍有自己的权限检查。`playerScale`、`peacefulPlayers` 保留 `self`、`everyone`，`patPatPlayers` 保留 `sneak`。玩家回放和假人脚本共用录制入口，幻影播放使用 `playerReplay` 权限。

升级时会将旧版服务端权限合入各存档中已经启用的规则。旧版权限与特殊模式无法用同一个值表达时，优先保留权限限制。

## 快速导航

- [假人相关 (BOT)](#假人相关-bot)
  - [fakePlayerTpp - 假人珍珠站传送](#fakeplayertpp---假人珍珠站传送)
  - [fakePlayerNameSuggestions - 假人名称建议](#fakeplayernamesuggestions---假人名称建议)
  - [fakePlayerSkinMode - 假人皮肤设置](#fakeplayerskinmode---假人皮肤设置)
  - [fakePlayerSkinSet - 假人统一皮肤设置](#fakeplayerskinset---假人统一皮肤设置)
  - [fakePlayerDropAll - 假人持续清空背包](#fakeplayerdropall---假人持续清空背包)
  - [fakePlayerSendto - 假人背包链接](#fakeplayersendto---假人背包链接)
  - [fakePlayerBrain - 假人脑子](#fakeplayerbrain---假人脑子)
  - [fakePlayerClones - 同UUID假人分身](#fakeplayerclones---同uuid假人分身)
- [漏洞修复 (BUGFIX)](#漏洞修复-bugfix)
  - [fixXaeroLib - XaeroLib兼容性修复补丁](#fixxaerolib---xaerolib兼容性修复补丁)
  - [fixBlueMap - BlueMap兼容性修复补丁](#fixbluemap---bluemap兼容性修复补丁)
  - [fixEndCrystalSync - 修复末地水晶位置不同步](#fixendcrystalsync---修复末地水晶位置不同步)
  - [fixStandingOnAir - 修复站空误判](#fixstandingonair---修复站空误判)
- [移植功能 (PORTING)](#移植功能-porting)
  - [sleepingDuringTheDay - 白日做梦](#sleepingduringtheday---白日做梦)
  - [unicodeArgumentsSupport - Unicode 参数支持](#unicodeargumentssupport---unicode-参数支持)
- [玩家交互](#玩家交互)
  - [ridingPlayers - 骑乘玩家](#ridingplayers---骑乘玩家)
  - [pickupPlayers - 捡起玩家](#pickupplayers---捡起玩家)
  - [ridingPlayersStackLimit - 玩家骑乘堆叠上限](#ridingplayersstacklimit---玩家骑乘堆叠上限)
  - [ridingPlayersAutoDismount - 玩家骑乘更改模式下车](#ridingplayersautodismount---玩家骑乘更改模式下车)
  - [ridingPlayersClientInteract - 玩家骑乘时可交互（客户端）](#ridingplayersclientinteract---玩家骑乘时可交互客户端)
  - [peacefulPlayers - 和平的玩家](#peacefulplayers---和平的玩家)
  - [patPatPlayers - 摸摸头](#patpatplayers---摸摸头)
  - [whoCalledMe - 谁在叫我](#whocalledme---谁在叫我)
  - [chatPunishment - 聊天惩罚](#chatpunishment---聊天惩罚)
- [生存功能](#生存功能)
  - [playerHat - 玩家帽子](#playerhat---玩家帽子)
  - [playerHeadSkin - 玩家头部皮肤](#playerheadskin---玩家头部皮肤)
  - [universalHead - 通用头颅](#universalhead---通用头颅)
  - [betterSnowball - 更好的雪球](#bettersnowball---更好的雪球)
  - [invisibleInTallGrass - 隐身草](#invisibleintallgrass---隐身草)
  - [moreEndCrystalTypes - 更多种类的末地水晶](#moreendcrystaltypes---更多种类的末地水晶)
  - [textAnimation - 米塔字幕](#textanimation---米塔字幕)
  - [countdown - 计时器](#countdown---计时器)
  - [fakeGames - 假游戏](#fakegames---假游戏)
  - [magicBrush - 神笔马良（实验）](#magicbrush---神笔马良实验)
- [服务器管理](#服务器管理)
  - [serverTransfer - 跨服传送](#servertransfer---跨服传送)
- [玩家缩放](#玩家缩放)
  - [playerScale - 玩家随地大小变](#playerscale---玩家随地大小变)
  - [playerScaleMin - 玩家大小最小值](#playerscalemin---玩家大小最小值)
  - [playerScaleMax - 玩家大小最大值](#playerscalemax---玩家大小最大值)
  - [playerScalePhysics - 更真实的玩家大小变](#playerscalephysics---更真实的玩家大小变)
  - [playerScaleLinkedEntities - 玩家大小变联动实体](#playerscalelinkedentities---玩家大小变联动实体)

---

## 假人相关 (BOT)

### fakePlayerTpp - 假人珍珠站传送

使用假人快速使用珍珠传送站。当为true时启用/tppset设置指令和/tpp 玩家指令。`/tpp` 传送需前置 [Carpet TIS Addition](https://modrinth.com/mod/carpet-tis-addition)（其 `/player rejoin` 让站点假人在下线位置与朝向重生）；未安装时执行 `/tpp` 会立即提示缺少前置，`/tppset` 站点管理与其余功能不受影响。

| 属性 | 值 |
|------|-----|
| **规则名** | `fakePlayerTpp` |
| **描述** | 用假人触发珍珠传送站，站点支持内部名和显示名补全。/tpp 需要 Carpet TIS Addition。 |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `BOT`, `COMMAND` |

---

### fakePlayerNameSuggestions - 假人名称建议

自定义/player建议的假人列表。使用','分隔每个名称。

| 属性 | 值 |
|------|-----|
| **规则名** | `fakePlayerNameSuggestions` |
| **描述** | 自定义 /player 命令建议的假人名称列表，使用 ',' 分隔 |
| **类型** | `string` |
| **默认值** | 空（使用原版补全） |
| **参考选项** | `Steve,Alex`, `Pry,hsds`, `Pry,hsds,Firework,Food`, `` |
| **分类** | `PRIMARYUAN`, `BOT` |

---

### fakePlayerSkinMode - 假人皮肤设置

安装前置 [skinrestorer](https://modrinth.com/mod/skinrestorer) 后，可以设置假人的皮肤。default=不更改假人皮肤，summon=假人使用召唤者的皮肤，same_skin=假人使用统一皮肤。皮肤已就绪时在出生前应用；尚在解析时可能短暂显示默认皮肤。仅对当前假人会话生效，不写入 skinrestorer 存储，不影响真人。

| 属性 | 值 |
|------|-----|
| **规则名** | `fakePlayerSkinMode` |
| **描述** | 通过 skinrestorer 设置假人皮肤，使用召唤者或指定玩家的皮肤。不写入皮肤存储，不影响真人。 |
| **类型** | `string` |
| **默认值** | `default` |
| **参考选项** | `default`, `summon`, `same_skin` |
| **分类** | `PRIMARYUAN`, `BOT` |

#### 模式说明

| 模式 | 行为 |
|------|------|
| `default` | 不更改假人皮肤 |
| `summon` | 假人使用召唤者的皮肤 |
| `same_skin` | 假人使用统一皮肤 |

> `summon` 优先使用召唤者当前皮肤，无纹理时按名字查询；控制台或命令方块召唤时使用 `fakePlayerSkinSet`。`same_skin` 在启动时解析指定玩家皮肤，未就绪时可能短暂显示默认皮肤。

> 皮肤只对假人当前会话生效，不写入 skinrestorer 存储，不覆盖同名真人自行设置的皮肤。

> [Carpet TIS Addition](https://modrinth.com/mod/carpet-tis-addition) 的 `/player <name> rejoin` 同样应用这些设置；`summon` 模式采用命令执行者的皮肤。

---

### fakePlayerSkinSet - 假人统一皮肤设置

当 fakePlayerSkinMode 为 same_skin 时，设置用于假人皮肤的玩家名称。

| 属性 | 值 |
|------|-----|
| **规则名** | `fakePlayerSkinSet` |
| **描述** | fakePlayerSkinMode 为 same_skin 时，用于统一假人皮肤的玩家名 |
| **类型** | `string` |
| **默认值** | `Brokeyuan` |
| **参考选项** | `Brokeyuan`, `hsds`, `` |
| **分类** | `PRIMARYUAN`, `BOT` |

---

### fakePlayerDropAll - 假人持续清空背包

给 `/player <name>` 下追加独立的 dropall 子命令，让假人按设定节奏持续丢出背包所有物品。

| 属性 | 值 |
|------|-----|
| **规则名** | `fakePlayerDropAll` |
| **描述** | 添加 /player 的 dropall 子命令，立即清空假人背包或按设定节奏逐组丢出物品。 |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `BOT`, `COMMAND` |

---

### fakePlayerSendto - 假人背包链接

给 /player `<name>` 追加 sendto 子命令，建立假人之间单向的背包物品流链接。

| 属性 | 值 |
|------|-----|
| **规则名** | `fakePlayerSendto` |
| **描述** | 添加 /player 的 sendto 子命令，在假人间按设定节奏单向转移背包物品。链接不跨重启保留。 |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `BOT`, `COMMAND` |

---

### fakePlayerBrain - 假人脑子

用 `/player <name> brain` 给 Carpet 假人挂载 24 种生物行为（含避日、扑击、乞食、引诱、村民农民耕作、悦灵收集交付、狐狸采莓捕猎、女巫用药、铜傀儡分类搬运等细节行为）。假人保留玩家的身体、背包与战斗方式，不生成额外实体或物品；仅需服务端安装。

可用模式（`off` 卸载并恢复 Carpet 手动控制；26.1.2+ 的僵尸与僵尸猪灵模式还支持长矛）：

| 模式 | 行为 |
|------|------|
| `zombie` | 近战追击玩家。 |
| `skeleton` | 索敌不挑武器：持弓远程射击走位（消耗背包箭矢），持剑空手近战；白天避日。 |
| `pillager` | 持弩远程射击，上弦 25 tick。 |
| `irongolem` | 攻击敌对生物与敌对假人，不主动攻击苦力怕；被攻击时反击。 |
| `spider` | 白天中立，夜间敌对并疾跑追击。 |
| `wolf` | 跟随主人（10 格启动、2 格停），协助战斗并扑击；挨打不恐慌、遇环境伤害逃窜、见羊驼规避、对骨头和狼食物乞食。 |
| `villager` | 按原版日程作息：白天上工、傍晚钟下集合（一口钟可容多人）、天黑回床入睡（不抢真人/原版村民已用的床）；认领堆肥桶后由 [村民] 变 [村民-农民]，集合/睡眠/恐慌暂停不释放岗位，损毁/跨维/卸脑释放。职业交易与繁殖未实现。 |
| `enderman` | 被凝视后激怒，疾跑追击。 |
| `babyzombie` | 比普通僵尸更快的近战追击。 |
| `witherskeleton` | 近战追击玩家、铁傀儡和猪灵类，躲避狼；攻击不附凋零。 |
| `drowned` | 持三叉戟时远程投掷，否则近战；被攻击时唤醒附近溺尸和僵尸猪灵脑假人。 |
| `zombiepiglin` | 被攻击后反击，并唤醒附近同类。 |
| `vindicator` | 近战追击玩家、村民和铁傀儡。 |
| `piglinbrute` | 始终敌对，近战攻击，无视金装。 |
| `slime` | 持续跳行，锁定目标后直线跳行追击。 |
| `magmacube` | 与史莱姆相同，以跳行移动和追击。 |
| `fish` | 水中游动，躲避 8 格内玩家；受伤逃窜，缺氧上浮，离水扑腾。 |
| `pig` | 闲时漫步，被攻击时逃跑；会被胡萝卜类食物和胡萝卜钓竿引诱。 |
| `piglin` | 敌视未穿金装的玩家，按武器近战、用弩或长矛；捡拾并穿戴装备。 |
| `allay` | 副手样品匹配收集并交付给执行命令的玩家（控制台无默认对象，只对音符盒交付）；音符盒监听随脑会话，跨维重注册；交付冷却 240t，样品不整组交付。 |
| `fox` | 采摘成熟甜浆果、按真实饥饿吃 FOOD 食物、捕食鸡兔、躲避狼。 |
| `witch` | 真实库存药水；低血自救只喝饮用型，攻击药按原版 60t 节拍/10 格射程投掷，出手前复核目标与视线，缺药不投。 |
| `coppergolem` | 铜箱取货单趟 ≤16，按实际库存差量记账；暂停保留余货并恢复对应寻点，双箱归属同一容器；仅 1.21.10+。 |
| `off` | 卸载脑子，恢复 Carpet 手动控制 |

挂载脑子期间暂停 Carpet 的手动移动、攻击与使用指令，`brain off` 或关闭规则后恢复。死亡、下线和切换模式会卸载旧脑子。

**战斗队伍**：`/player <name> brain team <队名>` 加入队伍，同队假人互为友军（跨脑模式），异队/无队假人按各模式原有规则交战；详见命令文档。队伍独立于脑子与名牌后缀队伍，为运行期数据，重启清空。

**状态后缀与 keep**：头顶名牌及 Tab 显示模式后缀，红色为敌对、蓝色为中立、绿色为非敌对。文字随 `/carpet language` 切换，英文模式键始终可用。保留原队伍前缀；卸载时仅当假人仍属本脑实际创建的临时队才恢复原队伍，管理员已改队或移出队伍时保留外部结果；挂脑前已存在的同名队伍不会被认领或删除，临时队仍有其他成员时只移出本假人并保留队伍。`brain <模式> keep` 在本次服务器运行内保留模式与主人（狼的仇恨对象、悦灵的交付对象），假人重上后 1 秒内恢复；服务器重启或 `brain off` 会清除。

| 属性 | 值 |
|------|-----|
| **规则名** | `fakePlayerBrain` |
| **描述** | 添加 /player 的 brain 子命令，让假人按原版生物的行为自主行动。 |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `BOT`, `COMMAND` |

### fakePlayerClones - 同UUID假人分身

允许多个真正的 Carpet 假人共享同一 UUID 与皮肤同时在线：每个分身拥有独立 Entity ID、位置与维度，可分别移动、攻击、使用物品，整组共享同一份背包（权威状态，同 Tick 修改不复制物品），并真实参与区块加载与怪物生成判定。

- **生成**：`/player <name> spawn` 每执行一次新增一个分身（首个即建组）；`/fakeclone spawn <name>` 等价。
- **背包**：整组共享同一份槽位存储，读取、原地消耗（`shrink`/耐久/组件写入）、槽位替换与容器操作都作用于同一批物品；每个身体保留自己的选中槽与动作状态。`give`/`clear`/`item`/`enchant`/`loot` 按账号只作用一次。
- **退出**：`/fakeclone kill <name>`（整组）或 `/player <name> kill` 共用同一退出事务；`/fakeclone kill <name> <cloneId>` 只退出指定成员并保留组：先保存组快照与一次权威 playerdata，再请求正常退出（非死亡、不掉落）；实际断连完成后才注销成员。
- **恢复**：`/fakeclone rejoin <name>` 先校验快照与全部维度，再恢复数量、位置与背包；在线或退出中的组拒绝重复恢复，成员创建失败只撤销本次新增。重启后仍可恢复，`cloneId` 与显示 UUID 保持不变。
- **管理**：`/fakeclone list|status|select` 查看与定位单个分身（`#cloneId`）。
- **保护**：同 UUID 真人登录期间禁止生成分身；仍有在线/退出中成员时拒绝关闭规则；分身组创建与命令限管理员（等级 2+）。规则关闭时普通 Carpet 假人行为不变。

| 属性 | 值 |
|------|-----|
| **规则名** | `fakePlayerClones` |
| **描述** | 允许多个真正的假人共享同一UUID与皮肤同时在线，独立位置与操作，整组共享背包。 |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `BOT` |

---

## 漏洞修复 (BUGFIX)

### fixXaeroLib - XaeroLib兼容性修复补丁

修复高版本Xaero 搭配LuckPerms 会导致假人数据丢失的问题。

| 属性 | 值 |
|------|-----|
| **规则名** | `fixXaeroLib` |
| **描述** | 修复高版本Xaero 搭配LuckPerms 会导致假人数据丢失的问题 |
| **类型** | `boolean` |
| **默认值** | `false` |
| **参考选项** | `true`, `false` |
| **分类** | `PRIMARYUAN`, `BUGFIX` |

#### 相关 issue

- [fabric-carpet #2158](https://github.com/gnembon/fabric-carpet/issues/2158) — Bot's inventory force empty with LuckPerms + xaerolib
- [LuckPerms #4232](https://github.com/LuckPerms/LuckPerms/issues/4232) — [Wzp-2008](https://github.com/Wzp-2008) 提供补丁方案
- [Xaero's World Map #1191](https://legacy.curseforge.com/minecraft/mc-mods/xaeros-world-map/issues/1191) — fake player data initialize failed

---

### fixBlueMap - BlueMap兼容性修复补丁

修复假人不触发Fabric API连接事件导致BlueMap等模组无法正确追踪假人上下线的问题。

| 属性 | 值 |
|------|-----|
| **规则名** | `fixBlueMap` |
| **描述** | 修复假人不触发Fabric API连接事件导致BlueMap等模组无法正确追踪假人上下线的问题 |
| **类型** | `boolean` |
| **默认值** | `false` |
| **参考选项** | `true`, `false` |
| **分类** | `PRIMARYUAN`, `BUGFIX` |

#### 相关 issue

- [fabric-carpet #1962](https://github.com/gnembon/fabric-carpet/issues/1962) — Compatibility issue with Bluemap
- [fabric-carpet PR #2142](https://github.com/gnembon/fabric-carpet/pull/2142)
- [BlueMap #598](https://github.com/BlueMap-Minecraft/BlueMap/issues/598) — Unable to properly handle fake players who go offline

---

### fixEndCrystalSync - 修复末地水晶位置不同步

修复活塞推动末地水晶（含无敌水晶）后，客户端显示位置与服务端真实位置不同步的问题。

| 属性 | 值 |
|------|-----|
| **规则名** | `fixEndCrystalSync` |
| **描述** | 修复活塞推动末地水晶后，客户端显示位置与服务端不一致的问题。 |
| **类型** | `boolean` |
| **默认值** | `false` |
| **参考选项** | `true`, `false` |
| **分类** | `PRIMARYUAN`, `BUGFIX` |

开启后，水晶位置变化会同步给观察者，无敌水晶同样生效。关闭后恢复原版行为。

---

### fixStandingOnAir - 修复站空误判

修复站空恢复时误发脚下方块，并取消 `Player <x> standing on air - force-sending blocks below` INFO 日志。仅 26.3 生效。

| 属性 | 值 |
|------|-----|
| **规则名** | `fixStandingOnAir` |
| **描述** | 修复 26.3 站空恢复时误发脚下方块的问题，并取消站空 INFO 日志。仅 26.3 生效。 |
| **类型** | `boolean` |
| **默认值** | `false` |
| **参考选项** | `true`, `false` |
| **分类** | `PRIMARYUAN`, `BUGFIX` |

将脚下方块重发延后到玩家移动后，并取消站空 INFO 日志。保留方块重发与 200 tick 冷却；关闭规则恢复原版行为。仅 26.3 生效。

- [MC-311474](https://bugs.mojang.com/browse/MC/issues/MC-311474) — standing on air 日志误报刷屏
- [MC-311727](https://mojira.dev/MC-311727) — 检测先于移动的根因，官方修于 26.4 Snapshot 1

---

## 移植功能 (PORTING)

### sleepingDuringTheDay - 白日做梦

允许玩家在白天睡觉，睡觉后切换至夜晚（参考 PCA）。

| 属性 | 值 |
|------|-----|
| **规则名** | `sleepingDuringTheDay` |
| **描述** | 允许玩家在白天睡觉，睡觉后切换至夜晚（参考 PCA） |
| **类型** | `boolean` |
| **默认值** | `false` |
| **参考选项** | `true`, `false` |
| **分类** | `PRIMARYUAN`, `PORTING`, `SURVIVAL` |

---

### unicodeArgumentsSupport - Unicode 参数支持

允许命令参数中使用非ASCII字符（中文，日文，韩文等，可以用于召唤中文名假人）（移植来自YACA）。

| 属性 | 值 |
|------|-----|
| **规则名** | `unicodeArgumentsSupport` |
| **描述** | 允许命令参数中使用非ASCII字符（中文，日文，韩文等，可以用于召唤中文名假人）（移植来自YACA） |
| **类型** | `boolean` |
| **默认值** | `false` |
| **参考选项** | `true`, `false` |
| **分类** | `PRIMARYUAN`, `PORTING` |

---

## 玩家交互

### ridingPlayers - 骑乘玩家

主手持不死图腾时，右键玩家头部骑到对方头上（点躯干无反应，假人不参与）。

| 属性 | 值 |
|------|-----|
| **规则名** | `ridingPlayers` |
| **描述** | 主手持不死图腾时，右键玩家头部骑到对方头上（点躯干无反应，假人不参与） |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE` |

---

### pickupPlayers - 捡起玩家

主手持不死图腾时，右键玩家腿脚把对方捡起骑到自己头上（点躯干无反应，假人不参与）。

| 属性 | 值 |
|------|-----|
| **规则名** | `pickupPlayers` |
| **描述** | 主手持不死图腾时，右键玩家腿脚把对方捡起骑到自己头上（点躯干无反应，假人不参与） |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE` |

---

### ridingPlayersStackLimit - 玩家骑乘堆叠上限

骑乘和捡起时最多可堆叠的玩家数量，骑乘和捡起共用此上限。按整座玩家塔计：塔内玩家总数（含被骑的基座与本次发起骑乘/捡起的玩家）达到上限后，后续骑乘与捡起均被拒绝。

| 属性 | 值 |
|------|-----|
| **规则名** | `ridingPlayersStackLimit` |
| **描述** | 骑乘和捡起时最多可堆叠的玩家数量，骑乘和捡起共用此上限 |
| **类型** | `int` |
| **默认值** | `16` |
| **参考选项** | `16`, `32` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE` |

---

### ridingPlayersAutoDismount - 玩家骑乘更改模式下车

当玩家游戏模式变更的时候，让头上的玩家下车。

| 属性 | 值 |
|------|-----|
| **规则名** | `ridingPlayersAutoDismount` |
| **描述** | 当玩家游戏模式变更的时候，让头上的玩家下车 |
| **类型** | `boolean` |
| **默认值** | `false` |
| **参考选项** | `true`, `false` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE` |

---

### ridingPlayersClientInteract - 玩家骑乘时可交互（客户端）

需客户端安装，当头上有乘客的时候，仍可与方块/实体交互。

| 属性 | 值 |
|------|-----|
| **规则名** | `ridingPlayersClientInteract` |
| **描述** | 需客户端安装，当头上有乘客的时候，仍可与方块/实体交互 |
| **类型** | `boolean` |
| **默认值** | `true` |
| **参考选项** | `true`, `false` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE`, `CLIENT` |

---

### peacefulPlayers - 和平的玩家

启用 /pvp 指令，按玩家开关 PVP：双向免伤、自伤不限，拦截时播放提示音。

| 属性 | 值 |
|------|-----|
| **规则名** | `peacefulPlayers` |
| **描述** | 用 /pvp 按玩家开关 PVP，关闭后不能攻击其他玩家，也不受玩家伤害。状态跨重启保留。 |
| **类型** | `string` |
| **默认值** | `"false"` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4`, `self`, `everyone` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `COMMAND` |


---

### patPatPlayers - 摸摸头

右键其他真人玩家的头部摸摸头，显示爱心、播放轻响，并让对方短暂蹲起。双方须非旁观者；不要求空手，不拦截原版交互，Carpet 假人不参与。参考 [PatPat](https://github.com/LopyMine/PatPat-Plugin)。

| 属性 | 值 |
|------|-----|
| **规则名** | `patPatPlayers` |
| **描述** | 右键其他真人玩家的头部摸摸头，显示爱心、播放轻响并使对方短暂蹲起。无需空手，不拦截原版交互。 |
| **类型** | `string` |
| **默认值** | `"false"` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4`, `sneak` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE` |

`true` 随手可摸，`sneak` 须按住潜行。冷却从 10 tick 起，连点每次缩短 2 tick，最低 3 tick；停手 20 tick 后重置。交互距离遵循原版。

`/patnod off` 可拒绝被摸，偏好跨重启保存。被摸者听到的轻响来自发起者方向。

每次强制蹲下持续 3 tick，动作由其他玩家看见。自己按住潜行时保持蹲下；正在骑乘或载人时跳过蹲起，避免拆散骑乘塔，爱心与音效照常。

---

### whoCalledMe - 谁在叫我

聊天消息中出现其他玩家的名字时，被点名的玩家收到提醒：连响三声提示音（叮 叮 叮），并弹出 title 显示消息原文。

| 属性 | 值 |
|------|-----|
| **规则名** | `whoCalledMe` |
| **描述** | 聊天提到玩家名字时，用提示音和标题提醒对方，并高亮消息中的名字。支持只匹配 @提及。 |
| **类型** | `string` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `mention` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE` |

匹配不区分大小写。`true` 为子串匹配，长名字优先（`timy` 不会同时提醒 `Tim`）；`mention` 只匹配 `@名字`。自己提到自己也会提醒，假人不接收提醒。

**配套子规则**：`whoCalledMeSound` 默认 `ding`，可选 `true`（等同 `ding`）、`false`（关闭提示音）、`ding`、`levelup`、`bell`、`pling`、`hit`，每次提醒连响三声，间隔 6 tick。`whoCalledMeHighlight` 默认 `aqua`，支持 16 种原版颜色、`rainbow` 和 `false`；`false` 不改色，旧值 `none` 等未知值回落默认。

聊天与标题中的在线玩家名按规则色高亮，其余文字保留原样式；`/say` 等系统消息不处理。标题淡入 0.25 秒、停留 3 秒、淡出 0.5 秒；超长内容按 40 个显示宽度单位截断（中文算 2），保留首个命中名字。正版签名聊天可能出现“无法验证”标记，离线服无签名消息不受影响。

### chatPunishment - 聊天惩罚

通过 /chatpunish 对指定玩家的公共聊天施加惩罚，每名玩家同时只生效一种模式。

| 属性 | 值 |
|------|-----|
| **规则名** | `chatPunishment` |
| **描述** | 通过 /chatpunish 对指定玩家的公共聊天施加惩罚（禁言/胶带/猫娘/呆子/屏蔽词/村民/结巴/反转，每玩家一种），支持限时。只改写默认聊天显示，不影响命令与私聊。 |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `COMMAND`, `FEATURE` |

八种模式（以 `今晚去挖矿，谁一起？` 为例）：

| 模式 | 效果 |
|------|------|
| `mute` | 取消广播，发送者收到「你已被禁言」 |
| `tape` | 整句替换为 `呜呜...呜呜......呜呜........` |
| `cat` | 保留原文，末尾追加 `喵~` |
| `idiot` | 整句替换为 `阿巴巴阿巴……阿巴！` |
| `censor` | 整句替换为 `#$%%%！##！！` |
| `villager` | 整句替换为 `嗯哼～哼嗯～` |
| `stutter` | 结巴复读：`今、今晚去挖、挖矿，谁、谁一起？`（每 3 字符复读一次，标点与 emoji 不复读但占步长） |
| `reverse` | 按字素簇反转：`？起一谁，矿挖去晚今`（emoji 组合序列不拆散） |

入口权限由 `chatPunishment` 设置。`/chatpunish set <玩家> <模式> [时长]` 设置/覆盖惩罚，时长为 `数字+s/m/h/d`（如 `10m`、`1h`、`1d`），缺省永久，到期自动解除；`/chatpunish clear <玩家>` 解除；`/chatpunish list` 列出未到期惩罚。玩家名走原版档案解析（同 /ban）：在线补全、离线走档案缓存，按 UUID 记录、不凭猜测建档。

惩罚按真实时间计时（不依赖 tick 与在线时长），重启与重连不丢失，记录存于 `<存档>/carpet-pry-addition/chatpunish.json`。规则关闭时不改聊天、不清记录，重新开启后未到期惩罚继续生效。改写经原版 ChatDecorator 扩展点作为未签名内容随签名消息广播，签名校验不受影响；只替换默认显示，签名原文仍保留（安全聊天/修改标记可能展示原文），不是内容过滤。仅处理公共聊天，命令、私聊与系统消息不受影响。同时开启 whoCalledMe 时，名字高亮与提醒都作用于转换后的文本。

## 生存功能

### playerHat - 玩家帽子

主手对空气右键可整组换帽，工具、有使用功能的物品或副手非空时不触发。头部已有正常头盔、海龟壳或不死图腾时右键不触发，仍可用 /hat 交换。保留头部图腾保护。

| 属性 | 值 |
|------|-----|
| **规则名** | `playerHat` |
| **描述** | 主手对空气右键可整组换帽，工具、有使用功能的物品或副手非空时不触发。头部已有正常头盔、海龟壳或不死图腾时右键不触发，仍可用 /hat 交换。保留头部图腾保护 |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `COMMAND` |

主手持普通物品、对准空气右键，可与头部交换整组物品；不需要长按。副手须为空，生存模式不能替换带绑定诅咒的帽子；同物品同组件不重复交换。背包拖放到头部槽仍受原版单个容量限制。

头部已有正常头盔（皮革/锁链/铜/铁/金/钻石/下界合金）、海龟壳或不死图腾时，右键快捷换帽不触发，避免误摘防护装备或保命图腾；这些物品仍可用 `/hat` 主动交换。盔甲识别跟随原版 `#minecraft:head_armor` 标签，各版本自动包含对应盔甲。

自动入口排除工具、武器、食用、饮用、格挡、蓄力及原版可右键穿戴装备，保留其原行为。具有自定义空气、方块或实体交互实现的模组物品也保守排除；普通方块的标准放置功能不影响对空气戴帽。`/hat` 仍可手动佩戴这些物品。

数据包可在 `data/carpet-pry-addition/tags/item/hat_use_blacklist.json` 中添加物品 ID，禁止其自动戴帽，重载后生效。标签默认空，例如 `{"values":["minecraft:diamond"]}`。外部脚本若返回 `PASS`、不改变可观察状态且没有使用组件，无法通用自动识别，应通过此标签排除；它按物品类型生效，不区分同类型的自定义物品。

---

### playerHeadSkin - 玩家头部皮肤

真人与 Carpet 假人在头部槽位戴上玩家头颅后，采用头颅的全身皮肤；直接换头更新皮肤，摘下、换其他装备或关闭规则时恢复佩戴前皮肤（包括假人统一皮肤）。带头上线、重生或开启规则时同样生效。

| 属性 | 值 |
|------|-----|
| **规则名** | `playerHeadSkin` |
| **描述** | 真人与假人戴玩家头颅时采用其全身皮肤，摘下或关闭规则后恢复原皮肤 |
| **类型** | `boolean` |
| **默认值** | `false` |
| **参考选项** | `true`, `false` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE` |

- 优先使用头颅自带皮肤；只有名字或 UUID 时通过原版服务异步解析，等待或失败时保留原皮肤。无有效皮肤来源的玩家头颅与生物头不换肤。
- 仅改变皮肤，名字、UUID、游戏状态不变，头颅仍显示。纯服务端，不需要换肤模组；不依赖 `playerHat`，正常戴上玩家头颅即可。
- 真人自身刷新可能短暂加载；打开外部容器或鼠标拿着物品时，延后至关闭容器、放回物品后刷新自身，其他玩家即时可见。

---

---

### universalHead - 通用头颅

有发放权限的玩家用 `/playerhead` 发放可重复换肤的玩家头颅：发放时优先使用指定玩家的皮肤，取不到时回退 `Brokeyuan` 的皮肤，仍取不到就发空白通用头颅；之后仍可在铁砧改名换肤。佩戴后是否全身换肤由 `playerHeadSkin` 决定。

| 属性 | 值 |
|------|-----|
| **规则名** | `universalHead` |
| **描述** | 管理员发放可重复换肤的玩家头颅，优先使用指定玩家皮肤，失败时回退 Brokeyuan 皮肤或空白头颅 |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE`, `COMMAND` |

- 命令 `/playerhead <玩家> [数量] [玩家2]`：`<玩家>` 是初始皮肤来源；省略 `[玩家2]` 时由该玩家接收（须在线）；`[数量]` 默认 1；`[玩家2]` 支持玩家选择器，多人选择器按每名匹配玩家各发放指定数量。入口权限由 `universalHead` 设定。仅限管理员时可设为 `4`。
- 回退链只影响初始外观：来源皮肤 → `Brokeyuan` 皮肤 → 空白通用头颅；接收人和数量不变，三种结果都带 PRY 标记，可在铁砧继续改名换肤。某名接收人背包空间不足时该玩家整单拒绝，不影响其他接收人。
- 铁砧只在名称真正改变时查询：输入先防抖，同名并发请求合并，缓存有容量与过期时间。查询期间结果槽为空并拒绝普通点击、Shift 点击、数字键与丢弃；成功后只给结果物品写入原版 `PROFILE`，输入物品和原版经验消耗路径保持不变。
- 铁砧查询失败、超时或无纹理时保留输入物品与原有有效皮肤，不消耗经验，并提示一次。改名、换输入、关菜单、断线、死亡、跨维度、关闭规则或停服后，迟到结果一律失效；关闭规则时仍打开的铁砧会恢复为普通改名结果与原版费用。
- 异步发放完成时会复核规则、发起者当前权限和接收人在线状态；发起者离线、撤权或无法确认时不发放。放置、挖掘、交易、存放与重启后，头颅类型和皮肤随物品/方块实体保存；默认创造拾取得到普通头颅，Ctrl+拾取（带数据）才会带上组件。完整卸载模组后的数据往返不作保证。

---

### betterSnowball - 更好的雪球

雪中塞石。允许雪球给玩家造成击退和伤害。

| 属性 | 值 |
|------|-----|
| **规则名** | `betterSnowball` |
| **描述** | 雪中塞石。允许雪球给玩家造成击退和伤害 |
| **类型** | `boolean` |
| **默认值** | `false` |
| **参考选项** | `true`, `false` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE` |

---

### invisibleInTallGrass - 隐身草

玩家头部位于高草丛时自动隐形。

| 属性 | 值 |
|------|-----|
| **规则名** | `invisibleInTallGrass` |
| **描述** | 玩家头部位于高草丛时自动隐形 |
| **类型** | `boolean` |
| **默认值** | `false` |
| **参考选项** | `true`, `false` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE` |

---

### moreEndCrystalTypes - 更多种类的末地水晶

允许把末地水晶放在哭泣的黑曜石上。原版末地水晶只能放在黑曜石和基岩上，本规则解锁哭泣的黑曜石作为水晶基座。设为 `invulnerable` 时放出的为无敌水晶——与原版复活龙过程中推出柱子、打断复活得到的水晶相同（`Invulnerable=1` 且显示底部黑曜石板）；设为 `true` 时放出的为不无敌的普通水晶。两种模式放出的水晶光束均指向固定坐标 `(0, 128, 0)`（与原版复活龙水晶一致，无论放在哪里）。放在普通黑曜石/基岩上的水晶不受影响。

| 属性 | 值 |
|------|-----|
| **规则名** | `moreEndCrystalTypes` |
| **描述** | 允许在哭泣的黑曜石上放置末地水晶，也可放置无敌水晶。不影响普通黑曜石和基岩。 |
| **类型** | `string` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `invulnerable` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE` |

原版客户端可用。哭泣的黑曜石上放出的水晶光束指向 `(0, 128, 0)`；无敌水晶保留底部板，可被活塞推动、创造模式可破坏。空间、碰撞与物品消耗仍遵循原版。

---

### textAnimation - 米塔字幕

/text 向在线玩家（假人除外；@a 全服或在线玩家名定向，目标必填）各自眼前逐字弹出对话文本，停留后整句坠落消散（米塔游戏的文字显示效果）。

| 属性 | 值 |
|------|-----|
| **规则名** | `textAnimation` |
| **描述** | 用 /text 在指定玩家眼前播放逐字弹出的米塔字幕，停留后坠落消散。原版客户端可用。 |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `FEATURE`, `COMMAND` |

使用 `/text @a <文本>` 或 `/text <玩家名> <文本>`，目标必填，控制台与命令方块也可用。默认白字，支持 `&` 色码。前 12 名符合条件的接收者显示实体字幕，其余改为 actionbar 打字机。单条最多 128 字，全服最多 8 条并发；详见[命令与参数](commands.md#text---米塔字幕)。

---

### clickThrough - 穿透点击

右键墙告示牌/挂墙木牌/墙横幅/展示框/画直接打开背后贴挂的容器，潜行时保持原版交互。

| 属性 | 值 |
|------|-----|
| **规则名** | `clickThrough` |
| **描述** | 右键墙告示牌/挂墙木牌/墙横幅/展示框/画直接打开背后贴挂的容器，潜行时保持原版交互，背后无容器也走原版行为 |
| **类型** | `boolean` |
| **默认值** | `false` |
| **参考选项** | `true`, `false` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE` |

潜行保留编辑告示牌、旋转展示框等交互；立式告示牌和横幅不处理，旁观者不能触发。容器仍遵循猫占、顶部被堵等原版限制。安装 ClickThrough Server（`clickthrough_server`）时停用本规则的处理，避免重复交互。

---

### countdown - 计时器

`/timer` 统一入口：正计时（up）与倒计时（down）共用一套暂停/恢复/停止控制，四种展示位置（bar 顶部 / center 中央 / actionbar 动作栏 / both 顶中组合）与三档效果（simple 简洁 / normal 标准 / fancy 华丽）自由搭配；旧 `/countdown` 语法保留为兼容入口。

| 属性 | 值 |
|------|-----|
| **规则名** | `countdown` |
| **描述** | 用 /timer 进行正计时或倒计时，可选展示位置（顶部/中央/动作栏/组合）与效果档位（简洁/标准/华丽），支持暂停恢复与运行中修改；旧 /countdown 语法保留兼容。 |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `COMMAND` |

两个计时入口的权限由 `countdown` 设置。规则关闭时隐藏命令并立即清理活动计时；计时基于真实经过时间（TPS 低不拉长时长），服务端同一时刻只有一个计时，停服即取消。fancy 档在 60/30 秒各提示一次、最后 10 秒逐秒倒数并配递增音高；声音可用 silent 或 /timer sound off 关闭。完整语法与行为见[命令文档](commands.md#timer---计时器)。

---

### fakeGames - 假游戏

`/fakegame`（`/fg` 为快捷别名）小游戏统一入口：共十六种玩法（含射击训练、鞘翅飞行、贪吃蛇）；剧本杀、狼人杀、你画我猜因剧本阶段机或绘画玩法尚未完成适配，当前在列表中标为不可用且无法创建。纯服务端虚拟判定——不生成真实岩浆/TNT/金币、不改世界方块、不建专用世界；失败只播放虚拟不死图腾动画（实体事件 35，原版客户端直接可看）并停止本局判定，血量、背包、经验、游戏模式均不受影响，真实死亡完全走原版流程。

| 属性 | 值 |
|------|-----|
| **规则名** | `fakeGames` |
| **描述** | 启用 `/fakegame` 小游戏：主面板、准备/开始、区域边界、排行榜与十六种玩法。纯服务端虚拟判定，不改方块、不清背包、不产生真实死亡。 |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `COMMAND` |

规则关闭时命令树不可见，进行中的游戏安全结束并清空状态。主面板用连续按钮列出游戏，参数页只显示当前模式适用的设置，值按三语本地化。创建、调整、开始权限分别配置，默认创建对所有玩家开放、调整与开始限发起者；数值设置保留快捷档位并允许在上下限内自定义；每项可单独开启“管理员在线接管”，默认关闭，真实管理员在线时只接管已开启的动作，假人不计入。个人参数按玩家记忆，本局使用独立快照，倒计时锁定参数，结束后可一键续局复用配置与仍有效的场地。准备页与正式开局共用同一套检查（人数、有效成员、区域、依赖、终点/靶位/占点/危险方块），倒计时结束仍失败会回到准备并说明原因。区域支持圆形、矩形、鞘翅三维空域与猜词类无场地，管理员预设可选矩形和半径上限，普通发起者不能任意扩大；边界粒子只发给参与者，接近/越界有提示与 100 tick 宽限，判定与显示共用同一几何数据。射击训练/速度/准确度使用个人独立靶池并有最长时间，抢靶才共享目标。管理员可在 `/fakegame admin` 设置区域上限、边界刷新周期、权限/接管与“允许局内临时规则”总开关（默认关闭）；局内能力只做局部适配并在所有退出路径恢复。局内专用攻击与换手只在对应场次、模式和有效参与者范围内接管；普通玩法与已退出成员的攻击保持原版 PVP，专用操作即使被拒绝也消费输入，不回落真实伤害。同 tick 违规整批结算，同刻到达/完成按并列，安全点等距争抢随机抽签且每点唯一。结果在结束瞬间冻结，已完赛成绩退出后保留，未完成退出记弃权并保留得分但不授予胜场；战绩按游戏与全部可比设置分榜，使用 UUID 与在线名字快照、存档级存储、同一局只入账一次，取消局不记正常胜负。完整玩法与命令见[命令文档](commands.md#fakegame---假游戏)。

---

### magicBrush - 神笔马良（实验）

`/magicbrush` 进入绘画模式后笔尖沿准星探测最远 depth 格，停在第一个有碰撞的方块表面贴面（无命中按原距离空中定位），F 落笔/抬笔绘制立体笔触；正常移动跳跃转视角，笔迹固定在世界坐标。同平面可画过砖缝，扫出墙面/拐角自动分笔续画。笔触跟随手持物品：副手非空时优先副手，否则主手；染料为对应色混凝土细杆、方块为该方块材质细杆、其他物品为物品贴图条痕，`color` 可固定颜色。粗细 0.03~1.0 格、平滑度 0~3 tick、潜行+F/滚轮原版快捷调参、撤销/重做/清除，管理员可按玩家/维度/全局清画，画作 JSON 持久化（原子写+只读保护）。

| 属性 | 值 |
|------|-----|
| **规则名** | `magicBrush` |
| **描述** | 使用 /magicbrush 在空中绘制彩色立体线条，可自由移动和转动视角。 |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `FEATURE`, `COMMAND` |

绘画中玩家可正常移动、跳跃和转动视角。换手键 F 接管（会话内）；抬笔时潜行＋F 选调节项、潜行＋滚轮/数字键调参（远近/粗细/平滑度，槽位被接管并恢复），落笔期间快捷栏保留原版。笔触取材只读取副手/主手物品外观，不消耗数量、不移动或修改物品；固定颜色始终优先。笔尖预览与笔触截面使用同一 width（贴面时截面沿墙面法线对齐）：物品模型按 width 缩放，固定颜色/空手方块边长也取 width；活动线头与笔尖按 `smooth`（0–3 tick，默认 1）插值，固定段最早在登记后第 smooth 个服务端 tick 入队（实际创建仍受预算限制），并等活动尾段覆盖的全部固定段实际创建后收回尾段；真实同帧仍受客户端收包与渲染时序影响。传送/死亡/骑乘/旁观自动断笔或结束会话。同一笔内共线、同材质同粗细的固定段在显示层合并为跨度实体（物品条痕不合并），原始笔画仍按 (strokeId, segIndex) 记录；显示按同维度玩家 64/80 格距离迟滞分批创建与回收，4096 上限只约束缓存，回收不删除画作。完整语法与行为见[命令文档](commands.md#magicbrush---神笔马良)。

---

## 服务器管理

### serverTransfer - 跨服传送

提供 `/tpto` 与 `/tptoset`：管理员维护服务器列表，玩家在聊天栏点击服务器名即以本人身份转移到该服务器（原版 transfer 协议，客户端断开后直连目标服，无需代理端与客户端模组）。

| 属性 | 值 |
|------|-----|
| **规则名** | `serverTransfer` |
| **描述** | 提供 /tpto 与 /tptoset：玩家点击列表即以本人身份转移到其他服务器。 |
| **类型** | `String` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| **分类** | `PRIMARYUAN`, `COMMAND` |

规则关闭时两棵命令整棵不可见。`/tpto` 权限由 `serverTransfer` 设置，`/tptoset` 还要求管理员权限（等级 4）。一条服务器记录包含一个地址和端口，并可有展示名与多个标识。数据版本为 4，v1–v3 加载时迁移并备份。**目标服必须在 `server.properties` 开启 `accepts-transfers=true`**，否则转移连接会被目标服以 `transfers_disabled` 踢出。服务器列表存于 `config/carpet-pry-addition/tpto.json`（跟随服务器，不随存档迁移）。完整语法与行为见[命令文档](commands.md#tpto---跨服传送)。

---

## 玩家缩放

### playerScale - 玩家随地大小变

用 `/scale set|reset|info` 调整体型。数值须为有限正值，并受 `playerScaleMin` 与 `playerScaleMax` 限制；视野补偿需客户端安装。

| 属性 | 值 |
|------|-----|
| **规则名** | `playerScale` |
| **描述** | 用 /scale 调整玩家体型，范围由 playerScaleMin 和 playerScaleMax 控制。视野补偿需客户端安装。 |
| **类型** | `string` |
| **默认值** | `"false"` |
| **参考选项** | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4`, `self`, `everyone` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE`, `COMMAND` |

#### 模式说明

| 模式 | 行为 |
|------|------|
| `false` | 关闭命令（默认） |
| `self` | 所有人都只能调自己（无论 OP） |
| `true` | 玩家仅可调自己，管理员可调任意玩家 |
| `everyone` | 所有人可调任意玩家 |

---

### playerScaleMin - 玩家大小最小值

所有玩家执行 `/scale set` 时可设置的最小 scale 值（含管理员，软边界约束所有人），管理员可通过修改本规则调整边界。

| 属性 | 值 |
|------|-----|
| **规则名** | `playerScaleMin` |
| **描述** | 所有玩家执行 /scale set 时可设置的最小 scale 值，管理员可通过修改本规则调整边界 |
| **类型** | `double` |
| **默认值** | `0.1` |
| **参考选项** | `0.1`, `0.01`, `0.25`, `0.5` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `COMMAND` |

---

### playerScaleMax - 玩家大小最大值

所有玩家执行 `/scale set` 时可设置的最大 scale 值（含管理员，软边界约束所有人），管理员可通过修改本规则调整边界。

| 属性 | 值 |
|------|-----|
| **规则名** | `playerScaleMax` |
| **描述** | 所有玩家执行 /scale set 时可设置的最大 scale 值，管理员可通过修改本规则调整边界 |
| **类型** | `double` |
| **默认值** | `1.5` |
| **参考选项** | `1.5`, `2.0`, `5.0`, `10.0`, `16.0` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `COMMAND` |

---

### playerScalePhysics - 更真实的玩家大小变

开启后玩家物理特性随体型联动，提供四种模式。需配合玩家随地大小变规则使用。

| 属性 | 值 |
|------|-----|
| **规则名** | `playerScalePhysics` |
| **描述** | 玩家的移动、跳跃、交互距离和重力随体型变化，可为小体型保留最低能力。 |
| **类型** | `string` |
| **默认值** | `false` |
| **参考选项** | `true`, `false`, `safety`, `strict` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE` |

| 模式 | 行为 |
|------|------|
| `false` | 关闭（默认） |
| `true` | 平缓：所有联动量按 √scale 曲线缩放，无保底 |
| `safety` | 平缓+保底（推荐）：同 true 曲线，小体型（scale<1.0）加保底，极端缩小仍可玩 |
| `strict` | 移动、交互距离与跳高等比变化，重力仍为 √scale，无保底 |

| 联动维度 | true / safety（平缓） | strict（严格等比） | safety 保底（仅 scale<1.0） |
|----------|----------------------|--------------------|------------------------------|
| 移动速度（行走） | √scale | ×scale | 0.3× |
| 飞行速度（创造飞行） | √scale | ×scale | 0.3× |
| 鞘翅滑翔/烟花加速移动距离 | √scale | ×scale | 0.3× |
| 跳跃高度（跳跃初速） | √scale（跳高 ∝ √scale） | scale^0.75（跳高 ∝ scale） | 0.5× |
| 台阶高度 | √scale | ×scale | 0.5× |
| 方块交互/攻击距离 | √scale | ×scale | 0.5× |
| 实体交互/攻击距离 | √scale | ×scale | 0.5× |
| 摔落安全距离 | √scale | ×scale | 0.5× |
| 下落速度（重力） | √scale | √scale | 0.3× |

属性修改不写入存档；关闭规则或体型恢复 1.0 后移除。

- `safety` 仅在体型小于 1.0 时使用表中保底。
- 创造飞行覆盖竖直重力。鞘翅与烟花位移跟随移速倍率，撞墙伤害仍按原版存储速度计算，不随位移缩放。


### playerScaleLinkedEntities - 玩家大小变联动实体

玩家使用物品直接生成的生物实体继承玩家当前体型。需配合玩家随地大小变规则使用（体型来源也可以是 /attribute 设置的 minecraft:scale）。

| 属性 | 值 |
|------|-----|
| **规则名** | `playerScaleLinkedEntities` |
| **描述** | 玩家使用物品生成的生物继承其当时的体型。发射器、刷怪笼及非生物实体不受影响。 |
| **类型** | `boolean` |
| **默认值** | `false` |
| **参考选项** | `true`, `false` |
| **分类** | `PRIMARYUAN`, `SURVIVAL`, `FEATURE` |

体型取生成时的快照，之后不随玩家变化，幼崽等原有修饰符继续叠加。玩家体型为 1.0 时不改写生物的自定义体型。

**覆盖范围**：

- 盔甲架、刷怪蛋生物与玩家搭建的傀儡继承体型。
- 投掷物、掉落物、展示框、船、矿车、TNT、末地水晶和画不受影响。
- 发射器、刷怪笼等方块装置不触发。

### playerReplay - 玩家回放

录制自己或受邀玩家的行为（移动、转向、姿态、装备、动画），开启后可用 `/playereplay` 召唤幻影按共同时间轴重演。`playerReplay` 与 `fakePlayerScript` 共用同一套录制、保存、列表和权限：录像存在服务器，玩家无需客户端组件。幻影是纯数据包视觉实体，不进入玩家列表、不参与世界模拟、不产生方块/实体/掉落变化。

| 属性 | 值 |
|---|---|
| 规则名 | `playerReplay` |
| 类型 | `String` |
| 默认值 | false |
| 参考选项 | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| 分类 | PRIMARYUAN, COMMAND |

- 录制：`/playerrecord record [名称]` 进入准备页，默认只录自己；`record begin` 开始，`record pause/resume` 暂停/继续，`record stop` 保存，`record discard` 放弃。
- 对象：普通玩家邀请在线玩家，对方同意后加入；管理员可直接添加且无需同意，并可移除自己只录他人。准备阶段未回复的邀请在开始时失效，录制中可继续邀请，接受后从加入时刻开始录制。
- 播放：`/playereplay start [名称] [here]`、`startid <ID> [here]`、`loop`/`loopid`；`pause/resume/end <回放ID>` 控制自己的观看实例。每名观看者时钟、暂停和结束互相独立，未观看者不会收到幻影。
- 列表与权限：`list`/`list mine`/`favlist` 只显示有权访问的录像；公开录像所有具备功能权限的玩家可看，私有录像仅创作者与管理员；创作者管理自己的录像，管理员管理全部。
- 录像按参与者 UUID 保存独立视觉/输入轨道与在线片段；离线空档不写帧，重连仍具参与关系者按 UUID 续录，普通参与者主动退出后重连不自动续录。
- 暂停冻结共同时间轴；恢复时各在线参与者开启新段、同步输入基线，不补录暂停期间点击。
- 时长默认 10 分钟，可在准备/设置页调整；达到时长自动结束保存。邀请发出后时长与访问范围锁定，保存后可修改访问范围。

### fakePlayerScript - 假人脚本

把录像中某位参与者的操作输入（七类移动输入、朝向、攻击/挖掘、使用/释放、换槽、丢弃、主副手交换）交给 Carpet 假人按原时间轴重演**操作**而非操作结果：面前是墙仍尝试前进，目标换成泥土就挖泥土，坐标偏离不纠正、不寻路、不传送。支持单次/指定次数/无限循环、暂停恢复、假人独占控制。

| 属性 | 值 |
|---|---|
| 规则名 | `fakePlayerScript` |
| 类型 | `String` |
| 默认值 | false |
| 参考选项 | `true`, `false`, `ops`, `0`, `1`, `2`, `3`, `4` |
| 分类 | PRIMARYUAN, BOT, COMMAND |

- 录制：与 `/playerrecord` 共用准备/录制/保存流程，`/playerscript record [名称]` 只是同一入口的别名。
- 执行：`/playerscript setup <录像ID>` 选择参与者并配置假人名/次数/无限/循环位置；`run <录像ID>` 自动召唤假人，`run <名称> as <假人>` 绑定已在线假人（停止后不下线）。
- 多人录像先选参与者；设置按操作者、录像 ID、参与者 UUID 隔离。单参与者不增加选择步骤。
- 脚本提取只保留该参与者实际在线片段并顺接，去掉离线空档；片段边界先让上一段末帧经过实体 Tick 消费，再释放旧持续动作并重建基线，不按录像位置传送。
- 没有有效输入内容时拒绝执行，不宣称完整重放。控制：`pause/resume/stop/status <假人>`；同一假人同时只能执行一个脚本。
- 已知限制：副手使用/攻击降级为主手尝试；容器 GUI 内拖拽不录制；1.21/1.21.1 普通步行/跳跃不发送输入包，只能记录骑乘输入，`run` 默认拒绝，确需时追加 `force`。

### pryPanel - PRY 总面板

默认 `false`。设置为 `true / false / ops / 0 / 1 / 2 / 3 / 4` 之一可控制 `/pry` 和 `/pry docx` 的权限。独立功能面板使用各自的规则。
