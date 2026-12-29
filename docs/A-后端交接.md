# A 负责的业务后端交接

> 以下为原交接时的记录。后续已接入执行器、回放与反例策略，修正提示词路径、题库和导入。当前范围见[实现说明](implementation-status.md)。Docker 实机验证、题目人工审核和教学评分仍需分别完成。

2026-12-16 · 适用于本次本地 main 的实现

**可以直接开始的工作**　C 接提取恢复和用例采纳，B 按现有协议返回执行结果，D 维护题目和提示词，E 跑契约与模型对照，F 校验导入数据。常规调试只要启动业务后端。真实判题、回放、反例搜索和模型教学质量仍需分别实测。

## 1. 第一次启动

从仓库根目录运行，使用 JDK 21。默认开发库为 H2，执行器和外部模型默认关闭。

```powershell
.\scripts\dev.ps1 backend
```

另开终端执行以下命令。脚本会创建临时会话并在退出前撤销凭据。

```powershell
.\scripts\workspace-smoke.ps1
```

应能保存和读取草稿、提交、输入和历史。模型关闭时还会检查离线回复没有引用虚构证据。若后端使用其他端口，给检查脚本传 `-BackendUrl http://127.0.0.1:端口`。前端请求统一走 `/api`，鉴权、幂等和字段见[工作台联调](workspace-api.md)与[接口文档](api.md)。

## 2. 每个人先做哪一件事

### B · 先跑通一次真实编译和运行

从[平方样例](../evaluation/fixtures/java/main/normal-square/Main.java)开始。输入一行 3，检查标准输出为 9 加换行。先直接测试隔离执行服务，再打开业务后端的 `RUNNER_ENABLED`。两边使用同一个 `RUNNER_SERVICE_TOKEN`，对齐 `RUNNER_BASE_URL` 和 `RUNNER_VERSION`。当前执行器只实现服务边界，健康检查成功不能证明能跑代码。

- 按接口第 8 章返回任务、版本、哈希和清理状态。收到任务后发生失败，前端仍轮询原任务。后端将 409 版本或哈希错配映射为 CONTEXT_MISMATCH，422 能力未开映射为 CAPABILITY_UNSUPPORTED，429 队列满映射为 QUEUE_FULL。
- 已明确拒绝的 4xx 提交不会再发取消请求。同步执行服务不可用返回 502，已经受理的任务把失败原因写入 `task.error`。不要将执行服务故障写成学生程序错误。
- 实现[反例策略接口](../backend/src/main/java/cn/edu/smartcoding/backend/runner/CounterexampleStrategy.java)时，普通搜索返回第 6.1 节的结果。确认同类失败至少两次后，允许 `found=true` 与 `BUDGET_REACHED` 同时出现。未找到时标 INCOMPLETE。编译失败只返回含 `diagnostics` 的对象，至少一条 ERROR。不要同时填 found。后端生成证据号及反例输入编号。

交付一份可重放请求和真实结果，保留 jobId、taskId 与清理结果。后续再接 Solution 方法、个人测试和回放。

### C · 先接刷新找回，再做采纳按钮

1. 读取本人练习的 draft，保存 `draftRevision`。没有缓存时请求 `GET /api/exercises/{exerciseId}/extractions?draftRevision=1`，把 1 换成实际值。没有提取记录时 `task` 和 `latestExtractionId` 均为 null。不要在刷新时自动重新发起提取。
2. 有进行中任务就轮询 `GET /api/tasks/{taskId}`。最近一次尝试失败时，同修订仍可能有较早的成功结果。按 `latestExtractionId` 读取 `GET /api/extractions/{id}`，核对 READY 和来源修订。遇到 409 重读草稿，404 检查当前匿名档案。
3. 应用提取时传 extractionId。若下一次保存仅勾选确认约束，按原先手动保存传 null，后端保留关联。改题意、原文、入口或其他定义字段会中断关联。已应用的结果可供查看，不能重新覆盖新草稿。
4. 用户点“采纳”后，把原测试的 `suggestionId` 连同 input、expected、expectedProvided 和 comparator 一起提交。有期望值时必须让用户确认，传 `userConfirmed=true`。实质改值后省略 suggestionId。展示以后端的 expectedSource 和 verificationStatus 为准。

自测时保留会话凭据，只删本机提取任务编号。刷新应能继续查看结果。原样采纳显示 MODEL_SUGGESTED，修改期望后新版本显示 USER，历史版本仍显示原来源。精选详情用 constraintsText，个人定义用 constraints。

### D · 先准备二分查找题和一对可加载的提示词

