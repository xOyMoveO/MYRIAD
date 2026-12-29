package com.myriad.client.hud;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.duel.DuelClient;
import com.myriad.client.overlay.ControlStatusOverlay;
import com.myriad.client.state.LobbyHudPolicy;
import com.myriad.client.state.YikeClientState;
import com.myriad.MyriadClient;
import com.myriad.character.CharacterType;
import com.myriad.character.Skill;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.yike.RainbowShell;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.network.payload.ControlStatusPayload;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.network.payload.YikeStatePayload;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import com.myriad.client.RespawnSpectatorView;
import net.minecraft.network.chat.Component;

/** The personal panel's view of the latest combat state. Casting and attacks remain server-owned. */
public final class CombatHudState {
    private static final List<KeyMapping> BINDINGS = List.of(MyriadClient.KEY_SKILL_Q,
            MyriadClient.KEY_SKILL_W, MyriadClient.KEY_SKILL_E, MyriadClient.KEY_SKILL_R);

    public enum SkillStatus { READY, COOLDOWN, NO_MANA, LOCKED, UNAVAILABLE, PASSIVE }

    public record Slot(int index, Skill skill, int rank, Component binding, SkillStatus status,
            int cooldownTicks, int recastTicks, int charges, int chargeRemaining, int chargeTotal) {}

    public record Attack(float progress, boolean ready, int cooldownTicks) {}

    public record Snapshot(CharacterType character, float health, float maxHealth, float shield, float mana,
            double maxMana, boolean unlimitedMana, int level, int xp, int xpToNext, boolean maxLevel,
            int gold, int skillPoints, List<Slot> activeSlots, Slot passive, Attack attack, boolean preparing,
            ControlStatusPayload control) {}

    private CombatHudState() {}

    public static boolean suppressesVanillaStatus() {
        // A pre-fight or paused duel still owns the HUD even while attack inputs are locked.
        return inDuel() || eligible(ClientDataHolder.currentPlayerSnapshot(Minecraft.getInstance()));
    }

    private static boolean inDuel() {
        var player = Minecraft.getInstance().player;
        var duel = DuelClient.view();
        return player != null && DuelClient.active() && !duel.spectating() && ClientDataHolder.modEnabled()
                && player.getUUID().equals(duel.self().id());
    }

    private static boolean eligible(PlayerDataPayload data) {
        return !LobbyHudPolicy.hidesCombatHud()
                && data != null && data.modEnabled() && (data.combatActive() || data.combatPreparing()
                        || inDuel() && DuelClient.view().self().hero().equals(data.characterId()))
                && FirstGroupSkills.active(data.characterId());
    }

    static Snapshot editorExample() {
        var slots = new ArrayList<Slot>();
        for (int i=0;i<4;i++) {
            var skill = FirstGroupSkills.node("tianxing",new int[]{2,3,4,6}[i]);
            slots.add(new Slot(i,skill,1,BINDINGS.get(i).getTranslatedKeyMessage(),
                    i==1 ? SkillStatus.COOLDOWN : SkillStatus.READY,i==1?46:0,0,-1,0,0));
        }
        var passive = new Slot(-1,FirstGroupSkills.node("tianxing",0),2,Component.empty(),SkillStatus.PASSIVE,0,0,-1,0,0);
        return new Snapshot(CharacterType.TIANXING,1510,2000,180,320,500,false,6,180,300,false,
                820,0,slots,passive,new Attack(.75f,false,5),false,ControlStatusPayload.empty());
    }

    static Player subject() {
        return RespawnSpectatorView.subject();
    }

