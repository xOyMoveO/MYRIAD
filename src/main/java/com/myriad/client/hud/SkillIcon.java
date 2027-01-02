package com.myriad.client.hud;

import com.myriad.client.ClientDataHolder;
import java.util.Map;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import com.myriad.character.Skill;

/**
 * 技能图标槽：渲染 assets/myriad/textures/gui/skill_icons/generated 下的角色技能图标；
 * 大招（终极技能）金色边框 + 左上角「大」标记。
 */
public class SkillIcon {
    /** 图标本身已有角色化金属边框；这里仅提供克制的外轮廓与状态色。 */
    private static final int FRAME_OUTER = 0xD0141821;
    private static final int FRAME_SHADOW = 0x80000000;
    private static final int ACCENT_READY = 0xB8B9C5D0;
    private static final int ACCENT_CD = 0xA0646A76;
    private static final int ACCENT_ULTIMATE = 0xC9E2B94B;
    private static final Map<String, String> GENERATED_ICON_PATHS = Map.ofEntries(
            Map.entry("g1_xuanchen_pa", "xuanchen/passive"),
            Map.entry("g1_xuanchen_n1", "xuanchen/lingfu"),
            Map.entry("g1_xuanchen_mb", "xuanchen/moyanghuzhen"),
            Map.entry("g1_xuanchen_ua", "xuanchen/zhoutianfuzhen"),
            Map.entry("g1_sulan_pa", "sulan/passive"),
            Map.entry("g1_sulan_n1", "sulan/jifengtuci"),
            Map.entry("g1_sulan_n2", "sulan/lingfengbiaoji"),
            Map.entry("g1_sulan_ma", "sulan/fengqiang"),
            Map.entry("g1_sulan_ua", "sulan/yufengqianli"),
            Map.entry("g2_lingyuan_pa", "lingyuan/passive"),
            Map.entry("g2_lingyuan_n1", "lingyuan/poyunshi"),
            Map.entry("g2_lingyuan_n2", "lingyuan/huaxingweijian"),
            Map.entry("g2_lingyuan_ma", "lingyuan/wanjianjue"),
            Map.entry("g2_lingyuan_ua", "lingyuan/sanqianguizong"),
            Map.entry("g2_hanze_pa", "hanze/passive"),
            Map.entry("g2_hanze_n1", "hanze/bingzhuishu"),
            Map.entry("g2_hanze_n2", "hanze/shuangdun"),
            Map.entry("g2_hanze_ma", "hanze/jueduilingdu"),
            Map.entry("g2_hanze_ua", "hanze/qianlibingfeng"),
            Map.entry("g2_qingluo_pa", "qingluo/passive"),
            Map.entry("g2_qingluo_n1", "qingluo/qingtengyu"),
            Map.entry("g2_qingluo_ma", "qingluo/huxindanzhen"),
            Map.entry("g2_qingluo_mb", "qingluo/qiansiduoe"),
            Map.entry("g2_qingluo_ua", "qingluo/wanmuchunhui"),
            // Keep legacy keys for old skill instances. Current candidates use their own IDs.
            Map.entry("g1_yingxiao_pa", "yingxiao/g1_yingxiao_pa"),
            Map.entry("g1_yingxiao_pb", "yingxiao/g1_yingxiao_pb"),
            Map.entry("g1_yingxiao_n1", "yingxiao/g1_yingxiao_n1"),
            Map.entry("g1_yingxiao_n2", "yingxiao/g1_yingxiao_n2"),
            Map.entry("g1_yingxiao_ma", "yingxiao/g1_yingxiao_ma"),
            Map.entry("g1_yingxiao_mb", "yingxiao/g1_yingxiao_mb"),
            Map.entry("g1_yingxiao_ua", "yingxiao/g1_yingxiao_ua"),
            Map.entry("g1_yingxiao_ub", "yingxiao/g1_yingxiao_ub"),

            Map.entry("g1_tianxing_pa", "tianxing/g1_tianxing_pa"),
            Map.entry("g1_tianxing_pb", "tianxing/g1_tianxing_pb"),
            Map.entry("g1_tianxing_n1", "tianxing/g1_tianxing_n1"),
            Map.entry("g1_tianxing_n2", "tianxing/g1_tianxing_n2"),
            Map.entry("g1_tianxing_ma", "tianxing/g1_tianxing_ma"),
            Map.entry("g1_tianxing_mb", "tianxing/g1_tianxing_mb"),
            Map.entry("g1_tianxing_ua", "tianxing/g1_tianxing_ua"),
            Map.entry("g1_tianxing_ub", "tianxing/g1_tianxing_ub"),

            Map.entry("g1_fenjue_pa", "fenjue/g1_fenjue_pa"),
            Map.entry("g1_fenjue_pb", "fenjue/g1_fenjue_pb"),
            Map.entry("g1_fenjue_n1", "fenjue/g1_fenjue_n1"),
            Map.entry("g1_fenjue_n2", "fenjue/g1_fenjue_n2"),
            Map.entry("g1_fenjue_ma", "fenjue/g1_fenjue_ma"),
            Map.entry("g1_fenjue_mb", "fenjue/g1_fenjue_mb"),
            Map.entry("g1_fenjue_ua", "fenjue/g1_fenjue_ua"),
            Map.entry("g1_fenjue_ub", "fenjue/g1_fenjue_ub"),

            Map.entry("g2_chixiao_pa", "chixiao/g2_chixiao_pa"),
            Map.entry("g2_chixiao_pb", "chixiao/g2_chixiao_pb"),
            Map.entry("g2_chixiao_n1", "chixiao/g2_chixiao_n1"),
            Map.entry("g2_chixiao_n2", "chixiao/g2_chixiao_n2"),
            Map.entry("g2_chixiao_ma", "chixiao/g2_chixiao_ma"),
            Map.entry("g2_chixiao_mb", "chixiao/g2_chixiao_mb"),
            Map.entry("g2_chixiao_ua", "chixiao/g2_chixiao_ua"),
            Map.entry("g2_chixiao_ub", "chixiao/g2_chixiao_ub"),

            Map.entry("g2_yunsheng_pa", "yunsheng/g2_yunsheng_pa"),
            Map.entry("g2_yunsheng_pb", "yunsheng/g2_yunsheng_pb"),
            Map.entry("g2_yunsheng_n1", "yunsheng/g2_yunsheng_n1"),
            Map.entry("g2_yunsheng_n2", "yunsheng/g2_yunsheng_n2"),
            Map.entry("g2_yunsheng_ma", "yunsheng/g2_yunsheng_ma"),
            Map.entry("g2_yunsheng_mb", "yunsheng/g2_yunsheng_mb"),
            Map.entry("g2_yunsheng_ua", "yunsheng/g2_yunsheng_ua"),
            Map.entry("g2_yunsheng_ub", "yunsheng/g2_yunsheng_ub"),

            Map.entry("keheng_kehen", "keheng/kehen"),
            Map.entry("keheng_hengbu", "keheng/hengbu"),
            Map.entry("keheng_chizhen", "keheng/chizhen"),
            Map.entry("keheng_cuopaibu", "keheng/cuopaibu"),
            Map.entry("keheng_chijie", "keheng/chijie"),
            Map.entry("keheng_suixing", "keheng/suixing"),
            Map.entry("keheng_yimiao", "keheng/yimiao"),
            Map.entry("keheng_zhongke", "keheng/zhongke"),

            Map.entry("shuo_nadao_drawn", "shuo/shuo_nadao_drawn"),
            Map.entry("shuo_qiaofan_drawn", "shuo/shuo_qiaofan_drawn"),
            Map.entry("shuo_yishan_drawn", "shuo/shuo_yishan_drawn"),
            Map.entry("shuo_duanliu_drawn", "shuo/shuo_duanliu_drawn"),
            Map.entry("shuo_wusheng_drawn", "shuo/shuo_wusheng_drawn"),
            Map.entry("shuo_canyue_drawn", "shuo/shuo_canyue_drawn"),
            Map.entry("shuo_cangfeng", "shuo/passive"),
            Map.entry("shuo_jianqie", "shuo/shuo_jianqie"),
            Map.entry("shuo_nadao", "shuo/shuo_nadao"),
            Map.entry("shuo_qiaofan", "shuo/shuo_qiaofan"),
            Map.entry("shuo_qiaofan_2", "shuo/shuo_qiaofan_2"),
            Map.entry("shuo_yishan", "shuo/shuo_yishan"),
            Map.entry("shuo_duanliu", "shuo/shuo_duanliu"),
            Map.entry("shuo_wusheng", "shuo/shuo_wusheng"),
            Map.entry("shuo_canyue", "shuo/shuo_canyue"),
            Map.entry("shuo_canyue_2", "shuo/shuo_canyue_2"),
            Map.entry("xuanchen_passive", "xuanchen/passive"),
            Map.entry("lingfu", "xuanchen/lingfu"),
            Map.entry("chuansongzhen", "xuanchen/chuansongzhen"),
            Map.entry("moyanghuzhen", "xuanchen/moyanghuzhen"),
            Map.entry("zhoutianfuzhen", "xuanchen/zhoutianfuzhen"),
            Map.entry("g1_xuanchen_pb", "xuanchen/fuyingongming"),
            Map.entry("g1_xuanchen_n2", "xuanchen/chuansongzhen"),
            Map.entry("g1_xuanchen_ma", "xuanchen/molinghufu"),
            Map.entry("g1_xuanchen_ub", "xuanchen/fengjiefulao"),
            Map.entry("sulan_passive", "sulan/passive"),
            Map.entry("sulan_basic", "sulan/sulan_basic"),
            Map.entry("sulan_empowered", "sulan/sulan_empowered"),
            Map.entry("jifengtuci", "sulan/jifengtuci"),
            Map.entry("g1_sulan_n1_2", "sulan/jifengtuci_2"),
            Map.entry("lingfengbiaoji", "sulan/lingfengbiaoji"),
            Map.entry("fengqiang", "sulan/fengqiang"),
            Map.entry("yufengqianli", "sulan/yufengqianli"),
            Map.entry("g1_sulan_pb", "sulan/luefenglianren"),
            Map.entry("g1_sulan_mb", "sulan/huixuanfengren"),
            Map.entry("g1_sulan_mb_2", "sulan/huixuanfengren_2"),
            Map.entry("g1_sulan_ub", "sulan/fengyuguizhen"),
            Map.entry("g1_sulan_ub_2", "sulan/fengyuguizhen_2"),
            Map.entry("lingyuan_passive", "lingyuan/passive"),
            Map.entry("poyunshi", "lingyuan/poyunshi"),
            Map.entry("huaxingweijian", "lingyuan/huaxingweijian"),
            Map.entry("wanjianjue", "lingyuan/wanjianjue"),
            Map.entry("sanqianguizong", "lingyuan/sanqianguizong"),
            Map.entry("g2_lingyuan_pb", "lingyuan/cangfengyangshi"),
            Map.entry("g2_lingyuan_mb", "lingyuan/dingyuejianzhen"),
            Map.entry("g2_lingyuan_ub", "lingyuan/yijiankaitian"),
            Map.entry("hanze_passive", "hanze/passive"),
            Map.entry("bingzhuishu", "hanze/bingzhuishu"),
            Map.entry("shuangdun", "hanze/shuangdun"),
            Map.entry("jueduilingdu", "hanze/jueduilingdu"),
            Map.entry("qianlibingfeng", "hanze/qianlibingfeng"),
            Map.entry("g2_hanze_pb", "hanze/ningshuangjia"),
            Map.entry("g2_hanze_mb", "hanze/liebingchangleng"),
            Map.entry("g2_hanze_ub", "hanze/xuandongbilei"),
            Map.entry("qingluo_passive", "qingluo/passive"),
            Map.entry("qingtengyu", "qingluo/qingtengyu"),
            Map.entry("huxindanzhen", "qingluo/huxindanzhen"),
            Map.entry("qiansiduoe", "qingluo/qiansiduoe"),
            Map.entry("wanmuchunhui", "qingluo/wanmuchunhui"),
            Map.entry("g2_qingluo_pb", "qingluo/cailinghualu"),
            Map.entry("g2_qingluo_n2", "qingluo/fushengteng"),
            Map.entry("g2_qingluo_ub", "qingluo/xuanhutianmu"),
            Map.entry("rivet_station_armor", "rivet/rivet_station_armor"),
            Map.entry("rivet_breach_rhythm", "rivet/rivet_breach_rhythm"),
            Map.entry("rivet_impact_hammer", "rivet/rivet_impact_hammer"),
            Map.entry("rivet_tactical_anchor", "rivet/rivet_tactical_anchor"),
            Map.entry("rivet_emergency_strut", "rivet/rivet_emergency_strut"),
            Map.entry("rivet_tow_cable", "rivet/rivet_tow_cable"),
            Map.entry("rivet_tow_cable_2", "rivet/rivet_tow_cable_2"),
            Map.entry("rivet_hold_protocol", "rivet/rivet_hold_protocol"),
            Map.entry("rivet_breach_charge", "rivet/rivet_breach_charge"),
            Map.entry("luoxia_chase_dusk", "luoxia/luoxia_chase_dusk"),
            Map.entry("luoxia_steady_dusk", "luoxia/luoxia_steady_dusk"),
            Map.entry("luoxia_dusk_mark", "luoxia/luoxia_dusk_mark"),
            Map.entry("luoxia_slant_step", "luoxia/luoxia_slant_step"),
            Map.entry("luoxia_feather_burst", "luoxia/luoxia_feather_burst"),
            Map.entry("luoxia_last_sun", "luoxia/luoxia_last_sun"),
            Map.entry("luoxia_thousand_feathers", "luoxia/luoxia_thousand_feathers"),
            Map.entry("luoxia_sunset_line", "luoxia/luoxia_sunset_line"),
            Map.entry("yinzhe_shigu", "yinzhe/yinzhe_shigu"),
            Map.entry("yinzhe_zimu", "yinzhe/yinzhe_zimu"),
            Map.entry("yinzhe_shisui", "yinzhe/yinzhe_shisui"),
            Map.entry("yinzhe_yugu", "yinzhe/yinzhe_yugu"),
            Map.entry("yinzhe_guxing", "yinzhe/yinzhe_guxing"),
            Map.entry("yinzhe_tuike", "yinzhe/yinzhe_tuike"),
            Map.entry("yinzhe_shixin", "yinzhe/yinzhe_shixin"),
            Map.entry("yinzhe_chaozong", "yinzhe/yinzhe_chaozong"),
            Map.entry("huzuo_duet", "huzuo/huzuo_duet"),
            Map.entry("huzuo_trick", "huzuo/huzuo_trick"),
            Map.entry("huzuo_dart", "huzuo/huzuo_dart"),
            Map.entry("huzuo_double", "huzuo/huzuo_double"),
            Map.entry("huzuo_bridge", "huzuo/huzuo_bridge"),
            Map.entry("huzuo_masks", "huzuo/huzuo_masks"),
            Map.entry("huzuo_opening", "huzuo/huzuo_opening"),
            Map.entry("huzuo_curtain", "huzuo/huzuo_curtain"),
            Map.entry("huzuo_stab", "huzuo/huzuo_stab"),
            Map.entry("huzuo_veil", "huzuo/huzuo_veil"),
            Map.entry("huzuo_leap", "huzuo/huzuo_leap"),
            Map.entry("huzuo_shadow", "huzuo/huzuo_shadow"),
            Map.entry("huzuo_farewell", "huzuo/huzuo_farewell"),
            Map.entry("huzuo_hunt", "huzuo/huzuo_hunt"),
            Map.entry("huzuo_pull", "huzuo/huzuo_pull"),
            Map.entry("huzuo_applause", "huzuo/huzuo_applause"),
            Map.entry("qinuo_sweep", "qinuo/qinuo_sweep"),
            Map.entry("qinuo_shift", "qinuo/qinuo_shift"),
            Map.entry("qinuo_piercer", "qinuo/qinuo_piercer"),
            Map.entry("qinuo_brace", "qinuo/qinuo_brace"),
            Map.entry("qinuo_star", "qinuo/qinuo_star"),
            Map.entry("qinuo_blades", "qinuo/qinuo_blades"),
            Map.entry("qinuo_blast", "qinuo/qinuo_blast"),
            Map.entry("qinuo_rotate", "qinuo/qinuo_rotate"),
            Map.entry("qinuo_resonance", "qinuo/qinuo_resonance"),
            Map.entry("qinuo_matrix", "qinuo/qinuo_matrix"),
            Map.entry("qinuo_authorize", "qinuo/qinuo_authorize"),
            Map.entry("qinuo_formation", "qinuo/qinuo_formation"),
            Map.entry("qinuo_boost", "qinuo/qinuo_boost"),
            Map.entry("qinuo_link", "qinuo/qinuo_link"),
            Map.entry("qinuo_armor", "qinuo/qinuo_armor"),
            Map.entry("qinuo_fort", "qinuo/qinuo_fort"),
            Map.entry("jie_tinggu", "jie/jie_tinggu"),
            Map.entry("jie_liubai", "jie/jie_liubai"),
            Map.entry("jie_gouyue", "jie/jie_gouyue"),
            Map.entry("jie_ruxi", "jie/jie_ruxi"),
            Map.entry("jie_tanyue", "jie/jie_tanyue"),
            Map.entry("jie_hengguan", "jie/jie_hengguan"),
            Map.entry("jie_gutian", "jie/jie_gutian"),
            Map.entry("jie_hefeng", "jie/jie_hefeng"),
            Map.entry("cendu_keep_distance", "cendu/cendu_keep_distance"),
            Map.entry("cendu_brace_shore", "cendu/cendu_brace_shore"),
            Map.entry("cendu_measure_tide", "cendu/cendu_measure_tide"),
            Map.entry("cendu_yield_shore", "cendu/cendu_yield_shore"),
            Map.entry("cendu_bridge_guard", "cendu/cendu_bridge_guard"),
            Map.entry("cendu_sidestep_thrust", "cendu/cendu_sidestep_thrust"),
            Map.entry("cendu_close_crossing", "cendu/cendu_close_crossing"),
            Map.entry("cendu_break_tide", "cendu/cendu_break_tide"),
            Map.entry("yike_rainbow_mark", "yike/yike_rainbow_mark"),
            Map.entry("yike_steady_barrier", "yike/yike_steady_barrier"),
            Map.entry("yike_rainbow_shell", "yike/yike_rainbow_shell"),
            Map.entry("yike_refraction_denial", "yike/yike_refraction_denial"),
            Map.entry("yike_fixed_artillery", "yike/yike_fixed_artillery"),
            Map.entry("yike_mobile_array", "yike/yike_mobile_array"),
            Map.entry("yike_distant_bombardment", "yike/yike_distant_bombardment"),
            Map.entry("yike_prismatic_beam", "yike/yike_prismatic_beam"));

