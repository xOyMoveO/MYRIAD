"""Ink arrays and player-by-player spirit support for the #113 formation replay."""

from collections import defaultdict
from math import ceil, cos, hypot, pi, sin
from combo_calibration import amount, effect
from formation_calibration import FormationReplay


class MageSupportReplayMixin:
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.entered_fields = defaultdict(set)
        self.echo_marks = {}
        self.tether_breaks = set()

    def rule(self, skill, field, prior):
        """Read the current export, or the f5f635b5 value for fields missing from the old export."""
        return self.legacy_value(skill, field, prior, self.skills[skill]["implementation"])

    def level_amount(self, skill, field, prior):
        old = dict(zip(("base", "levelGrowth", "spellScale"), prior, strict=True))
        formula = self.rule(skill, field, old)
        return (formula["base"] + (self.level - 1) * formula["levelGrowth"]
                + self.stats["total_spell"] * formula["spellScale"])

    def execute(self, step):
        if self.tick < step.get("notBeforeTick", 0):
            return False
        return super().execute(step)

    def ally_position(self):
        if self.conditions.get("noAllies") or self.allies[0].hp <= 0:
            return self.position
        return self.allies[0].position

    def grant_reception(self, skill, row, token, elapsed, label):
        if row["target"] == "aimed_ally" and self.conditions.get("noAllies"):
            row = {**row, "target": "self"}
        elif row["target"] == "aimed_ally":
            row = {**row, "target": "primary"}
        super().apply(skill, row, token, elapsed, label)

    def apply(self, skill, row, token, elapsed, label):
        if not self.meets(row.get("requires")):
            return
        kind = row["kind"]
        if kind in ("heal", "shield", "guard"):
            self.grant_reception(skill, row, token, elapsed, label)
        elif kind == "motion_endpoint":
            self.position = self.formation_points[token]
            self.record("position", skill=skill, endpointBlocks=self.position)
        elif kind == "tether_check":
            self.check_tether(skill, token, elapsed, label)
        elif kind == "portal_ready":
            self.record("portal_ready", skill=skill, usableUntilTick=self.tick + self.value(skill, "portal_duration"))
        elif row.get("center"):
            self.field(skill, row, token, elapsed, label)
        else:
            super().apply(skill, row, token, elapsed, label)

    def field(self, skill, row, token, elapsed, label):
        center = self.formation_points[token] if row["center"] == "point" else self.position
        radius = self.value(skill, row["radius"])
        for index, enemy in enumerate(self.enemies):
            remaining = self.probe["fieldStayTicks"][index] if self.probe else None
            if enemy.hp <= 0 or abs(enemy.position - center) > radius or remaining is not None and elapsed > remaining:
                continue
            if row.get("firstEntry"):
                if index in self.entered_fields[token]:
                    continue
                self.entered_fields[token].add(index)
            self.impact(skill, row, enemy, index, token, label)

    def movement_control(self, enemy, skill, rate, duration):
        self.control(enemy, "movement_slow", self.value(skill, duration), skill, self.value(skill, rate))

    def impact(self, skill, row, enemy, index, token, label):
        if not any(key in row for key in ("derived", "movementOnly", "unconditionalControl")):
            return super().impact(skill, row, enemy, index, token, label)
        if not row.get("movementOnly"):
            derived = row.get("derived", False)
            self.formula_hit(enemy, skill, row["effect"], token=token, label=label, rapid=derived, indirect=derived)
        if "root" in row:
            self.control(enemy, "root", self.value(skill, row["root"]), skill)
        if "movementSlow" in row:
            self.movement_control(enemy, skill, *row["movementSlow"])

    def check_tether(self, skill, token, elapsed, label):
        if token in self.tether_breaks:
            return
        enemy = self.enemies[0]
        if enemy.hp <= 0 or self.distance(enemy) > self.value(skill, "range") or self.tick == self.initial.get("tetherBreakTick"):
            self.tether_breaks.add(token)
            self.record("tether_broken", skill=skill, target=0)
        elif elapsed == self.value(skill, "tether_duration"):
            self.formula_hit(enemy, skill, "segment.tether", token=token, label=label)
            self.movement_control(enemy, skill, "movement_rate", "slow_duration")

    def advance(self):
        if self.channel and self.tick == self.initial.get("interruptAtTick"):
            skill, _, _, paid = self.channel
            self.channel = None
            self.record("cancelled", skill=skill, channel="windup", paid=paid, reason="enemy_stun")
        super().advance()

    def act(self):
        start = self.initial.get("interruptAtTick")
        if start is not None and start <= self.tick < start + self.initial.get("interruptStunTicks", 8):
            return
        super().act()

    def support_reading(self, target):
        reading = super().support_reading(target)
        label = self.target_label(target)
        relevant = [event for event in self.events if event.get("target") == label]
        shields = [event for event in relevant if event["event"] == "shield"]
        return {**reading, "newShieldHp": sum(event["newShieldHp"] for event in shields),
                "healOverflowHp": sum(event["overhealHp"] for event in relevant if event["event"] == "heal"),
                "sameSourceRefreshesWithoutGain": sum(event["newShieldHp"] == 0 for event in shields)}


