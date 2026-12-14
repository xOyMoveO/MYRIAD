package com.myriad.client.hud;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.overlay.CharacterPortrait;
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
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;

public final class CombatHudOverlay {
    private static final int WHITE = 0xFFF6F0DF;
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

    public static void resetMotion() {
        SELF_HEALTH_MOTION.clear();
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
        Panel panel = activePanel(gui.guiWidth(), gui.guiHeight());
        if (panel == null) {
            if (LuoxiaPoseClient.early() && !Minecraft.getInstance().gui.hud.isHidden())
                gui.centeredText(font, label("bow_early"), gui.guiWidth() / 2, gui.guiHeight() / 2 + 20, AMBER);
            return null;
        }
        Layout layout = panel.layout();
        boolean skin = SkillIcon.hasResource(CombatHudSkin.PATH);
        gui.pose().pushMatrix();
        gui.pose().translate(layout.bounds().x(), layout.bounds().y());
        gui.pose().scale(layout.scale());
        drawPanel(gui, font, layout, panel.state(), panel.roleRows(), panel.controls(), skin, true);
        gui.pose().popMatrix();
        drawBlinkLanding(gui, panel.state());
        if("shuo".equals(ClientDataHolder.characterId())) drawEclipse(gui,font,layout.bounds());
        return layout;
    }

