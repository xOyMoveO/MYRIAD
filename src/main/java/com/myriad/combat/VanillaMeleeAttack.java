package com.myriad.combat;

import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.ModState;
import com.myriad.game.lane.VisionSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.resources.ResourceKey;
import java.util.UUID;
import java.util.WeakHashMap;

/** Vanilla handles picking, swing and immediate attack. Only validate game rules
 * and retain pre-reset strength for the existing mod-attribute damage pipeline. */
public final class VanillaMeleeAttack {
    public static final double MELEE_LATENCY_BUFFER = 0.45;

    public interface AttackRecoveryAccess {
        void myriad$resetAttackRecovery();
    }

    public static void resetAttackRecovery(ServerPlayer player) {
        if (player instanceof AttackRecoveryAccess access) {
            access.myriad$resetAttackRecovery();
        }
    }

    public static void restoreClientRecovery(net.minecraft.world.entity.player.Player player) {
        if (player instanceof AttackRecoveryAccess access) {
            access.myriad$resetAttackRecovery();
        }
    }

    private record Snapshot(UUID target,long tick,float strength){}
    private static final WeakHashMap<ServerPlayer,Snapshot> STRENGTH=new WeakHashMap<>();
    private record Pending(int dueTick, ResourceKey<Level> dimension, int slot, ItemStack weapon,
                           PlayerData ownerData, String role) {}
    private static final WeakHashMap<ServerPlayer, Pending> PENDING = new WeakHashMap<>();
    private VanillaMeleeAttack(){}
    /** Gameplay attack routing, independent of any custom animation system. */
    public static boolean usesVanilla(CharacterType role){
        return role != null && switch(role){
            case XUANCHEN, HANZE, QINGLUO, YUNSHENG, YIKE, LUOXIA, JIE, QINUO, HUZUO -> false;
            default -> true;
        };
    }

    private static boolean canAct(ServerPlayer player, PlayerData data) {
        if (!ModState.isActiveFor(player) || !usesVanilla(CharacterType.byId(data.getCharacterId()))
                || !com.myriad.game.training.TrainingGround.canFight(player) || !player.isAlive() || player.isSpectator()
                || !com.myriad.player.InitialLoadout.isInitialWeapon(player.getMainHandItem())) return false;
        InputFailure reason = null;
        if (data.getBuff("g1_stun") > 0) reason = InputFailure.STUN;
        else if (AbilityRuntime.channeling(player) || com.myriad.character.ability.SkillChargeSystem.active(player))
            reason = InputFailure.CHANNEL;
        else if (!BasicAttackSystem.canAttackNow(player, data)) reason = InputFailure.LINK;
        if (reason == null) return true;
        reason.send(player);
        return false;
    }

    private static boolean fullyRecovered(ServerPlayer player) {
        if (player.getAttackStrengthScale(.5f) >= 1) return true;
        InputFailure.RECOVERING.send(player);
        return false;
    }

    private static boolean canSubmitIntent(ServerPlayer player) {
        var weapon = player.getMainHandItem();
        return player.connection.hasClientLoaded() && !player.hasDisconnected() && !player.isRemoved()
                && player.getCamera() == player && player.containerMenu == player.inventoryMenu
                && !player.isUsingItem() && weapon.isItemEnabled(player.level().enabledFeatures())
                && !weapon.has(DataComponents.PIERCING_WEAPON) && !player.cannotAttackWithItem(weapon, 5)
                && canAct(player, PlayerDataProvider.get(player));
    }

    /** Rotation-only sync ahead of fieldless melee intents; MC 26.3 rejects a second position packet per tick. */
    public static net.minecraft.network.protocol.game.ServerboundMovePlayerPacket syncLookPacket(
            float yRot, float xRot, boolean onGround, boolean horizontalCollision) {
        return new net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.Rot(
                yRot, xRot, onGround, horizontalCollision);
    }

    static void whiff(ServerPlayer player) {
        if (VisionSystem.tactical(player) && !PENDING.containsKey(player)
                && canSubmitIntent(player) && fullyRecovered(player)) BasicAttackSystem.released(player);
    }

    /** Intent only: recompute the selection from authoritative player state. */
    public static void tryAssist(ServerPlayer player) {
        if (!BasicAttackAssist.enabled() || !canSubmitIntent(player) || !fullyRecovered(player)) return;
        LivingEntity target = MeleeAssistTargeting.find(player, living -> BasicAttackAssist.canAssist(player, living));
        strike(player, target);
    }

    /** Only the dedicated buffered intent receives grace. The target is never reserved. */
    public static void tryBuffered(ServerPlayer player) {
        tryBufferedAndReport(player);
    }

    public static boolean tryBufferedAndReport(ServerPlayer player) {
        if (PENDING.containsKey(player) || !canSubmitIntent(player)) return false;
        int neededTicks = 0;
        if (player.getAttackStrengthScale(.5f) < 1) {
            if (player.getAttackStrengthScale(1.5f) >= 1) neededTicks = 1;
            else if (player.getAttackStrengthScale(2.5f) >= 1) neededTicks = 2;
            else {
                InputFailure.RECOVERING.send(player);
                return false;
            }
        }
        LivingEntity target = MeleeAssistTargeting.buffered(player);
        if (target == null || neededTicks == 0) {
            return strikeAndReport(player, target);
        }
        var data = PlayerDataProvider.get(player);
        PENDING.put(player, new Pending(player.tickCount + neededTicks, player.level().dimension(),
                player.getInventory().getSelectedSlot(), player.getMainHandItem(), data, data.getCharacterId()));
        return true;
    }

