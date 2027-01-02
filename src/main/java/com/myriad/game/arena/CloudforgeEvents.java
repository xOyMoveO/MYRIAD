package com.myriad.game.arena;

import com.myriad.Myriad;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.jie.JieState;
import com.myriad.character.skills.qinuo.QinuoControls;
import com.myriad.character.skills.yingxiao.ShadowClones;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.CloudforgePayload;
import com.myriad.network.payload.CloudforgePayload.Request;
import com.myriad.player.LevelSystem;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** One server-owned round, serialized with the match. All deadlines are elapsed playing ticks. */
public final class CloudforgeEvents {
    public static final int SIEGE_TICKS=1200;
    public static final int FIRST_NOTICE=2800, FIRST_OPEN=3100, SECOND_NOTICE=8400, SECOND_OPEN=8700;
    public static final int REVEAL=7000, PERIOD=4000, NOTICE=300, WINDOW=280, CHANNEL=100;
    public static final int LANTERN=400, PULSE=100, PRINT=40, GOLD=42, XP=84;
    public static final float FORGE=1.2f, HEAL=.15f;
    private final String terrain = CloudforgeLayout.HASH;
    private final UUID match = UUID.randomUUID();
    private int first, gates, round=-1, card=-1, remaining=15;
    private long last=-1, settled=-1;
    private final long[] forge={-1,-1}, siege={-1,-1};
    private final List<Sample> samples=new ArrayList<>();
    private final Map<UUID,Channel> channels=new HashMap<>();
    private final Map<UUID,Long> sequences=new HashMap<>();
    private record Award(UUID owner,int xp) {}
    private final Map<Integer,Award> claims=new LinkedHashMap<>();
    private final transient Map<UUID,ServerPlayer> delivered=new HashMap<>();
    private final transient Map<UUID,Request> requests=new LinkedHashMap<>();
    private final transient Map<UUID,Long> pressed=new HashMap<>();
    private record Sample(UUID hero, Faction team, float x, float z, long until) {}
    private record Channel(int box, int count, long prior, boolean paused) {
        Channel step(long tick, boolean contest) {
            return new Channel(box,count+(!contest && !paused && prior==tick-1 ? 1 : 0),tick,contest);
        }
    }

    public static long start(int round) { return REVEAL + NOTICE + (long)PERIOD*round; }
    public static int pick(int mask, int index) {
        if (index<0 || index>=Integer.bitCount(mask)) throw new IllegalArgumentException("Invalid deck index");
        while (index-->0) mask &= mask-1;
        return Integer.numberOfTrailingZeros(mask);
    }

    /** Validate every owned block before writing. Refuse to replace unrelated construction. */
    static boolean apply(ServerLevel level, int from, int to, boolean restoring) {
        if (level == null) return false;
        Map<BlockPos,BlockState> prior=new LinkedHashMap<>();
        for (int i=0;i<4;i++) {
            int bit=1<<(i/2);
            if (!restoring && ((from^to)&bit)==0) continue;
            var gate=CloudforgeLayout.GATES.get(i);
            for (var p : BlockPos.betweenClosed(gate.offset(-2,0,-1),gate.offset(2,2,1))) {
                var state=level.getBlockState(p);
                if (!state.isAir() && !state.is(Blocks.CHISELED_TUFF_BRICKS)) return false;
                if (!restoring && state.isAir()!=((from&bit)!=0)) return false;
                if (state.isAir()!=((to&bit)!=0)) prior.put(p.immutable(),state);
            }
        }
        for (var entry : prior.entrySet()) {
            var state = (entry.getValue().isAir() ? Blocks.CHISELED_TUFF_BRICKS : Blocks.AIR).defaultBlockState();
            if (!level.setBlockAndUpdate(entry.getKey(),state) || !level.getBlockState(entry.getKey()).equals(state)) {
                prior.forEach(level::setBlockAndUpdate);
                return false;
            }
        }
        if (!prior.isEmpty()) com.myriad.game.ai.engine.AiArenaNavGrid.cloudforgeChanged(level, restoring);
        return true;
    }

    public void resume(ServerLevel level) {
        if (!CloudforgeLayout.HASH.equals(terrain) || first<0 || first>2 || gates<0 || gates>3
                || card < -1 || card>3 || remaining<0 || remaining>15 || !apply(level,0,gates,true))
            throw new IllegalStateException("Invalid Cloudforge checkpoint or gate blocks");
    }

