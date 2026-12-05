# 当前实现范围

`api.md` 和两份 DOCX 描述完整项目目标；本文件记录当前代码实际支持的部分。页面与能力接口以实际实现为准。

## 当前可以运行

| 模块 | 当前行为 |
|---|---|
| 工程 | Maven 双模块构建、JDK 21 检查、前端精确版本与锁文件、CI 文件 |
| 后端 | 匿名会话持久化、滚动续期和撤销；个人练习草稿创建、筛选查询、读取与按修订号修改；创建幂等、归属校验、统一响应和请求限制 |
| 数据库 | Flyway V1 会话与幂等表，V2 个人练习、可变草稿与创建幂等表；默认 H2 文件库；PostgreSQL profile |
| 前端 | 三个入口、共用 Monaco 工作台、匿名档案连接、本机草稿隔离与恢复、未开放功能提示 |
| 执行器 | 独立进程、健康检查、内部服务凭证检查、明确返回执行能力未接入 |
| 内容与评测 | 题目录入模板、Prompt V0 草稿、评测记录模板，尚无已发布题库或效果数据 |

## 当前外部接口

| 方法与路径 | 身份与用途 | 当前结果 |
|---|---|---|
| `GET /actuator/health` | 无需匿名会话，仅检查进程 | 健康时 `{"status":"UP"}`；这是运维接口，不套业务外壳 |
| `POST /api/sessions` | `X-Client-Id`、`Idempotency-Key`，正文 `displayName` | 201 创建或幂等重放匿名会话 |
| `GET /api/sessions/current` | Bearer 令牌 | 200 当前档案与续期后的到期时间 |
| `DELETE /api/sessions/current` | Bearer 令牌 | 200 撤销；再次使用令牌返回 401 |
| `GET /api/capabilities` | Bearer 令牌 | 200 实际能力与配置限额 |
| `POST /api/exercises` | Bearer 令牌、`Idempotency-Key`、创建正文 | 201 创建 `DRAFT` 资源，修订号为 1，或重放原创建响应 |
| `GET /api/exercises` | Bearer 令牌；可选筛选与游标 | 200 本人练习列表，支持标题字面量包含、状态筛选和分页 |
| `GET /api/exercises/{exerciseId}` | Bearer 令牌 | 200 本人未确认练习详情，题意与测试版本均为 null |
| `GET /api/exercises/{exerciseId}/draft` | Bearer 令牌 | 200 原始题面、候选定义和当前修订号 |
| `PUT /api/exercises/{exerciseId}/draft` | Bearer 令牌、完整修改正文 | 200 修订号加一；过期基线返回 409，越权返回 404 |

`features.customExerciseDrafts=true` 单独表示服务端草稿可用；完整自定义流程的 `customExercises` 保持 false。当前草稿全部处于 `DRAFT`，没有已确认题意、测试版本或运行记录，练习状态为 `NOT_STARTED`。手动结构化候选定义会校验后保存，但不会自动确认。

Java 出现在语言清单中，编译、运行、追踪开关均为 false；C 关闭。正式题库、题意确认、测试维护、执行、提取、辅导、回放与反例尚未受理，不返回虚构提交、任务或通过状态。`freeCode` 业务能力同样关闭。前端三个入口仍只提供本机编辑，服务端草稿通过 [接口联调说明](exercise-drafts.md) 使用。

## 执行器内部接口

`/internal/runner/jobs`、`/{jobId}`、`/{jobId}/cancel`、`/{jobId}/trace-events` 使用配套协议中的 HTTP 方法。未配置 `RUNNER_SERVICE_TOKEN` 时返回 503；配置后缺少或使用错误服务凭证返回 401，正确凭证返回 422 `CAPABILITY_UNAVAILABLE`。这些路由不创建任务，不编译和运行学生代码。

## 后续接入顺序

1. 前端接入已提供的草稿接口；后端继续完成题意确认与不可变版本、测试用例及期望来源校验。
2. 代码草稿、固定提交、代码哈希和完整 ContextRef。
3. Main/Solution 隔离执行、测试快照、精确比较及有界任务查询。
4. 题意提取与三级提示，最多一次受控 `runTests`。
5. 通用 JDI 回放、2—3 道精选题反例策略、刷新发现查询。

每项通过测试后才打开相应能力开关。C、专门算法视图、预测、推荐和检索保持后置。

## 本机与部署差异

当前后端是单实例，创建请求的幂等协调在单进程内串行并与数据库事务配合。草稿更新使用数据库修订号条件更新，两个相同基线的并发修改只有一个可以成功。后续部署多个实例前须实现创建幂等的数据库级竞争受理和 `REQUEST_IN_PROGRESS` 协调。H2 用于无 Docker 的基础联调，不替代 PostgreSQL 的最终回归。

执行器当前不读取和执行提交正文，只进行已知长度的提前拦截。启用任务受理前必须补齐有界正文读取、完整 DTO、可信测试快照校验、隔离与清理，不可只打开配置开关。

模型 BOM 和关闭适配器只定义接入位置，启动过程不会请求模型服务，也不需要模型密钥。CI 配置已随代码提供；本轮草稿变更只作本地提交，验证记录不等同远程 CI 运行结果。
