# 提示词版本

业务服务读取 extraction 和 tutor 下的同名文件。v0 是默认基线，v1 强化来源和提示等级，v2 增加证据版本及补测约束，v3 处理冲突和不完整信息。运行版按后端实际 JSON 字段组织输入和输出。V0 到 V3 目录保留作者原稿，不会打包。三轮设计依据、开发案例和实测记录统一保存在 [iteration-records](iteration-records) 中。

设置 MODEL_PROMPT_VERSION 为 v0、v1、v2 或 v3 并重启后端。无证据对照用 MODEL_EVIDENCE_ENABLED=false。开发集和冻结评分集分开使用，加载检查不能代替真实模型教学评分。详见[工作台联调](../docs/workspace-api.md)。