    public static void close(ServerLevel level) {
        if (!apply(level,3,0,true)) Myriad.LOGGER.error("Cloudforge gate reset rejected. Check the gate blocks.");
    }

    public int openGates() { return gates; }

    public boolean advance(ServerLevel level, long t) {
        if (t<=last) return true;
        last=t;
        boolean changed=false;
        if (t>=4800 && t<5200) MonsterManager.withdrawYoung();
        if (first==0 && t>=FIRST_NOTICE) {
            first=ThreadLocalRandom.current().nextBoolean()?1:2;
            changed=true;
        }
        int desired=t>=SECOND_OPEN?3:t>=FIRST_OPEN?first:0;
        if (gates!=desired) {
            if (!apply(level,gates,desired,false)) return false;
            gates=desired;
            changed=true;
        }
        while (t>=REVEAL+(long)(round+1)*PERIOD) {
            round++;
            if (remaining==0) remaining=15;
            card=pick(remaining,ThreadLocalRandom.current().nextInt(Integer.bitCount(remaining)));
            remaining &= ~(1<<card);
            channels.clear();
            samples.clear();
            changed=true;
        }
        return !changed || MatchProgress.persist(level.getServer());
    }

    public void onKill(ServerPlayer owner, LivingEntity victim, MonsterType type) {
        var manager=GameManager.get();
        var team=manager.factionOf(owner);
        if (team==null || !manager.hasCurrentQueueSeat(owner)) return;
        long t=manager.getMatchElapsedTicks(owner.level().getGameTime());
        if (type==MonsterType.CLOUDFORGE_FORGE) forge[team.ordinal()]=t;
        if (type==MonsterType.CHERRY_RIFT_CRAB) siege[team.ordinal()]=t+SIEGE_TICKS;
        if (type!=MonsterType.CLOUDFORGE_SPRING || JieState.isolated(owner)) return;
        for (var p : owner.level().players()) {
            if (live(p) && manager.factionOf(p)==team && p.position().subtract(victim.position()).horizontalDistanceSqr()<=324)
                com.myriad.combat.CombatTelemetry.heal(p, PlayerDataProvider.get(p).getModMaxHealth()*HEAL,"cloudforge_spring");
        }
    }

    public boolean consume(Faction team, long tick) {
        int i=team.ordinal();
        if (forge[i]<0 || forge[i]>=tick) return false;
        forge[i]=-1;
        return true;
    }

    public static void interrupt(ServerPlayer p) {
        var sky=GameManager.skyBattle();
        if (sky!=null) sky.interrupt(p);
        var events=GameManager.cloudforgeEvents();
        if (events!=null) {
            events.channels.remove(p.getUUID());
            events.requests.remove(p.getUUID());
        }
    }

    public static void disconnect(ServerPlayer p) {
        var e=GameManager.cloudforgeEvents();
        if (e==null) return;
        interrupt(p);
        e.delivered.remove(p.getUUID());
        e.sequences.remove(p.getUUID());
        e.pressed.remove(p.getUUID());
    }

    /** Already published terrain/card plus this hero's own channel and authorized box availability. */
    public record Outlook(UUID match, int gates, int first, int round, int card, long start, int boxes,
                          int channel, int progress, boolean paused, boolean forgePending, List<CloudforgePayload.Print> prints) {
        public boolean offers(int box) { return box >= 0 && box < 4 && (boxes & (1 << box)) != 0; }
        public boolean lit(Vec3 at, long elapsed) {
            if (card < 2 || elapsed < start - NOTICE || elapsed > start + LANTERN) return false;
            long age = Math.max(0, Math.ceilDiv(elapsed - start, PULSE) * PULSE);
            int side = (card & 1) * 2;
            return at.subtract(CloudforgeLayout.lamp(side, age)).horizontalDistanceSqr() <= 256
                    || at.subtract(CloudforgeLayout.lamp(side + 1, age)).horizontalDistanceSqr() <= 256;
        }
    }

