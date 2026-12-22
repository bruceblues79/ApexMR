# Phantom E1｜Tripo 多视图生成规格

目标：取得一份可供 Blender 重建、贴面和后续法线烘焙的高密度拆件素模。首轮拿车把与前轴、坐垫、前后轮验证重建流程。首单已获确认，采用 H3.1。

## 输入

使用认可的 v03 无标注分图：[前视](../concept/threeview-retouch-v03/front.png)（504×708）映射 `front`，[左侧视](../concept/threeview-retouch-v03/side.png)（1120×631，车头朝左）映射 `left`。[H 系列多视图 API](https://developers.tripo3d.com/zh/docs/generation-multiview-to-model/standard)只接收 `front / left / back / right`，前视必填，最少两张；留空后视和右视即可。[俯视](../concept/threeview-retouch-v03/top.png)（458×1061，车头朝上）留作本地验收风挡、把座、供能罩和坐垫；不填入任何侧面或背面槽。两张提交图均超过官方建议的 256×256 px。若回件在未观测侧差异过大，再考虑补同车右视或后视，不先引入未经确认的合成视图。

## 语义说明（多视图 API 未列 `prompt` 字段，作为验收说明）

> Reconstruct the same Phantom E1 motorcycle shown in the supplied views, assembled upright with straight steering. Preserve the low body silhouette, broad fairing shoulders, a single faceted cover ahead of the saddle, the thin raised tail, and the windscreen extending rearward over the handlebar mounts. Return a dense, untextured geometry reference. Where part generation is supported, keep the handlebar assembly, front fork and axle assembly, seat pad, front wheel, rear wheel, fairing, windscreen, and rear swingarm as separate meshes in their assembled positions. Keep wheel centers and the cylindrical grip directions clear. Keep distinct lever shapes where visible. Use closed exterior housings; omit hidden internals, exposed chains, gears, labels, and decorative text.

## 首单参数与费用

- 直接使用官方 API。确认下单后，经 [POST /v3/files](https://developers.tripo3d.com/zh/docs/files) 上传两张 PNG 获取文件 token，再向 `POST /v3/generation/multiview-to-model` 提交如下参数。现用 `tripo image` CLI 仅接受一张图，不能代替该流程。

```json
{
  "model": "v3.1-20260211",
  "inputs": [
    {"front": {"file_token": "<front_token>"}},
    {"left": {"file_token": "<left_token>"}}
  ],
  "geometry_quality": "detailed",
  "face_limit": 2000000,
  "generate_parts": true,
  "texture": false,
  "pbr": false,
  "export_uv": false
}
```

- 多视图参数页明确列出 H3.1 的超清上限为 200 万面。它限制输出面数，实际拆件结果的面数、零件数和网格质量以 GLB 检查为准。[H3.5](https://developers.tripo3d.com/en/models/v3-5) 超清最多 500 万面，保留作单独对照。
- 按[官方定价](https://developers.tripo3d.com/zh/pricing)估算：H3.1 无贴图多视图 ¥1.40 + 超清 ¥1.40 + 分部件 ¥1.40 = **¥4.20（60 积分）**。H3.5 同配置估算 ¥5.25。首单不叠加贴图、格式转换或后处理费用。失败或取消不扣费；余额不能提现。成功后通过[任务查询](https://developers.tripo3d.com/zh/docs/task-query)核对实际扣费与下载链接，服务端产物保留 7 天。
- 不从概念图推断实际毫米值。回件在 Blender 对齐[硬点表](../concept/stage03-dimensions-and-parts/hardpoints.md)；自动缩放不作为握距、轴距或座面高度的验证。

## 回件验收

优先确认车把与前轴、坐垫、前后轮是否确实可分离，零件是否保持装配位置，能否单独作为重建或烘焙参考。保留原始高模；记录总面数、各网格面数、误合并、缺失及穿插位置。检查左右握把走向、前轮与叉的关系、座面外轮廓，以及每只轮胎是否与各自的轮毂同轴。Tripo 的拆件不是最终运行时层级；以[拆件与安装表](../concept/stage03-dimensions-and-parts/parts.md)决定归属，隐藏内部不补建，封闭表面的小细节后续用材质和法线表达。

如果首轮整体形状可用、少数部件被焊合，先评估在 Blender 重建这些件。确需让 API 读部件名称时，另有[模型智能分割](https://developers.tripo3d.com/en/docs/mesh-smartsegment)入口支持 `hint`，可针对现有 GLB 指定车把、前叉、坐垫和两轮。该任务另计 ¥3.85，是否保留所需网格密度与形状需比较结果，不列入首单。

## 首单验收：车头与车尾不通过

用户另判定车头也不合格，整车回件不作为主模型。[原始 GLB](../../art-assets/tripo/phantom-e1-v03-h31-ultra-parts.glb)和[三视图](../../art-assets/tripo/phantom-e1-v03-h31-three-views.png)已归档。用户与独立子代理对车尾的判定一致：[俯视对照与分件着色](../../art-assets/tripo/phantom-e1-v03-h31-tail-review.jpg)显示，v03 白色外壳包住座垫两侧，座后向中线收成单尖，尖端之后仍露出后胎；回件俯视从座后向两侧外张，横缝之后分成两个圆钝尾瓣。回件的正交侧视仍能看出薄尾上挑与轮上留空，不能用这个侧视相似性覆盖俯视失配。

分件着色确认错误的双瓣与座区附近表面都在 `tripo_part_3`（橙色），`tripo_part_10`（蓝色）沿着座尾两侧邻接。不能直接删除整个 3 号件，或假定它等同于设计清单里的 `tail_shell`。原 GLB 保留；作为局部几何参考继续验收车把、前轴、坐垫及轮组。尾段不作为贴面或法线烘焙源。

建议先在 Blender 副本里从座垫后缘至尾尖单独重建 `tail_shell`，先以 v03 俯视定宽度收束和单尖、侧视定上挑和下缘，再用少量截面做出带厚度的对称壳。先隔离双瓣并保留接合所需座前几何，排查蓝色邻接件是否露边。验收用未上材质的俯、侧正交图及后斜视：俯视收成单尖并露后胎，侧视保留薄上挑和轮上留空，后斜视扫光不显接缝折痕或穿插。这一轮不重下单；如需比较生成路线，须补可信的后视约束再评估。
