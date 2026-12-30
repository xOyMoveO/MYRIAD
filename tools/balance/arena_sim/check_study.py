"""Extract matched controls, net incomes and pack-level losses for the second study."""

import csv
import json
import sys
from collections import Counter
from pathlib import Path
from statistics import mean, median

from audit import audit, csvfile, cut, load, ratio, summary
from crossover import identity
from last_hits import signature
from replication import ROOT, revision
from report import horizon, outcomes

PANELS = (
    "replay",
    "economic",
    "confirm",
    "adversary",
    "income",
    "robust",
    "blind",
    "crossover",
)


def extra(games):
    c = Counter()
    for g in games:
        c.update({k: v for k, v in g.items() if isinstance(v, (int, float))})
    s = summary(games)
    # Four partial deaths contribute four payments but one resolved pack.
    if c["resolved_packs"] and c["unit_misses"] != sum(
        t.get("lost", 0) for g in games for t in g["teams"]
    ):
        raise ValueError("miss count mismatch")
    watch = [
        g["sites"]["neutral_watch"] for g in games if "neutral_watch" in g["sites"]
    ]
    details = {
        "post": median(after)
        if (
            after := [
                g["seconds"] - g["first"]
                for g in games
                if g["winner"] >= 0 and g["first"]
            ]
        )
        else None,
        "empty_packs": ratio(c["empty_packs"], c["resolved_packs"]),
        "behind_empty": ratio(c["behind_lost"], c["behind_packs"]),
        "empty_post": ratio(c["trailing_empty"], c["trailing_alarm"]),
        "back_missing": ratio(c["back_missed"], c["out_missed"]),
        "guard_net": ratio(c["guard_net"] * 0.6, c["guard_duration"]),
        "others_net": ratio(c["others_net"] * 0.6, c["others_duration"]),
        "net": 60
        * (sum(h["gold"] for g in games for h in g["teams"]) - 3000 * len(games))
        / c["seconds"],
        "watch_lives": sum(a[1] for a in watch) if watch else None,
        "watch_rapid": sum(a[5] for a in watch) if watch else None,
        "watch_kills": sum(a[2] for a in watch) if watch else None,
        "first_hit": median(shots)
        if (
            shots := [
                g[k]
                for g in games
                for k in ("scout_t0", "scout_t1")
                if k in g and g[k] < 60
            ]
        )
        else None,
        "opener": ratio(len(shots), 2 * len(games)) if c["resolved_packs"] else None,
    }
    for group in ("line", "camp", "boss", "recover"):
        details[group + "_outside"] = (
            ratio(c[group + "_outside"], s["valid"]) if c["resolved_packs"] else None
        )
    return s | details | stage(c)


def stage(c):
    return {
        f"at{t}_{role}_{metric}": c[f"at{t}_{role}_{metric}"] / n
        if (n := c[f"at{t}_{role}_n"])
        else None
        for t in (240, 600)
        for role in ("guard", "others")
        for metric in ("level", "gold")
    }


def observations():
    with (ROOT / "observed.csv").open(encoding="utf-8-sig") as f:
        groups = cut(csv.DictReader(f), lambda r: r["layout"])
    measured = {}
    for k, rows in groups.items():
        c = Counter()
        for r in rows:
            c.update({a: float(b) for a, b in r.items() if a != "layout"})
        if len(rows) != 9 or c["valid"] != c["lane"] + c["crab"] + c["other"]:
            raise ValueError("bad controls")
        measured[k] = (
            stage(c)
            | {
                a: ratio(c[a], c["valid"])
                for a in ("lane", "crab", "other", "line", "camp", "boss")
            }
            | {
                "guard_net": 60 * c["guard_net"] / c["guard_seconds"],
                "others_net": 60 * c["others_net"] / c["others_seconds"],
            }
        )
    return measured


def contrasts(groups):
    """Mean within-scenario differences, including every two- and three-way contrast."""
    if set(groups) != {f"{n:03b}" for n in range(8)}:
        raise ValueError("incomplete cross")
    factors = ("map", "economy", "policy")

    def outcomes(g):
        live = sum(g.get(k, 0) for k in ("lane", "north", "south", "crab"))
        wing = g.get("north", 0) + g.get("south", 0)
        active = g.get("north_active", 0) + g.get("south_active", 0)
        return {
            "wing_pp": ratio(wing, live),
            "action_pp": ratio(active, live),
            "empty_pack_pp": ratio(g.get("empty_packs", 0), g["resolved_packs"]),
            "seconds": g["seconds"],
        }

    cells = {key: list(map(outcomes, games)) for key, games in groups.items()}
    for mask in range(1, 8):
        indices = [i for i, bit in enumerate(f"{mask:03b}") if bit == "1"]
        coeff = {
            key: (-1) ** sum(key[i] == "0" for i in indices) / 2 ** (3 - len(indices))
            for key in cells
        }
        row = {"contrast": " × ".join(factors[i] for i in indices)}
        for metric in cells["000"][0]:
            values = [
                sum(sign * cells[k][i][metric] for k, sign in coeff.items())
                for i in range(len(cells["000"]))
            ]
            row[metric] = mean(values)
        yield row