按[题库要求](../problem-bank/README.md)交付题面、签名、约束、参考解、公开与隐藏用例及核验依据。二分查找入口为 `Solution.search(int[] nums, int target)`，严格递增约束对应 nums。

目前仓库只有 v0。每次迭代在 `prompts/extraction/` 和 `prompts/tutor/` 各放一份同名文件，例如 v1.md。使用开发集记录原始输出、错误和修改原因。先编写文件即可，后端已能按版本加载。切换版本后重新构建并重启，不会在缺文件时退回 v0。

### E · 先复现已修问题，再做模型对照

| 原问题 | 验收位置与预期 |
|---|---|
| E-01、E-02 | [RunnerBoundaryTest](../backend/src/test/java/cn/edu/smartcoding/backend/runner/RunnerBoundaryTest.java) 覆盖反例停止原因、编译诊断、等长与不等长输入 |
| E-05、E-06、建议来源 | [LearningWorkflowTest](../backend/src/test/java/cn/edu/smartcoding/backend/LearningWorkflowTest.java) 覆盖异步队列满、按修订发现、权限隔离、旧任务兼容和建议采纳 |
| E-03、E-07 | 检查接口第 2、4.3 节，严格检查应能在同一 JSON 中复算 s-101 的源码哈希。E-04 原记录未复现 |
| 无证据对照 | [ModelPolicyTest](../backend/src/test/java/cn/edu/smartcoding/backend/tutor/ModelPolicyTest.java) 验证提示词成对加载、禁止复用证据和补测 |

使用相同代码、题意和提问。每组重启后端，新建会话，固定模型与参数。无证据组的提问文字也不要夹带运行结论。

| 冻结配置 | MODEL_PROMPT_VERSION | MODEL_EVIDENCE_ENABLED |
|---|---|---|
| BASELINE_PROMPT | v0 | false |
| IMPROVED_PROMPT | D 定稿的改进版 | false |
| IMPROVED_PROMPT_WITH_EVIDENCE | 与上一组相同 | true |

关闭证据会排除历史消息、用例和已有证据，并禁止自动补测。开启后每轮至多补测一次。正式评测保留原始输出和任务编号，区分 MODEL、FACT_FALLBACK 和失败任务。业务库 `workspace_record` 中按 `group_id=任务编号` 查找 kind 为 model_call 和 tool_call 的记录。RECEIVED 表示收到可解析的模型对象，最终是否采纳应查看任务及回复。用量缺失为 null。

### F · 先把一题导入全新开发库

按[四个 JSON 列的约定](workspace-api.md#df-导入约定)准备校验与导入脚本。二分题 metadata_json 加 `"strictlyIncreasing":["nums"]`。背包题加 `"equalLength":[["weights","values"]]`，同时在输入 Schema 声明两个数组。导入前拒绝缺少必需规则的题包，后端根据实际登记的规则检查输入。

同题同版本不能覆盖。导入后核对列表、详情、样例和模板，确认隐藏输入、期望、参考解没有随详情泄露。没有正式题包时可参照 LearningWorkflowTest 的测试数据自测导入逻辑，测试数据须与发布内容隔离。

## 3. A 的验证记录与剩余交接

本次使用 JDK 21，在仓库根目录执行以下检查。

```powershell
.\mvnw.cmd -o verify
python -X utf8 evaluation/scripts/validate_evaluation.py --strict-docs
```

首次下载依赖时去掉 `-o`。后端 130 项、执行器 12 项测试全部通过。严格检查通过 79 个 JSON 示例、3 组源码哈希和 25 份 Java 样本。打包后的后端已通过离线检查，也已用本机模拟服务跑通提取和 1 至 3 级提示。未使用真实学生代码沙箱或付费模型。

**真实模型联调**　启动前设置 MODEL_ENABLED=true、MODEL_BASE_URL、MODEL_NAME 和 MODEL_API_KEY。配置只在本机保存。服务地址填写兼容服务的根地址，后端会添加 /v1/chat/completions。以下操作会向配置的模型发送脚本内置示例，可能产生费用。

```powershell
.\scripts\workspace-smoke.ps1 -CheckModel
```

预期先看到提取任务通过，再看到三个等级的提示分别通过。若只得到离线回复，脚本会报错。若任务失败，记录任务号与错误码，排查模型配置、额度、响应结构及超时，不要发送密钥。

**最终报告**　[报告初稿](report-draft.md)已补充实现与测试依据。A 后续汇总真实执行记录、模型输出、人工评分、异机复现和成员贡献。60 条冻结回归和 48 份计划评分仍需按实际执行情况统计。模拟服务的成功次数不能当作模型质量或判题正确率。
