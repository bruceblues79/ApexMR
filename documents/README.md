# 项目文档入口

整理日期：2026-12-13。本入口索引概念、自由练习场设计和已验收的工程基线。

当前先做 **自由练习**。先看 [01 号试车场 · 回线环](concept/phantom-e1-practice-circuit.md)及[俯视图](concept/phantom-e1-practice-circuit.svg)。其中五条驾驶规则优先于 v1.7 主稿和旧机制图的冲突内容；主稿仍供查阅其余背景和原有约束。

下一阶段按 [Phase 02 白模验证计划](plan/centripetal-phase-02-whitebox-plan.md)推进：用 Editor 定义车辆几何，RD 先在两套白模上验证加载和 ECS，再替换成正式车把资产。

| 文件 | 用途与状态 |
| --- | --- |
| [concept/README.md](concept/README.md) | 概念材料的简短导航 |
| [概念主稿](concept/phantom-e1-concept-design.md) | v1.7；总体设计、4.6 环境坐标与相对运动、后续机制 |
| [开发风险与验证任务](concept/phantom-e1-risk-discussion.md) | v1.7 待解问题与验证方法；首轮场地验收以试车场方案为准 |
| [握点几何方案](concept/phantom-e1-grip-geometry-proposal.md) | 控把机制专项解释；获取/维持方向已确认，算法待验 |
| [当前交付与评审](concept/phantom-e1-design-review.md) | 当前材料、证据来源、复核状态与适用边界 |
| [v1.7 机制图 SVG](concept/phantom-e1-control-design.svg) / [PNG 预览](concept/phantom-e1-control-design.svg.png) | 历史机制图；双车、油刹和计圈的相冲突处以试车场方案为准 |
| [Phase 01 初始化计划](plan/centripetal-phase-01-initialization-plan.md) | 已完成的工程初始化基线，供查阅工程配置与范围 |
| [Phase 01 交接](plan/centripetal-phase-01-initialization-plan_hf.markdown) | 记录 2026-12-11 初始化和欢迎屏的交付及验收；不代表当前完整游戏状态 |
| [Phase 02 白模验证计划](plan/centripetal-phase-02-whitebox-plan.md) | 下一阶段，待实施；Editor 节点契约、RD／美术交接顺序和 Swan 验收 |

`concept/` 管设计，`plan/` 管工程计划与交接；白模验证结果用于收敛自由练习的后续实施范围。

命名说明：`ApexMR` 是工作区名称，`Centripetal` 是 Phase 01 工程/显示名称，`Phantom E1` 是概念文稿名称。此次整理不更改工程身份，也不据概念名称推定已完成产品更名。

首轮仍需确定复位入口、练习结束和部分计时细则，并验证几何、车辆模型、识别与录制。完整储能、爆能及正式竞赛为后续范围；文档通过不等于程序实现或实机通过。