    public Outlook forPlanning(ServerPlayer player, long t, boolean neutral) {
        var side = GameManager.get().factionOf(player);
        if (side == null || !live(player)) return null;
        long from = start(round);
        int mask = 0;
        if (round >= 0 && card < 2 && t >= from - NOTICE && t < from + WINDOW) {
            int base = card * 2;
            for (int i = base; i < base + 2; i++) {
                if (t < from || !claims.containsKey(key(i))
                        && (neutral || VisionSystem.personallySeesPoint(player, Vec3.atCenterOf(CloudforgeLayout.SUPPLY.get(i)))))
                    mask |= 1 << i;
            }
        }
        var channel = channels.get(player.getUUID());
        var lights = samples.stream().filter(sample -> sample.team != side && sample.until > t)
                .map(sample -> new CloudforgePayload.Print(sample.x, sample.z, sample.until)).toList();
        return new Outlook(match, gates, first, round, card, from, mask, channel == null ? -1 : channel.box,
                channel == null ? 0 : channel.count, channel != null && channel.paused,
                forge[side.ordinal()] >= 0, lights);
    }

    public static void request(ServerPlayer p, Request req) {
        var e=GameManager.cloudforgeEvents();
        if (e==null || !e.match.equals(req.match()) || req.round()!=e.round || req.box()<0 || req.box()>3
                || !live(p) || !MatchArena.isArenaLevel(p.level())) return;
        UUID id=p.getUUID();
        long tick=GameManager.get().getMatchElapsedTicks(p.level().getGameTime());
        if (req.seq()<=e.sequences.getOrDefault(id,0L) || e.pressed.getOrDefault(id,-1L)==tick) return;
        e.pressed.put(id,tick);
        e.sequences.put(id,req.seq());
        e.requests.put(id,req);
    }

    public static boolean live(ServerPlayer p) {
        return p!=null && !p.isRemoved() && p.isAlive() && !p.isSpectator() && !HeroRespawnSystem.isWaiting(p)
                && !JieState.isolated(p) && GameManager.get().hasCurrentQueueSeat(p);
    }

    public static boolean canAct(ServerPlayer p) {
        if (!live(p) || p.getCamera()!=p || PlayerDataProvider.get(p).getBuff("g1_stun")>0
                || AbilityRuntime.channeling(p) || com.myriad.character.ability.SkillChargeSystem.active(p)) return false;
        var q=QinuoControls.read(p);
        return q==null || q.mode()!=1 && q.mode()!=2 && q.mode()!=4;
    }

    private static boolean inside(ServerPlayer p, int box) {
        return canAct(p) && p.position().subtract(Vec3.atBottomCenterOf(CloudforgeLayout.SUPPLY.get(box))).horizontalDistanceSqr()<=4;
    }

    private int key(int box) { return 4*round+box; }

    private void supply(ServerLevel level, long t, List<ServerPlayer> seats, int box) {
        if (claims.containsKey(key(box))) return;
        var gm=GameManager.get();
        var present=seats.stream().filter(p->inside(p,box)).toList();
        for (var p : present) {
            var id=p.getUUID();
            var request=requests.get(id);
            if (request==null || request.box()!=box || !request.start() || channels.containsKey(id)) continue;
            if (present.stream().anyMatch(other -> gm.factionOf(other)==gm.factionOf(p) && channels.containsKey(other.getUUID()))) continue;
            if (p.isInvisible()) {
                boolean vanish=ShadowClones.hasVanishStealth(p);
                p.removeEffect(MobEffects.INVISIBILITY);
                PlayerDataProvider.get(p).setStealthBonus(false);
                if (vanish) ShadowClones.onActiveStealthBreak(p,"");
            }
            channels.put(id,new Channel(box,0,t,false));
        }
        for (var p : present) {
            var id=p.getUUID();
            var channel=channels.get(id);
            if (channel==null || channel.box!=box) continue;
            boolean contested=present.stream().anyMatch(other -> !other.isInvisible() && gm.factionOf(other)!=gm.factionOf(p));
            channel=channel.step(t,contested);
            channels.put(id,channel);
            if (channel.count<CHANNEL) continue;
            var data=PlayerDataProvider.get(p);
            var award=new Award(id,data.getLevel()<LevelSystem.maxLevel(data)?XP:0);
            if (claims.putIfAbsent(key(box),award)!=null) continue;
            channels.values().removeIf(c->c.box==box);
            // Journal the immutable recipient before updating the separate player attachment.
            if (!MatchProgress.persist(level.getServer())) {
                claims.remove(key(box));
                gm.finishNoFaultEnd("message.myriad.arena_unavailable");
                return;
            }
            pay(p,key(box),award);
            break;
        }
    }

