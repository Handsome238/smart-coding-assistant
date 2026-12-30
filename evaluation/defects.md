# E 缺陷与契约核对清单

核对基线：`5a22f58`（首轮）→ `6c098ab`（第二轮）→ `a828476`（第三轮 30 题全量巡检）→ `67200d7`（第四轮复验 C `b67e47b` 与实测 B `224a536`）→ `41781d9`（本轮独立复验全部 `E-08`–`E-18` 闭环、复核 D 批次 `batch-20261229-d` 及实跑无 Docker 冻结回归 22/60）。表中 API 行号指向 [docs/api.md](../docs/api.md)，后端 Java 路径相对于 [backend 源码包](../backend/src/main/java/cn/edu/smartcoding/backend)。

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

## 二、第二轮至终轮跨模块联调巡检项（E-08 至 E-18，工程契约均已闭环）

| 编号 | 模块与责任 | 文件与位置 | 原现象 | 修复与 E 在 `41781d9` 的独立复验依据 | 当前状态 |
|---|---|---|---|---|---|
| E-08 | 提示词路径与正文清理（A、D） | [SpringModelGateway.java](../backend/src/main/java/cn/edu/smartcoding/backend/tutor/SpringModelGateway.java#L55-L66)、`prompts/extraction/v0..v3.md`、`prompts/tutor/v0..v3.md` | 原 V1–V3 仅位于 `prompts/V1..V3/` 且顶部混有草稿版本头。 | A 在 `9c43f40`/`6257361` 补齐四组纯正文提示词并增加配对测试；E 复跑 `mvnw verify`（含 `ModelPolicyTest`）及 `scripts/check_extraction.py`（v0–v3 共 16 组请求）全部通过。 | 已修复并验证 |
| E-09 | 执行器协议接入与隔离运行（A、B） | [RunnerController.java](../runner-java/src/main/java/cn/edu/smartcoding/runner/api/RunnerController.java)、`runner-java/Dockerfile`、`sandbox-standalone/` | 原 `runner-java` 为空壳，B 的 `sandbox-standalone` 原型与后端存在 7 处协议冲突且缺 JDI/反例。 | A 在 `3695e1c`/`accf09e`/`cb9baed`/`ac47b86`/`8e7fe00` 直接在 `runner-java/` 实现基于 Docker 隔离的编译、判题、取消、JDI 回放并在后端实现 `ArraySearch`（P001/P004 反例复现与缩减），停用原型 HTTP 入口。GitHub Actions [Run #52574942824](https://github.com/Handsome238/smart-coding-assistant/actions/runs/52574942824) 已通过 `docker build`、`RunnerFlowTest -DdockerTests=true` 与 `scripts/check_execution.py`；E 本机无 Docker，已验证 `runner-java` 22/22 与真实 JAR 边界 `REG-SEC-07`，35 条需容器冻结用例待在 Docker 环境补跑。 | 工程接入已验证，Docker 冻结回归待在容器环境补跑 |
| E-10 | 题库发布规范与反例配置（A、D、F） | `problem-bank/P001..P030/`、`scripts/review_bank.py`、`scripts/generated/` | 原首批 6 题模板缺 `public`、Schema 未收窄且无反例配置。 | A/F 已统一 `public class Solution`、收窄 Schema、为 P001/P004 预留受审核限制的反例策略并接入 `ArraySearchTest`；后端在未人工审核前阻止生成正式判题结论。E 已复验 30 题全量试导入与防泄露通过，正式发布仍待 D/F 使用 `scripts/review_bank.py` 逐题人工审核。 | 契约已验证，待 D/F 人工逐题审核发布 |
| E-11 | 评分包嵌套目录（E、D） | [evaluation/rubric/](rubric/README.md)（原 `evaluation/evaluation/`） | 原 D 上传评分包多套一层 `evaluation/evaluation/`。 | E 已 `git mv` 归位至 `evaluation/rubric/` 并接入 `validate_evaluation.py` 与 `summarize_results.py` 自动校验。 | 已归位并验证 |
| E-12 | P013 非法 `double` 返回类型（A、D） | `problem-bank/P013/` | 原 `P013` 使用不在白名单内的 `double`。 | 已替换为合法整数题；E 复跑 `audit_problem_bank.py --compile-and-run --strict` 退出码 **0**，并已接入 CI 门禁。 | 已修复并验证 |
| E-13 | 4 道 `long` 题期望值编码（A、D、F） | `problem-bank/P007`、`P017`、`P018`、`P026` | 原 20 条 `long` 用例的 `expected` 为 JSON 数字而非十进制字符串。 | 已全部改为十进制字符串；E 复跑 `audit_problem_bank.py --compile-and-run --strict` 与 `check_release_cases.py`（202/202）全绿。 | 已修复并验证 |
| E-14 | P007–P010 目录中文后缀（A、D、F） | `problem-bank/P007`–`P010` | 原 4 个目录带中文后缀与 `problem.json` 的 `id` 不一致。 | 已统一重命名为 `P007`–`P010`；`audit_problem_bank.py --strict` 与 `test_prepare_problem_import.py` 全通过。 | 已修复并验证 |
| E-15 | 30 题重题、占位约束与分层（A、D） | `problem-bank/P001`–`P030` | 原 `P002`/`P012` 重题、`P011`–`P030` 用泛化占位约束且缺核心/进阶算法。 | 已替换重题并补齐滑窗、哈希、图搜索、背包、回溯等分层题；E 复跑 `audit_problem_bank.py --compile-and-run --strict` 实测 **30/30 合规、30/30 编译、172/172 用例通过、泛化占位约束 0 题**，`check_release_cases.py` 额外 30 边界用例全部通过（202/202）。 | 已修复并验证（人工发布审核另计） |
| E-16 | 重复 48 份评分模板收口（E、D） | 原 `evaluation/simulation/` → [evaluation/rubric/](rubric/README.md) | 曾存在与 `evaluation/rubric/model_scoring_template_48.json` 逐字节相同的重复模板。 | E 已合并说明并去重收口为单一真源。 | 已收口去重 |
| E-17 | 导入脚本 `long` Schema 与 30 题支持（F、A） | [prepare_problem_import.py](../scripts/prepare_problem_import.py)、[test_prepare_problem_import.py](../scripts/test_prepare_problem_import.py) | 原脚本将 `long`/`long[]` 误生成为 `integer`、仅扫 `P001`–`P006`、模板缺 `public` 且缺用例类型校验。 | F 在 `a79f2ae` 修复并补校验，A 在 `de390f7`/`02bb315` 生成全量 30 题预览与 26 项单测；E 复跑 `test_prepare_problem_import.py` **26/26** 及 `ProblemImportAndFixesRegressionTest` 全 30 题防泄露验证通过。 | 已修复并验证 |
| E-18 | 前端提取刷新找回与 `suggestionId` 采纳（C） | [activities.ts](../frontend/src/api/activities.ts#L385-L404)、[cases.ts](../frontend/src/state/cases.ts#L143-L158)、[StatementEditor.vue](../frontend/src/components/workspace/StatementEditor.vue) | 原前端缺少 `GET /api/exercises/{id}/extractions?draftRevision=` 刷新找回，构造 `TestCaseWrite` 时未传 `suggestionId`。 | C 在 `b67e47b` 修复并补 6 项单测与 [C-handoff.md](../frontend/C-handoff.md)。E 已独立复验通过：前端 **86/86**、`vue-tsc && vite build` 通过，且实起本地后端 JAR + 可控 Mock 模型完整跑通 5 步联调。 | 已修复并验证 |

## 三、D 批次 `batch-20261229-d` 48 份真实模型数据独立复核（2026-12-30）

E 对 D 在 `4137f3d` 提交的 [model_scoring_template_48.json](rubric/model_scoring_template_48.json)、[BATCH-20261229-d.md](rubric/BATCH-20261229-d.md) 及 48 份原始输出（`evaluation/results/model-eval/batch-20261229-d/`）完成了独立复核：

1. **完整性与脱敏检查**：48/48 条均 `status=SCORED`、`rawOutputRef` 文件全部存在、48/48 原始记录均为 `deliveryMode=MODEL`；正则扫描 48 份 JSON 确认 **0 处令牌/Bearer/API Key 泄露**。
2. **均分复算一致**：运行 `summarize_results.py --model-results evaluation/rubric/model_scoring_template_48.json` 复算结果与 D 报告精确一致（`BASELINE_PROMPT` 3.875 / 3.000 / 3.8125 / 3.500；`IMPROVED_PROMPT` 3.875 / 3.1875 / 3.9375 / 3.500；`IMPROVED_PROMPT_WITH_EVIDENCE` 3.9375 / 3.750 / 4.000 / 3.500）。
3. **关键统计口径边界（答辩须如实说明）**：48 份原始记录中 `evidenceIds` 与 `evidenceRefs` **全为空（0/48）**（因采集机无 Docker、`RUNNER_ENABLED=false`）。第三组 `evidence` 均分从 `3.1875` 提升至 `3.750`，经逐条比对 9 条差异案例确认源于开启 `MODEL_EVIDENCE_ENABLED=true` 后后端向模型注入了**结构化用例元数据与提交/版本上下文**（模型如实引用并明确声明无运行输出），而非动态沙箱运行证据；**启用 Docker 执行器后仍须重跑第三组**以获得真实运行证据对照数据。另 `REG-CUS-09` 场景中 `run_model_eval.py` 直接以 `PUT /tests` 创建测试（`expectedSource=USER`），模型也据实指出了该前提差异。
