"""Serial six-bot factorial. Each output is an independent run_ai_matches batch."""

import argparse
import os
import subprocess
import sys
from pathlib import Path

if __package__:
    from . import field_compare as report
else:
    import field_compare as report

ORDERS = ("111", "001", "101", "011", "010", "110", "000", "100")
FIRST = "qingluo,luoxia,cendu,yingxiao,keheng,qinuo"
SECOND = "yunsheng,chixiao,shuo,yike,fenjue,jie"
BLOCKS = {
    1: (FIRST, 371, "hard", "hard", False),
    2: (FIRST, 371, "hard", "hard", True),
    5: (SECOND, 371, "normal", "normal", False),
    8: (FIRST, 847, "easy", "hard", False),
}


def run(old, new, dest, blocks):
    dest.mkdir(parents=True, exist_ok=False)
    for block in blocks:
        lineup, seed, blue, red, swap = BLOCKS[block]
        for cell in ORDERS:
            folder = dest / cell / str(block)
            env = os.environ.copy()
            for key, enabled in (
                ("fieldTrace", True),
                ("trialEconomy", cell[1] == "1"),
                ("trialRotations", cell[2] == "1"),
            ):
                env["ORG_GRADLE_PROJECT_" + key] = str(enabled).lower()
            env["GRADLE_OPTS"] = (
                env.get("GRADLE_OPTS", "")
                + " -Dorg.gradle.workers.max=2 -Dorg.gradle.parallel=false"
            )
            env["JAVA_TOOL_OPTIONS"] = (
                env.get("JAVA_TOOL_OPTIONS", "") + " -XX:ActiveProcessorCount=3"
            )
            subprocess.run(
                [
                    sys.executable,
                    str(Path(__file__).with_name("run_ai_matches.py")),
                    "--world",
                    str(new if cell[0] == "1" else old),
                    "--panel",
                    "single",
                    "--seed",
                    str(seed),
                    "--heroes",
                    lineup,
                    "--blue",
                    blue,
                    "--red",
                    red,
                    "--output",
                    str(folder),
                    "--timeout",
                    "1200",
                    *(["--swap"] if swap else []),
                ],
                check=True,
                env=env,
            )
            report.load(folder, cell)
    report.analyze(dest, dest / "analysis", blocks)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("frontline", type=Path)
    cli.add_argument("junction", type=Path)
    cli.add_argument("output", type=Path)
    cli.add_argument(
        "--blocks", nargs="+", type=int, choices=BLOCKS, default=list(BLOCKS)
    )
    args = cli.parse_args()
    if len(set(args.blocks)) != len(args.blocks):
        cli.error("duplicate block")
    run(args.frontline, args.junction, args.output, args.blocks)
