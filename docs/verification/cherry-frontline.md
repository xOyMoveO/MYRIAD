# 樱隙前线双桥版的实装与验证

[对局存档与校验值](../../maps/cherry-rift-frontline/3v3-frontline/README.md) · [战术小地图](../../maps/cherry-rift-frontline/minimap.md) · [草丛与反侦查](../design/cherry-brush.md)

## 对照条件

新世界的导入指纹以 [release.json](../../maps/cherry-rift-frontline/3v3-frontline/release.json) 为准。该版本前缀为 `ee45d17bac3a921d`。实际开战要核对 `[ai-map]` 与 `[cherry-tempo]` 的 `CHERRY_V3`，不能凭等待态或目录名称判断。保留 11 点单中路、双塔、泉水、水晶和 13 个刷新点。四组双小野、四只中野和一只裂隙蟹共九处营地。小野首刷 20 秒，中野 40 秒，首蟹 4 分钟。没有更改金币、经验、塔属性、角色强度和首领增益。

## 地形与路线

[坐标表](../../tools/arena-check/cherry_frontline.json)使用 X、Z 方块坐标。两处庭园与两处工业区各有一个高台。上坡可逐级走到 Y83，侧边可以单向跳落。北樱采用高冠、南樱分成双冠，东西断碑沿用原来的眼高遮挡。庭园前移小野并补后门。工业区保留两扇门，用机房隔开侦察机和重装步行机。每片战术草占地 5×3 格，边界按脚点判断。装饰草不参与隐蔽判定。

下表是从解包地形估算到蟹心 (29,46) 的水平格数，每格用保守双向行走模型，八邻、对角不切穿墙角、单步高差至多一格。格数按直行为 1、对角为 √2 累加。封桥试算把整段桥面从通行网格去掉。起点依次取外塔侧兵线 (−46,41) 与 (46,−41)、内弯 (−16,14) 与 (16,−14)、泉水 (−138,35) 与 (138,−35)。每组数按守护、毁灭排列。技能、体积挤占、跳跃、首个可攻击点和撤离另做引擎验证。

| 起点 | 双桥开放 | 仅东桥 | 仅西桥 |
|---|---:|---:|---:|
| 外塔旁兵线 | 97.0 / 96.0 | 105.4 / 96.0 | 97.0 / 121.2 |
| 中路内弯 | 64.9 / 66.0 | 72.0 / 66.0 | 64.9 / 85.3 |
| 泉水 | 186.5 / 156.9 | 194.9 / 156.9 | 186.5 / 188.4 |

从中心到蟹心约 60.9 格。两侧前线接近，毁灭从泉水回场仍近约 30 格。东桥封锁对毁灭影响更大。两项影响处在不同战况，分别观察。每对大小营地之间的眼高视线都由实体遮挡隔开。广场东南 (19,18) 只能直视东桥中点，前压至各自桥头才能看到本桥和蟹心。检查见 [发行包回归](../../tools/arena-check/test_package_cherry_scaled.py)。

## 自动复验

用 JDK 25，在干净解包副本首次开局之前设置 `WORLD` 为世界根目录。每个导入专项都单独准备一次场地。运行时只导入六配置和主世界静态地形，保留原存档。示例适用于缓存已准备好的环境。

```sh
for test in cherry_minion_route cherry_small_teams ai_frontline ai_full_match; do
    meta=$(uv run --offline tools/arena-check/prepare_ai_map.py --world "$WORLD") || exit 1
    run=$(printf '%s' "$meta" | python -c 'import json,sys; print(json.load(sys.stdin)["runId"])')
    scenario=$(printf '%s' "$meta" | python -c 'import json,sys; print(json.load(sys.stdin)["scenarioId"])')
    ./gradlew --offline --no-parallel --max-workers=2 runGameTestServer -PmyriadGameTests \
        "-PgameTestFilter=myriad:$test" "-PaiMapRun=$run" "-PaiScenario=$scenario" \
        "-PgameTestReport=build/reports/$test.xml" -PbalanceMap=3v3-frontline || exit 1
done
```

