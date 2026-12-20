# E 缺陷与契约核对清单

核对基线：`5a22f58`（首轮）→ `6c098ab`（本轮复验与跨模块巡检）。表中 API 行号指向 [docs/api.md](../docs/api.md)，后端 Java 路径相对于 [backend 源码包](../backend/src/main/java/cn/edu/smartcoding/backend)。

## 一、首轮后端与文档核对项（E-01 至 E-07，均已闭环）

| 编号 | 模块 | 文件与位置 | 现象 | 修复与 E 复验依据 | 当前状态 |
|---|---|---|---|---|---|
| E-01 | 反例结果 | [Counterexamples.java](../backend/src/main/java/cn/edu/smartcoding/backend/runner/Counterexamples.java#L82-L122) | 原实现在 `found=true` 时仅接受 `stopReason=FOUND`，未允许 `BUDGET_REACHED`。 | A 在 `c893df8` 修复并补 `RunnerBoundaryTest`；E 新增 `ProblemImportAndFixesRegressionTest#counterexampleBudgetReachedAndCompileDiagnosticsContract` 端到端 HTTP 复验通过（含编译诊断不伪造反例）。 | 已修复并验证 |
| E-02 | 精选输入约束 | [ProblemCatalog.java](../backend/src/main/java/cn/edu/smartcoding/backend/problem/ProblemCatalog.java) | 原 `domain()` 仅校验 `strictlyIncreasing`，未校验背包 `weights`/`values` 等长。 | A 在 `c893df8` 增加 `equalLength` 规则；E 新增 `ProblemImportAndFixesRegressionTest#publishedKnapsackEnforcesEqualLengthInputDomain` 端到端 HTTP 复验不等长返回 `400 INPUT_INVALID`。 | 已修复并验证 |
| E-03 | 精选题详情 | API §2、§3.5，`problem/ProblemController.java` | `constraintsText` 与个人 `constraints` 映射层次不清。 | A 在 `60823fa` 明确接口与交接约定：精选详情固定用 `constraintsText`，个人定义用 `constraints`。 | 已对齐 |
| E-04 | 代码草稿错误码 | API §4.1 | 复查重复列出 `CONTEXT_MISMATCH`。 | 当前基线仅列一次，无重复项。 | 未复现 |
| E-05 | 执行器错误映射 | API §8.8、`runner/RunnerClient.java` | 内部 `503 RUNNER_UNAVAILABLE` 到外部同步 `502` 映射未显式标明。 | A 在 `c893df8`/`60823fa` 补齐映射与测试（`RunnerBoundaryTest#mapKnownWorkerFailures`）。 | 已修复并验证 |
| E-06 | 提取任务刷新恢复 | API §3.8、§3.9，`tutor/ExtractionController.java` | 原草稿接口无法按 `draftRevision` 找回进行中提取任务或未应用结果，且勾选确认约束后建议关联易丢。 | A 在 `5b5bcd4` 新增 `GET /api/exercises/{id}/extractions?draftRevision=` 并保留建议来源；E 新增 `ProblemImportAndFixesRegressionTest#extractionDiscoveryByDraftRevisionAndConstraintConfirmationPreservesSuggestionSource` 复验通过。 | 已修复并验证 |
| E-07 | 二分示例哈希 | API §4.2、§4.3、§10 | 原 `s-101` 缺少同时含 `source` 与 `codeHash` 的同块 JSON 示例。 | A 在 `60823fa` 补齐同块示例；`validate_evaluation.py --strict-docs` 现已 79/79 JSON、3/3 同块哈希全部通过。 | 已修复并验证 |

## 二、第二轮跨模块联调巡检项（E-08 至 E-11）

| 编号 | 模块与责任 | 文件与位置 | 现象与影响 | 契约依据与建议 | 当前状态 |
|---|---|---|---|---|---|
| E-08 | 提示词路径对齐（D） | [SpringModelGateway.java](../backend/src/main/java/cn/edu/smartcoding/backend/tutor/SpringModelGateway.java#L55-L60)，`prompts/V1..V3/` | 后端严格按 `prompts/extraction/{v0..v3}.md` 与 `prompts/tutor/{v0..v3}.md` 加载；D 上传的迭代文件位于 `prompts/V1/question_extraction_v1.md` 与 `prompts/V1/tutoring_v1.md`（V2/V3 同理），直接切 `MODEL_PROMPT_VERSION=v1..v3` 会因缺文件抛 `IOException`。 | 见 `docs/A-后端交接.md` §2（D）。请将定稿的 `v1`–`v3` 同步落位到 `prompts/extraction/v*.md` 与 `prompts/tutor/v*.md`，便于 48 份模型对照实验直接切换。 | 待 D 对齐路径 |
| E-09 | 执行器协议接入（B） | `sandbox-standalone/src/main/java/runner/Runner.java`、`sandbox-standalone/results.txt`，`runner-java/` | `runner-java` 仍只返回 `422 CAPABILITY_UNAVAILABLE`；B 的独立原型在 `sandbox-standalone/` 中未接入内部 HTTP 服务，且示例返回含宿主机路径与乱码字符串 `compileDiagnostics`、毫秒数 `acceptedAt` 与 `failureReasonCode`，与后端 `RunnerClient`/`RunResults` 消费的第 8 章 JSON 协议不兼容。 | 见 API §8.2–§8.8 与 `docs/A-后端交接.md` §2（B）。请按第 8 章协议接入 `runner-java`（优先打通 `normal-square/Main.java` 与 `diagnostics[]` 脱敏）。 | 待 B 接入与对齐 |
| E-10 | 题包边界与反例配置（D、F） | `problem-bank/P001..P006/`、`scripts/generated/import-problems.sql`、`scripts/prepare_problem_import.py` | 经 E 实测：`import-problems.sql` 可正常导入 H2，列表/详情全通且隐藏用例与参考解零泄露，6 份 `Solution.java` 经 JDK 21 实编跑通全部 58 条固定用例。但存在四项待对齐：① 题号 `P001`–`P006` 且方法名均为 `Solution.solve`、`publicationStatus=DRAFT`、`counterexampleEnabled=false`；② `P004` 二分题面为非递减允许重复找首次位置，未启用 `strictlyIncreasing` 与反例 `strategySet`/`oracle`；③ `P001`–`P006` 生成的 `inputSchema` 未按题面收窄长度/数值上下界（如 `P006` 的 `n` 仍为全 `int` 而非 `1..45`）；④ `template` 为 `class Solution` 而非 `public class Solution`。 | 见 API §2、§3.5 与 `docs/A-后端交接.md` §2（D、F）。请 D、F 确认正式发布题号、签名、Schema 上下界及 2–3 道反例题的 `strategySet`/`oracle` 配置。 | 已验证可运行，待 D/F 对齐发布规范 |
| E-11 | 评分包嵌套目录（E、D） | [evaluation/rubric/](rubric/README.md)（原 `evaluation/evaluation/`） | D 上传 16 条子集量表与 48 份模板时多套了一层 `evaluation/evaluation/` 目录。 | E 已通过 `git mv` 完整保留内容并归位至 `evaluation/rubric/`，同时纳入 `validate_evaluation.py` 与 `summarize_results.py` 自动校验。 | 已归位并验证 |
