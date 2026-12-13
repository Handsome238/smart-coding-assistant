# 个人练习草稿接口联调

本轮实现配套接口文档的 3.6—3.8：创建个人练习、查询列表与详情、读取和修改题意草稿。只需启动业务后端，不依赖模型、执行器或前端。当前页面仍使用本机草稿，尚未调用这些接口。

刚创建的资源处于 `DRAFT`，`draftRevision` 从 1 开始。手动结构化定义可以保存为候选；后续显式调用 [题意确认接口](exercise-confirmation.md) 才生成不可变题意与测试版本。`features.customExerciseDrafts=true` 表示草稿接口可用，`features.exerciseConfirmation=true` 表示确认可用；`customExercises=false` 表示完整自定义练习流程尚未开放。独立测试维护和历史恢复已开放，真实运行需配置执行器。

## 一键联调

在仓库根目录启动后端，再开一个终端执行：

```powershell
.\scripts\dev.ps1 backend
```

```powershell
.\scripts\exercise-draft-smoke.ps1
# 后端使用其他地址时：
.\scripts\exercise-draft-smoke.ps1 -BackendUrl http://127.0.0.1:18080
```

脚本创建两份临时匿名档案，在第一份档案中建立练习，检查重复创建、读取、修改、冲突、另一档案访问和标题字面量搜索，结束时撤销两份会话。脚本不输出访问令牌。当前没有练习删除接口，因此测试草稿会留在测试档案下；请在本机开发数据库运行。

## 调用顺序与公共规则

先调用 `POST /api/sessions` 获取匿名档案访问令牌。后续草稿接口都携带 `Authorization: Bearer <accessToken>`，不接受客户端指定 `ownerLearnerId`。创建练习还必须携带 `Idempotency-Key`，格式为 8—64 位字母、数字或连字符；一次新建动作使用一个新键，网络重试保持原键。

所有业务响应使用 `code/message/data/requestId`；失败响应还带 `error.retryable` 与 `error.details`。请求编号也出现在 `X-Request-Id` 响应头中。JSON 中列为必填但可空的字段必须显式传 `null`，未知字段和重复查询参数会被拒绝。示例中的编号、时间和令牌占位符须替换成实际返回值。

| 方法与路径 | 请求 | 成功结果 |
|---|---|---|
| `POST /api/exercises` | 创建正文、Bearer、幂等键 | 201，资源编号、DRAFT 和修订号 1 |
| `GET /api/exercises` | 可选 `q/status/limit/cursor` | 200，`items/nextCursor/hasMore` |
| `GET /api/exercises/{exerciseId}` | 无正文 | 200，当前资源详情 |
| `GET /api/exercises/{exerciseId}/draft` | 无正文或查询参数 | 200，原题面、候选定义与修订号 |
| `PUT /api/exercises/{exerciseId}/draft` | 完整修改正文，含基线修订号 | 200，保存后的草稿与新修订号 |

## 1. 创建原始题面草稿

```http
POST /api/exercises HTTP/1.1
Authorization: Bearer <accessToken>
Idempotency-Key: exercise-create-0001
Content-Type: application/json

{
  "title": "和为K的连续子数组",
  "rawStatement": "给定可含负数的整数数组nums与整数k，统计和等于k的非空连续子数组数量。",
  "language": "java",
  "entryMode": "JAVA_METHOD"
}
```

`title` 为 1—100 字，`rawStatement` 为 1—20000 字，均不能为空白。长度按 Unicode 码点计数；请求正文另受 256 KiB 上限约束。`entryMode` 只能为 `JAVA_METHOD` 或 `JAVA_MAIN`。`language=c` 返回 `FEATURE_DISABLED`，其他未定义语言返回参数错误。

