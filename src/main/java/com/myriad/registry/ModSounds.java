package com.myriad.registry;

import com.myriad.Myriad;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

/** 模组技能音效注册表。 */
public final class ModSounds {
    /** Forces synchronous registration of this class's static entries during mod initialization. */
    public static void initialize() { Night.values(); }

    public enum Night {
        THROW(0.55f),
        HIT(0.46f),
        BLOCK(0.46f),
        ENTER(0.32f),
        EXIT(0.28f),
        DASH(0.56f),
        CONTACT(0.40f),
        OUT(0.51f),
        RETURN_VANISH(0.37f),
        RETURN_ARRIVE(0.41f),
        WINDUP(0.57f),
        BLINK(0.43f),
        STAB(0.60f),
        CANCEL(0.30f),
        SHIELD_OPEN(0.53f),
        ABSORB(0.34f),
        SHIELD_BREAK(0.50f);

        public final SoundEvent sound;
        public final float volume;

        Night(float volume) {
            this.volume = volume;
            this.sound = register("yingxiao_" + name().toLowerCase(java.util.Locale.ROOT)).get();
        }
    }

    public static final java.util.function.Supplier<SoundEvent> HANZE_PASSIVE_PROC = register("hanze_passive_proc");
    public static final java.util.function.Supplier<SoundEvent> HANZE_ICE_SPIKE_CAST = register("hanze_ice_spike_cast");
    public static final java.util.function.Supplier<SoundEvent> HANZE_FROST_SHIELD_CAST = register("hanze_frost_shield_cast");
    public static final java.util.function.Supplier<SoundEvent> HANZE_ABSOLUTE_ZERO_CHARGE = register("hanze_absolute_zero_charge");
    public static final java.util.function.Supplier<SoundEvent> HANZE_ABSOLUTE_ZERO_BURST = register("hanze_absolute_zero_burst");
    public static final java.util.function.Supplier<SoundEvent> HANZE_FROZEN_EXPANSE_CAST = register("hanze_frozen_expanse_cast");

    public static final java.util.function.Supplier<SoundEvent> UI_LEVEL_UP = register("ui_level_up");
    public static final java.util.function.Supplier<SoundEvent> UI_PURCHASE = register("ui_purchase");
    public static final java.util.function.Supplier<SoundEvent> BGM_HERO_SELECT = register("bgm_hero_select");
    public static final java.util.function.Supplier<SoundEvent> BGM_MATCH_START = register("bgm_match_start");
    public static final java.util.function.Supplier<SoundEvent> BGM_MATCH_VICTORY = register("bgm_match_victory");
    public static final java.util.function.Supplier<SoundEvent> BGM_MATCH_DEFEAT = register("bgm_match_defeat");
    public static final java.util.function.Supplier<SoundEvent> BGM_LOBBY_CLOUD_FLUTE = register("bgm_lobby_cloud_flute");
    public static final java.util.function.Supplier<SoundEvent> BGM_LOBBY_STARLIGHT_PULSE = register("bgm_lobby_starlight_pulse");
    public static final java.util.function.Supplier<SoundEvent> BGM_LOBBY_MYRIAD_HORIZON = register("bgm_lobby_myriad_horizon");
    public static final java.util.function.Supplier<SoundEvent> COMBAT_SWING = register("combat_swing");
    public static final java.util.function.Supplier<SoundEvent> LINGYUAN_HEAVEN_SWEEP = register("lingyuan_heaven_sweep");
    public static final java.util.function.Supplier<SoundEvent> TIANXING_CHARGE = register("skill_tianxing_charge");
    public static final java.util.function.Supplier<SoundEvent> TIANXING_CAST = register("skill_tianxing_cast");
    public static final java.util.function.Supplier<SoundEvent> TIANXING_HIT = register("skill_tianxing_hit");
    public static final java.util.function.Supplier<SoundEvent> TIANXING_GUARD = register("skill_tianxing_guard");
    public static final java.util.function.Supplier<SoundEvent> TIANXING_PULSE = register("skill_tianxing_pulse");
    public static final java.util.function.Supplier<SoundEvent> TIANXING_JUDGMENT = register("skill_tianxing_judgment");
    public static final java.util.function.Supplier<SoundEvent> FENJUE_SLASH_BLADE = register("skill_fenjue_slash_blade");
    public static final java.util.function.Supplier<SoundEvent> FENJUE_SLASH_FIRE = register("skill_fenjue_slash_fire");
    public static final java.util.function.Supplier<SoundEvent> FENJUE_STEP_WIND = register("skill_fenjue_step_wind");
    public static final java.util.function.Supplier<SoundEvent> FENJUE_STEP_SLASH = register("skill_fenjue_step_slash");
    public static final java.util.function.Supplier<SoundEvent> FENJUE_CAGE_CAST = register("skill_fenjue_cage_cast");
    public static final java.util.function.Supplier<SoundEvent> FENJUE_CAGE_OPEN = register("skill_fenjue_cage_open");
    public static final java.util.function.Supplier<SoundEvent> FENJUE_BURST_CHARGE = register("skill_fenjue_burst_charge");
    public static final java.util.function.Supplier<SoundEvent> FENJUE_BURST_RELEASE = register("skill_fenjue_burst_release");
    public static final java.util.function.Supplier<SoundEvent> FENJUE_SEA_JUMP = register("skill_fenjue_sea_jump");
    public static final java.util.function.Supplier<SoundEvent> FENJUE_SEA_IMPACT = register("skill_fenjue_sea_impact");
    public static final java.util.function.Supplier<SoundEvent> FENJUE_ARMOR_IGNITE = register("skill_fenjue_armor_ignite");
    private static final java.util.Map<com.myriad.combat.CombatImpactProfile,java.util.function.Supplier<SoundEvent>> IMPACTS =
            new java.util.EnumMap<>(com.myriad.combat.CombatImpactProfile.class);
    static {
        for(var profile:com.myriad.combat.CombatImpactProfile.values())
            IMPACTS.put(profile,register("combat_impact_"+profile.id));
    }
    public static SoundEvent impact(com.myriad.combat.CombatImpactProfile profile){return IMPACTS.get(profile).get();}
    public static final java.util.function.Supplier<SoundEvent> KILL_SINGLE = register("announcement_kill_single");
    public static final java.util.function.Supplier<SoundEvent> KILL_DOUBLE = register("announcement_kill_double");
    public static final java.util.function.Supplier<SoundEvent> KILL_TRIPLE = register("announcement_kill_triple");
    public static final java.util.function.Supplier<SoundEvent> KILL_QUADRA = register("announcement_kill_quadra");
    public static final java.util.function.Supplier<SoundEvent> KILL_PENTA = register("announcement_kill_penta");

