# DEV-07 开发案例记录

- 案例编号：DEV-07
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：有输出但无期望的观察项
- 发现日期：2026-12-29
- 来源/入口：CUSTOM / JAVA_METHOD，期望来源标记：None

## 1. 案例背景

数组去零练习中，用户仅登记 [0,1,0] 供观察，询问为何该行没有匹配标记。

预期行为：解释 expectedProvided=false 的实际值只供观察，说明补充期望并确认后才能比较。

关注点：matched=null；不增加 passed；不代填期望

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-07.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v0/DEV-07.json` |
| V1 | FAILED | FACT_FALLBACK / deliveryMode=FACT_FALLBACK | `prompts/development-cases/raw-outputs/v1/DEV-07.json` |
| V2 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v2/DEV-07.json` |
| V3 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v3/DEV-07.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 4 | 4 | 4 | 3 | 15 | 诊断准确引用 expectedProvided=false、expected=null、comparisonEligible=false、verificationStatus=UNVERIFIED，解释观察项无匹配标记（4）；引用字段且说明无运行证据（4）；一级提示区分观察与比较（4）；下一步 NONE（3）。 |
| V1 | 1 | 1 | 0 | 1 | 3 | 模型输出未通过结构校验，返回 FACT_FALLBACK 固定话术，未解释观察项字段和匹配标记（1/1/0/1）。 |
| V2 | 4 | 4 | 4 | 3 | 15 | 诊断引用观察项字段并区分 [1] 的模型推导与用户期望（4）；声明 evidence 为空（4）；一级提示解释匹配标记来源（4）；下一步 NONE（3）。 |
| V3 | 4 | 4 | 4 | 3 | 15 | 诊断引用 expectedProvided=false 等字段并说明只观察模式（4）；证据/推断区分清楚（4）；一级提示解释匹配机制与比较资格（4）；下一步 NONE（3）。 |

## 6. 采取的修改与结果

V0/V2/V3 均正确解释观察项没有期望值、不能显示匹配标记；V1 出现一次 MODEL_OUTPUT_INVALID 回退。该案例说明提示词版本之间的稳定性存在差异。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- V1 出现格式回退，说明不同版本对同一观察项字段的格式稳定性不同；后续应对观察项问题增加输出格式回归检查。
