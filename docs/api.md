# 智能编程学习助手接口文档

本文件与《智能编程学习助手项目方案》配套，统一“精选题库＋自定义练习＋自由代码工作台”的接口。精选题库提供可靠教学和正式判题，自定义练习支持个人题目与用户测试，自由代码支持无题目运行和代码讲解。三者复用提交、任务、执行、回放与辅导服务，同时保留不同的正确性依据。

Java 为主要学习语言，业务后端采用 Java；C与课程检索列为后置，首轮能力开关关闭。接口路径沿用项目方案，未展开的部分在本文件中补齐。文档描述待实现的接口契约，JSON 为联调示例，不代表已经上线或取得实测结果。

文档中的固定枚举、类型、错误码和例子用于形成一致实现；具体部署地址由配置提供。正式开发时将同一契约维护在代码仓库的 docs/api.md，并用 DTO、JSON Schema 和接口测试保持一致。

> 本文件是完整目标契约。当前已实现部分见 [当前实现范围](implementation-status.md)，其余接口须在对应模块完成后开放。

## 1 范围与通用约定

### 接口边界与阅读方式

外部业务接口统一以 /api 开头，浏览器只访问业务后端。执行器接口以 /internal/runner 开头，仅业务后端可访问；大模型工具是后端注册的受控函数，不向浏览器暴露可随意调用的入口。演示部署的示例地址为 http://localhost:8080，远程部署由网关提供 HTTPS。

所有 HTTP 请求和响应采用 UTF-8 JSON，Content-Type 为 application/json。首轮以任务轮询显示进度。GET 不带请求体。路径中的 {id} 是文档变量，实际请求必须替换。各接口的 JSON 响应示例只展示统一响应中的 data；完整成功与失败外壳见第 2 章。参数表标“可选”的字段可省略，除明确允许外不可传 null。所有未声明的请求字段均拒绝。

### 身份与演示档案

首版使用匿名学习会话，不建设账号注册和密码体系。创建会话得到随机访问令牌，后续请求携带 Authorization: Bearer <accessToken>。学习者编号由服务端解析令牌取得；客户端传 learnerId 不能改变身份。令牌只在创建时返回，前端在本地演示的同一浏览器持久保存令牌，刷新和再次打开可继续个人练习；退出清除令牌。换设备、清空浏览器凭证或凭证过期不能自动找回旧档案，正式账号与跨设备同步后置。示例中的 demo-token-placeholder 不能用于实际认证。

匿名设备档案按30天活跃期维护，会话的实际expiresAt随有效请求滚动续期；超过有效期后不能自动认领旧数据。提交、任务、轨迹、证据、草稿、对话和错题卡均校验归属；资源不存在或属于其他人统一返回 RESOURCE_NOT_FOUND。开发者可用两份匿名档案测试隔离。将来增加正式登录时替换会话签发层，已有业务资源归属规则继续适用。

当前业务后端仅公开精确健康路径的 GET/HEAD 和 `POST /api/sessions`。路径须使用契约中的规范形式，编码路径段、矩阵参数、重复斜杠和点段别名返回 400；查询参数仍按正常 URL 编码。除公开入口外的请求统一先校验身份和正文限制。并发续期不会缩短已保存到期时间；临时存储故障返回 `503 SERVICE_UNAVAILABLE`，`error.retryable=true`。

### 请求头与幂等


| 请求头 | 适用范围 | 约定 |
|---|---|---|
| Authorization | 除创建匿名会话外 | Bearer 令牌；内部执行器使用独立服务凭证 |
| Idempotency-Key | 所有有副作用的外部 POST | 必填，8—64 位字母数字或连字符；用户一次动作生成一键 |
| X-Request-Id | 所有接口，可选 | 1—64 位字母数字或连字符；不合法则服务端新建；响应始终返回 requestId |
| Content-Type | 有 JSON 请求体 | application/json；外部正文最多256 KiB，内部执行请求上限4 MiB见8.1 |


幂等键按“当前身份＋HTTP 方法＋具体路径＋键”分组，创建会话按临时客户端标识 X-Client-Id（随机 8—64 位标识）分组。服务端保存规范化请求摘要、HTTP 状态与响应 24 小时；同键同体重放原响应，同键异体返回 IDEMPOTENCY_CONFLICT；正在受理时返回 409 REQUEST_IN_PROGRESS 并带 Retry-After: 1。完成幂等登记与任务入库必须处于同一事务，网络重试不重复创建任务或学习事件。PUT 题意、代码草稿与测试集采用版本检查，不要求幂等键。

列表使用不透明游标 cursor，可省略表示第一页；limit 默认 20、范围 1—100。响应固定为 items、nextCursor（结束为 null）、hasMore。排序为 createdAt 降序、id 降序，同页游标绑定筛选条件；题库按 id 升序。禁止把任意客户端排序字段拼入 SQL。

### 编号 版本与代码一致性

资源编号为 1—64 位 ASCII 字母数字、下划线或连字符；文档中的 s-101、t-101 等是便于阅读的示例。problemVersion、exerciseVersion、testVersion、revision、sequence 为非负安全整数，其中题意与测试版本从 1 开始。UTC 时间采用 ISO 8601；界面按本地时区显示。Java long 的 JSON 表达为十进制字符串，int 为 JSON 整数，浮点必须有限，字符串为 Unicode 文本，不接受 NaN 或 Infinity。

代码先统一 CRLF/CR 为 LF，保留其他字符和结尾换行，再按 UTF-8 求 SHA-256；codeHash 为 64 位小写十六进制。提交一经生成不可修改；编辑、应用建议或撤销后再次运行均创建新提交。后端保存并返回规范化 source，草稿与提交相互独立。前端按 submissionId 和 codeHash 关联结果，不以“最新到达”覆盖当前编辑器。

辅导总预算为120秒。先读取已有证据，确需补充时最多调用一次受控runTests；maxToolRounds=1、maxToolCallsPerRound=1、maxToolCalls=1，工具执行与模型生成共用截止时间。反例与回放仅由用户按钮发起，模型可以建议操作。请求默认最多 120 次/分钟/会话；每个学习者同时最多 2 个非终态重任务（运行、反例、追踪、辅导与题意提取合计，工具子任务计入父任务预算不重复占名额），队列上限服务端配置。超限返回 429 并给出 Retry-After。数值是初始配置，实际限额由 capabilities 返回；客户端不能通过请求增加资源预算。

## 2 公共数据结构 状态与错误码

### 统一响应

成功时 HTTP 200 表示查询或同步更新，201 表示已创建资源，202 表示异步任务已受理；code 都为 OK。失败时使用对应 HTTP 错误状态，禁止把业务失败全部包装为 HTTP 200。requestId 与响应头 X-Request-Id 一致。


```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "taskId": "t-101",
    "type": "RUN",
    "state": "QUEUED",
    "submissionId": "s-101",
    "codeHash": "0aed26e876bbb6ba552bfbd9d868ca4a5cea21e6a1ebc77fef7dfda7d2854746",
    "problemId": "binary-search-01",
    "problemVersion": 1,
    "createdAt": "2026-12-05T08:00:00Z",
    "resultRef": null,
    "sourceType": "CURATED",
    "exerciseId": null,
    "exerciseVersion": null,
    "testVersion": 1
  },
  "requestId": "req-101"
}
```


```json
{
  "code": "VALIDATION_ERROR",
  "message": "请求参数不合法",
  "data": null,
  "error": {
    "retryable": false,
    "details": [
      {
        "field": "scope",
        "reason": "只能为 COMPILE、CUSTOM、SAMPLE、ALL 或 USER_TESTS"
      }
    ]
  },
  "requestId": "req-102"
}
```


message 用于友好展示，前端逻辑只依赖 code。error.details 为字段定位列表，可为空；不返回宿主机路径、密钥或服务堆栈。基础设施异常可重试，语法错误与答案错误是执行结果，不是 HTTP 参数错误。


| HTTP | code | 含义与处理 |
|---|---|---|
| 400 | VALIDATION_ERROR | 缺字段、未知字段、格式或取值不合法；修正请求 |
| 400 | INPUT_INVALID | 题目输入违反长度、排序、唯一性等约束 |
| 401 | AUTH_REQUIRED / SESSION_EXPIRED | 令牌缺失或失效；建立有效会话 |
| 403 | FEATURE_DISABLED | 能力开关关闭；刷新 capabilities |
| 404 | RESOURCE_NOT_FOUND | 无此资源或无权访问；不自动重试 |
| 409 | VERSION_CONFLICT | 草稿 revision 或当前题意/测试版本不符；读取最新版并合并 |
| 409 | IDEMPOTENCY_CONFLICT | 相同键对应不同请求；为新动作换键 |
| 409 | REQUEST_IN_PROGRESS | 同键请求处理中；按 Retry-After 重试原请求 |
| 409 | CONTEXT_MISMATCH | 提交、题意与测试版本、输入、轨迹或证据不对应 |
| 409 | TASK_NOT_READY | 结果尚未生成；查询任务 |
| 409 | CAPABILITY_UNSUPPORTED | 该来源、入口或语言不支持指定能力 |
| 409 | EXERCISE_NOT_CONFIRMED / TEST_VERSION_MISMATCH | 题意未确认或测试集不属于指定题意版本 |
| 409 | NO_COMPARABLE_CASES | 没有至少一条已确认且具有期望输出的用例 |
| 409 | ORACLE_UNAVAILABLE / REFERENCE_UNAVAILABLE | 缺少可信反例依据或审核参考解 |
| 409 | EXTRACTION_STALE | 提取依据的题面草稿已改变，请重提取或人工重新确认 |
| 413 | PAYLOAD_TOO_LARGE | 正文、代码或输入超过限制 |
| 422 | EVIDENCE_INVALID | 证据失效、失败或不符合当前上下文 |
| 429 | RATE_LIMITED / QUEUE_FULL | 请求频率或任务容量超限；遵从 Retry-After |
| 500 | INTERNAL_ERROR | 内部异常；凭 requestId 定位，retryable 通常 false |
| 502 | MODEL_UNAVAILABLE / RUNNER_UNAVAILABLE | 模型或执行器不可用；保留代码，有限重试 |
| 503 | SERVICE_UNAVAILABLE | 服务暂不可用；有限重试 |


工具专用异步错误 TOOL_BUDGET_EXCEEDED 表示调用次数或时间预算不足；MODEL_OUTPUT_INVALID 表示结构修正后仍无有效回复，两者默认retryable=false。执行器的专用错误在相应章节列出。异步受理后发生错误，最初的 HTTP 202 不变，失败通过 Task.error 和工具结果返回；不会事后改写为另一次 HTTP 响应。


### 任务状态与程序结论


| 维度 | 允许值 | 语义 |
|---|---|---|
| Task.state | QUEUED / RUNNING / SUCCEEDED / FAILED / CANCELLED / TIMED_OUT | 后台工作是否完成；SUCCEEDED 不代表学生答案正确 |
| toolStatus | SUCCESS / FAILED / CANCELLED / TIMED_OUT | 一次工具调用自身的结果 |
| verdict | PASSED_TESTS / PASSED_USER_TESTS / EXPECTED_MISMATCH / WRONG_ANSWER / COMPILE_ERROR / RUNTIME_ERROR / TIME_LIMIT / MEMORY_LIMIT / OUTPUT_LIMIT / INCOMPLETE / NOT_APPLICABLE | 学生代码的判定；只有 ALL 完整测试通过才可 PASSED_TESTS |
| executionStatus | NOT_RUN / COMPLETED / COMPILE_ERROR / RUNTIME_ERROR / TIME_LIMIT / MEMORY_LIMIT / OUTPUT_LIMIT | 单次编译或执行的事实，不等同正式判题 |
| completionMode | NOT_COMPLETED / INDEPENDENT / ASSISTED / AFTER_REFERENCE | 学习完成方式；由服务端事件计算 |


允许 QUEUED → RUNNING → SUCCEEDED 或 FAILED；调度拒绝或执行器不可用时也允许 QUEUED → FAILED；QUEUED/RUNNING 可转 CANCELLED 或 TIMED_OUT。终态不可再改变。取消请求事务中先把父任务置 CANCELLED 并使执行租约失效，再发出终止；cleanupState 为 PENDING/CLEANED/FAILED，单独记录资源回收进度。任务被取消后到达的 worker 结果只留审计，不更新业务证据或学习完成状态。若完成事务先提交，取消返回已有终态及 cancelApplied:false。

单个学生程序超过运行上限得到 verdict=TIME_LIMIT，判题工作正常完成时 Task.state=SUCCEEDED。编译错误同理。工作进程整体崩溃为 FAILED；任务总时限耗尽且不能正常结算为 TIMED_OUT 与 INCOMPLETE。搜索预算正常耗尽但已保存搜索结论为 SUCCEEDED，未找到反例只说明本次搜索未发现。取消与失败不伪造通过结果。

### 统一上下文与入口

三个入口使用同一个 ContextRef，字段平铺在提交、任务、证据、运行结果和轨迹清单中。代码提交请求必须填写全部六个字段，不适用者显式null。EXERCISE_EXTRACT发生在确认前，仅此类任务允许CUSTOM的exerciseVersion/testVersion为null，并携exerciseId与sourceDraftRevision；CUSTOM执行提交仍必须引用已确认的正版本。客户端不能自行声明高信任来源；所有资源均由后端按当前档案校验。

| 字段 | 类型与必填 | 条件 |
|---|---|---|
| sourceType | enum 必填 | CURATED、CUSTOM、FREE_CODE |
| problemId、problemVersion | string或null、int或null 必填 | CURATED 必须是已发布题目及正版本；其余为null |
| exerciseId、exerciseVersion | string或null、int或null 必填 | CUSTOM 必须是本人已确认练习及正版本；其余为null |
| testVersion | int或null 必填 | CURATED/CUSTOM 固定测试版本，必须绑定相应题意版本；FREE_CODE为null |

EntrySpec 字段全部必有：mode 为 JAVA_METHOD、JAVA_MAIN 或 EXPLAIN_ONLY；className、methodName、returnType 为string或null；parameters为Parameter数组，每项{name:string,type:string}。JAVA_METHOD 固定public class Solution和一个public static方法；名称为合法Java标识符，参数顺序以parameters为准；允许int、long、boolean、String以及一维int[]、long[]、String[]，返回允许的标量或一维数组，首轮不接受null返回值。JAVA_MAIN固定Main.main(String[] args):void，input为{stdin:string}，比较stdout字符串。EXPLAIN_ONLY仅FREE_CODE，入口字段null、parameters=[]，允许不完整片段，不能编译、运行或追踪。

JAVA_METHOD 使用具名JSON对象输入，参数必须齐全且无额外字段；long及long[]元素用十进制字符串，范围由Java long及题目限制共同约束。JAVA_MAIN的stdin为UTF-8字符串，一次性写入后关闭输入流，不支持多轮交互会话；服务端不执行用户命令；stdin外其他字段拒绝。首轮只接收单文件、单线程、无第三方依赖Java，完整工程、网络应用、任意反射入口和多文件上传不在范围内。C保留能力开关，首轮不要求实现C自定义入口；未开放返回FEATURE_DISABLED。

EntrySpec来源：CURATED由题库锁定，提交中必须与题库相同；CUSTOM由用户确认的exerciseVersion锁定；FREE_CODE由用户选JAVA_MAIN、受支持JAVA_METHOD或EXPLAIN_ONLY，后端校验其允许值。不能通过entrySpec改变classpath、编译参数或容器命令。

```json
{
  "sourceType": "CUSTOM",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": "ex-101",
  "exerciseVersion": 1,
  "testVersion": 1
}
```

```json
{
  "mode": "JAVA_METHOD",
  "className": "Solution",
  "methodName": "countSubarrays",
  "parameters": [
    {
      "name": "nums",
      "type": "int[]"
    },
    {
      "name": "k",
      "type": "int"
    }
  ],
  "returnType": "int"
}
```

### GET上下文与固定Schema子集

需要完整上下文的GET接口使用以下ContextQuery规则；不要把JSON的null转为字符串传入URL。

| 参数 | 类型与必填 | 条件 |
|---|---|---|
| sourceType | CURATED/CUSTOM/FREE_CODE，必填 | 当前来源 |
| problemId/problemVersion/testVersion | string/int/int，CURATED必填 | 公开且真实关联的精选版本 |
| exerciseId/exerciseVersion/testVersion | string/int/int，CUSTOM必填 | 本人已确认且真实关联的私人版本 |
| 不适用的资源字段 | 禁止提供 | FREE_CODE省略全部题目及版本字段；其他来源省略另一类资源字段 |

ContextQuery解析后由后端补齐为六字段ContextRef；未知query字段、字符串“null”、不完整组合均为VALIDATION_ERROR；版本关系错误为TEST_VERSION_MISMATCH，无资源或越权为RESOURCE_NOT_FOUND。

JAVA_METHOD按具名parameters生成输入schema；JAVA_MAIN固定stdin输入对象与stdout字符串输出，不将args作为用户输入字段。EXPLAIN_ONLY没有执行schema，不创建CUSTOM题意定义。首轮inputSchema/outputSchema只接受下表关键词；其他关键词一律VALIDATION_ERROR。后端同时检查EntrySpec、schema和实际数据，不能仅用模型生成schema决定允许类型。

| 使用位置 | 允许关键词及类型 | 精确规则 |
|---|---|---|
| JAVA_METHOD输入根 | type:string、properties:object、required:string[]、additionalProperties:boolean | 四项必填；type固定object；properties键与parameters名称完全一致，required包含且仅包含全部参数，无重复；additionalProperties固定false |
| JAVA_MAIN输入根 | 同上 | 不按EntrySpec的args生成schema；唯一属性stdin，其schema为string；required=["stdin"]；其余属性拒绝 |
| int标量及int[]元素 | type:string；minimum/maximum:int可选 | type固定integer；边界须在−2147483648至2147483647内，且minimum≤maximum；未写边界仍受Java int限制 |
| boolean标量 | type:string | 固定boolean，无其他关键词；首轮EntrySpec不接受boolean[] |
| String及String[]元素、MAIN输出 | type:string；minLength/maxLength:int可选 | 固定string；长度为Unicode码点数，0≤minLength≤maxLength；全局字节上限仍生效 |
| long及long[]元素 | type:string、pattern:string | 两项必填；type固定string，pattern只能为`^-?(0|[1-9][0-9]*)$`；后端再用Long.parseLong校验Java long范围。不接受自定义字符串数值边界或任意正则 |
| 一维数组 | type:string、items:object；minItems/maxItems:int可选 | type固定array；items只能是对应int、long或String的标量schema，不能再套array/object；0≤minItems≤maxItems；未写范围仍受全局输入大小约束 |
| JAVA_METHOD输出 | 对应returnType的标量或一维数组schema | 不接受object或null返回；类型必须与EntrySpec一致 |

type与items在其适用结构中必填，其他限制关键词可省略；不存在的可选边界按Java类型与全局限额处理。禁止$ref、$defs、oneOf、anyOf、allOf、not、任意format/enum、额外properties、嵌套对象与任意正则。pattern只允许long的上述固定形式；字符串长度与字节数是两个独立限制。允许关键词放错类型位置同样拒绝。排序、等长关系等精选领域规则由题目受控配置执行；CUSTOM只保存constraints文字，constraintSchema固定null，不据此自动搜索反例。精选题详情直接返回 constraintsText，页面使用该字段展示约束。个人题意读写使用 constraints。精选发布配置可用 equalLength 指定等长数组组，例如 `[["weights","values"]]`，输入登记和测试快照均检查该规则。

### 四种结果不能混用

| 来源和操作 | 结果字段 | 对用户显示 |
|---|---|---|
| CURATED 的 ALL 所有正式测试通过 | PASSED_TESTS；validationBasis=CURATED_SUITE | 通过精选题库的正式测试 |
| CUSTOM 的 USER_TESTS 所有已确认比较用例匹配 | PASSED_USER_TESTS；validationBasis=USER_CASES | 通过用户提供的测试用例，期望值仍来自用户确认 |
| 仅编译或一次普通运行完成 | NOT_APPLICABLE；executionStatus=COMPLETED | 编译成功或本次运行正常结束，不显示算法正确 |
| 搜索正常结束但未发现反例 | INCOMPLETE；found=false | 本次搜索未发现反例，不显示通过 |

CUSTOM比较不符使用EXPECTED_MISMATCH，说明“与所填期望不符”；用户期望本身可能错误，辅导应同时核对题意与用例。CURATED经审核比较器判错为WRONG_ANSWER。运行异常、时间和内存限制沿用公共执行枚举，不据正常退出推断算法正确。

USER_TESTS必须至少有1条comparisonEligible=true的用例；所有该版规定用例（包括观察用例）均执行完、没有执行错误，且所有比较用例matched=true，才返回PASSED_USER_TESTS。观察用例只展示实际结果，不能增加passed。完成方式completionMode与正确性依据分开：CUSTOM只记录本次完成方式和USER_CASES依据，首轮不计算稳定掌握；FREE_CODE不产生算法完成判定。

### 版本与期望来源

exerciseVersion表示用户确认的题意、入口和约束；testVersion表示一组不可变用例，并绑定一个exerciseVersion。两者分别在同一exerciseId内单调递增。修改题意先保存草稿再确认新版本，旧测试只作为候选，须重新校验和确认；修改用例的输入、期望、确认状态、比较规则或尾换行处理均只增加testVersion，不能原位改变旧测试集。提交固定完整ContextRef，代码修改增加submissionId；原运行、对话与证据保留原上下文。

恢复历史是复制选定题意和测试到新的exerciseVersion/testVersion，不覆盖历史，也不复制“已通过”状态。用户确认后的数据仍是个人内容，不自动进入公共题库。公共题库发布与可信oracle登记由受控审核流程或配置脚本完成，个人练习接口没有发布公共题目的权限。

TestCase固定字段：caseId:string、input:object、expectedProvided:boolean、expected:按入口类型或null、expectedSource:USER/MODEL_SUGGESTED/REVIEWED_REFERENCE或null、verificationStatus:UNVERIFIED/USER_CONFIRMED/REVIEWED、comparator:Comparator、comparisonEligible:boolean、suggestionId:string或null。无期望时expectedProvided=false、expected=null、expectedSource=null、comparisonEligible=false。有期望且已用户确认的CUSTOM用例为USER_CONFIRMED；查看或接受模型建议不会变成REVIEWED。

Comparator固定为{type:EXACT_JSON/EXACT_TEXT,ignoreOneFinalNewline:boolean}。JAVA_METHOD只用EXACT_JSON，ignoreOneFinalNewline=false，按声明类型比较数组及标量；JAVA_MAIN用EXACT_TEXT，先把CRLF/CR转LF，可由用户明确确认是否仅忽略一个末尾LF（默认true），不忽略其他空格或空行。首轮不开放任意比较代码、浮点误差或模型判题。精选题同样使用这两类精确比较，选用唯一答案或题面明确规定的规范输出，不将多解性质判定列入本轮验收。