    public static Snapshot current() {
        Minecraft mc = Minecraft.getInstance();
        var panel = RespawnSpectatorView.panel();
        Player player = subject();
        var data = panel == null ? ClientDataHolder.currentPlayerSnapshot(mc) : panel.hud();
        // Frozen seats may stop their combat heartbeat. Only the renderer can reuse that seat's
        // last same-world snapshot while fresh server phase packets explicitly keep it on hold.
        if (panel == null && data == null && DuelClient.holdingHud()) data = ClientDataHolder.appearanceSnapshot(mc);
        if (!eligible(data) || player == null || !player.isAlive() || player.isSpectator() || data.health() <= 0
                || data.maxHealth() <= 0 || data.buffs().getOrDefault("hero_respawn", 0) > 0) return null;

        double maxMana = data.attrs().getOrDefault(ModAttributes.MAX_MANA.value().getDescriptionId(), 0.0);
        var character = CharacterType.byId(data.characterId());
        // Missing attributes mean an incomplete snapshot. A reported zero only hides the resource row.
        if (!data.attrs().containsKey(ModAttributes.MAX_MANA.value().getDescriptionId())
                && character != CharacterType.FENJUE) return null;
        var control = panel == null ? ControlStatusOverlay.current()
                : panel.control().elapsed(mc.player.tickCount - RespawnSpectatorView.snapshotTick(0));
        var yike = character == CharacterType.YIKE ? YikeClientState.get(player.getId()) : null;
        boolean unlimitedMana = data.training() && data.noMana();

        var activeSlots = new ArrayList<Slot>(BINDINGS.size());
        for (int slot = 0; slot < BINDINGS.size(); slot++) {
            var skill = (AbilitySkill) FirstGroupSkills.resolve(character, slot, data.skillLevels());
            activeSlots.add(activeSlot(data, skill, yike, control, unlimitedMana));
        }
        var passive = CombatHudSkillRules.selectedPassive(data.characterId(), data.skillLevels());
        Slot passiveSlot = passive == null ? null : new Slot(BINDINGS.size(), passive, data.skillLevels().get(passive.getId()),
                Component.translatable("hud.myriad.combat.passive"), SkillStatus.PASSIVE, 0, 0, -1, 0, 0);
        return new Snapshot(character, data.health(), data.maxHealth(), data.shield(), data.mana(), maxMana,
                unlimitedMana, data.level(), data.xp(), data.xpToNext(), data.level() >= data.levelCap(), data.gold(), data.skillPoints(),
                List.copyOf(activeSlots), passiveSlot, attack(data, character, player, yike, control),
                data.combatPreparing() || DuelClient.phase("COUNTDOWN"), control);
    }

    private static Slot activeSlot(PlayerDataPayload data, AbilitySkill skill, YikeStatePayload yike,
            ControlStatusPayload control, boolean unlimitedMana) {
        int slot = skill.slot();
        int rank = data.skillLevels().getOrDefault(skill.getId(), 0);
        boolean artilleryShot = skill instanceof RainbowShell && yike != null && (yike.mode() == 1 || yike.mode() == 2);
        String chargeKey = "skill_charge_" + skill.getId();
        int charges = SkillChargeDisplay.chargeCount(skill, data.buffs());
        int chargeRemaining = ClientDataHolder.syncedRemainingTicks(data.buffs().getOrDefault(chargeKey + "_remaining", 0));
        int chargeTotal = data.buffs().getOrDefault(chargeKey + "_total", 0);
        int recastTicks = recastTicks(skill, yike, control);
        int cooldown = artilleryShot ? yike.nextShot() : CombatHudSkillRules.blockingCooldown(
                ClientDataHolder.cooldownTicks(slot), data.noCooldown(), recastTicks, charges, chargeRemaining);

        if ("huzuo".equals(skill.role())) {
            var view=com.myriad.client.state.TwinClient.view();
            if (view!=null && (view.recast() & (1<<slot))!=0) { cooldown=0; recastTicks=1; }
        }
        if ("qinuo".equals(skill.role())) {
            var view=com.myriad.client.state.QinuoClient.view();
            if (view!=null && view.mode()>0) {
                rank=Math.max(1,rank);
                cooldown=slot==0?view.q():slot==1?view.w():0;
                charges=slot==2 && view.mode()==3?view.boost():-1;
                recastTicks=0;
            } else if (view!=null && slot==1) charges=view.charges();
        }
        boolean inPhase = data.combatActive() && !DuelClient.paused()
                && (yike == null || yike.mode() != 3 || recastTicks > 0);
        boolean controlled = !skill.canCastWhileControlled() && (control.stun() > 0 || control.silence() > 0);
        controlled |= CombatHudSkillRules.furnaceBlocked(skill, data.buffs());
        boolean twin="huzuo".equals(skill.role());
        var pose=twin?com.myriad.client.state.TwinClient.view():null;
        boolean enough=pose==null ? CombatHudSkillRules.enoughMana(skill, rank, data.mana(), unlimitedMana, recastTicks)
                : unlimitedMana || recastTicks>0 || data.mana()>=com.myriad.character.skills.huzuo.TwinRules.cost(skill.index(),pose.body()==1);
        SkillStatus status = CombatHudSkillRules.status(CombatHudSkillRules.learned(skill, rank, data.training() && !twin),
                inPhase, cooldown, recastTicks, charges,
                enough,
                controlled);

        KeyMapping binding = BINDINGS.get(slot);
        Component key = binding.isUnbound()
                ? Component.translatable("hud.myriad.combat.slot", slot + 1) : binding.getTranslatedKeyMessage();
        return new Slot(slot, skill, rank, key, status, cooldown, recastTicks, charges, chargeRemaining, chargeTotal);
    }

