# Phantom E1 三视修订 v02

日期：2026-12-15。根据 v01 全车比对审核修订；最新独立复核结论为 **PASS，仅限同一第五版车型的 AIGC 多视概念参考**。

## 图稿

- [三视总览](threeview-overview.png)：2160 × 1280。
- 干净分图：[前视](front.png)（504 × 708）、[侧视](side.png)（1120 × 631）、[俯视](top.png)（458 × 1061）。俯视车头朝上，侧视车头朝左；总览为比较排版，不是统一比例的标定投影。
- 透明背景：[前视](front-cutout.png)、[侧视](side-cutout.png)、[俯视](top-cutout.png)。
- [部件跨视对应](evidence/component-correspondence.png)：供人审阅；模型输入优先用无字分图，并同时携带第五版及材质基线。
- [完整修订包](../phantom-e1-threeview-v02.zip)。

## 本轮修改

1. 从阶段一材质基线等比缩放、裁切并提取侧视，恢复第五版低伏车头、低罩、薄尾、车腹与双轮的整体关系。
2. 降低前视风挡和前罩；轮胎及下叉区域保持原像素。
3. 俯视供能罩统一为短前坡、低折顶、后收坡的一体石墨罩，补齐宽面反射、细纹和座前过渡；调整白色侧翼的位置关系。双握把及左右操作杆保留。
4. 对应图将 F1 定位到玻璃驾驶者侧终止边、A1 定位到导流腔可见暗面，M 改为俯视同侧的遮挡区域括号，撤销轮胎面上的隐藏轴端落点。

实际方法为二维来源提取、修绘和材质合成，没有提交云图像生成，也没有创建三维代理。

## 审核与证据

- [最终独立复核](evidence/final-recheck.md)：直接查看当前整组图及两张基线；两项二次返修已关闭，全车未发现新增必要修改。
- [首轮 v02 返修意见](evidence/first-round-revision.md)：历史 REVISION，针对较早的俯视材质和标注；不可当作当前图身份。
- [原 v01 完整审核](../threeview-retouch-v01/evidence/concept-comparison-review.md)。
- [侧面对照](evidence/side-source-comparison.png)、[俯视修订对照](evidence/top-comparison.png)、[像素与哈希验证](evidence/verification.json)。
复算结果：侧视完全不透明主体与等比缩放裁切基线的 RGB 差异为 0 像素；前视 y≥358 与 v01、俯视 y≤320 与 v01 的 RGBA 差异均为 0 像素；总览内三幅图与独立分图逐像素一致。以上仅证明记录区域的保留和交付一致，不证明三维几何正确。

## 来源与使用边界

造型权威来源为[第五版](../phantom-e1-art-concept-v05.png)，材质参照为[阶段一精修](../material-refinement/phantom-e1-material-study-v01.png)。前视和俯视包含源图未唯一规定的补充设计；座宽、圆角座面、风挡曲率、隐藏后罩轮廓及腔内连接未测定。

可作为同车的多视外观输入，不能称为工程正交图、唯一三维还原或生产资产定稿。本轮交付不代表阶段三已经启动，未提交付费三维生成。
