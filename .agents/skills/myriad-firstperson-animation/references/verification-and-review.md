# 数值门禁、验证命令与盲审验收清单

遵循 `game-dev-combat-animation` 的 **“先量数、后看图、再盲审”** 纪律与 MYRIAD 客户端客观检查体系。

## 1. 渲染前必跑的数值门禁（Measure Before Looking）

在客户端测试或离线预览工具（`tools/firstperson/`）中，对每段动作按 **30 / 60 / 120 fps** 离散采样并验证以下硬性指标：

1. **有限性与连续性**：位置向量 `grip` 与四元数/矩阵全部分量必须 `isFinite()`；连招切换与打断瞬间的相邻帧位移跳变与角速度跳变不得超过预设连续性阈值。
2. **近裁剪与遮挡安全**：武器包围点（尤其是握柄尾端、锤头/矛锷、弓臂）在相机空间 `Z` 轴须保持在近裁剪安全距之外（一般 `z <= -0.25`），且待机/低位收招不得侵入准星中心高优先级视野盲区。
3. **左右手矢状面镜像不变量**：相同 `now` 下采样右主手与左主手矩阵：
   - 平移满足 `left.x == -right.x`、`left.y == right.y`、`left.z == right.z`；
   - 轴向/打击面朝向满足镜像后法线不翻转（无负缩放导致的背面剔除反转）。
4. **接触窗与陈旧回执围栏**：
   - `[contactOpen, contactClose]` 之外收到的 `BASIC_CONTACT` 不得在当前挥击触发顿挫；
   - 动作取消或切换后，`previousLatestStamp` 围栏生效，旧 `serverTick` 回执不得污染下一刀；
   - 连续两次快速触发顿挫时，视觉时间不会倒流或卡死，顿挫结束后动画时间无缝收敛。
5. **周期恢复与状态清理**：换角、死亡、`g1_stun`、切世界或关闭模组后，所有状态（`cut`、残差速度、弹簧、`impactStart`、`fullAt`）必须归零；真实暂停时冻结表现进度，恢复首帧无缝续接。

## 2. MYRIAD 验证入口（按任务选用）

在工作区根目录执行（Windows PowerShell 使用 `.\gradlew.bat`）：

```powershell
# 1. 编译主源码、BalanceSnapshot 与 GameTest 源码
.\gradlew.bat build

# 2. 运行离线 CPU 预览工具（不启动完整客户端即可输出运动学采样/预览图）
.\gradlew.bat -I tools/firstperson/preview.gradle runPreviewTool
# 或指定角色预览工具（如 ShuoHeldPreview / RivetGripPreview / ThunderSwordPreview）
.\gradlew.bat -I tools/firstperson/preview.gradle runPreviewTool -PpreviewTool=RivetGripPreview

# 3. 按需运行对应角色客户端集成测试与截图抓取（每次独立进程）
.\gradlew.bat runGameTestClient -PmyriadGameTests
.\gradlew.bat runGameTestClient -PmyriadGameTests -PmyriadCenduClientTest
```

> 若改动同时影响特效或服务端判定，顺序运行对应服务端专项（不可并发聚合）：
> `.\gradlew.bat runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:cendu`
> `.\gradlew.bat runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:first_group`

## 3. 全分辨率视觉检查与 5 维盲审评分表

截取或导出全分辨率序列帧（含 **待机 / 蓄势起手 / 爆发中段 / 接触顿挫帧 / 连招切入 / 完整收招 / 左主手镜像**）后，按以下 5 项标准独立打分（每项 `0 / 1 / 2` 分，满分 `10` 分，取双盲评审中的较低分并逐条用实际矩阵/坐标数值核实评审意见，严禁仅凭缩略图下结论）：

| 维度 | 2 分标准 | 常见扣分点 |
| --- | --- | --- |
| 1. 构图与剪影（Silhouette & Framing） | 右下角待机克制、准星视野开阔、刃尖/锤面/弦扣轮廓清晰可辨 | 武器体积挡住准星、边缘切屏过深、换手抬手与自定义姿态打架 |
| 2. 阶段节奏与重量（Timing & Weight） | 蓄势沉稳、爆发迅猛、收招有惯性余韵，重量感与兵器设定一致 | 全程匀速线性漂移、停顿机械、重兵器像泡沫塑料 |
| 3. 命中与释放反馈（Impact / Release Read） | 命中瞬间的顿挫/微振/光效与音效同帧对齐，弓仅确认放箭才回弹 | 挥空也顿挫、光效与刀身错位、顿挫后镜头歪斜卡死 |
| 4. 连段与打断衔接（Chain & Recovery） | 连招顺滑接续前速度、低位弧线收招不扫过准星、受控瞬间干脆归位 | 切招突兀瞬移、回正把长刃划过屏幕正中、残余速度把武器甩出视野 |
| 5. 镜头舒适度与左主手（Camera & Left-Hand） | 左主手完整镜像且无剔除反转；微动态与镜头滚转克制不晕、支持关停 | 左主手贴图/刃面反了、移动/呼吸晃动过高、高频闪光或强震 |

## 4. 交付汇报边界

- **客观已验**：明确列出编译、预览采样数量（如 30/60/120 fps）、GameTest 通过项、矩阵/回执/镜像断言结果及截图路径。
- **主观待验**：手感是否爽快、重量感、节奏、镜头震动舒适度与实战可读性，**一律标为“待真人实机试玩验收”**，不越权签字通过。