HTTP 201 的完整响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "exerciseId": "ex-example-001",
    "status": "DRAFT",
    "draftRevision": 1,
    "currentExerciseVersion": null,
    "currentTestVersion": null,
    "createdAt": "2026-12-05T08:05:00Z"
  },
  "requestId": "req-example-create"
}
```

同一档案以相同键、相同正文重试，仍返回原创建结果，不新增练习；JSON 空格和字段顺序不影响相同正文判定。相同键换了正文则返回 409 `IDEMPOTENCY_CONFLICT`。不同档案的相同键互不影响。后续修改草稿不改变已保存的创建响应。

## 2. 查询列表与详情

```http
GET /api/exercises?status=DRAFT&q=%E5%AD%90%E6%95%B0%E7%BB%84&limit=20 HTTP/1.1
Authorization: Bearer <accessToken>
```

`q` 是标题的大小写敏感字面量包含查询，长度为 1—100 字；URL 中中文和特殊字符应编码。`%` 和 `_` 不表示 SQL 通配符。`status` 只能为 `DRAFT` 或 `CONFIRMED`，确认后的资源可按后者筛选。`limit` 默认 20、范围 1—100。

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "items": [
      {
        "exerciseId": "ex-example-001",
        "title": "和为K的连续子数组",
        "status": "DRAFT",
        "currentExerciseVersion": null,
        "currentTestVersion": null,
        "lastPracticedAt": null,
        "practiceStatus": "NOT_STARTED",
        "updatedAt": "2026-12-05T08:05:00Z"
      }
    ],
    "nextCursor": null,
    "hasMore": false
  },
  "requestId": "req-example-list"
}
```

`hasMore=true` 时，将返回的 `nextCursor` 原样作为下一页的 `cursor`，同时保持原 `q/status/limit`。游标绑定当前档案、筛选条件、页大小和排序位置；不能跨档案使用或自行修改。列表按最近实际练习时间降序（null 后置）、更新时间降序、编号降序排列；当前草稿没有实际练习时间，因此按更新时间和编号排列。列表不是冻结快照，编辑后建议从第一页重新查询。

资源详情使用 `GET /api/exercises/ex-example-001`，无正文。未确认资源不提供 `exerciseVersion/testVersion` 查询参数；下面是未确认状态，详情不会把候选定义当成已确认题意。确认后默认读取当前快照，也可成对指定两个版本读取历史，完整示例见 [题意确认联调](exercise-confirmation.md)。

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "exerciseId": "ex-example-001",
    "ownerLearnerId": "l-example-001",
    "title": "和为K的连续子数组",
    "status": "DRAFT",
    "draftRevision": 1,
    "currentExerciseVersion": null,
    "currentTestVersion": null,
    "definition": null,
    "testSet": null,
    "capabilities": {
      "compile": false,
      "run": false,
      "userTests": false,
      "trace": false,
      "prediction": false,
      "counterexample": {"enabled": false, "reason": "ORACLE_UNAVAILABLE"}
    },
    "lastPracticedAt": null,
    "practiceStatus": "NOT_STARTED",
    "updatedAt": "2026-12-05T08:05:00Z"
  },
  "requestId": "req-example-detail"
}
```

## 3. 读取和修改题意草稿

`GET /api/exercises/ex-example-001/draft` 返回可变的草稿内容。刚创建时 `definition` 和 `extractionId` 都为 null。

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "exerciseId": "ex-example-001",
    "draftRevision": 1,
    "title": "和为K的连续子数组",
    "rawStatement": "给定可含负数的整数数组nums与整数k，统计和等于k的非空连续子数组数量。",
    "definition": null,
    "extractionId": null,
    "updatedAt": "2026-12-05T08:05:00Z"
  },
  "requestId": "req-example-draft"
}
```

修改时使用最后读取的 `draftRevision` 作为 `baseDraftRevision`。以下五个字段全部必填；没有结构化定义或模型提取结果时明确传 null。

```http
PUT /api/exercises/ex-example-001/draft HTTP/1.1
Authorization: Bearer <accessToken>
Content-Type: application/json

{
  "baseDraftRevision": 1,
  "title": "和为K的连续子数组计数",
  "rawStatement": "统计数组中和等于k的非空连续子数组数量。允许负数与0，数组可以为空。",
  "definition": null,
  "extractionId": null
}
```

