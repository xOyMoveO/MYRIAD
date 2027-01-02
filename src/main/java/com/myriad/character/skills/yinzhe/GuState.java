package com.myriad.character.skills.yinzhe;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.DamageCalc;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.game.lane.LaneSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiMatchRuntime;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.resources.Identifier;

/** Server thread only. Marks belong to the caster, not to a global target stack. */
public final class GuState {
    private static final Map<UUID, GuState> ALL = new HashMap<>();
    private static final Identifier FORM = Identifier.parse("myriad:yinzhe_form");
    private static final float[] COMBO = {.85f, .9f, 1.05f, 1.25f};
    private static final ThreadLocal<LivingEntity> NONLETHAL = new ThreadLocal<>();
    private static final ThreadLocal<ServerPlayer> TICKING = new ThreadLocal<>();
    private static final Map<UUID,Residual> RESIDUAL = new HashMap<>();
    private record Residual(Cast cast, ServerLevel level, Map<LivingEntity, Venom> hosts, boolean swarm) {}

    /** Snapshot at death before AbilityRuntime tears down the caster. Never restart hive, spread or rewards. */
    private static void retainVenom(ServerPlayer p) {
        var state=ALL.get(p.getUUID());
        if (state == null || state.player != p) return;
        state.nextLine=0;
        state.line("death");
        AbilityVisuals.burst(state.cast(0),p.position(),1.4);
        if (!state.hosts.isEmpty()) RESIDUAL.put(p.getUUID(),
                new Residual(state.cast(0),p.level(),new LinkedHashMap<>(state.hosts),state.swarm()));
    }
    public static void residualTick(net.minecraft.server.MinecraftServer server) {
        for (var tail:List.copyOf(RESIDUAL.values())) {
            var c=tail.cast;
            var p=c.player;
            var current=ALL.get(p.getUUID());
            if (p.isRemoved() || !AiMatchRuntime.isAuthoritativeInstance(server, p)
                    || !ModState.isActiveFor(p) || !active(p) || p.level() != tail.level) {
                RESIDUAL.remove(p.getUUID(), tail);
                continue;
            }
            for (var t:List.copyOf(tail.hosts.keySet())) {
                var v=tail.hosts.get(t);
                if (!alive(t) || t.level()!=p.level() || v==null || v.layers==0 ||
                        current!=null && current.hosts.containsKey(t)) { tail.hosts.remove(t); continue; }
                if(c.now()>=v.pulse) tickDamage(c,t,v,tail.swarm);
                v.age(c.now());
            }
            if (tail.hosts.isEmpty()) RESIDUAL.remove(p.getUUID(),tail);
        }
    }
    public static boolean poisonTick(ServerPlayer p) { return TICKING.get()==p; }
    public static boolean residualDamage(ServerPlayer p) { return poisonTick(p) && RESIDUAL.containsKey(p.getUUID()); }
    final Map<LivingEntity, Venom> hosts = new LinkedHashMap<>();
    ServerPlayer player;
    long qUntil, leapUntil, shellUntil, shedUntil, formUntil, hiveNext, readyUntil, combat, nextDecay;
    long nextLine;
    int milestones, formLength;
    long lastBasic, lastStrike, drainReady, resonanceReady, toxinBudgetAt, wStart = -1;
    int stage, streak, hiveRank, pulsePower, formStage, lastAim;
    float power;
    LivingEntity focus, wTarget;
    boolean releasedW;
    private final Map<LivingEntity, Long> poisoned = new HashMap<>();
    private final Map<LivingEntity, Long> toxinEarners = new HashMap<>();

