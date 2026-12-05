# 前端工作台

Vue 3 + TypeScript + Vite + Monaco Editor。使用 Node.js 22.12 或更新版本；项目已在 Node.js 24 上验证。

```powershell
npm ci
npm run dev
```

打开 http://localhost:5173。开发服务器将 `/api` 和 `/actuator` 代理到 `http://127.0.0.1:8080`。需要其他后端地址时，在启动前设置 `BACKEND_URL`；它是开发代理配置，不是浏览器密钥。

```powershell
npm test
npm run build
npm run format:check
```

## 目录

```text
src/
├── api/                    统一响应、来源上下文、会话及能力 API 客户端
├── components/workspace/   共用 Monaco 编辑器
├── state/                  档案会话、本机草稿存储
├── views/                  三个入口共用的工作台
├── router.ts               三入口路由；hash 路由支持静态托管刷新
├── App.vue                 导航、匿名档案与连接状态
└── styles.css              共享样式与窄屏布局
tests/                      请求契约、草稿隔离与异常恢复测试
```

## 本次可用

- 三个入口与共用编辑器，按入口和当前档案独立保存本机代码、题意与输入草稿；刷新恢复。
- 通过真实后端创建、恢复及退出匿名会话，读取实际能力；失败显示错误，不生成模拟结果。
- `JAVA_MAIN` 的编辑模板。完整方法入口表单、正式练习、测试集、运行、辅导和回放由后续模块接入。
- 模型与执行能力没有接入时，按钮保持关闭；即使后端将来开放能力，也须完成前端对应动作实现后才启用。

本机草稿不是服务端 `code_draft` 或 `exercise_draft`，没有服务端版本编号，也不承诺跨设备恢复。退出会清除当前档案在本机的凭证和草稿；访客草稿与其他档案隔离。编辑器首次加载失败会回退为普通文本编辑框。

Monaco 编辑器单独按需加载，生产构建会提示编辑器块超过 500 kB；页面主入口不包含该大块。`package.json` 将 Monaco 的间接依赖 DOMPurify 固定为已修复版本，更新 Monaco 时应同时检查该 override 是否还需要。

## 后续接入位置

1. 在 `api/types.ts` 增加完整 DTO，并与 `docs/api.md` 对照。
2. 在 `api/` 按业务资源增添调用；不要在组件里散落 `fetch`。
3. 将题目确认、测试编辑、任务结果等拆为 `components/workspace/` 子组件，继续复用工作台。
4. 服务端草稿接入后，以文档的来源、版本、`draftKey` 和 `revision` 规则替换对应本机编辑流程；不可把本机缓存当作正式版本。
5. 判题、个人测试匹配、普通运行与未发现反例各有独立结果文案，不从任务 `SUCCEEDED` 推断算法正确。
