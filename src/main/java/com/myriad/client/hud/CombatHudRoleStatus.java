package com.myriad.client.hud;

import static com.myriad.client.hud.CombatHudOverlay.skillCap;
import com.myriad.client.ClientDataHolder;
import com.myriad.character.skills.fenjue.BurningLastStandSkill;
import com.myriad.character.skills.fenjue.EmberBurnSkill;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.character.skills.fenjue.FlameSlashSkill;
import com.myriad.character.skills.fenjue.FlameStepSkill;
import com.myriad.character.skills.fenjue.LavaCageSkill;
import com.myriad.character.skills.rivet.RivetInertia;
import com.myriad.character.skills.rivet.StationArmor;
import com.myriad.client.state.LuoxiaPoseClient;
import com.myriad.client.state.SulanClientState;
import com.myriad.client.state.YikeClientState;
import static com.myriad.client.hud.CombatHudOverlay.border;
import static com.myriad.client.hud.CombatHudOverlay.label;
import static com.myriad.client.hud.CombatHudOverlay.secondsWithUnit;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.yingxiao.ShadowClones;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

final class CombatHudRoleStatus {
    private static final int CYAN = 0xFF9FDFE2;
    private static final int AMBER = 0xFFF2C488;

    /** Role HUD providers ordered alphabetically by character ID to minimize merge conflicts. */
    private static final Map<String, Function<CombatHudState.Snapshot, List<Row>>> PROVIDERS = Map.ofEntries(
            Map.entry("cendu", CombatHudRoleStatus::cendu),
            Map.entry("chixiao", CombatHudRoleStatus::chixiao),
            Map.entry("fenjue", CombatHudRoleStatus::fenjue),
            Map.entry("hanze", CombatHudRoleStatus::hanze),
            Map.entry("yinzhe", CombatHudRoleStatus::yinzhe),
            Map.entry("jie", CombatHudRoleStatus::jie),
            Map.entry("keheng", CombatHudRoleStatus::keheng),
            Map.entry("lingyuan", CombatHudRoleStatus::lingyuan),
            Map.entry("luoxia", CombatHudRoleStatus::luoxia),
            Map.entry("huzuo",TwinHud::rows),
            Map.entry("qinuo", QinuoHud::rows),
            Map.entry("qingluo", CombatHudRoleStatus::qingluo),
            Map.entry("rivet", CombatHudRoleStatus::anchor),
            Map.entry("shuo", state -> shuo(state.passive())),
            Map.entry("sulan", state -> sulan(state.passive())),
            Map.entry("tianxing", CombatHudRoleStatus::tianxing),
            Map.entry("xuanchen", CombatHudRoleStatus::xuanchen),
            Map.entry("yike", CombatHudRoleStatus::yike),
            Map.entry("yingxiao", state -> yingxiao()),
            Map.entry("yunsheng", state -> yunsheng()));

    @FunctionalInterface
    interface SlotOverlayDrawer {
        void draw(GuiGraphicsExtractor gui, CombatHudState.Slot slot, int x, int y, int size);
    }

    /** Role skill-slot overlays ordered alphabetically by character ID to minimize merge conflicts. */
    private static final Map<String, SlotOverlayDrawer> SLOT_OVERLAYS = Map.ofEntries(
            Map.entry("keheng", CombatHudRoleStatus::kehengSlot),
            Map.entry("cendu", CombatHudRoleStatus::cenduSlot),
            Map.entry("fenjue", CombatHudRoleStatus::fenjueSlot),
            Map.entry("jie", CombatHudRoleStatus::jieSlot),
            Map.entry("rivet", CombatHudRoleStatus::rivetSlot),
            Map.entry("sulan", CombatHudRoleStatus::sulanSlot),
            Map.entry("yinzhe", CombatHudRoleStatus::yinzheSlot));

    record Row(Component text, int color, float progress, Component compactText) {
        Row(Component text, int color, float progress) { this(text, color, progress, null); }
        Row(Component text, int color) { this(text, color, -1F); }
    }

    static void drawSlotOverlay(GuiGraphicsExtractor gui, CombatHudState.Slot slot, int x, int y, int size) {
        var drawer = SLOT_OVERLAYS.get(ClientDataHolder.characterId());
        if (drawer != null) drawer.draw(gui, slot, x, y, size);
    }

    private static void kehengSlot(GuiGraphicsExtractor gui, CombatHudState.Slot slot, int x, int y, int size) {
        if (slot.rank() <= 0 || !"keheng_cuopaibu".equals(slot.skill().getId())) return;
        int charges = ClientDataHolder.syncedCounter("g1_keheng_charges");
        int period = Math.max(1, ClientDataHolder.syncedCounter("g1_keheng_period"));
        float progress = 1 - Math.clamp(ClientDataHolder.buffTicks("g1_keheng_recharge") / (float) period, 0, 1);
        int width = (size - 5) / 2;
        for (int i = 0; i < 2; i++) {
            int left = x + 2 + i * (width + 1);
            gui.fill(left, y + 2, left + width, y + 5, 0xEE102D38);
            int pixels = i < charges ? width : i == charges ? Math.round(width * progress) : 0;
            if (pixels > 0) gui.fill(left, y + 2, left + pixels, y + 5, i < charges ? CYAN : AMBER);
        }
    }