TestCaseWrite用于用户请求：caseId为已有用例必填、新用例可省略；input、expectedProvided、expected、comparator、userConfirmed均必填；suggestionId可选。用户不能传expectedSource、verificationStatus、comparisonEligible或oracleStatus。已有caseId且input、expected、expectedProvided未变化时，服务端继承原expectedSource与suggestionId，省略suggestionId不能洗掉模型来源；若主动提供不同suggestionId则拒绝。新增用例或实质改值且无suggestionId时记USER；合法suggestionId必须指向本人该题意草稿的提取建议，input、expected与expectedProvided须与建议快照一致，来源记MODEL_SUGGESTED。用户实质修改建议的输入或期望并省略suggestionId时，新版本记USER，旧版本原来源继续保留；expectedProvided=true时保存入正式个人TestSet必须userConfirmed=true，只赋USER_CONFIRMED；尚未确认的模型期望只留在testSuggestions，不能静默进入比较。观察用例expectedProvided=false允许userConfirmed=false，verificationStatus=UNVERIFIED。私有接口提交REVIEWED或REVIEWED_REFERENCE一律VALIDATION_ERROR，模型建议始终保留来源记录。

### 常用返回对象


| 对象 | 字段与类型 | 约定 |
|---|---|---|
| ContextRef | sourceType:SourceType；problemId/exerciseId:string或null；problemVersion/exerciseVersion/testVersion:int或null | 代码提交按本章来源条件；未确认提取任务例外见下文 |
| Task | taskId:string；type:TaskType；state:TaskState；submissionId/codeHash:string或null；ContextRef；createdAt:Timestamp；startedAt/finishedAt:Timestamp或null；progress:Progress；resultRef:ResultRef或null；error:TaskError或null；cleanupState:CleanupState | 精简创建响应可省略startedAt/finishedAt/progress/error/cleanupState；EXERCISE_EXTRACT另有sourceDraftRevision:int，其余任务不返回该字段 |
| Submission | ContextRef；submissionId/source/codeHash:string；language:java/c；entrySpec:EntrySpec；parentSubmissionId:string或null；createdAt:Timestamp | 完整不可变代码；source 1—65536 UTF-8字节；父提交仅同来源资源，可跨版本 |
| InputRecord | ContextRef；inputRef/submissionId:string；value:object；origin:CUSTOM/SAMPLE/USER_CASE/COUNTEREXAMPLE；createdAt:Timestamp | value按EntrySpec与确认约束校验；用户可读输入不含隐藏测试 |
| Evidence | ContextRef；evidenceId/taskId/toolName:string；toolStatus:ToolStatus；verdict:Verdict；submissionId/codeHash/runnerVersion:string或null；data:object或null；durationMs:int；truncated:boolean；error:TaskError或null | 代码工具必须有真实关联；首轮仅执行及辅导工具；不提供检索或推荐Evidence |
| Page<T> | items:T[]；nextCursor:string或null；hasMore:boolean | 空页items=[]；列表结束nextCursor=null |
| Diagnostic | severity:ERROR/WARNING；code/message/source:string；line/column:int或null | 行列从1起，不可定位null；source仅学生文件名 |
| RunResult | ContextRef；scope:RunScope；executionStatus:ExecutionStatus；verdict:Verdict；validationBasis:ValidationBasis；summary:RunSummary；cases:CaseResult[]；diagnostics:Diagnostic[]；stdout/stderr:string；outputTruncated:boolean；durationMs:int | 即使测试未运行也返回summary与空cases；失去结果时Evidence.data可null |
| RunSummary | total/executed/passed/comparisonTotal/compared/matched/observationTotal:int | 均非负；passed=matched；matched≤compared≤comparisonTotal；executed≤total；observationTotal=total-comparisonTotal |
| CaseResult | caseId:string；visibility:PUBLIC/HIDDEN；inputRef:string或null；expectedProvided:boolean；expected:JsonValue或null；expectedSource:ExpectedSource或null；verificationStatus:VerificationStatus；comparisonEligible:boolean；actual:Actual或null；matched:boolean或null；verdict:Verdict | 观察用例不比较；隐藏用例可保留expectedProvided=true及来源标签，但inputRef/expected/actual因权限为null |
| CounterexampleResult | found:boolean；inputRef:string或null；input:object或null；expected:JsonValue或null；actual:Actual或null；failureVerdict:Verdict或null；failureSignature:string或null；confirmations:int；seed:string；candidatesTried:int；shrink:Shrink；stopReason:FOUND/EXHAUSTED/BUDGET_REACHED；oracle:Oracle；inputDomain:InputDomain | 未找到时输入与失败结果为null；无合法oracle根本不受理，不能返回猜测比较 |
| ExerciseDefinition | title/statement:string；entrySpec:EntrySpec；inputSchema/outputSchema:object；constraints:string[]；constraintsConfirmed:boolean；constraintSchema:null | inputSchema/outputSchema为受支持JSON Schema子集；constraints是文字要求；constraintSchema首轮CUSTOM固定null，领域语义保留文字，不驱动自动反例 |
| ExerciseView | exerciseId/ownerLearnerId/title:string；status:DRAFT/CONFIRMED；draftRevision:int；currentExerciseVersion/currentTestVersion:int或null；definition:ExerciseDefinition或null；testSet:TestSet或null；capabilities:ExerciseCapabilities；lastPracticedAt:Timestamp或null；practiceStatus:PracticeStatus；updatedAt:Timestamp | DRAFT时当前版本及definition/testSet为null；所有公开读取都验证owner |
| TestSet | testVersion/exerciseVersion:int；cases:TestCase[]；createdAt:Timestamp | 版本均为正整数；TestCase完整字段与请求TestCaseWrite见本章前节 |
| ExerciseCapabilities | compile/run/userTests/trace/prediction:boolean；counterexample:{enabled:boolean,reason:string或null} | DRAFT五项均false；已确认可开放compile/run/userTests/trace，prediction首轮固定false；CUSTOM的counterexample.enabled首轮固定false且reason说明未开放 |
| ExerciseSummary | exerciseId/title:string；status:DRAFT/CONFIRMED；currentExerciseVersion/currentTestVersion:int或null；lastPracticedAt:Timestamp或null；practiceStatus:PracticeStatus；updatedAt:Timestamp | 当前版本列表摘要，见3.7 |
| TaskSummary | taskId:string；type:RUN/COUNTEREXAMPLE/TRACE/TUTOR；state:TaskState；ContextRef；codeHash/submissionId:string；resultRef:ResultRef或null；createdAt:Timestamp | 已保存提交的任务历史，见5.5；不含EXERCISE_EXTRACT |
| ConversationSummary | conversationId:string；ContextRef；createdAt/updatedAt:Timestamp；lastSubmissionId:string或null | 对话列表，尚无消息时lastSubmissionId=null |

Task创建响应可精简为taskId/type/state/submissionId/codeHash/ContextRef/createdAt/resultRef；GET返回完整快照。代码相关对象必须携完整上下文；EXERCISE_EXTRACT只关联exerciseId、sourceDraftRevision，无提交时submissionId/codeHash为null。各接口的JSON示例展示data层；全部未声明为可选的返回字段必须存在，不适用用null或[]。对外隐藏测试inputRef/expected/actual均为null，但保留该用例属于审核测试的来源标签。

### 共享类型与嵌套对象

本节类型名用于各接口表。ID为1—64位资源编号string；codeHash为64位小写SHA-256字符串；Timestamp为UTC ISO 8601 string。int为安全JSON整数，版本从1开始，revision从0或首次返回值开始，耗时/计数非负。JsonValue只指已由入口类型和schema约束的JSON标量或数组，不允许任意可执行对象。

PracticeStatus=NOT_STARTED/IN_PROGRESS/USER_TESTS_MATCHED/NEEDS_ATTENTION。SourceType=CURATED/CUSTOM/FREE_CODE；TaskType=RUN/COUNTEREXAMPLE/TRACE/TUTOR/EXERCISE_EXTRACT；TaskState、ToolStatus、Verdict、ExecutionStatus及CleanupState沿用本章状态定义。RunScope=COMPILE/CUSTOM/SAMPLE/ALL/USER_TESTS；ValidationBasis=CURATED_SUITE/USER_CASES/OBSERVATION/NONE；ExpectedSource=USER/MODEL_SUGGESTED/REVIEWED_REFERENCE；VerificationStatus=UNVERIFIED/USER_CONFIRMED/REVIEWED。

| 嵌套类型 | 完整字段与类型 | 约束 |
|---|---|---|
| Progress | stage:string；completed:int；total:int或null | total未知可null；stage为QUEUED/COMPILE/EXECUTE/COMPARE/SEARCH/TRACE/MODEL/EXTRACT/FINISHED，按任务适用 |
| ResultRef | kind:EVIDENCE/TUTOR_REPLY/EXERCISE_EXTRACTION；id:string | id指向对应GET接口；无产物时整个resultRef=null |
| TaskError | code/message:string；retryable:boolean | 异步错误不带宿主堆栈；同步HTTP error另有details数组 |
| Actual | executionStatus:ExecutionStatus；value:JsonValue或null；stderr:string | 正常METHOD取声明返回，MAIN取stdout；未返回时value=null |
| Shrink | beforeSize/afterSize:int或null；attempts:int；metric:string | 未找到反例时大小null；metric说明长度或结构度量 |
| Oracle | oracleId:string；oracleVersion:int；oracleType:REVIEWED_REFERENCE；oracleStatus:REVIEWED | 仅服务端已审核配置，个人请求不能提供或提升此对象 |
| InputDomain | sourceType:CURATED；resourceId:string；resourceVersion/constraintVersion:int | 固定合法输入域；FREE_CODE没有此域 |
| Parameter | name/type:string | name合法Java标识符且同入口不重复；type见EntrySpec允许集合 |

每个对象列出的字段默认必有；明确“或null”才允许null。异常任务未执行时executionStatus=NOT_RUN，业务结果字段不凭空补0值。代码相关Task/Evidence/Trace都必须关联同一ContextRef与submissionId/codeHash；EXERCISE_EXTRACT的上下文例外只用于提取任务，不允许用未确认题意创建CUSTOM执行提交。未确认题面下的片段讲解可切换FREE_CODE，不产生正式练习结果。

个人题意的自然语言约束存为 constraints:string[]，精选详情返回 constraintsText。CUSTOM的constraintSchema首轮固定null。inputSchema负责允许范围内的数据形状与简单界限；排序、连通性等语义保留文字，不声称可自动验证。精选题的此类校验由已发布题目对应的受控配置提供。用户确认文字不等于系统已完成语义证明。

## 3 三个入口与自定义练习管理


### 3.1 创建匿名学习会话

`POST /api/sessions`

唯一不要求已有 Authorization 的业务接口；需 Idempotency-Key。


| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| displayName body | string 必填 | 1—24 字；仅展示，不作为认证 |
| X-Client-Id header | string 必填 | 见第 1 章，重试保持一致 |


返回：HTTP 201；sessionId、learnerId、accessToken 为 string，expiresAt 为 UTC 时间，displayName 为 string。


请求 JSON 示例。

```json
{
  "displayName": "演示同学A"
}
```


成功响应的 data 示例。

```json
{
  "sessionId": "ses-101",
  "learnerId": "l-101",
  "displayName": "演示同学A",
  "accessToken": "demo-token-placeholder",
  "expiresAt": "2027-01-04T08:00:00Z"
}
```


失败码：VALIDATION_ERROR、IDEMPOTENCY_CONFLICT。另适用第 2 章通用身份、限流和服务错误。


### 3.2 查看或退出当前会话

`GET / DELETE /api/sessions/current`

DELETE 无请求体，无需幂等键；重复携带已撤销令牌返回 401，前端仍按已退出处理。DELETE data 示例为 {"revoked":true}。


请求参数：无；身份从当前会话取得。


返回：GET HTTP 200 返回 sessionId、learnerId、displayName、expiresAt；DELETE HTTP 200 返回 revoked:boolean，立即撤销令牌。


成功响应的 data 示例。

```json
{
  "sessionId": "ses-101",
  "learnerId": "l-101",
  "displayName": "演示同学A",
  "expiresAt": "2027-01-04T08:00:00Z"
}
```


失败码：AUTH_REQUIRED、SESSION_EXPIRED。另适用第 2 章通用身份、限流和服务错误。


### 3.3 查询实际能力与限额

`GET /api/capabilities`

全局能力和题目能力必须同时允许才可使用；C 关闭时提交 c 返回 FEATURE_DISABLED。


请求参数：无；身份从当前会话取得。


返回：HTTP 200；languages 为能力对象数组，features 为布尔开关，limits 为资源上限。各数值为服务端实际配置。

兼容新增可选开关 `features.customExerciseDrafts:boolean` 和 `features.exerciseConfirmation:boolean`，客户端遇到缺失字段按 false 处理。前者表示 3.6—3.8 的草稿创建、查询与手动修改可用，后者表示 3.11 的题意确认及 3.7 的已确认版本查询可用。当前代码两项均为 true，默认不启用外部模型和执行器。`codeDrafts`、`submissions`、`submissionInputs`、`conversations` 分别表示代码草稿、提交、输入和对话服务。`modelTutor` 表示模型辅导已配置，缺少时允许仅返回事实；下方示例描述完整目标能力组合。当前可直接联调的请求见 [题意确认接口说明](exercise-confirmation.md)。

另新增兼容可选开关 `features.exerciseVersionManagement:boolean`，缺失按 false 处理。当前返回 true，表示 3.12—3.14 的独立测试维护、历史列表与恢复可用；完整请求、返回、错误和联调脚本见 [测试与历史接口说明](exercise-versions.md)。这些保存操作不运行代码，完整流程的 `customExercises` 取决于运行器配置。


成功响应的 data 示例。

```json
{
  "languages": [
    {
      "id": "java",
      "enabled": true,
      "compile": true,
      "run": true,
      "trace": true
    },
    {
      "id": "c",
      "enabled": false,
      "compile": false,
      "run": false,
      "trace": false
    }
  ],
  "features": {
    "courseRetrieval": false,
    "counterexample": true,
    "prediction": false,
    "customExercises": true,
    "customExerciseDrafts": true,
    "exerciseConfirmation": true,
    "exerciseVersionManagement": true,
    "freeCode": true,
    "exerciseExtraction": true,
    "algorithmViews": false,
    "recommendations": false,
    "masteryAssessment": false,
    "customCounterexample": false,
    "sse": false,
    "autonomousMultiTool": false
  },
  "limits": {
    "sourceBytes": 65536,
    "inputBytes": 16384,
    "concurrentTasks": 2,
    "compileMs": 10000,
    "runMs": 3000,
    "searchMs": 30000,
    "traceEvents": 800,
    "outputBytes": 65536,
    "tutorMs": 120000,
    "userCases": 30,
    "statementChars": 20000,
    "maxToolRounds": 1,
    "maxToolCallsPerRound": 1,
    "maxToolCalls": 1,
    "requestBytes": 262144
  }
}
```


失败码：SERVICE_UNAVAILABLE。另适用第 2 章通用身份、限流和服务错误。


### 3.4 列出题目

`GET /api/problems`


| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| language query | enum 可选 | java/c，省略不过滤 |
| difficulty query | enum 可选 | BASIC/CORE/ADVANCED |
| topicId query | string 可选 | 已登记知识点编号 |
| cursor/limit query | string/int 可选 | 通用分页 |


返回：HTTP 200；Page<ProblemSummary>。每项含 id、version、title、difficulty、topics:string[]、languages:string[]、capabilities:{run,judge,counterexample,trace,prediction}。


成功响应的 data 示例。

```json
{
  "items": [
    {
      "id": "binary-search-01",
      "version": 1,
      "title": "二分查找",
      "difficulty": "CORE",
      "topics": [
        "binary-search",
        "boundary"
      ],
      "languages": [
        "java"
      ],
      "capabilities": {
        "run": true,
        "judge": true,
        "counterexample": true,
        "trace": true,
        "prediction": false
      },
      "sourceType": "CURATED",
      "testVersion": 1
    }
  ],
  "nextCursor": null,
  "hasMore": false
}
```


失败码：VALIDATION_ERROR。另适用第 2 章通用身份、限流和服务错误。


### 3.5 读取指定精选题目版本

`GET /api/problems/{problemId}`

指定旧版本仍取该版本，不悄悄升级。首轮仅提供通用变量回放，不返回专门算法视图绑定。


| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| problemId path | string 必填 | 存在的题号 |
| version query | int 可选 | 正整数；省略取当前发布版 |
| language query | enum 必填 | java/c |


返回：HTTP 200；ProblemDetail 字段如下例。entrySpec为受控代码入口；inputSchema/outputSchema 为 JSON Schema 子集；constraintsText 补充排序等领域规则；examples 为公开输入与期望；template 为完整可编辑源代码；不返回参考解或隐藏测试。


成功响应的 data 示例。

```json
{
  "id": "binary-search-01",
  "version": 1,
  "title": "二分查找",
  "statement": "在升序且互异的整数数组中寻找目标，存在返回下标，不存在返回 -1。",
  "difficulty": "CORE",
  "language": "java",
  "inputSchema": {
    "type": "object",
    "required": [
      "nums",
      "target"
    ],
    "additionalProperties": false,
    "properties": {
      "nums": {
        "type": "array",
        "minItems": 0,
        "maxItems": 1000,
        "items": {
          "type": "integer",
          "minimum": -1000000,
          "maximum": 1000000
        }
      },
      "target": {
        "type": "integer",
        "minimum": -1000000,
        "maximum": 1000000
      }
    }
  },
  "outputSchema": {
    "type": "integer",
    "minimum": -1,
    "maximum": 999
  },
  "constraintsText": [
    "nums 必须严格递增",
    "返回值须与是否存在及对应下标一致"
  ],
  "examples": [
    {
      "input": {
        "nums": [
          1,
          3,
          5
        ],
        "target": 3
      },
      "expected": 1
    }
  ],
  "template": "public class Solution {\n    public static int search(int[] nums, int target) {\n        return -1;\n    }\n}\n",
  "topics": [
    "binary-search",
    "boundary"
  ],
  "capabilities": {
    "run": true,
    "judge": true,
    "counterexample": true,
    "trace": true,
    "prediction": false
  },
  "sourceType": "CURATED",
  "testVersion": 1,
  "entrySpec": {
    "mode": "JAVA_METHOD",
    "className": "Solution",
    "methodName": "search",
    "parameters": [
      {
        "name": "nums",
        "type": "int[]"
      },
      {
        "name": "target",
        "type": "int"
      }
    ],
    "returnType": "int"
  }
}
```


失败码：RESOURCE_NOT_FOUND、CAPABILITY_UNSUPPORTED。另适用第 2 章通用身份、限流和服务错误。


### 自定义练习资源规则

新增 /api/exercises 系列负责个人练习的题面、确认、测试集和历史；提交、输入、任务、运行、辅导、回放继续复用原路径。编辑题面草稿不会改变已确认版本，也不会使正在运行的旧提交失去历史含义。练习资源只属于当前匿名档案，公共题库仍通过 /api/problems 只读提供，个人接口不具备向题库发布的能力。

定义草稿最多20000字，首轮每套最多30条测试，每条输入最多16KiB、stdout或文本期望最多64KiB；同时整个序列化请求（含JSON字段、转义与外壳）最多256KiB。任一上限超出均拒绝并返回PAYLOAD_TOO_LARGE。整套测试不分片上传，超限须减少用例或内容后重新保存。保存测试采用整套替换：增添数组项是添加、保留caseId改值是修改、移除项是删除，单次事务生成一份新测试版本；不会原位修改旧用例。所有案例ID由服务端分配，新项不指定caseId。

TestSet={testVersion:int,exerciseVersion:int,cases:TestCase[],createdAt:UTC时间}。历史读取必须以exerciseVersion与testVersion成对指定，不允许测试版挂错题意版。ExerciseView中的definition/testSet/capabilities是所查询的那一版；currentExerciseVersion/currentTestVersion始终是资源当前指针，方便冲突提示。

### 3.6 创建个人练习草稿

`POST /api/exercises`



| 参数与位置 | 类型与必填 | 约束 |
|---|---|---|
| title body | string 必填 | 1—100字 |
| rawStatement body | string 必填 | 1—20000字原始题面 |
| language body | enum 必填 | 首轮java；c尚未开放 |
| entryMode body | enum 必填 | JAVA_METHOD/JAVA_MAIN |

返回：HTTP201；exerciseId、status=DRAFT、draftRevision=1、currentExerciseVersion/currentTestVersion=null、createdAt；后端保存原题面。

请求 JSON 示例。

```json
{
  "title": "和为K的连续子数组",
  "rawStatement": "给定可含负数的整数数组nums与整数k，统计和等于k的非空连续子数组数量。",
  "language": "java",
  "entryMode": "JAVA_METHOD"
}
```

成功响应的 data 示例。

```json
{
  "exerciseId": "ex-101",
  "status": "DRAFT",
  "draftRevision": 1,
  "currentExerciseVersion": null,
  "currentTestVersion": null,
  "createdAt": "2026-12-05T08:05:00Z"
}
```

错误码：VALIDATION_ERROR、FEATURE_DISABLED、PAYLOAD_TOO_LARGE；同时适用第 2 章通用身份、幂等、限流错误。

### 3.7 查询个人练习列表与具体版本

`GET /api/exercises 或 GET /api/exercises/{exerciseId}`

无请求体。单条未确认状态的rawStatement与结构化候选定义通过3.8的GET读取，原题面不丢失。

当前实现已支持确认后的当前详情与指定历史组合。历史详情的 `title/definition/testSet` 来自所选版本，`currentExerciseVersion/currentTestVersion` 始终指向资源当前版本；`draftRevision` 仍是当前草稿修订号。不存在或不匹配的版本组合返回 409 `TEST_VERSION_MISMATCH`，他人资源始终返回 404。查询历史只读旧快照，不执行恢复。

| 参数与位置 | 类型与必填 | 约束 |
|---|---|---|
| exerciseId path | string 单条必填 | 本人练习编号 |
| exerciseVersion/testVersion query | int 单条可选 | 一起省略取当前组合；一起提供读取历史组合；未确认资源不提供 |
| cursor/limit query | string/int 列表可选 | 通用分页 |
| status query | enum 列表可选 | DRAFT/CONFIRMED，题意确认状态 |
| q query | string 列表可选 | 1—100字；标题包含查询，按字面量匹配，不把用户的%或_当SQL通配符 |

