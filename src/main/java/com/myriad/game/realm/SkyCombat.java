package com.myriad.game.realm;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModEntityTracker;
import com.myriad.game.arena.CloudforgeEvents;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.SkyEncounter.*;

/** Transient living hitboxes behind the public objective models. A vanilla type keeps normal
 * client picking and projectile geometry. No AI, loot, health rewards or saved duplicates. */
public final class SkyCombat extends Pig {
    private final SkyBattle battle;
    private final int node;
    private Vec3 fixed;
    private final Faction protectedTeam;

    private SkyCombat(SkyBattle battle,ServerLevel level,int node,Vec3 fixed,Faction team) {
        super(EntityTypes.PIG,level);
        this.battle=battle;
        this.node=node;
        this.fixed=fixed;
        this.protectedTeam=team;
        setNoAi(true);
        setSilent(true);
        setInvisible(true);
        setNoGravity(true);
        setPersistenceRequired();
        getAttribute(Attributes.SCALE).setBaseValue(node==3 ? 3 : 1.6);
        setPos(fixed);
    }

    int node() { return node; }
    // Vanilla refreshes mob invisibility when effects change. This collision proxy has no
    // visible vanilla form, even without an invisibility effect or after a purge.
    @Override public void setInvisible(boolean ignored) { super.setInvisible(true); }
    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean isPushable() { return false; }
    @Override public void push(Entity other) {}
    @Override public void push(double x,double y,double z) {}
    @Override protected void doPush(Entity other) {}
    // Only the carrier mesh is invisible. The rendered objective is a public lockable target.
    @Override public boolean isInvisibleTo(Player player) { return false; }
    @Override public boolean broadcastToPlayer(ServerPlayer player) {
        return GameManager.skyBattle()==battle && GameManager.get().hasCurrentQueueSeat(player)
                && super.broadcastToPlayer(player);
    }

    public boolean accepts(ServerPlayer player) {
        if (GameManager.skyBattle()!=battle || !isAlive() || player.level()!=level()
                || !CloudforgeEvents.live(player) || !position().equals(fixed)) return false;
        Faction team=GameManager.get().queueFaction(player.getUUID());
        return team!=null && team!=protectedTeam;
    }

    /** Called only after contact via the ordinary damage pipeline. Never accept a client node ID. */
    public void struckBy(ServerPlayer player) {
        // Disallow attacking through the temple floor or from the deserted court overhead,
        // even for area effects which normally have no direct target or line-of-sight check.
        if (accepts(player) && Math.abs(player.getY()-fixed.y)<=5 && player.hasLineOfSight(this))
            battle.struck(player,this);
    }

    static void sync(SkyBattle battle,ServerLevel level,Layout map,Snapshot state,Map<Integer,SkyCombat> bodies) {
        var city=state.cherry() ? null : SkyCity.active(level);
        var gardenFerry=state.cherry() ? SkyGarden.activeFerry(level) : null;
        var ferries=city!=null ? city.ferries()
                : gardenFerry!=null ? java.util.List.of(gardenFerry.ferry()) : java.util.List.<SkyShuttle>of();
        for (int i=0;i<=7;i++) {
            Vec3 at=switch (i) {
                case 0,1,2 -> state.phase()==Phase.RINGS && state.rings().get(i)>0 ? map.anchors().get(i) : null;
                case 3 -> state.phase()==Phase.WARDEN ? map.center() : null;
                case 4 -> state.phase()==Phase.FORTRESS ? map.site(state.site()) : null;
                case 5 -> state.phase()==Phase.FORTRESS ? map.deck(state.site()) : null;
                default -> {
                    int idx=i-6;
                    if (idx<ferries.size()) {
                        var ship=ferries.get(idx);
                        if (ship.state()==SkyShuttle.State.DOCKED || ship.state()==SkyShuttle.State.SAILING)
                            yield ship.world(new Vec3(0,1.4,0));
                    }
                    yield null;
                }
            };
            var old=bodies.get(i);
            if (at==null || !level.isLoaded(BlockPos.containing(at))) {
                if (old!=null) bodies.remove(i).discard();
            } else if (old==null || !old.isAlive()) {
                var target=new SkyCombat(battle,level,i,at,i==4 || i==5 ? state.team() : null);
                if (level.addFreshEntity(ModEntityTracker.markGenerated(target))) bodies.put(i,target);
                else target.discard();
            } else {
                if (i>=6) old.fixed=at;
                if (!old.position().equals(at)) old.setPos(at);
                old.setDeltaMovement(Vec3.ZERO);
            }
        }
    }
}
