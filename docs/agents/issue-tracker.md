# Issue tracker: GitHub

本仓库的需求、规格和实施任务记录在 GitHub Issues，使用 `gh` CLI 操作。

只读先看目标仓库和查询命令。写进度看验收与交接，改 PR 看写入核对，父分支合入或交付堆叠改动看合入核对。关单前先单独评论，已关闭也要单独发说明。

## 目标仓库

- 目标为 `xOyMoveO/MYRIAD`，仓库地址：https://github.com/xOyMoveO/MYRIAD。
- 在仓库根目录运行命令；首次写入前，用 `git remote -v` 和 `gh repo view --json nameWithOwner` 核对目标。
- 写操作显式使用 `--repo xOyMoveO/MYRIAD`。目标不一致时先核实；任务只写入用户指定仓库。

## Conventions

- **创建任务**：先将正文写入 UTF-8 临时文件，再运行 `gh issue create --repo xOyMoveO/MYRIAD --title "标题" --body-file <正文文件>`。多行正文、评论和更新正文都使用 `--body-file`。
- **读取任务**：`gh issue view <编号> --repo xOyMoveO/MYRIAD --json number,title,body,labels,comments`。
- **列出任务**：`gh issue list --repo xOyMoveO/MYRIAD --state open --json number,title,body,labels,assignees`，按需增加标签、状态和数量限制；完整扫描须处理分页或截断。
- **更新正文**：`gh issue edit <编号> --repo xOyMoveO/MYRIAD --body-file <正文文件>`。
- **评论**：`gh issue comment <编号> --repo xOyMoveO/MYRIAD --body-file <评论文件>`。
- **标签**：`gh issue edit <编号> --repo xOyMoveO/MYRIAD --add-label "<标签>"` 或 `--remove-label "<标签>"`；分流标签见 `triage-labels.md`。
- **关闭**：先单独发表说明评论，再执行 `gh issue close <编号> --repo xOyMoveO/MYRIAD`（不要依赖 `gh issue close --comment`，对已关闭任务它会静默丢弃评论且仍返回 0）。任务已经关闭时，也要单独提交说明评论。
- **视觉参考图**：涉及三维场景、模型、特效或 UI 布局的规格与子任务，必须将参考概念图直接上传为该 Issue 附件，或提交至 `art_source/<主题>/reference.*` 并在正文注明路径指针；不依赖跨会话临时附件目录。

## 验收状态与跨会话交接

拆票时将实现、自动化检查、实机证据和人工体验分成可独立勾选的条目。开工时记录当前子任务和分支。交付时按同一提交逐项更新子任务、父任务及关联 PR，回读核对状态和剩余项。

| 状态 | 勾选与证据 |
| --- | --- |
| 已实现 | 可以勾选实现项。待验证的结果项保持开放，注明对应提交。 |
| 已通过 | 仅勾选已验证的范围。附测试 ID、报告或人工确认记录，说明对应版本。 |
| 按要求跳过 | 保留缺测说明和原因。用户指定按交付结单或勾选时，在该条旁写明跳过范围。 |
| 待人工验收 | 保持未勾选，附操作步骤和现有材料。截图、自动化及离线推演只证明各自覆盖的范围。 |

测试失败时保留失败摘要、复现命令及后续复测结果。验收后代码又有变化时标明证据对应的版本和仍需复测的部分。父任务的技术交付进度与人工验收结果分别统计。

- **进度同步预览工具**：`python tools/fabric/sync_progress.py --issue <编号> --manifest <evidence.json>` 可读取父票、子票、原生依赖、关联 PR 与 `evidence.py` 证据清单，默认仅输出待勾选变更、版本差异与未验收项预览并保留正文人工编辑内容；显式写入需 `--publish --target <编号>`，写前核对远端并发修改、写后回读，跳过项与待人工项永不误记为通过，关闭任务时先独立发表说明评论再执行 `gh issue close`，PR 正文仍按完整差异与仓库 PR 规范单独处理。

## 写入核对

对已有 PR 先运行 `python tools/fabric/pr_guard.py pin <编号> <新快照文件>`。在树外保存每个已核对版本及其构建、实测记录。按快照 base 与 local 查完整三点差异，续接用 `check`。取得相应授权后用同一入口的 `push` 或 `edit --body <文件> [--title <标题>]` 代替 pin，保留编号和快照路径。每次写入后都要读回，下一次重新固定。脚本只推同仓快进，要求远端头仍匹配。正文更新用写前、写后核对，无法消除两次查询间的并发窗口。

若已合入，先取最新 main 与所需 Git 对象，按输出逐路径复核主线内容，另行确定后续 PR 范围。路径差异包含双方后续改动，不能直接作为补丁。不得自动重开、改目标或回退。

## 堆叠 PR 合入核对

父 PR 合入、子 PR 改目标或更新提交后，以及报告整组交付前，从仓库根目录运行 [pr_stack.py](../../tools/fabric/pr_stack.py)。显式列出父 PR 和全部子 PR，包含已关闭的项。工具只读 GitHub 与本地 Git 对象，不改目标、合并、删分支或写入进度。

```sh
python tools/fabric/pr_stack.py "$parent" "$child" \
  --path "$child:$key_file" --contains "$child:$registry=$binding" --json
```