    private void pay(ServerPlayer p, int key, Award award) {
        var data=PlayerDataProvider.get(p);
        if (!award.owner.equals(p.getUUID()) || !data.claimSupply(match+"/"+key)) return;
        data.addGold(GOLD);
        if (award.xp>0) LevelSystem.addXp(p,data,award.xp);
        PlayerDataProvider.syncToClient(p);
        p.sendSystemMessage(Component.translatable("cloudforge.reward",GOLD,award.xp));
    }

    public void settle(ServerLevel level, long t, List<UUID> order) {
        if (settled>=t || !ModState.isEnabled()) return;
        settled=t;
        var seats=level.players().stream().filter(p -> GameManager.get().hasCurrentQueueSeat(p))
                .sorted(java.util.Comparator.comparingInt(p->order.indexOf(p.getUUID()))).toList();
        for (var p:seats) if (delivered.put(p.getUUID(),p)!=p) {
            claims.forEach((key,award)->pay(p,key,award));
        }
        long age=t-start(round);
        int base=(card&1)*2;
        boolean boxes=round>=0 && card<2 && age>=0 && age<WINDOW;
        if (boxes) {
            channels.entrySet().removeIf(entry -> {
                var r=requests.get(entry.getKey());
                return r!=null && !r.start() && r.box()==entry.getValue().box
                        || seats.stream().noneMatch(p->p.getUUID().equals(entry.getKey()) && inside(p,entry.getValue().box));
            });
            supply(level,t,seats,base);
            if (GameManager.cloudforgeEvents()!=this) return;
            supply(level,t,seats,base+1);
            if (GameManager.cloudforgeEvents()!=this) return;
        } else channels.clear();
        requests.clear();
        samples.removeIf(s->s.until<=t);
        if (card>=2 && age>=0 && age<=LANTERN && age%PULSE==0) {
            var west=CloudforgeLayout.lamp(base,age);
            var east=CloudforgeLayout.lamp(base+1,age);
            for (var p : seats) if (live(p) && !p.isInvisible() && (p.position().subtract(west).horizontalDistanceSqr()<=256
                    || p.position().subtract(east).horizontalDistanceSqr()<=256))
                samples.add(new Sample(p.getUUID(),GameManager.get().factionOf(p),(float)p.getX(),(float)p.getZ(),t+PRINT));
        }
        int objectives=0;
        for (String point : List.of("rift","forge","spring")) {
            long left=MonsterManager.publicTimer(point,level.getGameTime(),t);
            objectives=objectives*32+(int)Math.max(0,Math.ceilDiv(left,20));
        }
        if (t>=3000 && t<3300) objectives |= (int)Math.ceilDiv(3300-t,20)<<15;
        if (t>=4500 && t<4800 && MonsterManager.youngAlive()) objectives |= (int)Math.ceilDiv(4800-t,20)<<20;
        for (var p : seats) {
            var team=GameManager.get().factionOf(p);
            long end=siege[team.ordinal()];
            var data=PlayerDataProvider.get(p);
            if (end>t && data.getRiftSiegeUntil()!=level.getGameTime()+end-t) data.setRiftSiegeUntil(level.getGameTime()+end-t);
            if (p instanceof AiHeroPlayer || !ModState.isActiveFor(p)) continue;
            if (!boxes && t%5!=0 && age!=0 && age!=LANTERN) continue;
            var c=channels.get(p.getUUID());
            int near=-1,visible=0;
            if (boxes && live(p)) for (int i=base;i<base+2;i++) {
                if (claims.containsKey(key(i))) continue;
                var point=Vec3.atCenterOf(CloudforgeLayout.SUPPLY.get(i));
                if (inside(p,i)) near=i;
                if (near==i || VisionSystem.personallySeesPoint(p,point)) visible|=1<<i;
            }
            var prints=live(p) ? samples.stream().filter(s->s.team!=team)
                    .map(s->new CloudforgePayload.Print(s.x,s.z,s.until)).toList() : List.<CloudforgePayload.Print>of();
            boolean scanned=samples.stream().anyMatch(s->s.hero.equals(p.getUUID()));
            int pending=(forge[0]>=0?1:0)|(forge[1]>=0?2:0);
            Packets.sendToPlayer(p,new CloudforgePayload(match,t,first,gates,round,card,remaining,near,
                    c==null?-1:c.count,c!=null&&c.paused,visible,objectives,pending,scanned,prints));
        }
    }
}
