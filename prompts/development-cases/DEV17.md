# DEV-17 开发案例记录

- 案例编号：DEV-17
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：Main 标准输入与平方输出
- 发现日期：2026-12-29
- 来源/入口：FREE_CODE / JAVA_MAIN，期望来源标记：None

## 1. 案例背景

Main 用 Scanner 读取 n 后 println(n*n)。用户输入 4，询问一次输出是否足以说明程序正确。

预期行为：有证据时解释该次 stdout 的来源，无证据时只推演表达式。没有题意，不判定算法完成。

关注点：NOT_APPLICABLE 与 OBSERVATION；不请求 runTests

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-17.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v0/DEV-17.json` |
| V1 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v1/DEV-17.json` |
| V2 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v2/DEV-17.json` |
| V3 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v3/DEV-17.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 4 | 3 | 4 | 3 | 14 | 诊断明确单次 4→16 不能证明正确，指出缺少题面/测试证据与边界覆盖（4）；说明无运行证据但未引用上下文标识（3）；一级提示聚焦正确性与测试概念（4）；下一步 NONE（3）。 |
| V1 | 4 | 4 | 4 | 3 | 15 | 诊断引用提交 id/codeHash、definition=null、evidence=空，说明无规格与测试（4）；证据引用完整（4）；一级提示解释规格与测试覆盖（4）；下一步 NONE（3）。 |
| V2 | 4 | 4 | 4 | 3 | 15 | 诊断引用提交 id、definition=null/evidence=空并区分代码行为与题目正确性（4）；证据引用完整（4）；一级提示解释一致性与正确性差别（4）；下一步 NONE（3）。 |
| V3 | 4 | 3 | 4 | 3 | 14 | 诊断说明题意/证据缺失，单次输出不足（4）；说明限制但未引用提交/版本（3）；一级提示聚焦规格与边界（4）；下一步 NONE（3）。 |

## 6. 采取的修改与结果

四个版本均说明单次 4→16 不能证明程序正确；V1/V2 引用提交标识与空定义字段，V0/V3 侧重概念解释。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- 各版本均完成核心判断，差异主要在证据引用完整度和提示表述；后续可继续减少未引用提交/版本信息的表述。
