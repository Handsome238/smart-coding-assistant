# Prompt V2 第二轮改进版

## 文件清单
- `question_extraction_v2.md`：增加题目/测试版本、来源和审核状态管理。
- `tutoring_v2.md`：增加代码/题目/测试证据版本核对、期望输出来源和单次工具授权。
- [第 2 轮迭代记录](../iteration-records/ITER-02_V1-to-V2.md)：第二轮修改理由及 20 个开发案例记录表。
- `README.md`：版本与执行说明。

## 上传位置
上传至仓库 `prompts/V2/`，不要覆盖 V0、V1。

## 实验状态
本目录保存 V2 设计稿；后端实际加载的运行版提示词位于 `prompts/extraction/v2.md` 与 `prompts/tutor/v2.md`。20 个开发案例的 V1/V2 实测对照（批次 `dev-20261229`）与评分已记录于 [ITER-02_V1-to-V2.md](../iteration-records/ITER-02_V1-to-V2.md) 和 [prompt-comparison-score-sheet.md](../scoring/prompt-comparison-score-sheet.md)。

## 对照控制
对同一案例的不同 Prompt 版本，固定模型版本、系统上下文、接口权限、工具可用性和预算；保存原始输入与完整输出。若某版本使用了额外工具或不同预算，应单独标注，不能将差异全部归因于 Prompt。