返回：列表HTTP200为Page<ExerciseSummary>，每项exerciseId/title/status/currentExerciseVersion/currentTestVersion/lastPracticedAt/practiceStatus/updatedAt，类型见第2章。单条HTTP200返回ExerciseView；初次DRAFT时definition/testSet=null、capabilities仅可编辑/提取。practiceStatus由当前题意与测试版本的最新实际运行决定：无运行为NOT_STARTED；编译或普通运行成功为IN_PROGRESS；USER_TESTS完成并匹配为USER_TESTS_MATCHED；编译失败、异常或测试不匹配为NEEDS_ATTENTION。排队、取消和基础设施失败不覆盖最近实际运行状态。新题意/测试版本从NOT_STARTED开始，旧通过只留历史；lastPracticedAt为该练习最后一次实际执行终态时间，没有则null；可来自旧版本以支持最近练习排序，practiceStatus始终只依据当前版本。列表按lastPracticedAt降序（null后置），再updatedAt、exerciseId降序，覆盖通用排序。知识点筛选后置。

成功响应的 data 示例。

```json
{
  "exerciseId": "ex-101",
  "ownerLearnerId": "l-101",
  "title": "和为K的连续子数组",
  "status": "CONFIRMED",
  "draftRevision": 2,
  "currentExerciseVersion": 1,
  "currentTestVersion": 1,
  "definition": {
    "title": "和为K的连续子数组",
    "statement": "给定可含负数的整数数组nums与整数k，统计和等于k的非空连续子数组数量。",
    "entrySpec": {
      "mode": "JAVA_METHOD",
      "className": "Solution",
      "methodName": "countSubarrays",
      "parameters": [
        {
          "name": "nums",
          "type": "int[]"
        },
        {
          "name": "k",
          "type": "int"
        }
      ],
      "returnType": "int"
    },
    "inputSchema": {
      "type": "object",
      "required": [
        "nums",
        "k"
      ],
      "additionalProperties": false,
      "properties": {
        "nums": {
          "type": "array",
          "minItems": 0,
          "maxItems": 200,
          "items": {
            "type": "integer",
            "minimum": -1000,
            "maximum": 1000
          }
        },
        "k": {
          "type": "integer",
          "minimum": -200000,
          "maximum": 200000
        }
      }
    },
    "outputSchema": {
      "type": "integer",
      "minimum": 0,
      "maximum": 20100
    },
    "constraints": [
      "子数组必须连续且非空",
      "数组可以包含负数与0"
    ],
    "constraintsConfirmed": true,
    "constraintSchema": null
  },
  "testSet": {
    "testVersion": 1,
    "exerciseVersion": 1,
    "cases": [
      {
        "caseId": "uc-101",
        "input": {
          "nums": [
            1,
            -1,
            1
          ],
          "k": 1
        },
        "expectedProvided": true,
        "expected": 2,
        "expectedSource": "USER",
        "verificationStatus": "USER_CONFIRMED",
        "comparator": {
          "type": "EXACT_JSON",
          "ignoreOneFinalNewline": false
        },
        "comparisonEligible": true,
        "suggestionId": null
      }
    ],
    "createdAt": "2026-12-05T08:10:00Z"
  },
  "capabilities": {
    "compile": true,
    "run": true,
    "userTests": true,
    "trace": true,
    "prediction": false,
    "counterexample": {
      "enabled": false,
      "reason": "ORACLE_UNAVAILABLE"
    }
  },
  "updatedAt": "2026-12-05T08:10:00Z",
  "lastPracticedAt": null,
  "practiceStatus": "NOT_STARTED"
}
```

错误码：RESOURCE_NOT_FOUND、TEST_VERSION_MISMATCH、VALIDATION_ERROR；同时适用第 2 章通用身份、幂等、限流错误。

个人列表完整请求示例：`GET /api/exercises?q=连续&status=CONFIRMED&limit=20`，无请求体。上面的单条ExerciseView与下面的列表摘要使用不同返回类型。

```json
{
  "items": [
    {
      "exerciseId": "ex-101",
      "title": "和为K的连续子数组",
      "status": "CONFIRMED",
      "currentExerciseVersion": 1,
      "currentTestVersion": 2,
      "lastPracticedAt": "2026-12-05T08:22:00Z",
      "practiceStatus": "NEEDS_ATTENTION",
      "updatedAt": "2026-12-05T08:20:00Z"
    }
  ],
  "nextCursor": null,
  "hasMore": false
}
```

### 3.8 读取或修改题意草稿

`GET /api/exercises/{exerciseId}/draft 或 PUT /api/exercises/{exerciseId}/draft`

GET无请求体。PUT仅编辑可变草稿，不能改已确认题意；entrySpec及JSON schema按允许子集验证。应用提取时sourceDraftRevision应等于本次baseDraftRevision，模型结果不得覆盖用户后来编辑的草稿。

| 参数与位置 | 类型与必填 | 约束 |
|---|---|---|
| exerciseId path | string 必填 | 本人练习 |
| baseDraftRevision body | int PUT必填 | 匹配当前草稿修订号 |
| title/rawStatement body | string PUT必填 | 与创建限制一致 |
| definition body | ExerciseDefinition或null PUT必填 | 未整理可null，确认前需要完整字段 |
| extractionId body | string或null PUT必填 | 应用模型建议时必须为同草稿版本提取；手动填null |

返回：HTTP200；exerciseId/draftRevision/title/rawStatement/definition/extractionId/updatedAt；每次成功PUT递增draftRevision，GET返回同结构。

当前草稿阶段支持 `definition=null` 或完整的手动候选定义，手动保存时 `extractionId` 显式为 null，应用提取时提供本人该题面修订的真实编号并保留原文。候选定义只通过草稿接口返回，不改变资源详情中的已确认 definition、题意版本或测试版本。完整 HTTP 示例与可执行联调见 [个人练习草稿接口联调](exercise-drafts.md)。

请求 JSON 示例。

```json
{
  "baseDraftRevision": 1,
  "title": "和为K的连续子数组",
  "rawStatement": "给定可含负数的整数数组nums与整数k，统计和等于k的非空连续子数组数量。",
  "definition": {
    "title": "和为K的连续子数组",
    "statement": "给定可含负数的整数数组nums与整数k，统计和等于k的非空连续子数组数量。",
    "entrySpec": {
      "mode": "JAVA_METHOD",
      "className": "Solution",
      "methodName": "countSubarrays",
      "parameters": [
        {
          "name": "nums",
          "type": "int[]"
        },
        {
          "name": "k",
          "type": "int"
        }
      ],
      "returnType": "int"
    },
    "inputSchema": {
      "type": "object",
      "required": [
        "nums",
        "k"
      ],
      "additionalProperties": false,
      "properties": {
        "nums": {
          "type": "array",
          "minItems": 0,
          "maxItems": 200,
          "items": {
            "type": "integer",
            "minimum": -1000,
            "maximum": 1000
          }
        },
        "k": {
          "type": "integer",
          "minimum": -200000,
          "maximum": 200000
        }
      }
    },
    "outputSchema": {
      "type": "integer",
      "minimum": 0,
      "maximum": 20100
    },
    "constraints": [
      "子数组必须连续且非空",
      "数组可以包含负数与0"
    ],
    "constraintsConfirmed": true,
    "constraintSchema": null
  },
  "extractionId": "ext-101"
}
```

成功响应的 data 示例。

```json
{
  "exerciseId": "ex-101",
  "draftRevision": 2,
  "title": "和为K的连续子数组",
  "rawStatement": "给定可含负数的整数数组nums与整数k，统计和等于k的非空连续子数组数量。",
  "definition": {
    "title": "和为K的连续子数组",
    "statement": "给定可含负数的整数数组nums与整数k，统计和等于k的非空连续子数组数量。",
    "entrySpec": {
      "mode": "JAVA_METHOD",
      "className": "Solution",
      "methodName": "countSubarrays",
      "parameters": [
        {
          "name": "nums",
          "type": "int[]"
        },
        {
          "name": "k",
          "type": "int"
        }
      ],
      "returnType": "int"
    },
    "inputSchema": {
      "type": "object",
      "required": [
        "nums",
        "k"
      ],
      "additionalProperties": false,
      "properties": {
        "nums": {
          "type": "array",
          "minItems": 0,
          "maxItems": 200,
          "items": {
            "type": "integer",
            "minimum": -1000,
            "maximum": 1000
          }
        },
        "k": {
          "type": "integer",
          "minimum": -200000,
          "maximum": 200000
        }
      }
    },
    "outputSchema": {
      "type": "integer",
      "minimum": 0,
      "maximum": 20100
    },
    "constraints": [
      "子数组必须连续且非空",
      "数组可以包含负数与0"
    ],
    "constraintsConfirmed": true,
    "constraintSchema": null
  },
  "extractionId": "ext-101",
  "updatedAt": "2026-12-05T08:08:00Z"
}
```

错误码：VERSION_CONFLICT、EXTRACTION_STALE、INPUT_INVALID、VALIDATION_ERROR；同时适用第 2 章通用身份、幂等、限流错误。

### 3.9 请求系统提取题意

`POST /api/exercises/{exerciseId}/extractions`

后端用原题面抽取题意、参数、返回和约束，允许标记歧义；结果只保存为建议，不直接确认练习、不调用参考判题。模型不可用时用户仍可手动填写3.8。

| 参数与位置 | 类型与必填 | 约束 |
|---|---|---|
| exerciseId path | string 必填 | 本人练习 |
| draftRevision body | int 必填 | 精确指定当前题面草稿 |

返回：HTTP202；Task，type=EXERCISE_EXTRACT；submissionId/codeHash=null，sourceType=CUSTOM，exerciseId有值，未确认exerciseVersion/testVersion为null；resultRef.kind=EXERCISE_EXTRACTION。

请求 JSON 示例。

```json
{
  "draftRevision": 1
}
```

成功响应的 data 示例。

```json
{
  "taskId": "t-extract-101",
  "type": "EXERCISE_EXTRACT",
  "state": "QUEUED",
  "submissionId": null,
  "codeHash": null,
  "sourceType": "CUSTOM",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": "ex-101",
  "exerciseVersion": null,
  "testVersion": null,
  "sourceDraftRevision": 1,
  "createdAt": "2026-12-05T08:06:00Z",
  "resultRef": null
}
```

错误码：VERSION_CONFLICT、MODEL_UNAVAILABLE、QUEUE_FULL；同时适用第 2 章通用身份、幂等、限流错误。

#### 刷新后找回提取任务

`GET /api/exercises/{exerciseId}/extractions?draftRevision=1`

必填路径参数 `exerciseId` 为本人练习编号，查询参数 `draftRevision` 为当前草稿正整数修订号。使用 Bearer 身份，无请求体，不会重新调用模型。HTTP 200 返回当前修订最近发起的完整 Task 或 null，以及该修订最近一次成功的提取编号或 null。两者可以来自不同尝试。首次打开且尚未提取时，data 如下。

```json
{
  "exerciseId": "ex-101",
  "draftRevision": 1,
  "task": null,
  "latestExtractionId": null
}
```

有进行中的任务时，用 `task.taskId` 轮询第 5 章的任务接口。有成功结果时，用 `latestExtractionId` 按 3.10 读取，核对来源修订及 READY 状态再允许应用。400 VALIDATION_ERROR 表示参数错误，401 表示身份无效，404 RESOURCE_NOT_FOUND 表示不存在或无权读取，409 VERSION_CONFLICT 时重读草稿。

应用建议后，若下一次 PUT 只把 `constraintsConfirmed` 从 false 改为 true，仍按手动保存传 `extractionId=null`。后端返回保留的 extractionId，并允许新修订使用原 suggestionId。修改题面、入口或其他定义字段后不再沿用该关联。已经应用的提取显示 STALE，禁止重复应用。模型用例仍须按 3.11 显式确认。

### 3.10 读取题意提取结果

`GET /api/extractions/{extractionId}`

testSuggestions不是已确认TestSet，只用于用户审核；所有模型建议预期必须标MODEL_SUGGESTED/UNVERIFIED。未完成任务尚无该资源时TASK_NOT_READY；提取结果不会篡改用户原文。

| 参数与位置 | 类型与必填 | 约束 |
|---|---|---|
| extractionId path | string 必填 | 任务resultRef.id所指向的本人结果 |

返回：HTTP200；extractionId/exerciseId/sourceDraftRevision/proposedDefinition/fieldSources/ambiguities/testSuggestions/status/createdAt。fieldSources每项{field,origin:USER_TEXT/MODEL_INFERRED,quote:string或null}；歧义为{field,question}数组；status=READY/STALE（与当前草稿比对）。

成功响应的 data 示例。

```json
{
  "extractionId": "ext-101",
  "exerciseId": "ex-101",
  "sourceDraftRevision": 1,
  "proposedDefinition": {
    "title": "和为K的连续子数组",
    "statement": "给定可含负数的整数数组nums与整数k，统计和等于k的非空连续子数组数量。",
    "entrySpec": {
      "mode": "JAVA_METHOD",
      "className": "Solution",
      "methodName": "countSubarrays",
      "parameters": [
        {
          "name": "nums",
          "type": "int[]"
        },
        {
          "name": "k",
          "type": "int"
        }
      ],
      "returnType": "int"
    },
    "inputSchema": {
      "type": "object",
      "required": [
        "nums",
        "k"
      ],
      "additionalProperties": false,
      "properties": {
        "nums": {
          "type": "array",
          "minItems": 0,
          "maxItems": 200,
          "items": {
            "type": "integer",
            "minimum": -1000,
            "maximum": 1000
          }
        },
        "k": {
          "type": "integer",
          "minimum": -200000,
          "maximum": 200000
        }
      }
    },
    "outputSchema": {
      "type": "integer",
      "minimum": 0,
      "maximum": 20100
    },
    "constraints": [
      "子数组必须连续且非空",
      "数组可以包含负数与0"
    ],
    "constraintsConfirmed": false,
    "constraintSchema": null
  },
  "fieldSources": [
    {
      "field": "statement",
      "origin": "USER_TEXT",
      "quote": "可含负数"
    },
    {
      "field": "inputSchema.properties.nums.maxItems",
      "origin": "MODEL_INFERRED",
      "quote": null
    }
  ],
  "ambiguities": [
    {
      "field": "inputSchema.properties.nums.maxItems",
      "question": "原题面没有长度上限，请确认200是否适合本次练习。"
    }
  ],
  "testSuggestions": [
    {
      "suggestionId": "sug-101",
      "input": {
        "nums": [
          1,
          -1,
          1
        ],
        "k": 1
      },
      "expectedProvided": true,
      "expected": 3,
      "expectedSource": "MODEL_SUGGESTED",
      "verificationStatus": "UNVERIFIED",
      "comparator": {
        "type": "EXACT_JSON",
        "ignoreOneFinalNewline": false
      },
      "comparisonEligible": false
    }
  ],
  "status": "READY",
  "createdAt": "2026-12-05T08:07:00Z"
}
```

错误码：RESOURCE_NOT_FOUND、TASK_NOT_READY；同时适用第 2 章通用身份、幂等、限流错误。

### 3.11 确认题意并保存首套测试

`POST /api/exercises/{exerciseId}/confirm`

用户需逐项确认输入输出、约束与入口，已保存definition.constraintsConfirmed必须为true，否则VALIDATION_ERROR。无测试时initialTests=[]仍创建空测试版，允许普通运行，USER_TESTS返回NO_COMPARABLE_CASES。题意修改后必须提交重新确认的initialTests，不暗自沿用旧用例；模型参数推测需要用户确认才成为个人练习要求。

当前实现已开放手动题意确认；上一段关于运行与 USER_TESTS 的行为是执行接入后的约定。默认配置的确认响应中 `compile/run/userTests/trace/prediction` 均为 false，`counterexample.enabled=false`，确认成功仅表示题意与测试数据保存成功。下方响应示例按当前能力返回；完整请求外壳和错误示例见 [题意确认接口联调](exercise-confirmation.md)。

请求头必须包含 `Authorization: Bearer <token>` 和 8—64 位字母、数字或连字符组成的 `Idempotency-Key`；本路径不接受 query 参数。相同身份、具体确认路径、幂等键与正文在 24 小时内重放原 201 响应，即使后来已修改草稿或再次确认。JSON 对象字段顺序不影响相等性，数组顺序和值参与比较；同键异体返回 409 `IDEMPOTENCY_CONFLICT`。并发重试在同一草稿记录上协调，原响应在事务提交后可读取。本接口当前同步完成确认，不使用任务受理的 REQUEST_IN_PROGRESS 响应。

| 参数与位置 | 类型与必填 | 约束 |
|---|---|---|
| exerciseId path | string 必填 | 本人练习 |
| baseDraftRevision body | int 必填 | 当前完整草稿修订号；正的 JSON 安全整数 |
| baseExerciseVersion body | int或null 必填 | 首次显式null；后续等于当前正题意版，不能省略 |
| baseTestVersion body | int或null 必填 | 首次显式null；后续等于当前正测试版，不能省略 |
| confirmed body | boolean 必填 | 必须true，用户确认提取/手工整理结果 |
| initialTests body | TestCaseWrite[] 必填 | 0—30条；新题意的测试需重新明确确认 |

返回：HTTP201；exerciseId、exerciseVersion、testVersion、definition、testSet、capabilities。原子生成题意与测试版；首次版本均为1。

再次确认按该练习已有最大编号分别生成新题意和测试版本，不覆盖历史。确认不增加 `draftRevision`；资源标题和入口以候选 `definition` 为准。题意、整套测试、当前指针和幂等响应在同一事务保存，任意用例校验失败时全部不写入。没有完整候选定义返回 409 `EXERCISE_NOT_CONFIRMED`；三项基线任一过期返回 409 `VERSION_CONFLICT`。

`initialTests` 必须包含本次完整集合，空数组明确表示无用例。首次不接受自填 `caseId`；再次确认只允许引用 `baseTestVersion` 中已有的编号且不能重复，新用例省略编号。输入和期望按已确认入口、Schema 和限额验证；JAVA_MAIN 保存原始文本，换行比较规则由后续执行实现。显式传入的 `suggestionId` 须来自该版草稿应用的提取结果，并且内容与原建议一致；保留旧用例且未改变输入、期望与 `expectedProvided` 时，服务端仍继承原来源。用户不得提交 `expectedSource/verificationStatus/comparisonEligible` 等服务端字段。

请求 JSON 示例。

```json
{
  "baseDraftRevision": 2,
  "baseExerciseVersion": null,
  "baseTestVersion": null,
  "confirmed": true,
  "initialTests": [
    {
      "input": {
        "nums": [
          1,
          -1,
          1
        ],
        "k": 1
      },
      "expectedProvided": true,
      "expected": 2,
      "comparator": {
        "type": "EXACT_JSON",
        "ignoreOneFinalNewline": false
      },
      "userConfirmed": true
    }
  ]
}
```

成功响应的 data 示例。

```json
{
  "exerciseId": "ex-101",
  "exerciseVersion": 1,
  "testVersion": 1,
  "definition": {
    "title": "和为K的连续子数组",
    "statement": "给定可含负数的整数数组nums与整数k，统计和等于k的非空连续子数组数量。",
    "entrySpec": {
      "mode": "JAVA_METHOD",
      "className": "Solution",
      "methodName": "countSubarrays",
      "parameters": [
        {
          "name": "nums",
          "type": "int[]"
        },
        {
          "name": "k",
          "type": "int"
        }
      ],
      "returnType": "int"
    },
    "inputSchema": {
      "type": "object",
      "required": [
        "nums",
        "k"
      ],
      "additionalProperties": false,
      "properties": {
        "nums": {
          "type": "array",
          "minItems": 0,
          "maxItems": 200,
          "items": {
            "type": "integer",
            "minimum": -1000,
            "maximum": 1000
          }
        },
        "k": {
          "type": "integer",
          "minimum": -200000,
          "maximum": 200000
        }
      }
    },
    "outputSchema": {
      "type": "integer",
      "minimum": 0,
      "maximum": 20100
    },
    "constraints": [
      "子数组必须连续且非空",
      "数组可以包含负数与0"
    ],
    "constraintsConfirmed": true,
    "constraintSchema": null
  },
  "testSet": {
    "testVersion": 1,
    "exerciseVersion": 1,
    "cases": [
      {
        "caseId": "uc-101",
        "input": {
          "nums": [
            1,
            -1,
            1
          ],
          "k": 1
        },
        "expectedProvided": true,
        "expected": 2,
        "expectedSource": "USER",
        "verificationStatus": "USER_CONFIRMED",
        "comparator": {
          "type": "EXACT_JSON",
          "ignoreOneFinalNewline": false
        },
        "comparisonEligible": true,
        "suggestionId": null
      }
    ],
    "createdAt": "2026-12-05T08:10:00Z"
  },
  "capabilities": {
    "compile": false,
    "run": false,
    "userTests": false,
    "trace": false,
    "prediction": false,
    "counterexample": {
      "enabled": false,
      "reason": "ORACLE_UNAVAILABLE"
    }
  }
}
```

错误码：VERSION_CONFLICT、EXERCISE_NOT_CONFIRMED、INPUT_INVALID、VALIDATION_ERROR、RESOURCE_NOT_FOUND、FEATURE_DISABLED、PAYLOAD_TOO_LARGE；同时适用第 2 章通用身份、幂等、限流错误。

### 3.12 维护个人测试用例

本节后端接口已实现；下面关于浏览器候选测试持久存储是前端接入约定，当前页面尚未接入。测试的保存与运行分开，当前保存不产生通过状态。

未确认测试编辑先保存在同一浏览器的本地持久存储，键包含learnerId、exerciseId、baseExerciseVersion、baseTestVersion；内容包括完整候选cases、编辑时间及来源suggestionId。刷新时先读取服务端当前版本：基线一致才提示恢复本地编辑，不一致展示合并选择，不自动覆盖。切换匿名档案不得加载另一档案的草稿；正式保存成功后清除对应本地草稿并采用新testVersion。此机制不做跨设备同步，清空浏览器存储会丢失未提交测试；服务端已确认版本仍按会话归属保存。



`PUT /api/exercises/{exerciseId}/tests`

此例把首条用户期望2改为3，同时新增nums=[0,0]、k=0、expected=3；题意仍为exerciseVersion=1，含两例的测试变为testVersion=2；原先基于版本1的“用户用例通过”留在历史，不能套用版本2。删除全部用例合法，但再次USER_TESTS会返回NO_COMPARABLE_CASES。PUT需版本锁，无需Idempotency-Key；网络重发发生版本冲突时先读取当前测试集核对。

| 参数与位置 | 类型与必填 | 约束 |
|---|---|---|
| exerciseId path | string 必填 | 本人已确认练习 |
| exerciseVersion body | int 必填 | 当前已确认题意版 |
| baseTestVersion body | int 必填 | 当前测试版；提交时原子比较 |
| cases body | TestCaseWrite[] 必填 | 完整新集合，0—30条；保留caseId修改，省略caseId新增，数组中移除代表删除 |

返回：HTTP201；返回新TestSet。每次成功保存均增加testVersion，旧版本不可变。comparisonEligible由用户确认、是否有期望及输入合法性计算。

