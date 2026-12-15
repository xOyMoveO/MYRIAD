package com.myriad.character.skills.rivet;

import com.myriad.character.ability.AbilitySkill;
import com.myriad.network.payload.RivetInputPayload;
import net.minecraft.server.level.ServerPlayer;

/** Candidate binding and source-owned lifecycle only. */
public final class RivetRework {
    private RivetRework() { }
    public static void handleInput(ServerPlayer player, RivetInputPayload payload) {
        if (player == null || payload == null) return;
        if (!"rivet".equals(com.myriad.player.PlayerDataProvider.get(player).getCharacterId())) return;
        switch (payload.action()) {
            case DEPLOY_W -> RivetInputBuffer.handleDeployW(player, payload.yawOffsetDeg());
            case RECLAIM_W -> RivetInputBuffer.handleReclaimW(player);
            case Q_CHARGE_START -> RivetInputBuffer.handleQStart(player);
            case Q_CHARGE_RELEASE -> RivetInputBuffer.handleQRelease(player);
            case BASIC_FOLLOWUP -> RivetInputBuffer.offerBasicFollowup(player);
        }
    }
    public static AbilitySkill bind(AbilitySkill.Definition definition) {
        return switch (definition.index()) {
            case 0 -> new StationArmor(definition);
            case 1 -> new BreachRhythm(definition);
            case 2 -> new ImpactHammer(definition);
            case 3 -> new TacticalAnchor(definition);
            case 4 -> new EmergencyStrut(definition);
            case 5 -> new TowCable(definition);
            case 6 -> new HoldProtocol(definition);
            case 7 -> new BreachCharge(definition);
            default -> throw new IllegalArgumentException("Invalid Rivet candidate");
        };
    }
    public static void tick(ServerPlayer player) {
        if (!"rivet".equals(com.myriad.player.PlayerDataProvider.get(player).getCharacterId())) return;
        RivetBarricades.tick(player);
        TacticalAnchor.tick(player);
        ImpactHammer.tick(player);
        BreachRhythm.tick(player);
        HoldProtocol.tick(player);
        EmergencyStrut.tick(player);
        RivetInertia.tick(player);
        RivetInputBuffer.tick(player);
    }
    public static void clear(ServerPlayer player) {
        RivetInputBuffer.clear(player);
        RivetBarricades.clear(player);
        TacticalAnchor.clear(player);
        ImpactHammer.clear(player);
        BreachRhythm.clear(player);
        com.myriad.player.PlayerDataProvider.get(player).setBuff("rivet_tow_cable_recast", 0);
        RivetInertia.clear(player);
        RivetPush.clear(player);
        StationArmor.clear(player);
        EmergencyStrut.clear(player);
        HoldProtocol.clear(player);
    }
}
