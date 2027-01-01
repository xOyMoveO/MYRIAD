"""Stationary target approximation. The engine owns geometry, defence changes and rescue."""
from math import ceil

from combo_calibration import Replay, amount, effect


class KehengReplay(Replay):
    def release(self, skill, step):
        super().release(skill, step)
        if skill == "keheng_chijie":
            self.motion = (skill, self.action_progress + 15)
        elif skill == "keheng_zhongke":
            self.resume_at = self.tick + self.value(skill, "field_duration")
        if self.selected_passive() == "keheng_kehen" and skill in (
                "keheng_chizhen", "keheng_chijie", "keheng_suixing"):
            delay = self.value("keheng_kehen", "echo_delay")
            for row in self.config["skills"][skill]["events"]:
                # Original sector/point, no second control or recursive copies.
                echo = {k: v for k, v in row.items() if k != "slow"}
                echo["echo"] = True
                self.later(delay + row["at"], self.apply, skill, echo, (skill, self.tick), row["at"] + delay, None)

    def impact(self, skill, row, enemy, index, token, label):
        if not row.get("echo"):
            return super().impact(skill, row, enemy, index, token, label)
        formula = effect(self.skills[skill], row["effect"])
        raw = amount(formula, self.ranks[skill], self.stats)
        self.damage(enemy, raw * self.value("keheng_kehen", "echo_ratio"), formula["kind"], skill,
                    label="echo", indirect=True)

    def basic_release(self, label, quick, full):
        basic = self.own["basicAttack"]
        raw = basic["rawDamage"]["value"] + basic["spellScaling"]["value"] * self.stats["spell_above_level_one"]
        self.basic_ready = self.action_progress + ceil(20 / self.effective_attack_speed())
        work = basic["windup"]["value"]
        self.motion = ("basic", self.action_progress + work)
        self.after_action(work, self.damage, self.enemies[0], raw, "magic", "basic", label)

    def basic(self, step):
        if self.motion:
            return False
        return super().basic(step)

    def damage(self, enemy, raw, kind, skill, *args, **kwargs):
        rates = [(rate, source) for start, end, control, rate, source in enemy.controls
                 if start <= self.tick < end and control == "slow" and source.startswith("keheng_")]
        rate = min((v for v, _ in rates), default=1)
        raw *= 1 + min(.20, .25 * (1 - rate))
        if any(source == "keheng_zhongke" for _, source in rates):
            self.record("pending", skill=skill, raw=raw)
            self.later(self.resume_at - self.tick, lambda: Replay.damage(
                self, enemy, raw, kind, skill, *args, **kwargs))
            return True
        return super().damage(enemy, raw, kind, skill, *args, **kwargs)
