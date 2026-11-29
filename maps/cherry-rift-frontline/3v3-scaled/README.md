# 樱隙前线 · 3v3 缩小版

[下载 3v3 地图存档 ZIP](cherry-rift-frontline-3v3-90pct.zip)

地形从 320 × 237 格缩到 **288 × 213 格**，保留中央樱花花池、两条首领桥和 13 个营地。双方一塔到二塔为 45 格。存档预选 3v3、自带 `cherry_v3` 对局节奏，并绑定[本版小地图底图](myriad_arenas/3v3/myriad_minimap.json)。

## 打开与开局

1. 用 Minecraft Java 26.3、Fabric API 和本版万象（联机协议 36），把压缩包内的 `Cherry_Rift_3v3_90pct` 目录解压到独立实例的 `saves/`。不要覆盖原存档；服务器则把独立世界目录设为本世界。
2. 打开该世界，执行 `/myriad mod on`，再用 `/myriad arena` 核对当前模式为 3v3。按大厅键（默认 H）加入队列。
3. 默认由六名玩家开局；两人或四人排队时可提议开小局。塔、水晶和野怪由模组生成，不需要恢复建筑展示版数据包。

这个 ZIP 是地形与配置的分发副本，不含玩家资料、个人 HUD、实体存档、历史比分或对局检查点。旧版复活泉数据包不会随此副本启用。

## 校验与重新打包

离线核对 8 个主世界地区文件、1,064 个兵线净空点、13 个营地、塔位和建筑攻击视线。验证用合成世界覆盖了网络与界面，未在本分发存档内进行真人整局。

```text
python -m pip install nbtlib
python tools/arena-check/package_cherry_scaled.py <已校验的缩小版存档目录> <尚不存在的输出ZIP路径>
```
