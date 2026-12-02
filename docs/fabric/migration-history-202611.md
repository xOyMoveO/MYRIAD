# 2026-11 平台迁移与阶段交付历史记录

本文件归档自 `docs/协作开发与内部命名.md`，保留 2026-11 期间身份迁移、Fabric 26.3 平台重构及早期角色整合的历史上下文，避免主入口文档膨胀。当前协作规则与源码入口以 `docs/协作开发与内部命名.md` 为准。

## 2026-11-12 身份迁移与命名空间切换

- 对外中文名定为“万象”，英文名 `MYRIAD`，内部 ID、资源命名空间、Java 包与命令前缀统一迁移至 `myriad` / `com.myriad` / `/myriad`。
- 当次迁移为破坏兼容的身份迁移，不自动继承旧版物品、实体、存档键、地图设施 JSON、HUD 设置与网络命名；`tools/check_namespace.py` 用于审计源码、JSON 与发行包中的旧标识残留。

## 2026-11-17 Fabric 26.3 核心交付边界

- 2026-11-17 用户收窄平台迁移轮次范围，聚焦基础联机、核心对局、保存恢复与成功 `build`，性能与细节专项暂缓；最终技术状态见 `docs/fabric/final44-20261117.md`，人工步骤见 `docs/fabric/handoff44-20261117.md`。
- 新 Fabric 玩家数据使用 `myriad:player_data` attachment；个人 HUD 与进行中对局使用独立 Fabric 文件，不导入旧 NeoForge 进度。
- GitHub Actions CI 按决定仅执行 `bash ./gradlew build`，各类专项 GameTest、合成地图夹具与发行审计保留在本地按需执行。

## 角色重做与缓时历史验证索引

- 公共机制与退役角色清理基线：`docs/verification/roster13-foundation10.md`
- 刻衡／伊珂整合验证：`docs/verification/roster13-characters.md`
- 十三人整合验证：`docs/verification/roster13-final28.md`
- 角色兼容矩阵（局部行动时间）：`docs/verification/roster13-hero-time28.md`
- 战场兼容记录（兵线、野怪、箭矢）：`docs/verification/roster13-world-time28.md`