    static int recastTicks(AbilitySkill skill, YikeStatePayload yike, ControlStatusPayload control) {
        if (skill.getId().equals("yinzhe_shisui")) return ClientDataHolder.buffTicks("yz_chain");
        if (skill.getId().equals("yinzhe_guxing")) return ClientDataHolder.buffTicks("yz_jump");
        if (skill.getId().equals("yinzhe_tuike")) return ClientDataHolder.buffTicks("yz_shell");
        if (skill.getId().equals("jie_gouyue")) return ClientDataHolder.buffTicks("jie_hook_recast");
        if (skill.getId().equals("jie_tanyue")) return ClientDataHolder.buffTicks("jie_hunt_recast");
        if (skill.getId().equals("jie_ruxi")) {
            int master=ClientDataHolder.buffTicks("jie_master");
            if (master>0 && ClientDataHolder.buffTicks("jie_used")==0) return master;
            return Math.max(0, ClientDataHolder.buffTicks("jie_rift") - (master>0 ? 4 : 8));
        }
        int ticks = SecondCastDisplay.remainingTicks(skill.getId());
        if (skill.getId().equals("keheng_suixing")) {
            return ClientDataHolder.buffTicks("g1_keheng_follow");
        }
        if (yike != null) {
            if (skill.slot() == CharacterType.SLOT_E && (yike.mode() == 1 || yike.mode() == 2)) {
                return yike.remaining();
            }
            if (skill.getId().equals("yike_prismatic_beam")) {
                return yike.mode() == 3 ? yike.remaining()
                        : skill.getId().equals(control.chargeSkill()) ? control.charge() : 0;
            }
        }
        return ticks;
    }

    private static Attack attack(PlayerDataPayload data, CharacterType character, Player player,
            YikeStatePayload yike, ControlStatusPayload control) {
        boolean melee = VanillaMeleeAttack.usesVanilla(character);
        int remaining = ClientDataHolder.basicAttackCooldownNow();
        float progress = 1.0F - Math.clamp(remaining / (float) Math.max(1, data.basicAttackCooldownMax()), 0, 1);
        if (melee && RespawnSpectatorView.panel() == null) {
            progress = player.getAttackStrengthScale(.5f);
            remaining = (int) Math.ceil((1.0F - progress) * player.getCurrentItemAttackStrengthDelay());
        }
        boolean ready = data.combatActive() && remaining <= 0 && data.placementType() == 0 && !data.channeling()
                && control.stun() == 0 && control.charge() == 0 && ClientDataHolder.buffTicks("g1_stun") == 0
                && ClientDataHolder.buffTicks("g1_shuo_sheathing") == 0
                && PlayerDataProvider.isInitialWeapon(player.getMainHandItem())
                && (yike == null || yike.mode() == 0 && yike.windup() < 0);
        return new Attack(progress, ready, remaining);
    }
}
