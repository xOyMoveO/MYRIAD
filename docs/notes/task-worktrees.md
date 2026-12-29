# 临时工作树与交付文件

Codex、agy 和命令行使用同一个 [task_tree.py](../../tools/fabric/task_tree.py)。在保留的检出目录运行。由任务创建的临时目录才参与回收。主检出、用户已有的工作树和旧工具创建的目录都只列出，不接管。

## 创建与借用

Codex 自动把 `CODEX_THREAD_ID` 加在任务 ID 前面，可省略 `--owner`。其他环境把示例中的 `review-123` 换成该会话独有的 ID，连续调用沿用同一值。可用 `MYRIAD_TASK_OWNER` 传递。借用者用自己的 ID。

```sh
python tools/fabric/task_tree.py list
python tools/fabric/task_tree.py --owner review-123 add --base origin/main --branch fix/menu --purpose menu ../menu
python tools/fabric/task_tree.py --owner review-456 borrow ../menu
python tools/fabric/task_tree.py --owner review-456 release ../menu
```

`add` 只接受新路径，省略分支时按 detached HEAD 创建，默认基线为当前 HEAD。先按需要更新本地远程跟踪引用。不要把用户工作目录当作临时目录。同一个会话同时处理多个任务时，使用各自的任务 ID 或在收尾时指定确切路径。借用应在使用目录之前登记，最后一个借用者退出后由创建者收尾。

准备跑合成验收时给 `add` 或 `run` 加 `--test-runs`，预留全新的 GameTest、测试客户端和渲染烟测目录并记录目录身份。只在这些目录中生成合成测试数据，禁止放入用户存档。

一次性命令用 `run`。无论命令成功还是失败，都会在退出时尝试回收。带分支的临时目录移除后分支仍在。命令结束后如果有未交付内容会保留目录并返回非零状态。

```sh
python tools/fabric/task_tree.py --owner check-123 run --purpose inspect ../check -- git status --short
```

## 交付前

先在任务树内用 `python tools/fabric/task_tree.py inventory` 看被忽略文件按目录和运行编号汇总的字节数。在保留的检出目录导出安装包或验收证据，目标必须是所有工作树之外的新目录。把用户需要的完整报告、素材、文件引用和附件一起列出。只分享导出后的地址。

```sh
python tools/fabric/task_tree.py --owner review-123 deliver ../menu --out ../deliveries/menu-v1 --include build/libs/6_myriad.jar --include outputs/scenes/example
python tools/fabric/task_tree.py verify ../deliveries/menu-v1
```

[交付检查](../../tools/fabric/delivery.py) 按原相对路径复制，记录当前 HEAD、是否有未提交改动、文件大小和 SHA-256。核对 Markdown 图片与链接、HTML 静态引用、样式表的 url 和 `evidence.json` 的 artifacts。缺少依赖时补充 `--include`，不用绝对路径或符号链接。外部网址、脚本运行时拼接的地址、视觉和听感仍需另验。导出时的 HEAD 不能替代文件生成时的证据，保留原始版本清单。不要选择凭据、用户数据或整个游戏实例。

## 暂停、结束和接续

```sh
python tools/fabric/task_tree.py --owner review-123 finish ../menu --dry-run
python tools/fabric/task_tree.py --owner review-123 finish ../menu
python tools/fabric/task_tree.py list
```

在临时树构建时用 `bash ./gradlew --no-watch-fs build`。批量 GameTest 和 AI 对照已关闭文件监听。若 Gradle 仍持有目录，先用 `bash ./gradlew --status` 确认对应守护进程空闲，再到该树运行 `bash ./gradlew --offline --no-watch-fs help`，回到保留目录重试。不要为此停止其他任务的进程。

暂停时只预览并记录仍需使用的路径。完成后执行 `finish`，必须明确指定本次结束的目录，可一次列出多棵树。核对每个结果，回收后再从交付目录检查文件与链接。未完成、仍需本地验收或有改动的树保留，交接时写清原因。异常中断后可用同一身份继续；不同任务不能根据时间接管旧树。

- 共同 Git 目录下保存任务记录和排他锁。回收前核对工作树标记、当前分支、借用、进程、未提交或未跟踪文件、Git 操作和 detached 提交可达性。成功后回读 Git 清单和交付摘要。工具不会强制删除、清理全仓登记、暂存文件或删除分支。
- 已知的项目 Gradle 缓存和 Python 字节码默认随本任务的临时树回收。其他被忽略文件默认保留。已导出且摘要一致的副本可以回收。确认可丢弃的本轮编译中间目录或合成采集轮次可在单树收尾时逐个指定，如 `finish ../menu --discard build/tmp --discard outputs/scenes/unused-run`。先给同一命令加 `--dry-run`。此选项不单独删文件。`--test-runs` 预留且目录身份未变时，显式选择对应测试目录也可回收自动生成的测试配置、测试账号缓存和渲染烟测的 New World。普通游戏实例、共享资源、链接和凭据继续保留。独立日志只接受逐文件指定的 `logs/latest.log`、`logs/YYYY-MM-DD-N.log.gz`、`outputs/dev-session/lifecycle.lock` 和 `outputs/dev-session/watch.log`。
- 进程检查随平台而异，无法识别正在等待输入且没有打开文件的会话。必须先登记借用。macOS 和 Linux 优先用 `lsof +D` 定向检查目标目录。Linux 未安装 lsof 时检查同用户的 `/proc`，若进程信息受限则保留目录。Windows 通过进程命令行和 Git 移除结果检查。无法确认时不回收。
