package com.myriad.game.balance;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.balance.RosterPressureChecks.Setup;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Fixed starting resources and pressure, normal cooldowns, defenses and world time. */
final class PressureTrial {
    static final float PRESSURE = .15f;
    private final Setup setup;
    private final AiHeroPlayer caster;
    private final AiHeroPlayer target;
    private final AiHeroPlayer ally;
    private final PressureRotation rotation;
    private final Pool own;
    private final Pool partner;
    private final Map<String, Object> row = new LinkedHashMap<>();
    private final Vec3 start;
    private float lastHp;
    private float loss;
    private int observed;
    private Integer lethal;
    private int stun;
    private int silence;
    private int root;
    private int controlled;
    private double actionDelay;
    private double targetTravel;
    private final List<Hit> hits = new ArrayList<>();

    private record Hit(int tick, float loss, String skill, int cast, boolean direct) {}

    // Training refills health on a lethal hit. Observe the first lethal callback before that
    // handler and leave its decision unchanged. Never add a second life to a single trial.
    private static final Map<LivingEntity, PressureTrial> WATCHING = new IdentityHashMap<>();

    static {
        var phase = Identifier.fromNamespaceAndPath("myriad", "pressure_observer");
        ServerLivingEntityEvents.ALLOW_DEATH.addPhaseOrdering(phase, Event.DEFAULT_PHASE);
        ServerLivingEntityEvents.ALLOW_DEATH.register(phase, (entity, source, amount) -> {
            PressureTrial trial = WATCHING.get(entity);
            if (trial != null && trial.lethal == null) {
                trial.lethal = trial.observed;
                trial.sampleLoss(trial.observed);
            }
            return true;
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            PressureTrial trial = WATCHING.get(entity);
            if (trial != null && !blocked && trial.lethal == null) trial.sampleLoss(trial.observed);
        });
    }

    void detach() { WATCHING.remove(target); }

