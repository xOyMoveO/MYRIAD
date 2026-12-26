"""Single-axis motion and per-target passive timing for Sulan's frozen scenarios."""

from math import ceil

from combo_calibration import amount, effect

WALK = "g1_sulan_pa"
COMBO = "g1_sulan_pb"
MARK = "g1_sulan_n2"
THRUST = "g1_sulan_n1"
EYE_DASH = "g1_sulan_ua"
DOMAIN = "g1_sulan_ub"


def dash_hits(replay, skill, row, token, label):
    start = replay.position
    direction = 1 if replay.enemies[0].position >= start else -1
    distance = replay.value(skill, "dash_range")
    duration = replay.value(skill, "dash_duration")
    speed = distance / duration
    padding = replay.value(skill, "path_radius")
    for target in replay.enemies:
        ahead = (target.position - start) * direction
        if -padding <= ahead <= distance + padding:
            due = max(1, ceil((ahead - padding) / speed))
            def hit(enemy=target):
                replay.formula_hit(enemy, skill, row["effect"], token=token, label=label)
            replay.after_action(due, hit)

    def finish():
        replay.position = start + direction * distance
        replay.record("position", skill=skill, distanceBlocks=replay.distance())

    replay.after_action(duration, finish)


class SulanReplayMixin:
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.walk_ready = (self.selected_passive() == WALK
                           and self.initial.get("naturalTravel", 0) >= self.value(WALK, "charge_distance"))
        self.combo_until = 0
        self.eye = None
        self.eye_until = 0

    def execute(self, step):
        skill = self.selected.get(step.get("skill"), step.get("skill"))
        if (skill == EYE_DASH and step["action"] == "cast"
                and (self.eye is None or self.tick >= self.eye_until
                     or abs(self.eye - self.position) > self.value(skill, "dash_range"))):
            return False
        return super().execute(step)

    def detonate(self):
        self.eye = None
        if self.selected_passive() == COMBO:
            self.combo_until = self.tick + self.value(COMBO, "ready_window")
            self.record("combo_ready", skill=COMBO, untilTick=self.combo_until)

    def on_hit(self, enemy, skill, passive, token):
        if skill != "basic":
            return
        if passive == WALK and self.walk_ready:
            self.walk_ready = False
        elif passive == COMBO and self.tick < self.combo_until:
            self.combo_until = 0
            self.reduce_cooldown(MARK, self.value(COMBO, "w_cooldown_reduction"))
        else:
            return
        self.formula_hit(enemy, passive, "segment.bonus_basic", rapid=True, indirect=True)
        self.control(enemy, "movement_slow", self.value(passive, "slow_duration"), passive,
                     1 - self.value(passive, "slow_rate"))

    def impact(self, skill, row, enemy, index, token, label):
        super().impact(skill, row, enemy, index, token, label)
        if skill == MARK and enemy.hp > 0:
            self.eye = enemy.position + (1 if enemy.position >= self.position else -1) * self.value(skill, "behind_hero_offset")
            self.eye_until = self.tick + self.value(WALK, "wind_eye_duration")
            self.record("wind_eye", skill=MARK, point=self.eye, untilTick=self.eye_until)

    def apply(self, skill, row, token, elapsed, label):
        kind = row["kind"]
        if kind == "dash_hit":
            dash_hits(self, skill, row, token, label)
            if self.eye is not None and self.tick < self.eye_until and abs(self.eye - self.position) <= self.value(skill, "dash_range"):
                center = self.eye
                self.detonate()
                for enemy in self.enemies:
                    if abs(enemy.position - center) <= self.value(skill, "vortex_radius"):
                        self.formula_hit(enemy, skill, "segment.splash", token=token, rapid=True, indirect=True)
                        self.control(enemy, "movement_slow", self.value(skill, "vortex_slow_duration"), skill,
                                     1 - self.value(skill, "vortex_slow_rate"))
        elif kind == "returning_blade":
            self.later(1, self.returning_blade, skill, token, label, self.position,
                       1 if self.enemies[0].position >= self.position else -1, 0, False, set())
        elif kind == "eye_dash":
            if self.eye is None or self.tick >= self.eye_until:
                return
            duration = max(3, min(6, ceil(abs(self.eye - self.position) / 3)))
            self.motion = (skill, self.action_progress + duration)
            self.after_action(duration, self.finish_leg, skill, token, self.eye, label)
        elif kind == "follow_field":
            for enemy in self.enemies:
                if self.distance(enemy) <= self.value(skill, "radius"):
                    self.control(enemy, "movement_slow", self.value(skill, "status_duration"), skill,
                                 1 - self.value(skill, "slow_rate"))
            if elapsed == self.value(skill, "field_duration"):
                # Two lateral eyes from R-B converge at the end of the field. This is
                # the unimpeded 1-D case. Apply the second hit's explicit decay.
                self.detonate()
                for enemy in self.enemies:
                    if self.distance(enemy) <= self.value(skill, "converge_burst_radius"):
                        formula = effect(self.skills[skill], "segment.splash")
                        for scale in effect(self.skills[skill], "repeat_scaling")[:2]:
                            self.damage(enemy, amount(formula, self.ranks[skill], self.stats) * scale,
                                        formula["kind"], skill, rapid=True, indirect=True)
        else:
            super().apply(skill, row, token, elapsed, label)

    def finish_leg(self, skill, token, point, label):
        start = self.position
        self.position = point
        self.record("position", skill=skill, distanceBlocks=self.distance())
        self.detonate()
        for index, enemy in enumerate(self.enemies):
            if min(start, point) <= enemy.position <= max(start, point) or self.distance(enemy) <= self.value(skill, "impact_radius"):
                self.impact(skill, {"effect": "damage", "movementSlow": ["movement_rate", "slow_duration"]},
                            enemy, index, token, label)

    def returning_blade(self, skill, token, label, position, direction, travelled, returning, hit):
        speed = self.value(skill, "projectile_speed")
        reach = self.value(skill, "range")
        padding = self.value(skill, "projectile_radius")
        if returning:
            delta = self.position - position
            next_position = position + max(-speed, min(speed, delta))
        else:
            delta = min(speed, reach - travelled)
            next_position = position + direction * delta
            travelled += delta
        low, high = sorted((position, next_position))
        for enemy in self.enemies:
            if enemy not in hit and low - padding <= enemy.position <= high + padding:
                hit.add(enemy)
                leg = "return" if returning else "outbound"
                self.formula_hit(enemy, skill, "segment.out_and_back", token=token, label=label or leg)
        if returning and next_position == self.position:
            return
        if not returning and travelled >= reach:
            returning, hit = True, set()
        # This synthetic flight is independent from the actor and has no applied projectile slow.
        self.later(1, self.returning_blade, skill, token, label, next_position, direction, travelled, returning, hit)
