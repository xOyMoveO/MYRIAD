"""Single-target L3 replay for Qinuo, covering rifle forms, magazine reload, dual drones, armor, and fortress."""

from math import ceil

from combo_calibration import Replay, effect


RESONANCE = "qinuo_resonance"
MATRIX = "qinuo_matrix"
AUTHORIZE = "qinuo_authorize"
FORMATION = "qinuo_formation"
BOOST = "qinuo_boost"
LINK = "qinuo_link"
ARMOR = "qinuo_armor"
FORT = "qinuo_fort"


class QinuoReplay(Replay):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.forms = self.own["basicAttack"]["forms"]["value"]
        self.mag_units = 144
        self.loading_gun = None
        self.load_progress = 0.0
        self.perfect_bonus = False
        self.energy = float(self.conditions.get("qinuoEnergy", 25.0))
        self.drones_placed = [False, False]
        self.drone_landed = [-100, -100]
        self.drone_wait = [0.0, 0.0]
        if self.conditions.get("qinuoPlaced", False):
            self.drones_placed = [True, True]
            self.drone_landed = [-40, -40]
        self.drone_charges = 0 if self.conditions.get("qinuoPlaced", False) else 2
        self.next_drone_charge = 0
        self.mark_until = 0
        self.enhance_until = 0
        self.res_stacks = 0
        self.res_until = 0
        self.last_res_source = None
        self.matrix_hits = [-100, -100]
        self.shred_until = 0
        self.suit_until = 0
        self.suit_tier = 0
        self.suit_q_ready = 0
        self.suit_w_ready = 0
        self.suit_finishing = False
        self.fort_until = 0
        self.fort_q_ready = 0
        self.fort_salvo_done = False
        self.basic_accum = 0.0

    def orbit(self, skill):
        return effect(self.skills[skill], "orbit")[self.ranks[skill] - 1]

    def current_gun(self):
        left, right = self.drones_placed
        if not left and not right:
            return "RAPID"
        if left and not right:
            return "PIERCE"
        if not left and right:
            return "SUPPRESS"
        return "RAIL"

    def gun_cost(self, gun_name):
        return 144 // self.forms[gun_name]["capacity"]

    def effective_attack_speed(self):
        rate = self.stats["attackSpeed"]
        if self.selected_passive() == RESONANCE and self.tick < self.res_until and self.res_stacks > 0:
            rate += self.res_stacks * self.orbit(RESONANCE)["attackSpeed"]
        return min(self.attack_speed_max, rate)

    def deal_qinuo_damage(self, enemy, raw, skill, label=None, is_basic=False):
        if self.tick < self.shred_until:
            shred = self.orbit(MATRIX)["armorReduction"]
            orig = enemy.stats["physicalDefense"]
            enemy.stats = {**enemy.stats, "physicalDefense": orig * (1 - shred)}
            hit = self.damage(enemy, raw, "physical", skill, label=label, rapid=is_basic)
            enemy.stats = {**enemy.stats, "physicalDefense": orig}
            return hit
        return self.damage(enemy, raw, "physical", skill, label=label, rapid=is_basic)

    def gain_energy(self, amount):
        if self.suit_until > self.tick:
            return
        self.energy = min(100.0, self.energy + amount)

    def note_resonance(self, source):
        if self.selected_passive() != RESONANCE:
            return
        rule = self.orbit(RESONANCE)
        if self.tick >= self.res_until:
            self.res_stacks = 0
            self.last_res_source = None
        if self.last_res_source is not None and self.last_res_source != source:
            if self.res_stacks >= rule["stacks"]:
                self.res_stacks = 0
                self.last_res_source = None
                enemy = self.enemies[0]
                form = self.orbit(FORMATION)
                for idx in (0, 1):
                    scale = form["placed"][idx] if self.drones_placed[idx] else form["escort"][idx]
                    self.deal_qinuo_damage(enemy, self.stats["total_physical"] * scale, RESONANCE, f"res_salvo_{idx}")
                gun = self.current_gun()
                self.mag_units = min(144, self.mag_units + self.gun_cost(gun))
                self.gain_energy(4.0)
            else:
                self.res_stacks += 1
                self.last_res_source = source
        else:
            self.last_res_source = source
        self.res_until = self.tick + rule["expire"]

    def check_suit_shield(self):
        if self.suit_until > self.tick:
            val, end = self.caster.shields.get(ARMOR, (0, 0))
            if val <= 0 or end <= self.tick:
                self.suit_until = 0
                self.record("stance_exited", skill=ARMOR, reason="shield_broken")

    def incoming(self, target, kind, raw, multiplier=1.0):
        super().incoming(target, kind, raw, multiplier)
        if target is self.caster:
            self.check_suit_shield()

    def advance(self):
        super().advance()
        if self.next_drone_charge and self.tick >= self.next_drone_charge:
            self.drone_charges += 1
            self.next_drone_charge = self.tick + self.cooldown(FORMATION) if self.drone_charges < 2 else 0
        if self.suit_until and self.tick >= self.suit_until:
            self.suit_until = 0
            self.caster.shields.pop(ARMOR, None)
            self.record("stance_exited", skill=ARMOR, reason="expired")
        if self.fort_until and self.tick >= self.fort_until:
            self.fort_until = 0
            self.record("stance_exited", skill=FORT, reason="expired")
        # Magazine reload progression (assume player hits perfect reload window).
        if self.loading_gun is not None:
            self.load_progress += 1.0
            spec = self.forms[self.loading_gun]
            if self.load_progress >= spec["perfect"]:
                self.perfect_bonus = True
                self.mag_units = 144
                self.loading_gun = None
                self.load_progress = 0.0
                self.gain_energy(5.0)
        # Autonomous drone firing when not in SkyArmor.
        if self.suit_until <= self.tick and self.enemies[0].hp > 0 and self.caster.hp > 0:
            form = self.orbit(FORMATION)
            matrix = self.orbit(MATRIX) if self.selected_passive() == MATRIX else None
            enemy = self.enemies[0]
            for idx in (0, 1):
                if self.drone_wait[idx] > 0:
                    self.drone_wait[idx] = max(0.0, self.drone_wait[idx] - 1.0)
                    continue
                placed = self.drones_placed[idx]
                reach = (12.0 if placed else 16.0) + (matrix["range"] if matrix and placed else 0.0)
                if self.distance(enemy) > reach:
                    continue
                interval = form["interval"][idx]
                if matrix and placed and self.tick - self.drone_landed[idx] >= matrix["calibration"]:
                    interval = max(2.0, interval / (1.0 + matrix["frequency"]))
                self.drone_wait[idx] = interval
                scale = form["placed"][idx] if placed else form["escort"][idx]
                if self.fort_until > self.tick:
                    scale *= 1.0 + self.orbit(FORT)["bonus"]
                if self.deal_qinuo_damage(enemy, self.stats["total_physical"] * scale, FORMATION, f"drone_{idx}"):
                    self.gain_energy(2.0 if idx == 0 else 5.0)
                    if not placed:
                        self.note_resonance("drone")
                    if matrix and placed:
                        self.matrix_hits[idx] = self.tick
                        calibrated = any(self.drones_placed[j] and self.tick - self.drone_landed[j] >= matrix["calibration"]
                                         for j in (0, 1))
                        if calibrated and abs(self.matrix_hits[0] - self.matrix_hits[1]) <= 20:
                            self.shred_until = self.tick + 40

    def basic(self, step):
        if self.channel or self.motion or self.pending:
            return False
        if self.suit_until > self.tick:
            return self.suit_action()
        if self.fort_until > self.tick:
            return self.fort_action()
        if self.loading_gun is not None:
            return False
        gun_name = self.current_gun()
        spec = self.forms[gun_name]
        if self.distance() > spec["range"]:
            return False
        if self.action_progress < self.basic_ready:
            return False
        cost = self.gun_cost(gun_name)
        if self.mag_units < cost:
            self.loading_gun = gun_name
            self.load_progress = 0.0
            return False
        mult = 1.2 if self.perfect_bonus else 1.0
        self.perfect_bonus = False
        self.mag_units -= cost
        if self.mag_units < cost:
            self.loading_gun = gun_name
            self.load_progress = 0.0
        interval = 20.0 / max(0.1, self.effective_attack_speed() * spec["perCycle"])
        self.basic_ready = self.action_progress + interval
        self.record("basic_release", label=step.get("label"), mode=gun_name)
        enemy = self.enemies[0]
        raw = self.stats["total_physical"] * spec["physicalScale"] * mult
        if self.fort_until > self.tick:
            raw *= 1.0 + self.orbit(FORT)["bonus"]
        if self.deal_qinuo_damage(enemy, raw, "basic", label=gun_name, is_basic=True):
            bonus_energy = 1.0 if self.tick < self.shred_until and self.selected_passive() == MATRIX else 0.0
            self.gain_energy(spec["weight"] * 6.0 + bonus_energy)
            self.note_resonance("rifle")
        return True

    def suit_action(self):
        enemy = self.enemies[0]
        rule = self.orbit(ARMOR)
        if self.tick >= self.suit_q_ready and self.distance(enemy) <= 15.0:
            self.suit_q_ready = self.tick + 60
            self.later(8, self.deal_qinuo_damage, enemy, self.stats["total_physical"] * rule["pierce"], ARMOR, "armor_q")
            self.record("released", skill=ARMOR, label="armor_q")
            return True
        if self.tick >= self.suit_w_ready and self.distance(enemy) <= 3.5:
            self.suit_w_ready = self.tick + 80
            self.deal_qinuo_damage(enemy, self.stats["total_physical"] * rule["slash"], ARMOR, "armor_w_1")
            self.later(5, self.deal_qinuo_damage, enemy, self.stats["total_physical"] * rule["slash"], ARMOR, "armor_w_2")
            self.record("released", skill=ARMOR, label="armor_w")
            return True
        if not self.suit_finishing and self.tick >= self.end - 18 and self.distance(enemy) <= 18.0:
            self.suit_finishing = True
            rem_sec = max(0.0, (self.suit_until - self.tick) / 20.0)
            power = rule["k"] * (1.0 + 0.15 * self.suit_tier) * (1.0 + min(0.2, 0.03 * rem_sec))
            total = self.stats["total_physical"] * (4 * 0.15 + 0.90) * power
            self.later(10, self.deal_qinuo_damage, enemy, total, ARMOR, "armor_finale")
            self.later(10, self.exit_suit)
            self.record("released", skill=ARMOR, label="armor_finale")
            return True
        if self.action_progress >= self.basic_ready and self.distance(enemy) <= 16.0:
            interval = 20.0 / max(0.1, self.effective_attack_speed() * 6.0)
            self.basic_ready = self.action_progress + interval
            self.record("basic_release", label="armor_shot", mode="ARMOR")
            self.deal_qinuo_damage(enemy, self.stats["total_physical"] * 0.18, ARMOR, label="armor_shot", is_basic=True)
            return True
        return False

    def exit_suit(self):
        self.suit_until = 0
        self.caster.shields.pop(ARMOR, None)
        self.record("stance_exited", skill=ARMOR, reason="finale")

    def fort_action(self):
        enemy = self.enemies[0]
        rule = self.orbit(FORT)
        if self.tick >= self.fort_q_ready and self.distance(enemy) <= 22.0:
            self.fort_q_ready = self.tick + 80
            self.later(14, self.deal_qinuo_damage, enemy, self.stats["total_physical"] * rule["blast"], FORT, "fort_blast")
            self.record("released", skill=FORT, label="fort_blast")
            return True
        if not self.fort_salvo_done and self.tick >= self.end - 18 and self.distance(enemy) <= 22.0:
            self.fort_salvo_done = True
            self.later(12, self.deal_qinuo_damage, enemy, self.stats["total_physical"] * rule["salvo"] * 3.0, FORT, "fort_salvo")
            self.fort_until = 0
            self.record("released", skill=FORT, label="fort_salvo")
            return True
        if self.action_progress >= self.basic_ready and self.distance(enemy) <= 22.0:
            self.basic_ready = self.action_progress + 5.0
            self.record("basic_release", label="fort_shell", mode="FORT")
            self.deal_qinuo_damage(enemy, self.stats["total_physical"] * rule["shell"], FORT, label="fort_shell", is_basic=True)
            return True
        return False

    def execute(self, step):
        action = step["action"]
        skill = self.selected.get(step.get("skill"), step.get("skill"))
        if self.suit_until > self.tick:
            if action == "basic_attack":
                return self.suit_action()
            return False
        if self.fort_until > self.tick:
            if action == "basic_attack":
                return self.fort_action()
            return False
        if action == "cast" and skill == FORMATION:
            # Deploy drones when matrix, link, or fortress benefits from placed cannons;
            # keep escort drones otherwise for resonance and pulse boost follow-up.
            wants_placed = (self.selected_passive() == MATRIX or self.selected["e"] == LINK or self.selected["r"] == FORT)
            need = 2 if (self.selected["r"] == FORT or self.selected_passive() == MATRIX) else (1 if wants_placed else 0)
            placed_count = sum(self.drones_placed)
            if placed_count >= need or self.drone_charges <= 0 or self.channel or self.motion:
                return False
            idx = 0 if not self.drones_placed[0] else 1
            self.drones_placed[idx] = True
            self.drone_landed[idx] = self.tick
            if self.drone_charges == 2:
                self.next_drone_charge = self.tick + self.cooldown(FORMATION)
            self.drone_charges -= 1
            self.record("committed", skill=FORMATION, drone=idx)
            return True
        if action == "recast" and skill == AUTHORIZE:
            if self.tick < self.enhance_until and self.tick < self.mark_until and self.energy >= self.orbit(AUTHORIZE)["repeatCost"]:
                self.energy -= self.orbit(AUTHORIZE)["repeatCost"]
                self.enhance_until = 0
                enemy = self.enemies[0]
                form = self.orbit(FORMATION)
                for idx in (0, 1):
                    scale = form["placed"][idx] if self.drones_placed[idx] else form["escort"][idx]
                    self.deal_qinuo_damage(enemy, self.stats["total_physical"] * scale, AUTHORIZE, f"auth_follow_{idx}")
                self.record("recast", skill=AUTHORIZE, channel="authorize_followup")
                return True
            return False
        if action == "cast" and skill == LINK:
            if not any(self.drones_placed):
                return False
        if action == "cast" and skill == FORT:
            if not all(self.drones_placed):
                return False
        return super().execute(step)

    def apply(self, skill, row, token, elapsed, label):
        enemy = self.enemies[0]
        kind = row["kind"]
        if kind == "qinuo_authorize":
            rule = self.orbit(AUTHORIZE)
            if self.distance(enemy) <= rule["range"]:
                raw = rule["flat"] + rule["physicalScale"] * self.stats["total_physical"]
                if self.deal_qinuo_damage(enemy, raw, AUTHORIZE, label="marker"):
                    self.mark_until = self.tick + rule["mark"]
                    self.enhance_until = self.tick + 20
                    self.gain_energy(6.0)
            return
        if kind == "qinuo_boost":
            rule = self.orbit(BOOST)
            travel = min(float(rule["range"]), max(0.0, self.distance(enemy) - 3.5))
            self.position += travel if enemy.position >= self.position else -travel
            self.record("position", skill=BOOST, distanceBlocks=self.distance())
            if self.tick < self.mark_until:
                form = self.orbit(FORMATION)
                for idx in (0, 1):
                    if not self.drones_placed[idx]:
                        self.deal_qinuo_damage(enemy, self.stats["total_physical"] * form["escort"][idx], BOOST, f"boost_shot_{idx}")
            return
        if kind == "qinuo_link":
            rule = self.orbit(LINK)
            if self.distance(enemy) <= rule["range"]:
                scale = rule["pierce"] if self.drones_placed[1] else rule["sweep"] * 6.0
                self.deal_qinuo_damage(enemy, self.stats["total_physical"] * scale, LINK, label="link_shot")
            return
        if kind == "qinuo_armor":
            rule = self.orbit(ARMOR)
            self.drones_placed = [False, False]
            tier = 2 if self.energy >= 80 else (1 if self.energy >= 40 else 0)
            self.suit_tier = tier
            self.energy = 0.0
            dur = rule["duration"][tier]
            self.suit_until = self.tick + dur
            self.suit_q_ready = self.tick
            self.suit_w_ready = self.tick
            self.suit_finishing = False
            shield_hp = self.stats["health"] * rule["maxHealthShield"]
            self.shield(self.caster, shield_hp, dur, ARMOR)
            self.record("stance_entered", skill=ARMOR, tier=tier, untilTick=self.suit_until)
            return
        if kind == "qinuo_fort":
            rule = self.orbit(FORT)
            self.fort_until = self.tick + rule["duration"]
            self.fort_q_ready = self.tick
            self.fort_salvo_done = False
            self.record("stance_entered", skill=FORT, untilTick=self.fort_until)
            return
        super().apply(skill, row, token, elapsed, label)
