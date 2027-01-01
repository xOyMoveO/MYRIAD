package com.myriad.client.state;

import static com.myriad.client.state.SettingsCatalog.Group.*;

import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.state.ClientPreferences.Option;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Stable IDs double as links from key bindings. Search terms include both locales, pinyin and initials
 * without loading another language pack or allocating a transliterator on the client thread. */
public final class SettingsCatalog {
    public enum Group { HOME, CONTROL, BATTLE, GRAPHICS, SOUND, HEROES, MAP, SOCIAL, ACCESS }

    public record Row(Group group, String id, Option option, Element element, String label, String hint,
                      String hero, String terms) {}
    private static final Map<String, Row> ROWS = new LinkedHashMap<>();

    private SettingsCatalog() {}

    private static String normalize(String value) {
        return value.toLowerCase(Locale.ROOT).replace(" ", "").replace("_", "").replace("·", "").replace("-", "");
    }

    private static void row(Group group, Object target, String label, String hint, String role, String aliases) {
        Option option = target instanceof Option o ? o : null;
        Element element = target instanceof Element e ? e : null;
        String id = element != null ? "hud." + element.id() : target.toString();
        var row = new Row(group, id, option, element, label, hint, role, normalize(aliases) + "|" + normalize(id));
        if (ROWS.putIfAbsent(id, row) != null) throw new IllegalArgumentException("Duplicate setting " + id);
    }