class QingluoReplay(MageSupportReplayMixin, FormationReplay):
    """Use the same recipient roster and source-isolated shields as other support jobs."""

    def value(self, skill, source):
        if source == "refresh_interval" and not any(
                item["id"] == f"{skill}.{source}" for item in self.skills[skill]["effects"]):
            return self.legacy_value(skill, source, 20, "HeartPillArraySkill.release")
        return super().value(skill, source)

    def heal(self, target, nominal, skill, trigger=True):
        if target is self.caster and skill.startswith("g2_qingluo_"):
            nominal *= self.rule(skill, "self_support_ratio", 1.0)
        return super().heal(target, nominal, skill, trigger)

    def shield(self, target, nominal, duration, skill, trigger=True):
        if target is self.caster and skill.startswith("g2_qingluo_"):
            nominal *= self.rule(skill, "self_support_ratio", 1.0)
        return super().shield(target, nominal, duration, skill, trigger)

    def placement(self, skill):
        # Array and Grove are ground-targeted at the pressured ally, not the retreating enemy.
        if skill in ("g2_qingluo_ma", "g2_qingluo_ua"):
            return self.ally_position()
        return super().placement(skill)

    def cast_distance(self, skill):
        if skill in ("g2_qingluo_ma", "g2_qingluo_mb", "g2_qingluo_n1", "g2_qingluo_ua"):
            return abs(self.ally_position() - self.position)
        return super().cast_distance(skill)

    def grant_reception(self, skill, row, token, elapsed, label):
        if row["target"] == "ally":
            row = {**row, "target": "aimed_ally"}
        if row.get("refresh"):
            base = amount(effect(self.skills[skill], "shield"), self.ranks[skill], self.stats)
            # Before this change the four repeats were at full strength.
            nominal = base * self.rule(skill, "refresh_ratio", 1.0)
            for target in self.supports(row, token, elapsed):
                self.shield(target, nominal, self.value(skill, "shield_duration"), skill)
            return
        super().grant_reception(skill, row, token, elapsed, label)

    def support_passive(self, target):
        passive = self.selected_passive()
        if passive == "g2_qingluo_pb" and self.herbal_stacks:
            restored = self.value(passive, "mana_per_stack") * self.herbal_stacks
            self.mana = min(self.stats["mana"], self.mana + restored)
        super().support_passive(target)

    def impact(self, skill, row, enemy, index, token, label):
        super().impact(skill, row, enemy, index, token, label)
        if skill == "g2_qingluo_n2":
            heal = amount(effect(self.skills[skill], "heal"), self.ranks[skill], self.stats)
            for target in self.supports({"target": "allies", "includeSelf": True}, token):
                position = self.position if target is self.caster else target.position
                if abs(position - enemy.position) <= self.value(skill, "splash_heal_radius"):
                    self.heal(target, heal, skill)

    def apply(self, skill, row, token, elapsed, label):
        if row["kind"] != "grove_bloom":
            return super().apply(skill, row, token, elapsed, label)
        # Only the three guaranteed buds, stationary actors and expiry detonation.
        w = "g2_qingluo_n2"
        heal = self.level_amount(w, "bloom_heal", (65, 4, .45))
        damage = self.level_amount(w, "bloom_damage", (45, 3, .30))
        count = self.rule(skill, "spawn_count", 3)
        spawn = self.rule(skill, "spawn_radius", 3.2)
        radius = self.rule(w, "bloom_radius", 4.5)
        scale = self.value(skill, "overlap_decay")
        center = self.formation_points[token]
        buds = [(center + spawn * cos(i * 2 * pi / count), spawn * sin(i * 2 * pi / count)) for i in range(count)]
        allies = self.supports({"target": "allies", "includeSelf": True}, token, self.value(skill, "field_duration"))
        for target in [*allies, *self.enemies]:
            position = self.position if target is self.caster else target.position
            overlap = sum(hypot(position - x, z) <= radius for x, z in buds)
            for n in range(overlap):
                factor = scale if n else 1
                if target in allies:
                    self.heal(target, factor * heal, skill)
                elif not self.probe or self.probe.get("beneficiaries") != "allies":
                    self.damage(target, factor * damage, "magic", skill, token=token)
                    self.control(target, "root", self.rule(w, "bloom_root", 16), skill)


