# 测试与评测

按[项目方案第 10、11 章](../docs/project-plan.md)和[接口文档第 10 章](../docs/api.md)，E 维护案例、运行记录和统计，D 负责 Prompt 迭代与教学评分，F 整理展示材料。

## 目录与案例分工

| 路径 | 用途 |
|---|---|
| [cases/dev/dev-cases.json](cases/dev/dev-cases.json) | 20 条开发案例，供 D 迭代 V0–V3 题意提取和三级辅导，状态保持 `NOT_EXECUTED` |
| [cases/regression/frozen-regression-60.json](cases/regression/frozen-regression-60.json) | 60 条冻结回归定义及断言。其中 `inModelEvalSubset=true` 的 16 条固定用于评分，冻结集不参与调参 |
| [cases/case-template.json](cases/case-template.json) | 案例记录模板。`fixtureRef` 使用样本源码的仓库相对路径，无直接对应样本时为 null。`automatedTestRef` 指向相关测试，实际结论须有独立运行记录 |
| [rubric/](rubric/README.md) | D 提供的 16 条冻结子集四维量表（`rubric_16_frozen.md`）、评分参照（`frozen_subset_16_reference.md`）与 48 份待评分模板（`model_scoring_template_48.json`） |
| [fixtures/java/](fixtures/java/manifest.json) | B 与 E 共用的 25 份单文件样本，含 7 份 Main、9 份反例与参考解、4 份算法案例、5 份 JDI 回放样本 |
| [backend/.../EvaluationContractRegressionTest.java](../backend/src/test/java/cn/edu/smartcoding/backend/EvaluationContractRegressionTest.java) | E 后端契约测试，使用独立 H2 库和本机 HTTP 桩核对版本、判题、错题、反例、辅导和档案隔离 |
| [backend/.../ProblemImportAndFixesRegressionTest.java](../backend/src/test/java/cn/edu/smartcoding/backend/ProblemImportAndFixesRegressionTest.java) | E 复验与题包测试，核对 `E-01`/`E-02`/`E-06` 修复、无证据对照模式、真实 `import-problems.sql` 防泄露，以及 `P001`–`P030` 全量 30 题 172 条用例实编批跑 |
| [runner-java/.../RunnerContractBoundaryTest.java](../runner-java/src/test/java/cn/edu/smartcoding/runner/RunnerContractBoundaryTest.java) | E 执行器契约测试，通过随机端口 HTTP 请求核对四条内部路由、错误响应、请求编号和 4 MiB 上限 |
| `scripts/` | 案例、样本、评分模板与文档校验（`validate_evaluation.py`），30 题题库契约与实编巡检（`audit_problem_bank.py`、`check_release_cases.py`），60 条冻结回归端到端执行（`run_frozen_regression.py`），16×3 模型对照采集（`run_model_eval.py`），以及四口径统计汇总（`summarize_results.py`） |
| [E-handoff.md](E-handoff.md) | E 部分跨模块交接文档（问题优先速查表、分成员待修清单、实测基线与一键复现命令） |
| [defects.md](defects.md) | 源码缺陷、跨模块契约差异和复验状态 |
| [results/](results/README.md) | 本地原始记录与脱敏汇总，生成文件默认由 Git 忽略 |

每份 Java 样本独立编译到单独的临时目录，使用 JDK 21 的 `javac -g -proc:none`。仅 `main/compile-error/Main.java` 预期编译失败。按清单的 `entrySpec` 和 `sampleInput` 调用，`expectedOutcome` 与 `expectedNote` 描述该输入的预期执行结果、比较结论或回放核对点。资源限制样本只在启用限额的执行器中运行。

## 运行

在仓库根目录使用 Python 3 标准库执行。

```powershell
# 1. 校验 20 开发 / 60 回归 / 16 子集 / 25 份 Java 样本 / 48 份评分模板与 docs/api.md
python evaluation/scripts/validate_evaluation.py --strict-docs

# 2. 全量巡检 problem-bank/ 30 题 API 契约并用 JDK 21 真实编译执行全部固定用例（加 --strict 作门禁）
python evaluation/scripts/audit_problem_bank.py --compile-and-run

# 3. 校验 60 条冻结回归映射并执行本机非 Docker 端到端回归（生成 evaluation/results/frozen-regression-results.json）
python evaluation/scripts/run_frozen_regression.py --dry-run
python evaluation/scripts/run_frozen_regression.py --run --batch-id batch-20261230-e

# 4. 离线校验 16 条模型对照场景与提问隔离性
python evaluation/scripts/run_model_eval.py --dry-run

# 5. 汇总工程单测与各独立评测记录
python evaluation/scripts/summarize_results.py --regression-results evaluation/results/frozen-regression-results.json --model-results evaluation/rubric/model_scoring_template_48.json --output-dir evaluation/results
```