当前实现中，`exerciseVersion/baseTestVersion` 均为必填的正 JSON 安全整数，`cases` 必须显式提供数组；无需幂等键，不接受 query 参数。按当前已确认定义校验全部用例，新增用例省略 `caseId`，已有编号须属于基线测试集合且不能重复。空数组明确删除本版全部用例，旧版本不变。校验、保存测试快照、更新当前指针及写入 `TESTS_UPDATED` 历史事件在同一事务完成；不增加题意版本，不修改草稿或 `draftRevision`。保存后 `practiceStatus=NOT_STARTED`，保留 `lastPracticedAt` 的原有实际练习时间。

草稿尚未确认时返回 409 `EXERCISE_NOT_CONFIRMED`；题意或测试基线过期统一返回 409 `VERSION_CONFLICT`。用例校验沿用 3.11，包括来源继承和字段禁止伪造；`error.details[].field` 使用 `cases[index]` 路径。模型建议应引用该题意来源草稿已应用的建议编号。网络重发 PUT 得到冲突时，应读取当前测试核对结果，不能自动替换基线再次覆盖。

请求 JSON 示例。

```json
{
  "exerciseVersion": 1,
  "baseTestVersion": 1,
  "cases": [
    {
      "caseId": "uc-101",
      "input": {
        "nums": [
          1,
          -1,
          1
        ],
        "k": 1
      },
      "expectedProvided": true,
      "expected": 3,
      "comparator": {
        "type": "EXACT_JSON",
        "ignoreOneFinalNewline": false
      },
      "userConfirmed": true
    },
    {
      "input": {
        "nums": [
          0,
          0
        ],
        "k": 0
      },
      "expectedProvided": true,
      "expected": 3,
      "comparator": {
        "type": "EXACT_JSON",
        "ignoreOneFinalNewline": false
      },
      "userConfirmed": true
    }
  ]
}
```

成功响应的 data 示例。

```json
{
  "testVersion": 2,
  "exerciseVersion": 1,
  "cases": [
    {
      "caseId": "uc-101",
      "input": {
        "nums": [
          1,
          -1,
          1
        ],
        "k": 1
      },
      "expectedProvided": true,
      "expected": 3,
      "expectedSource": "USER",
      "verificationStatus": "USER_CONFIRMED",
      "comparator": {
        "type": "EXACT_JSON",
        "ignoreOneFinalNewline": false
      },
      "comparisonEligible": true,
      "suggestionId": null
    },
    {
      "input": {
        "nums": [
          0,
          0
        ],
        "k": 0
      },
      "expectedProvided": true,
      "expected": 3,
      "comparator": {
        "type": "EXACT_JSON",
        "ignoreOneFinalNewline": false
      },
      "caseId": "uc-102",
      "expectedSource": "USER",
      "verificationStatus": "USER_CONFIRMED",
      "comparisonEligible": true,
      "suggestionId": null
    }
  ],
  "createdAt": "2026-12-05T08:20:00Z"
}
```

错误码：VERSION_CONFLICT、EXERCISE_NOT_CONFIRMED、TEST_VERSION_MISMATCH、INPUT_INVALID、VALIDATION_ERROR、FEATURE_DISABLED、PAYLOAD_TOO_LARGE；同时适用第 2 章通用身份、幂等、限流错误。

### 3.13 读取测试集与版本历史

`GET /api/exercises/{exerciseId}/tests 或 GET /api/exercises/{exerciseId}/history`

无请求体。eventType=CONFIRMED/DEFINITION_UPDATED/TESTS_UPDATED/RESTORED；历史只读且不拼接不对应的题意与测试版。代码与运行历史通过4.3按exerciseId查询。

本节两个后端接口已实现。首次确认写 `CONFIRMED`，再次确认写 `DEFINITION_UPDATED`，单独保存测试写 `TESTS_UPDATED`，恢复写 `RESTORED` 并记录原组合。仅编辑题意草稿不生成已确认版本历史；幂等重放也不重复写事件。V4 数据库迁移会给已有 V3 确认快照补入历史，保留原创建时间。

| 参数与位置 | 类型与必填 | 约束 |
|---|---|---|
| exerciseId path | string 必填 | 本人练习 |
| exerciseVersion/testVersion query | int tests可选 | 成对指定；省略取当前组合 |
| cursor/limit query | string/int history可选 | 通用分页 |

返回：tests HTTP200返回TestSet，完整示例见3.12；history HTTP200返回Page<ExerciseHistoryItem>。每项historyId、eventType、exerciseVersion、testVersion、restoredFrom（null或{exerciseVersion,testVersion}）、createdAt。

未确认资源读取 tests 返回 409 `EXERCISE_NOT_CONFIRMED`，读取 history 返回空页。tests 的两个版本参数须成对提供且为正安全整数，组合不存在或不匹配返回 409 `TEST_VERSION_MISMATCH`。history 按 `createdAt DESC, historyId DESC` 分页，limit 默认 20、范围 1—100；签名游标绑定当前身份、练习编号、页大小和历史查询用途，不能与练习列表游标互换。新增事件后从第一页刷新；不把分页当成冻结快照。所有读取均校验归属，其他人的资源返回 404。

成功响应的 data 示例。

```json
{
  "items": [
    {
      "historyId": "eh-102",
      "eventType": "TESTS_UPDATED",
      "exerciseVersion": 1,
      "testVersion": 2,
      "restoredFrom": null,
      "createdAt": "2026-12-05T08:20:00Z"
    },
    {
      "historyId": "eh-101",
      "eventType": "CONFIRMED",
      "exerciseVersion": 1,
      "testVersion": 1,
      "restoredFrom": null,
      "createdAt": "2026-12-05T08:10:00Z"
    }
  ],
  "nextCursor": null,
  "hasMore": false
}
```

错误码：RESOURCE_NOT_FOUND、EXERCISE_NOT_CONFIRMED、TEST_VERSION_MISMATCH、VALIDATION_ERROR；同时适用第 2 章通用身份、幂等、限流错误。

### 3.14 恢复某个历史组合为当前版本

`POST /api/exercises/{exerciseId}/restore`

恢复只建立新的已确认版本，不覆盖尚未确认的题意草稿或代码草稿。若要继续编辑恢复内容，先读取新版本，再带当前draftRevision写入题意草稿；不省略并发检查。恢复时重新校验允许的入口与输入；复制为exerciseVersion=2/testVersion=3并记录来源，不让编号回退。已通过状态与旧证据不复制。自定义反例首轮始终关闭；恢复不会自动获得此能力。

当前后端已实现本接口。必须携带 Bearer 身份和 `Idempotency-Key`，不接受 query 参数。四项版本字段均为必填正 JSON 安全整数，`confirmed` 必须为 true。复制题意与测试、更新指针、写 `RESTORED` 事件及保存幂等响应在同一事务完成；两个新版本分别取该练习各自最大编号加一，`draftRevision` 和草稿内容保持不变。复制前重新校验历史数据，保留用例编号、期望来源、核验等级与比较规则，不提升可信度；原版本和原证据不变，当前练习状态重置为 `NOT_STARTED`。

恢复的幂等作用域独立于确认路径，24 小时内相同身份、具体路径、键与规范化正文返回原 201，即使后来再次修改了版本；同键异体返回 409 `IDEMPOTENCY_CONFLICT`。本接口同步完成，并发恢复等待同一草稿记录锁后检查基线或重放，不使用异步任务的 `REQUEST_IN_PROGRESS`。当前基线不一致返回 409 `VERSION_CONFLICT`，源版本组合不存在或错配返回 409 `TEST_VERSION_MISMATCH`；DRAFT 返回 409 `EXERCISE_NOT_CONFIRMED`，越权统一 404。

| 参数与位置 | 类型与必填 | 约束 |
|---|---|---|
| exerciseId path | string 必填 | 本人练习 |
| fromExerciseVersion/fromTestVersion body | int 必填 | 历史真实关联组合 |
| baseExerciseVersion/baseTestVersion body | int 必填 | 当前指针，防并发覆盖 |
| confirmed body | boolean 必填 | 必须true，确认重用旧题意及用例 |

返回：HTTP201；exerciseId、exerciseVersion、testVersion、restoredFrom、needsNewSubmission=true。返回新版本后通过3.7/3.13取全文。

请求 JSON 示例。

```json
{
  "fromExerciseVersion": 1,
  "fromTestVersion": 1,
  "baseExerciseVersion": 1,
  "baseTestVersion": 2,
  "confirmed": true
}
```

成功响应的 data 示例。

```json
{
  "exerciseId": "ex-101",
  "exerciseVersion": 2,
  "testVersion": 3,
  "restoredFrom": {
    "exerciseVersion": 1,
    "testVersion": 1
  },
  "needsNewSubmission": true
}
```

错误码：VERSION_CONFLICT、EXERCISE_NOT_CONFIRMED、TEST_VERSION_MISMATCH、RESOURCE_NOT_FOUND、VALIDATION_ERROR、CAPABILITY_UNSUPPORTED、INPUT_INVALID、PAYLOAD_TOO_LARGE；同时适用第 2 章通用身份、幂等、限流错误。

### 3.15 首轮接口与后置能力

3.6—3.14新增个人题面与测试版本；/api/problems保留只读精选题库。三个入口复用提交、输入、运行、任务轮询、辅导与通用回放。sourceType=CUSTOM代表个人题目来源，run.scope=CUSTOM只表示单个手工输入。EXERCISE_EXTRACT复用任务快照但没有代码提交。草稿查找4.0、任务历史5.5和会话列表7.0补齐刷新与续练。

首轮实现本文件正文明确展开的接口。下表仅保留后置方向，相关能力开关固定false，不作为本轮功能验收，也不让客户端调用或模型注册这些工具；未来实现前另补参数与返回契约。

| 后置能力 | 保留方向或旧路径 | 首轮状态 |
|---|---|---|
| 二分/DP专门视图与绑定 | traces/{id}/bindings | algorithmViews=false；只显示通用真实变量 |
| 预测交互 | traces/{id}/predictions、predictions/{id} | prediction=false；不生成预测成绩 |
| 稳定掌握、个性化推荐及反馈 | learning/recommendations、learning/feedback | masteryAssessment=false、recommendations=false；只保留简单记录 |
| 课程检索与引用 | course片段接口、retrieveCourse工具 | courseRetrieval=false；TutorReply.sourceRefs=[] |
| 自定义自动反例与性质检查器 | CUSTOM counterexamples、PROPERTY_CHECKER/PROPERTY_VIOLATION | customCounterexample=false；个人用例只按精确规则比较 |
| C执行 | 语言适配器 | languages.c.enabled=false |
| SSE进度与补发 | tasks/{id}/events | sse=false；用任务轮询 |
| 多轮自主工具与分布式重试 | 连续工具调度、跨attempt接管 | autonomousMultiTool=false；单次受控runTests、单尝试执行 |
| 复杂工程与对象内部展开 | 多文件、依赖解析、集合结构图 | 不开放，仅支持已声明单文件入口与通用值快照 |

## 4 草稿 提交与输入


### 4.0 查找当前上下文的代码草稿

`GET /api/drafts/lookup`

每个档案、完整ContextRef和language只有一个草稿键；FREE_CODE首轮每种语言只有一个。服务端产生1—64位稳定不透明draftKey，不拼接长资源编号；GET不创建代码内容，exists=false时revision=0。再次刷新可按同一查询取回同一键。路由必须先匹配lookup再匹配动态draftKey。

| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| ContextQuery query | 按第2章，必填 | CUSTOM需已确认题意/测试版；不适用字段必须省略 |
| language query | enum，必填 | 首轮java；c关闭时FEATURE_DISABLED |

返回HTTP200：draftKey:string、exists:boolean、revision:int。无内容也返回稳定键，之后GET /api/drafts/{draftKey}仍为404，PUT使用baseRevision=0创建。当前上下文变化后先lookup新键，再由用户选择是否复制旧代码；旧草稿及其提交不改写。

完整请求示例：`GET /api/drafts/lookup?sourceType=CUSTOM&exerciseId=ex-101&exerciseVersion=1&testVersion=2&language=java`，无JSON请求体。

```json
{
  "draftKey": "draft-custom-102",
  "exists": false,
  "revision": 0
}
```

自由入口请求示例：`GET /api/drafts/lookup?sourceType=FREE_CODE&language=java`。

```json
{
  "draftKey": "draft-free-java",
  "exists": true,
  "revision": 3
}
```

错误码：VALIDATION_ERROR、RESOURCE_NOT_FOUND、EXERCISE_NOT_CONFIRMED、TEST_VERSION_MISMATCH、FEATURE_DISABLED；另适用第2章身份与服务错误。

### 4.1 读取与自动保存代码草稿

`GET /api/drafts/{draftKey} 或 PUT /api/drafts/{draftKey}`

GET无请求体，先经4.0获取草稿键。代码草稿与3.8题意草稿分开。draftKey固定归属用户、ContextRef和language，PUT不得改绑定，冲突返回CONTEXT_MISMATCH；只改代码和同来源允许的entrySpec。FREE_CODE切换JAVA_MAIN/JAVA_METHOD/EXPLAIN_ONLY须用户明确确认，保留同一草稿键，但后续执行产生新提交。题意或测试升级后，前端可以把代码复制到新的ContextRef草稿，需用户明确选择；不隐式把原提交及其结论迁移。

| 参数与位置 | 类型与必填 | 约束 |
|---|---|---|
| draftKey path | string 必填 | 4.0返回的稳定不透明编号，归属当前档案 |
| ContextRef body | 六字段 PUT必填 | 必须是存在且授权的版本；FREE_CODE字段按空值规则 |
| language/entrySpec body | enum/EntrySpec PUT必填 | 来源所允许的入口 |
| source body | string PUT必填 | 0—64KiB UTF-8 |
| baseRevision body | int PUT必填 | 新建0，修改匹配当前revision |

返回：HTTP200；draftKey、ContextRef、language、entrySpec、source、revision、updatedAt。GET无草稿返回404，前端使用模板或空编辑器。

请求 JSON 示例。

```json
{
  "sourceType": "CUSTOM",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": "ex-101",
  "exerciseVersion": 1,
  "testVersion": 1,
  "language": "java",
  "entrySpec": {
    "mode": "JAVA_METHOD",
    "className": "Solution",
    "methodName": "countSubarrays",
    "parameters": [
      {
        "name": "nums",
        "type": "int[]"
      },
      {
        "name": "k",
        "type": "int"
      }
    ],
    "returnType": "int"
  },
  "source": "public class Solution {\n    public static int countSubarrays(int[] nums, int k) {\n        int count = 0;\n        for (int value : nums) {\n            if (value == k) count++;\n        }\n        return count;\n    }\n}\n",
  "baseRevision": 0
}
```

成功响应的 data 示例。

```json
{
  "draftKey": "draft-custom-101",
  "sourceType": "CUSTOM",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": "ex-101",
  "exerciseVersion": 1,
  "testVersion": 1,
  "language": "java",
  "entrySpec": {
    "mode": "JAVA_METHOD",
    "className": "Solution",
    "methodName": "countSubarrays",
    "parameters": [
      {
        "name": "nums",
        "type": "int[]"
      },
      {
        "name": "k",
        "type": "int"
      }
    ],
    "returnType": "int"
  },
  "source": "public class Solution {\n    public static int countSubarrays(int[] nums, int k) {\n        int count = 0;\n        for (int value : nums) {\n            if (value == k) count++;\n        }\n        return count;\n    }\n}\n",
  "revision": 1,
  "updatedAt": "2026-12-05T08:11:00Z"
}
```

错误码：CONTEXT_MISMATCH、VERSION_CONFLICT、PAYLOAD_TOO_LARGE；同时适用第 2 章通用身份、幂等、限流错误。

### 4.2 创建不可变提交

`POST /api/submissions`

示例程序故意只统计单元素等于k，未统计全部连续子数组。CURATED使用题库EntrySpec；CUSTOM使用用户确认EntrySpec；FREE_CODE可选完整程序或EXPLAIN_ONLY片段。parentSubmissionId只是修改来源，不授权复用旧测试或证据。

| 参数与位置 | 类型与必填 | 约束 |
|---|---|---|
| ContextRef body | 六字段 必填 | 见2章；CUSTOM必须已确认并选择关联testVersion |
| language body | enum 必填 | java；候选c按开关 |
| entrySpec body | EntrySpec 必填 | 与该题意版本声明一致，FREE_CODE按允许范围 |
| source body | string 必填 | 1—65536 UTF-8字节 |
| parentSubmissionId body | string 可选 | 同来源同资源的历史提交，可跨题意或测试版本 |

返回：HTTP201；完整Submission。source先归一换行再算codeHash；语法错误可保存，留给编译结果说明。

请求 JSON 示例。

```json
{
  "sourceType": "CUSTOM",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": "ex-101",
  "exerciseVersion": 1,
  "testVersion": 1,
  "language": "java",
  "entrySpec": {
    "mode": "JAVA_METHOD",
    "className": "Solution",
    "methodName": "countSubarrays",
    "parameters": [
      {
        "name": "nums",
        "type": "int[]"
      },
      {
        "name": "k",
        "type": "int"
      }
    ],
    "returnType": "int"
  },
  "source": "public class Solution {\n    public static int countSubarrays(int[] nums, int k) {\n        int count = 0;\n        for (int value : nums) {\n            if (value == k) count++;\n        }\n        return count;\n    }\n}\n"
}
```

成功响应的 data 示例。

```json
{
  "sourceType": "CUSTOM",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": "ex-101",
  "exerciseVersion": 1,
  "testVersion": 1,
  "submissionId": "s-custom-101",
  "language": "java",
  "entrySpec": {
    "mode": "JAVA_METHOD",
    "className": "Solution",
    "methodName": "countSubarrays",
    "parameters": [
      {
        "name": "nums",
        "type": "int[]"
      },
      {
        "name": "k",
        "type": "int"
      }
    ],
    "returnType": "int"
  },
  "source": "public class Solution {\n    public static int countSubarrays(int[] nums, int k) {\n        int count = 0;\n        for (int value : nums) {\n            if (value == k) count++;\n        }\n        return count;\n    }\n}\n",
  "codeHash": "d404d0c39a9aed39b950f9a8e033fbb931278776f39db5444a43b72ce164488f",
  "parentSubmissionId": null,
  "createdAt": "2026-12-05T08:12:00Z"
}
```

错误码：EXERCISE_NOT_CONFIRMED、TEST_VERSION_MISMATCH、CONTEXT_MISMATCH、FEATURE_DISABLED、PAYLOAD_TOO_LARGE；同时适用第 2 章通用身份、幂等、限流错误。

### 4.3 查看提交及历史

`GET /api/submissions/{submissionId} 或 /api/submissions`

两个 GET 均无请求体；历史不按当前题目最新版重解释，恢复某次代码先读完整提交再写入草稿。


| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| submissionId path | string 单条必填 | 授权提交编号 |
| sourceType query | enum 列表可选 | CURATED/CUSTOM/FREE_CODE |
| problemId/exerciseId query | string 列表可选 | 按来源分别筛选同题或本人练习历史，不得同时提供 |
| cursor/limit query | string/int 列表可选 | 通用分页 |


返回：单条 HTTP 200 返回完整 Submission，字段和 source 见 4.2；列表 HTTP 200 返回 Page<SubmissionSummary>，Summary 为 Submission 去掉 source，可另含 latestTaskId:string或null。


单条查询 `GET /api/submissions/s-101` 的 data 如下。源码包含末尾换行。

```json
{
  "submissionId": "s-101",
  "codeHash": "0aed26e876bbb6ba552bfbd9d868ca4a5cea21e6a1ebc77fef7dfda7d2854746",
  "problemId": "binary-search-01",
  "problemVersion": 1,
  "language": "java",
  "parentSubmissionId": null,
  "createdAt": "2026-12-05T08:00:00Z",
  "sourceType": "CURATED",
  "exerciseId": null,
  "exerciseVersion": null,
  "testVersion": 1,
  "entrySpec": {
    "mode": "JAVA_METHOD",
    "className": "Solution",
    "methodName": "search",
    "parameters": [
      {
        "name": "nums",
        "type": "int[]"
      },
      {
        "name": "target",
        "type": "int"
      }
    ],
    "returnType": "int"
  },
  "source": "public class Solution {\n    public static int search(int[] nums, int target) {\n        int left = 0, right = nums.length - 1;\n        while (left <= right) {\n            int mid = left + (right - left) / 2;\n            if (nums[mid] == target) return mid;\n            if (nums[mid] < target) {\n                left = mid;\n            } else {\n                right = mid - 1;\n            }\n        }\n        return -1;\n    }\n}\n"
}
```

列表返回的 data 如下。

```json
{
  "items": [
    {
      "submissionId": "s-101",
      "codeHash": "0aed26e876bbb6ba552bfbd9d868ca4a5cea21e6a1ebc77fef7dfda7d2854746",
      "problemId": "binary-search-01",
      "problemVersion": 1,
      "language": "java",
      "parentSubmissionId": null,
      "createdAt": "2026-12-05T08:00:00Z",
      "latestTaskId": "t-101",
      "sourceType": "CURATED",
      "exerciseId": null,
      "exerciseVersion": null,
      "testVersion": 1,
      "entrySpec": {
        "mode": "JAVA_METHOD",
        "className": "Solution",
        "methodName": "search",
        "parameters": [
          {
            "name": "nums",
            "type": "int[]"
          },
          {
            "name": "target",
            "type": "int"
          }
        ],
        "returnType": "int"
      }
    }
  ],
  "nextCursor": null,
  "hasMore": false
}
```


失败码：RESOURCE_NOT_FOUND、VALIDATION_ERROR。另适用第 2 章通用身份、限流和服务错误。


### 4.4 保存并校验一次输入

`POST /api/submissions/{submissionId}/inputs`

同样数值用于新提交时重新建立inputRef，固定完整ContextRef；题目测试输入由后端登记origin=USER_CASE/SAMPLE。原始输入不跨来源、版本或提交挪用。


| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| submissionId path | string 必填 | 授权提交 |
| value body | object 必填 | CURATED/CUSTOM的JAVA_METHOD按确认inputSchema与可机检领域约束；FREE_CODE方法按EntrySpec类型与全局大小限制；JAVA_MAIN为{stdin:string}；EXPLAIN_ONLY禁止；最多16 KiB |


返回：HTTP 201；InputRecord。origin=CUSTOM；成功即表示输入合法，不表示程序正确。


请求 JSON 示例。

```json
{
  "value": {
    "nums": [
      1,
      3
    ],
    "target": 3
  }
}
```


成功响应的 data 示例。

```json
{
  "inputRef": "inp-101",
  "submissionId": "s-101",
  "problemId": "binary-search-01",
  "problemVersion": 1,
  "value": {
    "nums": [
      1,
      3
    ],
    "target": 3
  },
  "origin": "CUSTOM",
  "createdAt": "2026-12-05T08:00:01Z",
  "sourceType": "CURATED",
  "exerciseId": null,
  "exerciseVersion": null,
  "testVersion": 1
}
```


失败码：INPUT_INVALID、RESOURCE_NOT_FOUND、PAYLOAD_TOO_LARGE。另适用第 2 章通用身份、限流和服务错误。


