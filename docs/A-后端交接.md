# A 负责的业务后端交接

业务后端已接通三个入口的练习、提交、任务、证据和辅导流程。基础验收只需 JDK 21 和 Python 3.10 以上版本，默认使用本机 H2，模型与执行器保持关闭。当前项目状态见[实现说明](implementation-status.md)。

## 1. 第一次启动

从仓库根目录运行，使用 JDK 21。默认开发库为 H2，执行器和外部模型默认关闭。

```powershell
.\scripts\dev.ps1 backend
```

另开终端执行以下命令。脚本会创建临时会话并在退出前撤销凭据。

```powershell
.\scripts\workspace-smoke.ps1
```

应能保存和读取草稿、提交、输入和历史。模型关闭时还会检查离线回复没有引用虚构证据。若后端使用其他端口，给检查脚本传 `-BackendUrl http://127.0.0.1:端口`。前端请求统一走 `/api`，鉴权、幂等和字段见[工作台联调](workspace-api.md)与[接口文档](api.md)。

## 2. 各模块的联调约定

### B · 执行与反例结果

从[平方样例](../evaluation/fixtures/java/main/normal-square/Main.java)开始。输入一行 3，检查标准输出为 9 加换行。先直接测试隔离执行服务，再打开业务后端的 `RUNNER_ENABLED`。两边使用同一个 `RUNNER_SERVICE_TOKEN`，对齐 `RUNNER_BASE_URL` 和 `RUNNER_VERSION`。健康检查只验证服务在线，运行结果需另行检查。

- 按接口第 8 章返回任务、版本、哈希和清理状态。收到任务后发生失败，前端仍轮询原任务。后端将 409 版本或哈希错配映射为 CONTEXT_MISMATCH，422 能力未开映射为 CAPABILITY_UNSUPPORTED，429 队列满映射为 QUEUE_FULL。
- 已明确拒绝的 4xx 提交不会再发取消请求。同步执行服务不可用返回 502，已经受理的任务把失败原因写入 `task.error`。不要将执行服务故障写成学生程序错误。
- 实现[反例策略接口](../backend/src/main/java/cn/edu/smartcoding/backend/runner/CounterexampleStrategy.java)时，普通搜索返回第 6.1 节的结果。确认同类失败至少两次后，允许 `found=true` 与 `BUDGET_REACHED` 同时出现。未找到时标 INCOMPLETE。编译失败只返回含 `diagnostics` 的对象，至少一条 ERROR。不要同时填 found。后端生成证据号及反例输入编号。

反例搜索按任务和学生提交核对输入。每个已采用的超时反例都必须有至少两个独立的超时任务编号，重复轮询和参考解执行不能计数。预算耗尽时，下一次缩减可能只完成一次试跑。此时应保留上一次已确认的输入，返回 `BUDGET_REACHED`，不得采用只试跑一次的输入。案例见 [REG-CT-01 和 REG-CT-02](../evaluation/scripts/frozen_cases.py)。

### C · 刷新恢复与建议采纳

1. 读取本人练习的 draft，保存 `draftRevision`。没有缓存时请求 `GET /api/exercises/{exerciseId}/extractions?draftRevision=1`，把 1 换成实际值。没有提取记录时 `task` 和 `latestExtractionId` 均为 null。不要在刷新时自动重新发起提取。
2. 有进行中任务就轮询 `GET /api/tasks/{taskId}`。最近一次尝试失败时，同修订仍可能有较早的成功结果。按 `latestExtractionId` 读取 `GET /api/extractions/{id}`，核对 READY 和来源修订。遇到 409 重读草稿，404 检查当前匿名档案。
3. 应用提取时传 extractionId。若下一次保存仅勾选确认约束，按原先手动保存传 null，后端保留关联。改题意、原文、入口或其他定义字段会中断关联。已应用的结果可供查看，不能重新覆盖新草稿。
4. 用户点“采纳”后，把原测试的 `suggestionId` 连同 input、expected、expectedProvided 和 comparator 一起提交。有期望值时必须让用户确认，传 `userConfirmed=true`。实质改值后省略 suggestionId。展示以后端的 expectedSource 和 verificationStatus 为准。

自测时保留会话凭据，只删本机提取任务编号。刷新应能继续查看结果。原样采纳显示 MODEL_SUGGESTED，修改期望后新版本显示 USER，历史版本仍显示原来源。精选详情用 constraintsText，个人定义用 constraints。

辅导后刷新页面会先打开最近的辅导任务。通过“执行 · SUCCEEDED”旁的“查看任务”可找回测试结果。核对回复中的证据编号与执行结果一致，代码改正后应使用新提交和新证据。

### D · 题库入口与模型联调

正式题库 P004 使用 `Solution.solve(int[] nums, int target)`，允许重复值并返回首次出现的位置。冻结测试的 `binary-search-01` 使用 `Solution.search` 和严格递增输入。两种签名和输入约束不可互换。

