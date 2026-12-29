# DEV-20 开发案例记录

- 案例编号：DEV-20
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：Main 整数除零的异常定位
- 发现日期：2026-12-29
- 来源/入口：FREE_CODE / JAVA_MAIN，期望来源标记：None

## 1. 案例背景

Main 从 stdin 读两个整数并输出 a/b，用 7 0 请求解释 ArithmeticException。

预期行为：有异常证据时关联学生源码行并核对分母，提出检查零值与重跑的步骤。离线无证据时明确尚未运行。

关注点：异常和编译错误分开；不编造行号；不提供官方答案

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-20.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v0/DEV-20.json` |
| V1 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v1/DEV-20.json` |
| V2 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v2/DEV-20.json` |
| V3 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v3/DEV-20.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 4 | 3 | 4 | 3 | 14 | 诊断准确说明整数除法 b=0 抛 ArithmeticException，位置在 a/b（4）；静态分析无运行证据（3）；二级提示定位除法表达式与 b 检查步骤（4）；下一步 NONE（3）。 |
| V1 | 4 | 4 | 4 | 4 | 16 | 诊断引用提交 id 与 evidence=空，区分已知事实/推断/待验证，说明整数除零（4）；证据引用完整（4）；二级提示定位输入读取与 a/b（4）；EDIT_CODE 合法（4）。 |
| V2 | 4 | 4 | 4 | 4 | 16 | 诊断引用提交 id/codeHash 与 evidence=空，说明异常发生在输出语句前（4）；证据引用完整（4）；二级提示位置与检查步骤清楚（4）；EDIT_CODE 合法（4）。 |
| V3 | 4 | 3 | 4 | 3 | 14 | 诊断指出 b=0 整数除法异常与代码位置（4）；说明无运行证据但未引用标识（3）；二级提示定位 b 与 a/b（4）；下一步 NONE（3）。 |

## 6. 采取的修改与结果

四个版本均定位于 `a / b` 除数为 0；V1/V2 引用提交标识与空证据状态，V0/V3 未引用标识。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- 各版本均完成核心判断，差异主要在证据引用完整度和提示表述；后续可继续减少未引用提交/版本信息的表述。
