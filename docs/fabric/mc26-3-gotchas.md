# Minecraft 26.3 / Fabric 平台陷阱与本地快检

本文件只记录无法通过阅读单文件直接推断的 MC 26.3 / Fabric `0.166.2+26.3` 平台反直觉陷阱，避免重复做字节码排查或踩中首帧崩溃。

## 1. 天空、雾效与世界渲染 API（MC 26.3 已移除旧接口）

- `DimensionSpecialEffects` 与 `WorldRenderEvents` 在 MC 26.3 / Fabric `0.166.2+26.3` 中**不存在**。
- 基础天空、雾效、星光与环境光由数据包 `data/myriad/dimension_type/*.json` 的 `skybox`（`"none" | "overworld" | "end"`）与 `attributes`（`EnvironmentAttributes`，如 `minecraft:visual/sky_color`、`fog_color`、`star_brightness`、`fog_start_distance`、`fog_end_distance`）驱动。
- 自定义天空或世界绘制挂接 `net.minecraft.client.renderer.SkyRenderer` 或 Fabric `net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents`（`COLLECT_SUBMITS` / `AFTER_TRANSLUCENT_FEATURES`）。

## 2. `RenderPass` 内禁止延迟上传 GPU 纹理

- MC 26.3 的渲染管线处于激活 `RenderPass`（如 `SkyRenderer.renderEndSky`）时，调用纹理加载/上传会立即抛出 `IllegalStateException: Close the existing render pass before performing additional commands`。
- **做法**：自定义渲染器所需贴图与 GPU 缓冲必须在构造器、资源重载回调或 `extractRenderState`（开启 `RenderPass` 之前）完成预加载（`preload()`），渲染回调内只绑定与提交绘制。

## 3. 客户端命令拦截清单

- `MyriadClient.allowCommand`（通过 `ClientSendMessageEvents.ALLOW_COMMAND`）会在客户端本地吞掉匹配的 `/myriad ...` 命令，使其不会发往服务端。
- `/myriad settings` 打开服务器管理，服务端命令树为其提供补全。个人选项从原版「选项 → 万象设置」进入，无需联机。
- 新增或修改 `/myriad` 服务端命令前，先核对 `MyriadClient.allowCommand` 是否拦截了同名命令或前缀。

## 4. 自定义维度与 GameTest 时序

- 原版 `GameTestServer`（`runGameTestServer`）**不加载**模组自定义维度（如 `myriad:training_ground`、`myriad:lobby`）。
  - 服务端自定义维度行为验证使用 `runArenaFixtureServer`（合成独立服夹具）。
  - 客户端渲染帧与 Mixin 烟测使用 `python tools/mcpfabric/dev-session.py smoke`（加载真实单人世界并在主世界与所有 `myriad:*` 自定义维度各渲染 5 帧，不代签主观视觉）。
- 无人值守的标题页断言用 `python tools/mcpfabric/dev-session.py check`。本轮报告通过后正常退出。世界测试和渲染烟测保持各自的生命周期。
- 普通 `runGameTestClient` 只在 `CLIENT_STARTED` 标题页运行资源与纯逻辑断言，**不会**触发世界渲染帧。

- 同一 GameTest 中并行运行多个场景时，按攻击轨迹和受击范围隔开场地。需要在回调里继续安排下一步时，用 `h.startSequence().thenExecuteAfter(...)`。26.3 遍历 `runAfterDelay` 的回调表时，嵌套写入可能让其他场景的回调推迟到下一刻。对时序敏感的步骤用 `h.getTick()` 核对实际执行刻。
- `SERVER_STOPPED` 清理未完成施法时，区块已关闭。观察者通知应在视线射线检测前检查服务器状态，避免关服时等待区块加载。

### 樱隙兵线回归

26.3 的 `addTicketWithRadius` 从 FULL 等级 33 扣减半径。半径 1 的道路票只保证中心区块的方块模拟。小兵进入新区块时，`CombatChunks.hold` 为该区块续上半径 2 的实体模拟票。只看服务端坐标可能漏掉追踪中断，需要同时观察原版 `ServerEntity.getPositionBase()`。测试里手动调用 `sendChanges()` 会掩盖漏发。