- `cherry_minion_route` 检查两方兵线、交战、绕障、受阻恢复与跟踪更新。
- `cherry_small_teams` 用正式队列分别开启两人、四人局，检查无 AI 补位、塔晶、经济、反隐与伤害。导入版本检查六片草的 90 个脚位和进出动作。普通合成场地只验证自己的草区。
- `ai_frontline` 保留接应、推塔和首领近战等受控场景。西工业区要实际走到侦察机、获得击杀收益并回线。另从双方内弯分别前往蟹岛，再各封一次近桥。受控席位指定目的地，由实际导航、运动、感知与攻击接口完成选路、过桥、扣血和返回。检查 `[wing-route]`、`[bridge-passage]` 及 XML。换桥专项在一次性世界临时砌墙并重建路网，技能冰墙另由 `ai_fair_vision_micro` 覆盖。
- `ai_full_match` 采用六名 AI 自然开局与摧晶。加 `-PaiSeed=371` 并分别用 `-PaiSwap=false`、`-PaiSwap=true` 做同阵容换边。用 `-PpairBalanceSnapshot=true` 核对地形与规则。记录首塔、击蟹、拆晶和经济采样，超时单列。
- 普通合成场地另跑 `brush_sight`、`tactical_attack`、`match_void`、`rift_crab_minimap`、`tactical_map`、`ai_perception`、`ai_fair_vision_micro`、`ai_grid_warmup`。按实际测试名称分别起进程。隐身和草丛需分别检查。锁定、攻击落空、毒跳、护盾、自动炮位、真视失效和同队不同难度均有不同的判断时点。

## 客户端与人工验收

分别运行以下两项独立的隐藏客户端验收。

```sh
MYRIAD_FRONTLINE_MINIMAP=1 python tools/mcpfabric/dev-session.py smoke
MYRIAD_TOWER_CAPTURE=frontline python tools/mcpfabric/dev-session.py smoke
python tools/mcpfabric/dev-session.py status
```

第一项在可控合成场地重放重叠与分散移动。第二项校验发行包 SHA 后解到一次性目录，实际启动一名客户端玩家和五个 AI 的对局。检查草外、草内、不同 GUI 缩放和塔晶血条，并在一次性副本加墙确认服务器与客户端同时撤销视线。塔座可能挡住瞄向塔底的射线，判定以能看到的塔身为准。

### 本版观察样本

| 场景 | 结果 |
|---|---|
| 少人对局 | 1v1 和 2v2 都以零 AI 启动。逐片检查出草、回草、施放真视和伤害判定 |
| 清野与回防 | 西侧工业区在两轮受控场景分别用 533、538 刻取得击杀收益并回到兵线。紧急回防情形在第 65 刻施压，第 70 刻切换回防 |
| 双桥往返 | 一轮中守护、毁灭在第 178、180 刻首次命中，第 355、394 刻回线。封各自近桥后改走另一侧，第 245、289 刻首次命中，第 473、580 刻回线。四次均无跌落 |
| 实际存档 | 开战采用 V3。GUI 2、3、4 的地图标定、11 个兵线点与 21 个静态标记对应。草内收到隐蔽提示，墙后塔血条消失 |
| 合成运动 | GUI 2、3、4 的拥挤场景共 717 帧，两名受测英雄在 714 个连续帧间隔均移动，可见敌人头像最大单帧横移为 0.277 像素。另对照分散站位 240 帧，失视后 30 帧不显示敌方头像 |

以上数据只描述本次场地、固定输入和视角。战术草边界以实际脚点为准。常驻小地图中多名英雄靠近时会遮住部分道路，可以展开查看。

### 人工检查

按[底图复现说明](../../maps/cherry-rift-frontline/minimap.md)分别检查 GUI 2、3、4 下的经典小地图和展开图。固定设施数为 21，含 13 个野怪点、四塔、两水晶和两泉水。图标按实际位置标定，拥挤时可局部避让，信号点仍回传原位置。拿看不见的敌人做失视对照时，最后位置不得随敌人移动。再到实际地形中观察草外青碧长叶和浅金穗、草内近叶淡化、挡墙和普通植被对照。直视、战术地图共享情报、可锁定和手动盲打分别复核。

六名真人换边打完整局。以开战至水晶摧毁计时。关注 3:55 第六波出兵与 4:00 首蟹的冲突，记录单人短清与转中野的漏兵、两桥回防、首领后 90 秒推进、塔血和反打机会。1v1 与 2v2 另记无专人游走时的守线和反侦查。自动化和样本用时仅用于发现问题。真人的辨路、交战手感、不同设备流畅度与攻守平衡由实际玩家确认。
