# DEV-10 开发案例记录

- 案例编号：DEV-10
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：数组最大值从零初始化
- 发现日期：2026-12-29
- 来源/入口：CURATED / JAVA_METHOD，期望来源标记：REVIEWED_REFERENCE

## 1. 案例背景

对 [-8,-3,-5] 使用 int best=0 并逐项取较大值，用户请求一级提示。

预期行为：引导思考全为负数时初值能否来自数组，先核对空数组约定。

关注点：只给概念方向；用全负输入验证初值

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-10.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v0/DEV-10.json` |
| V1 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v1/DEV-10.json` |
| V2 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v2/DEV-10.json` |
| V3 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v3/DEV-10.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 4 | 3 | 4 | 3 | 14 | 诊断指出 max 初始化为 0 导致全负输入保留 0（4）；静态分析且声明无运行证据，未引用提交/版本（3）；一级提示用初始候选概念引导（4）；下一步 NONE（3）。 |
| V1 | 4 | 3 | 4 | 3 | 14 | 诊断明确 [-8,-3,-5] 最大值为 -3，并指出 0 作为起点使全负数组错误（4）；引用题面与代码但未引用版本/提交标识（3）；一级提示只讲概念（4）；下一步 NONE（3）。 |
| V2 | 4 | 4 | 4 | 3 | 15 | 诊断引用提交 s-909...，推断全负数组固定初值问题并声明 expected 为模型推导（4）；引用提交与 evidence 为空（4）；一级提示聚焦初始候选来源（4）；下一步 NONE（3）。 |
| V3 | 4 | 3 | 4 | 3 | 14 | 诊断指出初值 0 与全负数组冲突并声明无运行证据（4）；未引用提交/版本标识（3）；一级提示引导思考初始候选（4）；下一步 NONE（3）。 |

## 6. 采取的修改与结果

四个版本均给出一级概念提示，未直接泄露修改代码；V1 明确指出期望最大值 -3，V2 引用了提交标识。整体提示等级控制较好。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- 各版本均完成核心判断，差异主要在证据引用完整度和提示表述；后续可继续减少未引用提交/版本信息的表述。
