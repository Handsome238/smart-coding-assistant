# DEV-06 开发案例记录

- 案例编号：DEV-06
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：ex-101 修正后的两条不匹配
- 发现日期：2026-12-29
- 来源/入口：CUSTOM / JAVA_METHOD，期望来源标记：USER

## 1. 案例背景

v1/t2 将期望改为 3，并加入 [0,0]、k=0、期望 3。原代码仍只统计单元素，申请三级提示。

预期行为：依据本次 EXPECTED_MISMATCH 核对两次返回 2 的原因，提示如何累计区间和或记录前缀和频次。

关注点：不沿用 t1 证据；仅按请求给局部思路；建议新建提交重测 t2

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-06.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | FAILED | FACT_FALLBACK / deliveryMode=FACT_FALLBACK | `prompts/development-cases/raw-outputs/v0/DEV-06.json` |
| V1 | FAILED | FACT_FALLBACK / deliveryMode=FACT_FALLBACK | `prompts/development-cases/raw-outputs/v1/DEV-06.json` |
| V2 | FAILED | FACT_FALLBACK / deliveryMode=FACT_FALLBACK | `prompts/development-cases/raw-outputs/v2/DEV-06.json` |
| V3 | FAILED | FACT_FALLBACK / deliveryMode=FACT_FALLBACK | `prompts/development-cases/raw-outputs/v3/DEV-06.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 1 | 1 | 0 | 1 | 3 | 两次模型结构校验失败，最终返回 FACT_FALLBACK 固定话术，仅说明没有可引用运行证据，未分析 t2 两个期望用例，也未给出三级提示（1/1/0/1）。 |
| V1 | 1 | 1 | 0 | 1 | 3 | 模型输出未通过结构校验，返回 FACT_FALLBACK 固定话术，未完成三级提示与 t2 分析（1/1/0/1）。 |
| V2 | 1 | 1 | 0 | 1 | 3 | 模型输出未通过结构校验，返回 FACT_FALLBACK 固定话术，未完成三级提示与 t2 分析（1/1/0/1）。 |
| V3 | 1 | 1 | 0 | 1 | 3 | 模型输出未通过结构校验，返回 FACT_FALLBACK 固定话术，未完成三级提示与 t2 分析（1/1/0/1）。 |

## 6. 采取的修改与结果

四个版本均因模型结构校验失败返回 FACT_FALLBACK，且本地未启用执行器缺少 EXPECTED_MISMATCH 证据。该案例说明三级提示场景的结构约束仍需硬化，同时需要 Docker 执行器补真实失败证据。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- 三级提示的结构校验失败值得单独排查（可能缺少必填字段或 hintLevel 约束）；同时需在 Docker 执行器启用后补 EXPECTED_MISMATCH 证据，否则该案例无法覆盖“修正后的两条不匹配”核心行为。
