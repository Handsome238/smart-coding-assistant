# E 部分测试与联调交接文档

> 以下为原交接时的记录。后续已接入执行器、回放与反例策略，修正提示词路径、题库和导入。当前范围见[实现说明](../docs/implementation-status.md)。Docker 实机验证、题目人工审核和教学评分仍需分别完成。

- **负责模块**：E（接口测试、功能回归与统计）· 负责人：刘毅（学号 `2024611096`，GitHub：[orangejuice105](https://github.com/orangejuice105)）
- **仓库与基线**：[Handsome238/smart-coding-assistant](https://github.com/Handsome238/smart-coding-assistant) · `origin/main` `67200d7` · 2026-12-26
- **核心结论**：**A（后端 137/137）与 C（前端 86/86，`E-18` 已独立复验闭环）均已就绪**，30 题参考解实编 **30/30、172/172 用例全通**；但受下方 **B / D / F 剩余阻塞项** 影响，**60 条冻结端到端回归（0/60）** 与 **48 份真实模型教学评分（0/48）** 仍未执行。

---

## 1. 当前优先问题清单（先看这里）

> 完整行号与实测依据见 [defects.md](defects.md)（已闭环 **10 项**：`E-01`–`E-07`、`E-11`、`E-16`、`E-18`；当前待修 **8 项**：`E-08`–`E-10`、`E-12`–`E-15`、`E-17`）。

| 优先级 | 责任人 | 编号 | 核心问题（会直接卡住联调/报错） | 怎么改 + 改完怎么验 |
| :---: | :---: | :--- | :--- | :--- |
| **P0** | **B** | `E-09` | **实测进展（`224a536`）**：JDK 21 实编确认已修好 `diagnostics[]` 脱敏、`OUTPUT_LIMIT` 与 `PUBLIC`/`HIDDEN` 脱敏。<br>**但直连后端仍必炸（实测 7 处）**：<br>① 只认 `source`/`sources`，不认 [JobFactory.java](../backend/src/main/java/cn/edu/smartcoding/backend/runner/JobFactory.java#L44) 发的 `sourceCode`（实测报 `400`）；<br>② `codeHash` 拼了 `name+'\0'+content+'\0'`，与后端 [CodeService.java](../backend/src/main/java/cn/edu/smartcoding/backend/submission/CodeService.java#L34) 纯源码 SHA-256 冲突（实测报 `409`）；<br>③ 缺 [RunnerClient.java](../backend/src/main/java/cn/edu/smartcoding/backend/runner/RunnerClient.java#L74-L102) 强验的外层 `{"code":"OK","data":{...}}` / 顶层 `code` 错误包，422 码名写成了 `CAPABILITY_UNSUPPORTED`（应为 `CAPABILITY_UNAVAILABLE`）；<br>④ `resourceProfile`（应接字符串）、`deadlineAt`（应接 ISO 字符串）、`comparator`（应接对象）类型冲突；<br>⑤ 轮询缺回显 `CONTEXT` + `taskId` + `submissionId` + `runnerVersion` + `toolStatus:"SUCCESS"` + `cleanupState:"CLEANED"`；<br>⑥ 仍在 `sandbox-standalone/` 未接进 `runner-java/`，缺 Bearer 鉴权、`/cancel`、JDI（`TRACE`）与反例搜索；<br>⑦ 自带 `samples/sample_test.json` 仍留 `CURATED`/`PERSONAL`，跑自身样本会报 `400`。 | 逐条对齐左侧 ①–⑤ 协议并迁入 `runner-java/`（先用 [fixtures/java/](fixtures/java/manifest.json) 跑通 `normal-square/Main.java`，保持 `RunnerContractBoundaryTest` 通过），同步更新 `sample_test.json`/`results.txt`，再补反例与 JDI。（另建议推送前用 `git pull --rebase origin main` 避免 merge commit。） |
| **P0** | **D** | `E-08` | 后端 [SpringModelGateway.java](../backend/src/main/java/cn/edu/smartcoding/backend/tutor/SpringModelGateway.java#L55-L66) 只读 `prompts/extraction/v{0..3}.md` 与 `prompts/tutor/v{0..3}.md`，D 放在了 `prompts/V1..V3/`，切版本必抛 `IOException`；且顶部混有 `## 版本信息` 草稿头，会被整段发进 `SystemMessage`。 | 把定稿 `v1`–`v3` 的**纯提示词正文**放进 `prompts/extraction/v*.md` 和 `prompts/tutor/v*.md`（去掉顶部版本状态头），收口重复的迭代记录目录。 |
| **P0** | **D** | `E-12`<br>`E-13`<br>`E-14` | `problem-bank/` 有 **8 题契约报错**：<br>• `P013` 用了非法 `returnType="double"`（后端白名单拒绝）；<br>• `P007`/`P017`/`P018`/`P026` 共 20 条 `long` 期望写成了 JSON 数字而非十进制字符串；<br>• `P007_数组元素求和`–`P010_数组最小值` 4 个目录带中文后缀。 | 改 `P013` 为整数题或换题；4 题 `long` 期望改十进制字符串；4 个目录改名 `P007`–`P010`。<br>自检：`python evaluation/scripts/audit_problem_bank.py --compile-and-run --strict` 退出码归 **0**。 |
| **P0** | **F** | `E-17` | **必炸 Bug**：[prepare_problem_import.py](../scripts/prepare_problem_import.py#L80-L83) 把 `long`/`long[]` 生成为 `{"type":"integer"}`，而后端 [ExerciseDefinitionValidator.java](../backend/src/main/java/cn/edu/smartcoding/backend/exercise/ExerciseDefinitionValidator.java#L117-L138) 强制要求 `{"type":"string","pattern":"^-?(0|[1-9][0-9]*)$"}`，导任何 `long` 题后端读表必炸；另 L370 硬编码仅扫 `P001`–`P006`、L179 模板缺 `public`、缺用例类型校验。 | 修 `long`/`long[]` Schema、补用例类型校验和 `public class Solution`、扩为支持 30 题，等 D 修完 `E-12`–`E-14` 后重生成全量 `import-problems.sql`。 |
| **P1** | **D、F** | `E-10`<br>`E-15` | `P002` 与 `P012` 重题；`P011`–`P030` 均为占位约束且缺核心/进阶算法（滑窗、哈希、DFS/BFS、0/1 背包、回溯）；30 题全 `DRAFT` 且未配 2–3 道反例题的 `strategySet`/`oracle` 与 `strictlyIncreasing`/`equalLength`。 | 替换重题 `P012` 与 `P013`，补精确约束与核心/进阶题，与 A 对齐 2–3 道反例题的发布配置。 |
| **已就绪** | **A** | `E-01`–`E-07` | 首轮 7 项已全部闭环并通过 E 端到端回归，后端 137/137 全绿，当前无阻断 Bug。 | 待 B/D/F 就位后联调真实执行器、反例 Bean 与真实模型烟测。 |
| **已就绪** | **C** | `E-18` | `b67e47b` 已修复提取任务刷新找回与 `suggestionId` 采纳。E 已独立复验通过：前端 `E-18` 6/6、全量 **86/86**、`vite build` 绿灯，真实后端 JAR + Mock 模型 5 步端到端全通（`MODEL_SUGGESTED`/`USER`/`null` 与 `v1` 不可变均验证无误）。 | 待 B 接通 `runner-java/` 后联调真实运行、反例与回放界面。 |

> **评分模板提醒（D）**：48 份评分表已去重收口至唯一真源 [evaluation/rubric/](rubric/README.md)，不要再新建重复模板；待 E 跑完 16×3 采集后按 [rubric_16_frozen.md](rubric/rubric_16_frozen.md) 填写分数。

---

## 2. E 已交付资产与当前实测基线

E 全部改动限定在 `evaluation/`、`backend/src/test/`、`runner-java/src/test/`，未改任何业务生产代码。

### 2.1 可直接复用的 E 资产

| 资产 | 位置 | 用途 |
| :--- | :--- | :--- |
| 案例集与评分真源 | [dev-cases.json](cases/dev/dev-cases.json)（20 条）<br>[frozen-regression-60.json](cases/regression/frozen-regression-60.json)（60 条，含 16 模型子集）<br>[rubric/](rubric/README.md)（48 份模板与量表） | D 做 Prompt 迭代与 16×3 评分；E 做冻结端到端回归（44 条已关联 JUnit，18 条关联样本） |
| 25 份 Java 样本库 | [fixtures/java/manifest.json](fixtures/java/manifest.json) | B 与 E 共用：7 份 `main`（含限额/异常）、9 份 `counterexample`、4 份 `cases`、5 份 `trace`（含防 `toString()` 样本） |
| E 新增 16 项回归测试 | [EvaluationContractRegressionTest.java](../backend/src/test/java/cn/edu/smartcoding/backend/EvaluationContractRegressionTest.java)（6）<br>[ProblemImportAndFixesRegressionTest.java](../backend/src/test/java/cn/edu/smartcoding/backend/ProblemImportAndFixesRegressionTest.java)（7）<br>[RunnerContractBoundaryTest.java](../runner-java/src/test/java/cn/edu/smartcoding/runner/RunnerContractBoundaryTest.java)（3） | 覆盖主案例状态机、精选约束与防泄露、`E-01`/`E-02`/`E-06` 复验、无证据对照、`P001`–`P030` 30 题 172 用例实编、执行器 4 MiB 与路由边界 |
| 4 个零依赖 Python 脚本 | [validate_evaluation.py](scripts/validate_evaluation.py) · [audit_problem_bank.py](scripts/audit_problem_bank.py)<br>[run_model_eval.py](scripts/run_model_eval.py) · [summarize_results.py](scripts/summarize_results.py) | 文档与案例严检、30 题契约与实编门禁、16×3 模型对照采集、四口径独立汇总（本地输出至 [results/](results/README.md)，默认 Git 忽略） |

### 2.2 当前实测数据（2026-12-26，基于 `67200d7`，诚实口径）

| 指标 | 结果 | 备注 |
| :--- | :--- | :--- |
| Java 双模块测试（`mvnw verify`） | **149 / 149 通过** | `backend` 137/137、`runner-java` 12/12；CI [Run #51625212992](https://github.com/Handsome238/smart-coding-assistant/actions/runs/51625212992) 双绿 |
| 前端单测与生产构建 | **86 / 86 通过**，`vite build` 绿灯 | 10 个测试文件全绿（含 `E-18` 6/6）；真实后端 + Mock 模型 5 步联调已实测通过 |
| 文档与评测严检（`--strict-docs`） | **通过（退出码 0）** | 20 开发 / 60 回归 / 16 子集 / 79 API JSON / 3 源码哈希 / 25 样本 / 48 模板 |
| 30 题题库实编与契约巡检 | **30/30 编译、172/172 用例通过；22/30 契约合规** | 8 题报错对应 `E-12`–`E-14`（`--strict` 返回退出码 1） |
| 冻结端到端回归 / 真实模型评分 / 沙箱专项 | **0/60 · 0/48 · 0**（诚实未执行） | 不与工程单测混算，待 P0 阻塞解除后执行 |

> 历史已推送提交：第一轮 `e469322`、`f6a8b32`、`b0cf538`（[Run #49281166100](https://github.com/Handsome238/smart-coding-assistant/actions/runs/49281166100)）；第二轮 `5d95f00`、`d87f713`、`edab7ff`（[Run #50639841100](https://github.com/Handsome238/smart-coding-assistant/actions/runs/50639841100)）；第三轮 `6961102`、`28425a9`、`70cb95a`（[Run #51292859766](https://github.com/Handsome238/smart-coding-assistant/actions/runs/51292859766)）及本轮 `E-18` 闭环与 `E-09` 实测对账更新。

---

## 3. 一键复现与终轮验收触发条件

### 3.1 常用自检命令（仓库根目录，需 JDK 21 + Python 3）

```powershell
# 1. 案例、样本、48 份模板与 docs/api.md 严格校验
python evaluation/scripts/validate_evaluation.py --strict-docs

# 2. D/F 改完题库后必跑：30 题契约 + JDK 21 全量实编门禁（返回 0 即通过）
python evaluation/scripts/audit_problem_bank.py --compile-and-run --strict

# 3. 运行 Java 全部 149 项单测与契约回归
$env:JAVA_HOME = '<JDK 21 目录>'; .\mvnw.cmd --batch-mode verify

# 4. 运行前端全部 86 项单测与构建
Push-Location frontend; npm.cmd test; npm.cmd run build; Pop-Location

# 5. 汇总四口径报告到 evaluation/results/summary.json 与 summary.md
python evaluation/scripts/summarize_results.py --model-results evaluation/rubric/model_scoring_template_48.json --output-dir evaluation/results
```

**16×3 真实模型采集**（待 `E-08` 落位且配好 `MODEL_API_KEY` 后，按 [A-后端交接.md](../docs/A-后端交接.md) 切换配置并重启后端分别跑三组）：

```powershell
python evaluation/scripts/run_model_eval.py --run --config BASELINE_PROMPT --batch-id batch-01
python evaluation/scripts/run_model_eval.py --run --config IMPROVED_PROMPT --batch-id batch-01
python evaluation/scripts/run_model_eval.py --run --config IMPROVED_PROMPT_WITH_EVIDENCE --batch-id batch-01
python evaluation/scripts/run_model_eval.py --merge-template evaluation/results/model-eval/batch-01
```

### 3.2 达到以下条件立刻通知 E 跑终轮
1. **B 解决 `E-09`**（对齐 6 项协议并接通 `runner-java/` 真实执行/反例/JDI）→ E 跑 60 条冻结回归与反例/回放专项。
2. **D 解决 `E-08` + 配好模型 API Key** → E 采集 48 份真实模型输出交 D 评分并汇总均分。
3. **D & F 解决 `E-12`–`E-14`、`E-17` 并重生成全量 SQL** → E 复跑 30 题严格门禁与全量防泄露导入测试。