    private static void cenduSlot(GuiGraphicsExtractor gui, CombatHudState.Slot slot, int x, int y, int size) {
        if (slot.rank() <= 0) return;
        String id = slot.skill().getId();
        if (!id.startsWith("cendu_")) return;
        boolean full = ClientDataHolder.syncedCounter("g1_cendu_crest") >= 3;
        int tipWindow = ClientDataHolder.buffTicks("g1_cendu_tip_window");
        boolean counter = tipWindow > 0;
        var mc = Minecraft.getInstance();
        long tick = mc.level != null ? mc.level.getGameTime() : (mc.player != null ? mc.player.tickCount : 0L);

        switch (id) {
            case "cendu_keep_distance" -> {
                int foot = ClientDataHolder.buffTicks("g1_cendu_foot");
                if (foot > 0) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFF70F4EC);
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(foot / 20f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFF70F4EC);
                }
            }
            case "cendu_brace_shore" -> {
                int shield = ClientDataHolder.buffTicks("g1_cendu_shield");
                int pbCd = ClientDataHolder.buffTicks("g1_cendu_pb_cd");
                int shockCd = ClientDataHolder.buffTicks("g1_cendu_shock");
                if (shield > 0) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFF70F4EC);
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(shield / 30f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFF81F0E8);
                    gui.fill(x + 2, y + 2, x + 6, y + 6, shockCd <= 0 ? 0xFFFFB66E : 0xFF7A5A46);
                } else if (shockCd > 0) {
                    gui.fill(x + 2, y + 2, x + 6, y + 6, 0xFF7A5A46);
                }
                if (pbCd > 0) {
                    gui.fill(x + size - 6, y + 2, x + size - 2, y + 6, 0xFF5A6D75);
                    int cdFill = Math.max(2, Math.round((size - 4) * Math.clamp(pbCd / 40f, 0f, 1f)));
                    gui.fill(x + 2, y + 2, x + 2 + cdFill, y + 3, 0xFF7D939B);
                } else {
                    gui.fill(x + size - 6, y + 2, x + size - 2, y + 6, 0xFF70F4EC);
                }
            }
            case "cendu_measure_tide" -> {
                int pursuit = ClientDataHolder.buffTicks("g1_cendu_pursuit");
                if (full && counter) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFFFBF61);
                    border(gui, x + 3, y + 3, size - 6, size - 6, 0xFF6CF3EA);
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(tipWindow / 60f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFFFFD78C);
                } else if (full) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFFFBF61);
                    gui.fill(x + size - 6, y + 2, x + size - 2, y + 6, 0xFFFFBF61);
                } else if (counter) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFF6CF3EA);
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(tipWindow / 60f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFFFFB66E);
                } else if (pursuit > 0) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFF81F0E8);
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(pursuit / 40f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFF81F0E8);
                }
            }
            case "cendu_yield_shore" -> {
                int queue = ClientDataHolder.buffTicks("g1_cendu_queue");
                if (queue > 0) {
                    int tint = (tick % 4) < 2 ? 0xFFFFFFFF : 0xFF70F4EC;
                    border(gui, x + 1, y + 1, size - 2, size - 2, tint);
                    gui.fill(x + 2, y + size - 4, x + size - 2, y + size - 2, tint);
                }
            }
            case "cendu_bridge_guard" -> {
                int guard = ClientDataHolder.buffTicks("g1_cendu_guard");
                if (counter) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFFFBF61);
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(tipWindow / 60f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFFFFBF61);
                } else if (guard > 15) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFF70F4EC);
                    border(gui, x + 3, y + 3, size - 6, size - 6, 0xCCFFF8DF);
                } else if (guard > 0) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFE2A27D);
                    gui.fill(x + 2, y + 2, x + 6, y + 6, 0xFFFFD78C);
                }
            }
            case "cendu_sidestep_thrust" -> {
                if (counter) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFF6CF3EA);
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(tipWindow / 60f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFFFFB66E);
                }
            }
            case "cendu_close_crossing" -> {
                if (full) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFFFBF61);
                    gui.fill(x + size - 6, y + 2, x + size - 2, y + 6, 0xFF6CF3EA);
                }
                int pursuit = ClientDataHolder.buffTicks("g1_cendu_pursuit");
                if (pursuit > 0) {
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(pursuit / 40f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFF81F0E8);
                }
            }
            case "cendu_break_tide" -> {
                if (full) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFFFBF61);
                    gui.fill(x + size - 6, y + 2, x + size - 2, y + 6, 0xFF6CF3EA);
                }
                int flurry = ClientDataHolder.buffTicks("g1_cendu_flurry");
                if (flurry > 0) {
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(flurry / 50f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFFFFB66E);
                }
            }
            default -> {}
        }
    }

    private static void rivetSlot(GuiGraphicsExtractor gui, CombatHudState.Slot slot, int x, int y, int size) {
        String id = slot.skill().getId();
        var buffs = ClientDataHolder.buffs();
        int tier = ClientDataHolder.syncedCounter("g1_rivet_tier");
        boolean crush = buffs.getOrDefault("g1_rivet_shield_crush", 0) > 0;
        boolean anchorActive = ClientDataHolder.syncedCounter("g1_rivet_anchor_active") > 0;
        int anchorDist = ClientDataHolder.syncedCounter("g1_rivet_anchor_dist");
        boolean holdInZone = ClientDataHolder.syncedCounter("g1_rivet_hold_in_zone") > 0;
        int holdTicks = buffs.getOrDefault("g1_rivet_hold_ticks", 0);

        switch (id) {
            case "rivet_impact_hammer" -> {
                int qCharge = buffs.getOrDefault("g1_rivet_q_charge", 0);
                if (qCharge > 0) {
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(qCharge / 100f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFFFFB24A);
                } else if (tier > 0) {
                    for (int i = 0; i < 3; i++) {
                        int left = x + 4 + i * 7;
                        gui.fill(left, y + size - 5, left + 5, y + size - 2, i < tier ? 0xFFFFC862 : 0xFF43535A);
                    }
                }
                if (crush) {
                    gui.fill(x + size - 6, y + 2, x + size - 2, y + 6, 0xFFFF8833);
                }
            }
            case "rivet_tactical_anchor" -> {
                int reclaim = buffs.getOrDefault("g1_rivet_reclaim", 0);
                boolean barricade = ClientDataHolder.syncedCounter("g1_rivet_barricade") > 0;
                if (reclaim > 0) {
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(1f - reclaim / 7f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFF70D8E0);
                } else if (anchorActive && barricade) {
                    int hp = Math.clamp(3 - ClientDataHolder.syncedCounter("g1_rivet_barricade_hits"), 0, 3);
                    for (int i = 0; i < 3; i++) {
                        int left = x + 4 + i * 7;
                        int c = i < hp ? (hp == 1 ? 0xFFE74732 : 0xFFEBAF4C) : 0xFF3E4A50;
                        gui.fill(left, y + size - 5, left + 5, y + size - 2, c);
                    }
                } else if (anchorActive) {
                    int recovery = buffs.getOrDefault("g1_rivet_anchor_recovery", 0);
                    gui.fill(x + 2, y + 2, x + 6, y + 6, recovery > 0 ? 0xFFEBAF4C : 0xFF70D8E0);
                }
            }
            case "rivet_emergency_strut" -> {
                boolean near = holdInZone || (anchorActive && anchorDist > 0 && anchorDist <= 40);
                if (near) {
                    gui.fill(x + size - 6, y + 2, x + size - 2, y + 6, 0xFF70D8E0);
                }
                if (crush) {
                    gui.fill(x + 2, y + size - 4, x + size - 2, y + size - 2, 0xFFFF9A3C);
                }
            }
            case "rivet_tow_cable" -> {
                boolean towing = ClientDataHolder.syncedCounter("g1_rivet_towing") > 0 || slot.recastTicks() > 0;
                if (towing) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFEBAF4C);
                    gui.fill(x + 2, y + size - 4, x + size - 2, y + size - 2, 0xFFEBAF4C);
                } else {
                    boolean inRange = anchorActive && anchorDist > 0 && anchorDist <= 150;
                    boolean blocked = inRange && ClientDataHolder.syncedCounter("g1_rivet_tow_reachable") <= 0;
                    if (blocked) {
                        gui.fill(x + size - 6, y + 2, x + size - 2, y + 6, 0xFFE74732);
                        gui.fill(x + 2, y + 2, x + size - 2, y + 4, 0xFFE74732);
                        gui.fill(x + 2, y + size - 4, x + size - 2, y + size - 2, 0xFFE74732);
                    } else {
                        gui.fill(x + size - 6, y + 2, x + size - 2, y + 6, inRange ? 0xFF70D8E0 : 0xFF8C4C4C);
                    }
                }
            }
            case "rivet_hold_protocol" -> {
                if (holdTicks > 0) {
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(holdTicks / 120f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, holdTicks <= 40 ? 0xFFE74732 : 0xFF70D8E0);
                } else {
                    boolean ready = anchorActive && anchorDist > 0 && anchorDist <= 100;
                    gui.fill(x + size - 6, y + 2, x + size - 2, y + 6, ready ? 0xFF70D8E0 : 0xFF6B777D);
                }
            }
            case "rivet_breach_charge" -> {
                if (tier > 0) {
                    for (int i = 0; i < 3; i++) {
                        int left = x + 4 + i * 7;
                        gui.fill(left, y + size - 5, left + 5, y + size - 2, i < tier ? 0xFFFFC862 : 0xFF43535A);
                    }
                }
                if (crush) {
                    gui.fill(x + size - 6, y + 2, x + size - 2, y + 6, 0xFFFF8833);
                }
            }
            default -> {}
        }
    }

    static List<Row> rows(CombatHudState.Snapshot state) {
        String id = state.character().getId();
        var provider = PROVIDERS.get(id);
        List<Row> base;
        if (provider != null) {
            base = provider.apply(state);
        } else {
            var passive = state.passive();
            base = passive != null && FirstGroupSkills.SECOND_GROUP.contains(id)
                    && ClientDataHolder.buffTicks(passive.skill().getId() + "_ready") > 0
                    ? List.of(new Row(Component.translatable("skill.myriad." + passive.skill().getId())
                              .append(" · ").append(label("ready")), AMBER)) : List.of();
        }
        var actor=CombatHudState.subject();
        if (actor!=null) {
            int venom=com.myriad.client.firstperson.QianyaView.stage(actor,true);
            if (venom>0) {
                base=new java.util.ArrayList<>(base);
                base.add(new Row(Component.translatable("hud.myriad.yinzhe.host",venom),
                        venom>=10?0xFFFF86CB:0xFF86EB99,venom/15f));
            }
        }
        return appendBorrowedLifeRows(base);
    }

    private static List<Row> appendBorrowedLifeRows(List<Row> base) {
        int ubOverdraft = ClientDataHolder.buffTicks("g2_qingluo_ub_overdraft");
        int ubWard = ClientDataHolder.buffTicks("g2_qingluo_ub_ward");
        if (ubOverdraft <= 0 && ubWard <= 0) return base;
        var rows = new ArrayList<Row>(base.size() + 1);
        rows.addAll(base);
        if (ubOverdraft > 0) {
            int pct = Math.clamp(ClientDataHolder.syncedCounter("g2_qingluo_ub_progress"), 0, 100);
            int color = ubOverdraft <= 20 ? 0xFFFF6B57 : AMBER;
            rows.add(new Row(label("qingluo_ub_overdraft_progress", secondsWithUnit(ubOverdraft), pct),
                    color, pct / 100F, label("qingluo_ub_overdraft_short", secondsWithUnit(ubOverdraft), pct)));
        } else {
            rows.add(new Row(label("qingluo_ub_ward", secondsWithUnit(ubWard)),
                    0xFF7FE8C1, Math.clamp(ubWard / 80F, 0F, 1F), label("qingluo_ub_ward_short", secondsWithUnit(ubWard))));
        }
        return rows;
    }

    private static List<Row> cendu(CombatHudState.Snapshot state) {
        int crest = Math.clamp(ClientDataHolder.syncedCounter("g1_cendu_crest"), 0, 3);
        var buffs = ClientDataHolder.buffs();
        int crestTime = buffs.getOrDefault("g1_cendu_crest_time", 0);
        int tipWindow = buffs.getOrDefault("g1_cendu_tip_window", 0);
        int pbCd = buffs.getOrDefault("g1_cendu_pb_cd", 0);

        var rows = new ArrayList<Row>(3);
        if (buffs.getOrDefault("g1_cendu_queue", 0) > 0) rows.add(new Row(label("cendu_queue"), CYAN));
        if (buffs.getOrDefault("g1_cendu_evade", 0) > 0) rows.add(new Row(label("cendu_evade"), AMBER));
        for (String key : new String[]{"foot","shield","shock"}) {
            int ticks=buffs.getOrDefault("g1_cendu_"+key,0);
            if (ticks>0) rows.add(new Row(label("cendu_"+key,secondsWithUnit(ticks)),CYAN));
        }
        int pursuit = buffs.getOrDefault("g1_cendu_pursuit",0);
        int flurry = buffs.getOrDefault("g1_cendu_flurry",0);
        if (pursuit>0) rows.add(new Row(label("cendu_pursuit",secondsWithUnit(pursuit)),CYAN,pursuit/40F));
        if (flurry>0) rows.add(new Row(label("cendu_flurry",secondsWithUnit(flurry)),AMBER,flurry/50F));
        int guard = buffs.getOrDefault("g1_cendu_guard", 0);
        if (guard > 0) rows.add(new Row(label(guard > 15 ? "cendu_braced" : "cendu_bracing"), CYAN));
        int tint=crestTime<=20 && crestTime>0 ? 0xFFFF8257 : crest>=3 ? AMBER : CYAN;
        if (crest >= 3) {
            rows.add(new Row(label("cendu_crest_full", secondsWithUnit(crestTime)), tint, 1.0F));
        } else if (crest > 0) {
            rows.add(new Row(label("cendu_crest", crest, secondsWithUnit(crestTime)), tint, crest / 3F));
        } else {
            rows.add(new Row(label("cendu_crest_empty"), 0xFFC0C9CD, 0F));
        }
        if (tipWindow > 0) {
            rows.add(new Row(label("cendu_tip_window", secondsWithUnit(tipWindow)), AMBER,
                    Math.clamp(tipWindow / 50F, 0F, 1F)));
        }
        var passive = state.passive();
        if (passive != null && passive.rank() > 0 && "cendu_brace_shore".equals(passive.skill().getId()) && pbCd > 0) {
            rows.add(new Row(label("cendu_pb_cd", secondsWithUnit(pbCd)), 0xFFC0C9CD));
        }
        return rows;
    }

    private static void fenjueSlot(GuiGraphicsExtractor gui, CombatHudState.Slot slot, int x, int y, int size) {
        if (slot.rank() <= 0 || slot.skill() == null) return;
        String id = slot.skill().getId();
        if (slot.status() == CombatHudState.SkillStatus.READY && risksOverheat(slot)) {
            // A split red cap and a bright notch distinguish the warning from a cooldown mask.
            int mid = x + size / 2;
            gui.fill(x + 2, y + 1, x + size - 2, y + 5, 0xff681c0c);
            gui.fill(x + 3, y + 2, x + size - 3, y + 4, 0xffff5822);
            gui.fill(mid - 2, y + 1, mid + 2, y + 5, 0xffffea9e);
            gui.fill(mid - 1, y + 5, mid + 1, y + 7, 0xffffea9e);
        } else if ("g1_fenjue_pb".equals(id)) {
            int tiers = BurningLastStandSkill.tiers(ClientDataHolder.syncedCounter(FurnaceHeat.HEAT_KEY));
            int width = size - 4;
            gui.fill(x + 1, y + size - 6, x + size - 1, y + size - 1, 0xe4191010);
            for (int i = 0; i < BurningLastStandSkill.MAX_TIERS; i++) {
                int start = x + 2 + i * width / BurningLastStandSkill.MAX_TIERS;
                int end = x + 1 + (i + 1) * width / BurningLastStandSkill.MAX_TIERS;
                gui.fill(start, y + size - 5, end, y + size - 2, i < tiers ? 0xffffbb52 : 0xff59453a);
            }
        } else if ("g1_fenjue_pa".equals(id)) {
            int remaining = ClientDataHolder.buffTicks(EmberBurnSkill.HEAL_TIMER);
            if (remaining > 0) {
                int end = Math.round((size - 4) * (1f - remaining / (float)EmberBurnSkill.HEAL_COOLDOWN_TICKS));
                gui.fill(x + 1, y + size - 6, x + size - 1, y + size - 1, 0xe414241e);
                gui.fill(x + 2, y + size - 5, x + 2 + end, y + size - 2, 0xff95edb4);
            } else {
                gui.fill(x + 3, y + 2, x + 5, y + 8, 0xff95edb4);
                gui.fill(x + 1, y + 4, x + 7, y + 6, 0xff95edb4);
            }
        }
    }

    private static boolean risksOverheat(CombatHudState.Slot slot) {
        if (ClientDataHolder.syncedCounter(FurnaceHeat.STATE_KEY) != FurnaceHeat.STATE_RED_BLADE) return false;
        int gain = switch (slot.skill().getId()) {
            case "g1_fenjue_n1" -> FlameSlashSkill.HEAT_GAIN;
            case "g1_fenjue_n2" -> FlameStepSkill.HEAT_GAIN;
            case "g1_fenjue_ma" -> LavaCageSkill.HEAT_GAIN;
            default -> 0;
        };
        return gain > 0 && ClientDataHolder.syncedCounter(FurnaceHeat.HEAT_KEY) + gain >= FurnaceHeat.MAX_HEAT;
    }

    private static List<Row> fenjue(CombatHudState.Snapshot hud) {
        int state = ClientDataHolder.syncedCounter(FurnaceHeat.STATE_KEY);
        int remaining = ClientDataHolder.buffTicks(FurnaceHeat.WINDOW_TIMER);
        int duration = switch (state) {
            case FurnaceHeat.STATE_OVERHEAT -> FurnaceHeat.OVERHEAT_TICKS;
            case FurnaceHeat.STATE_LOCKED_RED -> FurnaceHeat.LOCKED_RED_TICKS;
            default -> 0;
        };
        String hint = switch (state) {
            case FurnaceHeat.STATE_OVERHEAT -> "fenjue_cleave_hint";
            case FurnaceHeat.STATE_LOCKED_RED -> "fenjue_lock_hint";
            case FurnaceHeat.STATE_RED_BLADE -> hud.activeSlots().stream().anyMatch(slot ->
                    slot.status() == CombatHudState.SkillStatus.READY && risksOverheat(slot))
                    ? "fenjue_risk_hint" : "fenjue_vent_hint";
            default -> "fenjue_gain_hint";
        };
        var text = remaining > 0 && duration > 0
                ? secondsWithUnit(remaining).copy().append(" · ").append(label(hint)) : label(hint);
        return List.of(new Row(text, furnace().color(), duration > 0 ? remaining / (float)duration : -1f));
    }

    static Row furnace() {
        int heat = Math.clamp(ClientDataHolder.syncedCounter(FurnaceHeat.HEAT_KEY), 0, 100);
        int heatState = ClientDataHolder.syncedCounter(FurnaceHeat.STATE_KEY);
        String stateKey = switch (heatState) {
            case 1 -> "fenjue_red_blade";
            case 2 -> "fenjue_overheat";
            case 3 -> "fenjue_locked_red";
            default -> "fenjue_normal";
        };
        int color = switch (heatState) {
            case 1 -> 0xFFFF9B54;
            case 2 -> 0xFFFF5544;
            case 3 -> 0xFFFFD866;
            default -> 0xFFC0C9CD;
        };
        return new Row(label("fenjue_heat", heat, label(stateKey)), color, heat / 100F);
    }

    private static void sulanSlot(GuiGraphicsExtractor gui, CombatHudState.Slot slot, int x, int y, int size) {
        if (slot.rank() <= 0) return;
        String id = slot.skill().getId();
        if (!id.startsWith("g1_sulan_")) return;
        var mc = Minecraft.getInstance();
        long tick = mc.level != null ? mc.level.getGameTime() : (mc.player != null ? mc.player.tickCount : 0L);
        int localId = CombatHudState.subject() == null ? -1 : CombatHudState.subject().getId();
        var eyes = localId >= 0 ? SulanClientState.previewEyes(localId, tick) : List.<com.myriad.character.skills.sulan.WindEyes.EyeRef>of();
        var latest = localId >= 0 ? SulanClientState.latest(localId) : null;

        switch (id) {
            case "g1_sulan_pa" -> {
                boolean ready = ClientDataHolder.syncedCounter("sulan_passive_ready") > 0;
                int progress = Math.clamp(ClientDataHolder.syncedCounter("g1_sulan_pa_progress"), 0, 240);
                int icd = ClientDataHolder.buffTicks("g1_sulan_pa_icd");
                if (ready) {
                    border(gui, x, y, size, size, 0xFF8BDAC5);
                } else if (progress > 0) {
                    int fill = Math.max(1, (int) Math.round((size - 2) * (progress / 240.0)));
                    gui.fill(x + 1, y + size - 3, x + 1 + fill, y + size - 1, 0xCC8BDAC5);
                }
                // Pale-gold feather clasp pip at top-right when 8s eye-spawn ICD is ready
                if (icd <= 0) {
                    gui.fill(x + size - 5, y + 1, x + size - 1, y + 5, 0xFFE5CB8A);
                } else {
                    gui.fill(x + size - 5, y + 1, x + size - 1, y + 5, 0x883A5255);
                }
            }
            case "g1_sulan_pb" -> {
                int pbTicks = Math.max(ClientDataHolder.buffTicks("g1_sulan_pb_ready"), ClientDataHolder.buffTicks("g1_sulan_pb"));
                if (pbTicks > 0) {
                    border(gui, x, y, size, size, 0xFFB9EFE0);
                    int fill = Math.max(1, (int) Math.round((size - 2) * Math.min(1.0, pbTicks / 60.0)));
                    gui.fill(x + 1, y + size - 3, x + 1 + fill, y + size - 1, 0xFFE5CB8A);
                }
            }
            case "g1_sulan_n1" -> {
                int recast = Math.max(ClientDataHolder.buffTicks("g1_sulan_n1_recast"),
                        latest != null && latest.ownerView() ? latest.qWindowTicks() : 0);
                if (recast > 0) {
                    boolean pulse = ((tick / 2) & 1) == 0;
                    border(gui, x, y, size, size, pulse ? 0xFFE5CB8A : 0xFF8BDAC5);
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFF8BDAC5);
                    int fill = Math.max(1, (int) Math.round((size - 2) * Math.min(1.0,
                            recast / (double) com.myriad.character.skills.sulan.GaleThrustSkill.RECAST_WINDOW_TICKS)));
                    gui.fill(x + 1, y + size - 3, x + 1 + fill, y + size - 1, 0xFFE5CB8A);
                    int underlyingCd = ClientDataHolder.cooldownTicks(slot.index());
                    if (underlyingCd > 0 && mc.font != null) {
                        String cd = underlyingCd >= 200
                                ? Integer.toString((int) Math.ceil(underlyingCd / 20.0))
                                : String.format(java.util.Locale.ROOT, "%.1f", underlyingCd / 20.0);
                        int w = mc.font.width(cd);
                        int tx = x + Math.max(1, (size - w) / 2);
                        gui.fill(tx - 1, y + 1, tx + w + 1, y + 10, 0xB80A141C);
                        gui.text(mc.font, cd, tx, y + 2, 0xFFFFD866);
                    }
                }
            }
            case "g1_sulan_mb" -> {
                int boost = ClientDataHolder.buffTicks("g1_sulan_mb_boost");
                if (boost > 0) {
                    border(gui, x, y, size, size, 0xFFF1F5EA);
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFF8BDAC5);
                }
            }
            case "g1_sulan_ua" -> {
                int locked = latest != null && latest.ownerView() ? latest.lockedFirstEyeId() : 0;
                int count = eyes.isEmpty() ? Math.clamp(ClientDataHolder.syncedCounter("g1_sulan_wind_eyes"), 0, 3) : eyes.size();
                if (locked > 0) {
                    border(gui, x, y, size, size, 0xFFE5CB8A);
                } else if (count > 0 && slot.status() == CombatHudState.SkillStatus.READY) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xAA8BDAC5);
                }
                for (int i = 0; i < 3; i++) {
                    int px = x + 3 + i * 7;
                    int col = i < count ? (locked > 0 && i == 0 ? 0xFFE5CB8A : 0xFF8BDAC5) : 0x6634494D;
                    gui.fill(px, y + size - 4, px + 5, y + size - 2, col);
                }
            }
            case "g1_sulan_ub" -> {
                int active = ClientDataHolder.buffTicks("g1_sulan_ub");
                int recast = ClientDataHolder.buffTicks("g1_sulan_ub_recast");
                if (active > 0 || recast > 0) {
                    if (recast <= 0) {
                        // First 10 ticks: uncollapsible cool celadon frame
                        border(gui, x, y, size, size, 0xFF4BA09A);
                    } else if (recast <= 20) {
                        // Last 1s: auto-collapse imminent amber flash
                        border(gui, x, y, size, size, ((tick / 2) & 1) == 0 ? 0xFFFFC978 : 0xFFF1F5EA);
                    } else {
                        // Collapsible window: bright jade + pale gold inner frame
                        border(gui, x, y, size, size, 0xFF8BDAC5);
                        border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFE5CB8A);
                    }
                    int rem = Math.max(active, recast);
                    int fill = Math.max(1, (int) Math.round((size - 2) * Math.min(1.0, rem / 100.0)));
                    gui.fill(x + 1, y + size - 3, x + 1 + fill, y + size - 1, recast <= 20 ? AMBER : 0xFF8BDAC5);
                }
            }
            default -> {}
        }
    }

    private static List<Row> sulan(CombatHudState.Slot passive) {
        var rows = new ArrayList<Row>(5);
        var mc = Minecraft.getInstance();
        long tick = mc.level != null ? mc.level.getGameTime() : (mc.player != null ? mc.player.tickCount : 0L);
        int localId = CombatHudState.subject() == null ? -1 : CombatHudState.subject().getId();
        var eyes = localId >= 0 ? SulanClientState.previewEyes(localId, tick) : List.<com.myriad.character.skills.sulan.WindEyes.EyeRef>of();
        int fallbackCount = Math.clamp(ClientDataHolder.syncedCounter("g1_sulan_wind_eyes"), 0, 3);

        // 3 independent Wind Eye indicators in creation order; oldest-to-evict gets notch marker when 3/3 active.
        if (eyes.isEmpty() && fallbackCount == 0) {
            rows.add(new Row(label("sulan_wind_eyes", 0), 0xFFC0C9CD, 0F));
        } else if (eyes.isEmpty()) {
            rows.add(new Row(label("sulan_wind_eyes", fallbackCount), CYAN, fallbackCount / 3F));
        } else {
            boolean full = eyes.size() >= 3;
            for (int i = 0; i < eyes.size(); i++) {
                var eye = eyes.get(i);
                int rem = (int) Math.max(0, eye.expiresAt() - tick);
                boolean expiring = rem <= 40;
                boolean oldestEvict = full && i == 0;
                var text = oldestEvict
                        ? label("sulan_eye_evict", i + 1, secondsWithUnit(rem))
                        : label("sulan_eye_slot", i + 1, secondsWithUnit(rem));
                int color = expiring ? AMBER : (oldestEvict ? 0xFFE5CB8A : CYAN);
                rows.add(new Row(text, color, Math.clamp(rem / 160F, 0F, 1F)));
            }
        }

        // Split passive rows: PA charge progress vs 8s eye-spawn ICD; PB 3s empowered window.
        boolean ready = ClientDataHolder.syncedCounter("sulan_passive_ready") > 0;
        boolean combo = passive != null && passive.rank() > 0
                && "g1_sulan_pb".equals(passive.skill().getId());
        if (combo) {
            int pbTicks = Math.max(ClientDataHolder.buffTicks("g1_sulan_pb_ready"), ClientDataHolder.buffTicks("g1_sulan_pb"));
            if (ready || pbTicks > 0) {
                rows.add(new Row(label("sulan_pb_active", secondsWithUnit(Math.max(1, pbTicks))),
                        CYAN, Math.clamp(pbTicks / 60F, 0F, 1F)));
            } else {
                rows.add(new Row(Component.translatable("hud.myriad.wind_combo_waiting"), 0xFFC0C9CD));
            }
        } else {
            int progress = Math.clamp(ClientDataHolder.syncedCounter("g1_sulan_pa_progress"), 0, 240);
            int icd = ClientDataHolder.buffTicks("g1_sulan_pa_icd");
            if (ready) {
                rows.add(new Row(Component.translatable("hud.myriad.wind_ready"), 0xFF8BDAC5, 1.0F));
            } else {
                String meters = String.format(java.util.Locale.ROOT, "%.1f", progress / 10.0);
                rows.add(new Row(label("sulan_pa_charge", meters), 0xFFC0C9CD, progress / 240F));
            }
            if (icd > 0) {
                rows.add(new Row(label("sulan_pa_icd", secondsWithUnit(icd)), 0xFF9EB4B8, 1.0F - Math.clamp(icd / 160F, 0F, 1F)));
            } else {
                rows.add(new Row(label("sulan_pa_eye_ready"), 0xFFE5CB8A));
            }
        }

        // R-B Wind Domain collapse phase clarity (uncollapsible / collapsible / auto-collapse imminent)
        int ubActive = ClientDataHolder.buffTicks("g1_sulan_ub");
        int ubRecast = ClientDataHolder.buffTicks("g1_sulan_ub_recast");
        if (ubActive > 0 || ubRecast > 0) {
            if (ubRecast <= 0) {
                rows.add(new Row(label("sulan_domain_lock"), 0xFF7EC5BE));
            } else if (ubRecast <= 20) {
                rows.add(new Row(label("sulan_domain_auto", secondsWithUnit(ubRecast)), AMBER, ubRecast / 20F));
            } else {
                rows.add(new Row(label("sulan_domain_ready", secondsWithUnit(ubRecast)), 0xFF8BDAC5, ubRecast / 90F));
            }
        }
        return rows;
    }

    private static List<Row> keheng(CombatHudState.Snapshot state) {
        var data = ClientDataHolder.get();
        var rows = new ArrayList<Row>();
        int charges = ClientDataHolder.syncedCounter("g1_keheng_charges");
        int heal = ClientDataHolder.syncedCounter("g1_keheng_heal");
        if (data.skillLevels().getOrDefault("keheng_cuopaibu", 0) > 0)
            rows.add(new Row(label("keheng_charges", charges), CYAN, charges / 2F));
        if (heal > 0) rows.add(new Row(label("keheng_heal", heal), AMBER));
        int echo = ClientDataHolder.buffTicks("g1_keheng_echo");
        int preview = ClientDataHolder.buffTicks("g1_keheng_foresight_cd");
        if (echo > 0) rows.add(new Row(label("keheng_echo", secondsWithUnit(echo)), CYAN, echo / 12F));
        if (preview > 0) rows.add(new Row(label("keheng_preview", secondsWithUnit(preview)), AMBER));
        int field = ClientDataHolder.buffTicks("g1_keheng_field");
        if (field > 0) rows.add(new Row(label("keheng_field", secondsWithUnit(field)), AMBER, field / 40F));
        return rows;
    }

    private static List<Row> lingyuan(CombatHudState.Snapshot state) {
        var data = ClientDataHolder.get();
        int cap = ClientDataHolder.syncedCounter("g2_lingyuan_ua_cap") == 8 ? 8 : 6;
        int swords = Math.clamp(data.flyingSwords(), 0, cap);
        var text = label("lingyuan_swords", swords, cap).append(" ")
                .append(com.myriad.character.skills.lingyuan.SwordVisuals.ticks(swords, cap));
        int recast = ClientDataHolder.buffTicks("g2_lingyuan_ua_recast");
        if (recast > 0) {
            text.append(" · ").append(label("lingyuan_converge"));
        }
        var rows = new ArrayList<Row>(2);
        rows.add(new Row(text, recast > 0 ? AMBER : swords > 0 ? CYAN : 0xFFC0C9CD, swords / (float) cap));
        var passive = state.passive();
        if (passive != null && passive.rank() > 0) {
            String pid = passive.skill().getId();
            if ("g2_lingyuan_pa".equals(pid)) {
                int stacks = Math.clamp(data.swordQi(), 0, 2);
                rows.add(new Row(label("lingyuan_heart", stacks), stacks >= 2 ? AMBER : CYAN, stacks / 3F));
            } else if ("g2_lingyuan_pb".equals(pid)) {
                int ready = ClientDataHolder.buffTicks("g2_lingyuan_pb_ready");
                if (ready > 0) {
                    rows.add(new Row(label("lingyuan_edge_ready", secondsWithUnit(ready)), AMBER));
                }
            }
        }
        return rows;
    }

    private static List<Row> tianxing(CombatHudState.Snapshot state) {
        int wedges = Math.clamp(ClientDataHolder.syncedCounter("g1_tianxing_wedges"), 0, 2);
        var rows = new ArrayList<Row>(2);
        rows.add(new Row(label("tianxing_wedges", wedges), wedges > 0 ? CYAN : 0xFFC0C9CD, wedges / 2F));
        var passive = state.passive();
        if (passive != null && passive.rank() > 0) {
            String pid = passive.skill().getId();
            if ("g1_tianxing_pa".equals(pid)) {
                int stacks = Math.clamp(ClientDataHolder.syncedCounter("g1_tianxing_pa_stacks"), 0, 2);
                rows.add(new Row(label("tianxing_pa", stacks), stacks >= 2 ? AMBER : CYAN, stacks / 3F));
            } else if ("g1_tianxing_pb".equals(pid)) {
                int ready = ClientDataHolder.buffTicks("g1_tianxing_pb");
                if (ready > 0) {
                    rows.add(new Row(label("tianxing_pb_ready", secondsWithUnit(ready)), AMBER));
                }
            }
        }
        return rows;
    }

    private static List<Row> chixiao(CombatHudState.Snapshot state) {
        int valor = Math.clamp(ClientDataHolder.syncedCounter("g2_chixiao_valor"), 0, 100);
        int valorState = ClientDataHolder.syncedCounter("g2_chixiao_valor_state");
        String stateKey = switch (valorState) {
            case 1 -> "chixiao_empowered";
            case 2 -> "chixiao_full";
            default -> "chixiao_normal";
        };
        int color = switch (valorState) {
            case 1 -> 0xFFFF9B54;
            case 2 -> 0xFFFF5544;
            default -> 0xFFC0C9CD;
        };
        var rows = new ArrayList<Row>(4);
        rows.add(new Row(label("chixiao_valor", valor, label(stateKey)), color, valor / 100F));
        int uaRecast = ClientDataHolder.buffTicks("g2_chixiao_ua_recast");
        int ubForm = ClientDataHolder.buffTicks("g2_chixiao_ub_form");
        int cleaves = Math.clamp(ClientDataHolder.syncedCounter("g2_chixiao_ub_cleaves"), 0, 4);
        int lastVent = Math.clamp(ClientDataHolder.syncedCounter("g2_chixiao_last_vent"), 0, 100);
        int lastRetained = Math.clamp(ClientDataHolder.syncedCounter("g2_chixiao_last_retained"), 0, 100);
        int paBurst = ClientDataHolder.buffTicks("g2_chixiao_pa_burst");
        int pbCd = ClientDataHolder.buffTicks("g2_chixiao_pb_cd");
        int pbShield = Math.max(0, ClientDataHolder.syncedCounter("g2_chixiao_pb_shield"));
        int maShield = Math.max(0, ClientDataHolder.syncedCounter("g2_chixiao_ma_shield"));
        int ubShield = Math.max(0, ClientDataHolder.syncedCounter("g2_chixiao_ub_shield"));
        var passive = state.passive();
        if (uaRecast > 0) {
            rows.add(new Row(label("chixiao_ua_recast", secondsWithUnit(uaRecast)), AMBER));
        } else if (ubForm > 0 || cleaves > 0) {
            var text = label("chixiao_ub_cleaves", cleaves);
            if (ubForm > 0) text.append(" · ").append(secondsWithUnit(ubForm));
            rows.add(new Row(text, AMBER, cleaves / 4F));
        }
        if (paBurst > 0) {
            rows.add(new Row(label("chixiao_pa_burst", lastVent, lastRetained, secondsWithUnit(paBurst)),
                    0xFFFFC168, Math.clamp(paBurst / 60F, 0F, 1F)));
        } else if (lastVent > 0) {
            rows.add(new Row(label("chixiao_last_vent", lastVent, lastRetained), 0xFFC0C9CD));
        }
        if (passive != null && passive.rank() > 0 && "g2_chixiao_pb".equals(passive.skill().getId()) && pbCd > 0) {
            rows.add(new Row(label("chixiao_pb_cd", secondsWithUnit(pbCd)), 0xFFC0C9CD));
        }
        if (pbShield > 0 && maShield > 0) {
            rows.add(new Row(label("chixiao_shields_both", pbShield, maShield), CYAN));
        } else if (pbShield > 0) {
            rows.add(new Row(label("chixiao_pb_shield", pbShield), CYAN));
        } else if (maShield > 0) {
            rows.add(new Row(label("chixiao_ma_shield", maShield), AMBER));
        }
        if (ubShield > 0) {
            rows.add(new Row(label("chixiao_ub_shield", ubShield), AMBER));
        }
        return rows;
    }

    private static List<Row> hanze(CombatHudState.Snapshot state) {
        int wall = ClientDataHolder.buffTicks("g2_hanze_wall");
        int bastion = ClientDataHolder.buffTicks("g2_hanze_bastion");
        int uaRecast = ClientDataHolder.buffTicks("g2_hanze_ua_recast");
        int pbCd = ClientDataHolder.buffTicks("g2_hanze_pb_cd");

        var rows = new ArrayList<Row>(2);
        if (bastion > 0) {
            rows.add(new Row(label("hanze_bastion", secondsWithUnit(bastion)), CYAN, Math.clamp(bastion / 100F, 0F, 1F)));
        } else if (wall > 0) {
            rows.add(new Row(label("hanze_wall", secondsWithUnit(wall)), CYAN, Math.clamp(wall / 90F, 0F, 1F)));
        } else {
            rows.add(new Row(label("hanze_no_barrier"), 0xFFC0C9CD));
        }
        if (uaRecast > 0) {
            rows.add(new Row(label("hanze_shatter_recast", secondsWithUnit(uaRecast)), AMBER));
        } else {
            var passive = state.passive();
            if (passive != null && passive.rank() > 0 && "g2_hanze_pb".equals(passive.skill().getId())) {
                rows.add(pbCd > 0
                        ? new Row(label("hanze_pb_cd", secondsWithUnit(pbCd)), 0xFFC0C9CD)
                        : new Row(label("hanze_pb_ready"), CYAN));
            }
        }
        return rows;
    }

    private static List<Row> qingluo(CombatHudState.Snapshot state) {
        int cap = ClientDataHolder.syncedCounter("g2_qingluo_buds_cap") == 5 ? 5 : 3;
        int buds = Math.clamp(ClientDataHolder.syncedCounter("g2_qingluo_buds"), 0, cap);
        int ripe = Math.clamp(ClientDataHolder.syncedCounter("g2_qingluo_buds_ripe"), 0, buds);
        int uaRecast = ClientDataHolder.buffTicks("g2_qingluo_ua_recast");

        var rows = new ArrayList<Row>(2);
        var text = ripe > 0 ? label("qingluo_buds_ripe", buds, cap, ripe) : label("qingluo_buds", buds, cap);
        if (uaRecast > 0) {
            text.append(" · ").append(label("qingluo_grove_recast"));
        }
        rows.add(new Row(text, ripe > 0 || uaRecast > 0 ? AMBER : buds > 0 ? CYAN : 0xFFC0C9CD, buds / (float) cap));

        var passive = state.passive();
        if (passive != null && passive.rank() > 0 && "g2_qingluo_pb".equals(passive.skill().getId())) {
            int stacks = Math.clamp(ClientDataHolder.syncedCounter("g2_qingluo_pb_stacks"), 0, 3);
            rows.add(new Row(label("qingluo_pb_dew", stacks), stacks >= 3 ? AMBER : stacks > 0 ? CYAN : 0xFFC0C9CD, stacks / 3F));
        }
        return rows;
    }

    private static boolean hasSkill(CombatHudState.Snapshot state, String skillId) {
        if (state == null || skillId == null) return false;
        if (state.passive() != null && state.passive().rank() > 0 && skillId.equals(state.passive().skill().getId())) return true;
        for (var slot : state.activeSlots()) {
            if (slot != null && slot.rank() > 0 && skillId.equals(slot.skill().getId())) return true;
        }
        return false;
    }

    private static List<Row> anchor(CombatHudState.Snapshot state) {
        boolean preparing = state.preparing();
        var rows = new ArrayList<Row>(5);
        var buffs = ClientDataHolder.buffs();
        boolean anchorActive = ClientDataHolder.syncedCounter("g1_rivet_anchor_active") > 0;
        boolean towing = ClientDataHolder.syncedCounter("g1_rivet_towing") > 0;
        int anchorDist = ClientDataHolder.syncedCounter("g1_rivet_anchor_dist");
        boolean towBlocked = anchorActive && anchorDist > 0 && anchorDist <= 150 && !towing
                && ClientDataHolder.syncedCounter("g1_rivet_tow_reachable") <= 0;
        if (!anchorActive) {
            rows.add(new Row(Component.translatable("hud.myriad.rivet.no_anchor"), CYAN));
        } else {
            int recovery = buffs.getOrDefault("g1_rivet_anchor_recovery", 0);
            int remaining = buffs.getOrDefault("g1_rivet_anchor_remaining", 0);
            var strike = preparing ? label("anchor_disabled")
                    : recovery > 0 ? label("anchor_recovery", secondsWithUnit(recovery)) : label("anchor_ready");
            var towHint = towBlocked ? Component.translatable("hud.myriad.rivet.tow_blocked") : null;
            int rowColor = preparing || recovery > 0 || towBlocked ? AMBER : CYAN;
            if (ClientDataHolder.syncedCounter("g1_rivet_barricade") > 0) {
                int hp = Math.clamp(3 - ClientDataHolder.syncedCounter("g1_rivet_barricade_hits"), 0, 3);
                var text = label("rivet_barricade", secondsWithUnit(remaining), hp);
                text.append(" · ").append(strike);
                if (towHint != null) text.append(" · ").append(towHint);
                rows.add(new Row(text, rowColor));
            } else {
                var text = label("anchor_lifetime", secondsWithUnit(remaining));
                text.append(" · ").append(strike);
                if (towHint != null) text.append(" · ").append(towHint);
                rows.add(new Row(text, rowColor));
            }
        }
        int qCharge = buffs.getOrDefault("g1_rivet_q_charge", 0);
        if (qCharge > 0) {
            rows.add(new Row(label("rivet_q_charge", qCharge), AMBER,
                    Math.clamp(qCharge / 100F, 0F, 1F)));
        }
        int reclaim = buffs.getOrDefault("g1_rivet_reclaim", 0);
        if (reclaim > 0) {
            rows.add(new Row(label("rivet_reclaim", secondsWithUnit(reclaim)), CYAN,
                    Math.clamp(1F - reclaim / 7F, 0F, 1F)));
        }
        int inertia = buffs.getOrDefault("g1_rivet_inertia", 0);
        if (towing) {
            float dist = ClientDataHolder.syncedCounter("g1_rivet_travel") / 10f;
            int tier = Math.max(1, ClientDataHolder.syncedCounter("g1_rivet_tier"));
            rows.add(new Row(label("rivet_towing", tier, String.format(java.util.Locale.ROOT, "%.1f", dist)), CYAN,
                    Math.clamp(dist / 7.5F, 0.1F, 1F)));
        } else if (inertia > 0) {
            float dist = ClientDataHolder.syncedCounter("g1_rivet_travel") / 10f;
            rows.add(new Row(label("rivet_inertia", ClientDataHolder.syncedCounter("g1_rivet_tier"),
                    String.format(java.util.Locale.ROOT, "%.1f", dist), secondsWithUnit(inertia)), AMBER,
                    Math.clamp(inertia / (float) RivetInertia.INERTIA_TICKS, 0F, 1F)));
        }
        int rhythm = buffs.getOrDefault("g1_rivet_rhythm", 0);
        if (rhythm > 0 && (hasSkill(state, "rivet_breach_rhythm") || state.passive() == null)) {
            boolean precision = buffs.getOrDefault("g1_rivet_precision_rhythm", 0) > 0;
            rows.add(new Row(label(precision ? "rivet_precision_rhythm" : "rivet_rhythm", secondsWithUnit(rhythm)),
                    precision ? AMBER : CYAN,
                    Math.clamp(rhythm / (precision ? 100F : 80F), 0F, 1F)));
        }
        int armor = ClientDataHolder.syncedCounter(StationArmor.Display.KEY);
        int grounded = ClientDataHolder.syncedCounter("g1_rivet_grounded");
        if ((armor > 0 || grounded > 0) && (hasSkill(state, "rivet_station_armor") || state.passive() == null)) {
            var display = StationArmor.Display.decode(armor);
            int percent = display.percent();
            int shieldVal = ClientDataHolder.syncedCounter("g1_rivet_station_shield");
            String gSec = String.format(java.util.Locale.ROOT, "%.1f", Math.min(80, grounded) / 20.0);
            rows.add(new Row(label(display.fortified() ? "rivet_fortified" : "rivet_armor",
                    gSec, shieldVal, percent), percent <= 25 ? AMBER : CYAN,
                    display.fortified() ? percent / 100f : Math.clamp(grounded / 40f, percent / 100f, 1f)));
        }
        int shieldCrush = buffs.getOrDefault("g1_rivet_shield_crush", 0);
        if (shieldCrush > 0) {
            int crushDmg = ClientDataHolder.syncedCounter("g1_rivet_shield_crush_dmg");
            rows.add(new Row(label("rivet_shield_crush", crushDmg, secondsWithUnit(shieldCrush)), AMBER,
                    Math.clamp(shieldCrush / 120f, 0f, 1f)));
        }
        int holdTicks = buffs.getOrDefault("g1_rivet_hold_ticks", 0);
        if (holdTicks > 0) {
            boolean inZone = ClientDataHolder.syncedCounter("g1_rivet_hold_in_zone") > 0;
            rows.add(new Row(label(inZone ? "rivet_hold_inside" : "rivet_hold_active", secondsWithUnit(holdTicks)),
                    holdTicks <= 40 ? AMBER : CYAN, Math.clamp(holdTicks / 120f, 0f, 1f)));
        }
        return rows;
    }

    private static List<Row> shuo(CombatHudState.Slot passive) {
        var buffs = ClientDataHolder.buffs();
        boolean drawn = ClientDataHolder.syncedCounter("g1_shuo_drawn") > 0;
        var stance = buffs.getOrDefault("g1_shuo_sheathing", 0) > 0 ? label("shuo_sheathing")
                : ClientDataHolder.isChanneling() ? label("shuo_charging")
                : drawn ? label("shuo_drawn", Minecraft.getInstance().options.keyUse.getTranslatedKeyMessage())
                : label("shuo_sheathed");
        var rows = new ArrayList<Row>(4);
        rows.add(new Row(stance, CYAN));
        int gauge = Math.clamp(ClientDataHolder.syncedCounter("g1_shuo_gauge"), 0, 100);
        if (passive != null && passive.rank() > 0 && passive.skill() instanceof
                com.myriad.character.ability.AbilitySkill ability) {
            if (ability.index() == 0) {
                rows.add(gauge >= 100
                        ? new Row(label("shuo_edge_full"), AMBER, 1.0F)
                        : new Row(label("shuo_edge", gauge), CYAN, gauge / 100F));
            } else if (ClientDataHolder.syncedCounter("g1_shuo_ready") > 0) {
                rows.add(new Row(label("shuo_counter"), AMBER));
            }
        }
        int followup = buffs.getOrDefault(com.myriad.character.skills.shuo.ShuoCombat.HUD_FOLLOWUP_KEY, 0);
        if (followup > 0) {
            rows.add(new Row(label("shuo_followup", secondsWithUnit(followup)), AMBER));
        }
        int marks = ClientDataHolder.syncedCounter(com.myriad.character.skills.shuo.ShuoBladeMarks.HUD_COUNT_KEY);
        if (marks > 0) {
            rows.add(new Row(label("shuo_marks", marks), AMBER));
        }
        return rows;
    }

    private static List<Row> yike(CombatHudState.Snapshot state) {
        var player = CombatHudState.subject();
        var yike = player == null ? null : YikeClientState.get(player.getId());
        if (yike == null) return List.of();
        var rows = new ArrayList<Row>(4);
        var mode = label(switch (yike.mode()) {
            case 1 -> "yike_fixed";
            case 2 -> "yike_mobile";
            case 3 -> "yike_beam";
            default -> "yike_travel";
        });
        if (yike.mode() > 0) mode.append(" · ").append(secondsWithUnit(yike.remaining()));
        if (yike.windup() >= 0) mode.append(" · ").append(label("yike_windup"));
        rows.add(new Row(mode, CYAN));
        int prisms = ClientDataHolder.syncedCounter(com.myriad.character.skills.yike.RefractionPrisms.COUNTER_KEY);
        rows.add(new Row(label("yike_prisms", prisms, com.myriad.character.skills.yike.RefractionPrisms.MAX_PRISMS),
                prisms > 0 ? CYAN : AMBER, prisms / (float) com.myriad.character.skills.yike.RefractionPrisms.MAX_PRISMS));
        if (yike.mode() == 3) {
            rows.add(new Row(label("yike_beam_jumps", yike.jumps()), CYAN,
                    yike.jumps() / (float) com.myriad.character.skills.yike.PrismaticBeam.PULSE_COUNT));
        } else if (yike.mode() > 0) {
            int total = yike.mode() == 1 ? 5 : 4;
            var shells = label("yike_shells", yike.shells(), total);
            if (yike.nextShot() > 0) shells.append(" · ").append(secondsWithUnit(yike.nextShot()));
            else if (state.activeSlots().getFirst().status() == CombatHudState.SkillStatus.NO_MANA) {
                shells.append(" · ").append(label("no_mana"));
            }
            rows.add(new Row(shells, CYAN, yike.shells() / (float)total));
        }
        if (state.passive() != null && state.passive().rank() > 0) {
            String passiveId = state.passive().skill().getId();
            if (passiveId.equals("yike_steady_barrier")) {
                var barrier = yike.barrierCooldown() > 0
                        ? label("yike_barrier", secondsWithUnit(yike.barrierCooldown()))
                        : yike.steady() ? label("yike_barrier", label("ready")) : label("yike_brace");
                rows.add(new Row(barrier, AMBER));
            } else if (passiveId.equals("yike_rainbow_mark")) {
                int marks = ClientDataHolder.syncedCounter(com.myriad.character.skills.yike.RainbowCalibration.MARKS_COUNTER);
                int window = ClientDataHolder.buffTicks(com.myriad.character.skills.yike.RainbowCalibration.MARK_WINDOW_COUNTER);
                var markRow = marks > 0
                        ? label("yike_marks_active", marks, secondsWithUnit(window))
                        : label("yike_marks_idle");
                rows.add(new Row(markRow, marks > 0 ? AMBER : CYAN,
                        marks / (float) com.myriad.character.skills.yike.RainbowCalibration.TRIGGER_MARKS));
            }
        }
        return rows;
    }

    private static List<Row> yunsheng() {
        var rows = new ArrayList<Row>(3);
        int state = ClientDataHolder.syncedCounter(com.myriad.character.skills.yunsheng.CovenantLink.BUFF_STATE);
        var status = switch (state) {
            case com.myriad.character.skills.yunsheng.CovenantLink.STATE_LINKED ->
                    new Row(label("yunsheng_linked"), CYAN);
            case com.myriad.character.skills.yunsheng.CovenantLink.STATE_DORMANT ->
                    new Row(label("yunsheng_dormant"), AMBER);
            case com.myriad.character.skills.yunsheng.CovenantLink.STATE_BELL_READY ->
                    new Row(label("yunsheng_bell_ready"), CYAN);
            default -> new Row(label("yunsheng_unlinked"), 0xFFC0C9CD);
        };
        rows.add(status);
        int recast = ClientDataHolder.buffTicks(com.myriad.character.skills.yunsheng.CovenantLink.BUFF_UB_RECAST);
        if (recast > 0) {
            rows.add(new Row(label("yunsheng_rescue", secondsWithUnit(recast)), AMBER,
                    Math.clamp(recast / (float) com.myriad.character.skills.yunsheng.CovenantShelterSkill.RECAST_WINDOW_TICKS, 0F, 1F)));
        }
        int beacon = ClientDataHolder.buffTicks(com.myriad.character.skills.yunsheng.CovenantLink.BUFF_BEACON);
        if (beacon > 0) {
            rows.add(new Row(label("yunsheng_beacon", secondsWithUnit(beacon)), CYAN,
                    Math.clamp(beacon / (float) com.myriad.character.skills.yunsheng.EchoBeaconSkill.FIELD_TICKS, 0F, 1F)));
        }
        int temp = ClientDataHolder.buffTicks(com.myriad.character.skills.yunsheng.CovenantLink.BUFF_TEMP);
        if (temp > 0 && beacon == 0) {
            rows.add(new Row(label("yunsheng_temp", secondsWithUnit(temp)), CYAN,
                    Math.clamp(temp / (float) com.myriad.character.skills.yunsheng.CovenantLink.TEMP_BELL_TICKS, 0F, 1F)));
        }
        return rows;
    }

    private static List<Row> luoxia(CombatHudState.Snapshot state) {
        var player = CombatHudState.subject();
        boolean sweet = LuoxiaPoseClient.inSweetSpot(player);
        int instant = ClientDataHolder.buffTicks("g1_luoxia_instant_sweet");
        int stepHaste = ClientDataHolder.buffTicks("g1_luoxia_step_haste");
        int chaseStacks = Math.clamp(ClientDataHolder.syncedCounter("g1_luoxia_chase_stacks"), 0, 5);
        int chaseTicks = ClientDataHolder.buffTicks("g1_luoxia_chase_ticks");
        int markTicks = ClientDataHolder.buffTicks("g1_luoxia_dusk_mark");

        var rows = new ArrayList<Row>(5);
        if (sweet) {
            rows.add(new Row(label("luoxia_sweet_ready"), AMBER, 1F, label("luoxia_sweet_ready_short")));
        }
        if (instant > 0) {
            rows.add(new Row(label("luoxia_instant_sweet", secondsWithUnit(instant)), AMBER,
                    Math.clamp(instant / 50F, 0F, 1F), label("luoxia_instant_sweet_short", secondsWithUnit(instant))));
        } else if (!sweet) {
            rows.add(new Row(label("luoxia_sweet_idle"), 0xFFC0C9CD, -1F, label("luoxia_sweet_idle_short")));
        }
        if (stepHaste > 0) {
            rows.add(new Row(label("luoxia_step_haste", secondsWithUnit(stepHaste)), CYAN,
                    Math.clamp(stepHaste / 40F, 0F, 1F), label("luoxia_step_haste_short", secondsWithUnit(stepHaste))));
        }
        var passive = state.passive();
        boolean chaseSelected = passive != null && passive.rank() > 0
                && "luoxia_chase_dusk".equals(passive.skill().getId());
        if (chaseStacks > 0 || chaseSelected) {
            int cap = chaseSelected ? 3 + (Math.clamp(passive.rank(), 1, 5) - 1) / 2 : 1;
            rows.add(new Row(label("luoxia_chase_stacks", chaseStacks, cap, secondsWithUnit(chaseTicks)),
                    chaseStacks >= cap ? AMBER : chaseStacks > 0 ? CYAN : 0xFFC0C9CD,
                    chaseStacks / (float) Math.max(1, cap)));
        }
        if (markTicks > 0) {
            rows.add(new Row(label("luoxia_dusk_mark_active", secondsWithUnit(markTicks)), 0xFFFF8C69,
                    Math.clamp(markTicks / 80F, 0F, 1F), label("luoxia_dusk_mark_short", secondsWithUnit(markTicks))));
        }
        return rows;
    }

    private static List<Row> xuanchen(CombatHudState.Snapshot state) {
        var rows = new ArrayList<Row>(2);
        int portal = ClientDataHolder.buffTicks(com.myriad.character.skills.xuanchen.InkPortals.BUFF_PORTAL);
        boolean refract = ClientDataHolder.syncedCounter(com.myriad.character.skills.xuanchen.InkPortals.BUFF_REFRACT_READY) > 0;
        if (portal > 0) {
            var text = label("xuanchen_portal_active", secondsWithUnit(portal));
            if (refract) {
                text.append(" · ").append(label("xuanchen_refract_ready"));
            }
            rows.add(new Row(text, AMBER,
                    Math.clamp(portal / (float) com.myriad.character.skills.xuanchen.InkPortals.PORTAL_DURATION_TICKS, 0F, 1F)));
        } else {
            rows.add(new Row(label("xuanchen_no_portal"), 0xFFC0C9CD));
        }
        var passive = state.passive();
        if (passive != null && passive.rank() > 0) {
            String pid = passive.skill().getId();
            if ("g1_xuanchen_pa".equals(pid)) {
                int paCd = ClientDataHolder.buffTicks(com.myriad.character.skills.xuanchen.InkPortals.BUFF_PA_CD);
                rows.add(paCd > 0
                        ? new Row(label("xuanchen_pa_cd", secondsWithUnit(paCd)), 0xFFC0C9CD)
                        : new Row(label("xuanchen_pa_ready"), CYAN));
            } else if ("g1_xuanchen_pb".equals(pid)) {
                int pbCd = ClientDataHolder.buffTicks(com.myriad.character.skills.xuanchen.InkPortals.BUFF_PB_CD);
                rows.add(pbCd > 0
                        ? new Row(label("xuanchen_pb_cd", secondsWithUnit(pbCd)), 0xFFC0C9CD)
                        : new Row(label("xuanchen_pb_ready"), CYAN));
            }
        }
        return rows;
    }

    private static List<Row> yingxiao() {
        var rows = new ArrayList<Row>(3);
        int cap = Math.max(1, ClientDataHolder.syncedCounter(com.myriad.character.skills.yingxiao.ShadowClones.BUFF_CAP));
        int count = Math.clamp(ClientDataHolder.syncedCounter(com.myriad.character.skills.yingxiao.ShadowClones.BUFF_COUNT), 0, cap);
        int ttl = ClientDataHolder.buffTicks(com.myriad.character.skills.yingxiao.ShadowClones.BUFF_TTL);
        var cloneText = count > 0 && ttl > 0
                ? label("yingxiao_clones_ttl", count, cap, secondsWithUnit(ttl))
                : label("yingxiao_clones", count, cap);
        rows.add(new Row(cloneText, count >= 2 ? AMBER : count > 0 ? CYAN : 0xFFC0C9CD, count / (float) cap));

        int uaRecast = ClientDataHolder.buffTicks("g1_yingxiao_ua_recast");
        int mbRecast = ClientDataHolder.buffTicks("g1_yingxiao_mb_recast");
        if (mbRecast > 0 || uaRecast > 0) {
            int e = ClientDataHolder.syncedCounter(ShadowClones.RETURN_E);
            int r = ClientDataHolder.syncedCounter(ShadowClones.RETURN_R);
            var text = Component.empty();
            boolean pair = mbRecast > 0 && uaRecast > 0;
            if (mbRecast > 0) text.append(returnText(skillCap(2), e, mbRecast, pair));
            if (uaRecast > 0) {
                if (mbRecast > 0) text.append("  ");
                text.append(returnText(skillCap(3), r, uaRecast, pair));
            }
            rows.add(new Row(text, (e | r) != 0 ? 0xFFFF9286 : AMBER));
        }

        int markTtl = ClientDataHolder.buffTicks(com.myriad.character.skills.yingxiao.DeathMark.BUFF_TTL);
        if (markTtl > 0) {
            int stored = Math.max(0, ClientDataHolder.syncedCounter(com.myriad.character.skills.yingxiao.DeathMark.BUFF_STORED));
            boolean backstabbed = ClientDataHolder.syncedCounter(com.myriad.character.skills.yingxiao.DeathMark.BUFF_BACKSTAB) > 0;
            String key = backstabbed ? "yingxiao_mark_backstab" : "yingxiao_mark";
            rows.add(new Row(label(key, stored, secondsWithUnit(markTtl)), AMBER,
                    Math.clamp(markTtl / (float) com.myriad.character.skills.yingxiao.DeathMark.DURATION_TICKS, 0F, 1F)));
        }
        return rows;
    }

    private static Component returnText(String key, int reason, int ticks, boolean pair) {
        if (pair && reason == 0) return Component.literal(key + " ").append(secondsWithUnit(ticks));
        String state = switch (reason) {
            case ShadowClones.TOO_FAR -> "far";
            case ShadowClones.UNSAFE -> "unsafe";
            case ShadowClones.ROOTED -> "root";
            case ShadowClones.STUNNED -> "stun";
            default -> "ready";
        };
        return label("yingxiao_return_" + state, key, pair ? Component.empty() : secondsWithUnit(ticks));
    }

    private static void jieSlot(GuiGraphicsExtractor gui, CombatHudState.Slot slot, int x, int y, int size) {
        if (slot.rank() <= 0 || slot.skill() == null) return;
        String id = slot.skill().getId();
        int reset = ClientDataHolder.buffTicks("jie_reset");
        if (reset > 0 && ("jie_gouyue".equals(id) || "jie_ruxi".equals(id)
                || "jie_tanyue".equals(id) || "jie_hengguan".equals(id))) {
            border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFF4ECFF);
        }
        if ("jie_gouyue".equals(id)) {
            int hook = ClientDataHolder.buffTicks("jie_hook_recast");
            if (hook > 0) {
                border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFE8C8FF);
                int fill = Math.max(2, Math.round((size - 4) * Math.clamp(hook / 50f, 0f, 1f)));
                gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFFE8C8FF);
            }
        } else if ("jie_ruxi".equals(id)) {
            int master = ClientDataHolder.buffTicks("jie_master");
            int rift = ClientDataHolder.buffTicks("jie_rift");
            if (rift > 0) {
                int free = Math.max(0, rift - (master > 0 ? 4 : 8));
                int max = master > 0 ? 20 : 80 + 30 * (slot.rank() - 1);
                boolean low = free <= 40 && master == 0;
                int color = low ? 0xFFFFB270 : 0xFFC59BFF;
                border(gui, x + 1, y + 1, size - 2, size - 2, color);
                int fill = Math.max(2, Math.round((size - 4) * Math.clamp(free / (float) Math.max(1, max), 0f, 1f)));
                gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, color);
            } else if (master > 0 && ClientDataHolder.buffTicks("jie_used") == 0) {
                border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFE5C4FF);
            }
        } else if ("jie_tanyue".equals(id)) {
            int recast = ClientDataHolder.buffTicks("jie_hunt_recast");
            if (recast > 0) {
                int color = ClientDataHolder.buffTicks("jie_hunt_second") > 0 ? 0xFFC8A8FF : 0xFFFFB880;
                border(gui, x + 1, y + 1, size - 2, size - 2, color);
                int fill = Math.max(2, Math.round((size - 4) * Math.clamp(recast / 30f, 0f, 1f)));
                gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, color);
            }
        } else if ("jie_hengguan".equals(id)) {
            int wave = ClientDataHolder.buffTicks("jie_barrier_wave");
            if (wave > 0) {
                border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFD9B8FF);
                int fill = Math.max(2, Math.round((size - 4) * Math.clamp(wave / 100f, 0f, 1f)));
                gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFFD9B8FF);
            }
        }
    }

    private static void yinzheSlot(GuiGraphicsExtractor gui, CombatHudState.Slot slot, int x, int y, int size) {
        if (slot.rank() <= 0) return;
        String id = slot.skill().getId();
        int aim = ClientDataHolder.syncedCounter("yz_aim");
        switch (id) {
            case "yinzhe_shisui" -> {
                int chain = ClientDataHolder.buffTicks("yz_chain");
                if (chain > 0) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFF4BFFB5);
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(chain / 60f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFF4BFFB5);
                }
            }
            case "yinzhe_yugu" -> {
                int hook = ClientDataHolder.buffTicks("yz_hook");
                int wMode = aim & 7;
                if (hook > 0) {
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp((7 - hook) / 7f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFFFFD86B);
                } else if (wMode > 0) {
                    int dot = wMode == 3 ? 0xFFFFD86B : wMode == 2 ? 0xFFDC88FF : wMode == 4 ? 0xFFA5F5FF : 0xFF4BFFB5;
                    gui.fill(x + size - 6, y + 2, x + size - 2, y + 6, dot);
                }
            }
            case "yinzhe_guxing" -> {
                int jump = ClientDataHolder.buffTicks("yz_jump");
                if (jump > 0) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFFFD86B);
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(jump / 40f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFFFFD86B);
                }
            }
            case "yinzhe_tuike" -> {
                int shell = ClientDataHolder.buffTicks("yz_shell");
                if (shell > 0) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFE6B44C);
                    int fill = Math.max(2, Math.round((size - 4) * Math.clamp(shell / 50f, 0f, 1f)));
                    gui.fill(x + 2, y + size - 4, x + 2 + fill, y + size - 2, 0xFFE6B44C);
                }
            }
            case "yinzhe_shixin" -> {
                if ((aim & 8) != 0) {
                    border(gui, x + 1, y + 1, size - 2, size - 2, 0xFFFF66E8);
                    gui.fill(x + size - 6, y + 2, x + size - 2, y + 6, 0xFFFFD86B);
                }
            }
            default -> {}
        }
    }

    private static List<Row> yinzhe(CombatHudState.Snapshot state) {
        var main = yinzhePower();
        var passive = state.passive();
        if (passive == null || passive.rank() <= 0 || !"yinzhe_zimu".equals(passive.skill().getId())) return List.of(main);
        int count = ClientDataHolder.syncedCounter("yz_infected");
        int mothers = ClientDataHolder.syncedCounter("yz_mothers");
        String rate = java.math.BigDecimal.valueOf(ClientDataHolder.syncedCounter("yz_recovery"), 3)
                .stripTrailingZeros().toPlainString();
        return List.of(main, new Row(Component.translatable("hud.myriad.yinzhe.swarm", count, mothers, rate),
                mothers > 0 ? AMBER : 0xFF64EDAA, Math.min(3, count) / 3f,
                Component.translatable("hud.myriad.yinzhe.swarm_short", count, mothers, rate)));
    }

    private static Row yinzhePower() {
        int power = Math.clamp(ClientDataHolder.syncedCounter("yz_power"), 0, 100);
        int stage = Math.clamp(ClientDataHolder.syncedCounter("yz_stage"), 0, 3);
        int layers = Math.clamp(ClientDataHolder.syncedCounter("yz_layers"), 0, 15);
        int aim = ClientDataHolder.syncedCounter("yz_aim");
        int form = ClientDataHolder.buffTicks("yz_form");
        int ready = ClientDataHolder.buffTicks("yz_ready");
        int mother = ClientDataHolder.buffTicks("yz_mother");
        String status = form > 0 ? "form" : ready > 0 ? "ready" : "power";
        int mainColor = form > 0 ? 0xFFE0A4FF : ready > 0 ? AMBER : power >= 60 ? 0xFFCC80FF : 0xFF64EDAA;
        Object val = form > 0 ? secondsWithUnit(form) : ready > 0 ? secondsWithUnit(ready) : power;
        if (layers > 0) {
            int wMode = aim & 7;
            String hint = wMode == 3 ? Component.translatable("hud.myriad.yinzhe.act.transfer", skillCap(1)).getString()
                    : wMode == 4 ? Component.translatable("hud.myriad.yinzhe.act.inspect", skillCap(1)).getString()
                    : wMode == 2 ? Component.translatable("hud.myriad.yinzhe.act.hook", skillCap(1)).getString()
                    : wMode == 1 ? Component.translatable("hud.myriad.yinzhe.act.drain", skillCap(1)).getString() : "";
            String target = layers == 15 && mother > 0
                    ? "✦15(" + secondsWithUnit(mother) + ")" + (hint.isEmpty() ? "" : " " + hint)
                    : layers + "/15" + (hint.isEmpty() ? "" : " " + hint);
            var combined = Component.translatable("hud.myriad.yinzhe." + status + "_short", val)
                    .append(" · ").append(target);
            var compact = Component.translatable("hud.myriad.yinzhe." + status + "_short", val)
                    .append(" · ").append(Component.translatable("hud.myriad.yinzhe.layers_short", layers));
            int col = layers == 15 ? AMBER : layers >= 10 ? 0xFFDC88FF : mainColor;
            return new Row(combined, col, layers / 15f, compact);
        }
        return new Row(
                Component.translatable("hud.myriad.yinzhe." + status, val, stage + 1),
                mainColor,
                power / 100f,
                Component.translatable("hud.myriad.yinzhe." + status + "_short", val));
    }

    private static List<Row> jie(CombatHudState.Snapshot state) {
        var rows = new ArrayList<Row>(4);
        int master = ClientDataHolder.buffTicks("jie_master");
        int rift = ClientDataHolder.buffTicks("jie_rift");
        int ret = ClientDataHolder.buffTicks("jie_return");
        int crescent = ClientDataHolder.buffTicks("jie_crescent");
        int third = ClientDataHolder.buffTicks("jie_third");
        int wave = ClientDataHolder.buffTicks("jie_barrier_wave");
        int hook = ClientDataHolder.buffTicks("jie_hook_recast");
        if (master > 0) {
            int rRank = 1;
            var data = ClientDataHolder.get();
            if (data != null) rRank = Math.clamp(data.skillLevels().getOrDefault("jie_gutian", 1), 1, 3);
            int dmgPct = rRank == 1 ? 10 : rRank == 2 ? 12 : 15;
            String key = ClientDataHolder.buffTicks("jie_used") == 0 ? "jie_master_inner" : "jie_master_active";
            rows.add(new Row(label(key, dmgPct, secondsWithUnit(master)), AMBER,
                    Math.clamp(master / (float) (60 + rRank * 20), 0F, 1F)));
        }
        if (ret > 0) {
            rows.add(new Row(label("jie_returning", secondsWithUnit(ret)), 0xFFFFC58F));
        }
        int hunt = ClientDataHolder.buffTicks("jie_hunt_recast");
        if (hunt > 0 && net.minecraft.client.Minecraft.getInstance().level != null) {
            var guide = com.myriad.client.particle.AbilityMeshParticle.jieGuide(
                    net.minecraft.client.Minecraft.getInstance().level.getGameTime());
            if (guide != null && guide.variant() == 4) {
                boolean dash = guide.radius() < 3.5;
                double distance = guide.from().distanceTo(guide.to());
                boolean limited = dash && distance < 6.99;
                String key = !dash ? "jie_hunt_finish" : limited ? "jie_hunt_short" : "jie_hunt_dash";
                rows.add(new Row(label(key, String.format(java.util.Locale.ROOT, "%.1f", distance)),
                        !dash ? 0xFFE8B3FF : limited ? 0xFFFFAD61 : 0xFF97F4FF,
                        Math.clamp(hunt / 30F, 0F, 1F)));
            }
        }
        if (hook > 0) {
            rows.add(new Row(label("jie_hook_mark", secondsWithUnit(hook)), 0xFFE8C8FF,
                    Math.clamp(hook / 50F, 0F, 1F)));
        }
        if (wave > 0) {
            rows.add(new Row(label("jie_barrier_wave", secondsWithUnit(wave)), 0xFFD9B8FF,
                    Math.clamp(wave / 100F, 0F, 1F)));
        }
        if (crescent > 0) {
            rows.add(new Row(label(third > 0 ? "jie_crescent_third" : "jie_crescent", secondsWithUnit(crescent)),
                    0xFFE7D4FF, Math.clamp(crescent / 60F, 0F, 1F)));
        } else if (third > 0) {
            rows.add(new Row(label("jie_third_ready", secondsWithUnit(third)), CYAN, Math.clamp(third / 40F, 0F, 1F)));
        }
        for (int tier = 5; tier >= 1; tier--) {
            int t = ClientDataHolder.buffTicks("jie_chain_" + tier);
            if (t > 0) {
                rows.add(new Row(label("jie_chain", tier, secondsWithUnit(t)), AMBER, Math.clamp(t / 200F, 0F, 1F)));
                break;
            }
        }
        return rows;
    }

    private CombatHudRoleStatus() {}
}