    PressureTrial(Setup setup, AiHeroPlayer caster, AiHeroPlayer target, AiHeroPlayer ally) {
        this.setup = setup;
        this.caster = caster;
        this.target = target;
        this.ally = ally;
        this.rotation = new PressureRotation(setup, caster, target, ally);
        start = caster.position();
        caster.setHealth(caster.getMaxHealth() * .80f);
        ally.setHealth(ally.getMaxHealth() * .65f);
        own = new Pool(caster);
        partner = new Pool(ally);
        lastHp = target.getHealth();
        var data = PlayerDataProvider.get(caster);
        row.put("event", "trial");
        row.put("role", setup.role().getId());
        row.put("level", setup.level());
        row.put("branch", setup.branch());
        row.put("distance", setup.distance());
        row.put("skills", new java.util.TreeMap<>(data.getSkillLevels()));
        row.put("goldSpent", setup.cost());
        row.put("specialization", setup.option() == null ? "none" : setup.option().id);
        row.put("points", setup.rank());
        row.put("opening", Map.of(
                "hp", caster.getMaxHealth(), "mana", data.getMana(),
                "physical", caster.getAttributeValue(ModAttributes.PHYSICAL_ATTACK),
                "spell", caster.getAttributeValue(ModAttributes.SPELL_POWER),
                "armor", caster.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE),
                "resistance", caster.getAttributeValue(ModAttributes.MAGIC_RESISTANCE),
                "attacksPerSecond", caster.getAttributeValue(ModAttributes.ATTACK_SPEED)));
        row.put("targetHp", lastHp);
        row.put("targetArmor", target.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE));
        row.put("targetResistance", target.getAttributeValue(ModAttributes.MAGIC_RESISTANCE));
        if (lastHp <= 20 || !com.myriad.combat.SkillTargets.ally(caster, ally)
                || !com.myriad.combat.SkillTargets.enemy(caster, target)) {
            throw new IllegalStateException("invalid combat fixture " + setup);
        }
        WATCHING.put(target, this);
    }

    void step(int tick) {
        if (lethal != null) return;
        long time = caster.level().getGameTime();
        observed = tick;
        rotation.input(tick);
        caster.tickAuthoritative(time);
        ally.tickAuthoritative(time);
        Vec3 prior = target.position();
        if (setup.strafe()) {
            // Reverse ordinary strafe keys every 20 ticks. Root, stun, slow and knockback still apply.
            int side = ((tick + 9) / 20) % 2 == 0 ? 1 : -1;
            target.motion().submitMove(new AiMotionController.MoveInput(0, side, false, false, false), time);
        }
        target.tickAuthoritative(time);
        targetTravel += target.position().distanceTo(prior);
        observeTarget(tick, time);
        own.observe();
        partner.observe();
        // Alternate schools. Pressure is external and independent of a target's control state.
        boolean burst = setup.profile().equals("burst");
        if (tick % (burst ? 40 : 20) == 8 && lethal == null) {
            var kind = tick % 40 == 8 ? DamageCalc.Kind.PHYSICAL : DamageCalc.Kind.MAGIC;
            float raw = target.getMaxHealth() * PRESSURE;
            own.strike(target, raw, kind);
            partner.strike(target, raw, kind);
            if (burst) {
                own.strike(target, raw, DamageCalc.Kind.MAGIC);
                partner.strike(target, raw, DamageCalc.Kind.MAGIC);
            }
            // Reactive skills such as a counter can damage the attacker in this same tick.
            sampleLoss(tick);
        }
    }

    private void observeTarget(int tick, long time) {
        sampleLoss(tick);
        var controls = ControlStatusSystem.controls(target);
        if (controls.stun() > 0) stun++;
        if (controls.silence() > 0) silence++;
        if (controls.root() > 0) root++;
        if (controls.active()) controlled++;
        // This is lost progress on actions affected by local time, not universal hard CC.
        actionDelay += Math.max(0, 1 - ActionTime.multiplier(target.getUUID(), time));
    }

    private void sampleLoss(int tick) {
        if (!target.isAlive() || HeroRespawnSystem.isWaiting(target) || target.isSpectator()) lethal = tick;
        float hp = lethal != null ? 0 : target.getHealth();
        if (lastHp > hp) {
            loss += lastHp - hp;
            hits.add(new Hit(tick, lastHp - hp, AbilityRuntime.sourceSkill(),
                    AbilityRuntime.sourceCast(), AbilityRuntime.sourceDirect()));
        }
        lastHp = hp;
    }

    Map<String, Object> report() {
        if (rotation.inputs().isEmpty() || observed == 0) throw new IllegalStateException("no input " + setup);
        if (lethal == null && own.lifeSpent + own.absorbed + partner.lifeSpent + partner.absorbed <= 0) {
            throw new IllegalStateException("all six pressure pulses had no effect " + setup);
        }
        row.put("observedTicks", observed);
        row.put("rotation", rotation.order());
        row.put("sweetReleases", rotation.sweetReleases());
        row.put("targetTravel", targetTravel);
        row.put("lethalTick", lethal);
        row.put("inputs", rotation.inputs());
        row.put("hpLossEvents", hits);
        row.put("hpLoss30", hits.stream().filter(hit -> hit.tick <= 30).mapToDouble(Hit::loss).sum());
        row.put("hpLoss120", loss);
        row.put("remainingHp", lastHp);
        row.put("control", Map.of("stun", stun, "root", root, "silence", silence, "any", controlled,
                "actionDelay", actionDelay));
        row.put("own", own.result());
        row.put("ally", partner.result());
        row.put("displacement", caster.position().distanceTo(start));
        row.put("finalMana", PlayerDataProvider.get(caster).getMana());
        row.put("pendingCast", AbilityRuntime.preparingSkill(caster));
        var cooldowns = new LinkedHashMap<String, Integer>();
        for (var skill : FirstGroupSkills.candidates(setup.role().getId())) {
            if (!skill.isPassive() && PlayerDataProvider.get(caster).skillLevel(skill.getId()) > 0) {
                cooldowns.put(skill.getId(), PlayerDataProvider.get(caster).getCooldown(skill.getId()));
            }
        }
        row.put("cooldowns", cooldowns);
        return row;
    }

    private static final class Pool {
        final AiHeroPlayer actor;
        final float startHp;
        float priorHp;
        float recovered;
        float absorbed;
        float peakShield;
        float lifeSpent;
        int pressureCount;

        Pool(AiHeroPlayer p) {
            actor = p;
            startHp = priorHp = p.getHealth();
        }

        void observe() {
            recovered += Math.max(0, actor.getHealth() - priorHp);
            priorHp = actor.getHealth();
            peakShield = Math.max(peakShield, ModShieldSystem.value(actor));
        }

        void strike(AiHeroPlayer source, float raw, DamageCalc.Kind kind) {
            float shield = ModShieldSystem.value(actor);
            float before = actor.getHealth();
            DamageCalc.dealUncriticalSkillDamage(source, actor, raw, kind, 0);
            absorbed += Math.max(0, shield - ModShieldSystem.value(actor));
            lifeSpent += Math.max(0, before - actor.getHealth());
            pressureCount++;
            observe();
            if (HeroRespawnSystem.isWaiting(actor)) throw new IllegalStateException("pressure killed trial recipient");
        }

        Map<String, Object> result() {
            return Map.of("startHp", startHp, "endHp", actor.getHealth(), "pressureCount", pressureCount,
                    "hpSpent", lifeSpent, "hpRecoveredIncludingRegen", recovered,
                    "shieldAbsorbed", absorbed, "peakShield", peakShield);
        }
    }
}
