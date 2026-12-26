"""Single-target centerline contacts after Cendu's forward movement, using the exposed distances."""

from math import copysign

from combo_calibration import Replay, amount, effect


KEEP = "cendu_keep_distance"
BRACE = "cendu_brace_shore"
THRUST = "cendu_sidestep_thrust"
CLOSE = "cendu_close_crossing"
BREAK = "cendu_break_tide"
MEASURE = "cendu_measure_tide"


class CenduReplay(Replay):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.charges = self.value(THRUST, "max_charges")
        self.next_charge = 0
        self.heading = 1

    def release(self, skill, step):
        if skill in (THRUST, BREAK):
            self.heading = copysign(1, self.enemies[0].position - self.position)
        if skill == THRUST:
            if self.charges == self.value(skill, "max_charges"):
                self.next_charge = self.tick + self.cooldown(skill)
            self.charges -= 1
            self.ready[skill] = self.tick if self.charges else self.next_charge
            self.record("charges", skill=skill, remaining=self.charges, nextCharge=self.next_charge)
        super().release(skill, step)

    def advance(self):
        if self.next_charge and self.tick >= self.next_charge:
            self.charges += 1
            self.next_charge = (self.tick + self.cooldown(THRUST)
                                if self.charges < self.value(THRUST, "max_charges") else 0)
        super().advance()

    def zone(self, enemy):
        surface = max(0, self.distance(enemy) - self.initial["targetCollisionDistanceAllowance"])
        if self.value(KEEP, "perfect") <= surface <= self.value(KEEP, "perfect_end"):
            return "perfect"
        if surface >= self.value(KEEP, "tip"):
            return "tip"
        return "shaft" if surface < self.value(KEEP, "normal") else "normal"

    def damage(self, enemy, raw, kind, skill, label=None, **kwargs):
        zone = self.zone(enemy)
        if skill == "basic" and zone != "normal":
            raw *= self.value(KEEP, "shaft_scale" if zone == "shaft" else "tip_scale")
        if skill == BREAK:
            zone = "tip"
        if skill == CLOSE:
            edge = self.legacy_value(CLOSE, "edge", 3.6, "CloseCrossing.EDGE")
            outer = self.distance(enemy) - self.initial["targetCollisionDistanceAllowance"] >= edge
            zone = "tip" if outer else "shaft"
            if not outer:
                raw = amount(effect(self.skills[CLOSE], "damage"), self.ranks[CLOSE], self.stats)
        if self.selected_passive() == KEEP and zone in ("perfect", "tip"):
            raw *= 1 + self.value(KEEP, zone + "_damage_bonus")
        hit = super().damage(enemy, raw, kind, skill, label, **kwargs)
        if hit and self.selected_passive() == BRACE and zone == "shaft":
            size = amount(effect(self.skills[BRACE], "shield"), self.ranks[BRACE], self.stats)
            if skill == "basic":
                size *= self.value(BRACE, "basic_scale")
            self.shield(self.caster, size, self.value(BRACE, "shield_duration"), BRACE)
        return hit

    def apply(self, skill, row, token, elapsed, label):
        enemy = self.enemies[0]
        if row["kind"] in ("thrust", "cross"):
            travel = self.value(skill, "dash_range")
            if skill == BREAK:
                # Crossing stops at the first target surface. Thrust passes through
                # and reacquires a target at the end of the unobstructed dash.
                travel = min(travel, max(0, self.distance(enemy) - self.initial["targetCollisionDistanceAllowance"]))
            self.position += travel * self.heading
            self.record("position", skill=skill, distanceBlocks=self.distance())
            reach = self.value(skill, "strike_range" if skill == THRUST else "thrust_range")
            if self.distance(enemy) <= reach + self.initial["targetCollisionDistanceAllowance"]:
                self.formula_hit(enemy, skill, "damage" if skill == THRUST else "thrust", token=token, label=label)
            return
        if skill == MEASURE and self.zone(enemy) in ("tip", "perfect"):
            row = {**row, "effect": "tip"}
        super().apply(skill, row, token, elapsed, label)
