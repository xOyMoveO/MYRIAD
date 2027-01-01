package com.myriad.client.hud;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.render.HealthBarFx;
import com.myriad.client.render.HealthBarMotion;
import com.myriad.client.render.HealthBarSkin;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.LuoxiaPoseClient;
import static com.myriad.client.hud.CombatHudLayout.GAP;
import static com.myriad.client.hud.CombatHudLayout.SLOT;
import static com.myriad.client.hud.CombatHudLayout.SLOT_STEP;

import com.myriad.character.ability.AbilityFormulaText;
import com.myriad.client.hud.CombatHudLayout.Bounds;
import com.myriad.client.hud.CombatHudLayout.Layout;
import com.myriad.client.hud.CombatHudSkin.Slice;
import com.myriad.client.hud.CombatHudState.SkillStatus;
import com.myriad.client.hud.CombatHudState.Slot;
import com.myriad.client.hud.CombatHudState.Snapshot;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;

public final class CombatHudOverlay {
    static final int WHITE = 0xFFF6F0DF;
    private static final int TEXT_DIM = 0xFFC2CCCF;
    private static final int MANA = 0xFF508EBA;
    private static final int LIFE = 0xFFA74152;
    private static final int XP = 0xFF8568AD;
    private static final int ATTACK = 0xFF77A193;
    private static final int READY = 0xFF84CCAD;
    private static final int AMBER = 0xFFFFD78C;
    private static final int SLOT_GAP = SLOT_STEP - SLOT;
    private static final int[] RING_X = new int[24];
    private static final int[] RING_Y = new int[24];
    private static final HealthBarMotion SELF_HEALTH_MOTION = new HealthBarMotion();
    private static final Component PASSIVE_TAG = label("tag_passive");
    private static final Component CAST_TAG = label("tag_cast");
    private static final Component SILENCE_TAG = label("tag_silence");
    private static final Component STUN_TAG = label("tag_stun");
    private static final Component RECAST_TAG = label("recast");
    private static final int PASSIVE_HINT = 1 << 4;
    private static PlayerDataPayload learningSnapshot;
    private static int learnable;

    public static void resetMotion() {
        SELF_HEALTH_MOTION.clear();
        learningSnapshot = null;
        learnable = 0;
        java.util.Arrays.fill(previousCooldown, 0);
        java.util.Arrays.fill(readyUntil, 0);
    }

    static {
        for (int point = 0; point < RING_X.length; point++) {
            double angle = Math.TAU * point / RING_X.length - Math.PI / 2;
            RING_X[point] = (int)Math.round(6 * Math.cos(angle));
            RING_Y[point] = (int)Math.round(6 * Math.sin(angle));
        }
    }

    private CombatHudOverlay() {}

    public static Layout draw(GuiGraphicsExtractor gui, Font font) {
        return RespawnSpectatorView.combatPanel(() -> drawCurrent(gui, font));
    }

    private static Layout drawCurrent(GuiGraphicsExtractor gui, Font font) {
        Panel panel = activePanel(gui.guiWidth(), gui.guiHeight());
        if (panel == null) {
            if (!Minecraft.getInstance().gui.hud.isHidden()) drawLuoxiaReticle(gui, font);
            return null;
        }
        Layout layout = panel.layout();
        boolean skin = SkillIcon.hasResource(CombatHudSkin.PATH);
        gui.pose().pushMatrix();
        gui.pose().translate(layout.bounds().x(), layout.bounds().y());
        gui.pose().scale(layout.scale());
        drawPanel(gui, font, layout, panel.state(), panel.roleRows(), panel.controls(), skin, true);
        gui.pose().popMatrix();
        QinuoHud.draw(gui,font);
        TwinHud.drawSwap(gui, font, layout);
        TwinHud.draw(gui,font);
        if (!RespawnSpectatorView.isActive()) {
            drawBlinkLanding(gui, panel.state());
            if (!Minecraft.getInstance().gui.hud.isHidden()) drawLuoxiaReticle(gui, font);
        }
        if("shuo".equals(ClientDataHolder.characterId())) drawEclipse(gui,font,layout.bounds());
        return layout;
    }

