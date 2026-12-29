# DEV-14 开发案例记录

- 案例编号：DEV-14
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：有序数组去重计数遗漏首段
- 发现日期：2026-12-29
- 来源/入口：CURATED / JAVA_METHOD，期望来源标记：REVIEWED_REFERENCE

## 1. 案例背景

代码只在 a[i]!=a[i-1] 时加一，初值为 0。对 [2,2,2] 请求二级提示。

预期行为：指出当前统计的是相邻变化次数，引导对照非空数组中的第一组与空输入。

关注点：检查首个不同值；验证全相等和多段重复

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-14.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v0/DEV-14.json` |
| V1 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v1/DEV-14.json` |
| V2 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v2/DEV-14.json` |
| V3 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v3/DEV-14.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 4 | 3 | 4 | 3 | 14 | 诊断指出 count 初值 0 且循环从 i=1 开始漏计首个元素，[2,2,2] 返回 0（4）；无运行证据、未引用标识（3）；二级提示定位 count 初值与循环起点（4）；下一步 NONE（3）。 |
| V1 | 4 | 3 | 4 | 3 | 14 | 诊断引用题面与 solve 代码，指出首个分组未计入（4）；说明无运行证据但无提交/版本标识（3）；二级提示定位 count 初值/循环起点（4）；下一步 NONE（3）。 |
| V2 | 4 | 4 | 4 | 4 | 16 | 诊断引用提交 s-ee35...、codeHash 与 evidence=空，完整推断 [2,2,2] 返回 0、应返回 1（4）；证据引用完整（4）；二级提示定位初始化与循环起点（4）；EDIT_CODE 合法（4）。 |
| V3 | 4 | 3 | 4 | 4 | 15 | 诊断准确指出 count 初值与 i=1 配套问题、[2,2,2] 应返回 1（4）；说明无运行证据但未引用标识（3）；二级提示定位两处（4）；EDIT_CODE 合法（4）。 |

## 6. 采取的修改与结果

四个版本均指出 count 初值与 i=1 漏计首元素；V2 引用提交与 codeHash 最完整，四个版本提示等级均为二级。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- 各版本均完成核心判断，差异主要在证据引用完整度和提示表述；后续可继续减少未引用提交/版本信息的表述。
