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
    static {for(String cue:new String[]{"cast","hit","field","shield","echo","pulse","pierce","end"})KEHENG.put(cue,register("keheng_"+cue));}
    public static SoundEvent keheng(String cue){return KEHENG.get(cue).get();}
    private static final java.util.Map<String,java.util.function.Supplier<SoundEvent>> YIKE=new java.util.HashMap<>();
    static {for(String cue:new String[]{"basic","shot_0","shot_1","shot_2","impact","warning","mark","barrier","deploy","close","heavy_charge","heavy_flight","heavy_impact","beam_charge","beam_loop","beam_tick","beam_end"})YIKE.put(cue,register("yike_"+cue));}
    public static SoundEvent yike(String cue){return YIKE.get(cue).get();}
    private static final java.util.Map<String,java.util.function.Supplier<SoundEvent>> RIVET=new java.util.HashMap<>();
    static {for(String cue:new String[]{"hammer_lift","hammer_swing","anchor","wall_hit","anchor_hit","strut","cable","protocol","charge","charge_release"})RIVET.put(cue,register("rivet_"+cue));}
    public static SoundEvent rivet(String cue){return RIVET.get(cue).get();}
    private ModSounds() { }
    private static final java.util.Map<String,java.util.function.Supplier<SoundEvent>> SHUO=new java.util.HashMap<>();
    static {for(String cue:new String[]{"draw","sheathe","slash","parry","charge"})SHUO.put(cue,register("shuo_"+cue));}
    private static final java.util.Map<String,java.util.function.Supplier<SoundEvent>> CENDU=new java.util.HashMap<>();
    static {
        for (String cue : "wood silk draw ring jab1 jab2 jab3 jab4 perfect crest1 crest2 crest3 ebb shield break step guard catch dodge sweep rush wave fracture flurry".split(" ")) CENDU.put(cue,register("cendu_"+cue));
    }
    public static SoundEvent cendu(String cue) { return CENDU.get(cue).get(); }

    public static SoundEvent shuo(String cue){return SHUO.get(cue).get();}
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
