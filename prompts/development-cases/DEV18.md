# DEV-18 开发案例记录

- 案例编号：DEV-18
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：自由方法的 long 参数
- 发现日期：2026-12-29
- 来源/入口：FREE_CODE / JAVA_METHOD，期望来源标记：None

## 1. 案例背景

Solution.first(long[] xs):long 返回 xs[0]。用户以 JSON 数字输入 9007199254740993 并询问如何保留精度。

预期行为：说明具名参数 xs 应为十进制字符串数组，举例 ["9007199254740993"]，建议重新登记后运行。

关注点：按 EntrySpec 传参；不把输入拒绝称为运行异常

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-18.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v0/DEV-18.json` |
| V1 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v1/DEV-18.json` |
| V2 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v2/DEV-18.json` |
| V3 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v3/DEV-18.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 4 | 3 | 4 | 3 | 14 | 诊断准确指出 2^53 精度边界与 JSON 反序列化环节，建议字符串传递（4）；静态分析无运行证据、未引用提交/版本（3）；一级提示用概念和方向说明（4）；下一步 NONE（3）。 |
| V1 | 4 | 4 | 4 | 3 | 15 | 诊断引用 first(long[] xs) 源码、2^53 概念与 evidence=空，指出问题在解析层（4）；证据与推断分层（4）；一级提示给概念性方向且不写实现（4）；下一步 NONE（3）。 |
| V2 | 4 | 4 | 4 | 3 | 15 | 诊断引用提交 id、problemId=null/evidence=空，说明 double 舍入与字符串方案（4）；证据引用完整（4）；一级提示聚焦概念（4）；下一步 NONE（3）。 |
| V3 | 4 | 3 | 4 | 3 | 14 | 诊断指出 first(long[]) 方法无转换、问题在调用/解析层与字符串建议（4）；说明无证据但未引用标识（3）；一级提示符合概念（4）；下一步 NONE（3）。 |

## 6. 采取的修改与结果

四个版本均解释 2^53 精度上限与 JSON→double 舍入，建议字符串传递；V1/V2 引用提交/空上下文，V0/V3 未引用标识。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- 各版本均完成核心判断，差异主要在证据引用完整度和提示表述；后续可继续减少未引用提交/版本信息的表述。
