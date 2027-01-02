# Prompt V3 第三轮改进版

## 文件清单
- `question_extraction_v3.md`：题意提取 V3。
- `tutoring_v3.md`：三级辅导 V3。
- [第 3 轮迭代记录](../iteration-records/ITER-03_V2-to-V3.md)：第三轮改进记录及20个案例对照表。
- `README.md`：版本说明。

## 上传位置
上传至仓库 `prompts/V3/`，保留 V0、V1、V2，不覆盖旧版本。

## 实验状态
本目录保存 V3 设计稿；后端实际加载的运行版提示词位于 `prompts/extraction/v3.md` 与 `prompts/tutor/v3.md`（后端已默认启用 `v3`，并于 2027-01-02 补充指令隔离与超范围拒答条款）。开发集 80 次实测与冻结子集 48 次实测结果已记录于 [ITER-03_V2-to-V3.md](../iteration-records/ITER-03_V2-to-V3.md) 和 [REAL-RUN-20261229.md](../iteration-records/REAL-RUN-20261229.md)。

## 对照实验要求
对同一案例的 V0—V3 对照应固定模型版本、系统上下文、接口权限、工具可用性和预算。保存原始输入和完整输出。若工具调用次数或预算不同，应单独记录，避免将工具差异误判为 Prompt 效果。