- `--path` 用仓库相对路径逐文件比对内容、模式或删除结果。`--contains` 核对注册文件在 PR 头提交和主线均含指定字面文本。两项可重复，指定路径须属于该 PR 的差异。注册文本只证明文本存在，实际调用与行为另看对应版本的专项测试。
- 按报告中固定提交的 `git diff` 命令审阅每项完整差异。工具比较合并基点至头提交的全部路径，分别列出落到主线当时和当前 `main` 的差异。交叉合并出现多个共同基点时，逐个检查并取路径并集。压缩合并按实际合并提交与文件内容核对。子 PR 经父分支合入时，父 PR 头提交须包含子 PR 的合并提交。若子 PR 落到了已结束的父分支，先核对遗漏，再按授权调整仍开放的目标或另提补救 PR。
- 退出码 0 表示所列 PR 的落点、差异路径和指定断言均已核实，且 PR 与主线的 `build`、`Quick Checks` 等检查通过。1 表示待复核，包含尚未合并、检查缺失或未通过、回读时引用变化、本地 PR 对象缺失和后续改动。通过 `--json` 查看完整路径清单。后续合法修改也会产生差异，按实际版本复测。2 表示参数错误或无法读取快照。缺少提交时先补齐相应 Git 历史及 `refs/pull/<编号>/head`，再重新运行。

## 父子任务与阻塞关系

- **子任务**：创建时使用 `gh issue create --repo xOyMoveO/MYRIAD --parent <父任务编号> ...`，或创建后运行 `gh issue edit <父任务编号> --repo xOyMoveO/MYRIAD --add-sub-issue <子任务编号>`。
- **阻塞关系**：优先使用 GitHub 原生依赖；创建时使用 `gh issue create --repo xOyMoveO/MYRIAD --blocked-by <阻塞任务编号>,... ...`，或创建后运行 `gh issue edit <被阻塞任务编号> --repo xOyMoveO/MYRIAD --add-blocked-by <阻塞任务编号>`（需 `gh` 2.94+）。
- 旧版 CLI 缺少这些参数时，可使用 GitHub API：子任务为 `POST repos/xOyMoveO/MYRIAD/issues/<父任务编号>/sub_issues`，参数为 `sub_issue_id=<子任务数据库ID>`；依赖为 `POST repos/xOyMoveO/MYRIAD/issues/<被阻塞任务编号>/dependencies/blocked_by`，参数为 `issue_id=<阻塞任务数据库ID>`。使用 `gh api --method POST ... -F ...` 提交。
- 数据库 ID 通过 `gh api repos/xOyMoveO/MYRIAD/issues/<编号> --jq .id` 获取，与任务编号及 `node_id` 不同。
- 平台不支持父子关系时，在子任务正文顶部写 `Part of #<父任务编号>`，并在父任务正文维护任务列表；平台不支持依赖时，在被阻塞任务顶部写 `Blocked by: #<编号>, #<编号>`。
- 所有阻塞任务关闭后才可开始。原生关系的未关闭阻塞数可用 `gh api repos/xOyMoveO/MYRIAD/issues/<编号> --jq .issue_dependencies_summary.blocked_by` 查询（0 表示可开工）；若改用 `gh issue view <编号> --repo xOyMoveO/MYRIAD --json blockedBy`，它同时包含已关闭阻塞项，须过滤 `--jq '[.blockedBy.nodes[] | select(.state == "OPEN")] | length'`；缺少原生依赖字段时检查实际依赖状态。

## Pull requests as a triage surface

**PRs as a request surface: no.**（供 `/triage` 读取；仅当仓库把外部 PR 当作需求分流入口时改为 `yes`。）

## 技能用语

- “publish to the issue tracker”：创建 GitHub Issue。
- “fetch the relevant ticket”：读取对应 Issue 及评论。
- GitHub 的 Issue 与 PR 共用编号；编号类型不明确时，先用 `gh pr view` 判断是否为 PR，再读取对应对象。

## Wayfinding operations

供 `wayfinder` 使用：

- **Map**：一个标记为 `wayfinder:map` 的 Issue，正文维护 Notes、Decisions-so-far 和 Fog。
- **Child ticket**：Map 的子任务；关系及降级方案见“父子任务与阻塞关系”。按类型使用 `wayfinder:research`、`wayfinder:prototype`、`wayfinder:grilling` 或 `wayfinder:task`，不混用分流标签；需要时创建缺少的标签。
- **Blocking**：使用上面的阻塞关系规则。
- **Frontier**：按 Map 顺序检查所有未关闭子任务，选取没有未关闭阻塞任务且无人认领的第一个：`gh api --paginate repos/xOyMoveO/MYRIAD/issues/<Map编号>/sub_issues --jq '.[] | select(.state == "open" and (.assignees | length) == 0 and .issue_dependencies_summary.blocked_by == 0) | "#\(.number) \(.title)"'`（不支持子任务时改为读取 Map 正文任务列表并排除已认领或 `Blocked by` 中仍有未关闭项的条目）。
- **Claim**：开始工作前，先运行 `gh issue edit <编号> --repo xOyMoveO/MYRIAD --add-assignee @me`。
- **Resolve**：发表评论记录结果，关闭任务，再将结果摘要和链接追加到 Map 的 Decisions-so-far。
