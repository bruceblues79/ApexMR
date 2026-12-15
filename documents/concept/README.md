# Phantom E1 当前概念设计

最新自由练习设计见 [01 号试车场 · 回线环](phantom-e1-practice-circuit.md)与[赛道俯视图](phantom-e1-practice-circuit.svg)。试车场方案中的五条驾驶规则优先于 v1.7 主稿及旧机制图的冲突内容。

美术讨论见 [与风共舞，贴地飞行 · 车辆与驾驶显示文字提案](phantom-e1-art-direction.md)：基于最新驾驶规则展开车身、电驱结构、车载仪表与头盔 HUD。当前为待讨论的美术方向，不改变已确认玩法，也不代表视觉或实机验收。

当前保留[第五版整车效果图](phantom-e1-art-concept-v05.png)及[可编辑源图](phantom-e1-art-concept-v05.svg)，第一至第四版图片和源图已按用户要求移除。历史文字修订记录保留，当前造型说明见美术提案第十五章；概念图不作为生产建模定稿。

第五版的[独立整车美术审稿](phantom-e1-v05-independent-art-review.md)结论为概念图 PASS，无必须修正项；记录材质精修、配色建议与三维／头显待验证内容。

阶段一已交付[材质精修 v01](material-refinement/phantom-e1-material-study-v01.png)、[同尺度对照](material-refinement/phantom-e1-material-comparison-v01.png)与[可编辑源文件、蒙版及验证说明](material-refinement/README.md)。基于第五版保留造型，精修供能罩、后部机械罩及连接过渡；最终独立复核为 PASS（二维材质目标与可编辑交付），详见交付说明。

阶段二已交付[三视修订 v02](threeview-retouch-v02/README.md)（[总览](threeview-retouch-v02/threeview-overview.png)）：根据完整比对审核恢复第五版低伏侧形，统一俯视供能罩及材质，修正风挡、导流腔和后罩的跨视标注。[最新独立复核](threeview-retouch-v02/evidence/final-recheck.md)为 **PASS（同车 AIGC 多视概念参考）**。实际采用二维提取与修绘，未提交云生成；前／俯视包含补充设计，尚非标定正交图或生产定稿。v01 及其返修意见保留作追溯，当前参考使用 v02。

后续按[资产制作阶段计划](phantom-e1-asset-production-plan.md)推进：材质精修 → 三视图 → 零部件尺寸与拆分规划 → Tripo3D 语义拆分高模素模 → 共同研究拓扑流程并输出两级模型。本轮完成三视概念参考修订与独立复核；阶段三仍暂停，阶段四、五未启动。

开发先按 [Phase 02 白模验证计划](../plan/centripetal-phase-02-whitebox-plan.md)验证车辆结构、控制与加载，再进入正式资产制作。

返回[项目文档总入口](../README.md)。下列材料记录 v1.7 设计及其当时的验证边界。

1. [概念主稿](phantom-e1-concept-design.md)：总体设计；4.6 说明环境坐标、航向与显示逆变换；第六、七章为后续储能与爆能。
2. [v1.7 机制图 SVG](phantom-e1-control-design.svg)（[PNG 预览](phantom-e1-control-design.svg.png)）：历史配图，保留当时的机械关系与显示方案。
3. [几何专项说明](phantom-e1-grip-geometry-proposal.md)：合法握点集合与连续匹配方向已确认，实际求解、单手多解和双手仲裁待验证。
4. [开发风险与验证任务](phantom-e1-risk-discussion.md)：当前待解问题、方法、客观证据与推进顺序。
5. [当前交付与评审](phantom-e1-design-review.md)：当前材料范围、独立复核结论及资料来源。

机制图非比例，正视图为前轮和车身截面；合法曲面是示意，具体支点与 H 尚需确定。青色表示受控车/交互几何，金色表示物理轮廓/误差，不编码算法通过状态。

图文复核、程序实现和设备验收分别需要证据。v1.7 的既有评审不覆盖回线环的灰盒或实机表现。