`cherry_minion_route` 默认使用合成走廊检查临时封路、绕行和交战。验证[樱隙前线 3v3 缩小版](../../maps/cherry-rift-frontline/3v3-scaled/README.md)时，将 `MYRIAD_WORLD` 指向获授权的存档根目录。复用[只读地图导入器](../../tools/balance/replay/AI_MATCHES.md#使用指定地图)，每次生成一次性副本。

```bash
meta=$(uv run --offline tools/arena-check/prepare_ai_map.py --world "$MYRIAD_WORLD") &&
run=$(printf '%s' "$meta" | python -c 'import json,sys; print(json.load(sys.stdin)["runId"])') &&
scenario=$(printf '%s' "$meta" | python -c 'import json,sys; print(json.load(sys.stdin)["scenarioId"])') &&
bash ./gradlew --offline --max-workers=1 --no-parallel runGameTestServer -PmyriadGameTests \
  -PgameTestFilter=myriad:cherry_minion_route -PaiMapRun="$run" -PaiScenario="$scenario"
```

导入模式在首波行军时逐刻采样 8 只小兵的追踪位置，再检查双方交战。随后从首波快照恢复指定单位，隔离塔火和其他小兵，检查双向转角、塔侧归线、受阻与恢复。对照日志中的 `[ai-map]`、`[minion-tracking]`、`[minion-route]` 和 `[minion-wall]`。这些是服务器检查，客户端画面与真实网络延迟另行验收。

## 5. 超出 48×48×48 的 `.nbt` 结构导出

- 48³ 体积限制仅存在于原版 `StructureBlockEntity`；服务端直接调用 `StructureTemplate.fillFromWorld(level, origin, size, ...)` + `template.save(new CompoundTag())` + `NbtIo.writeCompressed(tag, path)` 无 48³ 上限。
- Python 离线生成 `.nbt` 结构可零依赖纯标准库写出（`gzip` + `struct`，参考 `tools/arena-check/build_test_structure.py`），统一使用 `python` 命令运行。

## 6. `EntityModel` 与 `ItemDisplay` 坐标系速查

- **`EntityModel`（`ModelPart`）**：`+Y` 向下、`-Z` 向前、`+X` 向右。对默认沿 `+Y` 下垂的手臂，**负 `xRot`** 向前抬举（`-π/2` 为水平前指），**正 `xRot`** 向后甩动；绕脚底 `body.xRot` 须克制，避免整具模型僵直前倒。
- **`ItemDisplay`（`ItemDisplayContext.FIXED`）**：JSON 坐标 `(8, 8, 8)` 映射到 `PoseStack` 原点 `(0, 0, 0)`，每 `16` JSON 单位等于 `1.0` 局部单位；`DisplayRenderer.ItemDisplayRenderer.submitInner` 先执行 `poseStack.rotate(Axis.YP, Math.PI)` 再提交 `state.item` 且不 pop，尾部（`@At("TAIL")`）可直接在同一局部空间叠加分层子模型。
- **MC 1.21.11 / 26.3 模型旋转**：JSON 使用 `EulerXYZRotation`（`x`/`y`/`z` 键而非旧版 `axis`/`angle`）；新增或重做模型通过 `tools/model-check/check_coplanar.py --strict` 验证零共面。

## 7. 本地快速确定性检查

提交或送审前运行 `verify-fast.py`。本地检查包含资源、命名空间、文档、模型共面、术语、脚本路径、角色覆盖与协议变化。远端检查范围见 [CI 工作流](../../.github/workflows/build.yml)。

```sh
python tools/fabric/verify-fast.py
# 附带发行 JAR 审计时（产物名以 gradle.properties 中的 mod_name 为准）：
python tools/fabric/verify-fast.py --jar build/libs/<mod_name>.jar
# 启用本地提交前自动快检护栏（每次 commit 自动运行 verify-fast.py）：
git config core.hooksPath .githooks
```

## 8. Java 大文件 AST 导航与 MC 26.3 类/源码速查

已知文件可给出相对当前目录的路径或绝对路径。`outline`、`symbol` 和 `batch` 也接受类名，按 `src/` 与 `tools/` 中的 Java 文件定位，可用 `com.myriad.client.duel.DuelLobby`、`client-adapter:MyriadInputBridge`、`Outer$Inner`。内部声明按文本定位所在文件，符号以 AST 为准。重名会列出候选路径。查询中有文件或符号未命中时返回非零，其他命中结果仍可用。

```sh
# 查看多个类的骨架与行号。加 --fields 同时列出字段。
uv run tools/fabric/code-nav.py outline GameManager AiMacroPlanner
# 先比较签名，再去掉 --sig-only 看完整实现。
uv run tools/fabric/code-nav.py batch 'WindEyes#snapshotFor' 'RivetRework#bind,handleInput' --sig-only
uv run tools/fabric/code-nav.py symbol RivetRework bind handleInput
# 按定义查找，跳过注释、字符串和调用。
uv run tools/fabric/code-nav.py find tick src/main/java/com/myriad/game --kind method
# 在 Loom 缓存中查找原版类，优先读取已有源码，否则调用 javap。
uv run tools/fabric/code-nav.py mc MouseHandler --find
uv run tools/fabric/code-nav.py mc MouseHandler --member turnPlayer --code
```

统一入口 `python -B tools/fabric/code-nav.py doctor` 报告当前解释器、解析器和 nbtlib。AST 命令缺依赖时尝试 NAV_PYTHON 或离线 uv。原版内部类用 `mc 'ChunkMap$TrackedEntity' --find`。角色关系区分直接引用和命名推断，动态绑定仍要核实。

### 缓存只读或未安装 uv

遇到 `Could not acquire lock` 时先看下一行的路径和原因。若 uv 无法写缓存，`--offline` 仍会尝试创建锁。下面三个入口只需 Python 3.10+，`-B` 禁止生成字节码缓存。`text` 按字面查找，结果包含调用与注释。

```sh
python -B tools/fabric/code-nav.py locate GameManager HeroArchiveScreen
python -B tools/fabric/code-nav.py text GameManager rosterView --limit 5
python -B tools/fabric/code-nav.py hero sulan
```

若受限任务需要精确的语法树查询，可以在任务开始前给独立 Python 环境装好脚本声明的两项依赖。将 `NAV_PYTHON` 指向该环境的解释器。第一条命令在可写环境运行，`--offline` 要求本机已缓存依赖。第二条命令可在只读环境运行，跳过 uv 初始化。

```sh
uv pip install --offline --python "$NAV_PYTHON" 'tree-sitter>=0.23.0' 'tree-sitter-java>=0.23.0'
"$NAV_PYTHON" -B tools/fabric/code-nav.py outline GameManager
```

也可将 `UV_CACHE_DIR` 指向当前任务可写且已有依赖的缓存，继续使用 `uv run --offline`。
