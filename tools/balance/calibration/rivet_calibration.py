"""Rivet's free-lane charge. A wall or live anchor is never assumed by the default script."""

from math import copysign

from combo_calibration import Replay


HAMMER = "rivet_impact_hammer"
CHARGE = "rivet_breach_charge"
HOLD = "rivet_hold_protocol"


class RivetReplay(Replay):
    def release(self, skill, step):
        if skill == HOLD and self.conditions.get("casterInAnchorZone"):
            self.zone_until = self.tick + self.value(skill, "zone_duration")
        super().release(skill, step)

    def incoming(self, target, kind, raw):
        inside = target is self.caster and self.tick < getattr(self, "zone_until", 0)
        super().incoming(target, kind, raw, self.value(HOLD, "incoming_damage_factor") if inside else 1)

    def apply(self, skill, row, token, elapsed, label):
        if skill == CHARGE:
            steps = self.value(skill, "motion_duration")
            self.contact_radius = self.legacy_value(skill, "contact_radius", .45, "BreachCharge")
            delta = copysign(self.value(skill, "dash_range") / steps,
                             self.enemies[0].position - self.position)
            self.after_action(1, self.charge_step, delta, steps, token, label, None)
            return
        super().apply(skill, row, token, elapsed, label)

    def charge_step(self, step, remaining, token, label, separation):
        enemy = self.enemies[0]
        self.position += step
        if separation is None and enemy.hp > 0 and self.distance(enemy) <= self.contact_radius + self.initial["targetCollisionDistanceAllowance"]:
            if self.formula_hit(enemy, CHARGE, "direct_hit", token=token, label=label):
                separation = enemy.position - self.position
        if separation is not None and enemy.hp > 0:
            enemy.position = self.position + separation
        if remaining > 1:
            self.after_action(1, self.charge_step, step, remaining - 1, token, label, separation)
        else:
            self.record("position", skill=CHARGE, distanceBlocks=self.distance(), carried=separation is not None)

    def impact(self, skill, row, enemy, index, token, label):
        before = enemy.hp
        super().impact(skill, row, enemy, index, token, label)
        if skill == HAMMER and 0 < enemy.hp < before:
            enemy.position += copysign(self.value(HAMMER, "push"), enemy.position - self.position)