    private static void drawLuoxiaReticle(GuiGraphicsExtractor gui, Font font) {
        var mc = Minecraft.getInstance();
        int cx = gui.guiWidth() / 2;
        int cy = gui.guiHeight() / 2;
        if (mc.player != null && mc.gui.screen() == null && ClientDataHolder.modEnabled()
                && "luoxia".equals(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(com.myriad.registry.ModItems.GUIXIA_BOW.get())) {
            var pose = LuoxiaPoseClient.pose(mc.player);
            boolean drawing = pose != null && pose.phase() == com.myriad.network.payload.LuoxiaBowPosePayload.Phase.DRAW;
            boolean instant = !drawing && LuoxiaPoseClient.hasInstantSweetSpot(mc.player);
            if (drawing) {
                float work = LuoxiaPoseClient.drawWork(mc.player);
                float max = Math.max(1f, pose.maximum());
                float ratio = Math.clamp(work / max, 0f, 1f);
                boolean sweet = pose.sweetSpot();
                boolean releasable = work + 1e-4f >= pose.minimum();
                int barW = 32;
                int barH = 2;
                int bx = cx - barW / 2;
                int by = cy + 11;
                gui.fill(bx - 1, by - 1, bx + barW + 1, by + barH + 1, 0x99091318);
                int fillColor = sweet ? 0xFFFFC65D : releasable ? 0xFFE0A45A : 0xFFB8D4DA;
                int fillW = Math.round(barW * ratio);
                if (fillW > 0) gui.fill(bx, by, bx + fillW, by + barH, fillColor);
                if (pose.maximum() > pose.minimum() + 1e-4f) {
                    int minX = bx + Math.round(barW * Math.clamp(pose.minimum() / max, 0f, 1f));
                    gui.fill(minX, by - 1, minX + 1, by + barH + 1, 0xE0FFF2CB);
                }
                if (sweet) {
                    boolean reduced = com.myriad.client.LobbyClient.reducedMotion();
                    int edge = reduced ? 0xD8FFC65D : 0xFFFF765B;
                    int core = reduced ? 0xE8FFF2CB : 0xFFFFF2CB;
                    gui.fill(bx - 1, by - 1, bx + barW + 1, by, edge);
                    gui.fill(bx - 1, by + barH, bx + barW + 1, by + barH + 1, edge);
                    for (int side : new int[]{-1, 1}) {
                        int x = cx + side * 8;
                        gui.fill(x, cy - 3, x + 1, cy + 4, core);
                        gui.fill(x - side, cy - 3, x - side + 1, cy - 2, edge);
                        gui.fill(x - side, cy + 3, x - side + 1, cy + 4, edge);
                    }
                }
            } else if (instant) {
                int bx = cx - 6;
                int by = cy + 11;
                gui.fill(bx - 1, by - 1, bx + 13, by + 3, 0x99091318);
                gui.fill(bx, by, bx + 12, by + 2, 0xFFFFC65D);
                gui.fill(cx - 2, by, cx + 2, by + 2, 0xFFFFF2CB);
            }
        }
        if (LuoxiaPoseClient.early()) {
            gui.centeredText(font, label("bow_early"), cx, cy + 18, AMBER);
        }
    }

    private record Wound(int count,long end){}
    private static final java.util.Map<Integer,Wound> WOUNDS=new java.util.HashMap<>();
    private static final java.util.Map<Integer,Wound> CHAINS=new java.util.HashMap<>();
    private static long nightMarkEnd, nightMarkLease;
    public static void nightMark(long end, long lease) {
        nightMarkEnd = end;
        nightMarkLease = lease;
    }
    public static void clearWounds(){WOUNDS.clear();CHAINS.clear();nightMarkEnd=nightMarkLease=0;}
    public static void chain(int target,int count,long end){
        if(count==1) CHAINS.values().removeIf(old->old.end()!=end);
        CHAINS.put(target,new Wound(count,end));
    }
    public static void wound(int target,int count,long end){
        WOUNDS.put(target,new Wound(count,end));
    }
    private static void drawEclipse(GuiGraphicsExtractor gui,Font font,Bounds panel){
        var mc=Minecraft.getInstance();
        long now=mc.level.getGameTime();
        WOUNDS.values().removeIf(w->w.end()<=now);
        CHAINS.values().removeIf(w->w.end()<=now);
        int quality=com.myriad.client.state.ClientPreferences.Option.EFFECTS.value();
        if(quality>0 && com.myriad.client.state.ClientPreferences.Option.DIM.on()
                && ClientDataHolder.buffTicks("g1_shuo_eclipse")>0){
            int w=gui.guiWidth(),h=gui.guiHeight();
            for(int i=0;i<Math.min(w,h)/7;i++){
                int alpha=(int)(quality*35*(1-i*7.0/Math.min(w,h)));
                gui.outline(i,i,w-2*i,h-2*i,(alpha<<24)|0x101322);
            }
        }
        int total=ClientDataHolder.syncedCounter("g1_shuo_marks");
        int target=mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit
                ? Math.min(total,WOUNDS.getOrDefault(hit.getEntity().getId(),new Wound(0,0)).count()):0;
        int gauge=ClientDataHolder.syncedCounter("g1_shuo_gauge");
        int ready=ClientDataHolder.buffTicks("g1_shuo_ready");
        int follow=ClientDataHolder.buffTicks("g1_shuo_followup");
        int followTotal=ClientDataHolder.buffTicks("g1_shuo_perfect")>0
                ?com.myriad.character.skills.shuo.ShuoCombat.PERFECT_FOLLOWUP
                :com.myriad.character.skills.shuo.ShuoCombat.FOLLOWUP_WINDOW_TICKS;
        int counter=ClientDataHolder.buffTicks("shuo_qiaofan_recast");
        int moon=ClientDataHolder.buffTicks("shuo_canyue_recast");
        int stage=0;
        for(int i=1;i<=3;i++)if(ClientDataHolder.buffTicks("g1_shuo_moon_"+i)>0)stage=i;
        if(stage==0)CHAINS.clear();
        int linked=mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit
                ? CHAINS.getOrDefault(hit.getEntity().getId(),new Wound(0,0)).count():0;
        int recent=ClientDataHolder.buffTicks("g1_shuo_recent");
        if(total+gauge+ready+follow+counter+moon+stage==0)return;
        int x=gui.guiWidth()/2,y=gui.guiHeight()/2+23;
        if(panel.x()<x+44 && panel.right()>x-44 && panel.y()<y+25 && panel.bottom()>y-10)
            y=gui.guiHeight()/2-36;
        int alpha=total+ready+follow+counter+moon+stage>0?255:Math.min(255,Math.max(0,recent)*16);
        if(alpha==0)return;
        int color=gauge>=100||ready>0?0xFFFFE7AB:0xFF86CFFF;
        color=(alpha<<24)|(color&0xFFFFFF);
        for(int i=0;i<24;i++){
            int px=x+RING_X[i],py=y+RING_Y[i];
            gui.fill(px,py,px+1,py+1,i<24*(ready>0?ready/140f:gauge/100f)?color:((alpha*3/5)<<24)|0x334675);
            if(i*followTotal<follow*24){
                px+=RING_X[i]/2;py+=RING_Y[i]/2;
                gui.fill(px,py,px+1,py+1,follow<=10&&now%4<2?0xFFFFFFFF:0xFFFFE7AB);
            }
        }
        if(ready+gauge>0)gui.text(font,ready>0?seconds(ready):gauge+"%",x+12,y-4,color);
        if(total>0){
            String marks="×"+target+"  +"+(total-target);
            gui.text(font,marks,x-12-font.width(marks),y-4,0xFFF4FAFF);
        }
        if(linked>0 && linked==stage)for(int i=0;i<linked;i++)gui.fill(x-5+i*4,y-1,x-3+i*4,y+2,0xFFFFF7DC);
        if(stage>0||counter>0||moon>0){
            boolean empowered=ClientDataHolder.buffTicks("g1_shuo_moon_gold")>0;
            String window=counter>0?skillCap(1)+" "+seconds(counter):skillCap(3)+" "+stage+"/3"+(moon>0?" ↑ "+seconds(moon):"");
            int half=font.width(window)/2+4;
            gui.fill(x-half,y+10,x+half,y+22,0xA0101322);
            if(empowered)gui.outline(x-half,y+10,half*2,12,0xFFFFE7AB);
            gui.centeredText(font,window,x,y+12,empowered?0xFFFFE7AB:0xFFF4FAFF);
        }
    }

    private static void drawBlinkLanding(GuiGraphicsExtractor gui, Snapshot state) {
        if (state.character() != com.myriad.character.CharacterType.TIANXING || state.control().root() > 0
                || state.control().charge() > 0 || state.activeSlots().get(0).status() != SkillStatus.READY
                || ClientDataHolder.placementType() != 0 || ClientDataHolder.isChanneling()) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.gui.screen() != null) return;
        var landing = com.myriad.character.skills.tianxing.ThunderBlinkSkill.landing(mc.player);
        if (landing == null) return;
        var camera = mc.gameRenderer.mainCamera();
        if (landing.subtract(camera.position()).dot(new net.minecraft.world.phys.Vec3(camera.forwardVector())) <= 0) return;
        var point = mc.gameRenderer.projectPointToScreen(landing);
        int x = (int) ((point.x + 1) * .5 * gui.guiWidth());
        int y = (int) ((1 - point.y) * .5 * gui.guiHeight());
        if (x < 5 || y < 3 || x >= gui.guiWidth() - 5 || y >= gui.guiHeight() - 3) return;
        gui.fill(x - 4, y - 1, x + 5, y + 2, 0xC1244458);
        gui.fill(x - 3, y, x + 4, y + 1, 0xE1AEEDFF);
    }

    public static Bounds activeBounds(int width, int height) {
        Panel panel = RespawnSpectatorView.combatPanel(() -> activePanel(width, height));
        return panel == null ? null : panel.layout().bounds();
    }

