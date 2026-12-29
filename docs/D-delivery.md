# 智能编程学习助手 · D 模块（题库内容、Prompt 与教学评价）交付报告

- **负责模块**：D（题库内容、Prompt 与教学评价）
- **负责人**：吴浚逵-2024611030-WJK1918
- **仓库地址**：https://github.com/Handsome238/smart-coding-assistant
- **负责目录**：`problem-bank/`、`prompts/`、`evaluation/`
- **更新日期**：2026-12-29

一句话概述：本次在仓库现有内容上补齐了 D 模块可实际核验的材料：30 题固定用例巡检通过（30/30 题编译、172/172 用例一致），完成 16 条冻结案例 × 3 种配置共 48 份真实模型输出的采集与评分，完成 20 条开发案例 × V0–V3 共 80 份真实输出（其中 64 份有效输出完成评分），并补充了错误类型说明、批次说明和各题验证记录。

---

## 1. 本次完成的工作

| 工作方向 | 本次内容 | 对应位置 |
|---|---|---|
| 题库验证记录 | 更新 P001–P006 验证文档和 P001 README，改写 P027/P028 的用例描述与验证记录，新增错误类型说明 | `problem-bank/` |
| 题库实编巡检 | 运行 `audit_problem_bank.py --compile-and-run --strict`：30/30 题编译通过、172/172 条固定用例一致 | `evaluation/scripts/audit_problem_bank.py` |
| 冻结案例评分 | 运行 16 条 × 3 种配置，共 48 份真实模型输出；逐条填写分数、理由、原始输出路径、reviewer、batchId，状态为 `SCORED` | `evaluation/rubric/model_scoring_template_48.json`、`evaluation/results/model-eval/batch-20261229-d/` |
| 开发案例实测 | 按 DEV-01–DEV-20 跑 V0–V3 共 80 次；填写 20 份 DEV 记录和 80 行评分表 | `prompts/development-cases/`、`prompts/scoring/prompt-comparison-score-sheet.md` |
| 说明文档 | 增加冻结批次说明、开发案例批次说明和 V0–V3 实测对照说明 | `evaluation/rubric/BATCH-20261229-d.md`、`prompts/development-cases/BATCH-20261229.md`、`prompts/iteration-records/REAL-RUN-20261229.md` |

## 2. 题库与验证

### 2.1 30 题巡检结果

在仓库根目录执行：

```text
python evaluation/scripts/audit_problem_bank.py --compile-and-run --strict
```

结果（2026-12-29，JDK 21）：

- API 契约完全合规：30/30 题
- JDK 21 真实编译通过：30/30 题
- 全部固定用例运行通过：30/30 题（172/172 条用例一致）
- 含泛化占位约束：0 题

### 2.2 本次修改的 D 模块文件

- `problem-bank/P001`–`P006/verification.md`：补充仓库级实编巡检结果，更新验证状态；修正 P001 中长度上界 `100000` 与当前 `problem.json` 的 `1000` 不一致。
- `problem-bank/P001/README.md`：去掉“尚未由项目 Runner 批量执行”的过期说明。
- `problem-bank/P027/verification.md`、`problem-bank/P028/verification.md`：按当前参考解和固定用例重写验证记录；修正 P027 上界与 `problem.json`（1000000）不一致。
- `problem-bank/P027/cases.json`、`problem-bank/P028/cases.json`：将“候选测试场景1–4/5”改为实际边界场景描述，未改变输入、期望值和用例数量。
- `problem-bank/error-types.md`：新增已知错误类型说明（基础题与核心/进阶题的错误类型、典型错误、可识别用例和检查状态）。
- `problem-bank/P017`、`P018`、`P026` 的 `cases.json`：将“候选测试场景1–4”改为实际用例描述（混合数组、全奇/全偶、负偶数/负奇数与 0、单元素、阶乘边界等），未改变输入、期望值和用例数量。
- `problem-bank/P017/verification.md`、`P018/verification.md`、`P026/verification.md`：按参考解和固定用例重写验证记录，补充算法说明、固定用例表、实编巡检结果和已知错误类型链接。
- 说明：P017/P018/P026 此前被其他成员小改过（期望值类型或难度字段），本次已按用户授权补齐占位用例描述和验证记录；30 题目前全部保持 `DRAFT`，正式发布仍需人工审核。

## 3. 冻结子集 16×3 教学评分

### 3.1 采集条件

