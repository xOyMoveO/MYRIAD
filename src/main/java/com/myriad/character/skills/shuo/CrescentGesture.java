package com.myriad.character.skills.shuo;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.FirstGroupSkills;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import com.myriad.network.payload.CrescentInputPayload.Edge;

/** The accepted recast captures its own press. A later edge cannot change that cut. */
public final class CrescentGesture {
    private static final WeakHashMap<ServerPlayer, CrescentGesture> latest = new WeakHashMap<>();
    // A buffered third press must not steal the delayed release edge of the second.
    private static final WeakHashMap<ServerPlayer,CrescentGesture> prepared = new WeakHashMap<>();
    private final int sequence;
    private final long pressed;
    private Edge intent = Edge.PRESS;
    private static final WeakHashMap<ServerPlayer,CrescentGesture> waiting = new WeakHashMap<>();
    private boolean accepting;

    private CrescentGesture(int sequence, long pressed) {
        this.sequence = sequence;
        this.pressed = pressed;
    }
    public static void input(ServerPlayer player, int sequence, Edge edge) {
        var prior = latest.get(player);
        long now = DuelClock.now(player);
        if (edge != Edge.PRESS) {
            var active=prepared.get(player);
            var match=active!=null && active.sequence==sequence?active:prior;
            if(match!=null && match.sequence==sequence && match.intent==Edge.PRESS)match.intent=edge;
            return;
        }
        var data = PlayerDataProvider.get(player);
        if (sequence <= 0 || prior != null && sequence <= prior.sequence || !"shuo".equals(data.getCharacterId())
                || !(FirstGroupSkills.resolve(CharacterType.SHUO, CharacterType.SLOT_R, data.getSkillLevels()) instanceof CanYueSkill)) return;
        var press = new CrescentGesture(sequence, now);
        latest.put(player, press);
        press.cast(player);
    }
    void cast(ServerPlayer player) {
        var current = latest.put(player, this);
        accepting = true;
        try { SkillSystem.cast(player, CharacterType.SLOT_R); }
        finally { accepting = false; latest.put(player, current); }
    }
    static CrescentGesture accepted(ServerPlayer player) {
        var press = latest.get(player);
        return press != null && press.accepting ? press : null;
    }
    static CrescentGesture prepare(ServerPlayer player) {
        var press=accepted(player);
        if(press!=null)prepared.put(player,press);
        return press;
    }
    static void cancel(ServerPlayer player) {
        prepared.remove(player);
        waiting.remove(player);
    }
    static boolean waiting(ServerPlayer player) {return waiting.containsKey(player);}
    void decide(AbilityRuntime.Cast cut, Consumer<Boolean> release) {
        if(intent!=Edge.PRESS){prepared.remove(cut.player);release.accept(intent==Edge.HOLD && cut.now()-pressed>=3);return;}
        // Only an outstanding edge can delay a prepared cut. Do not infer a long press
        // from packet silence or start a second windup when the gesture finally arrives.
        waiting.put(cut.player,this);
        cut.whileActive(6,age->{
            if(waiting.get(cut.player)!=this)return false;
            if(AbilityRuntime.controlled(cut.player)){
                cancel(cut.player);ShuoCombat.discardInput(cut.player);
                CanYueSkill.display(cut,-1,0);
                ShuoCombat.cue(cut.player,com.myriad.network.payload.ShuoViewPayload.CANCEL,0);
                return false;
            }
            if(intent==Edge.PRESS && age<6)return true;
            cancel(cut.player);
            release.accept(intent==Edge.HOLD && cut.now()-pressed>=3);
            return false;
        });
    }
    static void reconnect(ServerPlayer previous, ServerPlayer player) {
        for (var gestures : java.util.List.of(latest, prepared, waiting)) {
            var gesture = gestures.remove(previous);
            if (gesture != null) gestures.put(player, gesture);
        }
    }

    static void clear(ServerPlayer player) { latest.remove(player); cancel(player); }
}