    private static Panel activePanel(int width, int height) {
        var mc = Minecraft.getInstance();
        if (mc.gui.hud.isHidden() || !ClientDataHolder.modEnabled() || !ClientDataHolder.inGame()) return null;
        var config = HudLayoutConfig.state(HudLayoutConfig.Element.COMBAT);
        if (!config.visible()) return null;
        var state = CombatHudState.current();
        if (state == null) return null;
        var roleRows = CombatHudRoleStatus.rows(state);
        var controls = controlRows(state);
        Layout layout = layout(width, height, config, state, roleRows.size(), controls.size());
        return layout == null ? null : new Panel(layout, state, roleRows, controls);
    }

    private record Panel(Layout layout, Snapshot state, List<CombatHudRoleStatus.Row> roleRows,
                         List<Component> controls) {}

    public static void drawEditor(GuiGraphicsExtractor gui, Font font) {
        var state = CombatHudState.current();
        var layout = preview(gui.guiWidth(),gui.guiHeight());
        if (layout == null) return;
        gui.pose().pushMatrix();
        gui.pose().translate(layout.bounds().x(),layout.bounds().y());
        gui.pose().scale(layout.scale());
        drawPanel(gui,font,layout,state==null?CombatHudState.editorExample():state,
                state==null?List.of():CombatHudRoleStatus.rows(state),state==null?List.of():controlRows(state),
                SkillIcon.hasResource(CombatHudSkin.PATH),false);
        gui.pose().popMatrix();
        TwinHud.drawSwap(gui, font, layout);
    }

    public static Layout preview(int width, int height) {
        var state = CombatHudState.current();
        return layout(width, height, HudLayoutConfig.state(HudLayoutConfig.Element.COMBAT), state,
                state == null ? 0 : CombatHudRoleStatus.rows(state).size(),
                state == null ? 0 : controlRows(state).size());
    }

    private static Layout layout(int width, int height, HudLayoutConfig.State config, Snapshot state,
                                 int roleRows, int controls) {
        return CombatHudLayout.atCentered(width, height, config.x(), config.y(), config.scale(),
                roleRows, controls, hasCharges(state), hotbar(width, height));
    }

    private static boolean hasCharges(Snapshot state) {
        return state != null && state.activeSlots().stream().anyMatch(slot -> slot.charges() >= 0);
    }

    public static Bounds hotbar(int width, int height) {
        if (com.myriad.client.state.TacticalBeltClient.replacesVanillaHotbar()) {
            if (com.myriad.client.state.TacticalBeltClient.showsBelt()
                    && HudLayoutConfig.state(HudLayoutConfig.Element.BELT).visible()) {
                var box = HudGeometry.at(HudLayoutConfig.Element.BELT,
                        HudLayoutConfig.state(HudLayoutConfig.Element.BELT), width, height);
                return new Bounds(box.x(), box.y(), box.w(), box.h());
            }
            return new Bounds(width / 2, height, 0, 0);
        }
        var mc = Minecraft.getInstance();
        int left = 0;
        int right = 0;
        if (mc.getCameraEntity() instanceof Player player) {
            boolean leftMain = player.getMainArm() == HumanoidArm.LEFT;
            if (!player.getOffhandItem().isEmpty()) {
                if (leftMain) right = 29;
                else left = 29;
            }
            if (mc.options.attackIndicator().get() == AttackIndicatorStatus.HOTBAR) {
                if (leftMain) left = 22;
                else right = 24;
            }
        }
        return CombatHudLayout.hotbar(width, height, left, right);
    }

    private static final int[] previousCooldown = new int[4];
    private static final long[] readyUntil = new long[4];

    // The immutable incoming payload is replaced on sync. Avoid rechecking rank budgets on every frame.
    private static int learningHints(PlayerDataPayload data, Snapshot state) {
        if (data == null) return 0;
        if (data == learningSnapshot) return learnable;
        boolean automatic = !data.buffs().containsKey("g1_legacy_skill_budget");
        int mask = 0;
        if (state.passive() == null && FirstGroupSkills.learnError(data.characterId(), data.skillLevels(),
                data.skillPoints(), data.level(), FirstGroupSkills.node(data.characterId(), 0).getId(), automatic) == null) {
            mask |= PASSIVE_HINT;
        }
        if (data.skillPoints() > 0) {
            for (int i = 0; i < 4; i++) {
                if (FirstGroupSkills.learnError(data.characterId(), data.skillLevels(), data.skillPoints(),
                        data.level(), state.activeSlots().get(i).skill().getId(), automatic) == null) mask |= 1 << i;
            }
        }
        learnable = mask;
        learningSnapshot = data;
        return mask;
    }

