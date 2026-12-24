---
name: myriad-fabric
description: 用于万象 MYRIAD 的 Fabric 平台接入、Loom 依赖升级、模组初始化、注册、网络载荷、Mixin 和双端加载问题。涉及分层战斗特效时提供项目图例。
---

# 万象 Fabric 接入

先按 [myriad-dev](../myriad-dev/SKILL.md) 核对工程约定。按[目录索引](../../../docs/fabric/codebase-map.md)定位现有实现，优先扩展已有注册点。

## 确认版本与身份

- 对照 [gradle.properties](../../../gradle.properties)、[build.gradle](../../../build.gradle) 与 [fabric.mod.json](../../../src/main/resources/fabric.mod.json)。当前为 Minecraft 26.3、Loader 0.20.1、Fabric API 0.166.2+26.3、Loom 1.18.4、JDK 25。升级时同步核对清单中的精确版本约束和 Java 工具链。
- 加载器 ID 用 `six_myriad`，资源与网络标识沿用 `myriad`，Java 包沿用 `com.myriad`。保留清单中的 `zero_realm:*` 集成入口。

## 沿注册链修改

1. 从 [Myriad.onInitialize](../../../src/main/java/com/myriad/Myriad.java) 查公共初始化顺序。物品、实体和粒子分别沿 ModItems、ModEntities、ModParticles 注册。服务端事件查 ServerCallbacks。
2. 从 [MyriadClient.onInitializeClient](../../../src/main/java/com/myriad/MyriadClient.java) 查按键、HUD、渲染器和粒子提供器。公共初始化和静态字段不得加载客户端类。
3. 改包先查 [NetworkSetup](../../../src/main/java/com/myriad/network/NetworkSetup.java)。在 register 中按方向注册 TYPE 与 CODEC，客户端接收放在 registerClient，服务端校验发送者和动作合法性。变更线协议时同步更新 NetworkProtocol 与双端测试。
4. 修改注入点先读 [26.3 平台陷阱](../../../docs/fabric/mc26-3-gotchas.md)，核对目标方法签名及 [Mixin 清单](../../../src/main/resources/myriad.mixins.json) 的端侧分组。

## 验收

按 [Fabric 开发与复现](../../../docs/fabric/README.md) 选择检查。先运行 `.\gradlew.bat build`，公共加载或网络变更再跑相关 GameTest，界面和渲染通过 [mcpfabric-client-acceptance](../mcpfabric-client-acceptance/SKILL.md) 验证。说明实际运行的检查及未覆盖的端。

角色精修走 [myriad-character](../myriad-character/SKILL.md)。制作或修改战斗特效前阅读[分层特效规范](references/layered-vfx.md)和[天刑分层图例](references/tianxing-vfx.md)。
