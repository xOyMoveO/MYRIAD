"""Fenjue's heat, red casts, venting, overheat lockout and one burn per target."""

from math import floor

from combo_calibration import amount, effect
from sulan_calibration import dash_hits

EMBER = "g1_fenjue_pa"
LAST_STAND = "g1_fenjue_pb"
SLASH = "g1_fenjue_n1"
STEP = "g1_fenjue_n2"
ARMOR = "g1_fenjue_ub"
CAGE = "g1_fenjue_ma"
BURST = "g1_fenjue_mb"
SEA = "g1_fenjue_ua"


class FenjueReplayMixin:
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.burn = {}
        self.heat = self.initial.get("heat", 0)
        self.lock_until = self.overheat_until = self.heal_ready = 0
        self.hot = set()
        self.vented = 0
        self.centers = {}

    def advance(self):
        if self.tick == self.overheat_until:
            self.heat = 0
        super().advance()

    def execute(self, step):
        skill = self.selected.get(step.get("skill"), step.get("skill"))
        if (self.tick < self.overheat_until and step["action"] == "cast"
                and skill in (SLASH, STEP, CAGE, BURST)):
            return False
        return super().execute(step)

    def effective_attack_speed(self):
        bonus = self.value(EMBER, "overheat_attack_speed") if self.tick < self.overheat_until else 0
        return min(self.attack_speed_max, super().effective_attack_speed() * (1 + bonus))

    def incoming(self, target, kind, raw):
        guard = target is self.caster and self.selected_passive() == LAST_STAND and self.tick < self.overheat_until
        super().incoming(target, kind, raw, self.value(LAST_STAND, "overheat_damage_taken") if guard else 1)

    def try_heal(self):
        lost = self.stats["health"] - self.caster.hp
        if self.selected_passive() == EMBER and self.tick >= self.heal_ready and lost > .01:
            self.heal_ready = self.tick + self.value(EMBER, "heal_internal_cooldown")
            self.heal(self.caster, lost * self.value(EMBER, "heal_lost_hp_rate"), EMBER)

    def release(self, skill, step):
        threshold = self.value(EMBER, "red_blade_threshold")
        hot = self.heat >= threshold
        if hot:
            self.hot.add((skill, self.tick))
        if skill == ARMOR:
            self.overheat_until = 0
            self.heat = self.value(skill, "lock_heat") if hot else threshold
            self.lock_until = self.tick + self.value(skill, "lock_duration") if hot else 0
        elif skill in (BURST, SEA) and hot:
            self.vented = self.heat
            if self.tick >= self.lock_until:
                self.overheat_until = self.heat = 0
            self.try_heal()
        elif self.tick >= self.lock_until:
            gain = self.value(skill, "heat_gain_normal" if skill in (SEA, BURST) else "heat_gain")
            self.heat = min(self.heat + gain, self.value(EMBER, "heat_max"))
            if self.heat == self.value(EMBER, "heat_max"):
                self.overheat_until = self.tick + self.value(EMBER, "overheat_duration")
        self.record("heat", skill=skill, heat=self.heat, enhanced=hot)
        if skill in (CAGE, SEA):
            self.centers[skill, self.tick] = step.get("pointBlocks", self.enemies[0].position)
        if hot and skill == SLASH:
            row = {"kind": "damage", "effect": "segment.chain", "radius": "wave_range", "area": True}
            self.after_action(self.value(SLASH, "wave_hit_tick"), self.apply, skill, row, (skill, self.tick), 0, "wave")
        super().release(skill, step)

    def damage(self, enemy, raw, kind, skill, label=None, rapid=False, indirect=False, token=None):
        if skill == BURST and token in self.hot:
            raw *= 1 + min(self.value(skill, "vent_max_bonus"),
                           floor(self.vented / 10) * self.value(skill, "vent_bonus_per_10_heat"))
            if self.distance(enemy) <= self.value(skill, "inner_slow_radius"):
                self.control(enemy, "movement_slow", self.value(skill, "inner_slow_duration"), skill,
                             1 - self.value(skill, "inner_slow_rate"))
        if skill == SEA and token in self.hot:
            over = self.vented == self.value(EMBER, "heat_max")
            raw *= 1 + self.value(skill, "overheat_landing_bonus" if over else "red_landing_bonus")
            if over:
                self.control(enemy, "stun", self.value(skill, "overheat_stun_duration"), skill)
            else:
                self.control(enemy, "movement_slow", self.value(skill, "red_slow_duration"), skill,
                             1 - self.value(skill, "red_slow_rate"))
        if skill == SLASH and label == "wave":
            self.control(enemy, "movement_slow", self.value(skill, "wave_slow_duration"), skill,
                         1 - self.value(skill, "wave_slow_rate"))
        return super().damage(enemy, raw, kind, skill, label, rapid, indirect, token)

    def on_hit(self, enemy, skill, passive, token):
        super().on_hit(enemy, skill, passive, token)
        if passive == LAST_STAND and skill == "basic":
            tiers = min(self.heat // self.value(passive, "heat_step"), self.value(passive, "max_tiers"))
            if tiers:
                bonus = amount(effect(self.skills[passive], "segment.bonus_basic"), self.ranks[passive], self.stats)
                self.damage(enemy, tiers * bonus, "physical", passive, rapid=True, indirect=True)
        if (passive != EMBER or skill == "basic"
                or self.heat < self.value(EMBER, "red_blade_threshold") and token not in self.hot):
            return
        deadline = self.tick + self.value(EMBER, "burn_duration")
        existing = self.burn.get(enemy)
        if existing is not None and existing[0] > self.tick:
            self.try_heal()
            existing[0] = deadline
            self.record("burn_refreshed", skill=EMBER, target=self.enemies.index(enemy), untilTick=deadline)
            return
        formula = effect(self.skills[EMBER], "segment.burn")
        state = [deadline, amount(formula, self.ranks[EMBER], self.stats)]
        self.burn[enemy] = state
        self.record("burn_started", skill=EMBER, target=self.enemies.index(enemy), untilTick=deadline)
        self.later(self.value(EMBER, "pulse_interval"), self.burn_pulse, enemy, state)

    def burn_pulse(self, enemy, state):
        if self.burn.get(enemy) is not state or enemy.hp <= 0 or self.tick > state[0]:
            return
        self.damage(enemy, state[1], "true", EMBER, "burn", rapid=True, indirect=True)
        self.later(self.value(EMBER, "pulse_interval"), self.burn_pulse, enemy, state)

    def apply(self, skill, row, token, elapsed, label):
        kind = row["kind"]
        if kind == "dash_hit":
            dash_hits(self, skill, row, token, label)
        elif kind == "fire_sea":
            center = self.centers.pop(token)
            self.position = center
            self.record("position", skill=skill, distanceBlocks=self.distance())
            radius = self.value(skill, "enhanced_radius" if token in self.hot else "impact_radius")
            for enemy in self.enemies:
                if abs(enemy.position - center) <= radius:
                    self.formula_hit(enemy, skill, "segment.landing", token=token, label=label or "landing")
            self.start_field(skill, center, radius)
        elif kind == "lava_field":
            self.start_field(skill, self.centers.pop(token), self.value(skill, "radius"))
        elif kind == "shield" and token in self.hot:
            base = amount(effect(self.skills[skill], "shield"), self.ranks[skill], self.stats)
            self.shield(self.caster, base * self.value(skill, "enhanced_shield_multiplier"),
                        self.value(skill, "shield_duration"), skill)
        elif kind == "armor_pulse":
            value, expires = self.caster.shields.get(skill, (0, 0))
            if value > 0 and self.tick < expires:
                self.pulse(skill, "segment.shield_pulse", self.position, self.value(skill, "radius"))
        else:
            super().apply(skill, row, token, elapsed, label)

    def start_field(self, skill, center, radius):
        interval = self.value(skill, "pulse_interval")
        duration = self.value(skill, "field_duration")
        for tick in range(interval, duration + 1, interval):
            self.later(tick, self.pulse, skill, "segment.pulse", center, radius)
        if skill == CAGE:
            for tick in range(0, duration + 1, self.value(skill, "refresh_interval")):
                self.later(tick, self.cage_slow, skill, center, radius)

    def pulse(self, skill, effect_id, center, radius):
        for enemy in self.enemies:
            if abs(enemy.position - center) <= radius:
                self.formula_hit(enemy, skill, effect_id, rapid=True, indirect=True, label="pulse")

    def cage_slow(self, skill, center, radius):
        for enemy in self.enemies:
            if abs(enemy.position - center) <= radius:
                self.control(enemy, "movement_slow", self.value(skill, "slow_duration"), skill,
                             1 - self.value(skill, "slow_rate"))
