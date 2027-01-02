# 临时工作树与交付文件

Codex、agy 和终端共用 [task_tree.py](../../tools/fabric/task_tree.py)。在保留检出执行，以下命令均可用 `python tools/fabric/task_tree.py` 加子命令运行。Codex 自动以会话 ID 为前缀。其他环境先把 `MYRIAD_TASK_OWNER` 设为本任务独有的值。不同借用者使用各自 ID。

## 所有任务开工与结束

开工和结束都执行 `sweep`，包括未创建工作树的任务。只预览用 `sweep --dry-run`。逐项回读 removed、eligible、registered、git 和保留原因，核对 `git worktree list` 与 `list`。收尾后预览中 eligible 应为零。add、run、finish、close 和 release 也会重试已获回收许可的旧树。时间和客户端退出均不授予回收权限。

## 创建与借用

```sh
python tools/fabric/task_tree.py add --base origin/main --branch fix/menu --purpose menu --test-runs ../menu
python tools/fabric/task_tree.py --owner reader borrow ../menu
python tools/fabric/task_tree.py --owner reader release ../menu
python tools/fabric/task_tree.py run --purpose inspect ../check -- git status --short
```

基线默认 HEAD，省略分支创建 detached 树。先更新所需跟踪引用。只选新路径，借用前登记，最后一次 release 可能立即回收。run 无论命令成功或失败都会尝试收尾。多步任务在交付时显式完成。

`--test-runs` 或创建后首次 `reserve-tests ../menu` 预留空的合成测试目录。场地准备器、单挑、合成独立服与隐藏烟测分别登记运行身份。只在这些目录生成测试数据。个人存档、共享库、链接和未登记配置受保护。构建使用 `bash ./gradlew --no-watch-fs build`。

## 交付与回收

```sh
python tools/fabric/task_tree.py space --deliveries ../deliveries
python tools/fabric/task_tree.py deliver ../menu --out ../deliveries/menu-v1 --include build/libs/6_myriad.jar --include outputs/scenes/example
python tools/fabric/task_tree.py verify ../deliveries/menu-v1
python tools/fabric/task_tree.py finish ../menu --discard build/tmp --dry-run
python tools/fabric/task_tree.py finish ../menu --discard build/tmp
```

用 `close` 代替 `deliver` 可一次完成导出与回收，也接受逐项 `--discard`。输出选全部检出之外的新目录。先登记交付意图，按原相对路径复制并校验哈希、静态 HTML、CSS、Markdown 及 evidence.json 依赖。运行时拼接的资源显式 include。回收后复验交付目录，再分享地址。保留原始证据版本，导出时的 HEAD 仅说明复制来源。

补导出失败会挡住整棵树的回收。修正后对原目标重试，include 取并集。已导出但被占用时直接重试 finish。仅当用户明确放弃这一份交付时用 `waive ../menu --out ../deliveries/menu-v1 --reason <理由>`。每个目标独立记录。

`inventory` 查看本检出忽略文件，`space` 汇总主检出、附加树与登记的交付文件，可追加旧交付目录。字节按文件统计，不估算共享盘块。可回收仅统计已经授权且复核通过的整树忽略文件。默认允许已知项目缓存、字节码和摘要一致的交付副本。其余仅在单树收尾时点名已审查的合成轮次、构建目录与独立日志。不会单独删除文件或分支。

## 暂停与接续

```sh
python tools/fabric/task_tree.py checkpoint ../menu --state paused --reason "等待复测" --next "复测房间" --verified HEAD --pr 123 --target main --failed match_rooms --evidence build/reports/fabric-ci
python tools/fabric/task_tree.py resume ../menu --remote
python tools/fabric/task_tree.py checkpoint ../menu --state active --reason "已恢复" --next "核对新差异"
```

暂停、待验和用户保留分别使用 paused、awaiting、retained。原所有者恢复为 active 后才能 finish。resume 默认只看本地，带 --remote 对比 PR 当前目标、头提交和开闭状态。异会话先借用，按变更范围补测。

## 阻塞与旧登记

登记、回收意图与完成记录在共同 Git 目录的 myriad-tasks 下串行更新。finish 检查任务标记、目录身份、分支、提交可达性、Git 操作、工作区、借用、排队、进程和交付摘要。若只剩占用或借用，会保存此刻提交与文件快照。下一个任务会重查，文件新增或替换后需重新审查。Gradle 占用时先查 `bash ./gradlew --status`，确认空闲后在目标树运行 `bash ./gradlew --offline --no-watch-fs help`，回保留目录重试。不要停止别人的进程。

旧登记无完成许可时先核对原任务、当前使用状态和完整交付，取得对应清理授权后用 `review-legacy <路径> --previous-owner <原任务> --head <完整提交> --reason <依据> --dry-run`。对每个核实过的场地加 `--map-run <运行号>`，逐项指定 discard。确认 eligible 后去掉 dry-run。主检出、未登记树及无匹配版本交付的旧树不能走此入口。