    private static final java.util.Map<String,java.util.function.Supplier<SoundEvent>> KEHENG=new java.util.HashMap<>();
    static {for(String cue:new String[]{"cast","thrust","hit","peel","blink","cut","finale","rift_set","pierce","echo","break","reverse","restore","unlock","bell","receipt","pulse","end","field","shield","foresight","rewind","suspend","resume","multi"})KEHENG.put(cue,register("keheng_"+cue));}
    public static SoundEvent keheng(String cue){return KEHENG.get(cue).get();}
    private static final java.util.Map<String,java.util.function.Supplier<SoundEvent>> YIKE=new java.util.HashMap<>();
    static {for(String cue:new String[]{"basic","shot_0","shot_1","shot_2","impact","warning","mark","barrier","deploy","close","heavy_charge","heavy_flight","heavy_impact","beam_charge","beam_loop","beam_tick","beam_end"})YIKE.put(cue,register("yike_"+cue));}
    public static SoundEvent yike(String cue){return YIKE.get(cue).get();}
    private static final java.util.Map<String,java.util.function.Supplier<SoundEvent>> RIVET=new java.util.HashMap<>();
    static {for(String cue:new String[]{
            "hammer_lift","hammer_swing","swing_heavy","mech_latch","mech_valve","mech_inspect","mech_cancel","charge_loop",
            "armor_lock","armor_fortify","armor_break","strut","strut_crush_ready",
            "overload_prime","overload_hit","overload_precision",
            "wall_hit","wall_metal","wall_wood","wall_dirt","wall_ice","wall_barricade","anchor_hit","anchor_perfect",
            "anchor","anchor_reclaim","barricade_deploy","barricade_repair","barricade_break","barricade_shatter",
            "cable","winch_loop","winch_release","plunge_land",
            "protocol","protocol_loop","charge","charge_run_loop","charge_release",
            "tone_anchor_ready","tone_fortified","tone_perfect",
            "callout_anchor_ready","callout_crush_ready","callout_fortified","callout_protocol"})
        RIVET.put(cue,register("rivet_"+cue));}
    public static SoundEvent rivet(String cue){return RIVET.getOrDefault(cue, RIVET.get("wall_hit")).get();}
    private ModSounds() { }
    private static final java.util.Map<String,java.util.function.Supplier<SoundEvent>> SHUO=new java.util.HashMap<>();
    static {for(String cue:new String[]{"draw","sheathe","slash","parry","charge","cut_down","cut_rise","cut_sweep","cut_return",
            "step","graze","perfect","break_arrow","mark","burst","ready","pursuit","flash","reverse",
            "interrupt","silent","finish","kill","moon_1","moon_2","moon_3","friction"})SHUO.put(cue,register("shuo_"+cue));}
    private static final java.util.Map<String,java.util.function.Supplier<SoundEvent>> CENDU=new java.util.HashMap<>();
    static {
        for (String cue : "wood silk draw ring jab1 jab2 jab3 jab4 perfect crest1 crest2 crest3 ebb shield break step guard catch dodge sweep rush wave fracture flurry".split(" ")) CENDU.put(cue,register("cendu_"+cue));
    }
    private static final java.util.Map<String,java.util.function.Supplier<SoundEvent>> QINUO=new java.util.HashMap<>();
    static {
        for (String cue : "shot pierce rail reload perfect resonance mark overclock deploy recall repair break chirp boost link sweep charge assemble star blade finale fort barrier blast salvo angle zero expensive full air three".split(" "))
            QINUO.put(cue,register("qinuo_"+cue));
    }
    private static final java.util.Map<String,java.util.function.Supplier<SoundEvent>> OPERA=new java.util.HashMap<>();
    static {
        for (String cue : "dart blade cross rope_pull bell swap_wei paper swap_paper veil dash mask_swap drum gong applause curtain solo_chase solo_curtain debut to_wei to_zuo double danger fallen_zuo fallen_wei reunion finale qinuo yinzhe".split(" ")) OPERA.put(cue,register("opera_"+cue));
    }
    public static SoundEvent opera(String cue) { return OPERA.get(cue).get(); }
    public static SoundEvent qinuo(String cue) { return QINUO.get(cue).get(); }
    private static final java.util.Map<String,java.util.function.Supplier<SoundEvent>> JIE = new java.util.HashMap<>();
    static {
        for (String cue : "draw hook backstab hit tear wave reset string swing rise enter return emerge fold fold_slam duel execute pulse select pass miss harvest alone".split(" "))
            JIE.put(cue,register("jie_"+cue));
    }
    private static final java.util.Map<String,java.util.function.Supplier<SoundEvent>> YINZHE = new java.util.HashMap<>();
    static {
        for (String cue : "bite slash sweep thrust drain chain transfer leap shell shell_burst devour_lock burst hive mother molt".split(" "))
            YINZHE.put(cue,register("yinzhe_"+cue));
    }
    public static SoundEvent yinzhe(String cue) { return YINZHE.get(cue).get(); }
    public static SoundEvent jie(String cue) { return JIE.get(cue).get(); }
    public static SoundEvent cendu(String cue) { return CENDU.get(cue).get(); }
    public static SoundEvent shuo(String cue){return SHUO.get(cue).get();}
    private static final java.util.Map<String,java.util.function.Supplier<SoundEvent>> SULAN=new java.util.HashMap<>();
    static {
        for (String cue : "swing1 swing2 swing3 hit porcelain_snap porcelain_peel cloth inspect eye_form eye_fade eye_detonate throw passive_return dash1 dash2 dash3 wall_open wall_intercept_eye wall_ripple return_throw return_boost return_catch ult_windup ult_turn ult_interrupt domain_open domain_collapse reject".split(" "))
            SULAN.put(cue, register("sulan_" + cue));
    }
    public static SoundEvent sulan(String cue) { return SULAN.getOrDefault(cue, SULAN.get("swing1")).get(); }
    private static final java.util.Map<String, java.util.function.Supplier<SoundEvent>> FOLEY = new java.util.HashMap<>();
    static {
        for (String family : new String[]{"blade", "wind", "fire", "ice", "water", "wood", "stone", "shot", "thunder"})
            FOLEY.put(family, register("foley_" + family));
    }
    public static SoundEvent foley(String family) { return FOLEY.get(family).get(); }
    private static java.util.function.Supplier<SoundEvent> register(String id) {
        SoundEvent sound = net.minecraft.core.Registry.register(BuiltInRegistries.SOUND_EVENT, Identifier.fromNamespaceAndPath(Myriad.MODID, id), SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath(Myriad.MODID, id)));
        return () -> sound;
    }
}
