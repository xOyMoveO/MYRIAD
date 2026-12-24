"""Yingxiao L3. Collinear origins and a fixed target facing; no wall or dodge prediction."""

from math import ceil
from combo_calibration import Replay, amount, effect

PA, PB, Q, W, EA, EB, RA, RB = ('g1_yingxiao_' + suffix for suffix in ('pa','pb','n1','n2','ma','mb','ua','ub'))


class YingxiaoReplay(Replay):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.shadows = {}
        self.hidden_until = 0
        self.mark = None
        self.isolation_ready = {}
        self.rear = -1 if self.prepositioned_behind else 1

    def spawn(self, kind, duration, origin):
        slot = 'ultimate' if kind == 'ultimate' else 'regular'
        if slot == 'regular':
            self.recasts.pop(EB, None)
        self.shadows[slot] = kind, origin, self.tick + duration
        self.record('shadow_spawn', source=kind, origin=origin, expires=self.tick + duration)

    def active(self):
        return [(slot, kind, origin, end) for slot, (kind, origin, end) in self.shadows.items()
                if end > self.tick and abs(origin - self.position) <= effect(self.skills[Q], 'clone_link_range')]

    def break_stealth(self, skill):
        if self.tick < self.hidden_until:
            self.hidden_until = 0
            if skill != RB:
                self.spawn('regular', effect(self.skills[W], 'clone_duration'), self.position)

    def commit(self, skill, step):
        if skill != W and self.mana >= self.mana_cost(skill):
            self.break_stealth(skill)
        super().commit(skill, step)

    def damage(self, enemy, raw, kind, skill, label=None, rapid=False, indirect=False, token=None,
               source='body', origin=None):
        if indirect:
            return super().damage(enemy, raw, kind, skill, label, rapid, True, token)
        origin = self.position if origin is None else origin
        behind = (origin - enemy.position) * self.rear > 0
        passive = self.selected_passive()
        if behind and passive == PA:
            raw *= self.value(PA, 'backstab_bonus')
        if not super().damage(enemy, raw, kind, skill, label, rapid, False, token):
            return False
        dealt = enemy.damage[-1][1]
        self.record('shadow_contact', skill=skill, source=source, origin=origin, behind=behind, directHp=dealt)
        if skill == 'basic':
            self.break_stealth(skill)
        if self.mark and self.tick < self.mark['end'] and self.mark['target'] is enemy and kind == 'physical':
            self.mark['raw'] += dealt / max(.05, enemy.mitigation(kind))
            self.mark['behind'] |= behind
        key = enemy, source != 'body'
        if passive == PB and len(self.enemies) == 1 and self.tick >= self.isolation_ready.get(key, 0):
            self.isolation_ready[key] = self.tick + self.value(PB, 'internal_cooldown')
            ratio = 1 if source == 'body' else self.value(PB, 'clone_power_ratio')
            # Server-side supplemental damage has its own acceptance path, independent of the triggering hit.
            if self.strike(PB, ratio, rapid=True, indirect=True):
                self.record('isolation', source=source, ratio=ratio, ready=self.isolation_ready[key])
        return True

    def strike(self, skill, ratio=1, **kwargs):
        formula = effect(self.skills[skill], 'damage')
        raw = amount(formula, self.ranks[skill], self.stats)
        return self.damage(self.enemies[0], raw * ratio, formula['kind'], skill, **kwargs)

    def refund(self, skill):
        self.ready[skill] = max(self.tick, self.ready[skill] - self.value(skill, 'cooldown_refund'))
        self.record('shadow_refund', skill=skill, cooldownEndTick=self.ready[skill])

    def dagger(self, wave, source, origin, label):
        target = self.enemies[0]
        if target.hp <= 0 or abs(target.position - origin) > self.value(Q, 'range'):
            return
        first = not wave['contacts']
        wave['contacts'] += 1
        hit = self.strike(Q, 1 if first else self.value(Q, 'subsequent_ratio'),
                          source=source, origin=origin, rapid=not first, label=label)
        duration = self.value(Q, 'slow_duration') if first else self.config['skills'][Q]['extraSlow']
        wave['slow'] = max(self.tick, wave['slow']) + duration
        self.control(target, 'movement_slow', wave['slow'] - self.tick, Q, self.config['skills'][Q]['movementRate'])
        if hit and not wave['refunded'] and (origin - target.position) * self.rear > 0:
            self.refund(Q)
            wave['refunded'] = True

    def detonate(self, mark):
        if self.mark is not mark or mark['target'].hp <= 0:
            return
        self.mark = None
        ratio = self.value(RA, 'death_mark_ratio')
        if mark['behind']:
            ratio += self.config['skills'][RA]['backstabBonus']
        self.record('death_mark_end', storedRaw=mark['raw'], ratio=ratio)
        if mark['raw'] > 0:
            self.damage(mark['target'], mark['raw'] * ratio, 'physical', RA, indirect=True)

    def spin(self, body, echo):
        self.position = body
        radius = self.value(RB, 'spin_radius')
        target = self.enemies[0]
        hit = abs(body-target.position) <= radius and self.strike(RB, rapid=True)
        if abs(echo-target.position) <= radius:
            hit = self.strike(RB, self.value(RB, 'overlap_ratio') if hit else 1,
                              rapid=True, origin=echo, source='regular') or hit
        if hit:
            self.control(target, 'movement_slow', self.value(RB, 'slow_duration'), RB, self.config['skills'][RB]['movementRate'])

    def release(self, skill, step):
        start = self.position
        target = self.enemies[0]
        data = self.config['skills'][skill]
        if skill in (EA, EB):
            self.spawn('regular', effect(self.skills[W], 'clone_duration'), start)
        super().release(skill, step)
        if skill == W:
            self.hidden_until = self.tick + self.value(W, 'invis_duration')
        elif skill == Q:
            wave = dict(contacts=0, refunded=False, slow=0)
            for source, origin in [('body', start)] + [(kind, pos) for _, kind, pos, _ in self.active()]:
                distance = abs(target.position-origin)
                flight = max(1, ceil((distance-self.initial['targetCollisionDistanceAllowance'])/data['speed']))
                self.record('dagger_launch', source=source, origin=origin, actionTicks=flight)
                self.after_action(flight, self.dagger, wave, source, origin, step.get('label'))
        elif skill == RA:
            self.spawn('ultimate', self.value(RA, 'ult_clone_duration'), start)
            self.position = target.position + self.rear * data['landingOffset']
            self.strike(RA, label=step.get('label'))
            duration = self.value(RA, 'death_mark_duration')
            self.mark = dict(target=target, end=self.tick + duration, raw=0, behind=False)
            self.later(duration, self.detonate, self.mark)
        elif skill == RB:
            choices = sorted(self.active(), key=lambda row: row[0] == 'ultimate')
            if choices:
                slot, kind, pos, end = choices[0]
                self.shadows[slot] = kind, start, end
                if EB in self.recasts and slot == 'regular':
                    self.recasts[EB] = end, start
                self.spin(pos, start)
            else:
                self.spawn('regular', effect(self.skills[W], 'clone_duration'), start)
                direction = 1 if target.position >= start else -1
                self.motion = (RB, self.action_progress + data['recoilTicks'])
                self.after_action(data['recoilTicks'], self.spin, start-direction*self.value(RB,'recoil_distance'), start)

    def impact(self, skill, row, enemy, index, token, label):
        super().impact(skill, row, enemy, index, token, label)
        if skill == EA and enemy.hp > 0:
            _, origin, _ = self.shadows['regular']
            self.strike(EA, self.value(EA, 'cleave_ratio'), rapid=True, source='regular', origin=origin)
            if (origin-enemy.position)*self.rear > 0:
                self.refund(EA)
                self.control(enemy, 'movement_slow', self.value(EA, 'backstab_slow_duration'), EA, self.config['skills'][EA]['movementRate'])

    def execute(self, step):
        origin = self.position
        skill = self.selected.get(step.get('skill'))
        if step['action'] == 'recast' and skill == EB and EB in self.recasts:
            if abs(self.recasts[EB][1]-origin) > effect(self.skills[Q], 'clone_link_range'):
                return False
        accepted = super().execute(step)
        if accepted and step['action'] == 'recast' and skill == EB:
            self.spawn('remnant', self.value(EB, 'remnant_duration'), origin)
            if abs(self.enemies[0].position-origin) <= self.value(EB, 'remnant_radius'):
                self.strike(EB, self.value(EB, 'remnant_ratio'), source='remnant', rapid=True, origin=origin)
        return accepted
