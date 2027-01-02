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

# 3. 检查冻结清单，运行脚本单测，再用 JDK 21 打包并运行
python -B -X utf8 evaluation/scripts/run_frozen_regression.py --dry-run
python -B -X utf8 evaluation/scripts/test_frozen_regression.py
.\mvnw.cmd verify
python -B -X utf8 evaluation/scripts/run_frozen_regression.py --run

# 4. 离线校验 16 条模型对照场景与提问隔离性
python evaluation/scripts/run_model_eval.py --dry-run

# 5. 汇总工程单测与各独立评测记录
python evaluation/scripts/summarize_results.py --regression-results evaluation/results/frozen-regression-results.json --model-results evaluation/rubric/model_scoring_template_48.json --output-dir evaluation/results
```

### 运行 60 条冻结回归

入口脚本负责启动临时服务、加载 H2 样例并生成结果。[frozen_cases.py](scripts/frozen_cases.py) 包含新增的 38 个场景。请在仓库根目录使用 Python 3.10 及以上版本和 JDK 21。Linux 下打包用 `./mvnw verify`。构建或更新执行器 JAR 后需重建镜像。

```powershell
# 明确只跑本机离线检查
python -B -X utf8 evaluation/scripts/run_frozen_regression.py --run --no-docker

# Linux 容器模式，使用本地 Docker 引擎
docker build -t smart-coding-jdk:21 runner-java
python -B -X utf8 evaluation/scripts/run_frozen_regression.py --run --docker

# 已配置模型且允许产生调用费用时，执行全部场景
python -B -X utf8 evaluation/scripts/run_frozen_regression.py --run --docker --live-model
```

| 启用的依赖 | 可完整执行 | 其余案例 |
| --- | ---: | --- |
| 仅本机服务 | 22 | 38 条阻塞，其中 CUS-09 可检查建议来源继承 |
| 本机服务和 Docker | 43 | 17 条等待模型，其中 15 条可检查前置流程 |
| 本机服务和真实模型 | 25 | 35 条等待 Docker |
| 本机服务、Docker 和真实模型 | 60 | 以实际断言为准 |

- `--run` 自动检查 Docker 引擎及本地镜像。指定 `--docker` 时缺少依赖会立即报错。GitHub Actions 使用此选项，禁止调用外部模型。脚本只在本机回环地址启动服务，数据库和样例均为临时数据，公共题库保持原样。
- 仅 `--live-model` 会读取环境变量 `MODEL_BASE_URL`、`MODEL_NAME`、`MODEL_API_KEY` 调用真实模型。请使用可信的模型端点。模型接收固定题面、样例代码和本次公开证据。真实回复检查会核对提示等级、证据编号、关键内容和禁止结论。文字匹配可能受措辞影响，教学质量评分仍使用独立量表。
- 35 条需要容器，17 条需要模型，两类重叠 14 条。CUR-16 同时检查可重复触发的二次补测拒绝和真实模型补测。CUS-09 离线使用固定提取建议检查来源继承。这些固定响应不会替代在线断言。CUR-03、CT-02、CUS-19、SEC-01 在回环转发层分别模拟套件中断、预算不足、执行器拒绝和取消顺序。SEC-04 使用临时库中的失败证据检查拒绝逻辑。
- 默认结果在 `evaluation/results/frozen-regression-results.json`。重复运行会覆盖同一路径，可用 `--output` 分批保存并指定 `--batch-id`。缺依赖时保留 `BLOCKED` 和原因，已完成前置断言的案例另有 `prerequisiteChecks=PASSED`。任何已执行的断言出错均为 `FAILED`，进程退出码为 1。只有阻塞时退出码为 0，完整验收需核对 60 条均为 `PASSED`。

### 固定 Java 样本专项

使用 JDK 21，先构建 runner-java 的可执行 JAR，再运行以下命令。每次使用新的输出目录。

    .\mvnw.cmd -pl runner-java -am package
    python evaluation/scripts/run_specialized.py --output-dir evaluation/results/local-jdk
    python evaluation/scripts/summarize_results.py --trace-results evaluation/results/local-jdk/trace.json --counterexample-results evaluation/results/local-jdk/search.json

专项脚本只运行内置校验值覆盖的固定 Java 样本。回放调用项目的 JDI 实现，反例实验在本机用固定种子和预算比较三种候选生成策略。每个检出的输入都再次用参考解和错误程序执行两次。实验数据仅覆盖这些样本和此次参数，生产 API 的回放传输、运行隔离、候选策略和预算仍由冻结端到端回归验证。

### 模型对照采集

模型子集使用二分查找、背包和最大值三道冻结题。可以导出含这些题目的迁移脚本，配合本机临时 H2 库启动后端。请仅在独立评测库运行此迁移。

    python evaluation/scripts/run_frozen_regression.py --write-fixtures .local/model-eval-fixtures
    $env:SPRING_PROFILES_ACTIVE = 'dev'
    $env:SPRING_DATASOURCE_URL = 'jdbc:h2:mem:model_eval;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1'
    $env:SPRING_FLYWAY_LOCATIONS = 'classpath:db/migration,filesystem:' + (Resolve-Path .local/model-eval-fixtures).Path

按三组冻结配置执行真实模型对照采集时（每组须按 `docs/A-后端交接.md` 切换 `MODEL_PROMPT_VERSION` 与 `MODEL_EVIDENCE_ENABLED` 并重启后端）：

```powershell
# 分别在对应配置启动后端后采集三组原始输出
python evaluation/scripts/run_model_eval.py --config BASELINE_PROMPT --batch-id batch-01
python evaluation/scripts/run_model_eval.py --config IMPROVED_PROMPT --batch-id batch-01
python evaluation/scripts/run_model_eval.py --config IMPROVED_PROMPT_WITH_EVIDENCE --batch-id batch-01

# 合并三组采集结果为待 D 人工打分的 48 份评分表（不预填分数）
python evaluation/scripts/run_model_eval.py --merge-batch evaluation/results/model-eval/batch-01
```

使用 --self-test 在本机验证模拟采集与合并。正式采集使用与冻结案例同名、入口一致的题目。第三组有 14 条需要运行证据，另外两条按设计不运行。脚本会核对提交、版本、任务和输入，证据不足时停止该条辅导。evidenceIds 记录发送给辅导接口的证据，citedEvidenceIds 记录回复实际引用的证据。降级回复保留供排查，不能评分。采集不完整时进程返回非零。请使用独立批次号，合并只创建新文件，所有分数都留空。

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