### 4.5 读取已保存的公开输入

`GET /api/inputs/{inputRef}`

inputRef 为必填路径参数 string，1—64 位资源编号；无请求体。HTTP 200 返回 4.4 定义的完整 InputRecord，JSON 与 4.4 成功响应一致。只允许读取自己提交关联的 CUSTOM、SAMPLE、USER_CASE 或 COUNTEREXAMPLE 输入；隐藏测试输入及其他档案输入始终返回404 RESOURCE_NOT_FOUND。此接口用于刷新后的历史查看和重放准备，不改变输入。

### 4.6 自由代码的完整请求示例

复用POST /api/submissions，参数与4.2相同，下面给出FREE_CODE的JAVA_MAIN请求；HTTP201返回Submission，codeHash必须由规范化source真实计算。无题目来源字段全部null，不虚构题号。保存输入复用POST /api/submissions/{id}/inputs，运行用scope=CUSTOM，辅导与回放按相同submissionId关联。

```json
{
  "sourceType": "FREE_CODE",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": null,
  "exerciseVersion": null,
  "testVersion": null,
  "language": "java",
  "entrySpec": {
    "mode": "JAVA_MAIN",
    "className": "Main",
    "methodName": "main",
    "parameters": [
      {
        "name": "args",
        "type": "String[]"
      }
    ],
    "returnType": "void"
  },
  "source": "public class Main {\n    public static void main(String[] args) {\n        java.util.Scanner scanner = new java.util.Scanner(System.in);\n        int n = scanner.nextInt();\n        System.out.println(n * n);\n    }\n}\n"
}
```

成功响应的data示例。

```json
{
  "sourceType": "FREE_CODE",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": null,
  "exerciseVersion": null,
  "testVersion": null,
  "submissionId": "s-free-101",
  "language": "java",
  "entrySpec": {
    "mode": "JAVA_MAIN",
    "className": "Main",
    "methodName": "main",
    "parameters": [
      {
        "name": "args",
        "type": "String[]"
      }
    ],
    "returnType": "void"
  },
  "source": "public class Main {\n    public static void main(String[] args) {\n        java.util.Scanner scanner = new java.util.Scanner(System.in);\n        int n = scanner.nextInt();\n        System.out.println(n * n);\n    }\n}\n",
  "codeHash": "d295ee1f44915e81dad3cd0215d321d0378ead46ddd639d207f8ff01870094d9",
  "parentSubmissionId": null,
  "createdAt": "2026-12-05T08:30:00Z"
}
```

保存stdin的请求JSON，返回InputRecord字段与4.4相同，origin=CUSTOM、value保持此输入，ContextRef为上述FREE_CODE。

```json
{
  "value": {
    "stdin": "3\n"
  }
}
```

运行结果data示例。运行输入记录编号inp-free-101由前一步返回；stdout为真实程序输出示例，value与stdout一致。

```json
{
  "sourceType": "FREE_CODE",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": null,
  "exerciseVersion": null,
  "testVersion": null,
  "scope": "CUSTOM",
  "executionStatus": "COMPLETED",
  "verdict": "NOT_APPLICABLE",
  "validationBasis": "OBSERVATION",
  "summary": {
    "total": 1,
    "executed": 1,
    "passed": 0,
    "comparisonTotal": 0,
    "compared": 0,
    "matched": 0,
    "observationTotal": 1
  },
  "cases": [
    {
      "caseId": "custom-1",
      "visibility": "PUBLIC",
      "inputRef": "inp-free-101",
      "expectedProvided": false,
      "expected": null,
      "expectedSource": null,
      "verificationStatus": "UNVERIFIED",
      "comparisonEligible": false,
      "actual": {
        "executionStatus": "COMPLETED",
        "value": "9\n",
        "stderr": ""
      },
      "matched": null,
      "verdict": "NOT_APPLICABLE"
    }
  ],
  "diagnostics": [],
  "stdout": "9\n",
  "stderr": "",
  "outputTruncated": false,
  "durationMs": 75
}
```

不完整代码片段同样保存成Submission，但entrySpec.mode=EXPLAIN_ONLY；下例只用于解释，运行和回放接口返回409 CAPABILITY_UNSUPPORTED，不能自动补齐后冒称执行的是原片段。

```json
{
  "sourceType": "FREE_CODE",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": null,
  "exerciseVersion": null,
  "testVersion": null,
  "language": "java",
  "entrySpec": {
    "mode": "EXPLAIN_ONLY",
    "className": null,
    "methodName": null,
    "parameters": [],
    "returnType": null
  },
  "source": "for (int i = 0; i < nums.length; i++) {\n    sum += nums[i];\n}\n"
}
```

## 5 运行 任务 证据与轮询


### 5.1 编译 运行与按来源比较测试

`POST /api/submissions/{submissionId}/runs`

CURATED允许COMPILE/CUSTOM/SAMPLE/ALL；CUSTOM允许COMPILE/CUSTOM/USER_TESTS；FREE_CODE仅可执行入口允许COMPILE/CUSTOM；EXPLAIN_ONLY全部拒绝。scope=USER_TESTS使用提交锁定的testVersion，不临时取最新测试。无已确认比较用例返回NO_COMPARABLE_CASES。

| 参数与位置 | 类型与必填 | 约束 |
|---|---|---|
| submissionId path | string 必填 | 本人不可变提交 |
| scope body | enum 必填 | COMPILE/CUSTOM/SAMPLE/ALL/USER_TESTS |
| inputRef body | string 条件必填 | 仅CUSTOM必填，其余scope禁止 |

返回：HTTP202；Task，type=RUN。Task与Evidence及RunResult保留提交的全部ContextRef。读取任务resultRef后获取Evidence；data为RunResult。

请求 JSON 示例。

```json
{
  "scope": "USER_TESTS"
}
```

成功响应的 data 示例。

```json
{
  "taskId": "t-custom-101",
  "type": "RUN",
  "state": "QUEUED",
  "submissionId": "s-custom-101",
  "codeHash": "d404d0c39a9aed39b950f9a8e033fbb931278776f39db5444a43b72ce164488f",
  "sourceType": "CUSTOM",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": "ex-101",
  "exerciseVersion": 1,
  "testVersion": 1,
  "createdAt": "2026-12-05T08:12:01Z",
  "resultRef": null
}
```

错误码：NO_COMPARABLE_CASES、CAPABILITY_UNSUPPORTED、TEST_VERSION_MISMATCH、CONTEXT_MISMATCH、QUEUE_FULL；同时适用第 2 章通用身份、幂等、限流错误。


用户最初把期望误填为2，错误程序也返回2，运行结果应诚实地给出“通过用户提供的测试用例”，而不是算法正确。此例RunResult的data如下；实际值2由示例程序直接可核验，不能据这个通过状态将知识点记为已掌握。

```json
{
  "sourceType": "CUSTOM",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": "ex-101",
  "exerciseVersion": 1,
  "testVersion": 1,
  "scope": "USER_TESTS",
  "executionStatus": "COMPLETED",
  "verdict": "PASSED_USER_TESTS",
  "validationBasis": "USER_CASES",
  "summary": {
    "total": 1,
    "executed": 1,
    "passed": 1,
    "comparisonTotal": 1,
    "compared": 1,
    "matched": 1,
    "observationTotal": 0
  },
  "cases": [
    {
      "caseId": "uc-101",
      "visibility": "PUBLIC",
      "inputRef": "inp-custom-101",
      "expectedProvided": true,
      "expected": 2,
      "expectedSource": "USER",
      "verificationStatus": "USER_CONFIRMED",
      "comparisonEligible": true,
      "actual": {
        "executionStatus": "COMPLETED",
        "value": 2,
        "stderr": ""
      },
      "matched": true,
      "verdict": "NOT_APPLICABLE"
    }
  ],
  "diagnostics": [],
  "stdout": "",
  "stderr": "",
  "outputTruncated": false,
  "durationMs": 60
}
```

精选正式测试集必须非空，发布时核验；正式通过只可能出现在CURATED/ALL；SAMPLE全匹配仍为NOT_APPLICABLE，并展示样例匹配数量。CUSTOM普通运行只展示输入与实际值；其summary.comparisonTotal/compared/matched/passed均为0，observationTotal=total。COMPILE的summary各项为0。USER_TESTS观察用例expectedProvided=false、comparisonEligible=false、matched=null；其正常退出不增加passed。案例发生运行异常时executionStatus与verdict为对应异常，comparison未完成不计compared。

CURATED的ALL可以按首个已确认失败提前结束并返回已执行统计；USER_TESTS首轮逐条完成规定用例，个别执行失败继续下一条，在总预算耗尽时给INCOMPLETE，不能误报PASSED_USER_TESTS。任意scope任务取消或基础设施失败不生成通过结论。输出用于比较却超过64KiB时OUTPUT_LIMIT；仅调试日志展示截断用outputTruncated表示。

### 5.2 查询任务快照

`GET /api/tasks/{taskId}`


| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| taskId path | string 必填 | 授权任务 |


返回：HTTP 200；完整 Task。TUTOR结果kind=TUTOR_REPLY，EXERCISE_EXTRACT结果kind=EXERCISE_EXTRACTION，执行类kind=EVIDENCE；失败或尚未产出时 resultRef=null。


成功响应的 data 示例。

```json
{
  "taskId": "t-101",
  "type": "RUN",
  "state": "SUCCEEDED",
  "submissionId": "s-101",
  "codeHash": "0aed26e876bbb6ba552bfbd9d868ca4a5cea21e6a1ebc77fef7dfda7d2854746",
  "problemId": "binary-search-01",
  "problemVersion": 1,
  "createdAt": "2026-12-05T08:00:00Z",
  "resultRef": {
    "kind": "EVIDENCE",
    "id": "ev-101"
  },
  "startedAt": "2026-12-05T08:00:01Z",
  "finishedAt": "2026-12-05T08:00:04Z",
  "progress": {
    "stage": "FINISHED",
    "completed": 1,
    "total": 1
  },
  "error": null,
  "cleanupState": "CLEANED",
  "sourceType": "CURATED",
  "exerciseId": null,
  "exerciseVersion": null,
  "testVersion": 1
}
```


失败码：RESOURCE_NOT_FOUND。另适用第 2 章通用身份、限流和服务错误。


### 5.3 读取可信证据

`GET /api/evidence/{evidenceId}`

runTests是受控测试的审计名称；HTTP的scope=CUSTOM不等于模型允许填写CUSTOM参数。模型按来源开放SAMPLE/ALL/USER_TESTS，每次辅导最多调用一次。证据读取按类型过滤隐藏测试信息，内部完整日志不直接返回。


| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| evidenceId path | string 必填 | 当前学习者有权读取的证据 |


返回：HTTP 200；Evidence，工具字段详见工具章节。执行结果包含固定submissionId、codeHash、完整ContextRef和runnerVersion；不得由浏览器自行上传执行结论。


成功响应的 data 示例。

```json
{
  "evidenceId": "ev-101",
  "taskId": "t-101",
  "toolName": "runTests",
  "toolStatus": "SUCCESS",
  "verdict": "TIME_LIMIT",
  "submissionId": "s-101",
  "codeHash": "0aed26e876bbb6ba552bfbd9d868ca4a5cea21e6a1ebc77fef7dfda7d2854746",
  "problemVersion": 1,
  "runnerVersion": "java-21-r1",
  "data": {
    "scope": "CUSTOM",
    "executionStatus": "TIME_LIMIT",
    "verdict": "TIME_LIMIT",
    "summary": {
      "total": 1,
      "executed": 1,
      "passed": 0,
      "comparisonTotal": 0,
      "compared": 0,
      "matched": 0,
      "observationTotal": 1
    },
    "cases": [
      {
        "caseId": "custom-1",
        "visibility": "PUBLIC",
        "inputRef": "inp-101",
        "expected": null,
        "actual": {
          "executionStatus": "TIME_LIMIT",
          "value": null,
          "stderr": ""
        },
        "verdict": "TIME_LIMIT",
        "matched": null,
        "expectedProvided": false,
        "expectedSource": null,
        "verificationStatus": "UNVERIFIED",
        "comparisonEligible": false
      }
    ],
    "diagnostics": [],
    "stdout": "",
    "stderr": "",
    "outputTruncated": false,
    "durationMs": 3000,
    "sourceType": "CURATED",
    "problemId": "binary-search-01",
    "problemVersion": 1,
    "exerciseId": null,
    "exerciseVersion": null,
    "testVersion": 1,
    "validationBasis": "OBSERVATION"
  },
  "durationMs": 3100,
  "truncated": false,
  "error": null,
  "sourceType": "CURATED",
  "problemId": "binary-search-01",
  "exerciseId": null,
  "exerciseVersion": null,
  "testVersion": 1
}
```


失败码：RESOURCE_NOT_FOUND。另适用第 2 章通用身份、限流和服务错误。


### 5.4 取消任务

`POST /api/tasks/{taskId}/cancel`

取消TUTOR或EXERCISE_EXTRACT时同时取消其活跃模型请求与子任务；不再接受该轮模型的迟到回复。已终态任务返回原终态，cancelApplied=false；不会报“取消成功”却改变已完成结果。


| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| taskId path | string 必填 | 当前学习者的任务 |


返回：HTTP 200；taskId/state/cancelApplied/cleanupState。cancelApplied 表示本次是否赢得终态更新；资源清理由后端继续负责。


请求 JSON 示例。

```json
{}
```


成功响应的 data 示例。

```json
{
  "taskId": "t-102",
  "state": "CANCELLED",
  "cancelApplied": true,
  "cleanupState": "PENDING"
}
```


失败码：RESOURCE_NOT_FOUND、IDEMPOTENCY_CONFLICT。另适用第 2 章通用身份、限流和服务错误。


### 5.5 按提交查询任务历史

`GET /api/tasks`

查询本人指定提交的全部运行、反例、回放和辅导任务。即使同一提交重复运行，也能逐次找到结果；不依赖latestTaskId恢复历史。每项resultRef用于继续读取证据或回复，终态失败的error通过5.2完整快照读取。EXERCISE_EXTRACT没有submissionId，不属于此列表。

| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| submissionId query | string 必填 | 本人已保存提交 |
| type query | enum 可选 | RUN/COUNTEREXAMPLE/TRACE/TUTOR；省略取全部 |
| cursor/limit query | string/int 可选 | 通用分页，createdAt和taskId降序 |

返回HTTP200：Page<TaskSummary>，字段类型见第2章。无历史返回空items；不存在或越权提交返回404。

请求示例：`GET /api/tasks?submissionId=s-101&type=RUN&limit=20`，无JSON请求体。

```json
{
  "items": [
    {
      "taskId": "t-101",
      "type": "RUN",
      "state": "SUCCEEDED",
      "sourceType": "CURATED",
      "problemId": "binary-search-01",
      "problemVersion": 1,
      "exerciseId": null,
      "exerciseVersion": null,
      "testVersion": 1,
      "codeHash": "0aed26e876bbb6ba552bfbd9d868ca4a5cea21e6a1ebc77fef7dfda7d2854746",
      "submissionId": "s-101",
      "resultRef": {
        "kind": "EVIDENCE",
        "id": "ev-101"
      },
      "createdAt": "2026-12-05T08:00:00Z"
    }
  ],
  "nextCursor": null,
  "hasMore": false
}
```

错误码：VALIDATION_ERROR、RESOURCE_NOT_FOUND；另适用第2章身份、限流和服务错误。

### 5.6 任务轮询与页面恢复

收到202后每2秒GET /api/tasks/{taskId}，读取state/progress/resultRef；终态停止轮询。页面隐藏时暂停高频轮询，恢复可见后立即查快照；网络错误以2、4、8秒上限退避查询，不重新POST任务。幂等请求响应丢失时可用原键原体重放获取taskId。刷新后通过4.3找到提交，再通过5.5找到运行中及历史任务，恢复轮询、取消按钮和结果入口。

轮询只读取现有任务，取消规则见5.4。基础设施失败不自动接管执行尝试；用户重试时创建新task，旧任务保留。SSE与分布式自动重试属于3.15后置清单，首轮没有events订阅接口。

## 6 有限反例与通用回放


### 6.1 寻找并简化反例

`POST /api/submissions/{submissionId}/counterexamples`

首轮只为2—3道精选题启用反例，覆盖1—2类数组/二分输入形态，使用已核验参考解、输入范围与固定生成缩减策略。CUSTOM始终返回ORACLE_UNAVAILABLE，FREE_CODE返回CAPABILITY_UNSUPPORTED；两者仍可普通运行、讲解与测试建议。个人接口与模型均无权开启反例或写审核状态。确认同类失败至少2次后返回 found=true；不稳定输入不作为确定反例。服务端保存种子、搜索次数、策略/比较器版本及缩减记录；示例结果仅表示可采用的联调数据。


| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| submissionId path | string 必填 | 已开放反例的CURATED提交 |
| strategySet body | string 可选 | 题目登记的策略集；缺省题目默认 |
| seed body | string 可选 | 十进制无符号64位数；省略由服务端产生 |


返回：HTTP 202；Task，type=COUNTEREXAMPLE。Evidence.data 为 CounterexampleResult。预算、候选数量与缩减策略由服务端设置。


请求 JSON 示例。

```json
{
  "strategySet": "sorted-distinct-array-v1",
  "seed": "42"
}
```


成功响应的 data 示例。

```json
{
  "taskId": "t-102",
  "type": "COUNTEREXAMPLE",
  "state": "QUEUED",
  "submissionId": "s-101",
  "codeHash": "0aed26e876bbb6ba552bfbd9d868ca4a5cea21e6a1ebc77fef7dfda7d2854746",
  "problemId": "binary-search-01",
  "problemVersion": 1,
  "createdAt": "2026-12-05T08:00:00Z",
  "resultRef": null,
  "sourceType": "CURATED",
  "exerciseId": null,
  "exerciseVersion": null,
  "testVersion": 1
}
```


失败码：CAPABILITY_UNSUPPORTED、ORACLE_UNAVAILABLE、CONTEXT_MISMATCH、VALIDATION_ERROR。另适用第 2 章通用身份、限流和服务错误。


```json
{
  "found": true,
  "inputRef": "inp-102",
  "input": {
    "nums": [
      1,
      3
    ],
    "target": 3
  },
  "expected": 1,
  "actual": {
    "executionStatus": "TIME_LIMIT",
    "value": null,
    "stderr": ""
  },
  "failureVerdict": "TIME_LIMIT",
  "failureSignature": "TIME_LIMIT:ordinary-run",
  "confirmations": 2,
  "seed": "42",
  "candidatesTried": 8,
  "shrink": {
    "beforeSize": 6,
    "afterSize": 2,
    "attempts": 5,
    "metric": "nums.length"
  },
  "stopReason": "FOUND",
  "oracle": {
    "oracleId": "binary-search-reference",
    "oracleVersion": 1,
    "oracleType": "REVIEWED_REFERENCE",
    "oracleStatus": "REVIEWED"
  },
  "inputDomain": {
    "sourceType": "CURATED",
    "resourceId": "binary-search-01",
    "resourceVersion": 1,
    "constraintVersion": 1
  }
}
```


未找到时 found=false、inputRef/input/expected/actual/failureVerdict/failureSignature=null、confirmations=0；shrink 的 beforeSize/afterSize=null、attempts=0、metric 为策略名称定义的度量；verdict=INCOMPLETE，stopReason 为 EXHAUSTED 或 BUDGET_REACHED。找到后预算耗尽仍保留已确认的最佳案例，stopReason=BUDGET_REACHED，不能声称全局最小。编译失败则返回 COMPILE_ERROR 的执行证据而非假反例，data 为 {diagnostics:Diagnostic[]}；其类型由 verdict 区分。


### 6.2 生成真实执行回放

`POST /api/submissions/{submissionId}/traces`

CUSTOM与FREE_CODE可执行Java也使用相同JDI通用追踪，不要求先进入公共题库；EXPLAIN_ONLY或超出单线程/类型支持范围返回CAPABILITY_UNSUPPORTED。JAVA_MAIN输入为stdin、结果为stdout；JAVA_METHOD使用具名JSON和声明返回类型。追踪用于解释状态，不替代普通运行或正式判题。达到事件上限可返回部分轨迹，必须标记截断；JDI 调试耗时不生成算法 TIME_LIMIT 判定。


| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| submissionId path | string 必填 | CURATED支持题或CUSTOM/FREE_CODE可执行单文件Java提交 |
| inputRef body | string 必填 | 同提交合法且用户可见输入 |


返回：HTTP 202；Task，type=TRACE。任务完成后Evidence.data为8.6定义的完整TraceManifest；6.3读取同一清单和分页事件，不另设不一致的摘要类型。


请求 JSON 示例。

```json
{
  "inputRef": "inp-102"
}
```


成功响应的 data 示例。

```json
{
  "taskId": "t-103",
  "type": "TRACE",
  "state": "QUEUED",
  "submissionId": "s-101",
  "codeHash": "0aed26e876bbb6ba552bfbd9d868ca4a5cea21e6a1ebc77fef7dfda7d2854746",
  "problemId": "binary-search-01",
  "problemVersion": 1,
  "createdAt": "2026-12-05T08:00:00Z",
  "resultRef": null,
  "sourceType": "CURATED",
  "exerciseId": null,
  "exerciseVersion": null,
  "testVersion": 1
}
```


失败码：CAPABILITY_UNSUPPORTED、CONTEXT_MISMATCH、RESOURCE_NOT_FOUND。另适用第 2 章通用身份、限流和服务错误。


### 6.3 读取轨迹清单和事件

`GET /api/traces/{traceId} 或 /api/traces/{traceId}/events`

轨迹任务终态且已发布清单后才能读取，尚在构建返回 TASK_NOT_READY。afterEventId=800 的示例表示读到末尾。向前、向后播放使用已取回不可变事件；不要重新执行代码模拟“后退”。


| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| traceId path | string 必填 | 已授权轨迹 |
| afterEventId query | int events可选 | 默认0，读取大于此值的事件 |
| limit query | int events可选 | 默认50，1—100 |


返回：清单 HTTP 200 返回 TraceManifest；events 返回 {items:TraceEvent[],nextAfterEventId:int,hasMore:boolean}，字段、完整JSON与变量语义见执行器章节。


成功响应的 data 示例。

```json
{
  "items": [],
  "nextAfterEventId": 800,
  "hasMore": false
}
```


失败码：RESOURCE_NOT_FOUND、TASK_NOT_READY、VALIDATION_ERROR。另适用第 2 章通用身份、限流和服务错误。


## 7 分级辅导与学习历史


### 7.0 查询已有辅导会话

`GET /api/tutor/conversations`

按完整上下文发现已有会话；题意或测试变更后查询新上下文，不把旧提示当新代码证据。FREE_CODE查询本人自由会话，首轮页面使用最近一个；没有时调用7.1创建。

| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| ContextQuery query | 按第2章，必填 | 不适用的资源字段省略；CUSTOM只查已确认版本 |
| cursor/limit query | string/int 可选 | 通用分页；updatedAt、conversationId降序 |

