"""Single-target L3 replay for Yinzhe, modeling 0-15 venom pulses, mother host, drain heal, molt shield, and ultimates."""

from math import ceil

from combo_calibration import Replay, amount, effect


SHIGU = "yinzhe_shigu"
ZIMU = "yinzhe_zimu"
SHISUI = "yinzhe_shisui"
YUGU = "yinzhe_yugu"
GUXING = "yinzhe_guxing"
TUIKE = "yinzhe_tuike"
SHIXIN = "yinzhe_shixin"
CHAOZONG = "yinzhe_chaozong"


class YinzheReplay(Replay):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.venom = int(self.conditions.get("yinzheVenom", 0))
        self.venom_pulse = 20 if self.venom > 0 else 0
        self.mother_until = 120 if self.venom >= 15 else 0
        self.locked_venom = 0
        self.strike_count = 0
        self.basic_step = 0
        self.q_recast_until = 0
        self.e_recast_until = 0
        self.molt_until = 0
        self.hive_until = 0
        self.hive_rank = 0

    def is_swarm(self):
        return self.selected_passive() == ZIMU

    def apply_venom(self, count, player_strike=True):
        if self.enemies[0].hp <= 0:
            return
        if player_strike and self.selected_passive() == SHIGU:
            self.strike_count += 1
            if self.strike_count % 4 == 0:
                count += 1
        if self.venom == 0 and count > 0:
            self.venom_pulse = self.tick + 20
        if self.venom < 15:
            self.venom = min(15, self.venom + count)
            if self.venom == 15:
                self.mother_until = self.tick + 120
                self.record("passive_mark", skill=self.selected_passive(), label="mother_mature", stacks=15)

    def venom_tick_damage(self, enemy):
        n = self.venom
        if n <= 0:
            return 0.0
        atk = self.stats["total_physical"]
        hp = enemy.stats["health"]
        if n < 5:
            raw = 0.02 * atk * n
        elif n < 10:
            raw = 0.025 * atk * n
        elif n < 15:
            raw = 0.03 * atk * n + 0.005 * hp
        else:
            raw = 0.5 * atk + 0.01 * hp
        if n >= 15 and self.is_swarm():
            raw *= 0.8
        return raw

    def incoming(self, target, kind, raw, multiplier=1.0):
        if target is self.caster and kind != "true":
            red = 0.0
            if self.tick < self.hive_until:
                red = max(red, 0.12 + max(0, self.hive_rank - 1) * 0.04)
            if self.tick < self.molt_until:
                red = max(red, 0.18)
            multiplier *= (1.0 - red)
        before_shield = target.shields.get(TUIKE, (0, 0))[0] if target is self.caster else 0
        super().incoming(target, kind, raw, multiplier)
        if target is self.caster and before_shield > 0:
            after_shield = target.shields.get(TUIKE, (0, 0))[0]
            if after_shield < before_shield and self.distance() <= 4.0:
                self.apply_venom(1, player_strike=False)
            if after_shield <= 0 and self.tick < self.molt_until:
                self.molt_until = 0
                if self.distance() <= 4.5:
                    self.apply_venom(2, player_strike=False)

    def advance(self):
        super().advance()
        enemy = self.enemies[0]
        if self.molt_until and self.tick >= self.molt_until:
            self.molt_until = 0
            if enemy.hp > 0 and self.distance(enemy) <= 4.5:
                self.apply_venom(3, player_strike=False)
        if self.venom >= 15 and self.mother_until and self.tick >= self.mother_until:
            self.venom = 8
            self.mother_until = 0
        if self.venom > 0 and enemy.hp > 0 and self.tick >= self.venom_pulse:
            self.venom_pulse = self.tick + 20
            raw = self.venom_tick_damage(enemy)
            hit = self.damage(enemy, raw, "magic", self.selected_passive(), label=f"venom_{self.venom}")
            if hit and self.is_swarm() and self.distance(enemy) <= 8:
                missing = self.caster.stats["health"] - self.caster.hp
                rules = effect(self.skills[ZIMU], "venom")
                if "recovery_per_hero" in rules:
                    rate = rules["recovery_per_hero"][self.ranks[ZIMU] - 1]
                    if self.tick < self.hive_until:
                        rate *= rules["hive_recovery_multiplier"]
                    self.heal(self.caster, missing * rate, ZIMU)
        if self.tick < self.hive_until and enemy.hp > 0 and self.tick % 20 == 0:
            radius = effect(self.skills[CHAOZONG], "venom")["radius"][self.ranks[CHAOZONG] - 1]
            if self.distance(enemy) <= radius:
                raw = 6.0 + 6.0 * self.hive_rank + 0.12 * self.stats["total_physical"] + 0.08 * self.stats["total_spell"]
                if self.damage(enemy, raw, "magic", CHAOZONG, label="hive_pulse"):
                    self.apply_venom(1, player_strike=False)
            if self.venom >= 15 and self.caster.hp > 0:
                missing = self.caster.stats["health"] - self.caster.hp
                self.heal(self.caster, missing * 0.015 * (0.8 if self.is_swarm() else 1.0), CHAOZONG)

    def basic_release(self, label, quick, full):
        enemy = self.enemies[0]
        reach = self.config["basicAttack"]["range"]
        self.basic_ready = self.action_progress + ceil(20 / max(0.1, self.effective_attack_speed()))
        step = self.basic_step % 3
        self.basic_step += 1
        self.record("basic_release", label=label, mode=f"fang_{step + 1}")
        if self.distance(enemy) <= reach:
            raw = self.stats["total_physical"]
            if self.damage(enemy, raw, "physical", "basic", label=label):
                self.apply_venom(1 if step < 2 else 2, player_strike=True)
                if self.venom >= 15 and self.selected_passive() == SHIGU:
                    on_mother = 0.04 + 0.04 * self.ranks[SHIGU]
                    self.damage(enemy, self.stats["total_physical"] * on_mother, "magic", SHIGU, label="bone_mother")

    def execute(self, step):
        action = step["action"]
        skill = self.selected.get(step.get("skill"), step.get("skill"))
        if action == "recast":
            if skill == SHISUI and self.tick < self.q_recast_until and not self.channel and not self.motion:
                enemy = self.enemies[0]
                self.q_recast_until = 0
                if self.distance(enemy) <= 4.5:
                    raw = amount(effect(self.skills[SHISUI], "yinzhe_thrust"), self.ranks[SHISUI], self.stats)
                    deep = self.venom >= 10
                    if self.damage(enemy, raw, "physical", SHISUI, label="thrust"):
                        self.apply_venom(3, player_strike=True)
                        if deep:
                            self.control(enemy, "movement_slow", 20, SHISUI, rate=0.75)
                self.record("recast", skill=SHISUI, channel="thrust")
                return True
            if skill == GUXING and self.tick < self.e_recast_until and not self.channel and not self.motion:
                enemy = self.enemies[0]
                self.e_recast_until = 0
                travel = min(3.0, max(0.0, self.distance(enemy) - 1.0))
                self.position += travel if enemy.position >= self.position else -travel
                self.record("position", skill=GUXING, distanceBlocks=self.distance())
                if self.distance(enemy) <= 3.5:
                    raw = amount(effect(self.skills[GUXING], "yinzhe_leap"), self.ranks[GUXING], self.stats) * 0.5
                    if self.damage(enemy, raw, "physical", GUXING, label="leap_2"):
                        self.apply_venom(2, player_strike=True)
                self.record("recast", skill=GUXING, channel="leap_follow")
                return True
            return False
        if action == "cast":
            if skill == YUGU:
                # Only drain when venom is present and either caster took damage or target has enough stacks.
                if self.venom < 5:
                    return False
                if self.selected["r"] == SHIXIN and self.tick >= self.ready.get(SHIXIN, 0) and self.venom < 12:
                    return False
            if skill == SHIXIN:
                # Wait for deep/mature stacks (>=10) when still in close reach, or detonate before target escapes range.
                min_stacks = 5 if (self.execution["type"] == "scripted" or self.tick >= self.end - 24 or self.distance() >= 4.5) else 10
                if self.venom < min_stacks or self.distance() > 5:
                    return False
            if skill == GUXING:
                max_range = 7.0 if self.venom >= 10 else 5.0
                if self.distance() > max_range:
                    return False
        return super().execute(step)

    def start_windup(self, skill, step, work, paid):
        if skill == SHIXIN and paid:
            # Older exports stored the same nine action ticks under commit_windup.
            if not any(e["id"] == f"{skill}.{work}" for e in self.skills[skill]["effects"]):
                work = "commit_windup"
            self.locked_venom, self.venom = self.venom, 0
            self.mother_until = 0
        super().start_windup(skill, step, work, paid)

    def apply(self, skill, row, token, elapsed, label):
        enemy = self.enemies[0]
        kind = row["kind"]
        if kind == "yinzhe_sweep":
            if self.distance(enemy) <= 4.0 + self.initial["targetCollisionDistanceAllowance"]:
                raw = amount(effect(self.skills[SHISUI], "yinzhe_sweep"), self.ranks[SHISUI], self.stats)
                if self.damage(enemy, raw, "physical", SHISUI, label="sweep"):
                    stacks = 3 if self.distance(enemy) >= 2.2 else 2
                    self.apply_venom(stacks, player_strike=True)
                    self.q_recast_until = self.tick + 60
            return
        if kind == "yinzhe_drain":
            if self.venom > 0 and self.distance(enemy) <= 7.0:
                mature = self.venom >= 15
                n = min(5, self.venom)
                self.venom = 0 if mature else self.venom - n
                if mature:
                    self.mother_until = 0
                rank = self.ranks[YUGU]
                raw = 5.0 + 10.0 * rank + 0.10 * n * self.stats["total_physical"] + 0.15 * self.stats["total_spell"]
                self.damage(enemy, raw, "magic", YUGU, label="drain")
                before = self.caster.hp
                missing = self.caster.stats["health"] - before
                if mature:
                    heal_amt = (0.12 * missing + 0.4 * self.stats["bonus_physical"]) * (0.8 if self.is_swarm() else 1.0)
                else:
                    heal_amt = n * (0.008 * missing + 0.04 * self.stats["bonus_physical"])
                self.heal(self.caster, heal_amt, YUGU)
                gained = self.caster.hp - before
                if self.tick < self.hive_until and gained > 0:
                    self.shield(self.caster, gained * 0.5, 40, YUGU)
            return
        if kind == "yinzhe_leap":
            limit = 7.0 if self.venom >= 10 else 5.0
            travel = min(limit, max(0.0, self.distance(enemy) - 1.2))
            self.position += travel if enemy.position >= self.position else -travel
            self.record("position", skill=GUXING, distanceBlocks=self.distance())
            if self.distance(enemy) <= 3.5:
                was_mother = self.venom >= 15
                raw = amount(effect(self.skills[GUXING], "yinzhe_leap"), self.ranks[GUXING], self.stats)
                if self.damage(enemy, raw, "physical", GUXING, label="leap_1"):
                    self.apply_venom(2, player_strike=True)
                    if was_mother:
                        self.e_recast_until = self.tick + 40
            return
        if kind == "yinzhe_molt":
            rank = self.ranks[TUIKE]
            dur = effect(self.skills[TUIKE], "venom")["shield_ticks"]
            size = 25.0 + 15.0 * rank + 0.08 * self.stats["health"]
            self.molt_until = self.tick + dur
            self.shield(self.caster, size, dur, TUIKE)
            return
        if kind == "yinzhe_heart":
            n, self.locked_venom = self.locked_venom, 0
            if n >= 5 and enemy.hp > 0:
                rank = self.ranks[SHIXIN]
                raw = amount(effect(self.skills[SHIXIN], "yinzhe_heart"), rank, self.stats) + n * (3.0 + 2.0 * rank)
                if n >= 15:
                    missing = enemy.stats["health"] - enemy.hp
                    raw += (0.06 + 0.02 * rank) * missing
                self.damage(enemy, raw, "magic", SHIXIN, label="devour_heart")
                if n == 15 and enemy.hp <= 0:
                    self.heal(self.caster, 0.15 * (self.caster.stats["health"] - self.caster.hp), SHIXIN)
            return
        if kind == "yinzhe_hive":
            self.hive_rank = self.ranks[CHAOZONG]
            self.hive_until = self.tick + 120
            self.record("stance_entered", skill=CHAOZONG, untilTick=self.hive_until)
            return
        super().apply(skill, row, token, elapsed, label)
