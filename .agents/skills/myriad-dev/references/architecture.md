# 万象 MYRIAD 架构与索引参考

角色名与 ID 以[协作说明](../../../../docs/协作开发与内部命名.md#角色显示名与内部-id)为准。夜影为 `yingxiao`，墨尘为 `xuanchen`。工程文档与 ADR 按[领域入口](../../../../docs/agents/domain.md)定位。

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
