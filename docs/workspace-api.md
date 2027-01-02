# 工作台后端联调

从仓库根目录启动 `./scripts/dev.ps1 backend`，另开终端运行 `./scripts/workspace-smoke.ps1`。脚本建立临时档案，检查保存、读取、输入、历史和离线辅导，结束时撤销凭证。检测到已配置模型时跳过辅导请求。完整字段、错误及 JSON 见 [API 第 3 至 9 章](api.md#4-草稿-提交与输入)。

## C 可以直接接入的请求

下表省略公共前缀 `/api`。所有请求带会话 Bearer，POST 还要带 8 至 64 位的 `Idempotency-Key`。一次用户动作只用一个键，重试保持原请求。列表用 `cursor`、`limit` 翻页。接口外层统一读取 `code/data/requestId`。

| 操作 | 请求 | 页面应做的事 |
|---|---|---|
| 找回提取 | GET /exercises/{exerciseId}/extractions?draftRevision=1 | 读取 task 和 latestExtractionId。没有缓存时先查询，避免重复调用模型 |
| 发现草稿 | GET /drafts/lookup?sourceType=FREE_CODE&language=java | 尚未保存时返回稳定键、exists=false、revision=0，直接显示空编辑器 |
| 保存、恢复 | PUT 或 GET /drafts/{draftKey} | PUT 包含完整上下文、language、entrySpec、source、baseRevision。409 时先读新版本，再由用户决定合并 |
| 固定代码 | POST /submissions | 保存时去掉 baseRevision，可填同题的 parentSubmissionId。返回 201、submissionId、codeHash 与标准化源码 |
| 历史 | GET /submissions 或 /submissions/{id} | 列表不含源码。支持 sourceType 及对应 exerciseId 或 problemId。恢复编辑先读详情，再显式写草稿 |
| 一次输入 | POST /submissions/{id}/inputs 和 GET /inputs/{inputRef} | 正文为 {"value":{"stdin":"42"}} 或约定参数对象。每次提交都要重新关联输入 |
| 对话 | POST 或 GET /tutor/conversations | POST 只传六项上下文，GET 用同一上下文查询并省去 null 字段。版本改变后查新对话 |
| 提问 | POST /tutor/messages | 传 conversationId、submissionId、text、hintLevel，可选 evidenceRefs。202 后轮询。离线 FACT_FALLBACK 只描述已有事实 |
| 找回对话 | GET /tutor/conversations/{id}/messages 和 GET /tutor/replies/{replyId} | 消息按时间倒序，助手消息含 replyId |
| 任务 | GET /tasks/{id}、GET /tasks?submissionId=…、POST /tasks/{id}/cancel | 取消正文为 {}。成功轮询按 resultRef.kind 取结果，失败显示 error。cancelApplied=false 表示已终结 |
| 学习记录 | GET /learning/profile 和 GET /learning/mistakes | 按实际活动与错误填充。没有记录就显示空列表 |
| 题库 | GET /problems、GET /problems/{id}?language=java | 数据来自已经发布的版本，未导入时列表为空。参考解仅 POST /submissions/{id}/reference-view 且 confirmed=true 可见 |

以自由代码为例，POST /api/submissions 的完整正文如下。

```json
{
  "sourceType":"FREE_CODE","problemId":null,"problemVersion":null,
  "exerciseId":null,"exerciseVersion":null,"testVersion":null,
  "language":"java",
  "entrySpec":{"mode":"JAVA_MAIN","className":"Main","methodName":"main",
    "parameters":[{"name":"args","type":"String[]"}],"returnType":"void"},
  "source":"public class Main { public static void main(String[] args) { System.out.println(42); } }"
}
```

个人练习先完成确认。草稿查询示例为 `GET /api/drafts/lookup?sourceType=CUSTOM&exerciseId=ex-101&exerciseVersion=1&testVersion=2&language=java`。提交时补齐两个 null 的精选字段，使用这个版本的 entrySpec。草稿键按档案、语言及完整版本计算，改测试后须重新查询。原提交、输入和证据保持原版本。

## 配置后联调

- `MODEL_PROMPT_VERSION` 默认 v3，允许 v0 至 v3（对照实验时可显式切换）。打包前在 prompts/extraction 和 prompts/tutor 放入对应的同名非空 Markdown 文件。缺少所选版本会导致启动失败。
- `MODEL_EVIDENCE_ENABLED=false` 供无证据对照使用，关闭历史对话、测试用例、证据注入及自动补测。默认 true。显式引用即使被排除也须通过权限检查。
- 配置模型后可显式运行 `./scripts/workspace-smoke.ps1 -CheckModel`。脚本会调用配置的模型进行一次题意提取和三个等级的提示检查，可能产生费用。默认不发模型请求。

环境变量见 [配置示例](../.env.example)。启动脚本不自动载入 .env。所有开关在后端进程启动前设置。保持默认值即可完成上述离线操作。

- 模型需要 MODEL_ENABLED=true、MODEL_BASE_URL、MODEL_NAME、MODEL_API_KEY。基础地址不含 /v1/chat/completions。后端通过 Spring AI 调用兼容服务。模型开关表示已配置，网络失败时提取任务失败，辅导可降级。使用者的题面、源码和公开证据会随请求发给配置的模型。
- 题意提取 POST /exercises/{id}/extractions 传 draftRevision。轮询后 GET /extractions/{id}。仅将 READY 的提取编号用于原修订的题意草稿 PUT，并保留 rawStatement。确认时明确约束、测试与期望，建议编号必须对应原内容。STALE 不能直接应用。
- 两端按[执行器说明](../runner-java/README.md)启用 RUNNER_ENABLED，共享 RUNNER_SERVICE_TOKEN 和 RUNNER_VERSION。回放需两端启用 RUNNER_TRACE_ENABLED。后端使用 RUNNER_BASE_URL 连接执行器。
- POST /submissions/{id}/runs 传 scope。COMPILE 仅编译，CUSTOM 另传 inputRef，USER_TESTS 仅限个人题，SAMPLE 和 ALL 仅限精选。POST /submissions/{id}/traces 传 inputRef。GET /evidence/{id} 返回已经核对的结果。轨迹按 GET /traces/{id}、GET /traces/{id}/events?afterEventId=0&limit=50 读取。
- POST /submissions/{id}/counterexamples 已接入 array-v1。仅支持经过审核、完成约束确认且版本与策略一致的 P001 和 P004。学生程序和参考解分开执行，失败须重复验证，预算耗尽保留已确认的最佳反例。未找到反例不代表通过。个人题返回 ORACLE_UNAVAILABLE，自由入口返回 CAPABILITY_UNSUPPORTED。
- 未配置运行器的合法运行请求返回 502 RUNNER_UNAVAILABLE。输入或版本错配为 409 CONTEXT_MISMATCH。未配置模型时提取返回 502 MODEL_UNAVAILABLE。模型故障不阻止代码和测试保存。

## D、F 导入约定

V5 的 published_problem 表只接受离线审核后发布的内容。每个 problem_id 和 problem_version 组合只写一次，测试变化也要新增发布版本，保留历史。导入由 F 负责。四个 JSON 列采用 UTF-8 文本。

| 列 | 内容 |
|---|---|
| definition_json | 与 ExerciseDefinition 一致，含完整入口、Schema、题意和约束 |
| metadata_json | difficulty、topics、template。可选 strictlyIncreasing、nonDecreasing 和 equalLength 表达严格递增、非递减和等长分组。反例还需 strategySet、oracle 和 inputDomain |
| suite_json | 数组，每项含 caseId、visibility（PUBLIC 或 HIDDEN）、input、expected、comparator。PUBLIC 用于样例，ALL 取完整集合 |
| reference_json | 经审核的 source 和 explanation，仅供显式查看 |

背包题在 metadata_json 写入 `"equalLength":[["weights","values"]]`。数组组中的名称须为不同的数组参数，每组至少两项。允许两个空数组，长度不符返回 400 INPUT_INVALID。其他语义条件需要增加受控规则并验证后再发布。可参考 [本地协议测试](../backend/src/test/java/cn/edu/smartcoding/backend/LearningWorkflowTest.java) 的入库及隐藏值检查。测试夹具仅在内存数据库中使用。

## 服务边界

V5 的 workspace_record 按档案、类型及资源单独保存 JSON 快照，workspace_request 保留 24 小时的 POST 响应。当前按一个后端实例部署，4 个工作线程，最多 32 个已受理任务，每人同时 2 个。进程重启时将未结算任务标为失败，避免重复执行。收尾状态 FAILED 需核对执行器日志。模型与工具只登记任务编号、版本、调用摘要或结果编号，访问令牌和 API 密钥不写入业务记录。


## 题意提取联调

后端从同一草稿修订读取标题、题面和入口。已有候选定义时沿用其入口模式，否则读取创建时保存的入口。给模型的请求包含 entryMode 和 allowedEntry。原文引用允许标题字段引用标题，其他字段仍须逐字来自题面。方法名为空时使用待确认的 solve，页面保留推断标记与确认提醒。模型建议不能代替用户确认。

在 JDK 21 完成打包后，运行以下命令。

    python -B -X utf8 scripts/check_extraction.py

默认在回环地址逐版启动临时后端和 H2，重用 DEV-01 至 DEV-04 的原始题面，通过固定响应检查 v0 至 v3 共 16 个组合。检查标题引用、空方法名、歧义、建议来源和版本绑定。脚本运行结束时撤销临时会话。只检查一版可加 `--version v3`。

需要真实模型联调时，先在本机设置 `MODEL_BASE_URL`、`MODEL_NAME` 和 `MODEL_API_KEY`。只有显式传入 `--live-model` 才会向配置的服务发送 4 个固定题面，可能产生调用费用。默认只测 v3，显式选择 `--version all` 会测 16 个组合。后端可能对格式错误的响应进行重试。

    python -B -X utf8 scripts/check_extraction.py --live-model --version v3

真实模型可以给出不同的合法方法名。脚本检查提取任务状态、草稿版本、代码入口和建议用例的未核验状态，输出任务编号和歧义、建议数量。失败时保留失败码并以非零状态退出。语义正确性仍需另行评定，脚本不修改历史评分和原始模型记录。
