"""Single-target L3 replay for Opera Twins (Hu Zuo & Hu Wei), modeling dual bodies, relay marks, and close swaps."""

from math import ceil

from combo_calibration import Replay, effect


DUET = "huzuo_duet"
TRICK = "huzuo_trick"
DART = "huzuo_dart"
DOUBLE = "huzuo_double"
BRIDGE = "huzuo_bridge"
MASKS = "huzuo_masks"
OPENING = "huzuo_opening"
CURTAIN = "huzuo_curtain"


class HuzuoReplay(Replay):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.forms = self.own["basicAttack"]["forms"]["value"]
        self.wei = False  # False: Hu Zuo (ranged dart), True: Hu Wei (melee blades)
        self.zuo_step = 0
        self.wei_step = 0
        self.swap_ready = 0
        self.wei_ready = {}
        self.mark_owner = None
        self.mark_until = 0
        self.last_relay_tick = -1000
        self.q_recast_until = 0
        self.q_recast_wei = False
        self.ambush_ready = False
        self.roll_until = 0

    def twins(self, skill):
        return effect(self.skills[skill], "twins")[self.ranks[skill] - 1]

    def body_ad(self, wei):
        if not wei:
            return self.stats["total_physical"]
        base, growth = self.forms["weiAd"]
        innate = base + growth * (self.level - 1)
        purchased = self.stats["total_physical"] - (
            self.own["attributes"]["physicalAttack"]["value"][self.level - 1]
        )
        return innate + purchased

    def body_bonus_ad(self, wei):
        if not wei:
            return self.stats["bonus_physical"]
        base, growth = self.forms["weiAd"]
        return self.body_ad(True) - base

    def body_cooldown(self, skill, wei):
        if not wei:
            return self.cooldown(skill)
        base = self.twins(skill)["weiCooldown"]
        if base <= 0:
            return base
        scale = 1 + self.haste["perPurchase"] * self.stats["cooldownPurchases"] / self.haste["denominatorBase"]
        return max(self.haste["minPositiveTicks"], int(base // scale))

    def body_mana(self, skill, wei):
        return self.twins(skill)["weiCost"] if wei else self.mana_cost(skill)

    def try_relay(self, enemy, from_wei, can_apply):
        if self.selected_passive() != DUET:
            return False
        rule = self.twins(DUET)
        if self.mark_owner is not None and self.tick < self.mark_until and self.mark_owner != from_wei:
            repeat = (self.tick - self.last_relay_tick) <= rule["chainTicks"]
            self.last_relay_tick = self.tick
            self.mark_owner = from_wei if can_apply else None
            self.mark_until = self.tick + rule["mark"] if can_apply else 0
            c0, c1, c2 = rule["relay"]
            raw = c0 + c1 * self.level + c2 * self.body_bonus_ad(from_wei)
            if repeat:
                raw *= 1.0 + rule["relayBonus"]
            self.damage(enemy, raw, "physical", DUET, label="relay_detonate")
            self.swap_ready = max(self.tick, self.swap_ready - rule["refund"])
            return True
        if can_apply:
            self.mark_owner = from_wei
            self.mark_until = self.tick + rule["mark"]
            self.record("passive_mark", skill=DUET, body="wei" if from_wei else "zuo")
        return False

    def swap_body(self):
        if self.tick < self.swap_ready or self.channel or self.motion:
            return False
        swap_ticks = self.forms["swapTicks"][0]
        swap_cd = self.forms["swapCooldown"][0]
        self.wei = not self.wei
        self.swap_ready = self.tick + swap_cd
        self.input_ready = max(self.input_ready, self.tick + swap_ticks)
        self.record("stance", skill=DUET if self.selected_passive() == DUET else TRICK,
                    body="wei" if self.wei else "zuo")
        return True

    def basic(self, step):
        if self.channel or self.motion or self.pending or self.action_progress < self.basic_ready:
            return False
        reach = 3.2 if self.wei else self.own["basicAttack"]["range"]["value"]
        if self.distance() > reach:
            return False
        self.basic_release(step.get("label"), False, False)
        return True

    def basic_release(self, label, quick, full):
        enemy = self.enemies[0]
        interval = max(1, ceil(20 / max(0.1, self.effective_attack_speed())))
        self.basic_ready = self.action_progress + interval
        if not self.wei:
            scales = self.forms["zuo"]
            scale = scales[self.zuo_step % len(scales)]
            self.zuo_step += 1
            self.record("basic_release", label=label, mode=f"zuo_{self.zuo_step}")
            raw = self.body_ad(False) * scale
            if self.damage(enemy, raw, "physical", "basic", label="zuo_dart"):
                self.try_relay(enemy, False, self.zuo_step % 3 == 0)
        else:
            scales = self.forms["wei"]
            scale = scales[self.wei_step % len(scales)]
            self.wei_step += 1
            bonus = 0.0
            if self.ambush_ready:
                self.ambush_ready = False
                bonus += self.twins(DOUBLE)["bonus"]
            if self.tick < self.roll_until:
                self.roll_until = 0
                bonus += self.twins(BRIDGE)["roll"]
            raw = self.body_ad(True) * scale + bonus * self.body_bonus_ad(True)
            self.record("basic_release", label=label, mode=f"wei_{self.wei_step}")
            if self.damage(enemy, raw, "physical", "basic", label="wei_blade"):
                self.try_relay(enemy, True, self.wei_step % 3 == 0)

    def execute(self, step):
        action = step["action"]
        if action == "swap_body":
            if self.wei:
                if self.tick < self.wei_ready.get(DART, 0) and self.tick >= self.ready.get(DART, 0):
                    return self.swap_body()
                return False
            # Swap from Hu Zuo to Hu Wei once Hu Zuo has cast Q or applied a mark.
            if self.mark_owner is False or self.tick < self.ready.get(DART, 0):
                return self.swap_body()
            return False
        skill = self.selected.get(step.get("skill"), step.get("skill"))
        if action == "recast" and skill == DART:
            if self.tick < self.q_recast_until and not self.channel and not self.motion:
                enemy = self.enemies[0]
                self.q_recast_until = 0
                if not self.q_recast_wei:
                    pull = 3.0 if self.selected_passive() == DUET and self.last_relay_tick == self.tick else 1.5
                    pull = min(pull, max(0.0, self.distance(enemy) - 1.5))
                    enemy.position += -pull if enemy.position >= self.position else pull
                    self.record("recast", skill=DART, channel="zuo_pull")
                else:
                    travel = min(3.0, max(0.0, self.distance(enemy) - 1.0))
                    self.position += travel if enemy.position >= self.position else -travel
                    self.record("position", skill=DART, distanceBlocks=self.distance())
                    base, scale = self.twins(DART)["wei"]
                    raw = 0.5 * (base + scale * self.body_ad(True))
                    self.damage(enemy, raw, "physical", DART, label="wei_q_follow")
                    self.record("recast", skill=DART, channel="wei_follow")
                return True
            return False
        if action == "cast" and skill in (DART, DOUBLE, BRIDGE, MASKS):
            cd_table = self.wei_ready if self.wei else self.ready
            if self.channel or self.motion or self.pending or self.tick < self.input_ready or self.tick < cd_table.get(skill, 0):
                return False
            cost = self.body_mana(skill, self.wei)
            if cost > self.mana:
                return False
            if skill == DART:
                reach = self.twins(DART)["range"][1 if self.wei else 0]
                if self.distance() > reach:
                    return False
            self.mana -= cost
            cd_table[skill] = self.tick + self.body_cooldown(skill, self.wei)
            self.record("committed", skill=skill, body="wei" if self.wei else "zuo", manaCost=cost, manaLeft=self.mana)
            self.cast_body_skill(skill, self.wei)
            return True
        return super().execute(step)

    def cast_body_skill(self, skill, wei):
        enemy = self.enemies[0]
        rule = self.twins(skill)
        if skill == DART:
            if not wei:
                base, scale = rule["zuo"]
                raw = base + scale * self.body_ad(False)
                if self.damage(enemy, raw, "physical", DART, label="zuo_q"):
                    self.try_relay(enemy, False, True)
                    self.q_recast_until = self.tick + rule["recast"]
                    self.q_recast_wei = False
            else:
                travel = min(float(rule["range"][1]), max(0.0, self.distance(enemy) - 1.2))
                self.position += travel if enemy.position >= self.position else -travel
                self.record("position", skill=DART, distanceBlocks=self.distance())
                base, scale = rule["wei"]
                raw = base + scale * self.body_ad(True)
                if self.damage(enemy, raw, "physical", DART, label="wei_q"):
                    relayed = self.try_relay(enemy, True, True)
                    if relayed:
                        self.q_recast_until = self.tick + rule["recast"]
                        self.q_recast_wei = True
            return
        if skill == DOUBLE:
            if not wei:
                travel = min(4.0, max(0.0, self.distance(enemy) - 2.0))
                self.position += travel if enemy.position >= self.position else -travel
                self.record("position", skill=DOUBLE, distanceBlocks=self.distance())
            else:
                self.ambush_ready = True
                self.record("released", skill=DOUBLE, label="wei_ambush")
            return
        if skill == BRIDGE:
            if not wei:
                travel = min(float(rule["range"]), max(0.0, self.distance(enemy) - 2.0))
                self.position += travel if enemy.position >= self.position else -travel
                self.record("position", skill=BRIDGE, distanceBlocks=self.distance())
            else:
                travel = min(5.0, max(0.0, self.distance(enemy) - 1.2))
                self.position += travel if enemy.position >= self.position else -travel
                self.roll_until = self.tick + rule["line"]
                self.record("position", skill=BRIDGE, distanceBlocks=self.distance())
            return
        if skill == MASKS:
            if wei:
                self.position += 3.0 if enemy.position >= self.position else -3.0
                self.record("position", skill=MASKS, distanceBlocks=self.distance())
            else:
                self.record("released", skill=MASKS, label="disguise")
            return

    def apply(self, skill, row, token, elapsed, label):
        enemy = self.enemies[0]
        kind = row["kind"]
        if kind == "huzuo_opening":
            rule = self.twins(OPENING)
            if self.distance(enemy) <= rule["range"] + self.initial["targetCollisionDistanceAllowance"]:
                total = rule["flat"] + rule["bonus"] * self.body_bonus_ad(self.wei)
                shares = rule["shares"]
                start_wei = self.wei
                if self.damage(enemy, total * shares[0], "physical", OPENING, label="opening_1"):
                    if not start_wei:
                        self.control(enemy, "root", 12, OPENING)
                    else:
                        self.control(enemy, "movement_slow", 20, OPENING, rate=0.65)
                self.later(8, self.damage, enemy, total * shares[1], "physical", OPENING, "opening_2")
                self.later(16, self.damage, enemy, total * shares[2], "physical", OPENING, "opening_3")
            return
        if kind == "huzuo_curtain":
            rule = self.twins(CURTAIN)
            for idx in range(rule["swaps"]):
                step = min(4.0, max(0.0, self.distance(enemy) - 1.5))
                if step > 0:
                    self.position += step if enemy.position >= self.position else -step
                    self.record("position", skill=CURTAIN, distanceBlocks=self.distance(), label=f"curtain_swap_{idx + 1}")
            return
        super().apply(skill, row, token, elapsed, label)
