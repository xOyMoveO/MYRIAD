# 风部·素岚「踏风流云」资产与模型说明

## 模型与材质

- **青瓷羽刃**：`sulan_celadon_blade.spec.json` 定义 54 块方块与逐面 UV，运行 `python3 tools/assets/weapons/generate_sulan_blade.py` 生成可编辑 `.bbmodel`、嵌入材质 `textures/item/fengren.png` 与物品模型：
  - `fengren.json`：完整合刃模型（物品栏/地面/展示框），握柄居中于 `(8, 8, 8)`，刃脊为菱形镂空负形。
  - `fengren_core.json` + `fengren_feather_0/1/2.json`：近景可分羽部件（长、中、短三枚羽片贴合刃脊，施法与检视/待机/出生/胜利依次剥离、展开与归位，并附镂空流风丝与双青绸剑穗）。
  - `fengren_mid.json`（> 14 格）与 `fengren_far.json`（> 28 格）：中远景合并减面，保持镂空刃脊负形。
- **第三人称可隐藏服饰**：`sulan_garb.spec.json` 定义 36 块方块，运行 `python3 tools/assets/weapons/generate_sulan_garb.py` 生成 `sulan_garb_{ponytail,bow,shoulder_l,shoulder_r,cape}` 五组骨骼挂件：
  - 保留玩家原皮肤，兼容宽臂/细臂（`SLIM`/`WIDE`），佩戴头部装备时自动避让隐藏发饰与高马尾。
  - 发带飘带与短披肩独立计算转身、急停与落地惯性；客户端选项「素岚服饰外观」可一键隐藏，「素岚风羽细节」支持四档（低/中/高/极高）缩减飘带分段与碎羽。

## 离线多角度预览

- [正面](blade_front.png) · [侧面](blade_side.png) · [背面](blade_rear.png) · [斜视](blade_isometric.png)
- [服饰斜视](garb_isometric.png) · [服饰背面](garb_rear.png)
- 可用 `python3 tools/assets/models/render_bbmodel.py art_source/sulan-cloud/sulan_celadon_blade.bbmodel <out.png> --view <front|side|rear|isometric>` 复现。

## 技能与状态图标

- 源图：[基础 8 枚技能图标](skills_base.png)（4×2）与 [普攻/强化/二段状态图标](skills_states.png)（1×5），经紧边裁切与居中缩放导出 13 张不透明 64×64 PNG 至 `src/main/resources/assets/myriad/textures/gui/sprites/skill_icons/generated/sulan/`，并在 `SkillIcon.java` 接入强化普攻、Q 续突、E-B 借风、R-B 收阵四组动态图标切换。

## 分层音效

- 运行 `uv run --with soundfile --with numpy python3 tools/audio/prepare_sulan.py` 合成 28 组、每组 2 个变体（共 56 个单声道 OGG Vorbis）音效，覆盖三段风切挥击、命中确认、瓷片归位/剥离、青绸衣带、旋刃抛接检视及全部八候选技能提示；输出前逐文件检查 OggS 头、声道、峰值、RMS 与尾音平滑度。
