# 开发协作与小步提交

先看 `implementation-status.md` 了解当前能力，再按 `api.md` 实现下一条可验收链路。不要因完整文档写有某个接口，就假定初始框架已实现它。

## 共同约定

- Java 业务代码放在 `cn.edu.smartcoding.backend` 对应业务包；运行器放在 `cn.edu.smartcoding.runner`。对外 DTO、业务服务和持久化代码按所属功能组织。
- 数据库变更使用递增 Flyway 文件。V1 已用于会话，V2 已用于个人练习草稿，V3 已用于题意确认及测试快照，V4 已用于版本历史及恢复幂等；V5 用于工作台和已发布题目，后续新增 V6 及更高版本，已被其他人使用的迁移文件不原地重写。
- 新接口同步修改参数、返回对象、错误语义和一个可复现样例。遵守统一外壳、归属、来源、版本与未知字段拒绝规则。
- 前端请求集中于 `src/api`，页面不自行拼出第二套身份和结果语义。本机草稿与服务器版本保存分别展示。
- 未实现、模型失败或没有证据时显示实际状态；禁止以演示 JSON 冒充真实判题、提示或回放。

## 分模块联调顺序

A 的后端提交、任务、证据与模型接口已经提供，按[工作台联调](workspace-api.md)对接。以下是跨模块验收目标。

| 小步 | 主要修改位置 | 本步完成条件 |
|---|---|---|
| 个人题前端接入 | C：自定义入口；A：既有个人练习 API | 后端草稿、确认、测试维护、历史与恢复已提供；页面区分候选和确认版本，处理 409 冲突、恢复确认和 404 归属错误 |
| 固定代码提交 | A：submission；C：编辑器保存 | 规范化代码和哈希固定，后续编辑不改旧提交 |
| Main 隔离执行原型 | B：execution；E：超时与输出案例 | 完整容器隔离、限额和清理通过，再开放普通运行 |
| Solution 适配与比较 | B：comparison；A：测试快照 | 方法输入类型与返回一致，四种结论不混用 |
| 任务结果和刷新发现 | A：task/evidence；C：轮询 | 同一提交可找回任务，旧结果不会覆盖新版本 |
| 证据辅导 | A：tutor；D：Prompt | 回复只引用匹配证据，工具预算最多一次 |
| 真实回放与约定反例 | B、C、E | 真事件可核对，合法失败可重放，未找到不报通过 |

表中是代码推进顺序，不是额外增加的产品范围。具体细节继续按两份项目文档执行。

后端请求顺序、字段与错误示例见 [个人练习草稿联调](exercise-drafts.md)、[题意确认联调](exercise-confirmation.md) 和 [测试与历史联调](exercise-versions.md)。当前 `customExerciseDrafts`、`exerciseConfirmation`、`exerciseVersionManagement` 开放而 `customExercises` 仍关闭。草稿保存成功不等于题意确认，题意确认成功也不等于测试通过。修改时保留最后读取的 `draftRevision` 作为 `baseDraftRevision`；确认还需携带当前题意/测试版本作为基线，首次均为 null。遇到冲突先读取新草稿和版本，让用户处理差异，不能换成新基线后静默覆盖。

后续模块读取已确认快照时绑定 `exerciseVersion/testVersion`，不要直接拿可变 `/draft` 内容作为执行依据。重新确认的 `initialTests` 必须明确提供，空数组代表本次不保留测试。历史读取只读，恢复接口只复制为新版本，不改当前未确认草稿。只调整测试时用 `/tests`，题意编号不变；修改题意再确认时才同时生成新的题意和测试编号。`USER_CONFIRMED` 只表示用户确认了期望来源，不表示存在可信参考解或代码已经运行。

## Git 操作

所有成员直接在 `main` 开发、提交和推送，具体规则以 [README 的 Git 协作规则](../README.md#git-协作规则) 为准。不另建功能分支，不使用 PR 或 merge；拉取统一使用 `git pull --rebase origin main`。

```powershell
# 工作区干净时，先同步 main 再开始开发
git status
git switch main
git pull --rebase origin main

# 修改代码并运行与本次修改有关的检查
git diff --check
git diff
git add backend/src/main/java/cn/edu/smartcoding/backend/exercise
# 其他相关迁移和测试同样明确选择后再提交
git commit -m "feat(exercise): 保存个人题原文草稿"

# 推送前同步其他成员的新提交，必要时重新运行相关检查
git pull --rebase origin main
git push origin main
```

提交信息写清实际改动，例如 `feat(session)`、`fix(runner)`、`test(exercise)`、`docs`。业务、测试和必要文档一起提交；依赖升级、格式整理和新功能尽量分开。不要将整个开发目录直接打包后放入 Git。

rebase 冲突按文件处理，暂存解决后的文件后执行 `git rebase --continue`；取消用 `git rebase --abort`。推送被拒绝时重新拉取、检查后再推送，不使用 merge 或强制推送，不改写已推送的提交。

每次推送自动触发 GitHub Actions 的 `Build and test`。在 [Actions 页面](https://github.com/Handsome238/smart-coding-assistant/actions) 确认本次提交的 Java 与前端检查通过；检查失败时修复并新增提交，其他成员拉取前留意最新检查状态。

接口联调时提交可解析的请求/响应示例和失败案例。完成一条主流程后，在另一台电脑按 README 复现，再把实际截图与数据交给报告撰写。

## 报告材料

A 制定提纲并主笔统稿；B、C、D、E、F 分别提交自身模块说明与证据。F 整理图表、素材和排版。现有章节见[报告初稿](report-draft.md)，已包括版本、任务与模型调用设计；完整判题、算法创新和模型效果须等待实际实现与评测后补写。
