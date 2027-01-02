"""Read-only domain lookup and documentation impact hints for a diff."""
import argparse
from pathlib import Path
import re
import subprocess

from journeys import ROOT, changed_files, select

RULES = (
    (r"room|lobby|arena|maps/|tempo", ["对局房间", "房间席位", "双岸 · 云铸峡"], ["0019", "0020", "0021", "0008"],
     "核对房间人数、选图与玩家提示。入口或玩法改变才同步 README。"),
    (r"character/|combat/|role_rework|firstperson", ["普攻命中容错", "普攻接触窗口"], ["0001", "0006", "0012"],
     "核对双语技能文案、绑定、专项目标与数值快照。"),
    (r"realm|/sky", ["诸界降临", "自然降临"], ["0018"],
     "核对世界决策、地图变体与阶段证据。"),
    (r"network|protocol|saveddata|gradle.properties", ["阵营"], ["0013", "0014"],
     "核对身份、网络或存档兼容边界。跨系统契约改变才同步协作说明。"),
)


def scope(paths, base="HEAD"):
    terms, adrs, notes = set(), set(), set()
    for pattern, names, numbers, note in RULES:
        if any(re.search(pattern, path, re.I) for path in paths):
            terms.update(names)
            adrs.update(numbers)
            notes.add(note)
    for parent in sorted({Path(path).parent for path in paths if path.startswith(("tools/", "src/"))}):
        if subprocess.run(["git", "cat-file", "-e", f"{base}:{parent.as_posix()}"], cwd=ROOT,
                          stderr=subprocess.DEVNULL).returncode:
            notes.add(f"新增目录 {parent}，核对 codebase-map 的职责与入口。")
    return terms, adrs, notes


def definitions(terms):
    lines = (ROOT / "GLOSSARY.md").read_text(encoding="utf-8").splitlines()
    for i, line in enumerate(lines):
        header = re.match(r"^\*\*(.+?)\*\*(?:[：:]|$)", line)
        if header and any(term.lower() in header[1].lower() for term in terms):
            end = i + 1
            while end < len(lines) and not re.match(r"^(?:#|\*\*.+?\*\*(?:[：:]|$))", lines[end]):
                end += 1
            yield f"GLOSSARY.md:{i+1} " + "\n".join(lines[i:end]).strip()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", default="origin/main")
    parser.add_argument("--term", action="append", default=[])
    parser.add_argument("paths", nargs="*")
    args = parser.parse_args()
    paths = args.paths or ([] if args.term else changed_files(args.base))
    base = subprocess.check_output(["git", "merge-base", args.base, "HEAD"], cwd=ROOT, text=True).strip()
    terms, adrs, notes = scope(paths, base)
    print("共同边界见 docs/协作开发与内部命名.md 的名称与兼容性、协作边界。仅术语变化同步 GLOSSARY。")
    for note in sorted(notes):
        print(note)
    for item in definitions(terms.union(args.term)):
        print(item)
    for number in sorted(adrs):
        for path in (ROOT / "docs/adr").glob(number + "-*.md"):
            print(path.relative_to(ROOT), path.read_text(encoding="utf-8").splitlines()[0])
    for name, matched in select(paths).items():
        print(name, "←", ", ".join(matched[:3]))


if __name__ == "__main__":
    main()
