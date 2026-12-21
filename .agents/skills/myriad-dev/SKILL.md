---
name: myriad-dev
description: 万象 MYRIAD 跨系统开发、共享运行时、持久化、网络、对局地图和构建规范。角色精修优先走 myriad-character，单独实机采集走 mcpfabric-client-acceptance。
---

# 万象 MYRIAD 开发指南

## 开工前核对

1. 先核对当前 Git 工作分支、`HEAD` 提交与工作区状态；不在 `main` 上直接修改或直推，所有变更建独立分支经 PR 合入远端 `main`。
2. 必读协作与领域文档：[AGENTS.md](../../../AGENTS.md)、[协作开发与内部命名.md](../../../docs/协作开发与内部命名.md)、[GLOSSARY.md](../../../GLOSSARY.md) 与 [domain.md](../../../docs/agents/domain.md)。
3. 创建或更新 PR 前，按当前分支的实际代码、配置和入口核对根目录 [README.md](../../../README.md)；不一致则在同一 PR 中同步。

## 平台与身份边界

- **平台配置**（以 [gradle.properties](../../../gradle.properties) 为准）：Minecraft `26.3` / Fabric Loader `0.20.1` / Fabric API `0.166.2+26.3` / Loom `1.18.4` / Gradle Wrapper `9.7.0` / JDK `25`。
- **内部标识**：Fabric ID 为 `six_myriad`，资源命名空间为 `myriad`，Java 包为 `com.myriad`，入口为 `Myriad` / `MyriadClient`，游戏命令为 `/myriad`，网络协议版本号以源码为准（联机双端必须保持版本匹配），无手臂发行包位于 `build/libs/`（文件名以 `gradle.properties` 的 `mod_name` 为准）。
- **兼容与测试隔离**：不自动迁移旧版《仙凡劫》/ NeoForge 存档、玩家进度、地图设施或个人 HUD，也不可让新旧模组共存于同一实例；开发验证一律使用隔离的新测试世界。

## 核心玩法与架构规则

- **阵营与对局**：守护为蓝方（`guardian`）、毁灭为红方（`destruction`），双方共享[现役角色池](../../../docs/协作开发与内部命名.md)。支持 3v3 单路「樱隙前线」（每方两塔、一水晶、一泉水，13 个野怪点）和 5v5 三路；`H` 打开大厅，`C` 打开个人面板，长按鼠标中键打开信号轮盘。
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

## 按改动范围查阅

- **角色与接入**。题材不限于修仙，未经明确要求保留现有名称和主题。按 `CharacterType`、`FirstGroupSkills`、`FirstGroupGrowth`、`LevelSystem` 追踪绑定，不恢复符石或历史全局动作系统。每个角色独立目录、每个技能独立文件，共享原语不按角色或技能堆叠分支。玩家文本同步中英文语言资源。
- **加点与伤害**。被动免费选一、上限 5，旧局退款见 [ADR 0014](../../../docs/adr/0014-passive-rank-migration.md)。两项常规上限各 5，主要上限 7，终极上限 3，四主动合计 20 点。升级不自动回满血蓝，HUD、冷却和浮窗解析所选分支。训练免金仍推进报价，金币属性不加生命。物理技能按定义取总物攻或额外物攻，智慧影响对应法术、治疗和护盾。暴击为 1.5 倍，多段分配单次收益，派生伤害不可循环触发自身或再次暴击。统一走伤害减免、按来源隔离的模组护盾和有效伤害事件，不以原版吸收心代替。
- **动作与目标**。非瞬移位移走 `AbilityRuntime` 与 `DashController` 逐刻扫掠、同步速度，真瞬移校验落点。死亡、换角、退出、关闭模组或重置时释放速度与客户端控制。地面技预览和确认共用 `requiresStandingPoint` 与 `AbilityTargeting` 的范围和净空检查，取消不扣蓝或进入冷却。多充能逐层恢复同步，二段分别绑定图标与窗口，避免重复收费。攻击技能排除友军和建筑，拆塔走普攻。改技能特效前先读下方分层规范，控制粒子量和遮挡。
- **持久化与地图**。`network/NetworkSetup` 复核选角和客户端请求。`PlayerData` 与 `PlayerDataProvider` 的改动核对 `copyStateFrom`、序列化、同步、重连和跨开关恢复。`GameManager` 管理阶段和队伍。3v3 和 5v5 可共用存档，设施经 `MatchArena` 路由，不擅自重建或覆盖地图。关闭模组时恢复原版界面、属性、队伍与世界位置，覆盖离线重连，隔离原版规则。

## 首选代码入口与专项路由

- **全仓目录索引与文件落位规范**：按功能查主源码、GameTest、工具目录，或决定新文件/子包落位，统一查阅 [codebase-map.md](../../../docs/fabric/codebase-map.md)。
- **角色修改必检触点**：新增或重做角色前先读 [character-touchpoints.md](../../../docs/fabric/character-touchpoints.md)。
- `FirstGroupSkills` 为历史类名，实际覆盖全部现役角色；修改具体技能前，先核对实际绑定关系，再改对应角色的独立技能类，避免误改未调用的旧类。
- 角色 ID 对照表、核心文档索引与常用命令速查见 [架构与索引参考](references/architecture.md)。
- 按专项领域继续路由：
  - 数值、快照与平衡评审：使用 `myriad-balance` 技能（入口见 [snapshot.md](../../../docs/balance/snapshot.md)、[roster-modes.md](../../../docs/balance/roster-modes.md)）。
  - 新增音频时用 `myriad-audio`，制作图标时用 `myriad-skill-icons`。
  - 多层高清 2D 与模型主体特效：见 [layered-vfx.md](../myriad-neoforge/references/layered-vfx.md)。
  - GitHub Issue 与分流标签：操作 `xOyMoveO/MYRIAD` 工单前先读 [issue-tracker.md](../../../docs/agents/issue-tracker.md) 与 [triage-labels.md](../../../docs/agents/triage-labels.md)。

## 构建、验证与交付纪律

修改代码后运行 `bash ./gradlew build` 与 `python tools/fabric/verify-fast.py`，按影响面补专项、合成场地或客户端检查。代码审查时读根目录 `CODING_STANDARDS.md`。

Windows PowerShell 构建与独立服务端专项入口（详见 [docs/fabric/README.md](../../../docs/fabric/README.md)）：

```powershell
.\gradlew.bat build
.\gradlew.bat runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:first_group
```

- 批量执行用 `python tools/fabric/run-ci-gametests.py --hero <id>`，用 `--list` 预览。手动执行时按 `-PgameTestFilter` 逐项在独立 JVM 中串行执行，等待结束后核对 `build/reports/fabric-gametest.xml` 中的实际匹配数、完成数与通过/失败用例，不能只看 Gradle 退出码。
- 交付或交接时必须严格分开列明：**源码状态 / 构建结果 / 自动检查结果 / 安装状态 / 实机验收状态**。自动化检查与截图不能替代视觉、音效、手感、流畅性与实战平衡的人工实机验收结论。
