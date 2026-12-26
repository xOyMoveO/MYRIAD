"""Chixiao's valor, frontal brace, shield consumption and basic cleaves in single-target L3."""

from math import floor

from combo_calibration import amount, effect


BATTLE_INTENT = "g2_chixiao_pa"
UNBROKEN_WILL = "g2_chixiao_pb"
CLEAVE = "g2_chixiao_n1"
PURSUIT = "g2_chixiao_n2"
PARRY = "g2_chixiao_ma"
WAVE = "g2_chixiao_mb"
LEAP = "g2_chixiao_ua"
WAR_BLADE = "g2_chixiao_ub"


class ChixiaoReplayMixin:
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.valor = 0.0
        self.will_ready = self.burst_until = self.guard_until = self.brace_until = 0
        self.brace_hit = False
        self.parry_decay = 0
        self.blade_until = self.blade_hits = self.sunder_until = 0
        self.blade_last = self.intent_last = -100
        self.wave_valor = 0

    def shared(self, key, default):
        return self.legacy_value(BATTLE_INTENT, key, default, "ChixiaoValor")

    def brace_rule(self, key, default):
        return self.legacy_value(PARRY, key, default, "CrimsonParrySkill")

    def gain(self, value):
        self.valor = min(self.shared("valor_cap", 100), self.valor + value)
        self.record("valor", value=self.valor)

    def vent(self, source):
        value, self.valor = floor(self.valor + 1e-6), 0.0
        self.record("vent", skill=source, valor=value)
        if value >= self.value(BATTLE_INTENT, "valor_threshold"):
            if self.selected_passive() == BATTLE_INTENT:
                self.valor = self.value(BATTLE_INTENT, "retained_valor")
                self.burst_until = self.tick + self.value(BATTLE_INTENT, "burst_duration")
            else:
                self.unbroken("vent_health_threshold")
        return value

    def unbroken(self, threshold):
        if (self.selected_passive() != UNBROKEN_WILL or self.tick < self.will_ready
                or not 0 < self.caster.hp <= self.stats["health"] * self.value(UNBROKEN_WILL, threshold)):
            return
        self.will_ready = self.tick + self.value(UNBROKEN_WILL, "internal_cooldown")
        nominal = amount(effect(self.skills[UNBROKEN_WILL], "shield"), self.ranks[UNBROKEN_WILL], self.stats)
        self.shield(self.caster, nominal, self.value(UNBROKEN_WILL, "shield_duration"), UNBROKEN_WILL)
        self.heal(self.caster, (self.stats["health"] - self.caster.hp)
                  * self.value(UNBROKEN_WILL, "missing_hp_heal"), UNBROKEN_WILL)

    def effective_attack_speed(self):
        rate = 1 + self.value(BATTLE_INTENT, "burst_attack_speed") if self.burst_until > self.tick else 1
        return min(self.attack_speed_max, super().effective_attack_speed() * rate)

    def release(self, skill, step):
        if skill == WAR_BLADE:
            self.empowered_shield = self.valor >= self.value(BATTLE_INTENT, "valor_threshold")
            self.valor = max(self.valor, self.value(skill, "valor_floor"))
            self.blade_until = self.tick + self.value(skill, "bonus_window")
            self.blade_hits = self.value(skill, "bonus_hits")
        elif skill == PARRY:
            self.brace_hit = False
            self.brace_until = self.tick + self.value(skill, "brace_window")
        elif skill == WAVE:
            self.wave_valor = self.vent(skill)
        elif skill == LEAP:
            self.leap_point = self.enemies[0].position
        super().release(skill, step)

    def advance(self):
        # Real ticks, independent of action speed. Absorption does not reset the slope.
        if self.parry_decay:
            remaining, end = self.caster.shields[PARRY]
            self.caster.shields[PARRY] = max(0, remaining - self.parry_decay), end
        super().advance()

    def incoming(self, target, kind, raw):
        if target is not self.caster or target.hp <= 0:
            return super().incoming(target, kind, raw)
        bracing = self.tick < self.brace_until
        rate = self.value(PARRY, "damage_taken_rate") if bracing else 1
        if self.tick < self.guard_until:
            rate *= self.value(PURSUIT, "damage_taken_rate")
        before, absorbed = target.hp, target.absorbed
        super().incoming(target, kind, raw, rate)
        taken = before - target.hp + target.absorbed - absorbed
        gain = taken / self.stats["health"] * 100 * self.shared("valor_per_hp_percent", 2.5)
        if bracing and taken > 0:
            self.brace_hit = True
            gain *= self.brace_rule("brace_valor_multiplier", 2.0)
        if self.selected_passive() == UNBROKEN_WILL:
            gain *= 1 + (1 - before / self.stats["health"]) * 10 * self.value(UNBROKEN_WILL, "valor_gain_per_10_missing")
        self.gain(gain)
        if before > target.hp:
            self.unbroken("drop_health_threshold")

    def on_hit(self, enemy, skill, passive, token):
        if skill == CLEAVE:
            self.gain(self.value(skill, "first_hero_valor"))
        elif skill == PURSUIT:
            self.gain(self.value(skill, "hero_valor"))
            self.guard_until = self.tick + self.value(skill, "guard_duration")
        elif skill == WAR_BLADE:
            self.gain(self.shared("skill_valor", 12))
        if skill != "basic":
            return
        if (passive == BATTLE_INTENT and self.valor >= self.value(passive, "valor_threshold")
                and self.tick - self.intent_last >= self.value(passive, "hit_interval")):
            self.intent_last = self.tick
            bonus = amount(effect(self.skills[passive], "damage"), self.ranks[passive], self.stats)
            if self.valor >= self.shared("valor_cap", 100):
                bonus *= self.value(passive, "full_valor_multiplier")
            self.damage(enemy, bonus, "true", passive, indirect=True)
        if (self.tick < self.blade_until and self.blade_hits
                and self.tick - self.blade_last >= self.value(WAR_BLADE, "bonus_interval")):
            self.blade_hits -= 1
            self.blade_last = self.tick
            self.gain(self.value(WAR_BLADE, "cleave_valor"))
            self.formula_hit(enemy, WAR_BLADE, "segment.bonus_basic", rapid=True, indirect=True)
        else:
            self.gain(self.shared("basic_valor", 8))

    def apply(self, skill, row, token, elapsed, label):
        if row["kind"] == "brace_end":
            vented = self.vent(skill)
            shield = amount(effect(self.skills[skill], "shield"), self.ranks[skill], self.stats)
            shield += self.stats["health"] * self.value(skill, "shield_max_hp_per_valor") * vented
            duration = self.value(skill, "shield_duration")
            self.shield(self.caster, shield, duration, skill)
            if self.caster.hp > 0 and self.brace_rule("shield_linear_decay", 0):
                self.parry_decay = self.caster.shields[skill][0] / duration
            for enemy in self.enemies:
                if self.distance(enemy) <= self.value(skill, "range"):
                    self.formula_hit(enemy, skill, "damage", token=token)
                    per_point = (self.brace_rule("valor_damage_base", 1.2)
                                 + self.brace_rule("valor_damage_growth", .2) * (self.ranks[skill] - 1)
                                 + self.brace_rule("valor_damage_scale", .008) * self.stats["bonus_physical"])
                    if vented:
                        self.damage(enemy, per_point * vented, "true", skill, indirect=True)
                    if self.brace_hit or vented >= self.value(BATTLE_INTENT, "valor_threshold"):
                        self.control(enemy, "stun", self.value(skill, "stun_duration"), skill)
            return
        if row["kind"] == "roar":
            for enemy in self.enemies:
                if self.distance(enemy) <= self.value(skill, "roar_radius"):
                    self.formula_hit(enemy, skill, "segment.primary", token=token)
                    self.control(enemy, "movement_slow", self.value(skill, "roar_slow_duration"), skill,
                                 1 - self.value(skill, "roar_slow_rate"))
            return
        if skill == WAR_BLADE and row["kind"] == "shield" and self.empowered_shield:
            base = amount(effect(self.skills[skill], "shield"), self.ranks[skill], self.stats)
            bonus = self.legacy_value(skill, "empowered_shield_bonus", .25, "WarBladeSkill")
            self.shield(self.caster, base * (1 + bonus), self.value(skill, "shield_duration"), skill)
            return
        if skill == LEAP and row["kind"] == "position":
            self.position = self.leap_point
            self.leap_valor = self.vent(skill)
            self.record("position", skill=LEAP, distanceBlocks=self.distance())
            return
        super().apply(skill, row, token, elapsed, label)
        if skill == PURSUIT and row["kind"] == "position":
            for enemy in self.enemies:
                if self.distance(enemy) <= self.value(skill, "stomp_radius"):
                    enemy.position += min(self.value(skill, "pull_distance"), self.position + 1 - enemy.position)

    def damage(self, enemy, raw, kind, skill, label=None, **kwargs):
        if skill == LEAP:
            raw *= 1 + self.value(LEAP, "damage_bonus_per_10_valor") * self.leap_valor / 10
            execute = self.value(LEAP, "execute_base_ratio") + self.value(LEAP, "execute_per_10_valor") * self.leap_valor / 10
            if enemy.hp < enemy.stats["health"] * execute:
                kind = "true"
        elif skill == WAVE:
            raw *= 1 + self.value(WAVE, "damage_bonus_per_10_valor") * self.wave_valor / 10
        elif self.sunder_until > self.tick:
            raw *= self.legacy_value(WAVE, "sunder_amplify", .15, "ChixiaoValor") + 1
        result = super().damage(enemy, raw, kind, skill, label, **kwargs)
        if skill == WAVE and self.wave_valor >= self.value(BATTLE_INTENT, "valor_threshold"):
            self.sunder_until = self.tick + self.value(WAVE, "sunder_duration")
        return result