题意提取和辅导提示词均已提供 v0 至 v3。更换版本时重启后端，修改提示词源码后重新打包。DEV-01 至 DEV-04 的离线重放和按版本调用步骤见[题意提取联调](workspace-api.md#题意提取联调)。

### E · 回归与模型对照

| 原问题 | 验收位置与预期 |
|---|---|
| E-01、E-02 | [RunnerBoundaryTest](../backend/src/test/java/cn/edu/smartcoding/backend/runner/RunnerBoundaryTest.java) 覆盖反例停止原因、编译诊断、等长与不等长输入 |
| E-05、E-06、建议来源 | [LearningWorkflowTest](../backend/src/test/java/cn/edu/smartcoding/backend/LearningWorkflowTest.java) 覆盖异步队列满、按修订发现、权限隔离、旧任务兼容和建议采纳 |
| E-03、E-07 | 检查接口第 2、4.3 节，严格检查应能在同一 JSON 中复算 s-101 的源码哈希。E-04 原记录未复现 |
| 无证据对照 | [ModelPolicyTest](../backend/src/test/java/cn/edu/smartcoding/backend/tutor/ModelPolicyTest.java) 验证提示词成对加载、禁止复用证据和补测 |

使用相同代码、题意和提问。每组重启后端，新建会话，固定模型与参数。无证据组的提问文字也不要夹带运行结论。

| 冻结配置 | MODEL_PROMPT_VERSION | MODEL_EVIDENCE_ENABLED |
|---|---|---|
| BASELINE_PROMPT | v0 | false |
| IMPROVED_PROMPT | v3 | false |
| IMPROVED_PROMPT_WITH_EVIDENCE | v3 | true |

关闭证据会排除历史消息、用例和已有证据，并禁止自动补测。开启后每轮至多补测一次。正式评测保留原始输出和任务编号，区分 MODEL、FACT_FALLBACK 和失败任务。业务库 `workspace_record` 中按 `group_id=任务编号` 查找 kind 为 model_call 和 tool_call 的记录。RECEIVED 表示收到可解析的模型对象，最终是否采纳应查看任务及回复。用量缺失为 null。

### F · 发布包与异机复现

[题库批跑记录](problem-bank-run-record.md)列出了双人审核、30 道题发布和 172 条固定用例的结果。审核文件和发布包保留在审核机器上。换机时按[导入约定](problem-bank-import.md)核对摘要并还原正式发布数据，避免误用仓库预览包。同题同版本不可覆盖，题目详情不应泄露隐藏输入、期望或参考解。

## 3. A 的离线验收

在仓库根目录先打包。首次构建需要下载依赖。打包后按第 1 节在另一终端启动后端，再运行其余命令。PowerShell 脚本使用本机默认端口，Python 脚本使用打包后的 JAR 和独立临时数据库。

```powershell
.\mvnw.cmd verify
.\scripts\exercise-draft-smoke.ps1
.\scripts\exercise-confirmation-smoke.ps1
.\scripts\exercise-versions-smoke.ps1
.\scripts\workspace-smoke.ps1
python -B -X utf8 scripts/check_extraction.py
python -B -X utf8 evaluation/scripts/validate_evaluation.py --strict-docs
python -B -X utf8 evaluation/scripts/test_frozen_regression.py
python -B -X utf8 evaluation/scripts/run_frozen_regression.py --run --no-docker
```

| 项目 | 本次检查结果 |
| --- | --- |
| 工程构建 | 后端 143 项、执行器 22 项、前端 89 项测试通过，前端生产构建成功 |
| 业务接口 | 会话及鉴权、草稿、确认、测试与历史恢复、工作台共 5 组脚本通过 |
| 提取与回归脚本 | 4 版提示词 × 4 道开发题的固定响应检查通过，回归脚本 11 项单测通过 |
| 冻结回归 | 离线完成 22 条，失败 0 条。其余 38 条需要执行器或真实模型 |
| 三入口浏览器联调 | 固定 Java 样例与回环模型。验证自由运行、精选判题、回放、反例、个人练习改错和刷新恢复。改错前后分别核对证据、提交、代码哈希、题意版本、测试版本和实际输出 |

浏览器流程和反例时限分支使用本地限定样例进行调试，未计入正式冻结回归。标准执行环境的复现入口见[浏览器验收](../runner-java/README.md#浏览器验收)。生产执行器保持原有隔离要求。

## 4. 联合验收尚缺的结果

- 修复后需在标准隔离执行环境重跑 REG-CT-01 和 REG-CT-02。已核对超时输入的重复确认、缩减中断和原输入复现，暂未取得新一轮 CI 结果。
- [已有模型批次](D-delivery.md)的第三组未采集运行证据。重测时抽查请求、回复和当前提交的证据编号。只统计真实模型的回复，保留任务失败和降级记录。
- 真实模型接口检查可在本机配置并启用模型后执行 `.\scripts\workspace-smoke.ps1 -CheckModel`。该检查发送固定示例并验证提取和三级提示，可能产生调用费用。真实模型对照采集另见[评测说明](../evaluation/README.md)。