按三组冻结配置执行真实模型对照采集时（每组须按 `docs/A-后端交接.md` 切换 `MODEL_PROMPT_VERSION` 与 `MODEL_EVIDENCE_ENABLED` 并重启后端）：

```powershell
# 分别在对应配置启动后端后采集三组原始输出
python evaluation/scripts/run_model_eval.py --run --config BASELINE_PROMPT --batch-id batch-01
python evaluation/scripts/run_model_eval.py --run --config IMPROVED_PROMPT --batch-id batch-01
python evaluation/scripts/run_model_eval.py --run --config IMPROVED_PROMPT_WITH_EVIDENCE --batch-id batch-01

# 合并三组采集结果为待 D 人工打分的 48 份评分表（不预填分数）
python evaluation/scripts/run_model_eval.py --merge-template evaluation/results/model-eval/batch-01
```

校验脚本检查案例引用、样本清单、源码 UTF-8 LF SHA-256、48 份评分模板结构，并与 API 的三份提交示例交叉核对。案例、样本、模板或哈希错误返回非零；追加 `--strict-docs` 可让文档问题也返回非零。

汇总默认写入 `evaluation/results/summary.json` 与 `summary.md`。脚本读取已有报告和显式传入的运行记录，不启动 Maven、执行器或模型。

## 四类统计口径

1. **工程单测与协议测试**。逐项读取 `backend`、`runner-java` 下 `target/surefire-reports/TEST-*.xml` 的 `testcase`。通过率为通过数除以已执行数，跳过项单列。
2. **冻结功能回归**。精选 16、自定义 20、自由代码 8、反例与回放 8、异常与权限 8。只以已执行的 `PASSED + FAILED` 为分母，按组和整体统计。
3. **教学评分**。精选 6、自定义 6、自由代码 4，分别比较基础提示、改进 Prompt、改进 Prompt 加执行证据，共 48 份。按配置报告四项均分和已评分数，未定义及格线，`passRate` 保持 null。
4. **反例与回放专项**。按策略统计合法且同类失败确认至少两次的错误程序检出率，另列规模变化和耗时。回放一致率按真实核对点计算。两项均独立于冻结回归。

无执行记录时已执行数为 0，通过率为 null。回归和评分分别显示未执行 60 条、48 份。专项样本量以传入清单为准，缺少清单时总数和未执行数为 null。

## 可选结果输入

各参数接收一个 UTF-8 JSON 数组文件。每行一个对象，`status` 为 `NOT_EXECUTED`、`SKIPPED`、`BLOCKED` 时不计入已执行数，`DEFERRED` 或 `deferred=true` 的后置项排除。每次汇总选取同一批次，重复的已执行记录会报错。

| 参数 | 已执行记录的字段 |
|---|---|
| `--regression-results` | 冻结 `caseId`，`status` 为 `PASSED` 或 `FAILED` |
| `--model-results` | 子集 `caseId`、冻结定义中 `modelEvalConfigs` 的一个 `config`、`status=SCORED`。对象 `scores` 含 `diagnosis`、`evidence`、`hintAppropriateness`、`nextAction` 四项同量表非负评分 |
| `--counterexample-results` | `status=COMPLETED`、`problemId`、`programId`、`strategy`（`FIXED_BOUNDARY`、`RANDOM`、`CONSTRAINED_SHRINK`）、固定十进制字符串 `seed`、`budgetMs`、`durationMs`、布尔值 `found`。找到时附 `validInput`、`sameFailure`、`confirmations`，约束缩减检出时再附 `beforeSize`、`afterSize` |
| `--trace-results` | `status=CHECKED`、唯一 `checkId`、布尔值 `matched`、`kind`（`SOURCE_LINE`、`VARIABLE`、`ARRAY`、`STACK_FRAME`、`RETURN`、`EXCEPTION`、`TRUNCATION`、`UNSUPPORTED`） |

原始记录按场景保留来源、题意与测试版本、代码哈希、输入、期望来源、实际输出、耗时、模型与 Prompt 版本、证据编号和评分依据。汇总只输出统计值与冻结失败编号。