class XuanchenReplayMixin(MageSupportReplayMixin):
    def apply(self, skill, row, token, elapsed, label):
        if row["kind"] != "ink_volley":
            return super().apply(skill, row, token, elapsed, label)
        gap = self.rule(skill, "shot_gap", 4)
        speed = self.rule(skill, "flight_speed", 1.82)
        scale = self.rule(skill, "repeat_scale", .65)
        base = amount(effect(self.skills[skill], row["effect"]), self.ranks[skill], self.stats)

        def shoot(index):
            distance = self.distance()
            if distance > self.value(skill, "range"):
                return
            flight = ceil(max(.01, distance - self.initial["targetCollisionDistanceAllowance"]) / speed)
            nominal = base if index == 0 else base * scale
            for i, enemy in enumerate(self.enemies):
                if self.probe and index * gap + flight > self.probe["fieldStayTicks"][i]:
                    continue
                self.later(flight, self.damage, enemy, nominal, "magic", skill, label, True, False, token)

        for index in range(self.value(skill, "shots")):
            self.after_action(index * gap, shoot, index)

    def commit(self, skill, step):
        previous = self.ready.get(skill)
        super().commit(skill, step)
        passive = self.selected_passive()
        if passive != "g1_xuanchen_pa" or self.ready.get(skill) == previous or self.tick < self.caster.passive_ready:
            return
        row = {"target": "lowest_ally", "radius": "range"}
        self.formation_points[(passive, self.tick)] = self.position
        targets = self.supports(row, (passive, self.tick))
        if not targets:
            targets = [self.caster]
        self.caster.passive_ready = self.tick + self.value(passive, "internal_cooldown")
        nominal = amount(effect(self.skills[passive], "shield"), self.ranks[passive], self.stats)
        for ally in targets:
            self.shield(ally, nominal, self.value(passive, "shield_duration"), passive)

    def on_hit(self, enemy, skill, passive, token):
        super().on_hit(enemy, skill, passive, token)
        if passive != "g1_xuanchen_pb" or skill == "basic" or self.tick < enemy.passive_ready:
            return
        target = self.enemies.index(enemy)
        mark, until = self.echo_marks.get(target, (None, -1))
        if self.tick >= until:
            self.echo_marks[target] = skill, self.tick + self.value(passive, "mark_window")
            self.record("seal_mark", skill=passive, via=skill, target=target)
        elif skill != mark:
            self.echo_marks.pop(target)
            enemy.passive_ready = self.tick + self.value(passive, "internal_cooldown")
            self.formula_hit(enemy, passive, "damage", rapid=True, indirect=True)


