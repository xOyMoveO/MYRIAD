---
name: myriad-dev
description: 开发、调试、构建或验证《万象 MYRIAD》（Minecraft 26.3 / Fabric / JDK 25）的角色技能、成长经济、对局地图、UI 与纯无手第一人称武器动画时使用。
---

# 万象 MYRIAD 开发指南

## 开工前核对

1. 先核对当前 Git 工作分支、`HEAD` 提交与工作区状态；不在 `main` 上直接修改或直推，所有变更建独立分支经 PR 合入远端 `main`。
2. 必读协作与领域文档：[AGENTS.md](../../../AGENTS.md)、[协作开发与内部命名.md](../../../docs/协作开发与内部命名.md)、[GLOSSARY.md](../../../GLOSSARY.md) 与 [domain.md](../../../docs/agents/domain.md)。
3. 创建或更新 PR 前，按当前分支的实际代码、配置和入口核对根目录 [README.md](../../../README.md)；不一致则在同一 PR 中同步。

## 平台与身份边界

- **平台配置**（以 [gradle.properties](../../../gradle.properties) 为准）：Minecraft `26.3` / Fabric Loader `0.20.1` / Fabric API `0.166.2+26.3` / Loom `1.18.4` / Gradle Wrapper `9.7.0` / JDK `25`。
- **内部标识**：模组 ID 与资源命名空间为 `myriad`，Java 包为 `com.myriad`，入口为 `Myriad` / `MyriadClient`，游戏命令为 `/myriad`，网络协议版本号以源码为准（联机双端必须保持版本匹配），无手臂发行包为 `build/libs/myriad-0.1.0-no-arms.jar`。
- **兼容与测试隔离**：不自动迁移旧版《仙凡劫》/ NeoForge 存档、玩家进度、地图设施或个人 HUD，也不可让新旧模组共存于同一实例；开发验证一律使用隔离的新测试世界。

## 核心玩法与架构规则

- **阵营与对局**：守护为蓝方（`guardian`）、毁灭为红方（`destruction`），双方共享 15 名正式角色 / 120 个候选技能。支持 3v3 单路「樱隙前线」（每方两塔、一水晶、一泉水，13 个野怪点）和 5v5 三路；`H` 打开大厅，`C` 打开个人面板，长按鼠标中键打开信号轮盘。
- **角色与构筑**：正式角色上限 20 级。每名角色 8 个候选技能（2 被动 / 2 常规 Q·W / 2 主要 / 2 终极），被动、主要和终极互斥二选一，两个常规均可学习，完整构筑为 1 被动 + 4 主动。被动在英雄 1、4、7、10、13 级自动升阶，终极在 4、8、12 级开放投点。
- **成长与经济**（[ADR 0012](../../../docs/adr/0012-role-stat-growth-budget.md)）：
  - 从 2 级起按角色线性成长，物攻、法强、物防、魔抗的每级增量总预算为 30 点；攻速、生命回复、法力回复按角色分档成长（攻速硬上限 2.0）。
  - 涉及额外物攻的物理技能以同角色 **1 级固有物攻** 为基线；四法师（墨尘、寒泽、青萝、云笙）魔法弹普攻随法强增量成长。
  - 金币属性分为力量、智慧、攻速、防御、急速和移速；前五项第 4 点选专精、第 8 点强化。移速独立定价 600 金/点，开战 8 分钟后每点收益从 `0.0025` 自动提升至 `0.005`。
- **服务端权威与时间模型**（[ADR 0001](../../../docs/adr/0001-local-action-time.md)）：
  - 伤害、目标合法性、冷却、蓝耗与位移由服务端权威裁定，客户端不得替代校验。
  - 刻衡局部缓时经 `ActionTime` 按对象及来源推进受支持的行动与弹体（`action_tick`）；技能冷却、效果持续时间及已布场地的周期效果按真实时间（`real_tick`）推进。
- **纯无手第一人称与美术**（[ADR 0009](../../../docs/adr/0009-first-person-weapon-kinematics.md)）：
  - 启用万象玩法时采用纯无手持械，隐藏本人手臂与袖口，保留武器、副手物品与特效；第三人称持械不受影响。
  - 统一以右主手定义真实握点、轨迹、准星留白与当前动作衔接，左主手关于矢状面镜像；单渲染帧按「待机 → 主动动作 → 接触与后坐 → 程序化微动态」只推进一次状态，贴刃光与镜头微联动从同帧只读姿态取样。
  - 精细模型配高清硬边像素特效，动作贴合实际生效、出膛或停点；各角色依靠武器轮廓、动作节奏与主题辨认。

## 首选代码入口与专项路由

以下 Java 路径均相对 `src/main/java/com/myriad/`：

| 要改的内容 | 首选入口 |
| --- | --- |
| 角色登记、技能绑定、分支与加点 | `character/CharacterType.java`、`character/rework/FirstGroupSkills.java`、`src/main/resources/data/myriad/role_rework/` |
| 单个技能、施法、选点与位移 | `character/skills/<角色ID>/`、`character/ability/AbilityRuntime.java`、`AbilityTargeting.java`、`ActionTime.java` |
| 成长、购点、普攻、伤害与护盾 | `character/rework/FirstGroupGrowth.java`、`player/LevelSystem.java`、`combat/VanillaMeleeAttack.java`、`MagicBullet.java`、`DamageCalc.java`、`player/ModShieldSystem.java` |
| 对局、地图、兵线、玩家状态 | `game/GameManager.java`、`MatchArena.java`、`LaneSystem.java`、`player/PlayerDataProvider.java` |
| UI、第一人称与资源 | `client/gui/`、`client/HudOverlay.java`、`MyriadClient.java`、`client/firstperson/`、`src/main/resources/assets/myriad/` |

- `FirstGroupSkills` 为历史类名，实际覆盖全部 15 名正式角色；修改具体技能前，先核对实际绑定关系，再改对应角色的独立技能类，避免误改退役或未调用的旧类。
- 15 角色 ID 对照表、核心文档索引与常用命令速查见 [架构与索引参考](references/architecture.md)。
- 按专项领域继续路由：
  - 数值、快照与平衡评审：使用 `myriad-balance` 技能（入口见 [snapshot.md](../../../docs/balance/snapshot.md)、[roster-modes.md](../../../docs/balance/roster-modes.md)）。
  - 音效与技能图标：使用 `myriad-audio` 与 `myriad-skill-icons`。
  - 多层高清 2D 与模型主体特效：见 [layered-vfx.md](../myriad-neoforge/references/layered-vfx.md)。
  - GitHub Issue 与分流标签：操作 `xOyMoveO/MYRIAD` 工单前先读 [issue-tracker.md](../../../docs/agents/issue-tracker.md) 与 [triage-labels.md](../../../docs/agents/triage-labels.md)。

## 构建、验证与交付纪律

Windows PowerShell 构建与独立服务端专项入口（详见 [docs/fabric/README.md](../../../docs/fabric/README.md)）：

```powershell
.\gradlew.bat build
.\gradlew.bat runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:first_group
```

- 专项存在共享状态，必须按 `-PgameTestFilter` 逐项在独立 JVM 中串行执行，等待结束后核对 `build/reports/fabric-gametest.xml` 中的实际匹配数、完成数与通过/失败用例，不能只看 Gradle 退出码。
- 交付或交接时必须严格分开列明：**源码状态 / 构建结果 / 自动检查结果 / 安装状态 / 实机验收状态**。自动化检查与截图不能替代视觉、音效、手感、流畅性与实战平衡的人工实机验收结论。
