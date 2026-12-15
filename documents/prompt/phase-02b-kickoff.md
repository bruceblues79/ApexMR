# P2-B 新会话启动提示词｜静止把台

你接手的是 `/Users/bytedance/Documents/ApexMR` 的 `feature/phase-02b-grip-lab`，由 P2-A 验收后已推送的 `origin/feature/simple-moto` 切出。先检查分支、HEAD、工作树和可用设备；保留用户改动，不重做 P2-A。读取根目录 `AGENTS.md`、`PICO-SPATIAL-AGENTIC-TOOLS.AGENTS.md`、[P2-A 交接](../plan/centripetal-phase-02a-whitebox-handoff.md)、[P2 白模计划](../plan/centripetal-phase-02-whitebox-plan.md)、[握点方案](../concept/phantom-e1-grip-geometry-proposal.md)和[回线环驾驶规则](../concept/phantom-e1-practice-circuit.md)。若设计冲突，以回线环的驾驶规则为准。

直接实施 P2-B：在**静止**白模上完成手追、握持与油刹闭环；沿用 P2-A 的实体、轴框与几何定义。基准间距 0.64 m，另做一套只调整握把宽度的配置；记录实际选值及可达性依据。两套共用 Repository、求解器、状态规则和 ECS。ViewModel 管 Repository，HandTracking System 负责初始化和启停并维护唯一的带时间戳输入；控制系统发布唯一有效姿态，Entity 写入系统消费它。保留 P2-A 确定性回放作为回归入口，互斥切换回放与真实控制。

- 获取按当前显示握点测距；维持从上一有效姿态求合法域内的连续解。覆盖单手多解、双手互相约束、在极限继续外推、离轨脱把、远处重抓失败，以及交接时不跳解。不要以放宽容差、伸缩、平移或跳解补救。
- 右手可靠握持时可同时控把与扭油；左手失追不取消右手仍有效的油门。右手搭稳右杆先撤油并退出该手控把，扣杆才刹。松杆后重握且油门过零才恢复给油。有可靠刹车但没有有效控把时只刹；失追不消费陈旧输入。左杆只验单次触发。
- 用同一套输入轨迹比较两套几何，记录时间戳、双手资格、握点残差、切换原因、目标与实际姿态、油刹值。确定性轨迹覆盖极限、噪声和失追；模拟器验证 APK、状态回放及卸载重进。Swan 可用就测双手与单手、手感及控制求解 P95，报告设备、采样长度与结果；0.5 ms 是预算目标。没有实机时注明未验收，继续完成能验证的部分。

只交付 P2-B。先定位几何退化与仲裁问题，不进入 P2-C 行驶、赛道或圈速，不启动 Editor；真实资产由用户另行提供。交付包含双几何动作对照、失败样本、原始证据和留待实机的问题。独立审核和 Git 提交推送按新会话授权执行。