    /** 已绘制独立图标的分支用自身 ID，未重绘的分支保持原有别名。 */
    private static String iconPath(String skillId) {
        String direct = GENERATED_ICON_PATHS.get(skillId);
        if (direct != null) return direct;
        var ability = com.myriad.character.FirstGroupSkills.byId(skillId);
        return ability == null ? null : GENERATED_ICON_PATHS.get(ability.iconAlias());
    }

    /** 技能图标以独立 GUI 纹理按需加载；文件位于 textures/gui/skill_icons/generated。 */
    public static boolean hasIcon(String skillId) {
        String path = iconPath(skillId);
        return path != null && hasResource("textures/gui/skill_icons/generated/" + path + ".png");
    }

    private static Identifier iconTexture(String skillId) {
        return Identifier.fromNamespaceAndPath("myriad",
                "textures/gui/skill_icons/generated/" + iconPath(skillId) + ".png");
    }

    /** 二段技能与动态状态在服务器同步窗口内切换为独立图标。 */
    private static String displayedSkillId(String skillId) {
        if (skillId.startsWith("huzuo_")) return com.myriad.client.state.TwinClient.icon(skillId);
        if (skillId.startsWith("qinuo_")) return com.myriad.client.state.QinuoClient.icon(skillId);
        if (("g1_sulan_pa".equals(skillId) || "g1_sulan_pb".equals(skillId))
                && ClientDataHolder.syncedCounter("sulan_passive_ready") > 0) {
            return "sulan_empowered";
        }
        String recastBuff = switch (skillId) {
            case "rivet_tow_cable" -> "rivet_tow_cable_recast";
            case "shuo_qiaofan" -> "shuo_qiaofan_recast";
            case "shuo_canyue" -> "shuo_canyue_recast";
            case "g1_sulan_n1" -> "g1_sulan_n1_recast";
            case "g1_sulan_mb" -> "g1_sulan_mb_boost";
            case "g1_sulan_ub" -> "g1_sulan_ub_recast";
            default -> null;
        };
        return recastBuff != null && ClientDataHolder.buffs().getOrDefault(recastBuff, 0) > 0
                ? skillId + "_2" : skillId.startsWith("shuo_") && ClientDataHolder.syncedCounter("g1_shuo_drawn")>0
                && GENERATED_ICON_PATHS.containsKey(skillId+"_drawn") ? skillId+"_drawn" : skillId;
    }