def collect(out, name):
    folder = out / name
    plan = json.loads((folder / "plan.json").read_bytes())
    expected = signature() if name in ("income", "robust", "blind") else revision()
    if name == "crossover":
        expected = identity()
    if plan["code"] != expected or plan["panel"] != name:
        raise ValueError("wrong model version")
    audit(folder)
    matched = load(folder)
    csvfile(
        folder / "metrics.csv", ({"design": k, **extra(g)} for k, g in matched.items())
    )
    if name == "crossover":
        csvfile(folder / "effects.csv", contrasts(matched))
    if name == "adversary":
        csvfile(
            folder / "challengers.csv",
            (
                {"design": k, "policy": b, "n": n, "score": v}
                for k, g in matched.items()
                for b, (n, v) in outcomes(g).items()
            ),
        )
    if name in ("confirm", "blind"):
        csvfile(folder / "opening.csv", horizon(matched))
    return matched


def web(out):
    from html import escape

    def read(name, file="metrics"):
        with (out / name / (file + ".csv")).open(encoding="utf-8-sig") as f:
            return list(csv.DictReader(f))

    pages = [
        """<!doctype html><html lang="zh"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>樱隙 · 模型回测和交叉复验</title><style>
body{background:#f5f5ef;color:#163833;font:16px/1.65 system-ui;margin:auto;padding:32px 4%;max-width:1200px}a{color:#166751}p{max-width:88ch}h1{font-size:clamp(28px,4vw,44px)}h2{margin:36px 0 10px}div{overflow:auto;border-radius:12px}table{border-collapse:collapse;background:white;font-variant-numeric:tabular-nums;white-space:nowrap;width:100%;font-size:15px}
td,th{text-align:right;padding:9px 12px;border-bottom:1px solid #e5ece7}td:first-child,th:first-child{text-align:left}th{background:#204d43;color:white}tr.em{background:#d2ece0}summary{cursor:pointer}aside{padding:16px;background:#ffedc8;border-left:5px solid #98621b}small{color:#4a695d}details{margin:18px 0}</style>
<small>万象　/　单线三人　/　第二阶段</small><h1>从回测到最小灰盒</h1>
<aside>这份报告只含旧档与抽象模型。两张旧图的变化方向已经复现，时长仍偏离，双环速清次数偏多。新布局是否有效需单独看服务器试验。</aside>"""
    ]

    def table(labels, rows):
        pages.append(
            "<div><table><thead><tr>"
            + "".join(f"<th>{escape(t)}</th>" for t in labels.split())
            + "</tr></thead><tbody>"
        )
        for row in rows:
            pages.append(
                ('<tr class="em">' if row[0] in ("校正候选", "candidate") else "<tr>")
                + "".join("<td>" + escape(str(t)) + "</td>" for t in row)
                + "</tr>"
            )
        pages.append("</tbody></table></div>")

    def fmt(row, keys):
        return [f"{float(row[k]):.2f}" if row[k] else "—" for k in keys.split()]

    labels = {"garden": "八草参照", "first": "第一轮方案", "candidate": "校正候选"}
    pages.append(
        "<h2>01　换阵容、换边、换种子</h2><p>下面每行各 600 局。按存活且已离开基地的席位秒数合计。时间、主动行动、两翼受击伤害和双方争怪分别计算，前七项数值以百分比表示。时长为中位秒数。</p>"
    )
    for section, name in (
        ("confirm", "按交战时输出最高的实际出手者记尾刀"),
        ("blind", "另三枚种子，实际出手者等概率拿尾刀"),
    ):
        pages.append(f"<h3>{name}</h3>")
        results = read(section)
        table(
            "方案 主路 蟹 两翼 主动行动 两翼受击 两翼争夺 未决 局长",
            (
                [
                    labels[r["design"]],
                    *fmt(r, "lane crab other action wing_hit duels timeout time"),
                ]
                for r in results
            ),
        )
        table(
            "方案 无人领兵％ 整波漏线％ 逆风塔前空缺％ 辅助净金/分 辅助经验/分 首分双清％",
            (
                [
                    labels[r["design"]],
                    *fmt(
                        r, "lost empty_packs empty_post guard_net guard_xpm first_pair"
                    ),
                ]
                for r in results
            ),
        )
    pages.append(
        "<p>无人领兵按每只兵结算，整波漏线要求同一组四次结算全落空。逆风塔前空缺按己方失塔更多且有兵接近己塔的时间，计算 24 格内没有队友的比例。净金扣除初始 500 金。</p>"
    )
    pages.append(
        "<h2>02　核对历史对局</h2><p>真实 AI 样本每图 9 局。抽象复演按相同阵容类型和出生边，各做四次随机重复，不能当作额外真实对局。下面只看其他区时间与收益。</p>"
    )
    old = observations()
    income = read("income")
    rows = []
    for k, word in (("garden", "八草"), ("rings", "双环")):
        keys = "other guard_net others_net at600_guard_gold at600_guard_level"
        rows.append([word + "实图", *fmt(old[k], keys)])
        for method, desc in (
            ("max", "最高输出"),
            ("weighted", "伤害加权"),
            ("equal", "等概率"),
        ):
            rows.append(
                [
                    word + desc,
                    *fmt(
                        next(r for r in income if r["design"] == k + "-" + method), keys
                    ),
                ]
            )
    table("来源 两翼％ 辅助净金/分 其他净金/分 辅助10分净金 辅助10分等级", rows)
    pages.append(
        "<h2>03　哪些假设影响结论</h2><p>每个受限对手各 160 局，表中为对手得分。普通营地加主路的得分仍偏高。</p>"
    )
    table(
        "受限对手 第一轮％ 校正候选％",
        (
            [
                name,
                *[
                    fmt(
                        next(
                            r
                            for r in read("adversary", "challengers")
                            if r["policy"] == key and r["design"] == d
                        ),
                        "score",
                    )[0]
                    for d in ("first", "candidate")
                ],
            ]
            for key, name in (
                ("lane_only", "只推线"),
                ("ordinary", "主路加普通营地"),
                ("lane_forge", "主路加锻炉"),
                ("north", "主路加北翼"),
                ("south", "主路加南翼"),
                ("lane_crab", "主路加蟹"),
            )
        ),
    )
    for k, title in (
        ("replay", "旧图条件与路径消融"),
        ("robust", "奖励、尾刀与波次"),
        ("economic", "经济与反应敏感性"),
    ):
        pages.append("<details><summary>" + title + "</summary>")
        table(
            "实验 局数 主路％ 蟹％ 其他％ 行动％ 未决％ 局长秒",
            (
                [r["design"], r["n"], *fmt(r, "lane crab other action timeout time")]
                for r in read(k)
            ),
        )
        pages.append("</details>")
    pages.append(
        "<h2>04　分开开关地图、经济、AI</h2><p>每格 96 局。保守策略代理模拟两人接线和避开有敌营地，动态策略预估到场和回援窗口。两者均为简化策略。地图改变时保持相同的结算开关。两组新位置在原经济下按普通中野处理。</p>"
    )
    table(
        "地图 经济 决策 两翼％ 主动行动％ 争夺％ 漏单兵％ 整波漏线％ 局长秒",
        (
            [
                ("八草", "北移")[int(r["design"][0])],
                ("原版", "补给")[int(r["design"][1])],
                ("保守", "动态")[int(r["design"][2])],
                *fmt(r, "other action duels lost empty_packs time"),
            ]
            for r in read("crossover")
        ),
    )
    pages.append(
        "<p>下表先按相同条件作差，再对其他因子的组合等权平均。交互项是差值之差，反映一个因素的效果会怎样随另一个因素变化。前三项读数单位为百分点。</p>"
    )
    table(
        "对照 两翼时间 主动行动 整波漏线 局长秒",
        (
            [
                r["contrast"]
                .replace("map", "地图")
                .replace("policy", "决策")
                .replace("economy", "经济"),
                *fmt(r, "wing_pp action_pp empty_pack_pp seconds"),
            ]
            for r in read("crossover", "effects")
        ),
    )
    pages.append("<h2>05　逐局证据</h2>")
    for folder in PANELS:
        pages.append(
            f"<p>{folder}　"
            + "　".join(
                f'<a href="{folder}/{file}">{file}</a>'
                for file in (
                    "metrics.csv",
                    "splits.csv",
                    "camps.csv",
                    "plan.json",
                    "games.jsonl",
                )
            )
            + "</p>"
        )
    pages.append("</html>")
    (out / "index.html").write_text("\n".join(pages), encoding="utf8")


if __name__ == "__main__":
    out = Path(sys.argv[1])
    csvfile(
        out / "observations.csv",
        ({"design": k, **r} for k, r in observations().items()),
    )
    for panel in sys.argv[2:] or PANELS:
        groups = collect(out, panel)
        print(panel, sum(map(len, groups.values())))

    if not sys.argv[2:]:
        web(out)