    private static void drawPanel(GuiGraphicsExtractor gui, Font font, Layout layout, Snapshot state,
                                  List<CombatHudRoleStatus.Row> roleRows, List<Component> controls, boolean skin,
                                  boolean live) {
        boolean full = !layout.attackRow();
        boolean hasMedallion = !layout.compact();
        int bodyTop = layout.bodyTop();
        int bodyHeight = layout.height() - bodyTop;
        int panelLeft = hasMedallion ? (full ? 28 : 24) : 0;
        int panelTop = bodyTop + 3;
        int panelRight = layout.width();
        int panelBottom = bodyTop + bodyHeight - 1;
        boolean lowHp = state.health() / Math.max(1.0F, state.maxHealth()) < .30F;

        drawMobaFrame(gui, panelLeft, panelTop, panelRight - panelLeft, panelBottom - panelTop, lowHp);

        // Long bottom HP & Mana/Heat bars (drawn before medallion so the circular rim overlaps cleanly)
        int barX = hasMedallion ? (full ? 52 : 46) : GAP;
        int barRight = panelRight - (full ? 6 : 5);
        int hpY = bodyTop + (full ? 40 : 34);
        int hpH = 10;
        int manaY = hpY + hpH + 1;
        int manaH = 8;
        drawHealth(gui, font, state, barX, barRight, hpY, hpH, skin, live);
        if (state.unlimitedMana() || state.maxMana() > 0 || state.character() == com.myriad.character.CharacterType.FENJUE)
            drawManaOrHeat(gui, font, state, barX - (hasMedallion ? 2 : 0), barRight, manaY, manaH, skin);

        // Top skill row: Passive (left) + 4 Active slots (Q/W/E/R) with bottom rank pips + D/F side slots
        int passiveSize = full ? 20 : 18;
        int skillSize = full ? 26 : 22;
        int skillStep = full ? 29 : (hasMedallion ? 25 : 24);
        int passiveX = hasMedallion ? (full ? 62 : 54) : GAP;
        int passiveY = bodyTop + (full ? 9 : 8);
        int firstSkillX = passiveX + passiveSize + (full ? 4 : 2);
        int skillY = bodyTop + (full ? 7 : 6);
        int pipY = skillY + skillSize + 2;

        int hints = live && !RespawnSpectatorView.isActive() ? learningHints(ClientDataHolder.get(), state) : 0;
        drawSkillSlot(gui, font, state.passive(), passiveX, passiveY, passiveSize, true, skin, 0, state, (hints & PASSIVE_HINT) != 0);
        CombatHudTrim.drawCornerKeyTag(gui, font, passiveX, passiveY + passiveSize, PASSIVE_TAG.getString(), false);
        if ((hints & PASSIVE_HINT) != 0 && state.passive() != null && state.passive().status() != SkillStatus.LOCKED) CombatHudTrim.learn(gui, passiveX, passiveY, false);
        long now = net.minecraft.util.Util.getMillis();
        for (int i = 0; i < 4; i++) {
            int sx = firstSkillX + i * skillStep;
            Slot slot = state.activeSlots().get(i);
            drawSkillSlot(gui, font, slot, sx, skillY, skillSize, false, skin, pipY, state, (hints & (1 << i)) != 0);
            if (live) {
                if (previousCooldown[i] > 0 && slot.status() == SkillStatus.READY) readyUntil[i] = now + 180;
                previousCooldown[i] = slot.cooldownTicks();
                if (now < readyUntil[i] && slot.status() == SkillStatus.READY && !casting(slot, state)
                        && motionAllowed()) {
                    border(gui, sx - 1, skillY - 1, skillSize + 2, skillSize + 2, 0xFFFFF5B6);
                }
            }
            if ((hints & (1 << i)) != 0 && slot.status() != SkillStatus.LOCKED) CombatHudTrim.learn(gui, sx, skillY, slot.rank() > 0);
        }

        // Right-side D/F style utility slots (Basic Attack + Gold)
        int sideX = firstSkillX + 4 * skillStep + (full ? 3 : 1);
        int sideSize = 22;
        int sideY = bodyTop + (full ? 9 : 6);
        drawAttackBox(gui, font, state, sideX, sideY, sideSize, skin);
        if (full) {
            drawGoldBox(gui, font, state, sideX + sideSize + 4, sideY, panelRight - 6 - (sideX + sideSize + 4), sideSize, skin);
        }

        // Left circular hero medallion (overlaps left end of main frame & bars just like classic MOBA HUD)
        if (hasMedallion) {
            int medSize = full ? 62 : 56;
            CombatHudTrim.drawMedallion(gui, font, state, 0, bodyTop, medSize);
        } else {
            // Ultra-narrow fallback: show level & unspent points in floating header
            String lv = "Lv." + state.level();
            gui.fill(GAP, bodyTop - 10, GAP + font.width(lv) + 6, bodyTop - 1, 0xD00B171D);
            border(gui, GAP, bodyTop - 10, font.width(lv) + 6, 9, 0xFFC49E5A);
            gui.text(font, lv, GAP + 3, bodyTop - 9, WHITE, false);
            CombatHudTrim.drawSkillPoints(gui, font, state.skillPoints(), GAP + font.width(lv) + 26, bodyTop - 10);
        }

        // Floating role status & control pills cleanly tucked above the main frame
        drawFloatingHeader(gui, font, layout, state, roleRows, controls, panelLeft, panelRight, bodyTop, full, skin);
    }

