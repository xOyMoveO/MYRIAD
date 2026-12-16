package com.myriad.client.input;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.character.CharacterType;
import com.myriad.combat.MeleeAssistTargeting;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.arena.CherryRiftMonsterEntity;
import com.myriad.game.Faction;
import com.myriad.game.lane.LaneMinionEntity;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingGroundMap;
import com.myriad.network.NetworkSetup.MeleeAssistPayload;
import com.myriad.network.Packets;
import com.myriad.player.PlayerDataProvider;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.HitResult;

@Environment(EnvType.CLIENT)
public final class MeleeAssistInput {
    public enum ReticleLock { NONE, UNIT, HERO }

    private MeleeAssistInput() {}

    public static boolean isHeroOnlyHeld() {
        return ClientDataHolder.canFight() && com.myriad.MyriadClient.KEY_TARGET_HERO_ONLY.isDown();
    }

    private static boolean eligibleClientState(Minecraft mc) {
        var player = mc.player;
        if (player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null
                || mc.getCameraEntity() != player || !ClientDataHolder.canFight()
                || !VanillaMeleeAttack.usesVanilla(CharacterType.byId(ClientDataHolder.characterId()))
                || !player.isAlive() || player.isSpectator() || player.isHandsBusy() || player.isUsingItem()
                || ClientDataHolder.buffTicks("g1_shuo_sheathing") > 0) return false;
        var weapon = player.getMainHandItem();
        return PlayerDataProvider.isInitialWeapon(weapon) && weapon.isItemEnabled(mc.level.enabledFeatures())
                && !weapon.has(DataComponents.PIERCING_WEAPON) && !player.cannotAttackWithItem(weapon, 0);
    }

    private static boolean isEnemyTower(LivingEntity target) {
        if (!(target instanceof com.myriad.game.lane.DefenseTowerEntity)) return false;
        var name = target.getCustomName();
        var team = ClientDataHolder.faction();
        return team != null && name != null && name.getContents() instanceof TranslatableContents text
                && text.getArgs().length > 0 && text.getArgs()[0] instanceof net.minecraft.network.chat.Component faction
                && !faction.equals(team.displayName());
    }

    private static boolean isHeroLike(LivingEntity target) {
        if (target instanceof Player) return true;
        var name = target.getCustomName();
        return name != null && name.getContents() instanceof TranslatableContents text
                && text.getKey().equals("entity.myriad.jiaren");
    }

    private static boolean isDirectHostile(LocalPlayer player, LivingEntity target) {
        return target.isAlive() && !target.isSpectator()
                && !target.isInvisibleTo(player) && player.hasLineOfSight(target)
                && !(target instanceof Player hero && hero.isCreative())
                && (isEnemyTower(target) || visibleOpponent(player, target));
    }

    public static LivingEntity resolveTarget(Minecraft mc, boolean heroOnly) {
        if (!eligibleClientState(mc)) return null;
        var player = mc.player;
        if (mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit
                && hit.getEntity() instanceof LivingEntity direct
                && isDirectHostile(player, direct)
                && player.isWithinEntityInteractionRange(direct, 0)
                && (!heroOnly || isHeroLike(direct))) {
            return direct;
        }
        CharacterType role = CharacterType.byId(ClientDataHolder.characterId());
        boolean allowSweep = ClientPlayNetworking.canSend(MeleeAssistPayload.TYPE);
        return MeleeAssistTargeting.resolve(player, role,
                target -> isDirectHostile(player, target),
                target -> visibleOpponent(player, target),
                allowSweep, heroOnly, MeleeAssistInput::isHeroLike);
    }

    /** Intercept melee clicks that hit allies, miss into air, need hero-only pass-through, or need sweep assist. */
    public static boolean shouldIntercept(Minecraft mc) {
        if (!eligibleClientState(mc) || !ClientPlayNetworking.canSend(MeleeAssistPayload.TYPE)) return false;
        var player = mc.player;
        boolean heroOnly = isHeroOnlyHeld();
        if (mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit
                && hit.getEntity() instanceof LivingEntity direct
                && isDirectHostile(player, direct)
                && player.isWithinEntityInteractionRange(direct, 0)
                && (!heroOnly || isHeroLike(direct))) {
            return false;
        }
        if (mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.BLOCK) {
            return resolveTarget(mc, heroOnly) != null;
        }
        return true;
    }

    public static boolean shouldAssist(Minecraft mc) {
        return shouldIntercept(mc);
    }

    /** Exact vanilla selections can include structures; the unified resolver passes through allies first. */
    public static boolean hasAttackTarget(Minecraft mc) {
        return resolveTarget(mc, isHeroOnlyHeld()) != null;
    }

    public static ReticleLock previewLock(Minecraft mc) {
        LivingEntity target = resolveTarget(mc, isHeroOnlyHeld());
        if (target == null) return ReticleLock.NONE;
        return isHeroLike(target) ? ReticleLock.HERO : ReticleLock.UNIT;
    }

    private static boolean visibleOpponent(LocalPlayer player, LivingEntity target) {
        if (target.isInvisible() || target.isInvisibleTo(player)) return false;
        boolean practice = player.level().dimension().equals(TrainingGroundMap.KEY);
        if (practice && !TrainingGround.mayPreselectPracticeTarget(player, target)) return false;
        if (target instanceof Player) {
            return FogOfWarClient.shouldRenderPlayer(target.getId()) && (practice || !player.isAlliedTo(target));
        }
        if (target instanceof LaneMinionEntity minion) {
            return ClientDataHolder.faction() != (minion.style() < 3 ? Faction.GUARDIAN : Faction.DESTRUCTION);
        }
        if (target instanceof CherryRiftMonsterEntity) return true;
        var name = target.getCustomName();
        return name != null && name.getContents() instanceof TranslatableContents text
                && (text.getKey().equals("entity.myriad.jiaren") || text.getKey().startsWith("monster.myriad."));
    }

    public static void send(LocalPlayer player, boolean buffered, boolean heroOnly, boolean foundTarget) {
        // Keep the normal movement and hotbar state ahead of the intent packet.
        player.connection.send(new ServerboundSetCarriedItemPacket(player.getInventory().getSelectedSlot()));
        player.connection.send(new ServerboundMovePlayerPacket.Rot(player.getYRot(), player.getXRot(),
                player.onGround(), player.horizontalCollision));
        if (buffered) Packets.sendToServer(new com.myriad.network.NetworkSetup.BufferedMeleePayload(heroOnly));
        else Packets.sendToServer(new MeleeAssistPayload(heroOnly));
        if (foundTarget) player.resetAttackStrengthTicker();
        else VanillaMeleeAttack.applyMissRecovery(player);
        player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getAttackAnimation(), false);
    }
}
