# P2-C 新会话启动｜驾驶输入接入与低速放行

接手 `/Users/bytedance/Documents/ApexMR` 的 `feature/phase-02c-ride-loop`。先读根目录 `AGENTS.md`、`PICO-SPATIAL-AGENTIC-TOOLS.AGENTS.md`，按当前插件提供的 `spatial-app-dev-workflow` 直接推进。核对 HEAD、工作树、远端、Swan 与现有 APK。P2-B 技术验收提交是 `e47ef09`，美术独立提交 `a6d98f9`；P2-C 在该基线上已有本地脚本白模检查点。佩戴录像及非回归采样留在证据原路径，从现有实现继续，勿清理、覆盖或重做。

先读 [P2-C 交接](../plan/centripetal-phase-02c-ride-loop-handoff.md)、[P2-B 验收](../plan/centripetal-phase-02b-grip-lab-handoff.md)、[回线环驾驶规则](../concept/phantom-e1-practice-circuit.md)和[赛道配置](../concept/tracks/rejoin-loop/config.json)。P2-B 的 64 cm 把台已验收：半刹扫把 1242 帧连续保持 47.8%–63.1%，松指留杆可归零，真实撤手与远处不重获已验证，用户反馈“很舒服”。真实右手失追仍未观测到，0.5 ms 求解预算未签收；这两个限制不等于静止把台未通过。不要再要求用户重复已通过的动作。

已有 T1 脚本白模。先构建并复跑 Normal T1、Late brake、Barrier、Fall & restart，核对确定性结果和复位前后输入资格。然后让真人控制输出以带时间戳和有效性的样本进入只观测路径，车辆仍由脚本驱动。使用已有录制加可区分的输入故障注入，验证右手缺失、过期、复位前旧样本、重新握持与油门回零；检查首个处理步的油刹及方向资格，记录拒绝原因。脚本路径重跑结果应保持一致。ViewModel 持有 Repository；HandTracking System 保持单份输入，控制发布样本，物理独占车辆状态，呈现只读。

在实机确认驾驶端的故障清零和复位门槛后，再提出受限真人低速入口的放行结论。注入故障只证明应用响应，不能当作真实遮挡触发失追的证据；证据不足继续脚本。第一轮真人只测起步、一个弯、减速停车和摔车复位。暂不改已验收的把台、右刹几何／宽限、左杆、油门零点、赛道和车辆物理来掩盖接入问题；圈速、正式罚则与真实资产接入均后置。

交付构建和回归结果、设备验证、证据路径、放行或未放行原因。提交按主题明确选文件，只入源码、必要夹具与交接文档；佩戴录像和误录留本地。另行提交、推送遵循当轮用户授权。