返回HTTP200：Page<ConversationSummary>，字段见第2章。lastSubmissionId是最后一条消息所关联的本人提交；尚无消息时为null。updatedAt随用户或助手消息写入更新。取到conversationId后复用7.3读取消息。

请求示例：`GET /api/tutor/conversations?sourceType=CUSTOM&exerciseId=ex-101&exerciseVersion=1&testVersion=2&limit=20`，无JSON请求体。

```json
{
  "items": [
    {
      "conversationId": "conv-custom-102",
      "sourceType": "CUSTOM",
      "problemId": null,
      "problemVersion": null,
      "exerciseId": "ex-101",
      "exerciseVersion": 1,
      "testVersion": 2,
      "createdAt": "2026-12-05T08:22:05Z",
      "updatedAt": "2026-12-05T08:22:30Z",
      "lastSubmissionId": "s-custom-102"
    }
  ],
  "nextCursor": null,
  "hasMore": false
}
```

错误码：VALIDATION_ERROR、RESOURCE_NOT_FOUND、EXERCISE_NOT_CONFIRMED、TEST_VERSION_MISMATCH；另适用第2章身份、限流和服务错误。

### 7.1 创建固定上下文的辅导会话

`POST /api/tutor/conversations`

题意或测试版本变化后创建新对话，旧对话仍可查看；可另显示带旧版本标签的历史摘要，但旧证据不能作为当前提交的运行证据。FREE_CODE对话只接受FREE_CODE提交。

| 参数与位置 | 类型与必填 | 约束 |
|---|---|---|
| ContextRef body | 六字段 必填 | 同一会话固定来源、资源及版本；FREE_CODE题意字段null |

返回：HTTP201；conversationId、完整ContextRef、createdAt。

请求 JSON 示例。

```json
{
  "sourceType": "CUSTOM",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": "ex-101",
  "exerciseVersion": 1,
  "testVersion": 1
}
```

成功响应的 data 示例。

```json
{
  "conversationId": "conv-custom-101",
  "sourceType": "CUSTOM",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": "ex-101",
  "exerciseVersion": 1,
  "testVersion": 1,
  "createdAt": "2026-12-05T08:12:00Z"
}
```

错误码：EXERCISE_NOT_CONFIRMED、TEST_VERSION_MISMATCH、CONTEXT_MISMATCH；同时适用第 2 章通用身份、幂等、限流错误。

### 7.2 发送问题并请求分级提示

`POST /api/tutor/messages`

会话与提交的完整ContextRef必须相同；FREE_CODE会话只接受FREE_CODE。辅导先使用传入和后端读取的同提交证据；确需补测时最多一次runTests。FREE_CODE只使用已有运行证据或建议用户先运行；EXPLAIN_ONLY只讲解，均不调用测试工具。反例与回放由用户主动发起。同一对话只允许一个活跃辅导任务，重复新请求返回409 REQUEST_IN_PROGRESS。后端加载该来源的完整代码与确认题意；CUSTOM同时带测试期望来源与核验状态，FREE_CODE明确没有题意正确性依据。后端不让客户端用提示词替换系统规则；hintLevel 只控制本次展示，历史已看过的最高等级不会降低。


| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| conversationId body | string 必填 | 归属当前用户 |
| submissionId body | string 必填 | 当前代码对应的不可变提交 |
| text body | string 必填 | 1—4000字 |
| hintLevel body | int 必填 | 1—3；4仅由显式参考解接口记录 |
| evidenceRefs body | string[] 可选 | 最多10个；必须同submissionId、codeHash、sourceType和全部版本，缺省[] |


返回：HTTP 202；Task，type=TUTOR。消息持久化后由模型和规则生成 TutorReply；resultRef.id 是 replyId。工具调用、状态校验和结构校验见工具章节。


请求 JSON 示例。

```json
{
  "conversationId": "conv-101",
  "submissionId": "s-101",
  "text": "为什么这个二分程序会卡住？请先给我一个提示。",
  "hintLevel": 1,
  "evidenceRefs": [
    "ev-101"
  ]
}
```


成功响应的 data 示例。

```json
{
  "taskId": "t-104",
  "type": "TUTOR",
  "state": "QUEUED",
  "submissionId": "s-101",
  "codeHash": "0aed26e876bbb6ba552bfbd9d868ca4a5cea21e6a1ebc77fef7dfda7d2854746",
  "problemId": "binary-search-01",
  "problemVersion": 1,
  "createdAt": "2026-12-05T08:00:00Z",
  "resultRef": null,
  "sourceType": "CURATED",
  "exerciseId": null,
  "exerciseVersion": null,
  "testVersion": 1
}
```


失败码：CONTEXT_MISMATCH、EVIDENCE_INVALID、VALIDATION_ERROR、QUEUE_FULL。另适用第 2 章通用身份、限流和服务错误。


### 7.3 读取回复与对话历史

`GET /api/tutor/replies/{replyId} 或 /api/tutor/conversations/{conversationId}/messages`

deliveryMode=MODEL/FACT_FALLBACK；降级时只展示已知运行事实。建议改码返回局部 snippet 与 baseSubmissionId/baseCodeHash；用户手动选择替换区域，前端展示修改后的完整文件差异，确认后写入草稿，再调用4.2创建新提交。旧哈希不符则要求重新比对，不能直接覆盖。


| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| replyId/conversationId path | string 必填 | 授权资源 |
| cursor/limit query | string/int 历史可选 | 通用分页 |


返回：单条 HTTP 200 返回 {replyId,conversationId,submissionId,content:TutorReply,deliveryMode,createdAt}；历史为 Page<Message>，每项 messageId、role(USER/ASSISTANT)、text:string或null、replyId:string或null、submissionId、createdAt。


成功响应的 data 示例。

```json
{
  "replyId": "reply-101",
  "conversationId": "conv-101",
  "submissionId": "s-101",
  "content": {
    "diagnosis": "当前输入的普通运行达到时限。",
    "evidenceRefs": [
      "ev-101"
    ],
    "hintLevel": 1,
    "hintText": "检查循环继续执行时，搜索区间是否一定缩小。",
    "nextAction": {
      "type": "OPEN_TRACE",
      "label": "查看执行回放",
      "targetId": "tr-101"
    },
    "sourceRefs": []
  },
  "deliveryMode": "MODEL",
  "createdAt": "2026-12-05T08:00:10Z"
}
```


失败码：RESOURCE_NOT_FOUND、TASK_NOT_READY。另适用第 2 章通用身份、限流和服务错误。


### 7.4 明确查看参考解

`POST /api/submissions/{submissionId}/reference-view`

该接口仅CURATED可用；CUSTOM与FREE_CODE首轮没有审核完整参考解，返回REFERENCE_UNAVAILABLE，不能让模型补造“官方答案”。这是唯一返回审核后完整参考解的业务入口；模型不具备调用此接口的工具权限。查看后新提交的同题完成方式为 AFTER_REFERENCE，历史查看记录不能被换会话内的对话或降低hintLevel清除。


| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| submissionId path | string 必填 | CURATED提交 |
| confirmed body | boolean 必填 | 必须true，用户显式点击查看参考解 |


返回：HTTP 200；problemId、problemVersion、language、source、explanation、learningEventId；服务端原子记录 VIEW_REFERENCE 和最高hintLevel=4。


请求 JSON 示例。

```json
{
  "confirmed": true
}
```


成功响应的 data 示例。

```json
{
  "problemId": "binary-search-01",
  "problemVersion": 1,
  "language": "java",
  "source": "public class Solution {\n    public static int search(int[] nums, int target) {\n        int left = 0, right = nums.length - 1;\n        while (left <= right) {\n            int mid = left + (right - left) / 2;\n            if (nums[mid] == target) return mid;\n            if (nums[mid] < target) left = mid + 1;\n            else right = mid - 1;\n        }\n        return -1;\n    }\n}\n",
  "explanation": "更新边界时排除已比较的位置，保证区间逐步缩小。",
  "learningEventId": "le-101",
  "sourceType": "CURATED",
  "exerciseId": null,
  "exerciseVersion": null,
  "testVersion": 1
}
```


失败码：REFERENCE_UNAVAILABLE、VALIDATION_ERROR、CAPABILITY_UNSUPPORTED、RESOURCE_NOT_FOUND。另适用第 2 章通用身份、限流和服务错误。


### 7.5 读取简单学习记录

`GET /api/learning/profile`

首轮记录实际练习、提示使用和完成方式，不计算稳定掌握，不生成个性化推荐。CURATED须ALL正式测试通过才将摘要标为已完成；CUSTOM须USER_TESTS匹配，依据仍为USER_CASES；FREE_CODE只记录活动。completionMode按同资源历史判定：未完成NOT_COMPLETED，无提示完成INDEPENDENT，提示后完成ASSISTED，查看精选参考解后完成AFTER_REFERENCE。换对话不能清除已查看提示或参考解的事实。

请求参数：无，无JSON请求体；身份从令牌取得。

返回HTTP200，结构如下。

| 字段 | 类型与必有条件 | 含义 |
|---|---|---|
| learnerId/ruleVersion | string，必有 | 本人编号、记录规则版本 |
| recentActivities | LearningActivity[]，必有 | 最近20条实际运行或辅导活动；按occurredAt降序 |
| recentCompletions | CompletionRecord[]，必有 | 最近20条已完成或当前未完成的练习摘要 |
| LearningActivity | ContextRef；submissionId/taskId:string；activityType:RUN/TUTOR；occurredAt:Timestamp | 自由代码也可记录，不由活动推出算法正确 |
| CompletionRecord | ContextRef；submissionId:string；completionMode:CompletionMode；maxHintLevel:int；validationBasis:ValidationBasis；updatedAt:Timestamp | maxHintLevel为0—4；记录绑定原版本，不自动迁移到新版本 |

```json
{
  "learnerId": "l-101",
  "ruleVersion": "learning-r1",
  "recentActivities": [
    {
      "sourceType": "CUSTOM",
      "problemId": null,
      "problemVersion": null,
      "exerciseId": "ex-101",
      "exerciseVersion": 1,
      "testVersion": 2,
      "submissionId": "s-custom-103",
      "taskId": "t-custom-103",
      "activityType": "RUN",
      "occurredAt": "2026-12-05T08:30:00Z"
    }
  ],
  "recentCompletions": [
    {
      "sourceType": "CUSTOM",
      "problemId": null,
      "problemVersion": null,
      "exerciseId": "ex-101",
      "exerciseVersion": 1,
      "testVersion": 2,
      "submissionId": "s-custom-103",
      "completionMode": "ASSISTED",
      "maxHintLevel": 2,
      "validationBasis": "USER_CASES",
      "updatedAt": "2026-12-05T08:30:00Z"
    }
  ]
}
```

错误码：SERVICE_UNAVAILABLE；另适用第2章身份、限流和服务错误。完整运行历史见4.3和5.5，完整辅导历史见7.0与7.3，不把最近20条摘要当完整档案。

### 7.6 读取错误记录

`GET /api/learning/mistakes`

根据真实失败运行保存简单错误记录，errorTag使用实际verdict，首轮不让模型建立知识掌握图。精选同版本后续ALL通过可记RESOLVED；个人同版本后续USER_TESTS匹配只记USER_CASES_MATCHED。题意或测试版本改变时旧错误仍属旧ContextRef，不自动解决。

| 参数与位置 | 类型与必填 | 规则 |
|---|---|---|
| sourceType query | SourceType，可选 | 省略取本人的全部来源 |
| exerciseId/problemId query | string，可选 | 仅对应来源适用；不能同时传；传资源编号时sourceType必填 |
| cursor/limit query | string/int，可选 | 通用分页 |

返回HTTP200：Page<MistakeRecord>。MistakeRecord必有cardId:string、ContextRef、submissionId:string、errorTag:COMPILE_ERROR/RUNTIME_ERROR/TIME_LIMIT/MEMORY_LIMIT/OUTPUT_LIMIT/WRONG_ANSWER/EXPECTED_MISMATCH、evidenceRefs:string[]、status:OPEN/RESOLVED/USER_CASES_MATCHED、createdAt:Timestamp。FREE_CODE的运行异常保留OPEN，仅显示后续运行历史，不写算法完成状态。若没有真实失败则items=[]。

请求示例：`GET /api/learning/mistakes?sourceType=CUSTOM&exerciseId=ex-101&limit=20`。

```json
{
  "items": [
    {
      "cardId": "mc-custom-101",
      "sourceType": "CUSTOM",
      "problemId": null,
      "problemVersion": null,
      "exerciseId": "ex-101",
      "exerciseVersion": 1,
      "testVersion": 2,
      "submissionId": "s-custom-102",
      "errorTag": "EXPECTED_MISMATCH",
      "evidenceRefs": [
        "ev-custom-102"
      ],
      "status": "USER_CASES_MATCHED",
      "createdAt": "2026-12-05T08:22:00Z"
    }
  ],
  "nextCursor": null,
  "hasMore": false
}
```

错误码：VALIDATION_ERROR、RESOURCE_NOT_FOUND；另适用第2章身份、限流和服务错误。

## 8 执行器与轨迹协议

### 8.1 调用边界与公共约定

执行器由Java后端调用，浏览器和大模型不能直接访问。内部前缀为/internal/runner，使用独立服务Bearer凭证，仅部署在服务网络内；该凭证、模型密钥和Docker socket均不进入学生容器。内部HTTP仍使用第2章的统一响应外壳，成功示例展示data；错误示例展示完整错误外壳。

一个业务taskId可以包含多个jobId，例如用户主动发起的反例搜索需要执行多个候选输入。每个jobId只执行一个固定请求，attemptId首轮固定为attempt-1。相同jobId、attemptId与规范化请求体重复提交只返回原任务，同编号异体返回IDEMPOTENCY_CONFLICT。代码、ContextRef、入口、输入或测试快照、资源配置及运行器版本一经接受不再修改。

首轮不建立跨attempt自动接管。请求响应丢失时先按jobId查询；必要时在截止时间内重发同一个请求，不产生第二次执行。已确认的基础设施失败由界面提示用户重新运行，新动作生成新taskId与jobId。取消请求可以重复下发以完成清理；终态不接受迟到结果反转。

内部请求体上限4 MiB，独立于外部业务请求的256 KiB；内部接口不接受压缩源码包或外部路径。所有未声明字段拒绝。源代码先由后端统一换行为LF再按UTF-8计算SHA-256，执行器验证哈希并保持源码原文，保证诊断与回放行号对应学生提交。

### 8.2 提交执行任务与固定测试快照

`POST /internal/runner/jobs`

成功返回HTTP202，只表示执行器已接受任务。路径无参数，请求字段如下。

| 参数 | 类型与必填 | 约束 |
|---|---|---|
| jobId/taskId/submissionId | string 必填 | 1—64位资源编号；由后端生成并关联授权提交 |
| attemptId | string 必填 | 固定attempt-1 |
| ContextRef六字段 | 公共上下文 必填 | 与提交精确相同，不适用字段显式null |
| codeHash/sourceCode | string 必填 | 64位小写SHA-256；sourceCode最多65536 UTF-8字节 |
| language | enum 必填 | 首轮java；c未启用时拒绝 |
| entrySpec | EntrySpec 必填 | 与提交一致；JAVA_METHOD/JAVA_MAIN，EXPLAIN_ONLY禁止 |
| mode | enum 必填 | COMPILE/RUN/TEST/TRACE |
| inputRef/input | string或null/object或null 必填 | RUN、TRACE必须有值且对应同提交；COMPILE、TEST为null |
| testScope | enum或null 必填 | TEST时CURATED可SAMPLE/ALL，CUSTOM仅USER_TESTS；其他模式null |
| testSuite | TestSuiteSnapshot或null 必填 | TEST必须提供完整固定快照；其他模式null |
| runnerVersion | string 必填 | 已部署的受控版本，例如java-21-r1；未知版本拒绝 |
| resourceProfile | enum 必填 | TRACE模式为TRACE，其余为NORMAL；实际限额来自服务配置 |
| deadlineAt | Timestamp 必填 | 所有编译、测试或追踪共用的任务截止时间 |
| traceOptions | TraceOptions或null 必填 | TRACE必填；其余模式null |

COMPILE仅编译。RUN运行一个输入并返回实际值，不进行正确性比较。TEST由后端读取该提交绑定的题意与testVersion，构造快照后交给可信执行工作进程；运行器不查询业务数据库，也不通过字符串标识自行解析测试文件。TRACE采集一次真实执行，调试耗时不用于算法超时判定。FREE_CODE只允许COMPILE/RUN/TRACE，且受入口支持范围约束。

TestSuiteSnapshot是一次TEST需要的完整数据，字段平铺如下；suiteId仅作本次快照的审计识别，不是文件路径或需要二次获取的引用。不同提交构造各自快照，不因题意与测试版本相同而混用其中的inputRef。

| 快照字段 | 类型与必填 | 规则 |
|---|---|---|
| suiteId | string 必填 | 后端产生的1—64位固定快照编号；同编号内容不可变 |
| ContextRef六字段 | 公共上下文 必填 | 每项必须与JobRequest一致；CURATED/CUSTOM才有测试快照 |
| inputSchema/outputSchema | object 必填 | 复制固定题意版本的输入输出schema，仅允许第2章子集；JAVA_METHOD按具名参数与返回类型匹配，JAVA_MAIN按stdin对象输入/stdout字符串输出的特例匹配 |
| cases | SuiteCase[] 必填 | 按确定顺序执行；CUSTOM为1—30条且至少一条可比较；CURATED数量与所选审核套件一致并服从服务配置上限；整个内部请求仍≤4 MiB |

SuiteCase的完整字段为caseId:string、input:object、inputRef:string或null、visibility:PUBLIC/HIDDEN、expectedProvided:boolean、expected:JsonValue或null、expectedSource:ExpectedSource或null、verificationStatus:VerificationStatus、comparisonEligible:boolean、comparator:Comparator。Comparator使用第2章的EXACT_JSON/EXACT_TEXT固定规则，不接收任意代码。caseId在本快照内唯一；同一输入可以用于不同测试，但不能重复使用同一caseId。

后端在读取固定版本的同一事务视图中构造快照。CURATED/ALL必须包含该testVersion全部正式用例，SAMPLE只取已公开样例；不能把部分套件标为ALL。CURATED比较用例的expectedSource=REVIEWED_REFERENCE、verificationStatus=REVIEWED。CUSTOM/USER_TESTS必须包含该testVersion全部个人用例，全部PUBLIC；有期望的已确认用例为USER或MODEL_SUGGESTED及USER_CONFIRMED，观察项的expectedProvided=false、expected=null、expectedSource=null、comparisonEligible=false。来源继承规则仍由第2章执行，构造快照不会提高核验等级。

后端先按确认的输入输出schema、比较规则及题库受控规则检查数据；为PUBLIC用例登记同提交的inputRef，HIDDEN的inputRef=null。执行器再次检查快照与请求ContextRef相同、caseId不重复、数量和字节限制、来源/可见性组合、schema属于固定子集并与EntrySpec一致，逐例输入与期望符合快照schema。METHOD输入必须为具名参数对象，MAIN输入只能为{stdin:string}且期望为stdout字符串；long按公共十进制字符串规则解析。CUSTOM的constraintSchema首轮固定null，不另传可执行规则。精选排序等领域约束由业务后端的固定题库与生成器校验，执行器不从suiteId推导未提供的领域规则。非法快照在运行学生代码前整体拒绝，不部分执行后声称全套通过。

TraceOptions={traceId:string,maxEvents:int,maxArrayElements:int,maxStackDepth:int}，全部必填。traceId由后端预分配，maxEvents为1—800、maxArrayElements为1—200、maxStackDepth为1—32；最终取请求值与服务上限的较小值。首轮只生成通用回放，不接受算法视图绑定或预测选项。

以下为完整CUSTOM测试请求。它沿用个人练习ex-101的初始版本：错误代码返回2，用户最初确认的期望也是2，因此只可能得到用户测试匹配。

```json
{
  "jobId": "job-custom-101",
  "attemptId": "attempt-1",
  "taskId": "t-custom-101",
  "submissionId": "s-custom-101",
  "sourceType": "CUSTOM",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": "ex-101",
  "exerciseVersion": 1,
  "testVersion": 1,
  "codeHash": "d404d0c39a9aed39b950f9a8e033fbb931278776f39db5444a43b72ce164488f",
  "sourceCode": "public class Solution {\n    public static int countSubarrays(int[] nums, int k) {\n        int count = 0;\n        for (int value : nums) {\n            if (value == k) count++;\n        }\n        return count;\n    }\n}\n",
  "language": "java",
  "entrySpec": {
    "mode": "JAVA_METHOD",
    "className": "Solution",
    "methodName": "countSubarrays",
    "parameters": [{"name":"nums","type":"int[]"},{"name":"k","type":"int"}],
    "returnType": "int"
  },
  "mode": "TEST",
  "inputRef": null,
  "input": null,
  "testScope": "USER_TESTS",
  "testSuite": {
    "suiteId": "suite-ex-101-e1-t1",
    "sourceType": "CUSTOM",
    "problemId": null,
    "problemVersion": null,
    "exerciseId": "ex-101",
    "exerciseVersion": 1,
    "testVersion": 1,
    "inputSchema": {
      "type": "object",
      "required": ["nums","k"],
      "additionalProperties": false,
      "properties": {
        "nums": {"type":"array","minItems":0,"maxItems":200,"items":{"type":"integer","minimum":-1000,"maximum":1000}},
        "k": {"type":"integer","minimum":-200000,"maximum":200000}
      }
    },
    "outputSchema": {"type":"integer","minimum":0,"maximum":20100},
    "cases": [{
      "caseId": "uc-101",
      "input": {"nums":[1,-1,1],"k":1},
      "inputRef": "inp-custom-101",
      "visibility": "PUBLIC",
      "expectedProvided": true,
      "expected": 2,
      "expectedSource": "USER",
      "verificationStatus": "USER_CONFIRMED",
      "comparisonEligible": true,
      "comparator": {"type":"EXACT_JSON","ignoreOneFinalNewline":false}
    }]
  },
  "runnerVersion": "java-21-r1",
  "resourceProfile": "NORMAL",
  "deadlineAt": "2026-12-05T08:13:00Z",
  "traceOptions": null
}
```

成功响应data：

```json
{
  "jobId": "job-custom-101",
  "attemptId": "attempt-1",
  "taskId": "t-custom-101",
  "status": "QUEUED",
  "acceptedAt": "2026-12-05T08:12:01Z"
}
```

其他模式使用同一完整结构：COMPILE令inputRef/input/testScope/testSuite/traceOptions均为null；RUN提供inputRef/input，其余三个为null；TRACE提供inputRef/input/traceOptions，testScope/testSuite为null。JAVA_MAIN的input为{"stdin":"3\n"}，JAVA_METHOD为按参数名组织的对象。

