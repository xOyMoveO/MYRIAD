"""Single-target L3 replay for Jie, covering blade sweet-spot, hook recast, rift exit, hunt, barrier, and ultimates."""

from math import ceil

from combo_calibration import Replay, amount, effect


TINGGU = "jie_tinggu"
LIUBAI = "jie_liubai"
GOUYUE = "jie_gouyue"
RUXI = "jie_ruxi"
TANYUE = "jie_tanyue"
HENGGUAN = "jie_hengguan"
GUTIAN = "jie_gutian"
HEFENG = "jie_hefeng"


class JieReplay(Replay):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.blade_step = 0
        self.combo_until = 0
        self.crescent_until = 0
        self.hook_ready = -1
        self.hook_until = 0
        self.hook_used = False
        self.in_rift = False
        self.rift_until = 0
        self.hunt_step = 0
        self.hunt_until = 0
        self.hunt_hits = 0
        self.barrier_until = 0
        self.seam_until = 0
        self.duel_until = 0

    def rift(self, skill):
        return effect(self.skills[skill], "rift")

    def effective_attack_speed(self):
        rate = self.stats["attackSpeed"]
        if self.tick < self.barrier_until:
            # RiftBarrier grants +15% to +45% attack speed over 7 ranks.
            rank = self.ranks[HENGGUAN]
            rate *= 1 + (0.15 + 0.05 * (rank - 1))
        return min(self.attack_speed_max, rate)

    def damage(self, enemy, raw, kind, skill, label=None, **kwargs):
        if kind != "true":
            if self.selected_passive() == TINGGU and enemy.hp * 100 < enemy.stats["health"] * 35:
                rank = self.ranks[TINGGU]
                raw *= 1.1 + 0.025 * (rank - 1)
            if self.tick < self.duel_until and skill in ("basic", GOUYUE, TANYUE, HENGGUAN):
                # SolitarySky isolation grants Jie bonus damage during the duel window.
                rank = self.ranks[GUTIAN]
                raw *= (1.10, 1.12, 1.15)[rank - 1]
        before = enemy.hp
        hit = super().damage(enemy, raw, kind, skill, label, **kwargs)
        if hit and before > 0 and enemy.hp <= 0 and self.selected_passive() == TINGGU:
            refund = self.rift(TINGGU)["kill_refund"]
            for name in (GOUYUE, RUXI, TANYUE, HENGGUAN):
                rem = max(0, self.ready.get(name, 0) - self.tick)
                if rem > 0:
                    self.ready[name] = self.tick + ceil(rem * (1 - refund))
            self.mana = min(self.stats["mana"], self.mana + self.stats["mana"] * self.rift(TINGGU)["mana_refund"])
        return hit

    def basic(self, step):
        if self.in_rift:
            return False
        if self.channel or self.motion or self.action_progress < self.basic_ready:
            return False
        empowered = self.tick < self.crescent_until
        barrier = self.tick < self.barrier_until
        edge = self.own["basicAttack"]["edge"]["value"]
        reach = self.rift(HENGGUAN)["wave_range"] if barrier else (edge["range"] if empowered else self.own["basicAttack"]["range"]["value"])
        if self.distance() > reach:
            return False
        self.basic_release(step.get("label"), False, False)
        return True

    def basic_release(self, label, quick, full):
        enemy = self.enemies[0]
        next_step = self.blade_step + 1 if self.tick < self.combo_until else 1
        empowered = self.tick < self.crescent_until
        barrier = self.tick < self.barrier_until
        self.crescent_until = 0
        self.blade_step = next_step % 3
        self.combo_until = self.tick + 40
        interval = max(1, ceil(20 / max(0.1, self.effective_attack_speed())))
        self.basic_ready = self.action_progress + interval
        self.record("basic_release", label=label, mode="wave" if barrier else ("crescent" if empowered else f"step_{next_step}"))
        if barrier:
            raw = amount(effect(self.skills[HENGGUAN], "jie_base"), self.ranks[HENGGUAN], self.stats)
            if next_step == 3:
                raw *= self.own["basicAttack"]["edge"]["value"]["third"]
            if empowered:
                raw *= self.own["basicAttack"]["edge"]["value"]["rift"]
            self.seam_until = self.tick + 50
            if self.damage(enemy, raw, "physical", HENGGUAN, label=label or "wave") and next_step == 3:
                self.control(enemy, "movement_slow", 20, HENGGUAN, rate=0.70)
            return
        edge = self.own["basicAttack"]["edge"]["value"]
        dist = self.distance(enemy)
        mult = edge["handle"] if dist < 2.0 else (edge["third"] if next_step == 3 else 1.0)
        if empowered:
            mult *= edge["rift"]
        self.damage(enemy, self.stats["total_physical"] * mult, "physical", "basic", label=label)

    def advance(self):
        if self.in_rift and self.tick >= self.rift_until:
            self.exit_rift()
        if self.tick == self.duel_until:
            self.barrier_until = self.seam_until = 0
        if self.hunt_step and self.tick > self.hunt_until:
            self.hunt_step = 0
            self.hunt_hits = 0
            self.ready[TANYUE] = self.tick + self.cooldown(TANYUE)
        if self.hook_until and self.tick >= self.hook_until:
            self.hook_until = 0
            if not self.hook_used:
                self.ready[GOUYUE] = self.tick + self.cooldown(GOUYUE)
        super().advance()

    def exit_rift(self):
        if not self.in_rift:
            return
        self.in_rift = False
        self.rift_until = 0
        self.crescent_until = self.tick + 60
        self.ready[RUXI] = self.tick + self.cooldown(RUXI)
        self.record("recast", skill=RUXI, channel="rift_exit", manaCost=0)
        if self.selected_passive() == LIUBAI:
            enemy = self.enemies[0]
            rule = self.rift(LIUBAI)
            if self.distance(enemy) <= rule["radius"] + .01:
                rank = self.ranks[LIUBAI]
                slow = 0.45 + 0.09 * (rank - 1)
                dur = 30 + 2 * (rank - 1)
                self.control(enemy, "movement_slow", dur, LIUBAI, rate=max(0.1, 1.0 - slow))
                rates = rule["true_hp_per_second"]
                rate = rates[rank - 1] if isinstance(rates, list) else rates
                for idx in range(rule["pulses"]):
                    self.later((idx + 1) * 20, self.damage, enemy,
                               enemy.stats["health"] * rate, "true", LIUBAI, f"wake_{idx + 1}")

    def execute(self, step):
        action = step["action"]
        skill = self.selected.get(step.get("skill"), step.get("skill"))
        if self.motion:
            return False
        ranged_fold = (self.execution["type"] == "apl" and self.selected["e"] == HENGGUAN
                       and self.selected["r"] == HEFENG and self.omitted_slot not in ("e", "r"))
        if action in ("cast", "recast") and skill == TANYUE and self.hunt_step in (1, 2):
            if self.channel or self.tick > self.hunt_until or self.tick <= self.hunt_until - 30:
                return False
            self.run_hunt_step(self.hunt_step + 1)
            return True
        if action == "recast":
            if skill == GOUYUE and self.hook_until > self.tick and self.tick >= self.hook_ready and not self.hook_used:
                if self.channel or self.distance() > 14.0 or ranged_fold:
                    return False
                if self.in_rift:
                    self.exit_rift()
                self.hook_used = True
                self.hook_until = 0
                enemy = self.enemies[0]
                self.position = enemy.position + 1.5
                self.record("position", skill=GOUYUE, distanceBlocks=self.distance())
                raw = amount(effect(self.skills[GOUYUE], "jie_backstab"), self.ranks[GOUYUE], self.stats)
                if self.damage(enemy, raw, "physical", GOUYUE, label="backstab"):
                    self.control(enemy, "movement_slow", 20, GOUYUE, rate=0.70)
                self.basic_ready = self.action_progress
                self.ready[GOUYUE] = self.tick + self.cooldown(GOUYUE)
                self.record("recast", skill=GOUYUE, channel="hook_backstab", manaCost=0)
                return True
            if skill == RUXI and self.in_rift and self.tick >= self.rift_until - self.rift(RUXI)["duration_ticks"][self.ranks[RUXI] - 1] + 8:
                self.exit_rift()
                return True
            return False
        if action == "cast" and skill == GOUYUE and self.hook_until > self.tick and not self.hook_used:
            return self.execute({**step, "action": "recast"})
        if action == "cast" and skill == RUXI and self.in_rift:
            return self.execute({**step, "action": "recast"})
        if action == "cast" and self.execution["type"] == "apl":
            # Ranged Fold keeps the wedge at reach. Melee builds spend it before changing layers.
            if self.hook_until > self.tick and not ranged_fold and skill != GOUYUE:
                return False
            if self.hunt_step and skill != TANYUE:
                return False
            if self.tick < self.barrier_until and (skill in (GUTIAN, RUXI)
                    or skill == HEFENG and self.tick >= self.seam_until):
                return False
        if action == "cast" and self.in_rift and skill not in (RUXI, GOUYUE, HEFENG):
            return False
        return super().execute(step)

    def run_hunt_step(self, next_step):
        enemy = self.enemies[0]
        self.record("recast", skill=TANYUE, label=f"hunt_{next_step}")
        if next_step == 2:
            # A standing hero intercepts the dash at a 0.9 block standoff.
            distance = self.distance(enemy)
            limit = self.rift(TANYUE)["distance"]
            travel = max(0, distance - .9) if .05 < distance <= limit + .3 else limit
            self.position += travel if enemy.position >= self.position else -travel
            self.record("position", skill=TANYUE, distanceBlocks=self.distance())
        delay = 2 if next_step == 2 else 4
        self.hunt_step = 0
        self.motion = (TANYUE, self.action_progress + delay)
        self.after_action(delay, self.resolve_hunt, next_step)

    def resolve_hunt(self, step):
        enemy = self.enemies[0]
        if self.distance(enemy) <= (3.5, 3.2, 3.8)[step - 1]:
            part = (.30 if self.distance(enemy) >= 2.75 else .20, .20, .50)[step - 1]
            raw = part * amount(effect(self.skills[TANYUE], "jie_cut"), self.ranks[TANYUE], self.stats)
            if step == 3 and self.hunt_hits == 2:
                raw += amount(effect(self.skills[TANYUE], "jie_tear"), self.ranks[TANYUE], self.stats)
            if self.damage(enemy, raw, "physical", TANYUE, label=f"hunt_{step}"):
                self.hunt_hits += 1
        if step < 3:
            self.hunt_step = step
            self.hunt_until = self.tick + 30
            return
        threshold = self.rift(TANYUE)["execute"][self.ranks[TANYUE] - 1]
        if self.hunt_hits == 3 and 0 < enemy.hp < enemy.stats["health"] * threshold:
            self.damage(enemy, enemy.hp * 2, "true", TANYUE, label="execute")
        self.hunt_step = self.hunt_hits = self.hunt_until = 0
        self.ready[TANYUE] = self.tick + self.cooldown(TANYUE)

    def slam(self, enemy, raw):
        if not 1 <= self.distance(enemy) <= self.rift(HEFENG)["reach"]:
            return
        self.damage(enemy, raw, "physical", HEFENG, "fold_slash")
        if self.tick < self.seam_until:
            self.seam_until = 0
            bonus = amount(effect(self.skills[HENGGUAN], "jie_center"), self.ranks[HENGGUAN], self.stats)
            self.damage(enemy, bonus, "physical", HENGGUAN, "crack_detonate")

    def apply(self, skill, row, token, elapsed, label):
        enemy = self.enemies[0]
        kind = row["kind"]
        if kind == "jie_hook":
            if self.distance(enemy) <= 6.5 + self.initial["targetCollisionDistanceAllowance"]:
                raw = amount(effect(self.skills[GOUYUE], "jie_hook"), self.ranks[GOUYUE], self.stats)
                if self.distance(enemy) >= 3.5:
                    raw *= 1.2
                if self.damage(enemy, raw, "physical", GOUYUE, label="hook"):
                    pull = max(0.0, self.distance(enemy) - 3.5)
                    enemy.position += -pull if enemy.position >= self.position else pull
                    self.hook_ready = self.tick + 4
                    self.hook_until = self.tick + 50
                    self.hook_used = False
                    return
            self.ready[GOUYUE] = self.tick + self.cooldown(GOUYUE)
            return
        if kind == "jie_ruxi":
            self.barrier_until = self.seam_until = 0
            self.in_rift = True
            self.rift_until = self.tick + self.rift(RUXI)["duration_ticks"][self.ranks[RUXI] - 1]
            self.record("stance_entered", skill=RUXI, untilTick=self.rift_until)
            return
        if kind == "jie_tanyue":
            self.hunt_hits = 0
            self.resolve_hunt(1)
            return
        if kind == "jie_hengguan":
            self.basic_ready = self.action_progress
            self.barrier_until = self.tick + self.rift(HENGGUAN)["duration_ticks"]
            self.record("stance_entered", skill=HENGGUAN, untilTick=self.barrier_until)
            return
        if kind == "jie_gutian":
            if self.distance(enemy) <= 4.0 + self.initial["targetCollisionDistanceAllowance"]:
                raw = amount(effect(self.skills[GUTIAN], "damage"), self.ranks[GUTIAN], self.stats)
                self.damage(enemy, raw, "physical", GUTIAN, label="isolation_hook")
                dur = self.rift(GUTIAN)["isolation_ticks"][self.ranks[GUTIAN] - 1]
                self.barrier_until = self.seam_until = 0
                self.duel_until = self.tick + dur
                self.record("isolation", skill=GUTIAN, untilTick=self.duel_until)
            return
        if kind == "jie_hefeng":
            if self.in_rift:
                self.exit_rift()
            if 1 <= self.distance(enemy) <= self.rift(HEFENG)["reach"]:
                total = amount(effect(self.skills[HEFENG], "damage"), self.ranks[HEFENG], self.stats)
                self.damage(enemy, total * .3, "physical", HEFENG, label="fold_clamp")
                self.after_action(4, self.slam, enemy, total * .7)
            return
        super().apply(skill, row, token, elapsed, label)
