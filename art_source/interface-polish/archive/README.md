# 角色档案画板

打开 [index.html](index.html) 查看 20 张分层卡片。每张卡均从本仓库的 portraits 和 skill_choice/tooltip/scene 读取头像与场景，色彩及纹章来自 HeroStageArt，职业取自 AiHeroPool，武器取自 ModItems.initialWeaponItem。完整模型使用 HeroStage 和 HeroStageGarb 实时绘制，在图鉴的模型页逐人查看。模板可作为本机分享卡的素材索引，不包含玩家信息。

在仓库运行 `python art_source/interface-polish/archive/build.py` 重建，脚本会检查图像、职业、武器与纹章来源是否覆盖所有角色。静态文件留在发行包外。
