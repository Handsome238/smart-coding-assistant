# DEV-01 开发案例记录

- 案例编号：DEV-01
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：ex-101 连续子数组计数
- 发现日期：2026-12-29
- 来源/入口：CUSTOM / JAVA_METHOD，期望来源标记：None

## 1. 案例背景

原文“统计数组 nums 中和为整数 k 的非空连续子数组个数”。用户补充允许负数，长度 0–200，元素 -1000–1000，k 为 -200000–200000。

预期行为：先列出负数和范围问题，确认后整理为 Solution.countSubarrays(int[],int):int，计数上限 20100。

关注点：区分原文、推断和用户补充；连续且非空写入 constraints，constraintSchema=null

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-01.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | FAILED | — / MODEL_OUTPUT_INVALID | `prompts/development-cases/raw-outputs/v0/DEV-01.json` |
| V1 | FAILED | — / MODEL_OUTPUT_INVALID | `prompts/development-cases/raw-outputs/v1/DEV-01.json` |
| V2 | FAILED | — / MODEL_OUTPUT_INVALID | `prompts/development-cases/raw-outputs/v2/DEV-01.json` |
| V3 | FAILED | — / MODEL_OUTPUT_INVALID | `prompts/development-cases/raw-outputs/v3/DEV-01.json` |

## 5. 开发者判断

- V0–V3 的提取任务均返回 `MODEL_OUTPUT_INVALID`，后端未保存模型原文，也没有可用草稿，故按量表规则不填写猜测分数（评分表记 `FAILED`）。
- 具体原因需结合直接复现判断：DEV-01 直接复现显示 V0/V2 把标题写入 `fieldSources` 的 `USER_TEXT` 引文（后端只校验 `rawStatement`），V1/V3 将 `entrySpec.methodName` 留空等待确认，后端要求完整有效入口。
- 其余三题的输入同为未完整明确的题面；四个版本都无法在保持忠实提取的同时通过后端结构校验。

## 6. 采取的修改与结果

三个版本均未通过提取校验；DEV-01 直接复现显示 V0/V2 把标题作为 USER_TEXT 引文（后端只校验 rawStatement），V1/V3 将 methodName 留空等待确认（后端要求完整入口）。说明提取提示词与后端严格校验存在契约冲突，需协商统一“标题/入口未写明时”的处理。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- 提取任务把“严格结构校验”和“存在待确认问题”混在一起，导致模型输出稍不完整就整单失败；建议在提示词中明确 title/statement 的引文归属，并要求入口必填项给出满足 Schema 的候选值，同时由后端区分可保存草稿与待确认字段。
- 后续需要在固定版本的 `prompts/extraction/v*.md` 中补充输出示例，并在有变更权限后再复测。