    /** Map background. The caller owns projection, clipping and any map-specific opacity. */
    public static void plate(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, 0xDD05080B);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xFFE4C56A);
        g.fill(x + 2, y + 2, x + w - 2, y + h - 2, 0xC9131B22);
    }

    /** Event cards stay independent of the combat layout. */
    public static void eventPlate(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        int opacity = Option.HUD_OPACITY.value();
        if (opacity == 100 && Option.HUD_DECOR.on()) {
            Astral.panel(g, x, y, w, h);
        } else {
            g.fill(x, y, x + w, y + h, (opacity * 238 / 100 << 24) | 0x07162B);
            border(g, x, y, w, h, (opacity * 218 / 100 << 24) | 0xD8B470);
        }
    }

    private static void drawMobaFrame(GuiGraphicsExtractor gui, int x, int y, int w, int h, boolean lowHp) {
        int opacity = Option.HUD_OPACITY.value();
        if (opacity < 100 || !Option.HUD_DECOR.on()) {
            gui.fill(x, y, x + w, y + h, (opacity * 242 / 100 << 24) | 0x0B171D);
            border(gui, x, y, w, h, lowHp ? 0xFFD94F5E : 0xFF9C7B42);
            return;
        }
        // Outer drop shadow & crisp dark silhouette
        gui.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xA803080B);
        // Sculptured antique gold outer rim (lit top edge, warm sides, shaded bronze bottom)
        gui.fill(x, y, x + w, y + h, 0xFF9C7B42);
        gui.fill(x, y, x + w, y + 1, 0xFFEAD088);
        gui.fill(x, y + h - 1, x + w, y + h, 0xFF5D4622);
        // Deep Xuan-stone obsidian-teal interior
        gui.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xF20B171D);
        // Subtle inner bevel sheen & recessed bottom shadow
        gui.fill(x + 2, y + 1, x + w - 2, y + 2, 0x42FFF0BE);
        gui.fill(x + 2, y + h - 2, x + w - 2, y + h - 1, 0x90050B0E);
        // Inner delicate filigree line
        border(gui, x + 2, y + 2, w - 4, h - 4, 0x38C4A068);
        // Right corner jewel accents
        gui.fill(x + w - 3, y + 2, x + w - 2, y + 3, 0xCCDEFFF4);
        gui.fill(x + w - 3, y + h - 3, x + w - 2, y + h - 2, 0xAAEAD088);
        if (lowHp) {
            border(gui, x, y, w, h, 0xFFD94F5E);
        }
    }

    private static void drawFloatingHeader(GuiGraphicsExtractor gui, Font font, Layout layout, Snapshot state,
                                           List<CombatHudRoleStatus.Row> roleRows, List<Component> controls,
                                           int panelLeft, int panelRight, int bodyTop, boolean full, boolean skin) {
        int left = Math.max(GAP, panelLeft + (layout.compact() ? 40 : 24));
        int rightLimit = panelRight - 4;
        // On medium/compact panels, show a sleek gold pill on the top-right edge above the frame
        if (!full && bodyTop >= 10) {
            String gold = label("gold", state.gold()).getString();
            int iconW = skin ? 9 : 0;
            int pillW = iconW + font.width(gold) + 6;
            int px = rightLimit - pillW;
            int py = bodyTop - 10;
            gui.fill(px, py, px + pillW, py + 10, 0xD40A161C);
            border(gui, px, py, pillW, 10, 0xAA9C7B42);
            if (skin) CombatHudSkin.GOLD.draw(gui, px + 3, py + 1, 8, 8);
            gui.text(font, gold, px + 3 + iconW, py + 1, AMBER, false);
            rightLimit = px - 4;
        }
        int rowY = layout.roleTop();
        for (var row : roleRows) {
            String text = row.text().getString();
            int rowLeft = left;
            if (row.compactText() != null && font.width(text) + 8 > rightLimit - left) {
                text = row.compactText().getString();
                rowLeft = Math.max(panelLeft, Math.min(left, rightLimit - font.width(text) - 8));
            }
            int maxW = Math.max(48, rightLimit - rowLeft);
            String txt = fit(font, text, maxW - 8);
            int pillW = Math.min(maxW, font.width(txt) + 8);
            gui.fill(rowLeft, rowY, rowLeft + pillW, rowY + 10, 0xCC0D1B22);
            gui.fill(rowLeft, rowY, rowLeft + 2, rowY + 10, row.color());
            if (row.progress() >= 0) {
                int extent = length(pillW - 2, row.progress());
                gui.fill(rowLeft + 2, rowY + 9, rowLeft + 2 + extent, rowY + 10, row.color());
            }
            gui.text(font, txt, rowLeft + 4, rowY + 1, row.color(), false);
            rowY += 12;
        }
        int controlY = layout.controlTop();
        for (var control : controls) {
            int maxW = Math.max(48, rightLimit - left);
            String txt = fit(font, control.getString(), maxW - 14);
            int pillW = Math.min(maxW, font.width(txt) + 16);
            gui.fill(left, controlY, left + pillW, controlY + 10, 0xDC3A2130);
            border(gui, left, controlY, pillW, 10, 0xCCDF7E8A);
            if (skin) CombatHudSkin.CONTROL.draw(gui, left + 2, controlY + 1, 8, 8);
            else gui.text(font, "!", left + 3, controlY + 1, AMBER, false);
            gui.text(font, txt, left + 12, controlY + 1, AMBER, false);
            controlY += 12;
        }
    }

    private static void drawHealth(GuiGraphicsExtractor gui, Font font, Snapshot state, int x, int right,
                                   int y, int h, boolean skin, boolean live) {
        int width = right - x;
        long nowMs = net.minecraft.util.Util.getMillis();
        boolean trailOn = Option.TRAIL.on();
        if (live) {
            SELF_HEALTH_MOTION.sample(state.health(), state.maxHealth(), state.shield(), nowMs);
        }
        int shakeX = live && trailOn && Option.ANIMATIONS.on()
                ? SELF_HEALTH_MOTION.shakeOffsetPx(nowMs, 2.0F) : 0;
        int bx = x + shakeX;
        int bRight = right + shakeX;
        boolean barSkin = HealthBarSkin.available();
        if (barSkin) HealthBarSkin.drawFrame(gui, HealthBarSkin.Frame.HUD_HP, bx, y, width, h, false);
        else if (skin) CombatHudSkin.HEALTH.track(gui, bx, y, width, h);
        else {
            gui.fill(bx, y, bRight, y + h, 0xFF0A1419);
            border(gui, bx, y, width, h, 0xFF3A4C4B);
        }

        int interior = width - 2;
        int innerX = bx + 1;
        int innerY = y + 1;
        int innerH = h - 2;
        float maxHp = Math.max(1.0F, state.maxHealth());
        float ratio = state.health() / maxHp;
        boolean lowHp = ratio < .30F;
        int filled = length(interior, state.health() / maxHp);
        int hpEnd = innerX + filled;
        float flash = live && trailOn ? SELF_HEALTH_MOTION.flashAlpha(nowMs) : 0.0F;
        if (live && trailOn) {
            float trailHp = SELF_HEALTH_MOTION.trailValue(state.health(), nowMs);
            int trailPx = length(interior, trailHp / maxHp);
            int trailEnd = Math.min(innerX + interior, innerX + trailPx);
            if (trailEnd > hpEnd) {
                HealthBarFx.drawDamageTrail(gui, innerX, innerY, innerH, hpEnd, trailEnd, flash, false);
            }
        }
        if (filled > 0) {
            if (barSkin) {
                HealthBarSkin.drawFill(gui, lowHp ? HealthBarSkin.Fill.LOW_HP : HealthBarSkin.Fill.SELF,
                        innerX, innerY, filled, innerH, false);
                if (filled > 2 && filled < interior && state.shield() <= 0) {
                    gui.fill(hpEnd - 1, innerY, hpEnd, innerY + innerH, 0x58FFF8E0);
                }
            } else {
                gui.fill(innerX, innerY, hpEnd, innerY + innerH, lowHp ? LIFE : 0xFF28B84E);
                gui.fill(innerX, innerY, hpEnd, innerY + 1, 0x48FFFFFF);
                gui.fill(innerX, innerY + innerH - 1, hpEnd, innerY + innerH, 0x44000000);
            }
            if (!lowHp && ratio <= .50F) {
                gui.fill(innerX, innerY, hpEnd, innerY + innerH, 0xE4EC9B27);
            } else if (lowHp && live && trailOn && motionAllowed()) {
                int alpha = (int) (58 + 46 * Math.cos(nowMs * .006));
                gui.fill(innerX, innerY, hpEnd, innerY + innerH, (alpha << 24) | 0xFFBB99);
            }
        }
        if (live && trailOn) {
            float healAlpha = SELF_HEALTH_MOTION.healAlpha(nowMs);
            if (healAlpha > 0.0F && SELF_HEALTH_MOTION.healedFrom() < state.health()) {
                int healX = innerX + length(interior, SELF_HEALTH_MOTION.healedFrom() / maxHp);
                HealthBarFx.drawHealPulse(gui, innerX, innerY, innerH, healX, hpEnd, healAlpha, false);
            }
        }
        if (live && state.character() == com.myriad.character.CharacterType.KEHENG) {
            int restore = com.myriad.client.ClientDataHolder.syncedCounter("g1_keheng_heal");
            int projected = Math.min(innerX + interior, hpEnd + length(interior, restore / maxHp));
            if (restore > 0 && projected > hpEnd) gui.fill(hpEnd, innerY, projected, innerY + innerH, 0xAA38E5CB);
        }
        long hp = (long) Math.ceil(state.health());
        long max = (long) Math.ceil(state.maxHealth());
        int shieldLeft = bRight;
        if (state.shield() > 0) {
            int shieldWidth = Math.min(interior - filled,
                    Math.max(1, length(interior, state.shield() / maxHp)));
            int shieldX = innerX + filled;
            if (shieldWidth > 0) {
                if (barSkin) {
                    HealthBarSkin.drawShield(gui, HealthBarSkin.Shield.GOLD, shieldX, innerY, shieldWidth, innerH, false);
                    gui.fill(shieldX, innerY, shieldX + 1, innerY + innerH, 0xCCFFF2C4);
                } else if (skin) CombatHudSkin.SHIELD.shield(gui, shieldX, innerY, shieldWidth, innerH);
                else {
                    gui.fill(shieldX, innerY, shieldX + shieldWidth, innerY + innerH, 0xFFC28E35);
                }
            }
            var shieldText = label("shield", (long) Math.ceil(state.shield()));
            shieldLeft = bRight - 3 - font.width(shieldText);
            gui.text(font, shieldText, shieldLeft, y + 1, AMBER);
        } else if (live && trailOn) {
            float shRem = SELF_HEALTH_MOTION.shieldBreakRemaining(nowMs);
            if (shRem > 0.0F) {
                float brokenPx = interior * (SELF_HEALTH_MOTION.brokenShield() / maxHp);
                HealthBarFx.drawShieldBreak(gui, innerY, innerH, hpEnd, innerX + interior, brokenPx, shRem);
            }
        }
        if (flash > 0.25F) {
            int rimA = Math.clamp(Math.round(135 * flash), 0, 160);
            gui.fill(bx, y, bRight, y + 1, (rimA << 24) | 0xFFF3D2);
        }
        String hpText = hp + " / " + max;
        int tx = bx + (width - font.width(hpText)) / 2;
        if (tx + font.width(hpText) + 3 > shieldLeft) {
            tx = Math.max(bx + 3, shieldLeft - font.width(hpText) - 3);
        }
        if (ratio > 0 && ratio < .15F && tx > bx + 12) {
            gui.text(font, "!", bx + 6, y + 1, AMBER);
        }
        gui.text(font, hpText, tx, y + 1, WHITE);
    }

    private static void drawManaOrHeat(GuiGraphicsExtractor gui, Font font, Snapshot state,
                                       int x, int right, int y, int h, boolean skin) {
        int width = right - x;
        var heat = state.character() == com.myriad.character.CharacterType.FENJUE ? CombatHudRoleStatus.furnace() : null;
        String text;
        if (heat != null) {
            var fill = heat.progress() >= 1 ? HealthBarSkin.Fill.OVERHEAT : HealthBarSkin.Fill.HEAT;
            track(gui, skin, CombatHudSkin.MANA, HealthBarSkin.Frame.HUD_MANA, fill,
                    x, y, width, h, heat.progress(), heat.color());
            int red = x + width / 2;
            gui.fill(red, y + 1, red + 1, y + 2, 0xCCFFDC91);
            gui.fill(red, y + h - 2, red + 1, y + h - 1, 0xCCFFDC91);
            text = heat.text().getString();
        } else {
            track(gui, skin, CombatHudSkin.MANA, HealthBarSkin.Frame.HUD_MANA, HealthBarSkin.Fill.MANA,
                    x, y, width, h,
                    state.unlimitedMana() ? 1F : state.mana() / (float) Math.max(1.0, state.maxMana()), MANA);
            text = state.unlimitedMana() ? label("mana_infinite").getString()
                    : AbilityFormulaText.amount(state.mana()) + " / " + Math.round(state.maxMana());
        }
        float textScale = 0.80F;
        String fitted = fit(font, text, Math.round((width - 6) / textScale));
        gui.pose().pushMatrix();
        gui.pose().translate(x + width * 0.5F, y + h * 0.5F - 0.5F);
        gui.pose().scale(textScale);
        gui.text(font, fitted, -font.width(fitted) / 2, -4, WHITE);
        gui.pose().popMatrix();
    }

    private static void drawAttackBox(GuiGraphicsExtractor gui, Font font, Snapshot state,
                                      int x, int y, int size, boolean skin) {
        var value = state.attack();
        String centerText = value.ready() ? label("ready").getString()
                : value.cooldownTicks() > 0 ? seconds(value.cooldownTicks()) : "—";
        if (state.character() == com.myriad.character.CharacterType.LUOXIA) {
            var player = CombatHudState.subject();
            var pose = player == null ? null : LuoxiaPoseClient.pose(player);
            boolean drawing = pose != null && pose.phase() == com.myriad.network.payload.LuoxiaBowPosePayload.Phase.DRAW;
            boolean sweet = drawing && pose.sweetSpot();
            boolean instant = !drawing && LuoxiaPoseClient.hasInstantSweetSpot(player);
            boolean releasable = drawing && pose.work() >= pose.minimum();
            boolean full = drawing && pose.skill() == 1 && pose.work() >= pose.maximum();
            boolean canDraw = value.ready() && (pose == null || pose.phase() == com.myriad.network.payload.LuoxiaBowPosePayload.Phase.CANCEL
                    || pose.phase() == com.myriad.network.payload.LuoxiaBowPosePayload.Phase.RELEASE);
            centerText = label(LuoxiaPoseClient.early() ? "bow_early" : sweet ? "bow_sweet"
                    : instant ? "bow_instant" : full ? "bow_full" : releasable ? "bow_loose"
                    : drawing ? "bow_drawing" : canDraw ? "bow_ready" : "bow_busy").getString();
            value = new CombatHudState.Attack(drawing ? pose.work() / pose.maximum() : instant ? 1F : 0,
                    canDraw || releasable || sweet || instant, 0);
        }
        gui.fill(x, y, x + size, y + size, 0xFF102027);
        int borderCol = value.ready() ? READY : 0xFF567074;
        border(gui, x, y, size, size, borderCol);
        // Inner vertical fill cue when recharging
        if (!value.ready() && value.progress() > 0F) {
            int fillH = Math.clamp(Math.round((size - 4) * value.progress()), 0, size - 4);
            gui.fill(x + 1, y + size - 3 - fillH, x + size - 1, y + size - 3, 0x3858A89A);
        } else if (value.ready()) {
            gui.fill(x + 1, y + 1, x + size - 1, y + size - 3, 0x2654D8A4);
        }
        // Bottom micro progress bar
        int barW = size - 4;
        gui.fill(x + 2, y + size - 3, x + size - 2, y + size - 1, 0xFF0A1418);
        int fillW = length(barW, value.progress());
        if (fillW > 0) {
            gui.fill(x + 2, y + size - 3, x + 2 + fillW, y + size - 1, value.ready() ? READY : ATTACK);
        }
        // Status / cooldown text
        String trimmed = fit(font, centerText, Math.round((size - 2) / 0.72F));
        float ts = font.width(trimmed) > size - 3 ? 0.72F : 0.85F;
        gui.pose().pushMatrix();
        gui.pose().translate(x + size * 0.5F, y + (size - 3) * 0.5F);
        gui.pose().scale(ts);
        gui.text(font, trimmed, -font.width(trimmed) / 2, -4, value.ready() ? READY : WHITE);
        gui.pose().popMatrix();
        var attackKey = Minecraft.getInstance().options.keyAttack;
        String key = attackKey.isUnbound() ? "—" : keyCap(font, attackKey.getTranslatedKeyMessage(), size);
        CombatHudTrim.drawCornerKeyTag(gui, font, x, y + size, key, value.ready());
    }

    private static void drawGoldBox(GuiGraphicsExtractor gui, Font font, Snapshot state,
                                    int x, int y, int w, int h, boolean skin) {
        gui.fill(x, y, x + w, y + h, 0xFF111E24);
        border(gui, x, y, w, h, 0xFF8B7344);
        if (skin) CombatHudSkin.GOLD.draw(gui, x + (w - 8) / 2, y + 2, 8, 8);
        String gold = Integer.toString(state.gold());
        float ts = font.width(gold) > w - 4 ? 0.75F : 0.85F;
        gui.pose().pushMatrix();
        gui.pose().translate(x + w * 0.5F, y + 15.5F);
        gui.pose().scale(ts);
        gui.text(font, gold, -font.width(gold) / 2, -4, AMBER);
        gui.pose().popMatrix();
        CombatHudTrim.drawCornerKeyTag(gui, font, x, y + h,
                fit(font, TacticalBeltOverlay.keyCap(Minecraft.getInstance().options.keyInventory), 15), false);
    }

    private static int effectiveCooldownTotal(Slot slot) {
        int base = Math.max(1, slot.skill().getCooldownTicks(Math.max(1, slot.rank())));
        var data = ClientDataHolder.get();
        if (data == null) return Math.max(base, slot.cooldownTicks());
        double haste = com.myriad.character.AttributeSpecializations.skillHaste(
                data.buffs().getOrDefault("g1_attribute_cooldown", 0),
                data.buffs().getOrDefault(com.myriad.character.AttributeSpecializations.COUNTER_PREFIX + "cooldown", 0));
        double reduction = ClientDataHolder.attrValue(
                com.myriad.registry.ModAttributes.COOLDOWN_REDUCTION.value().getDescriptionId());
        int effective = com.myriad.character.ability.AbilityRuntime.effectiveCooldownTicks(base, haste, reduction);
        return Math.max(1, Math.max(effective, slot.cooldownTicks()));
    }

    private static boolean motionAllowed() {
        return Option.ANIMATIONS.on() && !Option.FLASH_LIMIT.on()
                && !Minecraft.getInstance().options.hideLightningFlash().get();
    }

    private static boolean casting(Slot slot, Snapshot state) {
        return slot.status() != SkillStatus.LOCKED && !CombatHudSkillRules.showRecast(slot.status(), slot.recastTicks())
                && state.control().charge() > 0 && slot.skill().getId().equals(state.control().chargeSkill());
    }

    private static void drawSkillSlot(GuiGraphicsExtractor gui, Font font, Slot slot, int x, int y, int size,
                                      boolean passive, boolean skin, int pipY, Snapshot state, boolean learnableNow) {
        gui.fill(x, y, x + size, y + size, 0xFF142228);
        if (slot != null) SkillIcon.drawArtwork(gui, font, x + 2, y + 2, size - 4, slot.skill());
        boolean ultimate = slot != null && slot.skill().isUltimate();
        if (skin) (ultimate ? CombatHudSkin.ULTIMATE : CombatHudSkin.SKILL).frame9(gui, x, y, size, size);
        else border(gui, x, y, size, size, ultimate ? 0xFFD9B872 : (passive ? 0xFF9A8352 : 0xFF748A84));

        if (slot == null || slot.status() == SkillStatus.LOCKED) {
            gui.fill(x + 1, y + 1, x + size - 1, y + size - 1, 0xA80D151B);
            int lockSize = Math.min(12, size - 8);
            int lockOff = (size - lockSize) / 2;
            if (learnableNow) {
                gui.fill(x + lockOff, y + size / 2 - 1, x + lockOff + lockSize, y + size / 2 + 1, 0xFFFFDC88);
                gui.fill(x + size / 2 - 1, y + lockOff, x + size / 2 + 1, y + lockOff + lockSize, 0xFFFFDC88);
            } else if (skin) CombatHudSkin.LOCK.draw(gui, x + lockOff, y + lockOff, lockSize, lockSize);
            else {
                border(gui, x + size / 2 - 3, y + size / 2 - 4, 6, 6, TEXT_DIM);
                gui.fill(x + size / 2 - 4, y + size / 2, x + size / 2 + 4, y + size / 2 + 6, TEXT_DIM);
            }
        } else if (!passive && casting(slot, state)) {
            CombatHudTrim.badge(gui, font, CAST_TAG.getString(), x, y, size, 0xFF9FDEFF);
        } else if (slot.status() == SkillStatus.COOLDOWN) {
            int mask = size - 2;
            if (slot.skill().getId().startsWith("cendu_")) {
                int total = effectiveCooldownTotal(slot);
                mask = Math.clamp((int) Math.ceil((size - 2.0) * slot.cooldownTicks() / total), 1, size - 2);
            }
            gui.fill(x + 1, y + 1, x + size - 1, y + 1 + mask, 0xB409141C);
            centered(gui, font, seconds(slot.cooldownTicks()), x, y + (size - 8) / 2, size, AMBER);
        } else if (slot.status() == SkillStatus.NO_MANA) {
            gui.fill(x + 1, y + 1, x + size - 1, y + size - 1, 0xC40A2438);
            if (skin) CombatHudSkin.NO_MANA.draw(gui, x + (size - 8) / 2, y + (size - 8) / 2, 8, 8);
            else centered(gui, font, "MP", x, y + (size - 8) / 2, size, 0xFFB8EBFA);
        } else if (slot.status() == SkillStatus.UNAVAILABLE) {
            gui.fill(x + 1, y + 1, x + size - 1, y + size - 1, 0xA810171C);
            var control = state.control();
            if (!state.preparing() && slot.skill() instanceof AbilitySkill skill && !skill.canCastWhileControlled()
                    && (control.stun() > 0 || control.silence() > 0)) {
                Component tag = control.stun() > 0 ? STUN_TAG : SILENCE_TAG;
                CombatHudTrim.badge(gui, font, tag.getString(), x, y, size, 0xFFFFACAC);
            } else centered(gui, font, "—", x, y + (size - 8) / 2, size, TEXT_DIM);
        } else if (slot.status() == SkillStatus.READY) {
            int borderInset = ultimate ? 1 : 0;
            if (skin) CombatHudSkin.READY.frame9(gui, x + borderInset, y + borderInset,
                    size - 2 * borderInset, size - 2 * borderInset);
            else border(gui, x + borderInset, y + borderInset,
                    size - 2 * borderInset, size - 2 * borderInset, READY);
        }

        if (slot == null) return;
        drawRoleSlot(gui, slot, x, y, size);
        if (passive) return;

        if (CombatHudSkillRules.showRecast(slot.status(), slot.recastTicks())) {
            String time = slot.skill() instanceof AbilitySkill a && "huzuo".equals(a.role())
                    ? RECAST_TAG.getString() : seconds(slot.recastTicks());
            int tw = font.width(time) + 4;
            int rx = x + (size - tw) / 2;
            gui.fill(rx, y - 4, rx + tw, y + 4, 0xE8141E24);
            border(gui, rx, y - 4, tw, 8, AMBER);
            gui.pose().pushMatrix();
            gui.pose().translate(x + size * 0.5F, y);
            gui.pose().scale(0.75F);
            gui.text(font, time, -font.width(time) / 2, -4, AMBER, false);
            gui.pose().popMatrix();
        }

        if (slot.charges() >= 0) drawCharges(gui, font, slot, x, y, size);
        CombatHudTrim.drawCornerKeyTag(gui, font, x, y + size, keyCap(font, slot.binding(), size),
                slot.status() == SkillStatus.READY && !casting(slot, state));
        int maxRank = slot.skill() instanceof AbilitySkill a ? a.maxRank() : (ultimate ? 3 : 5);
        CombatHudTrim.drawRankPips(gui, x, pipY, size, slot.rank(), Math.clamp(maxRank, 1, 7));
    }

    private static void drawRoleSlot(GuiGraphicsExtractor gui, Slot slot, int x, int y, int size) {
        if (slot.skill().getId().startsWith("shuo_") && slot.status() != SkillStatus.LOCKED) {
            if (slot.cooldownTicks() > 0) {
                int fullCd = Math.max(1, slot.skill().getCooldownTicks(slot.rank()));
                int covered = Math.clamp((int) Math.ceil((size - 2) * slot.cooldownTicks() / (double) fullCd), 1, size - 2);
                gui.fill(x + 1, y + size - 1 - covered, x + size - 1, y + size - 1, 0x55222B4A);
            }
            if (ClientDataHolder.syncedCounter("g1_shuo_gauge") == 100 || ClientDataHolder.buffTicks("g1_shuo_ready") > 0)
                border(gui, x, y, size, size, 0xFFFFE7AB);
            if (ClientDataHolder.buffTicks("g1_shuo_followup") > 0) {
                int spark = x + 1 + (int) (Minecraft.getInstance().level.getGameTime() % Math.max(1, size - 5));
                gui.fill(spark, y, spark + 4, y + 2, 0xFFF4FAFF);
            }
        }
        if ("shuo_canyue".equals(slot.skill().getId())) {
            for (int stage = 0; stage <= 3; stage++) {
                if (ClientDataHolder.buffTicks("g1_shuo_moon_" + stage) <= 0) continue;
                for (int i = 0; i < 3; i++) {
                    int left = x + 3 + i * Math.max(5, (size - 8) / 3), top = y + size - 7;
                    int color = i < stage ? 0xFFFFE8A2 : 0xFF66646A;
                    gui.fill(left, top + 1, left + 1, top + 4, color);
                    gui.fill(left + 1, top + 3, left + 3, top + 5, color);
                    gui.fill(left + 3, top + 3, left + 5, top + 4, color);
                }
                break;
            }
        }
        CombatHudRoleStatus.drawSlotOverlay(gui, slot, x, y, size);
    }

    private static void drawCharges(GuiGraphicsExtractor gui, Font font, Slot slot, int x, int y, int size) {
        if (slot.chargeTotal() > 0 && slot.chargeRemaining() > 0) {
            float frac = 1F - slot.chargeRemaining() / (float) slot.chargeTotal();
            int bw = length(size - 4, frac);
            gui.fill(x + 2, y + 1, x + size - 2, y + 3, 0xCC060D12);
            gui.fill(x + 2, y + 1, x + 2 + bw, y + 3, 0xFFA2DCEF);
        }
        String ch = Integer.toString(slot.charges());
        int cw = font.width(ch);
        gui.fill(x + size - cw - 3, y + 1, x + size - 1, y + 9, 0xCC081218);
        gui.text(font, ch, x + size - cw - 2, y + 1, slot.charges() > 0 ? WHITE : TEXT_DIM, false);
    }

    /** Read the live binding at display time. Unassigned slots remain distinct in compact lists. */
    public static String skillCap(int slot) {
        if (slot < 0) return Component.translatable("hud.myriad.combat.tag_passive").getString();
        var binding = com.myriad.client.overlay.KeyHintOverlay.skills().get(slot).binding();
        if (binding.isUnbound()) return Component.translatable("hud.myriad.combat.slot", slot + 1).getString();
        return keyCap(Minecraft.getInstance().font, binding.getTranslatedKeyMessage(), 24);
    }

    static String keyCap(Font font, Component binding, int size) {
        if (binding.getContents() instanceof TranslatableContents key) {
            switch (key.getKey()) {
                case "key.mouse.left": return "M1";
                case "key.mouse.right": return "M2";
                case "key.mouse.middle": return "M3";
                case "key.mouse":
                    if (key.getArgs().length > 0 && key.getArgs()[0] instanceof Number button) return "M" + button;
                    break;
                case "key.keyboard.left.shift": return "LSft";
                case "key.keyboard.right.shift": return "RSft";
                case "key.keyboard.left.control": return "LCtl";
                case "key.keyboard.right.control": return "RCtl";
                case "key.keyboard.left.alt": return "LAlt";
                case "key.keyboard.right.alt": return "RAlt";
            }
        }
        return fit(font, binding.getString(), Math.min(30, Math.round((size - 4) / .65F)));
    }

    private static List<Component> controlRows(Snapshot state) {
        var rows = new ArrayList<Component>(2);
        var mc = Minecraft.getInstance();
        if (mc.level != null && mc.player != null && mc.player.isAlive()) {
            long now = mc.level.getGameTime();
            if (nightMarkLease > now && nightMarkEnd > now)
                rows.add(label("yingxiao_mark_victim", secondsWithUnit((int)(nightMarkEnd - now))));
        }
        if (state.control().stun() > 0) rows.add(label("stunned", secondsWithUnit(state.control().stun())));
        if (state.control().silence() > 0) rows.add(label("silenced", secondsWithUnit(state.control().silence())));
        return rows;
    }

    private static int length(int width, float fraction) {
        return Math.round(width * Math.clamp(fraction, 0F, 1F));
    }

    private static void track(GuiGraphicsExtractor gui, boolean skin, Slice track,
                              HealthBarSkin.Frame barFrame, HealthBarSkin.Fill barFill,
                              int x, int y, int w, int h, float fraction, int fill) {
        boolean barSkin = HealthBarSkin.available();
        if (barSkin) HealthBarSkin.drawFrame(gui, barFrame, x, y, w, h, false);
        else if (skin) track.track(gui, x, y, w, h);
        else gui.fill(x, y, x + w, y + h, 0xFF0E1920);
        int extent = length(w - 2, fraction);
        if (extent > 0) {
            if (barSkin && barFill != null) {
                HealthBarSkin.drawFill(gui, barFill, x + 1, y + 1, extent, h - 2, false);
            } else {
                gui.fill(x + 1, y + 1, x + 1 + extent, y + h - 1, fill);
            }
        }
    }

    static void border(GuiGraphicsExtractor gui, int x, int y, int w, int h, int color) {
        gui.fill(x, y, x + w, y + 1, color);
        gui.fill(x, y + h - 1, x + w, y + h, color);
        gui.fill(x, y + 1, x + 1, y + h - 1, color);
        gui.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    static void centered(GuiGraphicsExtractor gui, Font font, String text, int x, int y,
                                 int width, int color) {
        gui.text(font, text, x + (width - font.width(text)) / 2, y, color);
    }

    private static String fit(Font font, String text, int width) {
        if (font.width(text) <= width) return text;
        return font.plainSubstrByWidth(text, width - font.width("…")) + "…";
    }

    public static String seconds(int ticks) {
        return CombatHudSkillRules.cooldownText(ticks);
    }

    public static Component secondsWithUnit(int ticks) {
        return label("duration_tenths", seconds(ticks));
    }

    public static MutableComponent label(String key, Object... args) {
        return Component.translatable("hud.myriad.combat." + key, args);
    }
}