    private record Wound(int count,long end){}
    private static final java.util.Map<Integer,Wound> WOUNDS=new java.util.HashMap<>();
    private static final java.util.Map<Integer,Wound> CHAINS=new java.util.HashMap<>();
    public static void clearWounds(){WOUNDS.clear();CHAINS.clear();}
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
            String window=counter>0?"W "+seconds(counter):"R "+stage+"/3"+(moon>0?" ↑ "+seconds(moon):"");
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
        Panel panel = activePanel(width, height);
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
    }

    public static Layout preview(int width, int height) {
        var state = CombatHudState.current();
        return layout(width, height, HudLayoutConfig.state(HudLayoutConfig.Element.COMBAT), state,
                state == null ? 0 : CombatHudRoleStatus.rows(state).size(),
                state == null ? 0 : controlRows(state).size());
    }

    private static Layout layout(int width, int height, HudLayoutConfig.State config, Snapshot state,
                                 int roleRows, int controls) {
        // Leave the lower-left grip visible in a small viewport. Custom anchors always win.
        if(state!=null && state.character()==com.myriad.character.CharacterType.SHUO
                && config.x()==0 && config.y()==1 && width<560 && config.scale()==1){
            float scale=Math.clamp((width*.27f-CombatHudLayout.GAP)/CombatHudLayout.COMPACT_WIDTH,.54f,.8f);
            return CombatHudLayout.at(width,height,0,1,scale,roleRows,controls,hasCharges(state),hotbar(width,height));
        }
        return CombatHudLayout.at(width, height, config.x(), config.y(), config.scale(),
                roleRows, controls, hasCharges(state), hotbar(width, height));
    }

    private static boolean hasCharges(Snapshot state) {
        return state != null && state.activeSlots().stream().anyMatch(slot -> slot.charges() >= 0);
    }

    public static Bounds hotbar(int width, int height) {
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

    private static void drawPanel(GuiGraphicsExtractor gui, Font font, Layout layout, Snapshot state,
                                  List<CombatHudRoleStatus.Row> roleRows, List<Component> controls, boolean skin,
                                  boolean live) {
        int right = layout.width() - GAP;
        if (skin) CombatHudSkin.PANEL.frame(gui, layout.width(), layout.height());
        else {
            gui.fill(0, 0, layout.width(), layout.height(), 0xF0182429);
            border(gui, 0, 0, layout.width(), layout.height(), 0xFF65766E);
        }

        if (state.health() / state.maxHealth() < .25F) {
            if (skin) CombatHudSkin.LOW_HEALTH.frame(gui, layout.width(), layout.height());
            else border(gui, 0, 0, layout.width(), layout.height(), 0xFFCA6772);
        }

        int x = layout.contentX();
        var level = label("level", state.level());
        if (!layout.compact()) {
            gui.fill(GAP, GAP, 40, 40, 0xE3152026);
            if (!CharacterPortrait.draw(gui, state.character(), GAP + 2, GAP + 2, 30, 1)) {
                String name = Component.translatable("character.myriad." + state.character().getId()).getString();
                centered(gui, font, name.isEmpty() ? "?" : name.substring(0, 1), GAP, 19, 34, WHITE);
            }
            if (skin) CombatHudSkin.PORTRAIT.frame9(gui, GAP, GAP, 34, 34);
            else border(gui, GAP, GAP, 34, 34, 0xFFA99B7C);
            drawSkillPoints(gui, font, state.skillPoints(), 39, GAP + 1);
            if (skin) CombatHudSkin.LEVEL_PLATE.draw(gui, GAP, 41, 34, 11);
            centered(gui, font, level.getString(), GAP, 43, 34, WHITE);
        }

        drawHealth(gui, font, state, x, right, skin, live);
        var mana = state.unlimitedMana() ? label("mana_infinite")
                : label("mana", AbilityFormulaText.amount(state.mana()), Math.round(state.maxMana()));
        int levelX = right - font.width(level) - 2;
        int badgeRight = levelX - 3;
        int badgeWidth = state.skillPoints() > 0 ? font.width("+" + state.skillPoints()) + 4 : 0;
        int manaEnd = layout.compact() ? levelX - 4 - badgeWidth : right;
        boolean secondLine = layout.compact() && badgeWidth > 0 && font.width(mana) + 6 > manaEnd - x;
        if (secondLine) manaEnd = right;
        track(gui, skin, CombatHudSkin.MANA, HealthBarSkin.Frame.HUD_MANA, HealthBarSkin.Fill.MANA,
                x, 21, manaEnd - x, 12,
                state.unlimitedMana() ? 1F : state.mana() / (float)state.maxMana(), MANA);
        gui.text(font, mana, x + 3, 23, WHITE);
        if (layout.compact()) {
            int y = secondLine ? 33 : 21;
            gui.fill(levelX - 2, y, right, y + 11, 0xC51B3036);
            gui.text(font, level, levelX, y + 1, WHITE);
            drawSkillPoints(gui, font, state.skillPoints(), badgeRight, y);
        }

        for (int i = 0; i < 4; i++) {
            drawSlot(gui, font, state.activeSlots().get(i), x + i * SLOT_STEP, layout.skillY(), false, skin);
        }
        drawSlot(gui, font, state.passive(), x + 4 * SLOT_STEP, layout.skillY(), true, skin);
        if (!layout.compact()) {
            int sideX = x + 5 * SLOT_STEP + 1;
            if (skin) CombatHudSkin.GOLD.draw(gui, sideX, layout.skillY() + 1, 8, 8);
            int goldX = skin ? sideX + 9 : sideX;
            String gold = label("gold", state.gold()).getString();
            if (font.width(gold) > right - goldX) gold = Integer.toString(state.gold());
            gui.text(font, gold, goldX, layout.skillY() + 1, AMBER);
            drawAttack(gui, font, state, sideX, layout.skillY() + 11, right - sideX, false, skin);
        }

        int roleY = layout.roleTop();
        for (var row : roleRows) {
            if (row.progress() >= 0) {
                gui.fill(GAP, roleY, right, roleY + 10, 0xB91D2E36);
                int extent = length(right - GAP, row.progress());
                gui.fill(GAP, roleY + 9, GAP + extent, roleY + 10, row.color());
            }
            gui.text(font, fit(font, row.text().getString(), right - GAP - 4), GAP + 2, roleY, row.color());
            roleY += 11;
        }
        int controlY = layout.controlTop();
        for (var control : controls) {
            gui.fill(GAP, controlY, right, controlY + 10, 0xD23A2839);
            if (skin) CombatHudSkin.CONTROL.draw(gui, GAP + 1, controlY, 9, 9);
            else gui.text(font, "!", GAP + 3, controlY, AMBER);
            gui.text(font, control, GAP + 13, controlY, AMBER);
            controlY += 11;
        }
        if (layout.attackRow()) drawAttack(gui, font, state, GAP, layout.attackTop(), right - GAP, true, skin);
        drawXp(gui, font, state, layout, skin);
    }

    private static void drawSkillPoints(GuiGraphicsExtractor gui, Font font, int points, int right, int y) {
        if (points <= 0) return;
        String text = "+" + points;
        int left = right - font.width(text) - 4;
        gui.fill(left, y, right, y + 11, 0xFF183238);
        border(gui, left, y, right - left, 11, 0xFFD1B579);
        gui.text(font, text, left + 2, y + 1, 0xFFFFF2CB, false);
    }

    private static void drawHealth(GuiGraphicsExtractor gui, Font font, Snapshot state, int x, int right,
                                   boolean skin, boolean live) {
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
        if (barSkin) HealthBarSkin.drawFrame(gui, HealthBarSkin.Frame.HUD_HP, bx, GAP, width, 13, false);
        else if (skin) CombatHudSkin.HEALTH.track(gui, bx, GAP, width, 13);
        else gui.fill(bx, GAP, bRight, GAP + 13, 0xFF0E1920);

        int interior = width - 2;
        int innerX = bx + 1;
        int innerY = GAP + 1;
        int innerH = 11;
        float maxHp = Math.max(1.0F, state.maxHealth());
        boolean lowHp = state.health() / maxHp < 0.25F;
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
                HealthBarSkin.drawFill(gui, lowHp ? HealthBarSkin.Fill.LOW_HP : HealthBarSkin.Fill.HUD_LIFE,
                        innerX, innerY, filled, innerH, false);
                if (filled > 2 && filled < interior && state.shield() <= 0) {
                    gui.fill(hpEnd - 1, innerY, hpEnd, innerY + innerH, 0x48FFF4DC);
                }
            } else {
                gui.fill(innerX, innerY, hpEnd, innerY + innerH, LIFE);
                gui.fill(innerX, innerY, hpEnd, innerY + 1, 0x44FFFFFF);
                gui.fill(innerX, innerY + innerH - 1, hpEnd, innerY + innerH, 0x44000000);
            }
        }
        if (live && trailOn) {
            float healAlpha = SELF_HEALTH_MOTION.healAlpha(nowMs);
            if (healAlpha > 0.0F && SELF_HEALTH_MOTION.healedFrom() < state.health()) {
                int healX = innerX + length(interior, SELF_HEALTH_MOTION.healedFrom() / maxHp);
                HealthBarFx.drawHealPulse(gui, innerX, innerY, innerH, healX, hpEnd, healAlpha, false);
            }
        }
        long hp = (long)Math.ceil(state.health());
        long max = (long)Math.ceil(state.maxHealth());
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
                    for (int row = 0; row < innerH; row++) {
                        for (int col = Math.floorMod(-row, 5); col < shieldWidth; col += 5) {
                            gui.fill(shieldX + col, innerY + row, shieldX + col + 1, innerY + 1 + row, 0xFFEAC775);
                        }
                    }
                }
            }
            var value = label("shield", (long)Math.ceil(state.shield()));
            shieldLeft = bRight - 3 - font.width(value);
            gui.text(font, value, shieldLeft, GAP + 3, AMBER);
        } else if (live && trailOn) {
            float shRem = SELF_HEALTH_MOTION.shieldBreakRemaining(nowMs);
            if (shRem > 0.0F) {
                float brokenPx = interior * (SELF_HEALTH_MOTION.brokenShield() / maxHp);
                HealthBarFx.drawShieldBreak(gui, innerY, innerH, hpEnd, innerX + interior, brokenPx, shRem);
            }
        }
        if (flash > 0.25F) {
            int rimA = Math.clamp(Math.round(135 * flash), 0, 160);
            gui.fill(bx, GAP, bRight, GAP + 1, (rimA << 24) | 0xFFF3D2);
        }
        var value = label("health", hp, max);
        if (bx + 3 + font.width(value) + 4 > shieldLeft) value = Component.literal(hp + " / " + max);
        gui.text(font, value, bx + 3, GAP + 3, WHITE);
    }

    private static void drawXp(GuiGraphicsExtractor gui, Font font, Snapshot state, Layout layout, boolean skin) {
        int x = GAP;
        int width = layout.width() - 2 * GAP;
        int y = layout.xpTop();
        if (state.maxLevel()) {
            var text = label("max_level");
            int textEnd = x + font.width(text) + 5;
            gui.text(font, text, x, y, 0xFFE3D1FA);
            width -= textEnd - x;
            x = textEnd;
        }
        track(gui, skin, CombatHudSkin.XP, HealthBarSkin.Frame.MICRO, HealthBarSkin.Fill.XP,
                x, y + (state.maxLevel() ? 3 : 0), width, 3,
                state.maxLevel() ? 1F : state.xp() / (float)Math.max(1, state.xpToNext()), XP);
    }

    private static void drawAttack(GuiGraphicsExtractor gui, Font font, Snapshot state, int x, int y,
                                   int width, boolean wide, boolean skin) {
        var value = state.attack();
        var title = label("attack");
        String reported = value.ready() ? label("ready").getString()
                : value.cooldownTicks() > 0 ? secondsWithUnit(value.cooldownTicks()).getString() : "—";
        if (state.character() == com.myriad.character.CharacterType.LUOXIA) {
            var player = net.minecraft.client.Minecraft.getInstance().player;
            var pose = player == null ? null : LuoxiaPoseClient.pose(player);
            boolean drawing = pose != null && pose.phase() == com.myriad.network.payload.LuoxiaBowPosePayload.Phase.DRAW;
            boolean sweet = drawing && pose.sweetSpot();
            boolean instant = !drawing && LuoxiaPoseClient.hasInstantSweetSpot(player);
            boolean releasable = drawing && pose.work() >= pose.minimum();
            boolean full = drawing && pose.skill() == 1 && pose.work() >= pose.maximum();
            boolean canDraw = value.ready() && (pose == null || pose.phase() == com.myriad.network.payload.LuoxiaBowPosePayload.Phase.CANCEL
                    || pose.phase() == com.myriad.network.payload.LuoxiaBowPosePayload.Phase.RELEASE);
            reported = label(LuoxiaPoseClient.early() ? "bow_early" : sweet ? "bow_sweet"
                    : instant ? "bow_instant" : full ? "bow_full" : releasable ? "bow_loose"
                    : drawing ? "bow_drawing" : canDraw ? "bow_ready" : "bow_busy").getString();
            value = new CombatHudState.Attack(drawing ? pose.work()/pose.maximum() : instant ? 1F : 0,
                    canDraw || releasable || sweet || instant, 0);
        }
        gui.text(font, title, x + 2, y, WHITE);
        int valueY = wide ? y : y + 10;
        int color = value.ready() ? READY : value.cooldownTicks() > 0 ? WHITE : TEXT_DIM;
        gui.text(font, reported, wide ? x + width - font.width(reported) - 2 : x + 2, valueY, color);
        int trackWidth = wide ? width : width - 2;
        HealthBarSkin.Fill atkFill = value.ready() ? HealthBarSkin.Fill.ATTACK_READY
                : value.cooldownTicks() > 0 ? HealthBarSkin.Fill.ATTACK : null;
        track(gui, skin, CombatHudSkin.ATTACK, HealthBarSkin.Frame.SLIM_RES, atkFill,
                x, valueY + 10, trackWidth, 4, value.progress(),
                value.ready() ? READY : value.cooldownTicks() > 0 ? ATTACK : 0xFF5A686D);
    }

    private static void drawSlot(GuiGraphicsExtractor gui, Font font, Slot slot, int x, int y,
                                 boolean passive, boolean skin) {
        gui.fill(x, y, x + SLOT, y + SLOT, 0xFF1B2A30);
        if (slot != null) SkillIcon.drawArtwork(gui, font, x + 2, y + 2, SLOT - 4, slot.skill());
        boolean ultimate = slot != null && slot.skill().isUltimate();
        if (skin) (ultimate ? CombatHudSkin.ULTIMATE : CombatHudSkin.SKILL).frame9(gui, x, y, SLOT, SLOT);
        else border(gui, x, y, SLOT, SLOT, ultimate ? 0xFFD4B781 : 0xFF768780);

        if (slot == null || slot.status() == SkillStatus.LOCKED) {
            gui.fill(x + 1, y + 1, x + SLOT - 1, y + SLOT - 1, 0xA810171C);
            if (skin) CombatHudSkin.LOCK.draw(gui, x + 6, y + 6, 14, 14);
            else {
                border(gui, x + 10, y + 6, 6, 7, TEXT_DIM);
                gui.fill(x + 8, y + 11, x + 18, y + 20, TEXT_DIM);
                gui.fill(x + 12, y + 13, x + 14, y + 17, 0xFF19272E);
            }
        } else if (slot.status() == SkillStatus.COOLDOWN) {
            gui.fill(x + 1, y + 1, x + SLOT - 1, y + SLOT - 1, 0xA80A141C);
            centered(gui, font, seconds(slot.cooldownTicks()), x, y + 9, SLOT, AMBER);
        } else if (slot.status() == SkillStatus.NO_MANA) {
            gui.fill(x + 1, y + 1, x + SLOT - 1, y + SLOT - 1, 0xBE0A2334);
            String text = label("no_mana").getString();
            var lines = font.split(Component.literal(text), SLOT - 2);
            boolean singleLine = lines.size() == 1;
            if (singleLine && skin) CombatHudSkin.NO_MANA.draw(gui, x + 9, y + 3, 8, 8);
            int lineY = y + (singleLine ? skin ? 14 : 9 : 4);
            for (var line : lines) {
                if (lineY + 8 > y + SLOT) break;
                gui.text(font, line, x + (SLOT - font.width(line)) / 2, lineY, 0xFFB8EBFA);
                lineY += 9;
            }
        } else if (slot.status() == SkillStatus.UNAVAILABLE) {
            gui.fill(x + 1, y + 1, x + SLOT - 1, y + SLOT - 1, 0xA810171C);
            centered(gui, font, "—", x, y + 9, SLOT, TEXT_DIM);
        } else if (slot.status() == SkillStatus.READY) {
            int borderInset = ultimate ? 1 : 0;
            if (skin) CombatHudSkin.READY.frame9(gui, x + borderInset, y + borderInset,
                    SLOT - 2 * borderInset, SLOT - 2 * borderInset);
            else border(gui, x + borderInset, y + borderInset,
                    SLOT - 2 * borderInset, SLOT - 2 * borderInset, READY);
        }

        if(slot!=null&&slot.skill().getId().startsWith("shuo_")&&slot.status()!=SkillStatus.LOCKED){
            if(slot.cooldownTicks()>0){
                int full=Math.max(1,slot.skill().getCooldownTicks(slot.rank()));
                int covered=Math.clamp((int)Math.ceil((SLOT-2)*slot.cooldownTicks()/(double)full),1,SLOT-2);
                gui.fill(x+1,y+SLOT-1-covered,x+SLOT-1,y+SLOT-1,0x55222B4A);
            }
            if(ClientDataHolder.syncedCounter("g1_shuo_gauge")==100||ClientDataHolder.buffTicks("g1_shuo_ready")>0)
                border(gui,x,y,SLOT,SLOT,0xFFFFE7AB);
            if(ClientDataHolder.buffTicks("g1_shuo_followup")>0){
                int spark=x+1+(int)(Minecraft.getInstance().level.getGameTime()%(SLOT-5));
                gui.fill(spark,y,spark+4,y+2,0xFFF4FAFF);
            }
        }
        if (slot != null && "shuo_canyue".equals(slot.skill().getId())) {
            for (int stage = 0; stage <= 3; stage++) {
                if (ClientDataHolder.buffTicks("g1_shuo_moon_" + stage) <= 0) continue;
                for (int i = 0; i < 3; i++) {
                    int left = x + 4 + i * 7, top = y + SLOT - 7;
                    int color = i < stage ? 0xFFFFE8A2 : 0xFF66646A;
                    gui.fill(left, top+1, left+1, top+4, color);
                    gui.fill(left+1, top+3, left+3, top+5, color);
                    gui.fill(left+3, top+3, left+5, top+4, color);
                }
                break;
            }
        }
        if (slot != null && slot.skill().getId().startsWith("rivet_")) {
            drawRivetSlotState(gui, slot, x, y);
        }
        if (slot != null && slot.recastTicks() > 0) {
            String time = seconds(slot.recastTicks());
            int labelWidth = font.width(time);
            int markSize = 8;
            int reX = x + (SLOT - labelWidth - markSize - 1) / 2;
            if (skin) CombatHudSkin.RECAST.draw(gui, reX, y - 10, markSize, markSize);
            else gui.text(font, label("recast"), reX, y - 10, AMBER);
            gui.text(font, time, reX + markSize + 1, y - 10, AMBER);
        } else if (slot != null && slot.rank() > 0) {
            centered(gui, font, Integer.toString(slot.rank()), x, y - 10, SLOT, TEXT_DIM);
        }

        if (passive) {
            // Passive is a read-only label, independent of every key binding.
            centered(gui, font, label("passive").getString(), x - SLOT_GAP / 2, y + SLOT + 2,
                    SLOT_STEP + 4, TEXT_DIM);
        } else {
            centered(gui, font, fit(font, slot.binding().getString(), SLOT_STEP - 1), x - SLOT_GAP / 2,
                    y + SLOT + 2, SLOT_STEP, WHITE);
        }
        if (slot != null && slot.charges() >= 0) drawCharges(gui, font, slot, x, y + SLOT + 12, skin);
    }

    private static void drawRivetSlotState(GuiGraphicsExtractor gui, Slot slot, int x, int y) {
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
                    int fill = Math.max(2, Math.round((SLOT - 4) * Math.clamp(qCharge / 100f, 0f, 1f)));
                    gui.fill(x + 2, y + SLOT - 4, x + 2 + fill, y + SLOT - 2, 0xFFFFB24A);
                } else if (tier > 0) {
                    for (int i = 0; i < 3; i++) {
                        int left = x + 4 + i * 7;
                        gui.fill(left, y + SLOT - 5, left + 5, y + SLOT - 2, i < tier ? 0xFFFFC862 : 0xFF43535A);
                    }
                }
                if (crush) {
                    gui.fill(x + SLOT - 6, y + 2, x + SLOT - 2, y + 6, 0xFFFF8833);
                }
            }
            case "rivet_tactical_anchor" -> {
                int reclaim = buffs.getOrDefault("g1_rivet_reclaim", 0);
                boolean barricade = ClientDataHolder.syncedCounter("g1_rivet_barricade") > 0;
                if (reclaim > 0) {
                    int fill = Math.max(2, Math.round((SLOT - 4) * Math.clamp(1f - reclaim / 7f, 0f, 1f)));
                    gui.fill(x + 2, y + SLOT - 4, x + 2 + fill, y + SLOT - 2, 0xFF70D8E0);
                } else if (anchorActive && barricade) {
                    int hp = Math.clamp(3 - ClientDataHolder.syncedCounter("g1_rivet_barricade_hits"), 0, 3);
                    for (int i = 0; i < 3; i++) {
                        int left = x + 4 + i * 7;
                        int c = i < hp ? (hp == 1 ? 0xFFE74732 : 0xFFEBAF4C) : 0xFF3E4A50;
                        gui.fill(left, y + SLOT - 5, left + 5, y + SLOT - 2, c);
                    }
                } else if (anchorActive) {
                    int recovery = buffs.getOrDefault("g1_rivet_anchor_recovery", 0);
                    gui.fill(x + 2, y + 2, x + 6, y + 6, recovery > 0 ? 0xFFEBAF4C : 0xFF70D8E0);
                }
            }
            case "rivet_emergency_strut" -> {
                boolean near = holdInZone || (anchorActive && anchorDist > 0 && anchorDist <= 40);
                if (near) {
                    gui.fill(x + SLOT - 6, y + 2, x + SLOT - 2, y + 6, 0xFF70D8E0);
                }
                if (crush) {
                    gui.fill(x + 2, y + SLOT - 4, x + SLOT - 2, y + SLOT - 2, 0xFFFF9A3C);
                }
            }
            case "rivet_tow_cable" -> {
                boolean towing = ClientDataHolder.syncedCounter("g1_rivet_towing") > 0 || slot.recastTicks() > 0;
                if (towing) {
                    border(gui, x + 1, y + 1, SLOT - 2, SLOT - 2, 0xFFEBAF4C);
                    gui.fill(x + 2, y + SLOT - 4, x + SLOT - 2, y + SLOT - 2, 0xFFEBAF4C);
                } else {
                    boolean reachable = anchorActive && anchorDist > 0 && anchorDist <= 150;
                    gui.fill(x + SLOT - 6, y + 2, x + SLOT - 2, y + 6, reachable ? 0xFF70D8E0 : 0xFF8C4C4C);
                }
            }
            case "rivet_hold_protocol" -> {
                if (holdTicks > 0) {
                    int fill = Math.max(2, Math.round((SLOT - 4) * Math.clamp(holdTicks / 120f, 0f, 1f)));
                    gui.fill(x + 2, y + SLOT - 4, x + 2 + fill, y + SLOT - 2, holdTicks <= 40 ? 0xFFE74732 : 0xFF70D8E0);
                } else {
                    boolean ready = anchorActive && anchorDist > 0 && anchorDist <= 100;
                    gui.fill(x + SLOT - 6, y + 2, x + SLOT - 2, y + 6, ready ? 0xFF70D8E0 : 0xFF6B777D);
                }
            }
            case "rivet_breach_charge" -> {
                if (tier > 0) {
                    for (int i = 0; i < 3; i++) {
                        int left = x + 4 + i * 7;
                        gui.fill(left, y + SLOT - 5, left + 5, y + SLOT - 2, i < tier ? 0xFFFFC862 : 0xFF43535A);
                    }
                }
                if (crush) {
                    gui.fill(x + SLOT - 6, y + 2, x + SLOT - 2, y + 6, 0xFFFF8833);
                }
            }
            default -> {}
        }
    }

    private static void drawCharges(GuiGraphicsExtractor gui, Font font, Slot slot, int x, int y, boolean skin) {
        int center = x + SLOT / 2;
        float fraction = slot.chargeTotal() <= 0 ? 1F : 1F - slot.chargeRemaining() / (float)slot.chargeTotal();
        int filled = length(RING_X.length, fraction);
        for (int point = 0; point < RING_X.length; point++) {
            int dotX = center + RING_X[point];
            int dotY = y + 7 + RING_Y[point];
            gui.fill(dotX, dotY, dotX + 1, dotY + 1, point < filled ? 0xFFA2DCEF : 0xFF475C63);
        }
        if (skin) CombatHudSkin.CHARGE.draw(gui, center + 8, y + 3, 8, 8);
        centered(gui, font, Integer.toString(slot.charges()), x, y + 3, SLOT,
                slot.charges() > 0 ? WHITE : TEXT_DIM);
    }

    private static List<Component> controlRows(Snapshot state) {
        var rows = new ArrayList<Component>(2);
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

    private static void border(GuiGraphicsExtractor gui, int x, int y, int w, int h, int color) {
        gui.fill(x, y, x + w, y + 1, color);
        gui.fill(x, y + h - 1, x + w, y + h, color);
        gui.fill(x, y + 1, x + 1, y + h - 1, color);
        gui.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    private static void centered(GuiGraphicsExtractor gui, Font font, String text, int x, int y,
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
