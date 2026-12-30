"""Two teams share a clock. Death, structures and kills resolve after both act."""

from collections import Counter
from math import dist
from random import Random

from choose import choose
from model import LIMIT, STEP, STYLES, Camp, Hero, lane_money, wave
from terrain import terrain


class Game:
    # No overrides for the published first-round controls.
    profile = None

    def __init__(self, rules, styles, rosters, seed, reverse=False, record=False):
        self.rules = rules
        self.styles = [STYLES[k] for k in styles]
        self.board = b = terrain(
            rules.layout, rules.forge, rules.crossing, rules.inner_exit
        )
        self.teams = [
            [Hero(j, i, k, b) for i, k in enumerate(team)]
            for j, team in enumerate(rosters)
        ]
        self.all = self.teams[0] + self.teams[1]
        # RNG streams follow policy and roster on side swaps. Economy changes
        # cannot advance the damage stream through an extra decision draw.
        self.policy_rng = [Random(seed * 53 + (s ^ reverse)) for s in (0, 1)]
        self.fight_rng = [Random(seed * 73 + (s ^ reverse)) for s in (0, 1)]
        self.camps = [Camp(site, b) for site in b.sites]
        self.partners = {}
        for i, c in enumerate(self.camps):
            if c.mob.first != 20:
                continue
            for other in self.camps:
                if (
                    c != other
                    and other.mob.first == 20
                    and c.site.side == other.site.side
                    and b.cost[c.site.node][other.site.node] <= 16
                ):
                    self.partners[i] = other
                    break
        self.waves = [[], []]
        self.tier = [0, 0]
        self.health = [6000.0, 6000.0]
        self.post = [b.point(b.towers[s][0]) for s in (0, 1)]
        self.front = [b.nearest(b.length / 2)] * 2
        self.danger = [False, False]
        self.crab = [0, 0]
        self.forge = [0, 0]
        self.lock = [None, None]
        self.stacks = [0, 0]
        self.watch = [0, 0]
        self.ward_posts = [
            (x, c.pos[1])
            for c in self.camps
            if c.site.kind == "watch"
            for x in (-22, 22)
        ]
        self.log = Counter()
        self.sides = [Counter(), Counter()]
        self.t = 0
        self.first = None
        self.first_loser = None
        self.trace = [] if record else None
        self.wave_no = 0
        self.next_wave = 35
        self.rethink = [0, 0]

    def towers_and_waves(self):
        b, t = self.board, self.t
        if t >= self.next_wave:
            self.wave_no += 1
            self.next_wave += self.rules.wave
            for side in (0, 1):
                boost = self.forge[side] >= max(1, self.rules.supply)
                self.waves[side].append(
                    wave(
                        t, side, self.wave_no, b.length, boost, self.tier[1 - side] == 2
                    )
                )
                self.forge[side] -= boost * max(1, self.rules.supply)
                self.log["powered"] += boost
                self.log["waves"] += 1
        # One front per team. Reinforcements join behind the current wave.
        left = self.waves[0][0].s if self.waves[0] else 0
        right = self.waves[1][0].s if self.waves[1] else b.length
        stop = (left + right) / 2
        speed = self.profile.advance if self.profile else 5.2
        for side in (0, 1):
            other = 1 - side
            target = b.towers[other][self.tier[other]]
            for w in self.waves[side]:
                if side == 0:
                    w.s = min(w.s + STEP * speed, stop, target - 5)
                else:
                    w.s = max(w.s - STEP * speed, stop, target + 5)
        for side in (0, 1):
            friend, enemy = self.waves[side], self.waves[1 - side]
            home = b.towers[side][self.tier[side]]
            hostile = b.towers[1 - side][self.tier[1 - side]]
            self.danger[side] = bool(enemy and abs(home - enemy[0].s) < 34)
            if friend and enemy:
                aim = (friend[0].s + enemy[0].s) / 2
                if abs(friend[0].s - hostile) < 25:
                    aim = hostile
                if self.danger[side]:
                    aim = enemy[0].s
            elif friend:
                aim = friend[0].s + (10 if side == 0 else -10)
            elif enemy:
                aim = enemy[0].s + (-10 if side == 0 else 10)
            else:
                aim = b.length / 2
            self.front[side] = b.nearest(
                max(b.towers[0][self.tier[0]], min(b.towers[1][self.tier[1]], aim))
            )

    def ward_sees(self, side, pos):
        return self.watch[side] > self.t and any(
            dist(pos, p) <= 22 for p in self.ward_posts
        )

    def contribution(self, h):
        if h.job >= 0:
            c = self.camps[h.job]
            if c.hp and dist(c.pos, h.pos) <= 16:
                c.contributions[h] = self.t

    def move(self):
        for h in self.all:
            h.active = False
            h.hurt = False
            if h.dead:
                if self.t < h.dead:
                    continue
                h.spawn(self.board)
                self.rethink[h.side] = self.t
            if h.hp < h.maxhp * 0.3:
                h.returning = True
                h.job = -1
            if h.returning and self.t - h.last_hit >= 8:
                h.spawn(self.board)
                self.log["recalls"] += 1
                self.rethink[h.side] = self.t
        for s in (0, 1):
            if self.t >= self.rethink[s]:
                choose(self, s)
                self.rethink[s] = self.t + 6
        for h in self.all:
            if h.dead:
                continue
            if h.returning:
                dest = h.home
            elif h.job >= 0:
                dest = self.camps[h.job].site.node
            else:
                dest = self.front[h.side]
            self.travel(h, dest, h.speed * self.rules.mobility * STEP)
            h.zone = self.board.zone(h.pos)
            if h.node == h.next == h.home:
                h.hp = h.maxhp
                if h.returning:
                    self.rethink[h.side] = self.t + STEP
                h.returning = False
            elif self.t - h.last_hit >= 8:
                h.hp = min(h.maxhp, h.hp + STEP * 18)

    def travel(self, h, dest, budget):
        h.move(self.board, dest, budget)

    def fight(self):
        damage = Counter()
        credit = {}
        occupied = set()
        for s in (0, 1):
            rng = self.fight_rng[s]
            for h in self.teams[s]:
                if h.dead or h.returning:
                    continue
                if h.heal:
                    ally = min(
                        (
                            a
                            for a in self.teams[s]
                            if not a.dead and dist(h.pos, a.pos) < 16
                        ),
                        key=lambda a: a.hp / a.maxhp,
                    )
                    heal = min(ally.maxhp - ally.hp, h.heal * STEP)
                    ally.hp += heal
                    if heal > 0 and ally != h:
                        h.active = True
                        self.log[h.zone + "_assists"] += STEP
                        self.contribution(h)
                        if self.profile:
                            self.protect(h, ally)
                foes = [
                    a
                    for a in self.teams[1 - s]
                    if not a.dead and dist(h.pos, a.pos) <= h.reach
                ]
                if not foes:
                    continue
                # Cut the hostile escort while outnumbered or under siege.
                if self.rules.clear_first and self.waves[1 - s]:
                    front = self.waves[1 - s][0]
                    if (self.danger[s] or len(foes) >= 2) and dist(
                        h.pos, self.board.point(front.s)
                    ) <= h.reach + 4:
                        continue
                # Commit to an exposed structure with allied minions instead of
                # resetting every late push to chase the nearest defender.
                enemy = 1 - s
                if (
                    self.tier[enemy]
                    and self.danger[enemy]
                    and dist(h.pos, self.post[enemy]) < h.reach + 3
                    and any(
                        abs(w.s - self.board.towers[enemy][self.tier[enemy]]) <= 12
                        for w in self.waves[s]
                    )
                ):
                    continue
                # Choose between PvP and farming before seeing the damage roll.
                # A failed hit still consumes the action.
                if rng.random() > 0.66:
                    continue
                occupied.add(h)
                victim = min(foes, key=lambda a: a.hp / a.maxhp + rng.random() * 0.43)
                if rng.random() > 0.83:
                    continue
                h.active = victim.hurt = True
                self.contribution(h)
                impact = (
                    h.dps
                    * STEP
                    * (0.7 + rng.random() * 0.6)
                    * self.rules.combat
                    * h.power
                    / (0.68 + 0.32 * victim.power)
                )
                if self.crab[1 - s] > self.t:
                    impact *= 0.90
                damage[victim] += impact
                if (
                    self.rules.aggro
                    and self.tier[enemy] < 2
                    and not self.lock[enemy]
                    and dist(self.post[enemy], h.pos) <= 16
                    and dist(self.post[enemy], victim.pos) <= 16
                ):
                    self.lock[enemy] = h
                if self.profile:
                    self.contact(h, victim)
                credit[victim] = h
                self.log[victim.zone + "_pvp"] += impact
                if h.zone == victim.zone:
                    self.log[h.zone + "_local"] += impact
                if h.job >= 0 and h.job == victim.job:
                    c = self.camps[h.job]
                    if (
                        c.hp
                        and dist(c.pos, victim.pos) <= 12
                        and dist(c.pos, h.pos) <= 18
                    ):
                        # Record contact over a shared target separately from
                        # both teams actually striking it in the same window.
                        self.log["site_contact"] += 1
        return damage, credit, occupied

    def jungle(self, damage, occupied):
        attacks = {}
        for h in self.all:
            if h.dead or h.job < 0 or h in occupied or h.returning:
                continue
            c = self.camps[h.job]
            if dist(c.pos, h.pos) > min(10, h.reach):
                continue
            if not c.hp:
                c.observe(h.side, self.t, True)
                if c.ready - self.t > 8:
                    self.rethink[h.side] = self.t + STEP
                continue
            if h.heal and c.site.side >= 0:
                continue
            h.active = True
            occupied.add(h)
            attacks.setdefault(c, []).append(h)
            c.hits[h.side] = self.t
            c.contributions[h] = self.t
            if abs(c.hits[0] - c.hits[1]) <= 10:
                c.challenge()
        for c, hitters in attacks.items():
            if self.profile:
                self.touch(c, hitters)
            if (
                c.site.side >= 0
                and self.first_loser is not None
                and self.tier[self.first_loser] > self.tier[1 - self.first_loser]
            ) and any(h.side == self.first_loser for h in hitters):
                self.log["trailing_farm"] += STEP
            amounts = []
            for h in hitters:
                mul = 0.8 + self.fight_rng[h.side].random() * 0.4
                amounts.append(h.pve * STEP * h.power * mul)
                damage[h] += c.mob.hit * STEP / len(hitters)
            c.hp -= sum(amounts)
            if hasattr(c, "milestone"):
                c.milestone(self, hitters[amounts.index(max(amounts))])
            if c.hp > 0:
                continue
            # The highest damage this step wins simultaneous finishes.
            h = hitters[amounts.index(max(amounts))]
            s = h.side
            c.clear(s, self.t)
            self.rethink[s] = self.t + STEP
            boost = self.rules.bounty if c.site.side >= 0 else 1.0
            if self.rules.supply:
                self.forge[s] = min(self.rules.supply + 2, self.forge[s] + c.supply())
            if c.site.kind == "crab":
                self.crab[s] = self.t + 90
                # Crab grants team siege, but income only to the finisher.
                self.farm_pay(h, c.mob.gold, c.mob.xp)
            else:
                if not self.rules.supply and c.site.kind == "forge":
                    self.forge[s] = 2
                if c.site.kind == "watch":
                    self.watch[s] = self.t + 60
                if c.site.kind == "spring":
                    for a in self.teams[s]:
                        if not a.dead and dist(c.pos, a.pos) <= 18:
                            heal = min(a.maxhp - a.hp, 0.24 * a.maxhp)
                            a.hp += heal
                            self.log["spring_heal"] += heal
                self.farm_pay(h, c.mob.gold * boost, c.mob.xp * boost)
                if c.site.side >= 0 and self.rules.escort:
                    allies = [
                        a
                        for a in self.teams[s]
                        if a != h
                        and not a.dead
                        and not a.returning
                        and dist(c.pos, a.pos) < 16
                        and self.t - c.contributions.get(a, -100) <= 8
                    ]
                    if allies:
                        aid = min(allies, key=lambda a: a.gold)
                        share = self.rules.escort * boost
                        aid.payment(c.mob.gold * share, c.mob.xp * share)
                        aid.last_camp_pay = self.t
                        self.log["escort_pay"] += 1
            self.sides[s]["camps"] += 1
            self.log[h.role + "_clears"] += 1
            if c.site.side >= 0:
                self.log[h.role + "_ordinary"] += 1
            if c.site.kind != "crab":
                self.sides[s]["field"] += 1
                self.log["non_crab"] += 1
            if c.site.kind == "scout" and self.t < 60 and c.site.side == s:
                self.sides[s]["early_scouts"] += 1
            if c.site.side >= 0:
                self.sides[s]["jungle"] += 1
                h.last_camp_pay = self.t
            self.log["guard_last_hit"] += bool(h.heal and c.site.side >= 0)
            if c.site.side == s and self.tier[s] > self.tier[1 - s]:
                self.log["trailing_clear"] += 1

    def farm_pay(self, h, gold, xp):
        h.payment(gold, xp)

    def relief(self, side, finisher, v):
        # Redirect one nearby share to an active teammate behind in XP.
        # Only a last hit funds it. No positional or role requirements.
        if not self.rules.relief or finisher is None:
            return
        eligible = [
            a
            for a in self.teams[side]
            if not a.dead
            and a != finisher
            and (a.active or self.t - a.contributed <= 30)
        ]
        if not eligible:
            return
        lowest = min(eligible, key=lambda a: (a.xp, a.gold))
        lowest.payment(0.25 * v.gold, 0.8 * v.xp)
        self.log["relief_xp"] += 0.8 * v.xp
        self.log["relief_" + lowest.role] += 0.8 * v.xp

    def settle_wave(self, side, wave, pos, hitters, payments):
        if wave.hp <= 0:
            payments.append((side, wave, pos, hitters, True))

    def structure_scale(self, side, escorted, helped):
        return 1

    def lane(self, damage, occupied):
        t, b = self.t, self.board
        # Defer wave removal until both attacks have resolved.
        deaths = []
        for s in (0, 1):
            opp = 1 - s
            friendly, enemy = self.waves[s], self.waves[opp]
            post = b.towers[s][self.tier[s]]
            active = [
                h
                for h in self.teams[s]
                if not h.dead and not h.returning and h not in occupied
            ]
            tower = (59, 93, 126)[self.tier[s]] * self.rules.tower
            hero = self.lock[s]
            if hero and (hero.dead or dist(hero.pos, self.post[s]) > 16):
                self.lock[s] = None
                self.stacks[s] = 0
            if self.lock[s]:
                self.log["tower_retaliations"] += 1
                damage[hero] += (
                    tower
                    * STEP
                    * (1 + min(1, t / 1200))
                    * (1 + min(4, self.stacks[s]) * 0.3)
                )
                self.stacks[s] += 1
                tower = 0
            if enemy:
                v = enemy[0]
                px = b.point(v.s)
                hitters = [h for h in active if dist(h.pos, px) <= h.reach + 4]
                for h in hitters:
                    h.active = True
                    occupied.add(h)
                v.hp -= (
                    sum(
                        h.pve
                        * h.power
                        * 0.48
                        * (self.push(h) if self.profile else 1)
                        / (self.rules.siege_wave if v.empowered else 1)
                        for h in hitters
                    )
                    * STEP
                )
                v.hp -= (
                    sum(
                        w.attack * (self.rules.siege_wave if w.empowered else 1)
                        for w in friendly
                        if abs(w.s - v.s) <= 10
                    )
                    * STEP
                )
                if abs(post - v.s) <= 16:
                    v.hp -= (
                        tower * STEP * (self.tower_vs_wave(s, v) if self.profile else 1)
                    )
                self.settle_wave(s, v, px, hitters, deaths)
            if not enemy or abs(post - enemy[0].s) > 16:
                targets = [
                    h
                    for h in self.teams[opp]
                    if not h.dead and dist(self.post[s], h.pos) < 16
                ]
                if targets:
                    damage[min(targets, key=lambda h: h.hp)] += tower * STEP
        for s in (0, 1):
            opp = 1 - s
            under = [
                w
                for w in self.waves[s]
                if abs(w.s - b.towers[opp][self.tier[opp]]) <= 12
            ]
            hitters = [
                h
                for h in self.teams[s]
                if not h.dead
                and h not in occupied
                and not h.returning
                and dist(h.pos, self.post[opp])
                <= h.reach
                + 3
                + (self.profile.range_pad if self.profile and h.reach >= 12 else 0)
            ]
            for h in hitters:
                h.active = True
            mult = 1.0 if under else 0.2
            if self.crab[s] > t:
                mult *= 1.30
            protection = (
                1.0 if self.tier[opp] == 2 else min(1, 0.75 + max(0, t - 180) / 1200)
            )
            dmg = sum(w.attack * (1.6 if w.empowered else 1) for w in under) * (
                1.25
                if self.crab[s] > t and (not self.profile or self.escorted(s, under))
                else 1
            )
            dmg += sum(
                h.pve
                * h.power
                * 1.18
                * mult
                * (1 + min(1.9, max(0, t - 300) / 420))
                * (self.contact_factor(h, opp) if self.profile else 1)
                for h in hitters
            )
            scale = self.structure_scale(s, bool(under), bool(hitters))
            amount = dmg * STEP * protection * scale
            extra = (
                sum(0.6 * w.attack for w in under if w.empowered)
                * (
                    1.25
                    if self.crab[s] > t
                    and (not self.profile or self.escorted(s, under))
                    else 1
                )
                * STEP
                * protection
                * scale
            )
            # Only count incremental direct damage up to the remaining HP.
            self.log["forge_push"] += min(amount, self.health[opp]) - min(
                amount - extra, self.health[opp]
            )
            self.health[opp] -= amount
        for s, v, pos, hitters, remove in deaths:
            if remove:
                self.waves[1 - s].pop(0)
            nearby = [h for h in self.teams[s] if not h.dead and dist(h.pos, pos) <= 24]
            finisher = max(hitters, key=lambda h: h.pve * h.power, default=None)
            if self.profile:
                self.prepare_pay(s)
            self.relief(s, finisher, v)
            self.record_coverage(s, v, nearby, remove)
            self.sides[s]["wave"] += 1
            self.log["wave_contacts"] += len(nearby)
            self.log["double_income"] += sum(t - h.last_camp_pay <= 10 for h in nearby)
            secondary = len(nearby) - int(finisher is not None)
            absent = sum(
                h not in nearby and h.job >= 0 and not h.dead for h in self.teams[s]
            )
            if absent:
                self.log["team_xp_gap"] += (
                    v.xp * 0.8 * (int(secondary == 0) if self.rules.pool else absent)
                )
            if not nearby:
                self.sides[s]["lost"] += 1
            for h in self.teams[s]:
                if h not in nearby:
                    if h.job >= 0 and not h.dead:
                        self.log["missed_xp"] += (
                            v.xp * 0.8 * lane_money(secondary + 1, self.rules.pool)
                        )
                        self.log["missed_wave"] += 1
                    continue
                if h == finisher:
                    self.farm_pay(h, v.gold, v.xp)
                else:
                    cut = lane_money(secondary, self.rules.pool)
                    self.farm_pay(h, v.gold * 0.25 * cut, v.xp * 0.8 * cut)
        for s in (0, 1):
            if self.health[s] > 0:
                continue
            if self.first is None and self.health[1 - s] <= 0:
                self.log["simultaneous"] = 1
            self.tier[s] += 1
            self.lock[s] = None
            self.stacks[s] = 0
            if self.tier[s] == 3:
                continue
            if (
                self.first is None
                and sum(x <= 0 for x in self.health) == 1
                and not self.log["simultaneous"]
            ):
                self.first = t
                self.first_loser = s
            for h in self.teams[1 - s]:
                h.payment((210, 560)[self.tier[s] - 1], 0)
            self.health[s] = (10000, 14000)[self.tier[s] - 1]
            self.post[s] = b.point(b.towers[s][self.tier[s]])

    def record_coverage(self, side, v, nearby, remove):
        pass

    def measure(self):
        if self.t < 20:
            return
        phase = "early" if self.t < 240 else "mid" if self.t < 600 else "late"
        for h in self.all:
            if h.dead:
                self.log["dead"] += STEP
                continue
            z = h.zone
            self.log[z] += STEP
            if z != "base":
                self.log[f"sample{self.t % 10}_total"] += 1
                self.log[f"sample{self.t % 10}_lane"] += z == "lane"
            if z == "base":
                continue
            self.log[phase + "_" + z] += STEP
            self.sides[h.side][z] += STEP
            if h.hurt and not h.active:
                self.log[z + "_hurt_only"] += STEP
            if z in ("north", "south"):
                self.log[h.role + "_wing"] += STEP
                if h.active:
                    self.log[h.role + "_active"] += STEP
            if h.active:
                self.log[z + "_active"] += STEP
                self.log[phase + "_" + z + "_active"] += STEP
                self.sides[h.side][z + "_active"] += STEP
        if self.tier[0] != self.tier[1]:
            self.log["trailing"] += STEP
        if self.trace is not None:
            self.trace.append(
                [
                    self.t,
                    [
                        [
                            round(h.pos[0], 1),
                            round(h.pos[1], 1),
                            h.zone,
                            int(h.active),
                            h.job,
                        ]
                        if not h.dead
                        else None
                        for h in self.all
                    ],
                    self.tier[:],
                ]
            )

    def run(self):
        for t in range(0, LIMIT, STEP):
            self.t = t
            for c in self.camps:
                c.tick(t)
            self.towers_and_waves()
            self.move()
            dmg, kill, busy = self.fight()
            self.jungle(dmg, busy)
            self.lane(dmg, busy)
            for h in self.all:
                if h.active:
                    h.contributed = t
            self.measure()
            for h, amount in dmg.items():
                h.hp -= amount
                h.last_hit = t
                if h.hp > 0:
                    continue
                h.dead = t + min(54, 12 + 2 * (t // 60))
                self.log["deaths"] += 1
                if h in kill:
                    if self.profile:
                        self.takedown(kill[h], h)
                    else:
                        kill[h].payment(265, 255)
                    self.sides[1 - h.side]["kills"] += 1
            if t % 10 == 0:
                for h in self.all:
                    h.payment(28, 0)
            if 3 in self.tier:
                break
        result = {
            "seconds": t + STEP,
            "first": self.first,
            "winner": self.tier.index(3) ^ 1 if self.tier.count(3) == 1 else -1,
            "first_loser": self.first_loser,
        }
        for s in (0, 1):
            self.sides[s]["gold"] = sum(h.gold for h in self.teams[s])
            self.sides[s]["xp"] = sum(h.xp for h in self.teams[s])
            for h in self.teams[s]:
                self.log[h.role + "_xp"] += h.xp
                self.log[h.role + "_gold"] += h.gold
                self.log[h.role + "_seconds"] += t + STEP
            self.sides[s]["fallen"] = self.tier[s]
        result.update(self.log)
        result["teams"] = self.sides
        result["sites"] = {
            c.site.key: [
                self.board.zone(c.pos),
                c.count,
                c.clears,
                c.fights,
                c.stolen,
                c.quick,
            ]
            for c in self.camps
        }
        return result