同步失败码：400 VALIDATION_ERROR；401 RUNNER_UNAUTHORIZED；409 HASH_MISMATCH、VERSION_MISMATCH、IDEMPOTENCY_CONFLICT；413 PAYLOAD_TOO_LARGE；422 INPUT_INVALID、TEST_SUITE_INVALID、CAPABILITY_UNAVAILABLE；429 RUNNER_BUSY；503 RUNNER_UNAVAILABLE。任务一旦受理，编译错误和学生运行错误通过8.4结果返回，不能当作POST请求失败。

### 8.3 隔离执行、输入与结果比较

NORMAL初始配置为编译10秒、每例运行3秒、容器768 MiB、学生堆256 MiB、进程线程上限128、stdout与stderr合计64 KiB；TRACE采用独立调试配置，仍受deadlineAt控制。以上是部署起始配置，实际值由配置与能力接口提供。首轮受支持程序为单文件、单线程Java；不因JVM自身线程而把进程线程上限设为1。

使用javac -g -proc:none及受控classpath；学生进程限制网络、文件系统、用户权限、CPU和内存。可信工作进程持有TestSuiteSnapshot和比较器，每次只把当前必要输入交给学生进程。期望答案、整个测试集、参考解代码与服务凭证不能通过环境变量、共享可读目录或命令行传入学生容器。学生stdout始终是待比较数据，不能自报可信状态。

后端在登记inputRef或形成测试快照前，校验已配置的schema与精选题领域规则；自然语言约束不冒充自动检查。搜索候选也先经同一合法性检查。TEST工作进程重复校验所收到的schema、基础类型、快照完整性与资源限制；RUN/TRACE工作进程检查EntrySpec参数类型与输入大小，其余已配置领域约束由业务后端验证。JAVA_MAIN一次性写完stdin后关闭输入流，不提供交互终端；JAVA_METHOD由受控包装器传参并收集返回值。

首轮直接执行固定快照即可，不要求建设结果缓存。若启用编译缓存，键至少包含源码哈希、语言、EntrySpec、包装器版本和运行器版本；测试结果不能只按源码哈希复用。两个不同题意或测试版本的相同代码仍须保留各自结果与证据。

### 8.4 查询执行状态与映射公共结果

`GET /internal/runner/jobs/{jobId}`

jobId为必填路径参数，无请求体。HTTP200返回完整JobSnapshot；未完成时也保留全部字段，不适用者null。

| 字段 | 类型与必填 | 说明 |
|---|---|---|
| jobId/attemptId/taskId/submissionId | string 必填 | 回显固定关联，attemptId恒为attempt-1 |
| ContextRef六字段/codeHash/runnerVersion | 公共上下文及string 必填 | 与接受的请求一致 |
| status | enum 必填 | QUEUED/RUNNING/SUCCEEDED/FAILED/CANCELLED/TIMED_OUT |
| mode/stage | enum 必填 | mode同请求；stage为QUEUE/COMPILE/EXECUTE/COMPARE/TRACE/CLEANUP/DONE |
| startedAt/finishedAt | Timestamp或null 必填 | 未开始/未终结时为null |
| toolStatus | ToolStatus或null 必填 | 非终态null；终态SUCCESS/FAILED/CANCELLED/TIMED_OUT |
| executionStatus | ExecutionStatus 必填 | NOT_RUN/COMPLETED/COMPILE_ERROR/RUNTIME_ERROR/TIME_LIMIT/MEMORY_LIMIT/OUTPUT_LIMIT |
| verdict | Verdict 必填 | 非终态INCOMPLETE；终态按下述规则 |
| result | JobResult或null 必填 | 有有效结果时返回，未完成或无可用产物时null |
| error | TaskError或null 必填 | 基础设施故障说明；学生编译/答案错误不写入此字段 |
| cleanupState | enum 必填 | PENDING/CLEANED/FAILED；清理与业务终态分别记录 |

JobResult全部字段为diagnostics:Diagnostic[]、compileDurationMs:int、run:RunData或null、tests:TestData或null、traceId:string或null。Diagnostic直接使用第2章字段，诊断source只允许学生文件名。compileDurationMs是实际编译耗时；缓存命中可为0。COMPILE只返回诊断与编译耗时，RUN填run，TEST填tests，TRACE填traceId；其他产物为null。编译失败时保留诊断，其余产物null。

RunData={inputRef:string,returnValue:JsonValue或null,stdout:string,stderr:string,exitCode:int或null,durationMs:int,outputTruncated:boolean}。METHOD取returnValue作为实际值；MAIN的returnValue=null，实际值取stdout。未正常产生返回值时returnValue=null；被终止且无可信退出码时exitCode=null。

TestData全部字段为scope:RunScope、total/executed/passed/comparisonTotal/compared/matched/observationTotal/failed/skipped:int、complete:boolean、caseResults:RunnerCaseResult[]、validationBasis:ValidationBasis、stdout/stderr:string、outputTruncated:boolean、durationMs:int。durationMs为实际逐例执行时间总和，不包含编译、排队或清理。passed=matched，skipped=total-executed，failed计已执行的异常或比较不符用例；观察项正常退出不计passed或failed。complete表示规定用例已全部执行结束，与是否匹配分开。

RunnerCaseResult全部字段为caseId:string、visibility:PUBLIC/HIDDEN、inputRef:string或null、executionStatus:ExecutionStatus、expectedProvided:boolean、expected:JsonValue或null、expectedSource:ExpectedSource或null、verificationStatus:VerificationStatus、comparisonEligible:boolean、actual:Actual或null、matched:boolean或null。逐例来源由快照复制，matched仅在正常取得可比较值时为true/false。隐藏用例inputRef/expected/actual为null；stdout/stderr汇总只包含允许公开的用例输出，防止从汇总日志泄露隐藏输入。

完整终态响应data示例：

```json
{
  "jobId": "job-custom-101",
  "attemptId": "attempt-1",
  "taskId": "t-custom-101",
  "submissionId": "s-custom-101",
  "sourceType": "CUSTOM",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": "ex-101",
  "exerciseVersion": 1,
  "testVersion": 1,
  "codeHash": "d404d0c39a9aed39b950f9a8e033fbb931278776f39db5444a43b72ce164488f",
  "runnerVersion": "java-21-r1",
  "status": "SUCCEEDED",
  "mode": "TEST",
  "stage": "DONE",
  "startedAt": "2026-12-05T08:12:02Z",
  "finishedAt": "2026-12-05T08:12:03Z",
  "toolStatus": "SUCCESS",
  "executionStatus": "COMPLETED",
  "verdict": "PASSED_USER_TESTS",
  "result": {
    "diagnostics": [],
    "compileDurationMs": 310,
    "run": null,
    "tests": {
      "scope": "USER_TESTS",
      "total": 1,
      "executed": 1,
      "passed": 1,
      "comparisonTotal": 1,
      "compared": 1,
      "matched": 1,
      "observationTotal": 0,
      "failed": 0,
      "skipped": 0,
      "complete": true,
      "caseResults": [{
        "caseId": "uc-101",
        "visibility": "PUBLIC",
        "inputRef": "inp-custom-101",
        "executionStatus": "COMPLETED",
        "expectedProvided": true,
        "expected": 2,
        "expectedSource": "USER",
        "verificationStatus": "USER_CONFIRMED",
        "comparisonEligible": true,
        "actual": {"executionStatus":"COMPLETED","value":2,"stderr":""},
        "matched": true
      }],
      "validationBasis": "USER_CASES",
      "stdout": "",
      "stderr": "",
      "outputTruncated": false,
      "durationMs": 35
    },
    "traceId": null
  },
  "error": null,
  "cleanupState": "CLEANED"
}
```

状态与结论按以下顺序处理，避免把工具成功误当代码正确。

| 情况 | 任务与程序结论 |
|---|---|
| 编译成功/失败 | 均可status=SUCCEEDED、toolStatus=SUCCESS；分别executionStatus=COMPLETED或COMPILE_ERROR、verdict=NOT_APPLICABLE或COMPILE_ERROR |
| 单次普通运行正常结束 | COMPLETED、NOT_APPLICABLE，validationBasis=OBSERVATION |
| 单例运行异常或达到运行限制 | 任务仍可SUCCEEDED，executionStatus/verdict为对应RUNTIME_ERROR/TIME_LIMIT/MEMORY_LIMIT/OUTPUT_LIMIT |
| CURATED/ALL全部正式用例完成且匹配 | PASSED_TESTS、CURATED_SUITE；SAMPLE全匹配仍为NOT_APPLICABLE |
| CUSTOM/USER_TESTS全部执行、无异常且所有比较项匹配 | PASSED_USER_TESTS、USER_CASES；至少一条比较项，观察项不增加passed |
| 正常取得实际值但不匹配 | CURATED为WRONG_ANSWER，CUSTOM为EXPECTED_MISMATCH；executionStatus仍COMPLETED |
| 基础设施失败/整项截止时间耗尽/取消 | FAILED/TIMED_OUT/CANCELLED，verdict=INCOMPLETE，不生成通过结论 |

CURATED/ALL可在首个失败后结束；CUSTOM/USER_TESTS在预算内逐条执行，个别失败不阻止下一条。CUSTOM全部执行后，整体verdict取规定顺序中首个失败用例的结论；各例仍保留自身结果。总预算不足时整体INCOMPLETE，不能拿已匹配部分代替全部。无可比较用例应在业务后端返回NO_COMPARABLE_CASES，不能构造可通过的空套件。

后端按原请求把COMPILE/RUN/TEST映射为公共RunResult的COMPILE/CUSTOM/testScope，ContextRef原样保留。COMPILE的summary七项均0、cases=[]；durationMs取compileDurationMs。RUN的total=1，真正开始学生进程才executed=1，其余比较计数为0、observationTotal=1，公开案例actual取RunData；TEST从TestData复制七项summary并转换caseResults。公共CaseResult中匹配和观察项的verdict为NOT_APPLICABLE，不匹配按来源区分，异常取自身失败枚举。

编译失败不能因run/tests为null而错误标成NOT_RUN：顶层executionStatus和verdict仍为COMPILE_ERROR；公共summary保留计划总数、executed=0、比较完成数为0，cases=[]，普通运行/测试执行耗时为0。仅尚未执行、取消前未开始或基础设施未能执行才用NOT_RUN。TEST的计划数量来自固定快照；COMPILE本身没有计划测试。无法形成有效结果时Evidence.data=null，不伪造实际值。

TRACE不生成RunResult；后端取得不可变事件后登记TraceManifest与证据，公共Evidence.data直接使用8.6的完整TraceManifest，与GET轨迹清单一致。事件截断可保留toolStatus=SUCCESS、verdict=NOT_APPLICABLE，不能据此给算法TIME_LIMIT。搜索的“未发现反例”仍由业务搜索任务返回INCOMPLETE与found=false，不能用普通RUN结果替代搜索结论。

查询失败码：404 JOB_NOT_FOUND、401 RUNNER_UNAUTHORIZED、503 RUNNER_UNAVAILABLE；网络不可达时可继续查询同一jobId，不自动创建新的执行尝试。

### 8.5 取消任务与终态竞争

`POST /internal/runner/jobs/{jobId}/cancel`

jobId为必填路径参数。请求体attemptId:string必填且为attempt-1，reason:string可选、最多200字。HTTP200返回jobId、attemptId、status、cancelAccepted:boolean、cleanupState；所有字段必有。

```json
{"attemptId":"attempt-1","reason":"USER_CANCELLED"}
```

```json
{
  "jobId": "job-custom-102",
  "attemptId": "attempt-1",
  "status": "CANCELLED",
  "cancelAccepted": true,
  "cleanupState": "PENDING"
}
```

执行器先以条件更新争取CANCELLED终态，再终止整个学生进程组或容器并清理；完成先成功提交时保留完成状态、cancelAccepted=false。重复取消不改变已有终态；清理完成前不复用目录或槽位。cancelAccepted=true只表示取消状态已接受，cleanupState=PENDING时不能声称底层进程已经退出。网络中断可以重发同一次取消，deadlineAt仍提供兜底停止；清理失败单独报告并停用槽位。

失败码：400 VALIDATION_ERROR（包括非attempt-1）、401 RUNNER_UNAUTHORIZED、404 JOB_NOT_FOUND、503 RUNNER_UNAVAILABLE。

### 8.6 通用轨迹清单 TraceManifest

执行器生成真实事件并返回预分配traceId；后端按8.7取回、校验并保存后发布清单，浏览器再通过GET /api/traces/{traceId}读取。该公共接口使用6.3的参数与错误约定。TraceManifest所有字段如下，不包含专门视图绑定或预测字段。

| 字段 | 类型 | 含义 |
|---|---|---|
| traceId/submissionId/inputRef | string | 不可变提交及其公开合法输入 |
| codeHash、ContextRef六字段 | string及公共上下文 | 与原提交一致 |
| entrySpec | EntrySpec | 真实执行入口 |
| runnerVersion/evidenceId | string | 运行器版本与后端登记证据 |
| status | enum | COMPLETE/TRUNCATED/FAILED，区别于业务Task状态 |
| eventCount | int | 已保存事件数，0—800 |
| truncated | boolean | 轨迹或值是否受到限制裁剪 |
| truncationReason | enum或null | EVENT_LIMIT/VALUE_LIMIT/STACK_LIMIT/TRACE_DEADLINE；否则null |
| phaseSemantics | enum | 固定BEFORE_LOCATION |
| executionStatus | ExecutionStatus或null | 目标程序已结束时的实际状态；追踪先达到上限时null |

```json
{
  "traceId": "tr-101",
  "submissionId": "s-101",
  "inputRef": "inp-102",
  "codeHash": "0aed26e876bbb6ba552bfbd9d868ca4a5cea21e6a1ebc77fef7dfda7d2854746",
  "sourceType": "CURATED",
  "problemId": "binary-search-01",
  "problemVersion": 1,
  "exerciseId": null,
  "exerciseVersion": null,
  "testVersion": 1,
  "entrySpec": {
    "mode": "JAVA_METHOD",
    "className": "Solution",
    "methodName": "search",
    "parameters": [{"name":"nums","type":"int[]"},{"name":"target","type":"int"}],
    "returnType": "int"
  },
  "runnerVersion": "java-21-r1",
  "evidenceId": "ev-103",
  "status": "TRUNCATED",
  "eventCount": 800,
  "truncated": true,
  "truncationReason": "EVENT_LIMIT",
  "phaseSemantics": "BEFORE_LOCATION",
  "executionStatus": null
}
```

COMPLETE只表示采集完成，不表示算法正确。程序抛出异常仍可能拥有完整轨迹；FAILED表示采集失败。多种裁剪同时存在时truncationReason记录最早原因，各事件与变量元数据保留自身裁剪标记。缺失元素显示为“未采集”，不能补0或让模型猜测。CUSTOM与FREE_CODE符合支持范围的Java采用相同通用清单，不要求入库。

### 8.7 真实事件 TraceEvent 与分页

`GET /internal/runner/jobs/{jobId}/trace-events`

jobId为必填路径参数；afterEventId:int可选、默认0，limit:int可选、默认100且1—200；无请求体。只读取已完成并封存的事件序列。HTTP200的data为{items:TraceEvent[],nextAfterEventId:int,hasMore:boolean}。公共GET /api/traces/{traceId}/events读取后端已发布副本，limit默认50、范围1—100。事件编号从1开始、在本轨迹内连续；只返回eventId大于游标的事件，无下一项时items=[]、nextAfterEventId保持传入值、hasMore=false。

| TraceEvent字段 | 类型 | 规则 |
|---|---|---|
| eventId | int | 正整数，按事件顺序递增 |
| traceId/submissionId/inputRef | string | 与清单一致，借助清单固定完整ContextRef |
| kind | enum | LOCATION/METHOD_ENTER/METHOD_EXIT/EXCEPTION/TRUNCATION |
| source/line | string或null/int或null | 学生文件名与从1起的行号，无源位置则null |
| phase | enum | LOCATION为BEFORE_LOCATION；退出为AFTER_RETURN；异常为ON_EXCEPTION；其余NOT_APPLICABLE |
| depth/frameId/method | int/string或null/string或null | 当前帧深度从1开始，无帧为0；frameId只对应一次真实调用 |
| locals/arrays | object | 当前帧可见基础变量及一维数组，不虚构未初始化值 |
| variableMeta | object | 变量名映射到{type:string,scopeId:string,truncated:boolean}；数组另有totalLength/capturedLength:int |
| stack | object[] | 顶帧在前；每项{frameId:string,method:string,line:int或null} |
| changed | object[] | 每项{frameId,scopeId,name,changeType,path,before,after}；changeType为ADDED/REMOVED/UPDATED，path为数组下标int[]或标量[] |
| returnValue | JsonValue或null | 仅METHOD_EXIT使用；其余null |
| exception | object或null | {type:string,message:string,caught:boolean}；其余null |
| truncated | boolean | 当前事件的值或栈是否截断 |

请求示例为GET /internal/runner/jobs/job-trace-101/trace-events?afterEventId=11&limit=1。成功响应data如下；公共接口的事件字段相同。

```json
{
  "items": [{
    "eventId": 12,
    "traceId": "tr-101",
    "submissionId": "s-101",
    "inputRef": "inp-102",
    "kind": "LOCATION",
    "source": "Solution.java",
    "line": 6,
    "phase": "BEFORE_LOCATION",
    "depth": 1,
    "frameId": "f-1",
    "method": "Solution.search",
    "locals": {"left":0,"right":1,"mid":0,"target":3},
    "arrays": {"nums":[1,3]},
    "variableMeta": {
      "left": {"type":"int","scopeId":"scope-1","truncated":false},
      "right": {"type":"int","scopeId":"scope-1","truncated":false},
      "mid": {"type":"int","scopeId":"scope-2","truncated":false},
      "target": {"type":"int","scopeId":"scope-1","truncated":false},
      "nums": {"type":"int[]","scopeId":"scope-1","truncated":false,"totalLength":2,"capturedLength":2}
    },
    "stack": [{"frameId":"f-1","method":"Solution.search","line":6}],
    "changed": [],
    "returnValue": null,
    "exception": null,
    "truncated": false
  }],
  "nextAfterEventId": 12,
  "hasMore": true
}
```

值按variableMeta.type解释：整数用JSON整数，long用十进制字符串，boolean用布尔值，char/String用字符串，空引用用null。一维数组逐元素遵循相同规则。学生程序内部出现float/double时，有限值可展示为JSON数字，非有限值用带类型的"NaN"/"Infinity"/"-Infinity"字符串；这些调试展示值不扩大EntrySpec的输入输出支持类型。集合与其他对象只显示{"objectId":"o-1","type":"java.util.HashMap","displayStatus":"UNSUPPORTED"}，不展开内部结构、不调用学生toString。changed的before/after沿用该编码，ADDED时before=null、REMOVED时after=null，依靠changeType区分不存在与空引用。

JDI过滤包含Solution或Main及允许的学生辅助类，跳过JDK内部。暂停后先复制值再恢复线程，不能异步使用已失效StackFrame。BEFORE_LOCATION表示即将执行该源位置，changed反映上一个停止点到此时的变化；同一行多语句不保证逐句采样。递归每次调用生成新frameId。事件上限包含末尾TRUNCATION事件，达到上限预留一个事件记录原因。

失败码：400 VALIDATION_ERROR（包括游标超过eventCount）、401 RUNNER_UNAUTHORIZED、404 TRACE_NOT_FOUND、409 TRACE_NOT_READY、422 CAPABILITY_UNAVAILABLE、503 RUNNER_UNAVAILABLE。公共接口映射为VALIDATION_ERROR、RESOURCE_NOT_FOUND、TASK_NOT_READY、CAPABILITY_UNSUPPORTED及RUNNER_UNAVAILABLE；未封存或未发布时不把半写入轨迹暴露给浏览器。

### 8.8 内部错误与联调验收

| 内部HTTP与错误码 | 含义 | 对外处理 |
|---|---|---|
| 400 VALIDATION_ERROR | 字段、模式组合或固定attemptId不合法 | 后端修正内部请求；若源自用户合法性检查则用公共VALIDATION_ERROR |
| 401 RUNNER_UNAUTHORIZED | 服务身份错误 | 记录服务故障，不向学生暴露凭证细节 |
| 404 JOB_NOT_FOUND/TRACE_NOT_FOUND | 资源不存在或不属于调用服务 | RESOURCE_NOT_FOUND；不能改查其他任务 |
| 409 HASH_MISMATCH/VERSION_MISMATCH | 源码、上下文或受控配置不一致 | CONTEXT_MISMATCH；不执行不一致任务 |
| 409 IDEMPOTENCY_CONFLICT | 同一jobId请求体不同 | IDEMPOTENCY_CONFLICT，不自动更换编号绕过 |
| 409 TRACE_NOT_READY | 轨迹尚未封存 | TASK_NOT_READY，继续查询同任务 |
| 413 PAYLOAD_TOO_LARGE | 内部请求超过4 MiB | 外部仍遵守256 KiB；记录配置/构造问题，不截断套件 |
| 422 INPUT_INVALID/TEST_SUITE_INVALID | 输入类型、快照数量/来源/可见性或版本关系非法 | 输入问题用INPUT_INVALID；快照构造错误作服务故障，不指责学生算法 |
| 422 CAPABILITY_UNAVAILABLE | 入口、语言或追踪能力未启用 | CAPABILITY_UNSUPPORTED或FEATURE_DISABLED |
| 429 RUNNER_BUSY | 队列或并发额度已满 | 同步限流返回 QUEUE_FULL 与 Retry-After。异步任务记录 QUEUE_FULL，retryable=true |
| 503 RUNNER_UNAVAILABLE | 执行器不可达 | 同步返回 502 RUNNER_UNAVAILABLE。已经返回 202 的请求保留原受理响应，失败写入任务的 error |
| 500 RUNNER_INTERNAL_ERROR | 隔离、采集或执行器内部错误 | 任务FAILED，给可读说明，用户可新建任务重试 |

错误外壳完整示例：

```json
{
  "code": "TEST_SUITE_INVALID",
  "message": "测试快照与提交的测试版本不一致",
  "data": null,
  "requestId": "req-suite-101",
  "error": {
    "retryable": false,
    "details": [{"field":"testSuite.testVersion","reason":"必须与请求testVersion一致"}]
  }
}
```

error.retryable只表示能否对同一查询或同一幂等请求重试，不授权跨attempt自动重跑。已经确定执行失败的任务保持终态；学生程序错误仍放verdict，不放基础设施error。取消未完成清理时保留PENDING，避免把业务终态误当作进程已退出。

A负责从业务固定版本生成快照、映射结果及登记证据；B负责隔离、执行、比较、JDI与清理；E将协议样例变成接口测试。验收包含快照上下文不符、重复caseId、来源非法、隐藏数据过滤、两种比较器、USER_TESTS观察项、语法错误、超时、取消竞争、同编号重发，以及Main/方法的真实行号和数组裁剪。

