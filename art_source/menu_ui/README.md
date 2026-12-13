# 万象菜单与训练面板 2:1 像素九宫格图集

美术源文件为 `generate_menu_sprites.py`。运行 `python art_source/menu_ui/generate_menu_sprites.py`（需 Pillow）生成以下全套 2:1 原生像素九宫格 GUI 精灵（`blur: false`），统一玄石板面、古青铜包角与白玉/翠玉点缀：

- `lobby/panel.png`（64×64，逻辑 32×32，边距 8）：万象大厅、训练面板、对局设置、万象设置、假人设置等悬浮窗口统一外框。
- `draft/panel.png`（64×64，逻辑 32×32，边距 8）：选角阶段鎏金深墨面板框。
- `draft/card.png`（64×64，逻辑 32×32，边距 6）：选角角色卡片古铜翠玉镂空框。
- `match/guardian_frame.png` & `match/destruction_frame.png`（64×64，逻辑 32×32，边距 6）：守护/毁灭双阵营镂空像素框。
- `match/subpanel.png` & `match/subpanel_hover.png`（64×64，逻辑 32×32，边距 4）：内嵌信息区、地图预览框与训练列表行底板。
- `match/button.png` / `button_hover.png` / `button_disabled.png`（80×40，逻辑 40×20，边距 5）：常规操作按钮三态。
- `match/button_primary.png` & `button_primary_hover.png`（80×40，逻辑 40×20，边距 5）：主行动（加入对局、进入训练场、选中页签、确认/保存等）翠玉鎏金按钮。
- `match/toggle_on.png` / `toggle_off.png` / `toggle_disabled.png`（48×24，逻辑 24×12）：训练面板斜角翠玉古铜拨动开关。
- `match/slider_track.png`（64×20，逻辑 32×10，边距 3）& `match/slider_thumb.png` / `slider_thumb_hover.png`（16×32，逻辑 8×16）：万象设置滑块轨道与古铜玉石滑钮。
