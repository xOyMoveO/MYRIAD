package com.myriad.game.realm;

import com.myriad.game.GameManager;
import com.myriad.game.arena.CloudforgeEvents;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** One airborne segment from a registered sky floor or launch. A damage tick, root or
 * slow alone cannot convert a misstep into a kill. Time is the sky battle clock. */
public final class SkyDescent {
    private static final class Flight {
        final ServerPlayer body;
        UUID forcedBy;
        long push;
        boolean left;
        Flight(ServerPlayer body) { this.body=body; }
    }

    private final Map<UUID,Flight> tracked=new HashMap<>();

    SkyDescent() {}

    void observe(ServerPlayer player, long now, boolean launched) {
        var id=player.getUUID();
        var current=tracked.get(id);
        if (current!=null && current.body!=player) {
            tracked.remove(id);
            current=null;
        }
        if (launched) {
            tracked.put(id,new Flight(player));
        } else if (player.onGround()) {
            var below=BlockPos.containing(player.position().add(0,-.05,0));
            if (!RealmTerrain.supports(player.level(),below)) {
                tracked.remove(id);
            } else if (current==null || current.left) {
                tracked.put(id,new Flight(player));
            } else if (now-current.push>3) current.forcedBy=null;
        } else if (current!=null) current.left=true;
    }

    /** Only call after the motion actually passed the skill's collision and immunity checks. */
    public static void displaced(ServerPlayer source,LivingEntity target) {
        var battle=GameManager.skyBattle();
        if (battle!=null && target instanceof ServerPlayer player) battle.displaced(source,player);
    }

    boolean force(ServerPlayer source,ServerPlayer victim,long now) {
        var f=tracked.get(victim.getUUID());
        if (f==null || f.body!=victim || source==victim || source.level()!=victim.level()
                || !CloudforgeEvents.live(source) || !CloudforgeEvents.live(victim)) return false;
        var gm=GameManager.get();
        if (gm.factionOf(source)==null || gm.factionOf(victim)==null || gm.factionOf(source)==gm.factionOf(victim)) return false;
        f.forcedBy=source.getUUID();
        f.push=now;
        return true;
    }

    ServerPlayer source(ServerPlayer victim,long now) {
        var f=tracked.get(victim.getUUID());
        if (f==null || f.body!=victim || f.forcedBy==null || now<f.push || now-f.push>80) return null;
        var gm=GameManager.get();
        var owner=gm.participantPlayer(f.forcedBy);
        return owner!=null && owner.level()==victim.level() && gm.hasCurrentQueueSeat(owner)
                && gm.factionOf(owner)!=gm.factionOf(victim) ? owner : null;
    }

    float amount(ServerPlayer player,long now,float amount,boolean tideProtected) {
        if (!(amount>0)) return amount;
        if (source(player,now)!=null) return amount;
        if (tideProtected) return 0f;
        var f=tracked.get(player.getUUID());
        if (f==null || f.body!=player) return amount;
        // Trial value. Keep ordinary falls nonlethal. Preserve lower vanilla or camp damage.
        return Math.min(amount,Math.min(player.getMaxHealth()*.10f,Math.max(0,player.getHealth()-1)));
    }

    void forget(UUID id) { tracked.remove(id); }
    void clear() { tracked.clear(); }
}
