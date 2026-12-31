"""Flat-ground L3 ledger for Lingyuan's embedded swords and Hanze's Frost and shatter."""

from collections import Counter, defaultdict
from dataclasses import dataclass
from math import ceil, cos, floor, hypot, sin, tau

from combo_calibration import amount, effect

HEART, RESONANCE, DASH, RECALL, VOLLEY, ARRAY, DOMAIN, HEAVEN = (
    f"g2_lingyuan_{suffix}" for suffix in ("pa", "pb", "n1", "n2", "ma", "mb", "ua", "ub"))
FROST, RIME, ICICLES, WALL, ZERO, LANCE, EXPANSE, BASTION = (
    f"g2_hanze_{suffix}" for suffix in ("pa", "pb", "n1", "n2", "ma", "mb", "ua", "ub"))


@dataclass
class FrostState:
    stacks: int = 0
    expires: int = 0
    brittle: int = 0
    immunity: int = 0
    basic_ready: int = 0


@dataclass(eq=False)
class Sword:
    x: float
    z: float
    expires: int
    formation: tuple | None = None


class SwordFrostReplayMixin:
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.swords = []
        self.basic_hits = self.primed_until = 0
        self.absorbed = 0
        self.frost = defaultdict(FrostState)
        self.rime_ready = self.retaliate_ready = self.refund_ready = 0
        self.barriers = {}
        self.cast_points = {}
        self.end = (self.script or {}).get("observationTicks", self.end)
        if self.config["role"] == "lingyuan":
            for _ in range(self.initial.get("preloadedBlades", 0)):
                self.embed(self.enemies[0].position + self.value(HEART, "behind_offset"))
        elif self.initial.get("preloadedBrittle"):
            for enemy in self.enemies:
                self.frost[enemy].brittle = self.value(FROST, "brittle_window")

    def run(self):
        for tick, index, position in self.initial.get("forcedEnemyPositions", []):
            self.later(tick, self.place_enemy, index, position)
        for tick in self.initial.get("interruptActorAt", []):
            self.later(tick, self.interrupt_actor)
        return super().run()

    def place_enemy(self, index, position):
        self.enemies[index].position = position
        self.record("fixture_enemy_position", target=index, positionBlocks=position)

    def interrupt_actor(self):
        if self.channel is not None:
            skill, _, _, paid = self.channel
            self.channel = None
            self.record("cancelled", skill=skill, channel="windup", paid=paid)

    def value(self, skill, source):
        if source == "third":
            return 2 * super().value(skill, "shot_gap")
        return super().value(skill, source)

    def execute(self, step):
        if self.tick < step.get("earliestTick", 0):
            return False
        skill = self.selected.get(step.get("skill"), step.get("skill"))
        if skill == RECALL and step["action"] == "cast" and not self.in_range(self.position, self.value(RECALL, "recall_range")):
            return False
        if step["action"] == "recast" and skill in (DOMAIN, EXPANSE):
            token = self.field_token.get(skill)
            if not token or self.tick - token[1] < self.value(skill, "recast_delay") or self.pending or self.channel:
                return False
            self.record("recast", skill=skill, manaCost=0)
            self.collapse(skill, token)
            return True
        return super().execute(step)

    def commit(self, skill, step):
        self.cast_points[skill] = self.position, self.enemies[0].position
        super().commit(skill, step)

    def release(self, skill, step):
        origin, aim = self.cast_points[skill]
        token = (skill, self.tick)
        if skill == HEAVEN and not step.get("chop_phase"):
            radius = self.legacy_value(skill, "absorb_range", 22, "HeavenSwordSkill.ABSORB_RANGE")
            self.absorbed = len(self.collect_swords(skill, origin, radius))
            self.record("chop_phase", skill=skill, actionTicks=self.value(skill, "chop"), swords=self.absorbed)
            self.start_windup(skill, {**step, "chop_phase": True}, "chop", paid=True)
            return
        if skill in (DOMAIN, EXPANSE):
            self.field_token[skill] = token
        if skill in (ARRAY, DOMAIN):
            n = self.value(skill, "formation_swords" if skill == ARRAY else "outer_swords")
            radius = self.value(ARRAY, "radius") if skill == ARRAY else self.legacy_value(
                DOMAIN, "outer_radius", 6.75, "ThousandSwordsSkill.OUTER_RING_RADIUS")
            for i in range(n):
                angle = tau * (i + (0.5 if skill == DOMAIN else 0)) / n
                self.embed(aim + radius * cos(angle), radius * sin(angle), token)
        elif skill == DASH:
            self.embed(origin)
        elif skill == RECALL:
            recalled = self.collect_swords(skill, origin, self.value(skill, "recall_range"))
            cap = self.legacy_value(skill, "max_shield_swords", 6, "SwordMantleSkill.MAX_SHIELD_SWORDS")
            scale = 1 + min(len(recalled), cap) * self.value(skill, "shield_bonus_per_sword")
            self.grant_shield(skill, scale)
            self.return_swords(skill, recalled, origin)
        elif skill == WALL:
            self.barriers[skill] = (aim, self.tick + self.value(skill, "wall_duration"))
        elif skill == BASTION:
            offset = self.legacy_value(skill, "bastion_offset", 4.5, "WinterBastionSkill.BASTION_OFFSET")
            duration = self.legacy_value(skill, "bastion_duration", 100, "WinterBastionSkill.BASTION_TICKS")
            self.barriers[skill] = (origin + (offset if aim >= origin else -offset), self.tick + duration)
        super().release(skill, step)
        if skill in (DOMAIN, EXPANSE):
            # Queue after the last pulse. Early recast retires the token and future pulses.
            self.later(self.value(skill, "field_duration"), self.collapse, skill, token)

    def collapse(self, skill, token):
        if self.field_token.get(skill) != token:
            return
        del self.field_token[skill]
        center = self.formation_points[token]
        if skill == DOMAIN:
            swords = self.collect_swords(skill, center, self.value(skill, "converge_range"))
            self.return_swords(skill, swords, center)
        else:
            self.blast(skill, center, self.tick - token[1], token, None)

    def apply(self, skill, row, token, elapsed, label):
        geometry = row.get("geometry")
        if geometry is None:
            return super().apply(skill, row, token, elapsed, label)
        if skill in (DOMAIN, EXPANSE) and self.field_token.get(skill) != token:
            return
        if skill == ARRAY and sum(s.formation == token for s in self.active_swords()) < self.value(skill, "min_active_swords"):
            return
        origin, aim = self.cast_points[skill]
        if skill == ZERO:
            self.blast(skill, aim, elapsed, token, label)
            return
        if geometry == "dash":
            duration = self.value(skill, "dash_duration")
            delta = (1 if aim >= origin else -1) * self.value(skill, "dash_range") / duration
            hit = set()
            for n in range(1, duration + 1):
                self.after_action(n, self.dash_step, skill, row, token, label, delta, hit)
            return
        if geometry == "projectile":
            self.fire(skill, row, token, label)
            return
        for enemy in self.present(elapsed):
            if geometry == "chop":
                depth = (enemy.position - origin) * (1 if aim >= origin else -1)
                legal = 0 <= depth <= self.value(skill, "chop_range")
            elif geometry == "point_area":
                legal = abs(enemy.position - aim) <= self.value(skill, "radius")
            elif geometry == "caster_area":
                legal = self.distance(enemy) <= self.value(skill, row["radius"])
            else:
                raise ValueError(f"Unknown sword / frost geometry {geometry}")
            if legal:
                self.settle(skill, row, enemy, token, label)

    def present(self, elapsed=0):
        return [enemy for i, enemy in enumerate(self.enemies) if enemy.hp > 0 and (
            not self.probe or self.probe.get("beneficiaries") == "allies"
            or elapsed <= self.probe["fieldStayTicks"][i])]

    def fire(self, skill, row, token, label):
        direction = 1 if self.enemies[0].position >= self.position else -1
        reach = self.value(skill, "projectile_range")
        speed = self.value(skill, "projectile_speed")
        pad = self.value(skill, "projectile_padding") + self.initial["targetCollisionDistanceAllowance"]
        muzzle = self.position + 0.4 * direction
        contacts = []
        for enemy in self.present():
            depth = (enemy.position - muzzle) * direction
            if -pad <= depth <= reach + pad:
                contacts.append((max(0, depth - pad), "target", enemy))
        if skill == LANCE or (skill == ICICLES and row.get("at") == "third"):
            for wall, (center, until) in self.barriers.items():
                depth = (center - muzzle) * direction
                if self.tick < until and 0 <= depth <= reach:
                    contacts.append((max(0, depth - self.wall_depth()), "barrier", wall))
        for depth, kind, target in sorted(contacts, key=lambda hit: hit[0]):
            if depth > reach:
                break
            flight = max(1, ceil(depth / speed))
            if kind == "barrier":
                self.later(flight, self.shatter_wall, skill, target, None)
            else:
                self.later(flight, self.settle, skill, row, target, token, label)
                if skill == VOLLEY:
                    reach = min(reach, depth + self.value(skill, "behind_hero_offset"))
            if not row.get("pierces"):
                break
        if skill == VOLLEY:
            self.later(max(1, ceil(reach / speed)), self.embed, muzzle + reach * direction)

    def dash_step(self, skill, row, token, label, delta, hit):
        previous = self.position
        self.position += delta
        for enemy in self.present():
            closest = max(min(previous, self.position), min(max(previous, self.position), enemy.position))
            if enemy not in hit and abs(closest - enemy.position) <= self.value(skill, "dash_radius"):
                if not hit:
                    offset = self.legacy_value(skill, "behind_hero_offset", 2, "CloudBreakSkill.BEHIND_HERO_OFFSET")
                    self.embed(enemy.position + (offset if delta >= 0 else -offset))
                hit.add(enemy)
                self.settle(skill, row, enemy, token, label)

    def settle(self, skill, row, enemy, token, label):
        if enemy.hp <= 0:
            return
        if "slow_duration" in row:
            self.control(enemy, "movement_slow", self.value(skill, row["slow_duration"]), skill,
                         self.value(skill, "movement_rate"))
        if skill == LANCE and self.frost[enemy].brittle > self.tick:
            self.frost[enemy].brittle = 0
            raw = self.raw(skill, "segment.primary")
            primary = self.legacy_value(skill, "brittle_primary_multiplier", 2, "GlacierLanceSkill.BRITTLE_PRIMARY_MULTIPLIER")
            self.damage(enemy, raw * primary + self.frost_bonus(), "magic", skill, label, token=token)
            ratio = self.legacy_value(skill, "cone_ratio", .65, "GlacierLanceSkill.CONE_RATIO")
            direction = 1 if enemy.position >= self.position else -1
            for other in self.present():
                if other is not enemy and 0 <= (other.position - enemy.position) * direction <= self.value(skill, "cone_range"):
                    self.damage(other, raw * ratio, "magic", skill, rapid=True, indirect=True)
                    self.add_frost(other, 2)
            self.shatter_proc()
            return
        if skill == HEAVEN:
            cap = self.legacy_value(skill, "max_damage_swords", 6, "HeavenSwordSkill.MAX_DAMAGE_SWORDS")
            multiplier = 1 + min(self.absorbed, cap) * self.value(skill, "damage_bonus_per_sword")
            self.damage(enemy, self.raw(skill, "damage") * multiplier, "magic", skill, label, token=token)
            if self.absorbed >= self.legacy_value(skill, "enhance_swords", 3, "HeavenSwordSkill.ENHANCE_MIN_SWORDS"):
                self.control(enemy, "stun", self.value(skill, "stun_duration"), skill)
            return
        if row.get("effect"):
            self.formula_hit(enemy, skill, row["effect"], label=label, token=token,
                             indirect=row.get("indirect", False), rapid=skill == VOLLEY or row.get("indirect", False))
        if skill == BASTION:
            self.freeze(enemy, True)
        elif skill == ICICLES and row.get("at") == "third" and self.frost[enemy].brittle > self.tick:
            self.detonate(skill, [enemy], self.present())
        elif skill in (WALL, ICICLES, LANCE, EXPANSE):
            self.add_frost(enemy)

    def raw(self, skill, key):
        return amount(effect(self.skills[skill], key), self.ranks[skill], self.stats)

    def grant_shield(self, skill, multiplier=1):
        self.shield(self.caster, self.raw(skill, "shield") * multiplier, self.value(skill, "shield_duration"), skill)

    def on_hit(self, enemy, skill, passive, token):
        super().on_hit(enemy, skill, passive, token)
        if skill != "basic":
            return
        if passive == HEART:
            self.basic_hits += 1
            if self.basic_hits == self.value(HEART, "hits_per_wave"):
                self.basic_hits = 0
                self.arc(enemy, HEART, "segment.sword", self.value(HEART, "wave_range"))
                offset = self.value(HEART, "behind_offset")
                self.embed(enemy.position + (offset if enemy.position >= self.position else -offset))
        elif passive == RESONANCE and self.tick < self.primed_until:
            self.primed_until = 0
            self.arc(enemy, RESONANCE, "segment.bonus_basic",
                     self.legacy_value(RESONANCE, "arc_range", 6, "SwordResonanceSkill.ARC_RANGE"))
            self.grant_shield(RESONANCE)
            self.reduce_cooldown(RECALL, self.value(RESONANCE, "w_cooldown_refund"))
        elif passive == FROST:
            state = self.frost[enemy]
            if self.tick >= state.basic_ready and (self.movement_rate(enemy, self.tick) < 1
                                                   or self.tick < max(state.expires, state.brittle)):
                state.basic_ready = self.tick + self.value(FROST, "basic_icd")
                self.add_frost(enemy)

    def arc(self, target, skill, key, reach):
        direction = 1 if target.position >= self.position else -1
        for enemy in self.present():
            if enemy is target or 0 <= (enemy.position - self.position) * direction <= reach:
                self.formula_hit(enemy, skill, key, rapid=True, indirect=True)

    def active_swords(self):
        self.swords = [s for s in self.swords if s.expires > self.tick]
        return self.swords

    def embed(self, x, z=0, formation=None):
        cap = self.value(DOMAIN, "temp_cap") if DOMAIN in self.field_token else self.value(HEART, "embedded_max")
        self.active_swords().append(Sword(x, z, self.tick + self.value(HEART, "embedded_lifetime"), formation))
        self.swords = self.swords[-cap:]
        self.record("embed", skill=formation[0] if formation else None, count=len(self.swords), x=x, z=z)

    def in_range(self, center, radius):
        return [s for s in self.active_swords() if hypot(s.x - center, s.z) <= radius]

    def collect_swords(self, skill, center, radius):
        collected = self.in_range(center, radius)
        self.swords = [s for s in self.swords if s not in collected]
        if self.selected_passive() == RESONANCE and len(collected) >= self.legacy_value(
                RESONANCE, "recall_threshold", 3, "EmbeddedSwords.PB_TRIGGER_MIN_SWORDS"):
            self.primed_until = self.tick + self.value(RESONANCE, "ready_window")
        self.record("swords_consumed", skill=skill, count=len(collected), primedUntil=self.primed_until)
        return collected

    def return_swords(self, skill, swords, center):
        """Sweep segments in the horizontal plane against enemies on the retreat axis."""
        duration = self.value(RECALL, "recall_duration") if skill == RECALL else 0
        hit_radius = (self.legacy_value(RECALL, "hit_radius", .85, "EmbeddedSwords.RECALL_HIT_RADIUS")
                      + self.initial["targetCollisionDistanceAllowance"])
        threshold = self.legacy_value(skill, "lock_swords", 3, "EmbeddedSwords.SWORD_LOCK_MIN_HITS")
        hits = Counter()
        struck = set()

        def advance(remaining):
            goal = self.position if skill == RECALL else center
            for sword in swords:
                dx, dz = (goal - sword.x) / remaining, -sword.z / remaining
                for enemy in self.present():
                    if (sword, enemy) in struck:
                        continue
                    dot = (enemy.position - sword.x) * dx - sword.z * dz
                    t = max(0, min(1, dot / max(1e-9, dx * dx + dz * dz)))
                    if hypot(sword.x + dx * t - enemy.position, sword.z + dz * t) > hit_radius:
                        continue
                    struck.add((sword, enemy))
                    hits[enemy] += 1
                    scale = 1 if hits[enemy] == 1 else self.value(skill, "repeat_scale")
                    self.damage(enemy, self.raw(skill, "segment.sword") * scale, "magic", skill, rapid=True)
                    if hits[enemy] == threshold:
                        self.control(enemy, "root", self.value(skill, "root_duration"), skill)
                        if skill == RECALL:
                            remaining_cd = max(0, self.ready.get(DASH, 0) - self.tick)
                            self.reduce_cooldown(DASH, floor(.5 + remaining_cd * self.value(DASH, "sword_lock_cd_refund")))
                sword.x += dx
                sword.z += dz

        if duration:
            for age in range(duration):
                self.after_action(age + 1, advance, duration - age)
        else:
            advance(1)

    def frost_rule(self, key, old):
        return self.legacy_value(FROST, key, old, "FrostShatter.java")

    def incoming(self, target, kind, raw):
        shielded = any(value > 0 and end > self.tick for value, end in target.shields.values())
        super().incoming(target, kind, raw)
        if (self.selected_passive() == RIME and target is self.caster and self.caster.hp > 0 and raw > 0 and shielded
                and self.initial.get("pressureFromPrimary") and self.tick >= self.retaliate_ready):
            self.retaliate_ready = self.tick + self.value(RIME, "retaliate_icd")
            enemy = self.enemies[0]
            self.control(enemy, "movement_slow", self.value(RIME, "slow_duration"), RIME, self.value(RIME, "movement_rate"))
            self.add_frost(enemy)

    def rime_shield(self):
        if self.selected_passive() == RIME and self.tick >= self.rime_ready:
            self.rime_ready = self.tick + self.value(RIME, "internal_cooldown")
            self.grant_shield(RIME)

    def freeze(self, enemy, direct=False):
        if enemy.hp <= 0:
            return
        state = self.frost[enemy]
        state.stacks = state.expires = 0
        state.brittle = self.tick + self.value(FROST, "brittle_window")
        if direct or self.tick >= state.immunity:
            state.immunity = self.tick + self.value(FROST, "immunity")
            self.control(enemy, "root", self.value(FROST, "root_duration"), FROST)
        else:
            self.control(enemy, "movement_slow", self.frost_rule("immunity_slow_duration", 20),
                         FROST, 1 - self.frost_rule("immunity_slow_rate", .4))
        self.record("freeze", target=self.enemies.index(enemy), direct=direct, brittleUntil=state.brittle)
        self.rime_shield()

    def add_frost(self, enemy, count=1):
        if enemy.hp <= 0:
            return
        state = self.frost[enemy]
        state.stacks = (state.stacks if self.tick < state.expires else 0) + count
        state.expires = self.tick + self.value(FROST, "stack_window")
        self.record("frost_stack", target=self.enemies.index(enemy), count=state.stacks)
        if state.stacks >= self.value(FROST, "stacks"):
            self.freeze(enemy)

    def frost_bonus(self):
        return self.raw(FROST, "segment.shatter") if self.selected_passive() == FROST else 0

    def shatter_amount(self):
        return (self.frost_rule("shatter_base", 50) + self.frost_rule("shatter_per_level", 5) * (self.level - 1)
                + self.frost_rule("shatter_spell_scale", .45) * self.stats["total_spell"] + self.frost_bonus())

    def shatter_proc(self):
        self.rime_shield()
        if self.selected_passive() == FROST and self.tick >= self.refund_ready:
            self.refund_ready = self.tick + self.legacy_value(FROST, "refund_interval", 0, "FrostShatter.onShatterTriggered")
            for skill in (ICICLES, WALL):
                self.reduce_cooldown(skill, self.value(FROST, "cd_refund"))
            self.record("shatter_refund", qReady=self.ready.get(ICICLES), wReady=self.ready.get(WALL))

    def wall_depth(self):
        return self.legacy_value(WALL, "wall_half_depth", .45, "IceBarriers.WALL_HALF_DEPTH")

    def shatter_damage(self, skill, target, raw, overlaps):
        if overlaps is not None:
            if overlaps[target]:
                raw *= self.legacy_value(EXPANSE, "overlap_scale", .45, "FrostShatter.UA_OVERLAP_SCALE")
            overlaps[target] += 1
        self.damage(target, raw, "magic", skill, rapid=True, indirect=True)

    def shatter_wall(self, skill, wall, overlaps):
        barrier = self.barriers.pop(wall, None)
        if barrier is None or self.tick >= barrier[1]:
            return
        center = barrier[0]
        radius = self.legacy_value(WALL, "collapse_radius", 5, "IceBarriers.SHATTER_RADIUS") + self.wall_depth()
        for enemy in self.present():
            if skill == LANCE:
                if not -1 <= enemy.position - center <= (7 if wall == WALL else 7.5):
                    continue
                raw = self.raw(LANCE, "segment.shatter") + self.frost_bonus()
            else:
                if abs(enemy.position - center) > radius:
                    continue
                raw = self.shatter_amount()
            self.shatter_damage(skill, enemy, raw, overlaps)
            self.add_frost(enemy, 2)
        self.record("wall_shatter", source=skill, wall=wall)
        self.shatter_proc()

    def detonate(self, skill, frozen, targets, overlaps=None):
        """After primaries, E-A permits one splash per victim and R-A counts each source."""
        if not frozen:
            return
        total = self.shatter_amount()
        radius = self.frost_rule("splash_radius", 4.5)
        ratio = self.frost_rule("splash_ratio", .60)
        for enemy in frozen:
            self.frost[enemy].brittle = 0
            self.shatter_damage(skill, enemy, total, overlaps)
            self.shatter_proc()
        for enemy in targets:
            for other in frozen:
                if other is enemy or abs(other.position - enemy.position) > radius:
                    continue
                self.shatter_damage(skill, enemy, total * ratio, overlaps)
                self.add_frost(enemy)
                if skill != EXPANSE:
                    break

    def blast(self, skill, center, elapsed, token, label):
        radius = self.value(skill, "radius")
        overlaps = Counter() if skill == EXPANSE else None
        for wall, (position, until) in list(self.barriers.items()):
            if self.tick < until and abs(position - center) <= self.value(skill, "radius") + self.wall_depth():
                self.shatter_wall(skill, wall, overlaps)
                if skill == ZERO:
                    radius = self.value(skill, "expanded_radius")
        present = self.present(elapsed)
        hit = [enemy for enemy in present if abs(enemy.position - center) <= radius]
        if skill == EXPANSE:
            order = self.legacy_value(EXPANSE, "collapse_order", "per_target", "FrozenExpanseSkill.shatterExpanse")
            if order not in ("per_target", "walls_then_primaries_then_splashes"):
                raise ValueError(f"Unknown Frozen Expanse collapse order: {order}")
            batched = order == "walls_then_primaries_then_splashes"
        else:
            batched = self.legacy_value(ZERO, "splash_limit", 0, "AbsoluteZeroSkill.release") == 1
        if batched:
            self.detonate(skill, [e for e in hit if self.frost[e].brittle > self.tick], present, overlaps)
        for enemy in hit:
            if not batched and self.frost[enemy].brittle > self.tick:
                # Older snapshots traverse one explosion at a time in fixture order.
                self.detonate(skill, [enemy], present, overlaps)
            if skill == ZERO:
                self.formula_hit(enemy, skill, "damage", label=label, token=token)
                self.freeze(enemy, True)

    def result(self):
        result = super().result()
        window = self.windows["sustained"]
        if self.end != window:
            primary = self.enemies[0]
            result["observationTicks"] = self.end
            result["sustainedHpPerSecond"] = sum(value for tick, value in primary.damage if tick < window) / (window / 20)
            result["controlActionSeconds"] = sum(
                self.loss(primary, tick) - self.loss(primary, tick, include_skill=False)
                for tick in range(window)) / 20
        return result
