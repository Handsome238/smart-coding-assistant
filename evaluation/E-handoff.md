# E 部分测试与联调交接文档

- **负责模块**：E（接口测试、功能回归与统计）· 负责人：刘毅（学号 `2024611096`，GitHub：[orangejuice105](https://github.com/orangejuice105)）
- **仓库与基线**：[Handsome238/smart-coding-assistant](https://github.com/Handsome238/smart-coding-assistant) · `origin/main` `41781d9` · 2026-12-30
- **核心结论**：前期登记的 **18 项跨模块契约与工程缺陷（`E-01`–`E-18`）已全部工程闭环**（见 [defects.md](defects.md)），全仓自动化门禁全绿（Java **165/165**、前端 **86/86**、导入单测 **26/26**、30 题实编 **30/30 & 172/172** + 额外边界 **202/202**）；E 已实跑本机全部 **22/60 非 Docker 冻结回归（22/22 通过）** 并独立复核 D 的 **48/48 真实模型评分**，答辩前仅剩下方 **4 项收尾任务**。

---

## 1. 答辩前仅剩的 4 项收尾与边界（先看这里）

| 优先级 | 责任人 | 待收尾事项 | 当前状态与诚实口径 |
| :---: | :---: | :--- | :--- |
| **P0** | **B / E** | **有 Docker 环境补跑 35 条需容器的冻结回归 + 反例/回放专项** | CI [Run #52574942824](https://github.com/Handsome238/smart-coding-assistant/actions/runs/52574942824) 已在 Linux Docker 通过 `RunnerFlowTest -DdockerTests=true` 与 `scripts/check_execution.py`；E 本机无 Docker，[run_frozen_regression.py](scripts/run_frozen_regression.py) 已实跑 22/60 非 Docker 用例全通，其余 35 条容器用例 + 3 条在线模型用例诚实标为 `BLOCKED`，待带 Docker 环境补跑出表。 |
| **P0** | **D / E** | **开 Docker 后重跑 16×3 模型对照第三组（`IMPROVED_PROMPT_WITH_EVIDENCE`）** | E 已独立复核 D 的 `batch-20261229-d`（48/48 `SCORED`、`deliveryMode=MODEL`、**0 密钥泄露**、均分复算完全一致）；但该批采集时 `RUNNER_ENABLED=false` 导致 48 份 `evidenceIds` 均为空，第三组 `evidence=3.750` 反映的是**结构化用例与版本上下文注入**而非真实运行证据，开 Docker 后需重跑第三组。 |
| **P1** | **D / F** | **30 题人工逐题审核发布 + F 异机复现** | 30 题契约与 202 条用例全绿，但目前均为未审核预览（后端阻止生成正式判题结论）；请 D/F 按 [problem-bank-import.md](../docs/problem-bank-import.md) 用 `scripts/review_bank.py` 完成逐题人工审核，F 完成另一台电脑复现。 |
| **P1** | **A** | **汇总最终报告** | 直接引用 [summarize_results.py](scripts/summarize_results.py) 四口径汇总、D 批次说明及异机/Docker 实测记录统稿。 |

> **工程闭环记录**：`E-01`–`E-07`（A）、`E-08`–`E-10` & `E-12`–`E-15`（A/D/F）、`E-11`/`E-16`（E/D）、`E-17`（F/A）、`E-18`（C）均已由 E 在 `41781d9` 独立复验闭环，明细见 [defects.md](defects.md)。

---

## 2. 最新四口径实测基线（2026-12-30，`41781d9`）

### 2.1 工程门禁与自动化测试（全绿）

| 检查项 | 命令 | 实测结果 |
| :--- | :--- | :--- |
| Java 双模块构建与测试 | `.\mvnw.cmd --batch-mode verify`（JDK 21） | **165 / 165 通过**（`backend` 143/143、`runner-java` 22/22；CI [Run #52574942824](https://github.com/Handsome238/smart-coding-assistant/actions/runs/52574942824) 含 Docker 实机全绿） |
| 前端单测与生产构建 | `frontend/` 下 `npm.cmd test` & `npm.cmd run build` | **86 / 86 通过**（10 文件），`vue-tsc && vite build` 3.48s 通过 |
| 题库导入单测 | `python -B -X utf8 scripts/test_prepare_problem_import.py` | **26 / 26 通过** |
| 评测资产与 API 严检 | `python -B -X utf8 evaluation/scripts/validate_evaluation.py --strict-docs` | **退出码 0**（20 开发 / 60 回归 / 16 子集 / 79 API JSON / 3 哈希 / 25 样本 / 48 评分） |
| 30 题题库严格门禁 + 额外边界 | `audit_problem_bank.py --compile-and-run --strict` + `check_release_cases.py` | **30/30 契约合规、30/30 编译、172/172 固定用例 + 30 额外边界（202/202）全通过，占位约束 0 题** |
| 4 版提取离线复测 | `python -B -X utf8 scripts/check_extraction.py` | **v0 / v1 / v2 / v3 全部通过**（`DEV-01`–`DEV-04` 离线响应校验） |

### 2.2 独立评测四口径汇总（由 `summarize_results.py` 实算产出）

| 口径 | 实测进度 | 结果 | 说明 |
| :--- | :---: | :--- | :--- |
| **1. 工程单测与协议测试** | 165 / 165 | **100.00%** | `backend` 143/143 + `runner-java` 22/22 |
| **2. 冻结功能回归（60 条）** | **22 / 60 已执行**<br>（38 / 60 `BLOCKED`） | **22 / 22 通过（100.00%）**<br>`CURATED` 3/16 · `CUSTOM` 10/20 · `FREE_CODE` 3/8 · `CT` 1/8 · `SEC` 5/8 | 由 [run_frozen_regression.py](scripts/run_frozen_regression.py) 直连真实打包 `backend` + `runner-java` JAR 实跑；35 条需 Docker 容器 + 3 条需在线模型诚实标 `BLOCKED` |
| **3. 教学评分（16×3 = 48 份）** | **48 / 48 已评分** | `BASELINE`：3.875 / 3.000 / 3.8125 / 3.500<br>`IMPROVED`：3.875 / 3.1875 / 3.9375 / 3.500<br>`WITH_EVIDENCE`：3.9375 / 3.750 / 4.000 / 3.500 | 批次 [BATCH-20261229-d.md](rubric/BATCH-20261229-d.md)（`deepseek-flash`），E 已复核 0 泄密且均分一致；第三组 `evidenceRefs=[]`，开 Docker 后需重跑 |
| **4. 反例与回放专项** | 本机 0（待 Docker 清单） | — | CI 已验证 Docker 下 P001 反例与 JDI 数组回放，专项清单统计待 Docker 实机采集 |

---

## 3. E 核心资产与一键复现命令

- **资产位置**：[dev-cases.json](cases/dev/dev-cases.json)（20）· [frozen-regression-60.json](cases/regression/frozen-regression-60.json)（60）· [rubric/](rubric/README.md)（48 评分真源）· [fixtures/java/manifest.json](fixtures/java/manifest.json)（25 样本）· E 新增 16 项回归测试（[EvaluationContractRegressionTest.java](../backend/src/test/java/cn/edu/smartcoding/backend/EvaluationContractRegressionTest.java)、[ProblemImportAndFixesRegressionTest.java](../backend/src/test/java/cn/edu/smartcoding/backend/ProblemImportAndFixesRegressionTest.java)、[RunnerContractBoundaryTest.java](../runner-java/src/test/java/cn/edu/smartcoding/runner/RunnerContractBoundaryTest.java)）· 6 个 Python 脚本（[validate_evaluation.py](scripts/validate_evaluation.py)、[audit_problem_bank.py](scripts/audit_problem_bank.py)、[check_release_cases.py](scripts/check_release_cases.py)、[run_model_eval.py](scripts/run_model_eval.py)、[run_frozen_regression.py](scripts/run_frozen_regression.py)、[summarize_results.py](scripts/summarize_results.py)）。

```powershell
# 1. 全量工程单测与门禁（仓库根目录，JDK 21 + Python 3）
$env:JAVA_HOME = '<JDK 21 目录>'
.\mvnw.cmd --batch-mode verify
python -B -X utf8 evaluation/scripts/validate_evaluation.py --strict-docs
python -B -X utf8 evaluation/scripts/audit_problem_bank.py --compile-and-run --strict
python -B -X utf8 evaluation/scripts/check_release_cases.py

# 2. 跑 60 条冻结回归（本机无 Docker 执行 22 条真实 JAR 端到端，其余 38 条标 BLOCKED）
python -B -X utf8 evaluation/scripts/run_frozen_regression.py --run --batch-id batch-20261230-e

# 3. 输出最新四口径汇总报告到 evaluation/results/summary.json 与 summary.md
python -B -X utf8 evaluation/scripts/summarize_results.py `
  --regression-results evaluation/results/frozen-regression-results.json `
  --model-results evaluation/rubric/model_scoring_template_48.json `
  --output-dir evaluation/results
```