    static {
        row(CONTROL, "skill_keys", "myriad.settings461.skill_keys", "myriad.settings461.skill_keys.hint", "", "键鼠绑定与预设 Key & mouse bindings jianshubangdingyuyushe jsbdyys 改键 快捷键 kjj gaijian kuaijiejian bind keys hotkeys qwer");
        row(CONTROL, "tactical_map", "myriad.settings461.tactical_map", "myriad.settings461.tactical_map.hint", "", "战术地图键位 Tactical map key zhanshuditujianwei zsdtjw");
        row(CONTROL, Option.KEY_GUIDE, "myriad.options.key_guide", "myriad.options.key_guide.hint", "", "首次绑键引导 Key guide shoucibangjianyindao scbjyd");
        row(CONTROL, Option.BRANCH_PROMPT, "myriad.settings461.branch_prompt", "myriad.settings461.branch_prompt.hint", "", "首次互斥确认 Confirm exclusive choices shoucihuchiqueren schcqr 界枢 专精 学习 branch jie shu");
        row(CONTROL, Option.HUB_DOUBLE_APPLY, "myriad.hub.double", "myriad.hub.double.hint", "", "界枢 双击 一键应用 构筑 double tap build jieshu");
        row(CONTROL, Option.HUB_AUTO_CLOSE, "myriad.settings461.hub_auto_close", "myriad.settings461.hub_auto_close.hint", "", "受击关闭界枢 Close hub on hit shoujiguanbijieshu sjgbjs 受伤 受击关闭");
        row(CONTROL, Option.HUB_SUGGEST, "myriad.settings461.hub_suggest", "myriad.settings461.hub_suggest.hint", "", "界枢构筑建议 Build suggestions jieshugouzhujianyi jsgzjy");
        row(CONTROL, Option.MAP_TOGGLE, "myriad.options.map_toggle", "myriad.options.map_toggle.hint", "", "单击开关战术地图 Toggle tactical map danjikaiguanzhanshuditu djkgzsdt");
        row(BATTLE, "editor", "myriad.settings461.editor", "myriad.settings461.editor.hint", "", "编辑 HUD 布局 Edit HUD bianjihudbuju bjhudbj 布局 移动 缩放 buju bj yidong suofang layout");
        row(BATTLE, Element.MINIMAP, "myriad.options.minimap", "myriad.options.minimap.hint", "", "小地图 Minimap xiaoditu xdt");
        row(BATTLE, Element.TEAM, "myriad.options.team", "myriad.options.team.hint", "", "队伍信息 Team status duiwuxinxi dwxx");
        row(BATTLE, Element.COMBAT_STATS, "myriad.options.stats", "myriad.options.stats.hint", "", "承伤与治疗统计 Combat stats chengshangyuzhiliaotongji csyzltj");
        row(BATTLE, Element.DPS, "myriad.options.dps", "myriad.options.dps.hint", "", "DPS 统计 DPS dpstongji dpstj");
        row(BATTLE, Element.WORLD_BARS, "myriad.options.bars", "myriad.options.bars.hint", "", "头顶血条 Overhead bars toudingxuetiao tdxt");
        row(BATTLE, Element.FEEDBACK, "myriad.options.hit", "myriad.options.hit.hint", "", "命中反馈 Hit feedback mingzhongfankui mzfk");
        row(BATTLE, Option.HUD_DECOR, "myriad.options.hud_decor", "myriad.options.hud_decor.hint", "", "战斗边框装饰 Battle frame details zhandoubiankuangzhuangshi zdbkzs");
        row(BATTLE, Option.HUD_OPACITY, "myriad.options.hud_opacity", "myriad.options.hud_opacity.hint", "", "战斗底板不透明度 Combat panel opacity zhandoudibanbutoumingdu zddbbtmd");
        row(BATTLE, Option.TEAM_NUMBERS, "myriad.options.team_numbers", "myriad.options.team_numbers.hint", "", "队伍栏生命数值 Team health numbers duiwulanshengmingshuzhi dwlsmsz");
        row(BATTLE, Option.NUMBERS, "myriad.options.numbers", "myriad.options.numbers.hint", "", "生命数字 Health values shengmingshuzi smsz");
        row(BATTLE, Option.LAST_HIT, "myriad.options.last_hit", "myriad.options.last_hit.hint", "", "补刀提示 Last hits budaotishi bdts");
        row(BATTLE, Option.TRAIL, "myriad.options.trail", "myriad.options.trail.hint", "", "掉血动画 Health loss FX diaoxuedonghua dxdh");
        row(BATTLE, Option.SELF, "myriad.options.self", "myriad.options.self.hint", "", "第三人称自身血条 Own bar in 3rd person disanrenchengzishenxuetiao dsrczsxt");
        row(BATTLE, Option.RESOURCE, "myriad.options.resource", "myriad.options.resource.hint", "", "主资源条 Resources zhuziyuantiao zzyt");
        row(BATTLE, Option.HEALTH_SCALE, "myriad.options.health_scale", "myriad.options.health_scale.hint", "", "头顶血条大小 Bar size toudingxuetiaodaxiao tdxtdx");
        row(BATTLE, Option.DAMAGE, "myriad.options.damage", "myriad.options.damage.hint", "", "伤害飘字 Damage text shanghaipiaozi shpz");
        row(BATTLE, Option.HEAL, "myriad.options.heal", "myriad.options.heal.hint", "", "治疗飘字 Healing text zhiliaopiaozi zlpz");
        row(BATTLE, Option.KILLS, "myriad.options.kills", "myriad.options.kills.hint", "", "击杀记录 Kill feed jishajilu jsjl");
        row(BATTLE, Option.KILL_SINGLE, "myriad.options.kill_single", "myriad.options.kill_single.hint", "", "单条播报 Single notice dantiaobobao dtbb");
        row(BATTLE, Option.HURT, "myriad.options.hurt", "myriad.options.hurt.hint", "", "受伤反馈 Hurt feedback shoushangfankui ssfk");
        row(BATTLE, Option.HURT_DIRECTION, "myriad.options.hurt_direction", "myriad.options.hurt_direction.hint", "", "来袭方向 Incoming direction laixifangxiang lxfx");
        row(BATTLE, Option.BLOOD, "myriad.options.blood", "myriad.options.blood.hint", "", "击中溅血 Hit blood splatter jizhongjianxue jzjx");
        row(BATTLE, Option.VIGNETTE, "myriad.options.vignette", "myriad.options.vignette.hint", "", "残血红晕 Low health canxuehongyun cxhy");
        row(BATTLE, Option.FLOAT_SELF, "myriad.options.float_self", "myriad.options.float_self.hint", "", "只看自身受益 Only self benefits zhikanzishenshouyi zkzssy");
        row(BATTLE, Option.FLOAT_REWARDS, "myriad.options.float_rewards", "myriad.options.float_rewards.hint", "", "金币与经验飘字 Gold and XP numbers jinbiyujingyanpiaozi jbyjypz");
        row(GRAPHICS, Option.HERO_SKIN, "myriad.skin.title", "myriad.skin.hint", "", "外观 角色皮肤 个人皮肤 skin appearance hero personal pifu waiguan");
        row(GRAPHICS, "preset", "myriad.settings461.preset", "myriad.settings461.preset.hint", "", "表现预设 Visual preset biaoxianyushe bxys 极致 均衡 竞技 低配 性能 画质 jizhi junheng jingji dipei dp fps performance ultra balanced competitive low");
        row(GRAPHICS, Option.UI_QUALITY, "myriad.ui.ui_quality", "myriad.settings461.ui_quality.hint", "", "界面画质 Quality jiemianhuazhi jmhz");
        row(GRAPHICS, Option.UI_BACKGROUND, "myriad.ui.ui_background", "myriad.settings461.ui_background.hint", "", "动态背景 Animated background dongtaibeijing dtbj");
        row(GRAPHICS, Option.UI_PARTICLES, "myriad.ui.ui_particles", "myriad.settings461.ui_particles.hint", "", "界面粒子 Particles jiemianlizi jmlz");
        row(GRAPHICS, Option.UI_BLUR, "myriad.ui.ui_blur", "myriad.settings461.ui_blur.hint", "", "背景模糊 Background blur beijingmohu bjmh");
        row(GRAPHICS, Option.UI_SPEED, "myriad.ui.ui_speed", "myriad.settings461.ui_speed.hint", "", "动画速度 Animation speed donghuasudu dhsd");
        row(GRAPHICS, Option.EFFECTS, "myriad.options.effects", "myriad.options.effects.hint", "", "技能装饰特效 Skill trails jinengzhuangshitexiao jnzstx");
        row(GRAPHICS, Option.OTHER_FX, "myriad.options.other_fx", "myriad.options.other_fx.hint", "", "他人装饰拖尾 Other players’ trails tarenzhuangshituowei trzstw");
        row(GRAPHICS, Option.UI_ACCENT, "myriad.ui.ui_accent", "myriad.settings461.ui_accent.hint", "", "强调色 Accent color qiangdiaose qds");
        row(GRAPHICS, Option.UI_MODE, "myriad.ui.ui_mode", "myriad.settings461.ui_mode.hint", "", "界面模式 Interface mode jiemianmoshi jmms");
        row(GRAPHICS, Option.UI_INTRO, "myriad.ui.ui_intro", "myriad.settings461.ui_intro.hint", "", "启动演出 Opening qidongyanchu qdyc");
        row(GRAPHICS, Option.UI_PAUSE, "myriad.ui.ui_pause", "myriad.settings461.legacy.hint", "", "接管暂停界面 Pause menu jieguanzantingjiemian jgztjm");
        row(GRAPHICS, Option.UI_INVENTORY, "myriad.ui.ui_inventory", "myriad.settings461.legacy.hint", "", "接管容器与背包 Containers jieguanrongqiyubeibao jgrqybb");
        row(GRAPHICS, Option.UI_CHAT, "myriad.ui.ui_chat", "myriad.settings461.legacy.hint", "", "接管聊天 Chat jieguanliaotian jglt");
        row(GRAPHICS, Option.UI_LOADING, "myriad.ui.ui_loading", "myriad.settings461.legacy.hint", "", "接管加载界面 Loading jieguanjiazaijiemian jgjzjm");
        row(GRAPHICS, Option.UI_DEATH, "myriad.ui.ui_death", "myriad.settings461.legacy.hint", "", "接管死亡界面 Death screen jieguansiwangjiemian jgswjm");
        row(GRAPHICS, Option.UI_LISTS, "myriad.ui.ui_lists", "myriad.settings461.legacy.hint", "", "接管世界和服务器 Worlds & servers jieguanshijiehefuwuqi jgsjhfwq");
        row(GRAPHICS, Option.UI_MENU, "myriad.ui.ui_menu", "myriad.settings461.legacy.hint", "", "接管主菜单 Title menu jieguanzhucaidan jgzcd");
        row(SOUND, Option.UI_VOLUME, "myriad.settings461.ui_volume", "myriad.settings461.ui_volume.hint", "", "界面交互 Interface jiemianjiaohu jmjh  音量 静音 试听 yinliang jingyin shiting volume mute sample");
        row(SOUND, Option.LOBBY_BGM, "myriad.settings461.lobby_bgm", "myriad.settings461.lobby_bgm.hint", "", "大厅音乐 Lobby music datingyinyue dtyy  音量 静音 试听 yinliang jingyin shiting volume mute sample");
        row(SOUND, Option.MATCH_BGM, "myriad.settings461.match_bgm", "myriad.settings461.match_bgm.hint", "", "战斗音乐 Match music zhandouyinyue zdyy  音量 静音 试听 yinliang jingyin shiting volume mute sample");
        row(SOUND, Option.VOICE_LANGUAGE, "myriad.ui.voice_language", "myriad.ui.voice_language.hint", "", "语音语言 中文 英文 配音 司仪 voice language Chinese English yuyinyuyan yyyy");
        row(SOUND, Option.HERO_VOLUME, "myriad.settings461.hero_volume", "myriad.settings461.hero_volume.hint", "", "角色语音 Hero voices jueseyuyin jsyy  音量 静音 试听 yinliang jingyin shiting volume mute sample");
        row(SOUND, Option.ANNOUNCER_VOLUME, "myriad.settings461.announcer_volume", "myriad.settings461.announcer_volume.hint", "", "战斗播报 Announcer zhandoubobao zdbb  音量 静音 试听 yinliang jingyin shiting volume mute sample");
        row(SOUND, Option.DUEL_VOLUME, "myriad.duel.voice.name", "myriad.duel.voice.hint", "", "竞技场司仪 Duel announcer jingjichangsiyi 音量 静音 试听 volume mute sample");
        row(SOUND, Option.SELF_VOLUME, "myriad.settings461.self_volume", "myriad.settings461.self_volume.hint", "", "自身技能 My skills zishenjineng zsjn  音量 静音 试听 yinliang jingyin shiting volume mute sample");
        row(SOUND, Option.ALLY_VOLUME, "myriad.settings461.ally_volume", "myriad.settings461.ally_volume.hint", "", "队友技能 Ally skills duiyoujineng dyjn  音量 静音 试听 yinliang jingyin shiting volume mute sample");
        row(SOUND, Option.ENEMY_VOLUME, "myriad.settings461.enemy_volume", "myriad.settings461.enemy_volume.hint", "", "敌人技能 Enemy skills direnjineng drjn  音量 静音 试听 yinliang jingyin shiting volume mute sample");
        row(SOUND, Option.SIGNAL_VOLUME, "myriad.settings461.signal_volume", "myriad.settings461.signal_volume.hint", "", "战术信号 Tactical signals zhanshuxinhao zsxh  音量 静音 试听 yinliang jingyin shiting volume mute sample");
        row(SOUND, Option.INVITE_VOLUME, "myriad.settings461.invite_volume", "myriad.settings461.invite_volume.hint", "", "匹配与邀请 Matches & invites pipeiyuyaoqing ppyyq 匹配提示 匹配音量 通知 静音 invite volume match sound notification 音量 静音 试听 yinliang jingyin shiting volume mute sample");
        row(SOUND, Option.SIGNAL_VOICE, "myriad.options.signal_voice", "myriad.options.signal_voice.hint", "", "信号语音 Signal voice xinhaoyuyin xhyy");
        row(SOUND, Option.HEARTBEAT, "myriad.options.heartbeat", "myriad.options.heartbeat.hint", "", "低血量心跳 Low health heartbeat dixueliangxintiao dxlxt");
        row(SOUND, Option.KILL_SOUND, "myriad.options.kill_sound", "myriad.options.kill_sound.hint", "", "击杀音效 Kill sounds jishayinxiao jsyx");
        row(HEROES, "hero", "myriad.settings461.hero", "myriad.settings461.hero.hint", "", "当前角色 Current hero dangqianjiaose dqjs 角色 juese js hero");
        row(HEROES, Option.TIDE_PREVIEW, "myriad.options.tide_preview", "myriad.options.tide_preview.hint", "cendu", "退潮定距 渡卫·岑渡 Retreat preview Cendu, the Ferryman tuichaodingjuduweicendu tcdjdwcd cendu cd");
        row(HEROES, Option.TIDE_RANGE, "myriad.options.tide_range", "myriad.options.tide_range.hint", "cendu", "岑渡距离辅助 渡卫·岑渡 Spear guide Cendu, the Ferryman cendujulifuzhuduweicendu cdjlfzdwcd cendu cd");
        row(HEROES, Option.TIDE_METERS, "myriad.options.tide_meters", "myriad.options.tide_meters.hint", "cendu", "接触距离数字 渡卫·岑渡 Contact distance Cendu, the Ferryman jiechujulishuziduweicendu jcjlszdwcd cendu cd");
        row(HEROES, Option.TIDE_QUALITY, "myriad.options.tide_quality", "myriad.options.tide_quality.hint", "cendu", "岑渡水势细节 渡卫·岑渡 Tide detail Cendu, the Ferryman cendushuishixijieduweicendu cdssxjdwcd cendu cd");
        row(HEROES, Option.TIDE_AIR, "myriad.options.tide_air", "myriad.options.tide_air.hint", "cendu", "岑渡江雾 渡卫·岑渡 River mist Cendu, the Ferryman cendujiangwuduweicendu cdjwdwcd cendu cd");
        row(HEROES, Option.DIM, "myriad.options.dim", "myriad.options.dim.hint", "shuo", "月蚀压暗 居合·朔 Eclipse shading Shuo · Moon Draw yueshiyaanjuheshuo ysyajhs shuo s");
        row(HEROES, Option.OWN_SKILLS, "myriad.options.own_skills", "myriad.options.own_skills.hint", "shuo", "朔自身技能音量 居合·朔 Own Shuo skills Shuo · Moon Draw shuozishenjinengyinliangjuheshuo szsjnyljhs shuo s");
        row(HEROES, Option.HIT_STOP, "myriad.options.hit_stop", "myriad.options.hit_stop.hint", "shuo", "朔月顿挫 居合·朔 Blade hit stop Shuo · Moon Draw shuoyueduncuojuheshuo sydcjhs shuo s");
        row(HEROES, Option.RIVET_CALLOUTS, "myriad.options.rivet_callouts", "myriad.options.rivet_callouts.hint", "rivet", "铆钉语音短报 铆钉·战场筑垒师 Rivet voice callouts Rivet · Battlefield Fortifier maodingyuyinduanbaomaodingzhanchangzhuleishi mdyydbmdzczls rivet md");
        row(HEROES, Option.SULAN_COSMETICS, "myriad.options.sulan_cosmetics", "myriad.options.sulan_cosmetics.hint", "sulan", "素岚服饰外观 风部·素岚 Sulan cosmetics Wind (Su Lan) sulanfushiwaiguanfengbusulan slfswgfbsl sulan sl");
        row(HEROES, Option.SULAN_QUALITY, "myriad.options.sulan_quality", "myriad.options.sulan_quality.hint", "sulan", "素岚风羽细节 风部·素岚 Sulan wind detail Wind (Su Lan) sulanfengyuxijiefengbusulan slfyxjfbsl sulan sl");
        row(HEROES, Option.SULAN_CAMERA, "myriad.options.sulan_camera", "myriad.options.sulan_camera.hint", "sulan", "素岚镜头微联动 风部·素岚 Sulan camera feedback Wind (Su Lan) sulanjingtouweiliandongfengbusulan sljtwldfbsl sulan sl");
        row(HEROES, Option.FENJUE_COSMETICS, "myriad.options.fenjue_cosmetics", "myriad.options.fenjue_cosmetics.hint", "fenjue", "焚诀服饰外观 火部·焚诀 Fenjue cosmetics Fire (Fen Jue) fenjuefushiwaiguanhuobufenjue fjfswghbfj fenjue fj");
        row(HEROES, Option.FENJUE_TRAIL, "myriad.options.fenjue_trail", "myriad.options.fenjue_trail.hint", "fenjue", "焚诀普攻刀光 火部·焚诀 Fenjue slash trail Fire (Fen Jue) fenjuepugongdaoguanghuobufenjue fjpgdghbfj fenjue fj");
        row(HEROES, Option.FENJUE_HIT_STOP, "myriad.options.fenjue_hit_stop", "myriad.options.fenjue_hit_stop.hint", "fenjue", "焚诀命中顿挫 火部·焚诀 Fenjue hit stop Fire (Fen Jue) fenjuemingzhongduncuohuobufenjue fjmzdchbfj fenjue fj");
        row(HEROES, Option.CHIXIAO_COSMETICS, "myriad.options.chixiao_cosmetics", "myriad.options.chixiao_cosmetics.hint", "chixiao", "赤霄服饰外观 破军·赤霄 Chixiao cosmetics Breaker (Chi Xiao) chixiaofushiwaiguanpojunchixiao cxfswgpjcx chixiao cx");
        row(HEROES, Option.TIANXING_COSMETICS, "myriad.options.tianxing_cosmetics", "myriad.options.tianxing_cosmetics.hint", "tianxing", "天刑服饰外观 雷部·天刑 Tianxing cosmetics Thunder (Tian Xing) tianxingfushiwaiguanleibutianxing txfswglbtx tianxing tx");
        row(HEROES, Option.LINGYUAN_COSMETICS, "myriad.options.lingyuan_cosmetics", "myriad.options.lingyuan_cosmetics.hint", "lingyuan", "凌渊服饰外观 御剑宗师·凌渊 Lingyuan cosmetics Sword Master (Ling Yuan) lingyuanfushiwaiguanyujianzongshilingyuan lyfswgyjzsly lingyuan ly");
        row(HEROES, Option.HANZE_COSMETICS, "myriad.options.hanze_cosmetics", "myriad.options.hanze_cosmetics.hint", "hanze", "寒泽服饰外观 霜部·寒泽 Hanze cosmetics Frost (Han Ze) hanzefushiwaiguanshuangbuhanze hzfswgsbhz hanze hz");
        row(HEROES, Option.YUNSHENG_COSMETICS, "myriad.options.yunsheng_cosmetics", "myriad.options.yunsheng_cosmetics.hint", "yunsheng", "云笙服饰外观 灵契·云笙 Yunsheng cosmetics Spirit Pact · Yunsheng yunshengfushiwaiguanlingqiyunsheng ysfswglqys yunsheng ys");
        row(HEROES, Option.SHUO_COSMETICS, "myriad.options.shuo_cosmetics", "myriad.options.shuo_cosmetics.hint", "shuo", "朔服饰外观 居合·朔 Shuo cosmetics Shuo · Moon Draw shuofushiwaiguanjuheshuo sfswgjhs shuo s");
        row(HEROES, Option.RIVET_COSMETICS, "myriad.options.rivet_cosmetics", "myriad.options.rivet_cosmetics.hint", "rivet", "铆钉服饰外观 铆钉·战场筑垒师 Rivet cosmetics Rivet · Battlefield Fortifier maodingfushiwaiguanmaodingzhanchangzhuleishi mdfswgmdzczls rivet md");
        row(HEROES, Option.CENDU_COSMETICS, "myriad.options.cendu_cosmetics", "myriad.options.cendu_cosmetics.hint", "cendu", "岑渡服饰外观 渡卫·岑渡 Cendu cosmetics Cendu, the Ferryman cendufushiwaiguanduweicendu cdfswgdwcd cendu cd");
        row(HEROES, Option.YINGXIAO_COSMETICS, "myriad.options.yingxiao_cosmetics", "myriad.options.yingxiao_cosmetics.hint", "yingxiao", "夜影服饰外观 影刹·夜影 Yingxiao cosmetics Night Shadow (Ying Xiao) yeyingfushiwaiguanyingshayeying yyfswgysyy yingxiao yy yeying");
        row(HEROES, Option.QINGLUO_COSMETICS, "myriad.options.qingluo_cosmetics", "myriad.options.qingluo_cosmetics.hint", "qingluo", "青萝服饰外观 丹心·青萝 Qingluo cosmetics Elixirheart (Qing Luo) qingluofushiwaiguandanxinqingluo qlfswgdxql qingluo ql");
        row(HEROES, Option.XUANCHEN_COSMETICS, "myriad.options.xuanchen_cosmetics", "myriad.options.xuanchen_cosmetics.hint", "xuanchen", "墨尘服饰外观 玄阵·墨尘 Xuanchen cosmetics Formation (Mo Chen) mochenfushiwaiguanxuanzhenmochen mcfswgxzmc xuanchen mc mochen");
        row(HEROES, Option.YIKE_COSMETICS, "myriad.options.yike_cosmetics", "myriad.options.yike_cosmetics.hint", "yike", "伊珂服饰外观 虹轨·伊珂 Yike cosmetics Prismatic Trail · Yike yikefushiwaiguanhongguiyike ykfswghgyk yike yk");
        row(HEROES, Option.LUOXIA_COSMETICS, "myriad.options.luoxia_cosmetics", "myriad.options.luoxia_cosmetics.hint", "luoxia", "落霞服饰外观 落霞 Luoxia cosmetics Luoxia luoxiafushiwaiguanluoxia lxfswglx luoxia lx");
        row(HEROES, Option.KEHENG_TURN, "myriad.options.keheng_turn", "myriad.options.keheng_turn.hint", "keheng", "刻衡 瞬隙 自动转向 Keheng auto turn");
        row(HEROES, Option.KEHENG_COSMETICS, "myriad.options.keheng_cosmetics", "myriad.options.keheng_cosmetics.hint", "keheng", "刻衡服饰外观 时律·刻衡 Keheng cosmetics Keheng · Timekeeper kehengfushiwaiguanshilukeheng khfswgslkh keheng kh");
        row(HEROES, Option.JIE_COSMETICS, "myriad.options.jie_cosmetics", "myriad.options.jie_cosmetics.hint", "jie", "界服饰外观 听虚·界 Jie cosmetics Jie · Rift Reaper jiefushiwaiguantingxujie jfswgtxj jie j");
        row(HEROES, Option.QINUO_COSMETICS, "myriad.options.qinuo_cosmetics", "myriad.options.qinuo_cosmetics.hint", "qinuo", "奇诺外骨骼和目镜 天穹武装·奇诺 Qinuo exosuit Qinuo · Sky Arsenal qinuowaigugehemujingtianqiongwuzhuangqinuo qnwgghmjtqwzqn qinuo qn");
        row(HEROES, Option.QINUO_LESSONS, "myriad.options.qinuo_lessons", "myriad.options.qinuo_lessons.hint", "qinuo", "奇诺训练指引 天穹武装·奇诺 Qinuo training hints Qinuo · Sky Arsenal qinuoxunlianzhiyintianqiongwuzhuangqinuo qnxlzytqwzqn qinuo qn");
        row(HEROES, Option.QINUO_PREVIEW, "myriad.options.qinuo_preview", "myriad.options.qinuo_preview.hint", "qinuo", "奇诺编队预览 天穹武装·奇诺 Qinuo formation preview Qinuo · Sky Arsenal qinuobianduiyulantianqiongwuzhuangqinuo qnbdyltqwzqn qinuo qn");
        row(HEROES, Option.YINZHE_COSMETICS, "myriad.options.yinzhe_cosmetics", "myriad.options.yinzhe_cosmetics.hint", "yinzhe", "殷蛰服饰外观 万蛊之主·殷蛰 Yinzhe cosmetics Yinzhe · Lord of the Swarm yinzhefushiwaiguanwanguzhizhuyinzhe yzfswgwgzzyz yinzhe yz");
        row(HEROES, Option.TWIN_LESSONS, "myriad.options.twin_lessons", "myriad.options.twin_lessons.hint", "huzuo", "双生 · 训练指引 诡戏双生·胡作、胡为 Twins · Training tips Opera Twins · Hu Zuo & Hu Wei shuangshengxunlianzhiyinguixishuangshenghuzuohuwei ssxlzygxsshzhw huzuo hz hw ss husheng");
        row(HEROES, Option.TWIN_RELAY, "myriad.options.twin_relay", "myriad.options.twin_relay.hint", "huzuo", "双生 · 合印提示 诡戏双生·胡作、胡为 Twins · Relay prompts Opera Twins · Hu Zuo & Hu Wei shuangshengheyintishiguixishuangshenghuzuohuwei sshytsgxsshzhw huzuo hz hw ss husheng");
        row(HEROES, Option.TWIN_ARROWS, "myriad.options.twin_arrows", "myriad.options.twin_arrows.hint", "huzuo", "双生 · 方向箭头 诡戏双生·胡作、胡为 Twins · Direction arrows Opera Twins · Hu Zuo & Hu Wei shuangshengfangxiangjiantouguixishuangshenghuzuohuwei ssfxjtgxsshzhw huzuo hz hw ss husheng");
        row(HEROES, Option.TWIN_THREAD, "myriad.options.twin_thread", "myriad.options.twin_thread.hint", "huzuo", "双生 · 双体命线 诡戏双生·胡作、胡为 Twins · Life thread Opera Twins · Hu Zuo & Hu Wei shuangshengshuangtimingxianguixishuangshenghuzuohuwei ssstmxgxsshzhw huzuo hz hw ss husheng");
        row(HEROES, Option.TWIN_PATH, "myriad.options.twin_path", "myriad.options.twin_path.hint", "huzuo", "双生 · 指令路径 诡戏双生·胡作、胡为 Twins · Order route Opera Twins · Hu Zuo & Hu Wei shuangshengzhilinglujingguixishuangshenghuzuohuwei sszlljgxsshzhw huzuo hz hw ss husheng");
        row(HEROES, Option.TWIN_TRANSITION, "myriad.options.twin_transition", "myriad.options.twin_transition.hint", "huzuo", "双生 · 换身转场 诡戏双生·胡作、胡为 Twins · Transition Opera Twins · Hu Zuo & Hu Wei shuangshenghuanshenzhuanchangguixishuangshenghuzuohuwei sshszcgxsshzhw huzuo hz hw ss husheng");
        row(HEROES, Option.TWIN_INHERIT, "myriad.options.twin_inherit", "myriad.options.twin_inherit.hint", "huzuo", "双生 · 继承当前镜头 诡戏双生·胡作、胡为 Twins · Keep current aim Opera Twins · Hu Zuo & Hu Wei shuangshengjichengdangqianjingtouguixishuangshenghuzuohuwei ssjcdqjtgxsshzhw huzuo hz hw ss husheng");
        row(MAP, "map_options", "myriad.settings461.map_options", "myriad.settings461.map_options.hint", "", "地图配色与玩家信号 Map colors & player filters ditupeiseyuwanjiaxinhao dtpsywjxh 地图 屏蔽 解除静音 颜色 signal filters blocked rgb");
        row(MAP, Option.MAP_FRAME, "myriad.map_options.map_frame", "myriad.settings461.map_frame.hint", "", "地图边框 Frame ditubiankuang dtbk");
        row(MAP, Option.MAP_OPACITY, "myriad.map_options.map_opacity", "myriad.settings461.map_opacity.hint", "", "底图透明度 Map opacity ditutoumingdu dttmd");
        row(MAP, Option.MAP_PORTRAITS, "myriad.map_options.map_portraits", "myriad.settings461.map_portraits.hint", "", "头像大小 Portraits touxiangdaxiao txdx");
        row(MAP, Option.MAP_ROTATE, "myriad.options.map_rotate", "myriad.options.map_rotate.hint", "", "小地图随朝向旋转 Rotate minimap xiaoditusuichaoxiangxuanzhuan xdtscxxz");
        row(MAP, Option.MAP_HEALTH, "myriad.map_options.map_health", "myriad.settings461.map_health.hint", "", "队友生命环 Health rings duiyoushengminghuan dysmh");
        row(MAP, Option.MAP_ULT, "myriad.map_options.map_ult", "myriad.settings461.map_ult.hint", "", "大招提示 Ultimate dazhaotishi dzts");
        row(MAP, Option.MAP_TIMERS, "myriad.map_options.map_timers", "myriad.settings461.map_timers.hint", "", "营地情报 Camps yingdeqingbao ydqb");
        row(MAP, Option.MAP_LOW, "myriad.map_options.map_low", "myriad.settings461.map_low.hint", "", "低配硬边雾层 Low effects dipeiyingbianwuceng dpybwc");
        row(MAP, Option.MAP_AI, "myriad.settings461.map_ai", "myriad.settings461.map_ai.hint", "", "AI 信号提醒 AI alerts aixinhaotixing aixhtx");
        row(MAP, Option.MAP_ALLY, "myriad.settings461.map_ally", "myriad.settings461.map_ally.hint", "", "自定义友方色 Custom ally color zidingyiyoufangse zdyyfs");
        row(MAP, Option.MAP_ENEMY, "myriad.settings461.map_enemy", "myriad.settings461.map_enemy.hint", "", "自定义敌方色 Custom enemy color zidingyidifangse zdydfs");
        row(MAP, Option.TEAM_SIGNALS, "myriad.options.team_signals", "myriad.options.team_signals.hint", "", "接收战术信号 Incoming pings jieshouzhanshuxinhao jszsxh 地图 ping dituxinhao");
        row(SOCIAL, Option.PARTY_PRIVACY, "myriad.settings461.party_privacy", "myriad.settings461.party_privacy.hint", "", "组队邀请 Party invites zuduiyaoqing zdyq");
        row(SOCIAL, Option.PARTY_COOLDOWN, "myriad.settings461.party_cooldown", "myriad.settings461.party_cooldown.hint", "", "邀请提示间隔 Invite cooldown yaoqingtishijiange yqtsjg");
        row(SOCIAL, Option.AI_INVITES, "myriad.settings461.ai_invites", "myriad.settings461.ai_invites.hint", "", "AI 快捷加入 Quick AI invites aikuaijiejiaru aikjjr AI 人机 人机对战 邀约 renji yaoyue");
        row(SOCIAL, Option.SHOW_RECENT, "myriad.settings461.show_recent", "myriad.settings461.show_recent.hint", "", "显示最近玩家 Show recent players xianshizuijinwanjia xszjwj");
        row(SOCIAL, "blocked", "myriad.settings461.blocked", "myriad.settings461.blocked.hint", "", "玩家邀请屏蔽 Blocked invitations wanjiayaoqingpingbi wjyqpb");
        row(SOCIAL, Option.SIGNAL_SOUND, "myriad.options.signal_sound", "myriad.options.signal_sound.hint", "", "信号提示音 Ping sounds xinhaotishiyin xhtsy");
        row(SOCIAL, Option.LOBBY_NOTICES, "myriad.settings461.lobby_notices", "myriad.settings461.lobby_notices.hint", "", "大厅活动提示 Lobby activity datinghuodongtishi dthdts");
        row(SOCIAL, Option.NOTICE_SECONDS, "myriad.settings461.notice_seconds", "myriad.settings461.notice_seconds.hint", "", "普通提示时长 Notice duration putongtishishichang pttssz");
        row(ACCESS, Option.MAP_PALETTE, "myriad.settings461.map_palette", "myriad.settings461.map_palette.hint", "", "色觉配色 Color vision sejuepeise sjps 色盲 红绿 蓝黄 色弱 semang seruo sm sr colorblind colour blindness highcontrast");
        row(ACCESS, Option.HIGH_CONTRAST, "myriad.settings461.high_contrast", "myriad.settings461.high_contrast.hint", "", "高对比 High contrast gaoduibi gdb");
        row(ACCESS, Option.ANIMATIONS, "myriad.settings461.animations", "myriad.settings461.animations.hint", "", "界面动画 Menu motion jiemiandonghua jmdh 减少动态 减动 动效 jianshaodongtai jsdt jiandong jd reducedmotion");
        row(ACCESS, Option.FLASH_LIMIT, "myriad.settings461.flash_limit", "myriad.settings461.flash_limit.hint", "", "限制闪光 Limit flashes xianzhishanguang xzsg 光敏 闪烁 限闪 频闪 xs ss guangmin strobe");
        row(ACCESS, Option.REALM_ROLL, "myriad.inversion.view", "myriad.inversion.view.hint", "", "翻界镜头 重力 眩晕 Gravity roll inversion fanjie jingtou");
        row(ACCESS, Option.CAMERA, "myriad.settings461.camera", "myriad.settings461.camera.hint", "", "镜头震动 Camera shake jingtouzhendong jtzd 晕 晕动 眩晕 抖动 震屏 镜头摇晃 yun yundong dou dong dd zd jt screen shake motion sickness camera vibration");
        row(ACCESS, Option.FOV, "myriad.options.fov", "myriad.options.fov.hint", "", "动态视野 Dynamic FOV dongtaishiye dtsy");
        row(ACCESS, Option.WEAPON_MOTION, "myriad.settings461.weapon_motion", "myriad.settings461.weapon_motion.hint", "", "武器摆动 Weapon sway wuqibaidong wqbd 晕 摇晃 武器晃动 camera bob weapon motion wqhd 朔月动态 shuo");
        row(ACCESS, Option.AUDIO_CAPTIONS, "myriad.settings461.audio_captions", "myriad.settings461.audio_captions.hint", "", "语音字幕 Voice captions yuyinzimu yyzm");
        row(ACCESS, Option.SIGNAL_CAPTIONS, "myriad.options.signal_captions", "myriad.options.signal_captions.hint", "", "信号字幕 Signal captions xinhaozimu xhzm");
        row(ACCESS, Option.SOUND_HINTS, "myriad.settings461.sound_hints", "myriad.settings461.sound_hints.hint", "", "重要声音文字提示 Important sound cues zhongyaoshengyinwenzitishi zysywzts");
        row(ACCESS, Option.TEXT_SCALE, "myriad.settings461.text_scale", "myriad.settings461.text_scale.hint", "", "说明字号 Description size shuomingzihao smzh 字体 字号 放大 ziti zihao font size larger");
        row(ACCESS, Option.KEY_HINTS, "myriad.settings461.key_hints", "myriad.settings461.key_hints.hint", "", "按键提示 Key hints anjiantishi ajts 快捷键提示 kjj");
        row(HOME, "intro", "myriad.settings461.intro", "myriad.settings461.intro.hint", "", "万象初境 First Realm wanxiangchujing wxcj");
    }

    public static Row get(String id) { return ROWS.get(id); }
    public static List<Row> all() { return List.copyOf(ROWS.values()); }
    public static List<Row> search(String query) {
        String term = normalize(query.strip());
        if (term.isEmpty()) return List.of();
        return ROWS.values().stream().filter(r -> r.terms.contains(term))
                .sorted(java.util.Comparator.comparingInt(r -> rank(r, term))).toList();
    }

    private static int rank(Row row, String term) {
        if (row.option == Option.CAMERA && List.of("镜头", "震动", "晕", "jingtou", "jt", "camera").contains(term)) return 0;
        return row.terms.startsWith(term) ? 1 : 2;
    }
}