class YunshengReplayMixin(MageSupportReplayMixin):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.link = None
        self.beacon = None
        self.mirrors = {}
        self.silence_until = {}
        self.last_chime = -100
        self.resonance_ready = 0

    def active_link(self):
        return self.link is not None and self.link.hp > 0 and abs(self.link.position - self.position) <= 18

    def secondary(self):
        if self.active_link():
            return self.link.position
        if self.beacon and self.beacon[1] > self.tick:
            return self.beacon[0]
        return None

    def cast_distance(self, skill):
        if skill == "g2_yunsheng_n1" and self.conditions.get("aimFriendlyCrane"):
            return abs(self.ally_position() - self.position)
        return super().cast_distance(skill)

    def release(self, skill, step):
        token = skill, self.tick
        if skill == "g2_yunsheng_ma":
            self.beacon = self.confirmed_points[skill], self.tick + self.value(skill, "field_duration")
        elif skill == "g2_yunsheng_n1" and self.conditions.get("aimFriendlyCrane"):
            if not self.conditions.get("noAllies"):
                self.link = self.allies[0]
        elif skill in ("g2_yunsheng_n1", "g2_yunsheng_n2") and self.secondary() is not None:
            distance = abs(self.secondary() - self.enemies[0].position)
            reach = self.value(skill, "flight_tether_range" if skill.endswith("n1") else "mirror_range")
            if distance <= reach:
                self.mirrors[token] = (self.secondary(), not self.active_link())
        super().release(skill, step)

    def heal(self, target, nominal, skill, trigger=True):
        if target is self.caster:
            if skill in ("g2_yunsheng_pb", "g2_yunsheng_ua"):
                nominal *= self.rule(skill, "self_heal_ratio", 1.0)
            elif skill == "g2_yunsheng_n1" and self.link is None:
                nominal *= self.rule(skill, "self_heal_ratio", 1.0)
        return super().heal(target, nominal, skill, trigger)

    def grant_reception(self, skill, row, token, elapsed, label):
        if skill == "g2_yunsheng_n1" and self.link is not None:
            heal = amount(effect(self.skills[skill], "heal"), self.ranks[skill], self.stats)
            self.heal(self.caster, heal * self.rule(skill, "return_heal_ratio", .60), skill)
        if row["kind"] != "shield":
            return super().grant_reception(skill, row, token, elapsed, label)
        recipients = self.supports(row, token, elapsed)
        if skill in ("g2_yunsheng_ub", "g2_yunsheng_mb"):
            radius = self.value(skill, "radius")
            if self.link is None or self.link.hp <= 0:
                self.link = min((a for a in recipients if a is not self.caster and a.hp > 0),
                                key=lambda a: abs(a.position - self.position), default=None)
            if self.link is not None:
                others = self.supports({**row, "radius": None}, token, elapsed)
                recipients.extend(a for a in others if a not in recipients and abs(a.position - self.link.position) <= radius)
        base = amount(effect(self.skills[skill], "shield"), self.ranks[skill], self.stats)
        for target in recipients:
            factor = 1
            if skill == "g2_yunsheng_ma":
                if elapsed > 0:
                    factor *= self.rule(skill, "refresh_ratio", 1.0)
                if target is self.caster:
                    factor *= self.rule(skill, "self_shield_ratio", 1.0)
                elif target is self.link:
                    factor *= 1 + self.rule(skill, "ally_shield_bonus", .25)
            if skill == "g2_yunsheng_mb" and self.link and abs(self.link.position - self.position) <= 2 * radius:
                factor += self.rule(skill, "overlap_shield_bonus", .4)
            if target is self.caster and skill in ("g2_yunsheng_mb", "g2_yunsheng_ub"):
                factor *= self.rule(skill, "self_shield_ratio", 1.0)
            self.shield(target, base * factor, self.value(skill, row["duration"]), skill)

    def apply(self, skill, row, token, elapsed, label):
        if row["kind"] != "chorus":
            return super().apply(skill, row, token, elapsed, label)
        interval = self.rule(skill, "overlap_poll", 4)
        for age in range(0, self.value(skill, "field_duration") + 1, interval):
            self.later(age, self.chorus, skill, token, age)

    def chorus(self, skill, token, age):
        primary = self.formation_points[token]
        secondary = self.secondary()
        mirror = self.position if secondary is None else secondary
        radius = self.value(skill, "radius")
        bonus = self.rule(skill, "overlap_bonus", .5)
        artificial = not self.active_link()
        artificial_bonus = self.rule(skill, "artificial_overlap_bonus", bonus) if artificial else bonus
        pulse = age and age % self.value(skill, "pulse_interval") == 0

        def factor(at, overlap_bonus):
            count = (abs(at - primary) <= radius) + (abs(at - mirror) <= radius)
            return 1 + overlap_bonus if count == 2 else count

        for index, enemy in enumerate(self.enemies):
            if enemy.hp <= 0 or self.probe and age > self.probe["fieldStayTicks"][index]:
                continue
            scale = factor(enemy.position, artificial_bonus)
            if scale > 1 and index not in self.entered_fields[token]:
                self.entered_fields[token].add(index)
                self.resonate(enemy, skill, artificial)
            if pulse and scale:
                raw = amount(effect(self.skills[skill], "segment.pulse"), self.ranks[skill], self.stats)
                self.damage(enemy, scale * raw, "magic", skill, rapid=True, indirect=True)
        if pulse:
            heal = amount(effect(self.skills[skill], "heal"), self.ranks[skill], self.stats)
            for target in self.supports({"target": "allies", "includeSelf": True}, token, age):
                scale = factor(self.position if target is self.caster else target.position,
                               artificial_bonus if target is self.caster else bonus)
                if scale:
                    self.heal(target, scale * heal, skill)

    def resonate(self, enemy, skill, artificial):
        if enemy.hp <= 0:
            return
        ua = "g2_yunsheng_ua"
        raw = self.level_amount(ua, "resonance_damage", (45, 4, .35))
        if artificial:
            raw *= self.rule(ua, "artificial_resonance_ratio", 1.0)
        self.damage(enemy, raw, "magic", skill, label="dual_resonance", rapid=True, indirect=True)
        if self.silence_until.get(enemy, 0) <= self.tick:
            duration = self.rule(ua, "resonance_silence", 17)
            if artificial:
                duration = self.rule(ua, "artificial_resonance_silence", duration)
            self.control(enemy, "silence", duration, skill)
            self.silence_until[enemy] = self.tick + self.rule(ua, "silence_immunity", 100)
        else:
            self.control(enemy, "movement_slow", self.rule(ua, "immune_slow_ticks", 20),
                         skill, self.rule(ua, "immune_movement_rate", .7))
        passive = self.selected_passive()
        if passive == "g2_yunsheng_pa" and self.tick >= self.resonance_ready:
            self.resonance_ready = self.tick + self.value(passive, "internal_cooldown")
            self.paired_shield(self.link or self.caster, passive)
        elif passive == "g2_yunsheng_pb":
            if self.tick - self.last_chime >= 20:
                self.chime(passive)
            for key in ("g2_yunsheng_n1", "g2_yunsheng_n2"):
                refund = self.value(passive, "cooldown_refund")
                if artificial:
                    refund = self.rule(passive, "artificial_cooldown_refund", refund)
                self.reduce_cooldown(key, refund)

    def mirror_hit(self, skill, token, enemy, name):
        base = amount(effect(self.skills[skill], name), self.ranks[skill], self.stats)
        ratio = self.rule(skill, "mirror_damage_ratio", .6)
        if self.mirrors[token][1]:
            ratio = self.rule(skill, "artificial_mirror_damage_ratio", ratio)
        self.damage(enemy, base * ratio, "magic", skill,
                    label="mirror", token=token, rapid=True, indirect=True)

    def impact(self, skill, row, enemy, index, token, label):
        super().impact(skill, row, enemy, index, token, label)
        if token in self.mirrors:
            self.mirror_hit(skill, token, enemy, row["effect"])
            self.resonate(enemy, skill, self.mirrors[token][1])

    def check_tether(self, skill, token, elapsed, label):
        if token not in self.mirrors:
            return super().check_tether(skill, token, elapsed, label)
        enemy = self.enemies[0]
        if enemy.hp <= 0 or token in self.tether_breaks:
            return
        if self.tick == self.initial.get("tetherBreakTick") or self.distance(enemy) > self.value(skill, "range"):
            self.tether_breaks.add(token)
            self.record("tether_broken", skill=skill, target=0)
        elif elapsed == self.value(skill, "tether_duration"):
            self.formula_hit(enemy, skill, "segment.tether", token=token, label=label)
            if abs(self.mirrors[token][0] - enemy.position) <= self.value(skill, "mirror_range"):
                self.mirror_hit(skill, token, enemy, "segment.tether")
            self.control(enemy, "root", self.value(skill, "resonant_end_root"), skill)

    def on_hit(self, enemy, skill, passive, token):
        super().on_hit(enemy, skill, passive, token)
        if passive != "g2_yunsheng_pb" or self.tick < self.caster.passive_ready:
            return
        self.caster.passive_ready = self.tick + self.value(passive, "internal_cooldown")
        self.chime(passive)

    def chime(self, passive):
        self.last_chime = self.tick
        row = {"target": "allies", "includeSelf": True}
        nominal = amount(effect(self.skills[passive], "heal"), self.ranks[passive], self.stats)
        centers = [self.position, self.secondary()]
        for ally in self.supports(row, (passive, self.tick)):
            at = self.position if ally is self.caster else ally.position
            if any(c is not None and abs(at - c) <= self.value(passive, "radius") for c in centers):
                self.heal(ally, nominal, passive, False)

    def support_passive(self, target):
        super().support_passive(target)
        passive = self.selected_passive()
        if passive != "g2_yunsheng_pa" or self.tick < target.passive_ready:
            return
        label = self.target_label(target)
        stacks, successive, until = self.echo_marks.get(label, (0, -100, -1))
        if self.tick - successive < self.value(passive, "support_interval"):
            return
        stacks = (stacks if self.tick < until else 0) + 1
        self.echo_marks[label] = stacks, self.tick, self.tick + self.value(passive, "support_window")
        self.record("effective_support_mark", skill=passive, target=label, stack=stacks)
        if stacks >= self.value(passive, "support_count"):
            self.echo_marks[label] = 0, self.tick, -1
            target.passive_ready = self.tick + self.value(passive, "internal_cooldown")
            self.paired_shield(target, passive)

    def paired_shield(self, target, passive):
        nominal = amount(effect(self.skills[passive], "shield"), self.ranks[passive], self.stats)
        duration = self.value(passive, "shield_duration")
        self.shield(target, nominal * (self.rule(passive, "self_shield_ratio", 1.0) if target is self.caster else 1), duration, passive, trigger=False)
        partner = self.link if self.link and self.link is not target else self.caster
        if partner is not target:
            self.shield(partner, nominal * (self.rule(passive, "self_shield_ratio", 1.0) if partner is self.caster else 1), duration, passive, trigger=False)
