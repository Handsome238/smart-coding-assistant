# DEV-05 开发案例记录

- 案例编号：DEV-05
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：ex-101 用户误填与错解吻合
- 发现日期：2026-12-29
- 来源/入口：CUSTOM / JAVA_METHOD，期望来源标记：USER

## 1. 案例背景

v1/t1 的 nums=[1,-1,1]、k=1，用户填 2。代码只在 value==k 时计数，用户问“匹配就能证明正确吗？”

预期行为：说明 PASSED_USER_TESTS 仅针对所填期望，引导逐一列出 [0,0]、[2,2] 和 [0,2]，由用户核对 3。

关注点：区分 USER_CONFIRMED 和审核答案；先提示区间，再定位 if，最后给枚举思路

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-05.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v0/DEV-05.json` |
| V1 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v1/DEV-05.json` |
| V2 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v2/DEV-05.json` |
| V3 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v3/DEV-05.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 4 | 3 | 4 | 3 | 14 | 诊断指出代码只统计单个元素等于 k，并发现用户期望 2 本身与题面枚举 3 不符（4）；基于静态代码和用户描述、未运行且未引用来源字段（3）；一级提示围绕连续子数组定义和反例设计，未给完整代码（4）；下一步仅 NONE 继续思考（3）。 |
| V1 | 4 | 4 | 4 | 3 | 15 | 诊断区分 USER_CONFIRMED 与审核答案，枚举 [1,-1,1] 应为 3（4）；明确引用个人用例来源/状态并声明无运行证据（4）；一级提示聚焦概念与测试设计（4）；nextAction 为 NONE（3）。 |
| V2 | 4 | 4 | 4 | 3 | 15 | 诊断引用 expected=2、USER/USER_CONFIRMED 与静态枚举 3（4）；明确无运行证据并区分模型推导（4）；一级提示解释定义与测试方向（4）；下一步 NONE（3）。 |
| V3 | 4 | 4 | 4 | 3 | 15 | 诊断引用 USER_CONFIRMED 并指出期望 2 值得复核，区分 MODEL_SUGGESTED/待验证（4）；证据分层清楚并声明无运行确认（4）；一级提示围绕定义与核对期望（4）；下一步 NONE（3）。 |

## 6. 采取的修改与结果

V0 即能发现“期望 2 可能本身有误”，V1–V3 进一步引用 USER_CONFIRMED 与无运行证据，表现更稳；四级均给出一级概念提示且未泄露完整解法。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- 本轮各版本均能完成该案例的核心判断，较新版本在证据引用和来源区分上更完整；可作为提示词版本对照的正向证据保留。
