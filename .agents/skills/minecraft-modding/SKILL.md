---
name: minecraft-modding
description: 用于新建独立 Minecraft Fabric 模组、迁移到 Fabric、配置 Loom 及排查通用注册、资源和网络问题。万象仓库的平台接入使用 myriad-fabric。
---

# Minecraft Fabric 开发

1. 先确认目标 Minecraft 版本。从 gradle.properties、构建脚本、Wrapper 和 fabric.mod.json 核对 Loader、Fabric API、Loom 与 JDK。新工程从 [Fabric 模板](https://fabricmc.net/develop/template/) 选择目标版本，保留 Wrapper。
2. 按 [Fabric API 接入](references/fabric-api.md) 区分公共与客户端入口，再按[功能检查表](references/common-patterns.md)补齐注册、资源和测试。迁移时先列出已有 ID、存档键和网络格式，逐项验证兼容性。
3. 在工程根目录运行 `.\gradlew.bat build` 或 `./gradlew build`。常规单模块 Loom 项目也可用 Bash 执行本技能的 [check-build.sh](scripts/check-build.sh)，检查清单、构建和产物。多模块项目按实际子工程选择任务。
4. 通过 Wrapper 的 `tasks --all` 确认可用启动与测试任务。检查客户端和独立服务端的加载日志，记录首个异常及触发步骤。

万象的版本、运行会话和验收步骤见 [myriad-fabric](../myriad-fabric/SKILL.md)。
