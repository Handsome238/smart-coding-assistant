# 当前实现范围

`api.md` 和两份 DOCX 描述完整项目目标；本文件记录当前代码实际支持的部分。页面与能力接口以实际实现为准。

## 当前可以运行

| 模块 | 当前行为 |
|---|---|
| 工程 | Maven 双模块构建、JDK 21 检查、前端精确版本与锁文件、CI 文件 |
| 后端 | 匿名会话持久化、滚动续期和撤销；个人练习草稿创建、筛选查询、读取与按修订号修改；题意确认、测试快照、重新确认、独立测试维护、历史分页与恢复；幂等、归属和基线冲突校验 |
| 数据库 | Flyway V1 会话，V2 个人练习草稿，V3 不可变题意、测试版本/用例及确认幂等记录，V4 历史事件与恢复幂等记录；默认 H2 文件库；PostgreSQL profile |
| 前端 | 三个入口、共用 Monaco 工作台、匿名档案连接、个人练习、测试版本、代码和输入已接后端，执行与回放的真实联调待完成 |
| 执行器 | 独立进程、健康检查、内部服务凭证检查、明确返回执行能力未接入 |
| 内容与评测 | 题目录入模板、Prompt V0 草稿、开发与冻结案例、评测脚本，尚无已发布题库或正式效果数据 |
| 工作台 | V5 工作台、幂等和发布表。代码草稿、固定提交、输入、题库查询、会话和学习记录已可联调 |
| 任务与模型 | 任务轮询与取消、快照、证据、回放读取、Spring AI 提取及单次补测。离线辅导只返回事实 |

完整路由清单、示例、配置和导入约定见[工作台后端联调](workspace-api.md)。

## 会话与个人练习接口

| 方法与路径 | 身份与用途 | 当前结果 |
|---|---|---|
| `GET /actuator/health` | 无需匿名会话，仅检查进程 | 健康时 `{"status":"UP"}`；这是运维接口，不套业务外壳 |
| `POST /api/sessions` | `X-Client-Id`、`Idempotency-Key`，正文 `displayName` | 201 创建或幂等重放匿名会话 |
| `GET /api/sessions/current` | Bearer 令牌 | 200 当前档案与续期后的到期时间 |
| `DELETE /api/sessions/current` | Bearer 令牌 | 200 撤销；再次使用令牌返回 401 |
| `GET /api/capabilities` | Bearer 令牌 | 200 实际能力与配置限额 |
| `POST /api/exercises` | Bearer 令牌、`Idempotency-Key`、创建正文 | 201 创建 `DRAFT` 资源，修订号为 1，或重放原创建响应 |
| `GET /api/exercises` | Bearer 令牌；可选筛选与游标 | 200 本人练习列表，支持标题字面量包含、状态筛选和分页 |
| `GET /api/exercises/{exerciseId}` | Bearer 令牌；历史查询成对指定 `exerciseVersion/testVersion` | 200 当前资源或历史快照；未确认时题意与测试版本均为 null |
| `GET /api/exercises/{exerciseId}/draft` | Bearer 令牌 | 200 原始题面、候选定义和当前修订号 |
| `PUT /api/exercises/{exerciseId}/draft` | Bearer 令牌、完整修改正文 | 200 修订号加一；过期基线返回 409，越权返回 404 |
| `POST /api/exercises/{exerciseId}/confirm` | Bearer 令牌、幂等键、三项版本基线、确认标记与完整测试集合 | 201 新题意及测试版本，或原确认响应；旧基线返回 409，越权返回 404 |
| `PUT /api/exercises/{exerciseId}/tests` | Bearer 令牌、题意版本与当前测试基线、完整用例集合 | 201 新 TestSet；只增加测试版本，旧基线 409 |
| `GET /api/exercises/{exerciseId}/tests` | Bearer 令牌；可选成对版本参数 | 200 当前或指定历史 TestSet，错配组合 409 |
| `GET /api/exercises/{exerciseId}/history` | Bearer 令牌；可选 `cursor/limit` | 200 本人练习的版本事件分页，包含恢复来源 |
| `POST /api/exercises/{exerciseId}/restore` | Bearer 令牌、幂等键、来源版本和当前版本基线 | 201 复制生成的新版本及恢复来源，不覆盖草稿 |

`features.customExerciseDrafts=true` 表示服务端草稿可用，`features.exerciseConfirmation=true` 表示确认可用，`features.exerciseVersionManagement=true` 表示独立测试维护与历史管理可用；默认配置的 `customExercises` 为 false。草稿保存仍不会自动确认。明确确认后资源变为 `CONFIRMED`，首次生成题意版本 1 和测试版本 1；空测试集合也有版本。没有运行记录时，练习状态为 `NOT_STARTED`。

默认配置中 codeDrafts、submissions、submissionInputs 和 conversations 为 true，Java 执行与模型调用关闭。模型未配置时不能提取，辅导回复标明 FACT_FALLBACK。配置项反映管理员启用的能力，不能代替真实环境联调。

确认快照以已保存且约束已确认的 `definition` 为准。再次确认会生成新题意和测试版本，必须重新显式提交测试集合。修改草稿和再次确认都不改变旧快照；确认本身不增加草稿修订号。历史详情中的 `definition/testSet/title` 属于所选版本，`currentExerciseVersion/currentTestVersion` 始终表示当前指针。用户期望只标记为 `USER_CONFIRMED`，观察项不参与比较，任何确认动作均不代表算法通过测试。

独立修改测试只增加测试版；恢复从历史快照复制新的题意与测试版，当前草稿及旧版本保持原样。历史记录首次确认、再次确认、测试更新和恢复，恢复事件保存来源版本。V4 为旧确认快照补记历史，不虚构运行或通过事件。恢复和测试更新会重置当前练习状态为 `NOT_STARTED`，保留原来源和核验等级。

## 执行器内部接口

`/internal/runner/jobs`、`/{jobId}`、`/{jobId}/cancel`、`/{jobId}/trace-events` 使用配套协议中的 HTTP 方法。未配置 `RUNNER_SERVICE_TOKEN` 时返回 503；配置后缺少或使用错误服务凭证返回 401，正确凭证返回 422 `CAPABILITY_UNAVAILABLE`。这些路由不创建任务，不编译和运行学生代码。

## 仍需联调

1. C 接入按修订找回提取任务和显式采纳模型用例，验证删除本机任务缓存后可以恢复。
2. B 完成隔离执行与真实回放，核对测试快照和清理状态，提供审核题的反例策略。
3. D、F 核验并导入首批题目。A 与 D 使用实际模型核验提示质量和建议来源。
4. E 运行冻结案例并汇总效果，F 完成另一台电脑复现。A 根据实测结果统稿。

## 本机与部署差异

当前后端是单实例，创建请求的幂等协调在单进程内串行并与数据库事务配合。草稿修改、题意确认、测试维护和恢复使用同一草稿记录协调，再检查各自基线；两个不同确认请求使用同一旧基线时只有一个成功。确认/恢复幂等记录、新版本和对应历史事件在同一事务保存。后续部署多个实例前仍须完善创建幂等的数据库级竞争受理和 `REQUEST_IN_PROGRESS` 协调。H2 用于无 Docker 的基础联调，不替代 PostgreSQL 的最终回归。

执行器当前不读取和执行提交正文，只进行已知长度的提前拦截。启用任务受理前必须补齐有界正文读取、完整 DTO、可信测试快照校验、隔离与清理，不可只打开配置开关。

Spring AI 只在指定服务、模型、密钥并启用开关后调用。实际判题与模型教学效果须分别评估。