    // Both misses and hits are valid only for the current resource packs.
    private static final Map<String, Boolean> AVAILABLE = new java.util.HashMap<>();

    public static void invalidateResources() { AVAILABLE.clear(); }

    public static boolean hasResource(String path) {
        return AVAILABLE.computeIfAbsent(path, key -> net.minecraft.client.Minecraft.getInstance()
                .getResourceManager().getResource(Identifier.fromNamespaceAndPath("myriad", key)).isPresent());
    }

    /** Menu artwork without HUD frames, cooldown marks or branch badges. */
    public static void drawArtwork(GuiGraphicsExtractor gui, Font font, int x, int y, int size, Skill skill) {
        String displayedId = displayedSkillId(skill.getId());
        if (hasIcon(displayedId)) {
            gui.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, iconTexture(displayedId),
                    x, y, 0, 0, size, size, size, size);
        } else {
            String name = net.minecraft.network.chat.Component.translatable("skill.myriad." + skill.getId()).getString();
            gui.text(font, name.isEmpty() ? "?" : name.substring(0, 1), x, y, 0xFFE8CE90);
        }
    }

    public static void draw(GuiGraphicsExtractor gui, Font font, int x, int y, int size,
            Skill skill, boolean ultimate, boolean ready, String keyLabel) {
        boolean effectiveReady = ready;

        int accent = ultimate && effectiveReady ? ACCENT_ULTIMATE : (effectiveReady ? ACCENT_READY : ACCENT_CD);
        // 用阴影和深色细描边承托图标，避免原先高亮四边框与图标自带边框互相抢眼。
        gui.fill(x + 1, y + 1, x + size + 2, y + size + 2, FRAME_SHADOW);
        gui.fill(x - 1, y - 1, x + size + 1, y + size + 1, FRAME_OUTER);
        String displayedId = displayedSkillId(skill.getId());
        if (hasIcon(displayedId)) {
            gui.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, iconTexture(displayedId),
                    x, y, 0, 0, size, size, size, size);
        } else if (ultimate) {
            gui.text(font, "大", x + (size - font.width("大")) / 2,
                    y + (size - font.lineHeight) / 2, ACCENT_ULTIMATE);
        } else {
            int color = effectiveReady ? 0xFFFFFFFF : 0xFF9A9A9A;
            gui.text(font, keyLabel, x + (size - font.width(keyLabel)) / 2,
                    y + (size - font.lineHeight) / 2, color);
        }
        // 只在外轮廓上保留两条短状态线，冷却/大招状态仍清晰，但不遮挡图标画面。
        gui.fill(x + 3, y - 1, x + size - 3, y, accent);
        gui.fill(x + 3, y + size, x + size - 3, y + size + 1, accent);
        if (skill instanceof com.myriad.character.ability.AbilitySkill ability) {
            int index = ability.index();
            if(ability.role().equals("shuo")&&!ability.isPassive()){
                boolean recast=ClientDataHolder.buffTicks(skill.getId()+"_recast")>0;
                boolean drawn=ClientDataHolder.syncedCounter("g1_shuo_drawn")>0;
                String form=recast?"续":drawn?"刃":"鞘";
                gui.fill(x+size-11,y+size-12,x+size,y+size,0xDD101C29);
                gui.text(font,form,x+size-10,y+size-11,drawn?0xFFCEEEFF:0xFFE8D6A7);
            }
            if (index < 2 || index >= 4) gui.text(font, (index & 1) == 0 ? "A" : "B", x + 2, y + 1, 0xFFFFFFC2);
            if (ClientDataHolder.buffs().getOrDefault(skill.getId()+"_recast",0) > 0) {
                gui.fill(x,y+size-2,x+size,y+size,0xFFFF93D9);
                gui.text(font,"↩",x+size-8,y+1,0xFFFFA7DD);
            }
        }
    }

    /** Buff 栏的紧凑技能图标；沿用技能栏同一贴图，不绘制按键、等级和冷却状态。 */
    public static void drawBuff(GuiGraphicsExtractor gui, Font font, int x, int y, int size, Skill skill) {
        gui.fill(x - 1, y - 1, x + size + 1, y + size + 1, FRAME_OUTER);
        if (hasIcon(skill.getId())) {
            gui.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, iconTexture(skill.getId()),
                    x, y, 0, 0, size, size, size, size);
        } else {
            String name = net.minecraft.network.chat.Component.translatable("skill.myriad." + skill.getId()).getString();
            String mark = name.isEmpty() ? "◆" : name.substring(0, 1);
            gui.text(font, mark, x + (size - font.width(mark)) / 2, y + (size - font.lineHeight) / 2, 0xFFBFEFFF);
        }
    }

    /** 野怪奖励 Buff 的独立图标；资源位于 gui/sprites/buff_icons。 */
    public static boolean hasMonsterBuffIcon(String buffId) {
        return hasResource("textures/gui/sprites/buff_icons/" + buffId + ".png");
    }

    public static void drawMonsterBuff(GuiGraphicsExtractor gui, int x, int y, int size, String buffId) {
        gui.fill(x - 1, y - 1, x + size + 1, y + size + 1, FRAME_OUTER);
        gui.blitSprite(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED,
                Identifier.fromNamespaceAndPath("myriad", "buff_icons/" + buffId), x, y, size, size);
    }

}