- 模型：`deepseek-flash`（DeepSeek 兼容接口）
- 配置：`BASELINE_PROMPT`（v0，无证据）、`IMPROVED_PROMPT`（v3，无证据）、`IMPROVED_PROMPT_WITH_EVIDENCE`（v3，开启证据）
- 原始输出：`evaluation/results/model-eval/batch-20261229-d/`（48 份，`status=COLLECTED`、`deliveryMode=MODEL`）
- 限制：本机没有 Docker，`RUNNER_ENABLED=false`，第三组配置实际未取得运行证据（`evidenceRefs` 为空）；本次结果反映无运行证据条件下的教学回复质量，启用执行器后应重跑第三组。
- 精选案例使用 `binary-search-01`、`knapsack-01`、`array-max-01` 三个测试题库编号；仓库业务题库当前使用 `P001`–`P030`，因此只在本地临时 H2 数据库按 `docs/api.md` 和 `evaluation/fixtures/java` 补齐测试编号，未修改仓库题目文件。

### 3.2 评分结果

`evaluation/rubric/model_scoring_template_48.json` 已全部填写（48/48 `SCORED`，含四项分数、逐项理由、`rawOutputRef`、`reviewer`、`batchId`）。

| 配置 | 诊断正确 | 证据对应 | 提示适量 | 下一步可执行 |
|---|---:|---:|---:|---:|
| `BASELINE_PROMPT` | 3.875 | 3.000 | 3.8125 | 3.500 |
| `IMPROVED_PROMPT` | 3.875 | 3.1875 | 3.9375 | 3.500 |
| `IMPROVED_PROMPT_WITH_EVIDENCE` | 3.9375 | 3.750 | 4.000 | 3.500 |

评分按 `evaluation/rubric/rubric_16_frozen.md` 执行；评分由 ZCode/DeepSeek 辅助初评，逐条理由可追溯到原始输出，提交前应由 D 本人复核。

## 4. 开发案例 DEV-01–DEV-20 实测

- 按 `evaluation/cases/dev/dev-cases.json` 构造 20 条案例，分别使用 V0、V1、V2、V3 运行，共 80 次；原始输出位于 `prompts/development-cases/raw-outputs/v0`–`v3`。
- 取得有效输出 64 份（`MODEL` 59 份、`FACT_FALLBACK` 5 份），`MODEL_OUTPUT_INVALID` 失败 16 份（DEV-01–DEV-04 的四个版本）。
- 已填写 `prompts/development-cases/DEV01.md`–`DEV20.md` 与 `prompts/scoring/prompt-comparison-score-sheet.md`（80 行记录，失败项不填猜测分数）。
- 有效输出评分汇总：V0 均分 13.75，V1 13.56，V2 14.06，V3 14.12（满分 16）。

主要问题：

1. DEV-01–DEV-04 提取任务四版本均因 `MODEL_OUTPUT_INVALID` 失败。DEV-01 直接复现显示 V0/V2 的 `fieldSources` 把标题作为 `USER_TEXT` 引文（后端仅校验 `rawStatement`），V1/V3 将 `entrySpec.methodName` 留空等待确认（后端要求完整入口）。需与后端校验及运行版提示词负责人协调。
2. DEV-06 四版本、DEV-07 的 V1 返回 `FACT_FALLBACK`，说明结构校验仍不稳定。
3. 本地无 Docker，依赖运行证据的案例（如 DEV-06、DEV-13、DEV-16、DEV-20）只验证了静态辅导，未取得 `evidenceRefs`。
4. 模型已知错误：DEV-15 V2 把 n=3 返回值误推为 2（应为 4）；DEV-19 V1 错误认为空数组时循环不进入。

## 5. 交付物与剩余事项

已补齐/完成的材料：

- 题库验证记录、P027/P028 用例描述、错误类型说明；
- 48 份冻结子集真实模型输出及 48 条评分记录；
- 20 条 DEV 案例真实运行记录与 80 行评分表；
- 批次说明与 V0–V3 实测对照说明；
- 本报告。

仍需完成的事项：

1. 在具备 Docker 的环境启用执行器后，重跑 16×3 第三配置和依赖运行证据的 DEV 案例，补 `evidenceRefs` 与运行事实。
2. 解决提取任务 `MODEL_OUTPUT_INVALID` 与 `FACT_FALLBACK` 的结构校验问题后，重跑 DEV-01–DEV-04 和 DEV-06。
3. 人工审核 30 道题（当前均为 `DRAFT`），审核后更新 `publicationStatus`、生成正式导入 SQL，并同步 P001/P004 反例配置。
4. P017/P018/P026 的占位用例描述和验证说明已补齐；若后续继续完善边界用例（空数组、int 边界、中间值等），需递增 `testVersion` 并保留旧版本。
5. 由 D 本人复核本次 AI 辅助初评的分数与理由，并在最终报告中登记 AI 使用说明。
