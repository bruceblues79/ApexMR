# ApexMR 64 cm 自由练习：操控改造交接

以下正文可直接粘贴到新会话。

---

接手 ApexMR 自由练习的操控改造实验。只在 `/Users/bytedance/Documents/ApexMR/.trae/worktrees/free-practice-controls` 的 `feature/control-tweak` 工作。它从 PR #5 合并后的 `main`（`e8b0513`）创建，已验收的操控提交为 `ab7ce70`。先核对分支和工作树，读 `AGENTS.md`、`PICO-SPATIAL-AGENTIC-TOOLS.AGENTS.md` 与 `documents/plan/centripetal-free-practice-whitebox-handoff.md` 的末尾。主工作树在做 Phantom E1 美术，别切换或改动它。

**目标：看着赛道也能自然控向、开收油、搭杆制动并握回，不需要反复低头找车把。** 我会在新会话提出想试的具体改法。先复述我想解决的现象，直接指出方案里不成立的假设，结合采样提出可检验的判断。不要预先假定是阈值、头显视野或车体解算在作怪；需要我决定时一次只问一个关键问题。

**保留一条可对照的基线。** 64 cm 是左右握点间距；54 cm 自由练习实验封存在本地标签 `archive/free-practice-54cm-experiment`。64 cm 目前采用握入后相对控向、双手时左手独占方向、右手接管从现有车把姿态开始。已搭杆时零刹仍锁油，可直接再扣；有效制动后连续松杆握回用自然腕姿重新定零，当帧零油。失追、张手、移远或超时不沿用这次交接；摔车复位独立要求张手并稳定握回。未经讨论，不把宽度、油门和刹车曲线、车体解算一起改。

**一手证据。** Swan 21:37 的观察采样 `observe-live-free-practice-5735859886562334817.csv` 和车辆采样 `ride-free-practice-5820337066907395260.csv` 按 tick / epoch 对齐 20,605 步。连续两圈内无摔车或复位，第二圈过线后撞护栏；行驶中 22 次搭杆、20 次出刹，11 次刹后重新定零均为当帧零油，无油刹同时输出，另有 2 次离把断油。合入候选的 82 项 JVM 测试和 Debug 构建通过。样本没有标注每次意图，也没有证明可稳定半刹、复位后给油或全程不看车把；别把未出刹直接算成两次漏搭。

**推进方式。** 根据我提出的改法，先区分手追采样、入把与保持、方向权与相对参考、搭杆与卸力、握回与油门许可，最后核对车辆何时真正应用指令。入口从 `practice/GripControl.kt`、`RelativeGripDirection.kt`、`RightBrake.kt`、`ThrottleRecenter.kt`（`WristThrottle`）和 `ride/RideObservation.kt` / `RideObserver.kt` 查起，测试从 `RelativeGripTest`、`FistReleaseBrakeTest`、`RideObservationTest` 查起。若实录缺少复算需要的手指坐标或动作标记，先补足最关键的观测或做一组定向复测。保持 HandTracking 单一真值和 ECS 驱动；如果问题来自状态所有权或交接契约，先把规则收敛到明确的状态与负责人，避免重复添例外。

用同一输入对比基线和候选，先证明目标现象，再检查相关边界：握入不跳把、正常转向不退化、意外掉追不出油、零刹续杆、松杆握回当帧零油及复位独立回零。跑相关 JVM 测试并构建 Debug APK；有可试版本再用 Swan 做同动作 A/B，先低速看前方做短测，之后才跑圈，结束点 **Back to grip lab** 保存采样。汇报时把离线回放、实机日志和骑手体感分开；未取得证据的结论明确留待验证。
