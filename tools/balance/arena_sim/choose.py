"""Team auction. No region labels, counters, quotas or winner readbacks here."""

from math import dist

from model import lane_margin


def value(gold, xp):
    return gold + xp * 0.44


def choose(game, side):
    t, board, r = game.t, game.board, game.rules
    style = game.styles[side]
    heroes = [h for h in game.teams[side] if not h.dead and not h.returning]
    if not heroes:
        return
    # Fill high-clear and frontline actions before the protector picks an ally.
    heroes.sort(
        key=lambda h: (
            bool(h.heal),
            -(h.hp / h.maxhp + 0.25 * (h.role in ("front", "carry"))),
        )
    )
    focus = game.front[side]
    front = board.nodes[focus]
    known = [
        e
        for e in game.teams[1 - side]
        if not e.dead
        and (
            any(dist(e.pos, h.pos) <= r.vision for h in heroes)
            or game.ward_sees(side, e.pos)
        )
    ]
    attackers = sum(dist(e.pos, front) < 25 for e in known)
    post = game.post[side]
    pressure = game.danger[side]
    pushing = game.danger[1 - side]
    profile = game.profile
    audit = getattr(game, "decisions", None)
    opening = getattr(game, "choose_opening", None) if t < 35 else None
    assigned = 0
    jobs = {}
    # Visible camp cooldowns, static markers and public objective timers only.
    camps = []
    for i, c in enumerate(game.camps):
        visible = any(dist(h.pos, c.pos) < r.vision for h in heroes) or game.ward_sees(
            side, c.pos
        )
        c.observe(side, t, visible)
        if style.targets and c.site.kind not in style.targets:
            continue
        if style.wing and c.pos[1] * style.wing < 0:
            continue
        if c.known[side] > t + 30:
            continue
        raid = c.site.side == 1 - side
        hazard = sum(dist(e.pos, c.pos) < 23 for e in known)
        threat = (0.32 if raid else 0.03) + hazard * 0.32
        if dist(c.pos, post) < 28:
            threat *= 0.55
        if dist(c.pos, game.post[1 - side]) < 29:
            threat += 0.55
        bonus = c.mob.objective
        if c.site.kind == "spring":
            bonus *= min(1, sum(1 - a.hp / a.maxhp for a in heroes) * 2)
        if c.site.kind == "watch" and game.watch[side] > t:
            bonus = 0
        if r.supply:
            if c.site.kind == "forge":
                bonus = 0
            bonus += min(c.supply(), r.supply + 2 - game.forge[side]) * 55 / r.supply
        payment = value(c.mob.gold, c.mob.xp) * (r.bounty if c.site.side >= 0 else 1)
        # The opening experiment prices a route only after observing both ends.
        partner = game.partners.get(i) if opening is None else None
        paired = partner and partner.known[side] <= t + 9
        if paired:
            payment += 0.68 * value(partner.mob.gold, partner.mob.xp) * r.bounty
        if audit is not None:
            audit.listed(side, i, visible, hazard)
        camps.append((i, c, visible, raid, threat, payment + bonus, paired, hazard))
    # Predict a wave's value; use the same units for both options.
    cycle = value(115, 380) * (1 + min(1, t / 1200)) / r.wave

    def lane_bid(h, assigned, roll):
        eta = h.distance(board, focus) / h.speed / r.mobility
        wave = lane_margin(assigned, r.pool) * cycle
        battle = (1.4 + attackers * 1.25 + pressure * 5.8 + pushing * 4.8) / (
            1 + assigned * 0.37
        )
        if not assigned:
            battle += 3
        if profile:
            battle += game.cover_value(h, assigned, pressure, pushing, attackers)
        if h.heal:
            battle *= 1.2 if assigned else 0.67
        lane = (wave + battle) * style.pressure * max(0.45, 1 - eta / 90)
        if t < 36:
            lane *= 0.48
        if h.job == -1:
            lane *= 1.09
        return lane * (0.92 + 0.16 * roll)

    if opening is not None:
        return opening(side, heroes, known, camps, lane_bid, attackers)
    for h in heroes:
        hp = h.hp / h.maxhp
        best = lane_bid(h, assigned, game.policy_rng[side].random())
        job, aid = -1, False
        lane_offer = best
        for i, c, visible, raid, threat, payment, paired, hazard in camps:
            allies = jobs.get(i, 0)
            if not style.farm or (h.heal and not allies):
                continue
            if allies >= 2 and c.site.side >= 0:
                continue
            walk = h.distance(board, c.site.node)
            if c.site.side >= 0:
                if hp < 0.55 or (c.mob.first == 40 and (hp < 0.66 or h.xp < 645)):
                    continue
                if raid and style.avoid_contact and c.mob.first != 20:
                    continue
            if profile and not game.feasible(
                h, c, heroes, known, walk, pressure, hazard, attackers, allies
            ):
                continue
            if audit is not None:
                audit.safe(h, i)
            if style.avoid_contact and c.site.kind != "crab":
                if hazard or (
                    t >= 35
                    and (pressure or any(dist(h.pos, e.pos) < 15 for e in known))
                ):
                    continue
                if c.site.side == -1 and (
                    hp < 0.72
                    or h.xp < 300
                    or len(heroes) < 3
                    or walk > 54
                    or attackers > 1
                ):
                    continue
                if walk > 76 and not paired:
                    continue
            travel = walk / (h.speed * r.mobility)
            if profile and h.haste:
                travel = max(travel / 2.8, travel - 1.8 * h.haste)
            ready = max(travel, c.known[side] - t)
            if ready > travel + 9:
                continue
            work = (c.hp if visible and c.hp else c.mob.life) / (
                (0 if h.heal and c.site.side >= 0 else h.pve * h.power) + 110 * allies
            )
            if paired:
                work += 3
            back = board.cost[c.site.node][focus] / (h.speed * r.mobility)
            payment_now = payment
            if hasattr(c, "next_claim"):
                work, payment_now = c.next_claim(
                    work, payment, visible, h, ready + back * r.caution + 5
                )
            exposure = max(0, threat - 0.26 * allies) * style.risk
            loss = c.mob.hit * work / (h.hp * (1 + allies))
            if hp < 0.48 and loss + exposure > 0.38:
                continue
            # Opportunity cost of an interruptible detour, including re-entry.
            cost = ready + work + back * r.caution + 5
            utility = payment_now / (cost * (1 + exposure + loss))
            if raid:
                utility *= style.denial * 1.14
            if c.site.side >= 0:
                utility *= style.farm
            if allies:
                # Marginal speed, screening, and an optional shared participation
                # payment. A support never attacks a normal camp.
                if c.site.side >= 0:
                    utility *= (
                        style.help
                        * (
                            r.escort * (0.5 if h.heal and threat < 0.3 else 1)
                            + min(0.78, threat * 0.78)
                        )
                        / allies
                    )
                else:
                    # A short clear with no reported opposition seldom needs a second body.
                    work_saved = work / (allies + 1)
                    help_value = min(1, 0.23 + 0.36 * hazard + work_saved / 9)
                    utility *= style.help * (0.86 if allies == 1 else 0.53) * help_value
            if profile:
                utility *= game.opportunity(h, c, assigned, ready + work, back, allies)
            if i == h.job:
                utility *= 1.32
            if not visible and raid:
                utility *= 0.73
            utility *= 0.93 + 0.14 * game.policy_rng[side].random()
            if audit is not None:
                audit.bid(
                    h,
                    i,
                    utility,
                    lane_offer,
                    ready,
                    work,
                    back,
                    payment_now,
                    hazard,
                    assigned,
                )
            if utility > best:
                best, job, aid = utility, i, bool(allies)
        if audit is not None:
            audit.outcome(h, job)
        h.job, h.aid = job, aid
        if job < 0:
            assigned += 1
        else:
            jobs[job] = jobs.get(job, 0) + 1
