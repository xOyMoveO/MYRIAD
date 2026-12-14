# 万象 MYRIAD 架构与索引参考

## 16 名正式角色显示名与内部 ID

注意：`yingxiao`（夜影）与 `xuanchen`（墨尘）并非拼音直译，定位路径时切勿凭中文名猜测。

| 显示名 | 内部 ID | 显示名 | 内部 ID |
| --- | --- | --- | --- |
| 影刹·夜影 | `yingxiao` | 雷部·天刑 | `tianxing` |
| 火部·焚诀 | `fenjue` | 玄阵·墨尘 | `xuanchen` |
| 风部·素岚 | `sulan` | 御剑宗师·凌渊 | `lingyuan` |
| 霜部·寒泽 | `hanze` | 丹心·青萝 | `qingluo` |
| 破军·赤霄 | `chixiao` | 灵契·云笙 | `yunsheng` |
| 居合·朔 | `shuo` | 时律·刻衡 | `keheng` |
| 虹轨·伊珂 | `yike` | 铆钉·战场筑垒师 | `rivet` |
| 落霞 | `luoxia` | 渡卫·岑渡 | `cendu` |

## 核心文档与 ADR 索引

| 主题 | 文档路径 |
| --- | --- |
| 协作约定与分支流程 | [AGENTS.md](../../../../AGENTS.md) |
| 文档索引与目录治理 | [docs/README.md](../../../../docs/README.md) |
| 协作开发与内部命名 | [协作开发与内部命名.md](../../../../docs/协作开发与内部命名.md) |
| 领域术语表 | [GLOSSARY.md](../../../../GLOSSARY.md) |
| Fabric 26.3 开发与复现 | [docs/fabric/README.md](../../../../docs/fabric/README.md) |
| 局部行动进度（缓时）ADR | [0001-local-action-time.md](../../../../docs/adr/0001-local-action-time.md) |
| 纯无手第一人称运动学 ADR | [0009-first-person-weapon-kinematics.md](../../../../docs/adr/0009-first-person-weapon-kinematics.md) |
| 角色固有属性成长 ADR | [0012-role-stat-growth-budget.md](../../../../docs/adr/0012-role-stat-growth-budget.md) |
| 现行平衡快照与对局模式 | [snapshot.md](../../../../docs/balance/snapshot.md) · [roster-modes.md](../../../../docs/balance/roster-modes.md) |
| 资产许可范围 | [LICENSE-SCOPE.txt](../../../../src/main/resources/META-INF/LICENSE-SCOPE.txt) |

## 常用开发与验证命令（Windows PowerShell）

在仓库根目录执行（Linux / macOS 将 `.\gradlew.bat` 替换为 `bash ./gradlew`）：

```powershell
# 全量编译主源码与 GameTest 源码（产物位于 build/libs/，文件名以 gradle.properties 的 mod_name 为准）
.\gradlew.bat build

# 独立服务端专项（按 filter 逐项独立 JVM 串行运行，结束后核对 build/reports/fabric-gametest.xml）
.\gradlew.bat runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:first_group
.\gradlew.bat runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:melee_arc
.\gradlew.bat runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:shuo_pilot
.\gradlew.bat runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:roster_b
.\gradlew.bat runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:yike
.\gradlew.bat runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:rivet
.\gradlew.bat runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:damage_growth

# 导出平衡快照（build/balance/）与发行包审计（build/ci-release/）
.\gradlew.bat exportBalanceSnapshot
python tools/fabric/prepare-ci-release.py

# 命名空间旧标识审计（<mod_name> 取自 gradle.properties）
python tools/fabric/check_namespace.py --jar build/libs/<mod_name>.jar
```
