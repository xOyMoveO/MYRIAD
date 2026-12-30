"""Small deterministic state machine, using seconds, blocks, HP, gold and XP."""

from dataclasses import dataclass
from math import dist

from terrain import along

STEP = 2
LIMIT = 2100
# Health, speed, range, PvP, PvE, support per second in the coarse model.
ROLES = {
    "front": (1520, 4.2, 7, 34, 93, 0),
    "carry": (1020, 4.4, 15, 44, 115, 0),
    "hunter": (1150, 4.9, 9, 40, 140, 0),
    "guard": (1190, 4.3, 12, 23, 62, 17),
    "mage": (1000, 4.2, 14, 47, 97, 0),
}


# Preference multipliers change appraisals, never physical combat or payouts.
@dataclass(frozen=True)
class Style:
    pressure: float = 1
    farm: float = 1
    denial: float = 1
    help: float = 1
    risk: float = 1
    avoid_contact: bool = False
    targets: tuple[str, ...] = ()
    wing: int = 0


STYLES = {
    "balanced": Style(),
    "lane_crab": Style(targets=("crab",)),
    "lane_forge": Style(targets=("forge", "watch")),
    "lane_neutral": Style(targets=("forge", "watch", "crab", "spring")),
    "ordinary": Style(targets=("scout", "walker", "jade", "hare", "fox")),
    "north": Style(wing=-1),
    "south": Style(wing=1),
    "cautious": Style(avoid_contact=True),
    "siege": Style(1.32, 0.9, 0.85, 0.96, 0.92),
    "raid": Style(0.95, 1.03, 1.55, 1, 0.72),
    "harvest": Style(0.9, 1.26, 0.87, 1, 1.22),
    "protect": Style(1, 1, 1, 1.47, 1.25),
    # Deliberately extreme opponents for exploitation tests only.
    "lane_only": Style(1, 0, 0, 1, 1),
    "farm_only": Style(0, 1, 1, 1, 1),
}


@dataclass(frozen=True)
class Monster:
    life: int
    gold: int
    xp: int
    hit: int
    first: int
    delay: int
    objective: int = 0  # Estimated value of the buff, not granted as currency.


MONSTERS = {
    "scout": Monster(395, 48, 202, 12, 20, 75),
    "hare": Monster(400, 45, 192, 12, 20, 75),
    "fox": Monster(400, 45, 192, 12, 20, 75),
    "walker": Monster(550, 154, 349, 24, 40, 100),
    "jade": Monster(550, 154, 448, 24, 40, 100),
    "watch": Monster(825, 154, 448, 24, 40, 100, 45),
    "crab": Monster(3400, 364, 605, 54, 240, 240, 320),
    "spring": Monster(1320, 90, 380, 27, 55, 106, 70),
    "forge": Monster(825, 154, 448, 24, 40, 100, 110),
}


class Hero:
    def __init__(self, side, seat, role, board):
        self.side, self.seat, self.role = side, seat, role
        self.maxhp, self.speed, self.reach, self.dps, self.pve, self.heal = ROLES[role]
        self.hp = self.maxhp
        self.power = 1.0
        self.gold, self.xp = 500, 0
        self.dead = 0
        self.last_hit = -100
        self.last_camp_pay = -100
        self.contributed = -100
        self.home = board.home[side]
        self.spawn(board)
        self.active = False
        self.job = -1
        self.aid = False
        self.returning = False
        self.zone = "base"

    def spawn(self, board):
        self.hp = self.maxhp
        self.node = self.next = self.home
        self.pos = board.nodes[self.home]
        self.job = -1
        self.aid = self.returning = False
        self.dead = 0

    def payment(self, gold, xp):
        self.gold += gold
        self.xp += xp
        self.power = (
            1 + min(0.85, (self.gold - 500) / 10020) + min(0.85, self.xp / 13000)
        )

    def distance(self, board, dest):
        a, b = self.node, self.next
        if a == b:
            return board.cost[a][dest]
        return min(dist(self.pos, board.nodes[i]) + board.cost[i][dest] for i in (a, b))

    def move(self, board, dest, budget):
        # Only turn back along the current edge. Never teleport to a closer junction.
        if self.node != self.next:
            a, b = self.node, self.next
            if (
                dist(self.pos, board.nodes[a]) + board.cost[a][dest]
                < dist(self.pos, board.nodes[b]) + board.cost[b][dest]
            ):
                self.next, self.node = a, b
        while budget > 0:
            if self.node == self.next:
                if self.node == dest:
                    return
                self.next = board.routes[self.node][dest][1][0]
            p = board.nodes[self.next]
            d = dist(self.pos, p)
            if budget < d:
                self.pos = along(self.pos, p, budget)
                return
            self.pos = p
            budget -= d
            self.node = self.next


class Camp:
    def __init__(self, site, board):
        self.site = site
        self.pos = board.nodes[site.node]
        self.mob = MONSTERS[site.kind]
        self.ready = self.mob.first
        self.known = [self.ready, self.ready]
        self.hp = 0
        self.reset()
        self.count = self.clears = self.fights = self.stolen = 0
        self.quick = 0

    def reset(self):
        self.contest = False
        self.hits = [-100, -100]
        self.contributions = {}

    def tick(self, t):
        if self.hp == 0 and t >= self.ready:
            self.hp = self.mob.life * (1 + min(1, self.clears * 0.15))
            self.count += 1
            self.reset()
        if self.hp and t - max(self.hits) > 8:
            self.hp = self.mob.life * (1 + min(1, self.clears * 0.15))

    def supply(self):
        if self.site.kind in ("crab", "forge"):
            return 3
        return 1 if self.mob.first == 20 else 2

    def challenge(self):
        if not self.contest:
            self.fights += 1
            self.contest = True

    def observe(self, side, t, visible):
        if visible or self.site.side == -1:
            self.known[side] = self.ready if not self.hp else t

    def clear(self, side, t):
        self.hp = 0
        self.clears += 1
        self.quick += t - self.ready <= 30
        self.stolen += self.site.side == 1 - side
        self.ready = t + self.mob.delay
        self.known[side] = self.ready
        if self.site.side == -1:
            self.known[1 - side] = self.ready


@dataclass
class Wave:
    s: float
    hp: float
    attack: float
    gold: float
    xp: float
    empowered: bool = False


def wave(t, side, number, length, empowered, siege):
    # A wave acts together. Approximate per-unit last hits with one finisher.
    magic = number % 3 == 0
    growth = max(0, (t - 195) // 160 + 1)
    pressure = max(0, (t - 960) / 60)
    hp = (2016 + 1418 * siege + 126 * magic) * (1 + 0.06 * growth + 0.10 * pressure)
    damage = (50 + 24 * siege) * (1 + 0.10 * growth + 0.125 * pressure)
    reward = 1 + min(1, t / 1200)
    return Wave(
        side * length,
        hp * (1.25 if empowered else 1),
        damage,
        1.4 * (60 + 54 * siege + 23 * magic) * reward,
        (316 + 126 * siege) * reward,
        empowered,
    )


def lane_money(recipients, pool):
    # Individual teammate's secondary claim. The second teammate adds no new
    # money under a shared pool, but can still keep the first two alive.
    return 1 / max(1, recipients) if pool else 1.0


def lane_margin(assigned, pool):
    if assigned == 0:
        return 1.0
    if pool and assigned >= 2:
        return 0.0
    return 0.57  # (0.25 gold + 0.8 XP) weighted in the same unit as a camp.
