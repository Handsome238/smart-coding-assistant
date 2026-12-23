# 智能编程学习助手 · E 部分测试与评测交接文档

- **负责模块**：E（接口测试、功能回归与统计）
- **负责人**：刘毅（学号：`2024611096`，GitHub：[orangejuice105](https://github.com/orangejuice105)）
- **仓库地址**：[Handsome238/smart-coding-assistant](https://github.com/Handsome238/smart-coding-assistant)
- **同步基线**：`origin/main` `a828476`（含本轮实现提交 `6961102`，随本交接文档一并合入 `main`）
- **交接日期**：2026-12-23
- **边界声明**：E 的全部改动严格限定在 `evaluation/`、`backend/src/test/`、`runner-java/src/test/`，未修改任何业务生产代码（`src/main`、`frontend/src`、`problem-bank/`、`prompts/`、`docs/`、`scripts/`）；未实际执行的 60 条冻结端到端回归、48 份真实模型教学评分与真实沙箱专项均诚实保持未执行状态，不虚报通过率。

---

## 1. 交付进度与提交记录总览

E 已完成三轮迭代，全部测试、巡检脚本、回归用例与本交接文档均同步合入 `main` 主干。前两轮已全部通过 GitHub Actions `java` + `frontend` 双绿流水线，第三轮已在本地完成全量回归与严检并同步推送。

### 1.1 各轮提交记录

| 轮次 | Commit | 提交说明 | 验证记录 |
| :---: | :--- | :--- | :--- |
| 第一轮 | `e469322` | `test(evaluation): 新增 25 份 Java 执行、反例与回放样本及清单` | [CI Run #49281166100](https://github.com/Handsome238/smart-coding-assistant/actions/runs/49281166100)<br>`java` 44s / `frontend` 17s 双绿 |
| 第一轮 | `f6a8b32` | `test(contract): 补充后端与执行器契约回归测试` | 同上 |
| 第一轮 | `b0cf538` | `test(evaluation): 建立开发与冻结回归案例集、校验统计脚本及缺陷清单` | 同上 |
| 第二轮 | `5d95f00` | `test(evaluation): 归位评分文件包至 evaluation/rubric 并接入自动校验` | [CI Run #50639841100](https://github.com/Handsome238/smart-coding-assistant/actions/runs/50639841100)<br>`java` 46s / `frontend` 19s 双绿 |
| 第二轮 | `d87f713` | `test(contract): 复验 E-01/E-02/E-06 修复并验证 P001-P006 导入与参考解` | 同上 |
| 第二轮 | `edab7ff` | `test(evaluation): 新增 16x3 模型对照采集脚本并更新缺陷清单与说明` | 同上 |
| 第三轮 | `6961102` | `test(evaluation): 新增 30 题全量实编巡检与回归并收口重复评分模板` | 本地 JDK 21 `149/149`、前端 `80/80`、严格校验与 30 题实编全通过，同步推 `main` 过 CI |
| 第三轮 | 本次文档提交 | `docs(evaluation): 新增 E 部分测试与评测交接文档并更新索引` | 同上（随 `6961102` 一并合入 `main`） |

### 1.2 第三轮核心变更明细（`6961102` 与本交接文档提交）

| 状态 | 文件 | 变更内容 |
| :---: | :--- | :--- |
| 新增 | [audit_problem_bank.py](scripts/audit_problem_bank.py) | 全量 30 题题库 API 契约检查 + JDK 21 真实编译执行脚本（支持 `--compile-and-run`、`--java-home`、`--report-json`、`--strict`） |
| 修改 | [ProblemImportAndFixesRegressionTest.java](../backend/src/test/java/cn/edu/smartcoding/backend/ProblemImportAndFixesRegressionTest.java) | 新增第 7 项测试 `allThirtyProblemBankSolutionsCompileAndPassAllFixedCases`，以 JDK 21 真实编译执行 `P001`–`P030` 全部 30 题 172 条固定用例 |
| 删除 | `evaluation/simulation/README.md`<br>`evaluation/simulation/model-scoring-48-not-executed.json` | 清除与 `evaluation/rubric/model_scoring_template_48.json` 逐字节重复的 48 份模板副本，消除双份并存风险 |
| 修改 | [rubric/README.md](rubric/README.md) | 合并原 `evaluation/simulation/` 的“模拟演练另存并标注 `SIMULATED`、严禁混入正式 48 条”边界约束 |
| 修改 | [defects.md](defects.md) | 基线更新至 `a828476`，补充 `E-12`–`E-16` 巡检与收口记录 |
| 修改 | [README.md](README.md) | 补充 `audit_problem_bank.py` 命令说明、最新 30 题全量回归描述及本交接文档入口 |
| 新增 | [E-handoff.md](E-handoff.md) | 本文档：汇总三轮交付资产、实测基线、`E-01`–`E-16` 缺陷状态、分成员交接指引与一键复现命令 |

---

## 2. E 核心交付资产清单

### 2.1 案例集与评分真源（`evaluation/cases/`、`evaluation/rubric/`）

| 路径 | 规模与结构 | 用途与当前状态 |
| :--- | :--- | :--- |
| [dev-cases.json](cases/dev/dev-cases.json) | **20 条**（`DEV-01`–`DEV-20`），7 条绑定 `fixtureRef` | 供 D 进行 `V0–V3` 题意提取与三级辅导迭代；状态保持 `NOT_EXECUTED` |
| [frozen-regression-60.json](cases/regression/frozen-regression-60.json) | **60 条**冻结回归：`CURATED` 16、`CUSTOM` 20、`FREE_CODE` 8、`COUNTEREXAMPLE_AND_TRACE` 8、`EXCEPTION_AND_AUTH` 8 | 固定 **16 条** `inModelEvalSubset=true`（`CURATED` 6 + `CUSTOM` 6 + `FREE_CODE` 4）用于 3 配置 × 16 = 48 份教学评分；已有 **44 条**关联 JUnit 方法、**18 条**关联 Java 样本 |
| [rubric/](rubric/README.md) | 4 个文件：`README.md`、`rubric_16_frozen.md`、`frozen_subset_16_reference.md`、`model_scoring_template_48.json` | 48 份模型教学评分**唯一真源**（四维 0–4 分：`diagnosis`、`evidence`、`hintAppropriateness`、`nextAction`，当前 48/48 均为 `NOT_EXECUTED`） |

### 2.2 纯 Java 测试样本库（`evaluation/fixtures/java/`）

登记于 [manifest.json](fixtures/java/manifest.json)，共 **25 份**单文件样本（UTF-8 无 BOM、LF 换行、全部附 SHA-256 校验，仅依赖 JDK 标准库）：

| 类别 | 数量 | 覆盖场景 |
| :--- | :---: | :--- |
| `MAIN`（`main/`） | 7 | 正常平方（与 `docs/api.md` `s-free-101` 同源）、UTF-8 与 CRLF/LF 回显、`COMPILE_ERROR`、`RUNTIME_ERROR`、`TIME_LIMIT`、`MEMORY_LIMIT`、`OUTPUT_LIMIT` |
| `COUNTEREXAMPLE`（`counterexample/`） | 9 | `binary-search-01`（参考解 + `left=mid` 死循环与 `s-101` 同源 + `left<right` 漏边界 + 未找到错返 `0`）、`array-max-01`（参考解 + 初值 `0` + 漏末元素）、`count-positive-01`（参考解 + 误计 `0`） |
| `CASE`（`cases/`） | 4 | 主案例 `ex-101` 错解（与 `s-custom-101` 同源）与前缀和 `HashMap` 正解；`knapsack-01` 递增错解（返 6）与递减正解（返 3） |
| `TRACE`（`trace/`） | 5 | 基础类型/超 53-bit `long`/一维数组与增强 `for-each`、递归栈帧 `sumTo`、运行中途异常、1000 步 `EVENT_LIMIT` 截断、`HashMap` + 带断言 `toString()` 防 JDI 误调 |

### 2.3 E 新增自动化契约与题库回归测试（共 16 项）

| 测试类 | 项数 | 核心验证范围 |
| :--- | :---: | :--- |
| [EvaluationContractRegressionTest.java](../backend/src/test/java/cn/edu/smartcoding/backend/EvaluationContractRegressionTest.java) | 6 | 1. 主案例 `ex-101` 全状态机（`PASSED_USER_TESTS` → `EXPECTED_MISMATCH` → `OPEN` → `USER_CASES_MATCHED` 不升格 `RESOLVED`）<br>2. 精选 `strictlyIncreasing`、`SAMPLE` 不解错题、`ALL` 才 `RESOLVED` 与隐藏用例脱敏<br>3. 反例前置边界（`409 ORACLE_UNAVAILABLE` / `CAPABILITY_UNSUPPORTED`、命中建 `COUNTEREXAMPLE` 输入、未命中 `INCOMPLETE`）<br>4. `MODEL_SUGGESTED` 防洗白、拒绝 `REVIEWED`、256 KiB 上限与 `NO_COMPARABLE_CASES`<br>5. `EXPLAIN_ONLY` 阻断执行、模型伪造引用/越级 `hintLevel` 降级 `FACT_FALLBACK`、模型 503 隔离<br>6. `CyclicBarrier` 并发 `409`、三项刷新发现查询、非法 `"null"` 拦截与跨档案 `404` |
| [ProblemImportAndFixesRegressionTest.java](../backend/src/test/java/cn/edu/smartcoding/backend/ProblemImportAndFixesRegressionTest.java) | 7 | 1. `E-01` 复验：`found=true` 允许 `BUDGET_REACHED`，编译诊断不伪造反例<br>2. `E-02` 复验：背包 `equalLength` 不等长返 `400 INPUT_INVALID`<br>3. `E-06` 复验：按 `draftRevision` 发现提取任务，勾选确认约束保留 `suggestionId` 与 `MODEL_SUGGESTED`<br>4. 真实执行 F 的 `scripts/generated/import-problems.sql` 导入 H2：仅暴露公开样例，隐藏用例/参考解零泄露，重复导入被拒<br>5. `P001`–`P006` 首批 6 题 58 条用例 JDK 21 实编批跑<br>6. `P001`–`P030` 全量 30 题 172 条用例 JDK 21 实编批跑<br>7. 无证据对照模式（`MODEL_EVIDENCE_ENABLED=false`）排除历史消息与证据并仍返回结构化回复 |
| [RunnerContractBoundaryTest.java](../runner-java/src/test/java/cn/edu/smartcoding/runner/RunnerContractBoundaryTest.java) | 3 | 随机端口真实 HTTP 验证：四条内部路由 `422 CAPABILITY_UNAVAILABLE` + `Cache-Control: no-store`、`X-Request-Id` 回显/替换、4 MiB 压线放行与 `4 MiB + 128B` 返回 `413 PAYLOAD_TOO_LARGE` |

### 2.4 零依赖 Python 自动化工具链（`evaluation/scripts/`）

| 脚本 | 职责 |
| :--- | :--- |
| [validate_evaluation.py](scripts/validate_evaluation.py) | 校验 20 开发 / 60 回归 / 16 子集、25 份 Java 样本与 SHA-256、48 份评分模板结构，以及 [docs/api.md](../docs/api.md) JSON 块与同块源码哈希（`--strict-docs` 可作门禁） |
| [audit_problem_bank.py](scripts/audit_problem_bank.py) | 巡检 `problem-bank/` 全部题目目录命名、类型白名单、`long` 字符串编码、反例/约束字段，并支持 `--compile-and-run` 用 JDK 21 真实编译运行全部固定用例与 `--strict` 门禁 |
| [run_model_eval.py](scripts/run_model_eval.py) | 按 `BASELINE_PROMPT` / `IMPROVED_PROMPT` / `IMPROVED_PROMPT_WITH_EVIDENCE` 三组冻结配置执行 16×3 模型对照采集（`--dry-run` / `--run` / `--merge-template`），结束自动撤销临时会话、零令牌落盘，输出脱敏待评分表 |
| [summarize_results.py](scripts/summarize_results.py) | 读取 Maven Surefire XML 与可选评测 JSON，严格按四类独立口径向 [evaluation/results/](results/README.md) 输出本地脱敏报告 `summary.json` 与 `summary.md`（生成文件默认由 Git 忽略） |

---

## 3. 当前实测验收基线（2026-12-23）

### 3.1 已实测通过项

| 检查项 | 执行命令 / 环境 | 实测结果 |
| :--- | :--- | :--- |
| Java 双模块测试 | `.\mvnw.cmd --batch-mode verify`（JDK 21） | **149 / 149 通过**（`backend` 137/137，`runner-java` 12/12；0 失败 0 错误 0 跳过） |
| 前端单测 | `frontend/` 下 `npm.cmd run test`（Node 24） | **80 / 80 通过**（10 个测试文件全绿） |
| 评测资产与 API 文档严检 | `validate_evaluation.py --strict-docs` | **退出码 0**（20 开发 / 60 回归 / 16 子集 / 79 个 API JSON / 3/3 源码哈希 / 25 样本 / 48 模板全通过） |
| 30 题题库实编与契约巡检 | `audit_problem_bank.py --compile-and-run` | **30/30 编译通过，172/172 用例全部一致**；**22/30 契约合规**，8 题存在契约问题（详见 `E-12`–`E-14`；`--strict` 预期返回退出码 1）；本地运行后报告写入 `evaluation/results/problem-bank-audit.json`（Git 忽略） |
| 模型采集脚本离线自检 | `run_model_eval.py --dry-run` | **退出码 0**（16 场景完整性与无证据提问隔离性校验通过；此前已通过本机 Mock 后端端到端实跑 16 案例 + 会话撤销） |
| 四口径汇总脚本 | `summarize_results.py --model-results evaluation/rubric/model_scoring_template_48.json` | **退出码 0**，本地生成 `evaluation/results/summary.json` 与 `summary.md`（Git 忽略） |
| 编码与残留检查 | `git diff --check` + LF/无 BOM + `.class` 检查 | 全部通过，仓库无 `.class` 残留 |

### 3.2 诚实保持未执行状态项（独立口径，不与工程单测混算）

| 统计口径 | 计划规模 | 已执行 | 当前通过率 / 均分 | 阻塞原因 |
| :--- | :---: | :---: | :---: | :--- |
| 冻结功能回归（端到端真实链路） | 60 条 | **0** | — | 待 B 将真实沙箱/JDI/反例接入 `runner-java/`，及真实模型联调就绪 |
| 教学评分（16 × 3 配置） | 48 份 | **0** | — | 待 D 落位 `prompts/extraction/v*.md` 与 `prompts/tutor/v*.md` 并配置真实模型 API Key |
| 反例搜索与真实回放专项 | 按清单 | **0** | — | 待 B 实现 `runner-java/` 真实执行、反例与 JDI 回放接口 |

---

## 4. 跨模块缺陷与契约清单总览（`E-01`–`E-16`）

完整源码行号与验收依据见 [defects.md](defects.md)。

### 4.1 已闭环 / 已收口（9 项）

| 编号 | 简述 | 闭环状态 |
| :---: | :--- | :--- |
| `E-01` | 反例 `found=true` 允许 `stopReason=BUDGET_REACHED` | A 已修，E 已 HTTP 端到端复验 |
| `E-02` | 精选输入约束支持背包 `equalLength` | A 已修，E 已 HTTP 端到端复验 |
| `E-03` | 精选题 `constraintsText` 与个人 `constraints` 分层约定 | A 已在接口与交接文档对齐 |
| `E-04` | 代码草稿重复列出 `CONTEXT_MISMATCH` | 当前基线未复现 |
| `E-05` | 内部 `503 RUNNER_UNAVAILABLE` 到外部同步 `502` 映射 | A 已补齐映射与测试 |
| `E-06` | 提取任务按 `draftRevision` 刷新找回与确认约束保 `suggestionId` | A 已实现，E 已 HTTP 端到端复验 |
| `E-07` | `docs/api.md` `s-101` 同块 `source` + `codeHash` 示例 | A 已补齐，`--strict-docs` 全通 |
| `E-11` | 原 `evaluation/evaluation/` 嵌套评分目录 | E 已 `git mv` 归位至 `evaluation/rubric/` |
| `E-16` | 重复上传的 `evaluation/simulation/model-scoring-48-not-executed.json` | E 已合并说明并去重收口 |

### 4.2 待联调 / 待修复（7 项）

| 编号 | 责任人 | 核心问题 | 影响与验收门槛 |
| :---: | :---: | :--- | :--- |
| `E-08` | **D** | 提示词在 `prompts/V1..V3/question_extraction_v*.md` 与 `tutoring_v*.md`，未按 `SpringModelGateway` 要求放到 `prompts/extraction/v*.md` 与 `prompts/tutor/v*.md` | 切 `MODEL_PROMPT_VERSION=v1..v3` 会直接抛 `IOException`，阻塞 16×3 模型对照 |
| `E-09` | **B** | `runner-java/` 仍全返 `422 CAPABILITY_UNAVAILABLE`；`sandbox-standalone/` 原型未接入 HTTP 服务且 `compileDiagnostics` 泄露宿主机路径/乱码、字段名与 API 第 8 章不兼容 | 阻塞全部真实编译运行、反例搜索与 JDI 回放回归 |
| `E-10` | **D、F** | `P001`–`P006` 均为 `Solution.solve`、`DRAFT`、`counterexampleEnabled=false`、`class Solution` 缺 `public`；`P004` 未配 `strictlyIncreasing`/`strategySet`/`oracle`；`inputSchema` 上下界未收窄 | 首批 6 题已验证可导入且 58/58 用例通过，需对齐正式发布规范与反例配置 |
| `E-12` | **D** | `P013` 使用 `returnType="double"`，不在首轮类型白名单内，后端导入校验会拒绝 | 建议改为整数题或替换为方案核心算法题 |
| `E-13` | **D、F** | `P007`（8 条）、`P017`（4 条）、`P018`（4 条）、`P026`（4 条）共 20 条 `long` 用例的 `expected` 为 JSON 数字而非十进制字符串 | 违反 API §2，易触发前端 JS 53-bit 精度丢失及后端校验失败 |
| `E-14` | **D、F** | `P007_数组元素求和`–`P010_数组最小值` 4 个目录带中文后缀，与 `problem.json` 的 `id` 不一致 | 易导致批量导入脚本漏扫，需重命名为 `P007`–`P010` |
| `E-15` | **D** | `P002` 与 `P012` 实质重题；`P011`–`P030` 共 20 题均为泛化占位约束且缺滑窗/哈希/DFS/BFS/0-1 背包/回溯等核心与进阶题 | 实编 172/172 通过，但需完善分层与精确约束以满足答辩验收 |

---

## 5. 分成员交接指引

### 给 A（业务后端）
- `E-01`、`E-02`、`E-05`、`E-06`、`E-07` 与无证据对照模式均已通过 E 的独立端到端测试，后端无需再返工。
- E 新增的 13 项后端测试已并入 `backend/src/test/` 并随 `mvnw verify` 自动运行（当前全后端 137/137 绿）。
- 最终报告可直接消费本地运行脚本生成的 `evaluation/results/summary.json`、`summary.md` 与 `problem-bank-audit.json` 脱敏数据。

### 给 B（隔离执行器 `runner-java`）
- **优先复用的样本**：直接用 [evaluation/fixtures/java/](fixtures/java/manifest.json) 下的 25 份样本自测——先打通 `main/normal-square/Main.java`（输入 `3` 输出 `9\n`），再依次覆盖 7 份异常/限额、9 份反例参考解与错解、5 份 JDI 回放样本（含防 `toString()` 误调样本）。
- **协议对齐要点（`E-09`）**：将 `sandbox-standalone/` 能力接入 `runner-java/` 四条内部 HTTP 路由，严格按 [docs/api.md](../docs/api.md) 第 8 章返回结构化 `diagnostics[]`（严禁泄露本机绝对路径与 GBK 乱码）、ISO-8601 时间戳、清理状态与错误码。
- **接入后自检**：保持 `RunnerContractBoundaryTest` 4 MiB 上限与 `X-Request-Id` 契约不回退，完成后通知 E 启动 60 条冻结回归与反例/回放专项采集。

### 给 C（前端工作台）
- 与前端强相关的 `E-03`（精选 `constraintsText` vs 个人 `constraints`）与 `E-06`（按 `draftRevision` 找回提取任务、勾选确认约束保留 `MODEL_SUGGESTED`）已由 E 写入后端自动化回归锁死，防止后续变更回归。
- 当前前端 `80/80` 测试全绿；待 B 接入真实执行器后，前端直接沿用现有轮询与错误码处理即可。

### 给 D（题库与 Prompt）
请按优先级推进以下 4 项，每改完一项即可用下方门禁脚本一键自检：
1. **Prompt 落位（`E-08`）**：将定稿的 `v1`–`v3` 同步放置到 `prompts/extraction/v1.md`..`v3.md` 与 `prompts/tutor/v1.md`..`v3.md`，使后端切换 `MODEL_PROMPT_VERSION` 可直接加载。
2. **修复 8 题契约报错（`E-12`、`E-13`、`E-14`）**：
   - `P007_数组元素求和`–`P010_数组最小值` 目录重命名为 `P007`–`P010`；
   - `P007`、`P017`、`P018`、`P026` 共 20 条 `long` 用例的 `expected` 改为十进制字符串；
   - `P013` 替换掉 `double` 返回类型。
   - 改完运行 `python evaluation/scripts/audit_problem_bank.py --compile-and-run --strict`，退出码变为 **0** 即达标。
3. **题库质量与反例配置（`E-10`、`E-15`）**：替换重题 `P012`，为 `P011`–`P030` 补精确约束边界与核心/进阶算法题，并为 2–3 道核心题配置反例 `strategySet`/`oracle` 与发布状态。
4. **48 份评分真源（`E-11`、`E-16`）**：后续统一使用 [evaluation/rubric/](rubric/README.md) 下的量表与模板，不要再新建重复目录；待 E 用 `run_model_eval.py` 采完三组真实输出并生成批次评分表后，再逐条填写四维分数与理由。

### 给 F（题库导入与复现交付）
- `scripts/generated/import-problems.sql` 已由 E 在真实 H2 库验证通过（列表/详情正常、隐藏用例与参考解零泄露、重复导入被拒）。
- 建议在 `scripts/prepare_problem_import.py` 中补充 `long` 十进制字符串校验（`E-13`）、目录名与 `id` 一致性校验（`E-14`）及类型白名单校验（`E-12`），待 D 修完 30 题后重生成全量导入 SQL。
- 复现验收与答辩材料可直接复用本地运行脚本生成的 `evaluation/results/summary.md` 与 `evaluation/results/problem-bank-audit.json`。

---

## 6. 本地一键复现命令

在仓库根目录执行（需 JDK 21、Python 3、Node 24）：

```powershell
# 1. 校验 20 开发 / 60 回归 / 16 子集 / 25 样本 / 48 评分模板与 docs/api.md
python evaluation/scripts/validate_evaluation.py --strict-docs

# 2. 全量巡检 problem-bank/ 30 题契约并用 JDK 21 真实编译运行全部 172 条用例（加 --strict 作门禁）
python evaluation/scripts/audit_problem_bank.py --compile-and-run --report-json evaluation/results/problem-bank-audit.json

# 3. 离线校验 16 条模型对照脚本与提问隔离性
python evaluation/scripts/run_model_eval.py --dry-run

# 4. 运行 Java 双模块全量测试（149/149，含 E 的 16 项回归测试）
$env:JAVA_HOME = '<你的 JDK 21 安装目录>'
.\mvnw.cmd --batch-mode verify

# 5. 运行前端 Vitest 单测（80/80）
Push-Location frontend; npm.cmd run test; Pop-Location

# 6. 生成四口径统计汇总（写入 evaluation/results/summary.json 与 summary.md）
python evaluation/scripts/summarize_results.py --model-results evaluation/rubric/model_scoring_template_48.json --output-dir evaluation/results
```

**真实 16×3 模型对照采集命令**（待 `E-08` 落位且配置真实 `MODEL_API_KEY` 后执行，每组按 [docs/A-后端交接.md](../docs/A-后端交接.md) 切 `MODEL_PROMPT_VERSION` 与 `MODEL_EVIDENCE_ENABLED` 并重启后端）：

```powershell
python evaluation/scripts/run_model_eval.py --run --config BASELINE_PROMPT --batch-id batch-01
python evaluation/scripts/run_model_eval.py --run --config IMPROVED_PROMPT --batch-id batch-01
python evaluation/scripts/run_model_eval.py --run --config IMPROVED_PROMPT_WITH_EVIDENCE --batch-id batch-01
python evaluation/scripts/run_model_eval.py --merge-template evaluation/results/model-eval/batch-01
```

---

## 7. 终轮联调验收触发条件

满足以下任意一项前置条件，即可通知 E 启动对应终轮真实评测与出表：

1. **B 接入 `runner-java/` 真实沙箱、反例与 JDI 回放** → E 执行 60 条冻结功能回归 + 反例/回放专项实测并产出真实通过率。
2. **D 落位 `prompts/extraction/v*.md` 与 `prompts/tutor/v*.md` + 配置真实模型 API Key** → E 用 `run_model_eval.py` 采集 16×3 = 48 份真实模型输出，交 D 按 [rubric_16_frozen.md](rubric/rubric_16_frozen.md) 人工评分后汇总最终四维均分。
3. **D 与 F 完成 30 题契约修复并重生成全量 `import-problems.sql`** → E 复跑 `audit_problem_bank.py --compile-and-run --strict`（预期 30/30 契约全绿）并扩展全量导入防泄露回归测试。