    /**
     * Authoritative direct melee attack for clientless AI seats: re-picks along current look vector
     * and enforces the same load, border, weapon, range, line-of-sight, fog, and recovery rules as human clients.
     */
    public static boolean tryAuthoritativeMelee(ServerPlayer player) {
        if (!canSubmitIntent(player) || !fullyRecovered(player)) return false;
        LivingEntity target = MeleeAssistTargeting.buffered(player);
        if (target != null) {
            var weapon = player.getMainHandItem();
            if (!player.level().getWorldBorder().isWithinBounds(target.blockPosition())
                    || !player.isWithinAttackRange(weapon, target.getBoundingBox(), 3.0)) {
                InputFailure.ATTACK_TARGET.send(player);
                return false;
            }
        }
        return strikeAndReport(player, target);
    }

    /** Observe native recovery only after this player's next simulation step and accepted position. */
    public static void tickBuffered(ServerPlayer player) {
        var pending = PENDING.get(player);
        if (pending == null || player.tickCount < pending.dueTick()) return;
        PENDING.remove(player);
        var data = PlayerDataProvider.get(player);
        if (player.tickCount != pending.dueTick() || !player.level().dimension().equals(pending.dimension())
                || player.getInventory().getSelectedSlot() != pending.slot() || player.getMainHandItem() != pending.weapon()
                || data != pending.ownerData() || !pending.role().equals(data.getCharacterId())
                || !canSubmitIntent(player) || !fullyRecovered(player)) return;
        strike(player, MeleeAssistTargeting.buffered(player));
    }

    private static void strike(ServerPlayer player, LivingEntity target) {
        strikeAndReport(player, target);
    }

    private static boolean strikeAndReport(ServerPlayer player, LivingEntity target) {
        var weapon = player.getMainHandItem();
        // Fabric invokes AttackEntityCallback at Player.attack, including for this entry point.
        if (target == null) {
            if (com.myriad.character.skills.qinuo.OrbitDevices.melee(player)) return true;
            if (com.myriad.character.skills.rivet.RivetBarricades.tryMeleeHit(player)) return true;
            if (com.myriad.character.skills.yike.RefractionPrisms.tryMeleeHit(player)) return true;
            if (player.getAttackStrengthScale(.5f) >= 1) {
                com.myriad.network.payload.UiFeedbackPayload.restoreMeleeRecovery(player);
            }
            InputFailure.ATTACK_TARGET.send(player);
            return false;
        }
        player.resetLastActionTime();
        player.attack(target);
        if (player.getAttackStrengthScale(0) == 0) {
            player.swing(InteractionHand.MAIN_HAND, weapon.getAttackAnimation(), false);
            return true;
        }
        return false;
    }

    static boolean validTarget(ServerPlayer player, LivingEntity target) {
        return target.isAlive() && !com.myriad.character.skills.jie.JieState.hiddenFromLock(target) && target != player && SkillTargets.hostile(player, target)
                && !(target instanceof net.minecraft.world.entity.player.Player victim && (victim.isCreative() || victim.isSpectator()))
                && player.isWithinEntityInteractionRange(target, MELEE_LATENCY_BUFFER) && player.hasLineOfSight(target)
                && VisionSystem.canLock(player, target);
    }

    public static boolean canStrike(ServerPlayer player) {
        return canAct(player, PlayerDataProvider.get(player)) && fullyRecovered(player);
    }

    public static boolean prepare(ServerPlayer player,Entity raw){
        if(!canStrike(player))return false;
        if(!(raw instanceof LivingEntity target)||!validTarget(player, target)
                || com.myriad.character.skills.cendu.CenduRework.holdsSpear(player)
                    && !com.myriad.character.skills.cendu.TideRange.canBasicReach(player,target)){
            InputFailure.ATTACK_TARGET.send(player);
            return false;
        }
        PENDING.remove(player);
        var data=PlayerDataProvider.get(player);
        // Player.onAttack() resets strength BEFORE hurtOrSimulate in Minecraft 26.2.
        STRENGTH.put(player,new Snapshot(target.getUUID(),player.level().getGameTime(),player.getAttackStrengthScale(.5f)));
        BasicAttackSystem.released(player);
        com.myriad.character.skills.shuo.ShuoCombat.basic(player);
        com.myriad.character.skills.cendu.CenduAudio.swing(player);
        com.myriad.character.skills.sulan.SulanAudio.swing(player);
        com.myriad.character.skills.keheng.KehengBasic.swing(player);
        com.myriad.character.skills.yingxiao.NightBasicVisuals.swing(player);
        com.myriad.character.skills.tianxing.ThunderBasicVisuals.swing(player);
        com.myriad.character.skills.lingyuan.LingyuanHandCues.basic(player,data.getCharacterId(),target);
        com.myriad.character.ability.WarSpiritHandCues.basic(player,data.getCharacterId(),
                (int)Math.ceil(player.getCurrentItemAttackStrengthDelay()));
        return true;
    }
    public static float consumeStrength(ServerPlayer player,LivingEntity target){
        Snapshot snapshot=STRENGTH.remove(player);
        return snapshot!=null&&snapshot.tick==player.level().getGameTime()&&snapshot.target.equals(target.getUUID())
                ?snapshot.strength:player.getAttackStrengthScale(.5f);
    }
    /** Only fully charged clicks are accepted; successful attacks never use a weak multiplier. */
    public static float damageScale(float strength){
        return 1;
    }
    public static void clear(UUID player){STRENGTH.keySet().removeIf(p->p.getUUID().equals(player));
        PENDING.keySet().removeIf(p -> p.getUUID().equals(player));
        com.myriad.character.skills.yingxiao.NightBasicVisuals.clear(player);
        com.myriad.character.skills.tianxing.ThunderBasicVisuals.clear(player);}

    public static void cancelBuffered(ServerPlayer player) { PENDING.remove(player); }
}
