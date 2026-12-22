# Phantom E1 当前概念设计

车辆外观以[第五版整车概念](phantom-e1-art-concept-v05.png)定造型、[阶段一精修图](material-refinement/phantom-e1-material-study-v01.png)定材质、[三视图 v03](threeview-retouch-v03/README.md)定各视角的外观。三视图阶段已认可。可直接[查看总览](threeview-retouch-v03/threeview-overview.png)或[下载图包](phantom-e1-threeview-v03.zip)。

最新自由练习设计见 [01 号试车场 · 回线环](phantom-e1-practice-circuit.md)与[赛道俯视图](phantom-e1-practice-circuit.svg)。试车场方案中的五条驾驶规则优先于 v1.7 主稿及旧机制图的冲突内容。

美术讨论见 [与风共舞，贴地飞行 · 车辆与驾驶显示文字提案](phantom-e1-art-direction.md)：基于最新驾驶规则展开车身、电驱结构、车载仪表与头盔 HUD。当前为待讨论的美术方向，不改变已确认玩法，也不代表视觉或实机验收。

可编辑资产见[整车造型源图](phantom-e1-art-concept-v05.svg)和[材质源文件与蒙版](material-refinement/README.md)。[阶段三尺寸与拆分交接](stage03-dimensions-and-parts/README.md)已列出可用于装配的硬点、部件和待测净空；[资产制作计划](phantom-e1-asset-production-plan.md)中的模型供应尚未启动。

开发先按 [Phase 02 白模验证计划](../plan/centripetal-phase-02-whitebox-plan.md)验证车辆结构、控制与加载，再进入正式资产制作。

返回[项目文档总入口](../README.md)。下列材料记录 v1.7 设计及其当时的验证边界。

1. [概念主稿](phantom-e1-concept-design.md)：总体设计；4.6 说明环境坐标、航向与显示逆变换；第六、七章为后续储能与爆能。
2. [v1.7 机制图 SVG](phantom-e1-control-design.svg)（[PNG 预览](phantom-e1-control-design.svg.png)）：历史配图，保留当时的机械关系与显示方案。
3. [几何专项说明](phantom-e1-grip-geometry-proposal.md)：合法握点集合与连续匹配方向已确认，实际求解、单手多解和双手仲裁待验证。
4. [开发风险与验证任务](phantom-e1-risk-discussion.md)：当前待解问题、方法、客观证据与推进顺序。
5. [当前交付与评审](phantom-e1-design-review.md)：当前材料范围、独立复核结论及资料来源。

机制图非比例，正视图为前轮和车身截面；合法曲面是示意，具体支点与 H 尚需确定。青色表示受控车/交互几何，金色表示物理轮廓/误差，不编码算法通过状态。

图文复核、程序实现和设备验收分别需要证据。v1.7 的既有评审不覆盖回线环的灰盒或实机表现。
