# 右下角快捷键提示

- 独立客户端 HUD 层，读大厅快照、当前英雄快照和已注册绑定，不负责处理输入。按键提示本身不改协议，不新增网络包、绑定或 HUD 布局配置项。
- 大厅有有效万象快照才显示菜单键，且不依赖战斗开关。选角、准备、死亡观战、结算、打开界面及 F1 隐藏 HUD 时不显示。Tab 只在实际能打开对应列表时盖过提示。
- 局内按当前绑定列出缺失的前三个技能和大招。建议键是主键盘 1–4，只对占用中的普通绑定提示冲突；不用建议键冒充实际绑定，也不写回控制设置。
- 从当前帧已经提取的 GUI 元素取得屏幕边界，因此避开移位或缩放后的小地图、物品栏和其他 HUD。若没有足够空间，先省略补充说明，再隐藏技能提醒组，最后才隐藏主提示。

## 复跑

```powershell
.\gradlew.bat --offline build runGameTestClient -PmyriadGameTests -PmyriadKeyHintClientTest
python tools/check_namespace.py --jar build/libs/myriad-0.1.0-no-arms.jar
```

`KeyHintClientChecks` 使用独立生成世界和真实 Fabric 客户端，在 `run-fabric-gametest-client/screenshots/` 保存截图。排队和回大厅走现有服务端状态；选角与准备使用快照用例，对局使用最小比赛 fixture，小地图来自合成配置，不覆盖或打开正式存档。实际改绑通过 Minecraft 的绑定对象，原 H 和 C 使用真实输入事件。正式地图整局和真人联机观感仍需人工验收。
