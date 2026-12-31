"""Portable checks for HTML packaging and the in-page comparison math."""

import base64
import gzip
import json
import math
import re
import shutil
import subprocess
import unittest

if __package__:
    from .roster_view import render
else:
    from roster_view import render


def sample():
    current = {"sourceSha": "head", "sourceDirty": True, "rulesSha256": "candidate"}
    roles = {}
    for role, kind, first, other in [("a", "前排", 0, 3), ("b", "前排", 5, None),
                                     ("c", "前排", 11, 9), ("d", "法师", 500, 600)]:
        roles[role] = {"name": role, "archetype": kind, "cases": [
            {"stage": "early", "loadout": "zero", "opponent": "solo", "delay": "human_default",
             "burstHp": value, "branch": branch, "delta": {"burstHp": value}}
            for branch, value in (("AAA", first), ("BAA", other))
        ]}
    return {"formatVersion": 1, "snapshot": current, "baseline": None, "roles": roles,
            "metrics": {"burstHp": {"label": "爆发", "unit": "HP"}},
            "stages": [{"id": "early", "heroLevel": 4, "budgetGold": 500}]}


def embedded(html):
    tag, data = re.search(r'<script type="application/json" id="report"([^>]*)>(.*?)</script>', html, re.S).groups()
    if 'data-encoding="gzip"' in tag:
        data = gzip.decompress(base64.b64decode(data))
    return json.loads(data)


class RosterViewTest(unittest.TestCase):
    def test_no_remote_assets_and_no_script_termination(self):
        report = sample()
        report["warnings"] = ["</script><img src=x onerror=alert(1)>", "A&B"]
        page = render(report)
        self.assertEqual(embedded(page), report)
        self.assertNotIn("<img src=x", page)
        self.assertNotRegex(page, r'<(?:script|link|img) [^>]*(?:src|href)="(?:https?:|//)')
        self.assertIn("default-src 'none'", page)
        self.assertIn('lang="zh-CN"', page)
        self.assertIn("aria-pressed", page)

    def test_full_timelines_round_trip(self):
        report = sample()
        report["roles"]["a"]["cases"][0]["timeline"] = [{"tick": i, "event": "命中"} for i in range(15000)]
        page = render(report)
        self.assertIn('data-encoding="gzip"', page)
        self.assertEqual(embedded(page), report)
        self.assertEqual(page, render(report))

    def test_invalid_data_is_never_silently_coerced(self):
        with self.assertRaises(ValueError):
            render({**sample(), "formatVersion": 2})
        with self.assertRaises(ValueError):
            render({**sample(), "roles": []})
        with self.assertRaises(ValueError):
            render({**sample(), "invalid": math.nan})

    @unittest.skipUnless(shutil.which("node"), "Optional JavaScript runtime unavailable")
    def test_current_zero_missing_peer_and_paired_differences(self):
        # Execute the actual report's reducers. DOM-specific behavior is exercised in a browser.
        page = render(sample())
        script = page.split("<script>\n", 1)[1].split("initialize().catch(", 1)[0]
        probe = r"""
const assert = require('node:assert/strict');
const inputs={stage:'early',loadout:'zero',opponent:'solo',delay:'human_default',
              archetype:'',scope:'all',sort:'spread',metric:'burstHp'};
global.document={getElementById:id=>({value:inputs[id]})};
report=JSON.parse(process.argv[1]);
roles=Object.entries(report.roles).map(([id,r])=>({...r,id,index:new Map(
    r.cases.map(c=>['early/zero/solo/human_default/'+c.branch,c]))}));
summarize();
const result=(id,index=0)=>rowsById.get(id).cells[index];
assert.equal(result('a').value,0);
assert.equal(result('a').delta,null);
assert.equal(result('b',4).value,null);
assert.equal(rowsById.get('b').spread,null);
assert.equal(rowsById.get('a').spread,3);
assert.equal(result('a').peer,-8);
assert.equal(result('a',4).peer,-6);
assert.equal(result('d').peer,null);
assert.equal(result('a').all,-11);
assert.equal(result('d').all,495);
mode='all';summarize();
assert.equal(result('d').value,495);
mode='value';summarize();
const cross=crossData();
assert.equal(cross.items.length,4);
assert.equal(cross.items.find(x=>x.r.id==='d').pct.burstHp,100);
assert.equal(cross.items.find(x=>x.r.id==='a').pct.burstHp,0);
assert.equal(number(0),'0');
assert.equal(number(null),'—');
assert.equal(reading({firstLethalTick:null,targetHp:300,damageHp:250},'firstLethalTick'),'未致死');
assert.equal(reading({firstLethalTick:null},'firstLethalTick'),'—');
assert.equal(reading({firstLethalTick:0},'firstLethalTick'),'0');
report.baseline={sourceSha:'old'};
mode='delta';summarize();
assert.equal(result('a').delta,0);
assert.equal(result('b',4).delta,null);
inputs.archetype='前排'; inputs.scope='changed';summarize();
assert.equal(visible.length,3);
inputs.delay='zero_extra_delay';summarize();
assert.equal(visible.length,0);
"""
        subprocess.run(["node", "-e", script + probe, json.dumps(sample())], check=True)


if __name__ == "__main__":
    unittest.main()