    private GuState(ServerPlayer p) { player = p; }
    void lesson(int number) {
        if (!com.myriad.game.training.TrainingMode.isEnabled(player)) return;
        int bit=1<<number;
        if ((milestones&bit)!=0) return;
        milestones|=bit;
        player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                "lesson.myriad.yinzhe."+number,Integer.bitCount(milestones)));
    }
    void line(String cue) {
        if (now()<nextLine && !cue.equals("hive") && !cue.equals("burst")) return;
        nextLine=now()+65;
        player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                "line.myriad.yinzhe."+cue),true);
    }
    static GuState of(ServerPlayer p) { return ALL.computeIfAbsent(p.getUUID(), id -> new GuState(p)); }
    static boolean active(ServerPlayer p) { return "yinzhe".equals(PlayerDataProvider.get(p).getCharacterId()); }
    long now() { return DuelClock.now(player); }
    int rank(String id) { return PlayerDataProvider.get(player).skillLevel("yinzhe_" + id); }
    boolean swarm() { return rank("zimu") > 0; }
    boolean transformed() { return now() < formUntil; }
    Cast cast(int slot) { return AbilityRuntime.context(player, FirstGroupSkills.node("yinzhe",slot)); }
    int layers(LivingEntity t) { var v = hosts.get(t); return v == null ? 0 : v.layers; }
    static boolean alive(LivingEntity t) { return t != null && !t.isRemoved() && t.isAlive() && Venom.hp(t,false) > 0; }

    public static void reconnect(ServerPlayer oldPlayer, ServerPlayer player) {
        for (var state : ALL.values()) {
            if (state.player == oldPlayer) state.player = player;
            if (state.focus == oldPlayer) state.focus = player;
            if (state.wTarget == oldPlayer) state.wTarget = player;
            var venom = state.hosts.remove(oldPlayer);
            if (venom != null) state.hosts.put(player, venom);
            var until = state.poisoned.remove(oldPlayer);
            if (until != null) state.poisoned.put(player, until);
            var earned = state.toxinEarners.remove(oldPlayer);
            if (earned != null) state.toxinEarners.put(player, earned);
        }
    }

    public static void clear(ServerPlayer p, boolean died) {
        if (died) retainVenom(p);
        else RESIDUAL.remove(p.getUUID());
        // Every departure also ends poison on this host, regardless of the host's character.
        for (var tail : RESIDUAL.values()) tail.hosts.remove(p);
        var x = ALL.remove(p.getUUID());
        if (x != null) {
            x.attributes(0);
            var d = PlayerDataProvider.get(p);
            for (var name : List.copyOf(d.getBuffs().keySet())) if (name.startsWith("yz_")) d.setBuff(name,0);
        }
        for (var other : ALL.values()) {
            other.hosts.remove(p);
            other.poisoned.remove(p);
            other.toxinEarners.remove(p);
        }
    }
    public static void clearAll() {
        RESIDUAL.clear();
        for (var x : List.copyOf(ALL.values())) clear(x.player, false);
    }
    public static void takedown(ServerPlayer p) {
        if (p!=null && active(p) && !residualDamage(p) && AbilityRuntime.valid(p)) of(p).gain(15);
    }
    public static void cleanse(ServerPlayer target) {
        for (var tail:RESIDUAL.values()) {
            var v=tail.hosts.get(target);
            if (v!=null) v.cleanse(tail.cast.now());
        }
        for (var x : ALL.values()) {
            var v = x.hosts.get(target);
            if (v != null) v.cleanse(x.now());
        }
    }
    public static float healing(LivingEntity t, float amount) {
        if (!(t instanceof ServerPlayer) || ALL.isEmpty()) return amount;
        int reduction = 0;
        for (var x : ALL.values()) {
            int n = x.layers(t);
            int percent = n >= 15 ? 30 : n >= 10 ? 20 : n >= 5 ? 10 : 0;
            reduction = Math.max(reduction, percent + (n >= 10 ? YinzheRework.BoneVenom.reduction(x.rank("shigu")) : 0));
        }
        return amount * (100 - Math.min(40,reduction)) / 100f;
    }
    public static float limit(LivingEntity t, float amount) {
        return NONLETHAL.get() == t ? Math.min(amount,Math.max(0,Venom.hp(t,false)-1)) : amount;
    }
    public static double incoming(ServerPlayer p) {
        var x = ALL.get(p.getUUID());
        if (x == null) return 1;
        double reduction = x.transformed() ? .12 + Math.max(0,x.hiveRank-1)*.04 : 0;
        return 1-Math.max(reduction, x.now()<x.shedUntil ? .18 : 0);
    }

    public static double basicScale(ServerPlayer p) {
        if (!active(p)) return 1;
        var x = of(p);
        return COMBO[x.now()-x.lastBasic >= 80 ? 0 : x.stage];
    }

    public static void basic(ServerPlayer p, LivingEntity target) {
        if (!active(p) || target instanceof DefenseTowerEntity) return;
        var x = of(p);
        var c = x.cast(0);
        if (x.now()-x.lastBasic >= 80) x.stage = 0;
        int step = x.stage;
        x.lastBasic = x.now();
        x.stage = (step+1)%4;
        GuVisuals.sound(c, step == 3 ? "bite" : "slash", step == 3 ? .60f : .50f, .94f + .08f * step);
        var move = switch (step) {
            case 0 -> com.myriad.network.payload.WeaponPosePayload.Move.FIRST;
            case 1 -> com.myriad.network.payload.WeaponPosePayload.Move.SECOND;
            case 2 -> com.myriad.network.payload.WeaponPosePayload.Move.THIRD;
            default -> com.myriad.network.payload.WeaponPosePayload.Move.FINAL;
        };
        GuVisuals.pose(p, move, step == 3 ? 11 : 9);
        GuVisuals.contact(p, step == 3 ? 95 : step == 2 ? 65 : 45);
        c.buff("yz_swing_" + step, 8);
        AbilityVisuals.arc(c, p.position(), step == 3 ? 3.5 : 3, step == 2 ? 32 : 105);
        boolean full = x.transformed();
        boolean mature = x.layers(target) == 15;
        x.apply(c, target, step < 2 ? 1 : 2, true, true);
        if (mature && x.rank("shigu") > 0 && alive(target))
            c.damage(target, c.totalPhysicalAttack * YinzheRework.BoneVenom.onMother(x.rank("shigu")), DamageCalc.Kind.MAGIC, false);
        if (step != 3) return;
        if (p.onGround() && !AbilityRuntime.controlled(p) && !AbilityRuntime.moving(p)) {
            var stepDelta = c.forward(.5);
            if (p.level().noCollision(p, p.getBoundingBox().expandTowards(stepDelta))) {
                p.setDeltaMovement(stepDelta.scale(.4).add(0, p.getDeltaMovement().y, 0));
                p.syncVelocity = true;
            }
        }
        x.lesson(0);
        if (c.hero(target)) {
            x.gain(6);
            c.heal(p, .025f * (p.getMaxHealth() - p.getHealth()));
        }
        if (full) {
            c.enemies(p.position(), 3.5).stream().filter(t -> t != target && x.inArc(c, t))
                .limit(2).forEach(t -> {
                    if (strike(c, t, 1.25f * c.totalPhysicalAttack, DamageCalc.Kind.PHYSICAL))
                        x.apply(c, t, 2, false, false);
                });
        }
    }

    // Some unmanaged living entities lose vanilla HP without a Myriad receipt.
    static boolean strike(Cast c, LivingEntity t, float amount, DamageCalc.Kind kind) {
        float before=Venom.hp(t,false);
        return c.damageRapid(t,amount,kind) || Venom.hp(t,false)<before;
    }

    static LivingEntity target(Cast c,double range) {
        var target=c.target(range,false);
        if (target!=null) return target;
        // Box.clip has no entering surface when the eye is already inside the expanded box.
        return c.enemies(c.player.position(),1.3).stream()
                .filter(t->t.getBoundingBox().inflate(.65).contains(c.player.getEyePosition()))
                .filter(t->t.position().subtract(c.player.position()).dot(c.forward(1))>0)
                .filter(t->com.myriad.game.lane.VisionSystem.canLock(c.player,t))
                .min(Comparator.comparingDouble(t->t.distanceToSqr(c.player))).orElse(null);
    }

    boolean inArc(Cast c, LivingEntity t) {
        return t.position().subtract(player.position()).multiply(1,0,1).normalize().dot(c.forward(1)) >= .45;
    }
    long motherCount(boolean bosses) {
        return hosts.entrySet().stream().filter(e->e.getValue().mature() && Venom.boss(e.getKey())==bosses).count();
    }
    void gain(float amount) {
        if (transformed() || power >= 100) return;
        power = Math.min(100,power+amount);
        if (power >= 100) readyUntil = now()+100;
    }

    boolean consumeReadyTransform(boolean directHeroHit) {
        return directHeroHit && !transformed() && power >= 100 && readyUntil > now();
    }

    void apply(Cast c, LivingEntity t, int count, boolean direct) {
        apply(c, t, count, direct, direct);
    }

    void apply(Cast c, LivingEntity t, int count, boolean playerStrike, boolean canMature) {
        if (!alive(t) || t instanceof DefenseTowerEntity || t.level() != player.level()) return;
        boolean hero = c.hero(t), boss = Venom.boss(t);
        boolean enter = consumeReadyTransform(playerStrike && hero);
        var v = hosts.computeIfAbsent(t, key -> new Venom());
        int before = v.layers;
        if (hero) combat = now();
        if (hero && playerStrike && rank("shigu") > 0) {
            if (focus != t || now() - lastStrike > 60) streak = 0;
            focus = t;
            lastStrike = now();
            if (++streak % 4 == 0) count++;
        }
        int cap = hero || boss ? 15 : LaneSystem.isManaged(t) || MonsterManager.isMonster(t) ? 10 : 5;
        if (cap == 15 && (!canMature || motherCount(boss) >= (boss || !swarm() ? 1 : 3))) cap = 14;
        v.apply(now(), count, cap);
        float reward = 2 * (v.layers - before);
        if (before < 15 && v.mature()) {
            reward += 15;
            GuVisuals.sound(c, "mother", .72f, 1);
            line("mother");
            if (hero) lesson(2);
            AbilityVisuals.burst(c, t.position().add(0, .75, 0), 1.45);
        }
        if (v.layers > before) GuVisuals.mark(c, t, v.layers);
        if (hero && v.layers >= 10) lesson(1);
        if (hero && before == 0) line("seed");
        if (hero && swarm() && hosts.entrySet().stream().filter(e -> e.getValue().layers > 0 && c.hero(e.getKey())).limit(2).count() == 2) lesson(6);
        if (hero) gain(reward);
        else if (MonsterManager.isMonster(t)) gain(Math.min(reward * .5f, Math.max(0, 60 - power)));
        else if (LaneSystem.isManaged(t)) gain(Math.min(reward * .25f, Math.max(0, 30 - power)));
        if (hero && playerStrike && swarm() && v.layers > before) {
            for (int tier = 0; tier < 3; tier++) {
                if (v.cross(before, tier, now())) scatter(t, tier);
            }
        }
        if (enter) transform(0, 120);
    }

    void transform(int tier,int ticks) {
        lesson(5);
        line(tier==0?"molt":"hive");
        if (tier==0) GuVisuals.sound(cast(0),"molt",.74f,1);
        hiveRank=tier;
        formUntil=now()+ticks;
        formLength=ticks;
        power=0;
        readyUntil=0;
        hiveNext=now();
        attributes(3 + tier);
        AbilityVisuals.field(cast(7), player.position(), tier == 0 ? 2.2 : 6 + tier, tier == 0 ? 18 : 28);
        AbilityVisuals.following(cast(0), com.myriad.character.ability.AbilityVfxGeometry.CHARGE, player, .5, 3 + tier, 24);
    }

    private static void mod(AttributeInstance attr,double amount,boolean ratio) {
        if (attr==null) return;
        attr.removeModifier(FORM);
        if (amount!=0) attr.addTransientModifier(new AttributeModifier(FORM,amount,ratio ?
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL : AttributeModifier.Operation.ADD_VALUE));
    }
    private void attributes(int tier) {
        if (formStage==tier) return;
        formStage=tier;
        mod(player.getAttribute(Attributes.ENTITY_INTERACTION_RANGE),tier>0?.25:0,false);
        mod(player.getAttribute(ModAttributes.ATTACK_SPEED),tier>=3?.20:tier==2?.10:0,true);
        mod(player.getAttribute(ModAttributes.PHYSICAL_DEFENSE),tier>=2?8:0,false);
        mod(player.getAttribute(ModAttributes.MAGIC_RESISTANCE),tier>=2?8:0,false);
        mod(player.getAttribute(ModAttributes.TENACITY),tier>=4?15+5*(tier-4):0,false);
    }

    private void scatter(LivingEntity host, int tier) {
        var c = cast(1);
        int radius = 5 + tier + (hiveRank > 0 && transformed() ? 2 : 0);
        var targets = c.enemies(host.position(), radius);
        targets.removeIf(t -> t == host || !c.hero(t) || !c.canAcquire(t)
                || !host.hasLineOfSight(t) || layers(t) >= 14);
        targets.sort(Comparator.comparingDouble(host::distanceToSqr));
        int limit = tier == 2 ? targets.size() : Math.min(tier + 1, targets.size());
        for (var t : targets.subList(0, limit)) {
            apply(c, t, tier + 2, false, false);
            GuVisuals.link(c, host, t, tier + 1);
        }
    }

    // W and R consume their venom before the damage receipt. Only that host gets this override.
    private record Consumed(ServerPlayer player, LivingEntity host, boolean devour) {}
    private static final ScopedValue<Consumed> CONSUMED = ScopedValue.newInstance();
    private static final ScopedValue<ServerPlayer> RESONATING = ScopedValue.newInstance();

    static boolean consumingHit(Cast c, LivingEntity t, float amount, boolean mature, boolean devour) {
        java.util.function.BooleanSupplier hit = () -> devour ? strike(c, t, amount, DamageCalc.Kind.MAGIC)
                : c.damage(t, amount, DamageCalc.Kind.MAGIC);
        if (!mature) return hit.getAsBoolean();
        return ScopedValue.where(CONSUMED, new Consumed(c.player, t, devour)).call(hit::getAsBoolean);
    }

    public static boolean resonating(ServerPlayer p) {
        return RESONATING.isBound() && RESONATING.get() == p;
    }

    /** Called before basic attacks apply new venom, using the settled impact amount. */
    public static void onDirectHit(ServerPlayer p, LivingEntity host, float amount, boolean basic, String skill) {
        var x = ALL.get(p.getUUID());
        if (x == null || !x.swarm() || resonating(p)) return;
        var consumed = CONSUMED.isBound() ? CONSUMED.get() : null;
        boolean spent = consumed != null && consumed.player == p && consumed.host == host;
        boolean enhanced = spent && consumed.devour;
        if (!spent && (x.layers(host) != 15 || !basic && !"yinzhe_shisui".equals(skill)
                && !"yinzhe_guxing".equals(skill) && !"yinzhe_tuike".equals(skill))) return;
        if (!enhanced && x.now() < x.resonanceReady) return;
        var c = x.cast(1);
        if (!c.hero(host)) return;
        float damage = amount * (enhanced ? .30f : YinzheRework.KindredSwarm.resonance(c.rank));
        var targets = c.enemies(host.position(), 7);
        targets.removeIf(t -> t == host || !c.hero(t) || x.layers(t) == 0 || !c.canAcquire(t)
                || !host.hasLineOfSight(t));
        if (targets.isEmpty()) return;
        x.resonanceReady = x.now() + (x.hiveRank > 0 && x.transformed() ? 6 : 10);
        ScopedValue.where(RESONATING, p).run(() -> {
            for (var t : targets) {
                GuVisuals.link(c, host, t, GuVisuals.ECHO);
                if (c.damage(t, damage, DamageCalc.Kind.MAGIC, false) && enhanced)
                    x.apply(c, t, 2, false, false);
            }
        });
    }

    void spreadFromHook(Cast c, LivingEntity host) {
        var nearby=c.enemies(host.position(),4);
        for (var t:nearby) {
            if (t==host || !c.hero(t) || !c.canAcquire(t) || !host.hasLineOfSight(t)) continue;
            var v=hosts.get(t);
            if (v!=null && v.received>now()) continue;
            apply(c,t,2,false);
            if (hosts.containsKey(t)) hosts.get(t).received=now()+40;
            c.trail(host.getEyePosition(),t.getEyePosition());
        }
    }

    private static void warn(Cast c,LivingEntity t,Venom v) {
        if (!(t instanceof ServerPlayer victim) || v.layers<10 || v.pulse-c.now()>10) return;
        float next=v.tickDamage(c.totalPhysicalAttack,t,GuState.of(c.player).swarm());
        next=DamageCalc.applyMitigation(c.player,t,next,DamageCalc.Kind.MAGIC);
        if (next<t.getHealth()+com.myriad.player.ModShieldSystem.value(t)) return;
        if (victim!=c.player && PlayerDataProvider.get(victim).getBuff("yz_danger")==0) {
            PlayerDataProvider.get(victim).setBuff("yz_danger",22);
            victim.sendSystemMessage(net.minecraft.network.chat.Component.translatable("hud.myriad.yinzhe.danger"),true);
            victim.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                    net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(
                            net.minecraft.sounds.SoundEvents.WARDEN_HEARTBEAT),
                    net.minecraft.sounds.SoundSource.PLAYERS,victim.getX(),victim.getEyeY(),victim.getZ(),
                    .6f,1.15f,victim.getRandom().nextLong()));
        }
    }

    private static boolean tickDamage(Cast c, LivingEntity t, Venom v,boolean swarm) {
        v.pulse+=20;
        TICKING.set(c.player);
        try {
            if (v.layers<10) NONLETHAL.set(t);
            return c.damage(t,v.tickDamage(c.totalPhysicalAttack,t,swarm),DamageCalc.Kind.MAGIC,false);
        } finally {
            NONLETHAL.remove();
            TICKING.remove();
        }
    }

    private void pulse(Cast c, LivingEntity t, Venom v) {
        if (!tickDamage(c, t, v, swarm()) || !c.hero(t)) return;
        toxinEarners.put(t, now() + 20);
        if (t.distanceToSqr(player) <= 64) poisoned.put(t, now() + 20);
        if (now() >= toxinBudgetAt) { toxinBudgetAt = now() + 20; pulsePower = 0; }
        if (pulsePower < 6) {
            int extra = Math.max(0, Math.min(2, toxinEarners.size() - 1));
            gain(2 * (swarm() ? 1 + extra * .1f : 1));
            pulsePower += 2;
        }
    }

    private float recovery() {
        return Math.min(3, poisoned.size()) * YinzheRework.KindredSwarm.recovery(rank("zimu"))
                * (hiveRank > 0 ? 1.25f : 1f);
    }

    private void recover(Cast c, long time) {
        if (poisoned.isEmpty() || time < drainReady) return;
        drainReady = time + 20;
        float before = player.getHealth();
        c.heal(player, (player.getMaxHealth() - before) * recovery());
        if (player.getHealth() > before) poisoned.keySet().stream().filter(c::canAcquire)
                .filter(player::hasLineOfSight).limit(3).forEach(t -> GuVisuals.link(c, t, player, GuVisuals.RECOVERY));
    }

    void hive(Cast c) {
        if (now() < hiveNext) return;
        hiveNext = now() + 22 - 2 * hiveRank;
        var targets = c.enemies(player.position(), 6 + hiveRank);
        targets.removeIf(t -> !c.hero(t) || !c.canAcquire(t));
        targets.sort(Comparator.comparingInt(this::layers));
        var chosen = targets.stream().limit(3).toList();
        // Snapshot pre-round poison status so newly infected heroes cannot propagate in the same round.
        var preInfected = new HashMap<LivingEntity, Boolean>();
        for (var t : chosen) preInfected.put(t, layers(t) > 0);
        var roundSpreadReceivers = new HashSet<LivingEntity>();
        for (var t : chosen) {
            boolean infected = Boolean.TRUE.equals(preInfected.get(t));
            c.trail(player.getEyePosition(), t.getEyePosition());
            if (c.damage(t, 6 + 6 * hiveRank + .12f * c.totalPhysicalAttack + .08f * c.totalSpellPower, DamageCalc.Kind.MAGIC, false)) {
                apply(c, t, 1, false, true);
                var hostVenom = hosts.get(t);
                if (infected && hostVenom != null && now() >= hostVenom.hiveSpread) {
                    var nearby = c.enemies(t.position(), 4);
                    nearby.sort(Comparator.comparingDouble(t::distanceToSqr));
                    for (var other : nearby) {
                        if (other == t || !c.hero(other) || !c.canAcquire(other) || !t.hasLineOfSight(other)
                                || roundSpreadReceivers.contains(other)) continue;
                        roundSpreadReceivers.add(other);
                        hostVenom.hiveSpread = now() + 40;
                        apply(c, other, 1, false, false);
                        c.trail(t.getEyePosition(), other.getEyePosition());
                        break;
                    }
                }
            }
        }
    }

    public static void tick(ServerPlayer p) {
        if (!active(p)) return;
        var x=of(p);
        x.advance();
    }

    private void advance() {
        long time=now();
        var c=cast(swarm()?1:0);
        poisoned.entrySet().removeIf(e -> e.getValue() <= time);
        toxinEarners.entrySet().removeIf(e -> e.getValue() <= time);
        if (time-lastBasic>=80) stage=0;
        if (power>=100 && time>=readyUntil) {power=99; nextDecay=time+20;}
        if (power<100 && time-combat>=120 && time>=nextDecay) {power=Math.max(0,power-8);nextDecay=time+20;}
        if (!transformed()) hiveRank=0;
        attributes(transformed()?3+hiveRank:power>=60?2:power>=30?1:0);
        if (time%10==0 && formStage>0)
            AbilityVisuals.following(c,com.myriad.character.ability.AbilityVfxGeometry.CHARGE,player,.5,formStage,12);
        if (wStart>=0) YinzheRework.resolveW(cast(3),this);
        if (shellUntil>0) YinzheRework.shellTick(cast(5),this);
        for (var t:List.copyOf(hosts.keySet())) {
            var v=hosts.get(t);
            if (v==null) continue;
            if (!alive(t) || t.level()!=player.level() || v.layers==0 && v.protectedUntil<=time && !v.cooling(time)) {
                hosts.remove(t);
                continue;
            }
            if (v.layers==0) continue;
            warn(c,t,v);
            if (time>=v.pulse) pulse(c,t,v);
            if (!alive(t)) {hosts.remove(t);continue;}
            v.age(time);
            if (v.layers>0 && time%8==0) GuVisuals.mark(c,t,v.layers);
        }
        if (swarm()) recover(c, time);
        if (hiveRank>0) {
            var r=cast(7);
            hive(r);
            if (time%14==0) AbilityVisuals.field(r, player.position(), 6 + hiveRank, 22);
            if (time%20==0) r.heal(player,(player.getMaxHealth()-player.getHealth())*
                    Math.min(.03f,motherCount(false)*.015f*(swarm()?.8f:1)));
        }
        if (time%3==0) {
            var aim=hosts.isEmpty()?null:target(c,12);
            var v=hosts.get(aim);
            int shown=transformed()?(int)Math.ceil(100d*(formUntil-time)/Math.max(1,formLength)):Math.round(power);
            int n=layers(aim);
            int mode=0;
            if (aim!=null) {
                boolean sneak=player.isShiftKeyDown();
                double distSq=aim.distanceToSqr(player);
                if (sneak && c.hero(aim) && n==15) mode=4;
                else if (sneak && c.hero(aim) && distSq<=16 && YinzheRework.transferAllowed(this,aim)) mode=3;
                else if (n>=10 && distSq<=49) mode=2;
                else if (n>0 && distSq<=16) mode=1;
                if (c.hero(aim) && n>=5 && distSq<=25 && rank("shixin")>0) mode|=8;
            }
            int tag=shown+101*(n+16*(stage+4*(formStage+7*((wStart>=0?1:0)+2*mode))));
            int infected = swarm() ? (int) hosts.entrySet().stream()
                    .filter(e -> e.getValue().layers > 0 && c.hero(e.getKey())).count() : 0;
            if (infected >= 3 && time % 12 == 0)
                AbilityVisuals.following(c, com.myriad.character.ability.AbilityVfxGeometry.CHARGE, player, .6, GuVisuals.ORBIT, 12);
            int mothers = swarm() ? (int) motherCount(false) : 0;
            int rate = swarm() ? Math.round(recovery() * 100000) : 0;
            if (tag!=lastAim || c.data.getBuff("yz_infected") != infected
                    || c.data.getBuff("yz_mothers") != mothers || c.data.getBuff("yz_recovery") != rate) {
                c.buff("yz_infected", infected);
                c.buff("yz_mothers", mothers);
                c.buff("yz_recovery", rate);
                c.buff("yz_power",shown);
                c.buff("yz_stage",stage);
                c.buff("yz_layers",n);
                c.buff("yz_aim",mode);
                c.buff("yz_mother",v!=null && v.mature()?(int)(v.expires-time):0);
                c.buff("yz_form",(int)Math.max(0,formUntil-time));
                c.buff("yz_ready",power>=100?(int)(readyUntil-time):0);
                lastAim=tag;
                PlayerDataProvider.syncToClient(player);
            }
        }
    }

}
