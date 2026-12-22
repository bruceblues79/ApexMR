# 新会话提示词：ApexMR 64 cm 自由练习 · 刹后回握

接手 ApexMR 自由练习刹车专题。请在 `/Users/bytedance/Documents/ApexMR/.trae/worktrees/free-practice-controls` 的 `feature/brake-release` 工作，基线是从 `feature/break-tweak` 分出的「区内伸指搭杆」提交。先核对工作树、HEAD 和远端，再读 `AGENTS.md`、`PICO-SPATIAL-AGENTIC-TOOLS.AGENTS.md`、`documents/plan/centripetal-free-practice-whitebox-handoff.md` 末尾。不要操作 Phantom E1 美术工作树或其他会话；现有未跟踪的 `documents/prompt/control-tweak-handoff.md` 是旧草稿，不要改或提交。

当前 Swan 佩戴基线 APK 是 `2e6f30fe…cc7e`。64 cm 走 `Start −6 mm`：用户试过两圈，手感可接受，只记得一次搭杆失败，食指伸直时更容易松杆。保留 −6 / −12 mm 对照入口、64 cm 持续握持、相对控向、双手时左手独占方向、T1 老路径。保留现有区内伸指规则：已握住且持续接触时，明确伸指可以搭杆，不要求先收油；挂杆当帧切油，零刹仍挂杆时锁油；有效制动后连续握回，以自然腕姿采零，握回当帧零油。不要同时改杆位、范围、油刹曲线或车体解算，也不要恢复「脱杆后一律必须再伸一次食指」。

这轮优先解决：**仍挂杆、松到零之后，整手攥回的途中被当成再次扣刹。** 先用已有录制寻找能区分两种动作的证据，再决定改动。成对验收：① 松到零后只扣食指，仍可立即再刹；② 松到零后整手自然攥回，途中不补刹，握回当帧零油，随后正常给油。不要强制用户先把食指完全伸直。若现有采样不足以区分意图，先用固定输入验证能验证的路径，必要时只请我做一组有明确动作标记的低速短测，别让我重复跑高度对照或整圈。

沿 TESS 现有职责推进：`RightHandControl` 是右手归属的唯一写入者；同一份手部采样先提交归属，油门和刹车分别计算并消费同一份结果。避免两边重复推断回握，也不要为了拆分而新增 ECS System。重点读 `GripControl.kt`、`RightHandControl.kt`、`RightBrake.kt`、`BrakeEntry.kt` 和 `FistReleaseBrakeTest.kt`。每次只改一个能用相同输入验证的机制。

证据入口：

- 14:42 两圈：本机 `/tmp/apex-brake-1442.csv`；如临时文件不在，到 Swan 拉取应用私有目录里的 `observe-live-free-practice-7273203726514341670.csv` 与 `ride-free-practice-4713321134735298420.csv`。对齐 21,617 步，40 段挂杆、29 段实际出刹、无油刹同帧；两次过线，期间三次重置。8.41 秒零刹，8.50 秒才因接触宽限到期脱杆。五个「零刹至少 60 ms 后再次升到 ≥75%，随后拳握退出」的挂杆起点：53.32、58.57、119.19、138.90、192.73 秒。这只是筛查，不代表五次都是误刹。
- 28.27 和 96.66 秒是疑似漏搭，意图未标注。短窗口累计伸指已做离线候选扫描，能覆盖两处，但也会改变带油时的挂杆时机；尚未上线，先保持现有手感。带油搭杆本身是合法动作，不能拿油门开度当门槛。
- 14:19 录制可用 `APEX_BRAKE_IN_ZONE_CAPTURE=/tmp/apex-tess-1419.csv` 运行区内伸指回归；设备文件名和更多证据在交接文档。基线 Debug 构建通过，90 项 JVM 测试通过，另有 4 项依赖其他录制的用例跳过。测试不能代替 Swan 佩戴验证。

汇报请把离线回放、实机日志和我的体感分开。先验证两种回握动作，再考虑整圈；佩戴后用 `Back to grip lab` 保存。若我的假设和采样对不上，直接反驳。