PUT 替换整份可变草稿，不是局部 PATCH。已确认资源仍可修改草稿，但旧的题意和测试快照保持不变；新的候选需再次明确确认。成功返回 HTTP 200，结构与 GET 草稿一致：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "exerciseId": "ex-example-001",
    "draftRevision": 2,
    "title": "和为K的连续子数组计数",
    "rawStatement": "统计数组中和等于k的非空连续子数组数量。允许负数与0，数组可以为空。",
    "definition": null,
    "extractionId": null,
    "updatedAt": "2026-12-05T08:06:00Z"
  },
  "requestId": "req-example-update"
}
```

再次使用基线 1 会返回 409，不覆盖修订号 2 的内容：

```json
{
  "code": "VERSION_CONFLICT",
  "message": "草稿已被修改，请读取最新版本后处理差异",
  "data": null,
  "error": {"retryable": false, "details": []},
  "requestId": "req-example-conflict"
}
```

前端遇到冲突应重新读取并展示差异，由用户决定保存内容；不能只把基线改成最新号后自动覆盖。错误码和 HTTP 状态用于判断，`message` 的具体文本由服务端提供。

## 4. 保存手动整理的候选定义

下面是可放入 PUT 的完整 `definition` 示例。当前修订号为 2 时，PUT 仍需传 `baseDraftRevision=2`、`title`、`rawStatement` 和 `extractionId=null`。

```json
{
  "title": "和为K的连续子数组计数",
  "statement": "统计数组中和等于k的非空连续子数组数量。允许负数与0，数组可以为空。",
  "entrySpec": {
    "mode": "JAVA_METHOD",
    "className": "Solution",
    "methodName": "countSubarrays",
    "parameters": [
      {"name": "nums", "type": "int[]"},
      {"name": "k", "type": "int"}
    ],
    "returnType": "int"
  },
  "inputSchema": {
    "type": "object",
    "properties": {
      "nums": {"type": "array", "items": {"type": "integer", "minimum": -1000, "maximum": 1000}, "minItems": 0, "maxItems": 200},
      "k": {"type": "integer", "minimum": -200000, "maximum": 200000}
    },
    "required": ["nums", "k"],
    "additionalProperties": false
  },
  "outputSchema": {"type": "integer", "minimum": 0, "maximum": 20100},
  "constraints": ["子数组连续且非空", "允许负数与0"],
  "constraintsConfirmed": false,
  "constraintSchema": null
}
```

非空候选定义必须包含所有字段，并通过 EntrySpec 与受支持 Schema 子集的检查。`constraintsConfirmed=false` 可以保留待确认状态，`constraintSchema` 当前只能为 null。不接受额外字段、任意 JSON Schema 引用、任意正则、嵌套对象或二维数组。候选保存不生成 `exerciseVersion/testVersion`；未确认资源的详情中 `definition` 仍为 null，已确认资源则保留最近的确认快照。读取 `/draft` 才能看到当前候选。准备确认时，先把用户检查过的定义以 `constraintsConfirmed=true` 保存，再调用确认接口；该调用以已保存定义为准，不额外接收一份定义。

手动整理时传 null，采用模型提取时传本草稿修订的真实 `extractionId`。用户不能通过自行填写提取编号或审核状态来提高内容的可信等级。

## 配置与排错

| 情况 | HTTP / code | 处理 |
|---|---|---|
| 未登录或凭证失效 | 401 / `AUTH_REQUIRED` 或 `SESSION_EXPIRED` | 使用有效匿名会话 |
| 不存在或属于其他档案 | 404 / `RESOURCE_NOT_FOUND` | 检查当前档案和资源编号 |
| 修改使用旧修订号 | 409 / `VERSION_CONFLICT` | 读取新草稿，处理差异后再保存 |
| 创建时同键异体 | 409 / `IDEMPOTENCY_CONFLICT` | 新动作使用新键，重试使用原正文 |
| 字段、类型、查询参数或游标不合法 | 400 / `VALIDATION_ERROR` | 按字段详情修正；旧游标失效时回到第一页 |
| 题面或正文超过限制 | 413 / `PAYLOAD_TOO_LARGE` | 缩短内容或减少正文大小 |
| 请求 C 或模型关闭且提取编号不存在 | 403 / `FEATURE_DISABLED` | 使用 Java 和手动整理，或关联有效的提取记录 |

分页游标使用 HMAC 签名。可设置 `CURSOR_SIGNING_KEY`（对应 `app.pagination.cursor-signing-key`）为至少 32 个 UTF-8 字节的高随机字符串；不要把实际值写入仓库。不配置时，服务启动后生成仅在当前进程使用的随机密钥，重启会使旧游标失效，重新从第一页查询即可。需要跨重启保持游标有效时，在环境中提供稳定的密钥。