## 9 受控测试调用与分级辅导

### 9.1 一次辅导的执行规则

POST /api/tutor/messages创建一个辅导任务。后端先读取当前提交、已确认题意、允许展示的测试来源以及用户引用的真实证据；已有证据足够时直接生成提示。确需补充时，模型最多请求一次runTests，后端校验后执行一个子任务，再以其结果完成回复。前端通过GET任务接口轮询，历史任务可通过提交任务列表恢复。

总预算120秒，maxToolRounds=1、maxToolCallsPerRound=1、maxToolCalls=1；一次辅导不进入模型自主循环。补充执行与最终生成共用截止时间，已使用工具后再请求工具会得到TOOL_BUDGET_EXCEEDED。工具调用按父任务、调用编号及规范化参数去重，重传不重复执行。模型输出结构修正最多一次，且不得因此重新开放工具额度。

首轮唯一注册工具为runTests。反例与回放由用户点击已开放的功能按钮发起，模型可以建议点击，但不自行调用。FREE_CODE使用已有普通运行证据；没有证据时可解释代码并建议先运行。EXPLAIN_ONLY只解释片段，不开放执行。所有来源均不能把模型推测伪装成实际运行。

learnerId、完整ContextRef、codeHash、运行器版本、预算与工具权限由后端注入。模型只能请求当前submissionId及允许的testScope，不得选择其他用户数据、指定隐藏用例编号或提交命令、路径、编译参数、URL和凭证。

### 9.2 ToolResult统一返回结构

工具函数返回JSON对象，不套HTTP响应外壳。以下字段均必有；代码关联从当前授权提交取得，即使工具失败也尽量保留。

| 字段 | 类型 | 约束 |
|---|---|---|
| toolStatus/verdict | ToolStatus/Verdict | 工具完成情况与学生程序结论分别表达 |
| evidenceId | string或null | 后端登记编号；未形成有效证据时null |
| submissionId/codeHash | string | 当前提交及真实哈希，不由模型计算 |
| ContextRef六字段 | 公共上下文 | 与当前提交完全相同 |
| runnerVersion | string或null | 真正执行时的版本；未执行时可null |
| data | RunResult或null | 复用公共运行结构并过滤隐藏数据 |
| durationMs | int | 后端测得本次工具总耗时，非负 |
| truncated | boolean | 返回内容或证据是否裁剪；true不等于通过或未通过 |
| error | TaskError或null | code/message/retryable；正常完成时null |

工具正常发现编译错误、异常、WRONG_ANSWER或EXPECTED_MISMATCH时仍为toolStatus=SUCCESS。只有CURATED/ALL完整正式测试通过才PASSED_TESTS；CUSTOM/USER_TESTS全体完成且比较匹配才PASSED_USER_TESTS；SAMPLE全部匹配为NOT_APPLICABLE。工具失败或总预算耗尽用INCOMPLETE，不能把基础设施故障解释成学生错误。

### 9.3 runTests补充执行证据

用途是对当前代码补充一次真实测试，不修改代码、题意或测试集。请求参数如下；后端可以因证据已足够而不开放本次工具。

| 输入参数 | 类型与必填 | 范围 |
|---|---|---|
| submissionId | string 必填 | 必须等于当前辅导提交，不允许模型换提交 |
| testScope | enum 必填 | CURATED为SAMPLE/ALL，CUSTOM为USER_TESTS；FREE_CODE与EXPLAIN_ONLY不开放 |

```json
{"submissionId":"s-custom-101","testScope":"USER_TESTS"}
```

后端读取提交固定testVersion并构造8.2快照，CUSTOM无可比较用例返回NO_COMPARABLE_CASES。子任务及证据正常保存，用户可在历史中查询。完整工具响应示例如下；用户误填期望与错误程序一致，来源标签必须随证据进入提示。

```json
{
  "toolStatus": "SUCCESS",
  "verdict": "PASSED_USER_TESTS",
  "evidenceId": "ev-custom-tool-101",
  "submissionId": "s-custom-101",
  "codeHash": "d404d0c39a9aed39b950f9a8e033fbb931278776f39db5444a43b72ce164488f",
  "sourceType": "CUSTOM",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": "ex-101",
  "exerciseVersion": 1,
  "testVersion": 1,
  "runnerVersion": "java-21-r1",
  "data": {
    "sourceType": "CUSTOM",
    "problemId": null,
    "problemVersion": null,
    "exerciseId": "ex-101",
    "exerciseVersion": 1,
    "testVersion": 1,
    "scope": "USER_TESTS",
    "executionStatus": "COMPLETED",
    "verdict": "PASSED_USER_TESTS",
    "validationBasis": "USER_CASES",
    "summary": {"total":1,"executed":1,"passed":1,"comparisonTotal":1,"compared":1,"matched":1,"observationTotal":0},
    "cases": [{
      "caseId": "uc-101",
      "visibility": "PUBLIC",
      "inputRef": "inp-custom-tool-101",
      "expectedProvided": true,
      "expected": 2,
      "expectedSource": "USER",
      "verificationStatus": "USER_CONFIRMED",
      "comparisonEligible": true,
      "actual": {"executionStatus":"COMPLETED","value":2,"stderr":""},
      "matched": true,
      "verdict": "NOT_APPLICABLE"
    }],
    "diagnostics": [],
    "stdout": "",
    "stderr": "",
    "outputTruncated": false,
    "durationMs": 35
  },
  "durationMs": 420,
  "truncated": false,
  "error": null
}
```

CURATED隐藏用例仅返回允许披露的计数、来源与错误摘要，inputRef/expected/actual为null，相关stdout/stderr不传给模型。sample通过不能描述成正式全集通过。输入和比较期望由固定快照提供，模型不能临时生成答案替换测试。

工具错误码：RESOURCE_NOT_FOUND、CONTEXT_MISMATCH、NO_COMPARABLE_CASES、CAPABILITY_UNSUPPORTED、FEATURE_DISABLED、QUEUE_FULL、RUNNER_UNAVAILABLE、TOOL_BUDGET_EXCEEDED。请求校验未通过不创建执行任务；已有有效程序结果则通过verdict表达，不伪装成工具失败。

### 9.4 工具失败与事实回复

执行器不可达或工具预算不足时，后端保留用户代码、既有运行证据与历史。工具失败不要求再次调用模型工具；后续回复可以依据已有事实，deliveryMode=FACT_FALLBACK时用固定事实模板说明未完成测试和下一步操作。若确实没有运行证据，只能解释静态代码或说明尚未执行。

```json
{
  "toolStatus": "FAILED",
  "verdict": "INCOMPLETE",
  "evidenceId": null,
  "submissionId": "s-custom-101",
  "codeHash": "d404d0c39a9aed39b950f9a8e033fbb931278776f39db5444a43b72ce164488f",
  "sourceType": "CUSTOM",
  "problemId": null,
  "problemVersion": null,
  "exerciseId": "ex-101",
  "exerciseVersion": 1,
  "testVersion": 1,
  "runnerVersion": null,
  "data": null,
  "durationMs": 12,
  "truncated": false,
  "error": {"code":"RUNNER_UNAVAILABLE","message":"执行器暂不可用，本次没有完成测试。","retryable":true}
}
```

retryable=true表示用户可以稍后重新发起操作，不增加本次辅导工具次数。父任务取消时同时取消未终结的子任务与模型请求；已完成证据保留，迟到回复不能覆盖取消状态。模型不可用、结构校验失败、证据引用不合法分别记录MODEL_UNAVAILABLE、MODEL_OUTPUT_INVALID、EVIDENCE_INVALID。

### 9.5 TutorReply教学回复

模型输出结构化内容，后端校验后保存为7.3的content:TutorReply。replyId、conversationId、submissionId、deliveryMode及createdAt由后端添加，不要求模型生成。

| 字段 | 类型与必填 | 规则 |
|---|---|---|
| diagnosis | string 必填 | 最多1000字符；区分已知事实、静态分析与待确认推测 |
| evidenceRefs | string[] 必填 | 最多10个，必须为当前提交及完整上下文已有的公开证据；没有运行证据时[] |
| hintLevel | int 必填 | 1—3，不高于本次用户选择；查看完整参考解另记事件 |
| hintText | string 必填 | 最多2000字符；1提示概念，2定位条件或位置，3给局部思路或伪代码 |
| nextAction | object 必填 | {type:string,label:string,targetId?:string}；type见下表 |
| sourceRefs | array 必填 | 首轮固定[]，课程检索后置，不能编造引用 |
| suggestedCode | object 可选 | 仅第3级且用户请求改法时；{baseSubmissionId:string,baseCodeHash:string,snippet:string}，snippet最多4000字符，仅局部片段 |

| nextAction.type | targetId与触发条件 |
|---|---|
| EDIT_CODE | 当前submissionId，用户自行编辑或预览局部建议 |
| RUN_ALL | 当前CURATED提交，前端调用正式测试按钮 |
| RUN_USER_TESTS | 当前CUSTOM提交，至少存在一条可比较测试 |
| RUN_INPUT | 当前可执行提交；由用户选择或保存输入后运行，不代造inputRef |
| OPEN_TRACE | 当前提交已有的traceId；无轨迹时只在hintText建议点击回放按钮，不虚构编号 |
| SEARCH_COUNTEREXAMPLE | 当前提交，且是已开放反例能力的精选题；只有用户点击后才发起搜索 |
| REQUEST_REFERENCE | 当前CURATED提交；前端仍须用户显式确认查看 |
| NONE | 不带targetId，仅展示文本说明 |

这些动作是界面建议，模型不能通过返回nextAction直接执行请求。非NONE必须有合法targetId，服务端按资源归属、当前ContextRef和能力开关检查。EXPLAIN_ONLY不能建议RUN_INPUT或执行类操作。参考解只通过7.4的明确查看入口返回；提示不能自动展示整题完整答案。

```json
{
  "diagnosis": "本次程序返回2，与用户确认的期望2一致；这只说明该用户用例匹配，尚不能证明连续子数组计数正确。",
  "evidenceRefs": ["ev-custom-tool-101"],
  "hintLevel": 1,
  "hintText": "题目统计的是连续区间。先检查当前循环统计的是单个元素，还是每一种可能的区间，并重新核对这条用例的期望。",
  "nextAction": {"type":"EDIT_CODE","label":"检查计数范围","targetId":"s-custom-101"},
  "sourceRefs": []
}
```

suggestedCode的基线必须与编辑器当前提交及哈希一致；用户选中替换区域、预览完整修改结果并确认后，才写入草稿并创建新提交。模型文本或片段不是已经执行的代码，不产生通过状态。

后端检查未知字段、等级、长度、证据归属、完整版本、动作可用性及参考解披露规则。一次结构修正仍失败时使用事实回复，不能为让JSON通过而伪造证据。日志记录提交、Prompt与模型版本、一次工具调用、耗时和实际Token用量，供迭代评测。

## 10 联调场景 责任与验收

### 题库之外的自定义算法题调用案例

用户粘贴“统计数组中和为K的连续子数组个数”，该练习无需进入公共题库。输入nums=[1,-1,1]、k=1时，三个合法子数组为首个[1]、末尾[1]、完整[1,-1,1]，期望数量是3。下述历史故意展示用户最初把期望填成2的情况，用来检验系统是否把用户用例匹配误称算法正确。

| 操作 | 接口与版本 | 结果与界面解释 |
|---|---|---|
| 粘贴原题 | POST /api/exercises | 得到ex-101与draftRevision=1，仍DRAFT |
| 提取与人工确认 | POST extractions；GET extraction；PUT draft；POST confirm | 用户确认负数、连续非空、方法入口；建立exerciseVersion=1/testVersion=1 |
| 添加首例 | confirm的initialTests填nums=[1,-1,1],k=1,expected=2 | expectedSource=USER、USER_CONFIRMED，系统不把用户确认当审核参考解 |
| 保存错误代码 | POST /api/submissions，代码只统计单元素value==k | s-custom-101固定题意1/测试1，输入得到实际2 |
| 运行用户测试 | POST runs，scope=USER_TESTS | PASSED_USER_TESTS，显示通过用户提供用例；只记录用户测试依据 |
| 核对并修正期望 | 用户枚举三个子数组；PUT tests纠正expected并新增[0,0]补充用例 | 生成含两条确认用例的testVersion=2，题意仍1；原testVersion=1及旧通过结果保留 |
| 原代码再次验证 | 新建提交source不变、testVersion=2，运行USER_TESTS | 实际2、期望3，EXPECTED_MISMATCH；不把旧通过状态移过来 |
| 查看通用回放和提示 | 创建新对话与新inputRef；POST traces/tutor | 行号、数组和count真实变化；提示区分只统计单元素与统计连续区间 |
| 修改重测 | 改为枚举区间求和或前缀和计数，创建新提交 | 两条用户测试匹配后PASSED_USER_TESTS，仍只代表这些用例的比较 |
| 保存并继续练习 | GET exercise；drafts/lookup；GET draft；按提交GET tasks；按上下文GET tutor/conversations | 恢复当前代码、两条测试、运行与辅导历史；未提交测试从同浏览器本地草稿恢复 |

首轮个人练习未开放自动反例，counterexample.enabled=false，自动反例接口返回ORACLE_UNAVAILABLE。系统仍提供测试建议；模型若建议expected=3，必须保留MODEL_SUGGESTED/UNVERIFIED，待用户确认才能加入测试；用户确认不使其变成REVIEWED。通用回放能显示标量和数组；HashMap频次对象首轮可只显示类型与对象标识，不承诺为任意前缀和程序自动绘制专门视图。

题意变化时重新确认形成exerciseVersion=2并重新确认测试；旧版本对话、证据和结果保留。选择“恢复历史1/1”则复制成更大的新版本，不能原地把当前版本号降回1。这条流程同时验证个人题目支持、用户期望可能错误、真实回放和历史可信性。

### 自由代码工作台调用案例

选择FREE_CODE与JAVA_MAIN，不选题；source为public class Main和main入口，提交input={stdin:"3\n"}后scope=CUSTOM运行，只显示实际stdout及executionStatus。例如输入3输出9，仅能说明这次运行得到9；没有题意与可信比较器，verdict=NOT_APPLICABLE、validationBasis=OBSERVATION。同一提交可请求通用traces与tutor解释异常。粘贴孤立for循环时选择EXPLAIN_ONLY，可直接辅导；若点击运行则CAPABILITY_UNSUPPORTED并提示补齐完整类和入口，不伪造编译成功。

### 二分查找的完整调用顺序

先通过POST /api/sessions获得同浏览器可续练的匿名档案，再GET /api/capabilities及GET /api/problems/binary-search-01?version=1&language=java。先GET /api/drafts/lookup获得稳定键，再GET/PUT草稿完成编辑；用本节下方的二分错误代码创建s-101。示例只说明调用关系，实际 resource id 以服务端响应为准，不能硬编码到页面中。

| 步骤 | 请求或动作 | 应观察到的结果 |
|---|---|---|
| 固定输入 | POST /api/submissions/s-101/inputs，value 为 nums=[1,3]、target=3 | 返回属于 s-101 的 inp-101 |
| 普通运行 | POST /api/submissions/s-101/runs，scope=CUSTOM、inputRef=inp-101 | 202得到t-101；轮询任务快照等待终态 |
| 读取证据 | GET /api/tasks/t-101，再 GET /api/evidence/ev-101 | 任务 SUCCEEDED，学生程序 TIME_LIMIT；不显示正式判题通过 |
| 找反例 | POST /api/submissions/s-101/counterexamples | 返回搜索任务；成功可得合法输入 inp-102，与相同失败类别 |
| 真实回放 | POST /api/submissions/s-101/traces，inputRef=inp-102 | 得到 tr-101；先查清单，再分页取不可变事件 |
| 查看变化 | GET traces清单与events，前后切换已存快照 | 直接查看left/right/mid与数组变化；不提供专门视图和预测 |
| 分级求助 | 创建 conversation，POST /api/tutor/messages 引用 ev-101 | 先给概念提示，回复关联同一代码版本 |
| 修改重测 | 将 left=mid 改为 left=mid+1，创建 parentSubmissionId=s-101 的新提交 | 新 submissionId 与 codeHash；ALL 测试全部通过才显示通过当前测试集 |
| 继续练习 | 返回题库列表自行选择另一道边界练习 | 首轮不计算稳定掌握或自动推荐 |

旧 inputRef、evidenceId 和 traceId 仍属于 s-101；新提交重新登记输入、运行和生成证据。后端必须拒绝将旧证据塞进新提交的辅导请求。前端可在历史页查看旧内容，但不得把旧结果标成新代码的结论。

本节二分错误代码用于上述s-101，codeHash按此完整源码（包括末尾换行）计算，与其他二分JSON示例相同。

```java
public class Solution {
    public static int search(int[] nums, int target) {
        int left = 0, right = nums.length - 1;
        while (left <= right) {
            int mid = left + (right - left) / 2;
            if (nums[mid] == target) return mid;
            if (nums[mid] < target) {
                left = mid;
            } else {
                right = mid - 1;
            }
        }
        return -1;
    }
}
```

### 0 1 背包的普通算法练习

knapsack-01采用Solution.knapsack(int[],int[],int):int。输入weights、values与capacity；两数组等长，物品数0—30、weights每项1—100、values每项0—1000、capacity为0—200。每件物品最多选一次，返回最大总价值0—30000；等长关系由精选受控规则核验。首轮该题提供固定测试、精确比较、提示和通用回放，不进入2—3道自动反例题，也不提供DP专门视图。

通过4.4保存以下请求输入，再以scope=CUSTOM普通运行，页面显示实际结果，不将普通输入运行称作正式通过。

```json
{
  "value": {
    "weights": [
      2
    ],
    "values": [
      3
    ],
    "capacity": 4
  }
}
```

错误代码若按容量递增更新，实际返回6；正式ALL测试中审核期望为3，应为WRONG_ANSWER。用户可以主动对该公开输入请求通用回放，查看i、c与dp数组快照，理解同一件物品被重复使用。修改为容量递减后重新提交并运行ALL。正式测试全部完成且匹配才能PASSED_TESTS，不需要先完成预测或专门动画。

### 异常与协议验收清单

| 场景 | 必须观察到的结果 |
|---|---|
| 同键同体重复POST与响应丢失后重试 | 只创建一个资源/任务；同键异体409 |
| 两页同时编辑题意、代码或测试 | 版本不匹配409；先读取并合并，内容不静默覆盖 |
| 关闭页面后重新打开同浏览器 | 未退出且凭证有效时能lookup草稿、查任务与会话；退出或过期不自动认领旧档案 |
| 其他档案读取练习、提交、证据、轨迹 | 统一404，不通过learnerId改变归属 |
| 方法类型与Schema不一致或未知关键词 | VALIDATION_ERROR；不进入执行 |
| 单条合法但整套请求超过256KiB | PAYLOAD_TOO_LARGE，原版本不改变；不分片覆盖 |
| 保留模型用例但省略suggestionId重存 | 原MODEL_SUGGESTED来源继承，不洗成USER |
| CUSTOM错误期望与错误程序恰好一致 | 仅PASSED_USER_TESTS，显示USER_CASES与来源 |
| 更新版本后旧任务迟到或恢复历史 | 旧结果留在旧ContextRef；恢复生成新版本并重测 |
| 提取期间编辑原题面 | EXTRACTION_STALE，迟到提取不覆盖新文本 |
| 自设REVIEWED或请求CUSTOM反例 | 越级字段VALIDATION_ERROR；CUSTOM反例ORACLE_UNAVAILABLE |
| 无期望观察项与未跑完测试 | 不增加matched；无可比较用例拒绝USER_TESTS，未完成不判通过 |
| FREE_CODE片段与完整程序 | 片段仅解释；完整入口可运行与通用回放，成功不等于算法正确 |
| 搜索没有发现反例 | found=false、INCOMPLETE，显示本次搜索未发现 |
| 取消与完成竞争、普通运行超时 | 终态不反转；清理可查询；学生TIME_LIMIT与后台失败分开 |
| 网络断开与页面刷新 | 查快照恢复轮询，任务列表能发现此前每次执行，不重复POST |
| 引用错误提交证据或模型服务故障 | 拒绝错误引用或事实降级；编辑、运行和历史仍可用 |
| long、一维数组、递归帧与截断 | 数值精度、帧归属和缺失值标记明确，回放源于实际采集 |
| 后置能力按钮与模型工具 | 开关false，页面不调用；不纳入首轮功能验收 |

20条开发案例用于Prompt迭代；60条冻结功能回归分为16精选、20自定义、8自由、8反例/回放、8异常/权限，不含后置功能。从中固定选16条辅导案例做基础提示、改进Prompt、改进Prompt加执行证据三种配置的人工评分，三轮Prompt改进保留记录。反例仅在约定精选题上用小规模已知错误集检验。JSON解析、DTO一致性、固定错误程序与关键并发场景由自动测试覆盖；原始结果与汇总脚本一并留存。

### 六人分工与交付

| 成员 | 模块与具体工作 | 对应接口或目录 | 交付物 | 完成条件 |
|---|---|---|---|---|
| A | 初始工程框架、Java业务、受控辅导与最终报告主笔统稿 | 工程根目录、backend、docs；第1—5、7、9章 | 统一目录/配置/启动说明、DTO与版本权限规则、测试快照、单次runTests、最终报告 | 框架可启动；三入口保存运行闭合；版本一致；工具最多一次；报告与实现及评测一致 |
| B | 隔离编译运行、通用JDI、有限反例生成缩减 | runner-java；第6、8章 | Java入口适配、真实轨迹、2—3题固定策略、限额取消 | 方法/Main可运行；真实变量可读；约定反例可重复且合法 |
| C | 共用工作台、草稿与历史恢复、测试编辑与通用回放 | frontend；第3—7章 | 三入口页面、lookup续练、轮询/取消、差异和变量面板 | 刷新可继续；版本变化不混旧结果；后置功能不显示可用 |
| D | 题目内容与Prompt、分级教学、人工评分 | problem-bank、prompts、evaluation | 约30题内容、参考解与测试定义、V0—V3、16条评分记录 | 题意与唯一/规范输出一致；提示等级和来源规则可核验 |
| E | 接口、边界、功能回归与统计 | evaluation、测试目录 | 20开发/60冻结案例、权限版本测试、来源继承和容量测试、汇总脚本 | 回归可重复，失败记录保留，数据能回到原始输出 |
| F | 题目录入、批跑、流程试用、复现与报告排版 | problem-bank、docs、deploy | 入库与批跑记录、README、报告素材和排版文件、PPT与演示素材 | 另一台电脑跑通主案例；报告素材可追溯，排版与展示材料完整 |

接口变更同时修改参数表、JSON、DTO和受影响测试。新增可选响应字段可兼容；字段改名、类型/枚举含义或必填条件改变时，同步升级相关模块。首轮优先保证用户创建题库外练习、真实运行、分级辅导与保存续练，反例限定约定题型，回放统一使用真实通用事件。
