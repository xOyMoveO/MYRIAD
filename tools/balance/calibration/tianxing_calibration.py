"""Tianxing's effective-basic marks, derived hits and fixed lightning zones."""

from combo_calibration import amount, effect


THIRD = "g1_tianxing_pa"
RESONANCE = "g1_tianxing_pb"
BLINK = "g1_tianxing_n1"
ARC = "g1_tianxing_n2"
GUARD = "g1_tianxing_ma"
SLASH = "g1_tianxing_mb"
NINE = "g1_tianxing_ua"
JUDGMENT = "g1_tianxing_ub"


class TianxingReplayMixin:
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.thunder_target = None
        self.thunder_mark_tick = 0
        self.thunder_marks = 0
        self.resonance_expires = self.resonance_recovers = 0
        self.guard_expires = 0
        self.charged = {}
        self.immune_until = {}
        self.haste_until = 0
        self.lightning_point = None
        # Independent scripts declare the exact number of co-linear secondary targets.
        if self.initial.get("splashTargets"):
            for offset in self.initial["splashTargets"]:
                self.enemies.append(type(self.enemies[0])(
                    self.target_stats, self.target_stats["health"], self.initial["distance"] + offset))

    def get_thunder(self, skill, field):
        return effect(self.skills[skill], field)

    def circuit(self, name, legacy):
        return self.legacy_value(THIRD, name, legacy, "ThunderCircuit")

    def effective_attack_speed(self):
        bonus = self.value(THIRD, "paralysis_attack_speed") if self.tick < self.haste_until else 0
        return min(self.attack_speed_max, super().effective_attack_speed() * (1 + bonus))

    def stacks(self, enemy):
        count, expires = self.charged.get(enemy, (0, 0))
        return count if self.tick < expires else 0

    def add_charge(self, enemy):
        if enemy.hp <= 0:
            return
        count = self.stacks(enemy) + 1
        if count < self.circuit("charged_cap", 3):
            self.charged[enemy] = count, self.tick + self.get_thunder(THIRD, "charged_duration")
            return
        self.charged.pop(enemy, None)
        damage = (self.circuit("paralysis_base", 38) + (self.level - 1) * self.circuit("paralysis_per_level", 4)
                  + self.stats["total_spell"] * self.circuit("paralysis_spell_scale", .30))
        self.damage(enemy, damage, "magic", "thunder_circuit", indirect=True, rapid=True)
        if self.tick >= self.immune_until.get(enemy, 0):
            self.immune_until[enemy] = self.tick + self.get_thunder(THIRD, "paralysis_immune_window")
            self.control(enemy, "stun", self.get_thunder(THIRD, "paralysis_stun"), "thunder_circuit")
        else:
            self.control(enemy, "movement_slow", self.circuit("immune_slow_ticks", 16), "thunder_circuit",
                         1 - self.circuit("immune_slow_rate", .30))
        self.reduce_cooldown(BLINK, self.get_thunder(THIRD, "paralysis_q_refund"))
        if self.selected_passive() == THIRD:
            self.formula_hit(enemy, THIRD, "segment.primary", rapid=True, indirect=True)
            self.haste_until = self.tick + self.value(THIRD, "paralysis_attack_speed_duration")
        elif self.selected_passive() == RESONANCE and self.tick >= self.resonance_recovers:
            self.resonance_expires = self.tick + self.get_thunder(RESONANCE, "ready_window")
            self.resonance_recovers = self.tick + self.get_thunder(RESONANCE, "internal_cooldown")
            self.record("resonance_ready", skill=RESONANCE, endTick=self.resonance_expires)

    def thunder_damage(self, enemy, skill):
        if skill == RESONANCE:
            self.formula_hit(enemy, skill, "segment.primary", rapid=True, indirect=True)
            self.mana = min(self.stats["mana"], self.mana + self.get_thunder(skill, "mana_restore"))
            self.reduce_cooldown(ARC, self.get_thunder(skill, "w_cooldown_refund"))
        self.add_charge(enemy)
        radius = self.get_thunder(skill, "splash_radius")
        limit = self.get_thunder(skill, "splash_limit")
        secondary = [target for target in self.enemies if target is not enemy and target.hp > 0
                     and self.stacks(target) > 0 and abs(target.position - enemy.position) <= radius]
        for target in secondary[:limit]:
            self.formula_hit(target, skill, "segment.splash", rapid=True, indirect=True)

    def on_hit(self, enemy, skill, passive, token):
        super().on_hit(enemy, skill, passive, token)
        if passive == THIRD and skill == "basic":
            if self.tick - self.thunder_mark_tick > self.get_thunder(THIRD, "hit_window"):
                self.thunder_marks = 0
            self.thunder_target, self.thunder_mark_tick = enemy, self.tick
            self.thunder_marks += 1
            triggered = self.thunder_marks == self.get_thunder(THIRD, "hit_count")
            if triggered:
                self.thunder_marks = 0
            self.record("thunder_mark", skill=THIRD, count=self.thunder_marks, triggered=triggered,
                        target=self.enemies.index(enemy))
            if triggered:
                self.thunder_damage(enemy, THIRD)
        if passive == RESONANCE and skill == "basic" and self.tick < self.resonance_expires:
            self.resonance_expires = 0
            self.thunder_damage(enemy, RESONANCE)

    def release(self, skill, step):
        if skill == BLINK:
            self.position = self.enemies[0].position
            self.record("position", skill=BLINK, distanceBlocks=self.distance())
        elif skill == GUARD:
            self.guard_expires = self.tick + self.get_thunder(GUARD, "guard_duration")
        elif skill == NINE:
            self.lightning_point = self.enemies[0].position
        super().release(skill, step)

    def incoming(self, target, kind, raw):
        if target is self.caster and kind != "true" and self.tick < self.guard_expires:
            adjusted = raw * self.get_thunder(GUARD, "damage_taken_rate")
            self.record("damage_reduced", skill=GUARD, damageKind=kind, rawHp=raw, rawHpAfterGuard=adjusted)
            super().incoming(target, kind, raw, self.get_thunder(GUARD, "damage_taken_rate"))
            return
        super().incoming(target, kind, raw)

    def apply(self, skill, row, token, elapsed, label):
        if skill == NINE:
            if row["kind"] == "strike_schedule":
                warning = self.get_thunder(NINE, "warning")
                interval = self.get_thunder(NINE, "strike_interval")
                strikes = self.get_thunder(NINE, "strikes")
                for strike in range(strikes):
                    due = warning + strike * interval
                    self.later(due, self.apply, skill, {"kind": "damage", "effect": "segment.pulse"}, token, 0, label)
                self.later(due, self.apply, skill, {"kind": "control"}, token, 0, label)
                return
            radius = self.get_thunder(NINE, "radius")
            for index, enemy in enumerate(self.enemies):
                if enemy.hp > 0 and abs(enemy.position - self.lightning_point) <= radius:
                    if row["kind"] == "control":
                        self.control(enemy, "root", self.get_thunder(NINE, "root_duration"), NINE)
                    else:
                        self.impact(skill, row, enemy, index, token, label)
            return
        super().apply(skill, row, token, elapsed, label)

    def impact(self, skill, row, enemy, index, token, label):
        if skill == GUARD:
            self.formula_hit(enemy, skill, row["effect"], rapid=True, indirect=True)
            self.add_charge(enemy)
            return
        if skill == JUDGMENT:
            count = self.stacks(enemy)
            self.charged.pop(enemy, None)
            formula = self.value(skill, "segment.primary")
            raw = amount(formula, self.ranks[skill], self.stats) * (1 + count * self.value(skill, "bonus_per_charged"))
            self.damage(enemy, raw, formula["kind"], skill, token=token, label=label)
            self.control(enemy, "stun", self.value(skill, "charged_stun_duration" if count else "stun_duration"), skill)
            return
        first_contact = skill == ARC and enemy.hp > 0
        if skill == SLASH and self.stacks(enemy) >= 2:
            formula = self.value(skill, "damage")
            raw = amount(formula, self.ranks[skill], self.stats) * (1 + self.value(skill, "charged_bonus_rate"))
            self.damage(enemy, raw, formula["kind"], skill, token=token, label=label)
            self.control(enemy, "root", self.value(skill, "root_duration"), skill)
        else:
            super().impact(skill, row, enemy, index, token, label)
        if skill in (NINE, BLINK, SLASH, ARC):
            self.add_charge(enemy)
        if first_contact:
            for other in self.enemies:
                if (other is not enemy and other.hp > 0 and self.stacks(other) > 0
                        and abs(other.position - enemy.position) <= self.get_thunder(ARC, "chain_radius")):
                    self.formula_hit(other, ARC, "segment.chain", rapid=True, indirect=True)
