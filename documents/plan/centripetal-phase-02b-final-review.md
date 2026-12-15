# P2-B 独立审核与交付判定

**2026-12-14 复核：P2-B 静止把台修复版可交付。** 两项控制反例已关闭，Swan 已验证两种握距回放、手追切换及退出重进。性能和需佩戴设备的验收项仍开放，不放行 P2-C。详见[返工复核](#2026-12-14-返工复核)。

**交付基线说明：** 本文的独立审核及返工复核早于最后一轮右刹改动。最新实现通过 19 项 JVM 测试及 Swan 两宽回放；最新真人录制仍有搭杆内刹车量跳变和资格退出断刹，见[交接 TODO](centripetal-phase-02b-grip-lab-handoff.md#实机待验)。可从该基线启动 P2-C 的确定性灰盒开发；真人右刹接入移动物理需先复验，不能沿用本轮审核作为放行证据。

**原审核判定：REWORK（暂不签收）。架构清单：CONCERNS。** 独立子代理提出返工；主审在当时编译产物上分别复现了误刹和超距仍给油。64 cm 的静止把台手感认可继续有效。

范围：`feature/phase-02b-grip-lab` 工作树，基线 `07af080`，包括尚未跟踪的 Kotlin、测试与交接材料。Spatial SDK BOM `6.2.8`。依据为 [P2-B 启动契约](../prompt/phase-02b-kickoff.md) 和 [架构检查清单](../../.skills/pico-spatial-architecture-review/references/architecture-checklist.md)。本轮仅审核，没有修改产品代码、重装、覆盖录制、提交或推送。

## 发现与返工顺序

| 优先级 | 证据及影响 | 修复与通过条件 |
|---|---|---|
| 高 · 已复现：搭杆即误刹 | [GripControl.kt:78–105, 140–149, 177–211](../../app/src/main/java/com/apexmr/centripetal/practice/GripControl.kt#L177)。零位下右指保持在释放点，第三帧左手将横滚推到 +0.08 rad，右手刚进入 `LEVER`，当前 64 cm 控制器即输出 **13.69% 刹车**；+0.04 rad 时为 4.37%。零点从旧车把姿态取，行程却按同帧新姿态算。 | 搭杆零点和后续行程使用一致的参考；进入 `LEVER` 当帧应当撤油且刹车为 0。两种宽度都补测左手同时转向或压车，随后真正扣杆仍能连续出刹。 |
| 高 · 已复现：显示握点离手仍满油 | [GripControl.kt:78–139, 191–203](../../app/src/main/java/com/apexmr/centripetal/practice/GripControl.kt#L78)。从零位双握，让两掌分别保持在 ±0.12 rad 横滚的握点，右腕给满油；以 16 ms 间隔输入，第一帧冲突和约 0.46 秒后均双 `GRIP`、油门 **100%**。显示握点与掌心各差 **119.1 mm（64 cm）/117.3 mm（54 cm）**。资格按单手各自可达到的姿态判断，共同姿态只记残差。 | 为共同姿态定义持续超距后的资格和输出失效；回归同时覆盖短时冲突不跳变、持续超距撤销资格、真实近处重抓。不要以瞬时显示残差硬切来替代持续判定。 |
| 中 · 源码确认：生命周期和姿态输出耦合 | [MotoRepository.kt:82–102, 105–149](../../app/src/main/java/com/apexmr/centripetal/practice/MotoRepository.kt#L82) 与 [MotoPoseSystem.kt:44–89, 175–200](../../app/src/main/java/com/apexmr/centripetal/practice/MotoPoseSystem.kt#L44) 都可经闭包停止手追；输入有效性有不止一个写入者，解算和写 Entity 没有显式的输出失效契约。未证明 SDK 错线程，也未实测单系统停用。 | 让手追拥有启停和帧发布；场景范围内有一份明确的控制历史和带时间及有效性的控制输出；Entity 写入端消费这份输出。以非零油门验证停用、切宽、暂停恢复和退出时，旧结果失效且不被重新消费。 |
| 中 · 源码确认：录制跨会话缺少串行所有者 | [MainStage.kt:87–95](../../app/src/main/java/com/apexmr/centripetal/stage/MainStage.kt#L87) 重进创建新 Repository，[GripRecording.kt:37–64](../../app/src/main/java/com/apexmr/centripetal/practice/GripRecording.kt#L37) 每实例各自开线程，却共写两个固定路径。旧会话未写完就退出、重进、再保存时，源码不保证写入顺序或文件完整。当前设备上的两份录制可读，没有观察到损坏。 | 同一归档路径只交给一个串行写入者；让首个写入受控挂起，再触发第二次，校验两份录制顺序和尾帧计数。 |

## 合并后的架构清单

同一所有权问题合并处理；表内不把 SDK 的未知行为判成缺陷。路径简写均指本工作树。

| ID | 状态 | 证据、影响或验证条件 |
|---|---|---|
| C1 | PASS | `MainStage.kt:149–204` 只展示和发意图。 |
| C2 | PASS | `MainStage.kt:129–140` 直接放置的是 UI 面板；车辆构建交给 VM / Repository。 |
| C3 | PASS | `MotoPoseSystem.kt:175–193` 连续变换和材质不由 Compose 驱动。 |
| V1 | FAIL · 低 | [MotoRepository.kt:50–55](../../app/src/main/java/com/apexmr/centripetal/practice/MotoRepository.kt#L50) 暴露可写流；目前没发现 UI 实际写入，收窄为只读 `StateFlow`。 |
| V2 | PASS | `MotoRepository.kt:222–300` 白模 Entity 有构造、回滚、销毁所有者；原生资源是否完全释放另验，录制路径见 L1。 |
| V3 | PASS | `MainStage.kt:87–95` 构造注入；System 不依赖 Compose 或 VM。 |
| T1 | PASS | `MotoRepository.kt:77–80` 和 `MotoPoseSystem.kt:55–68` 的模式/录制意图有消费确认；手追停止见 T4。 |
| T2 | FAIL · 中 | [MotoRepository.kt:113–119](../../app/src/main/java/com/apexmr/centripetal/practice/MotoRepository.kt#L113) 停止依赖可空闭包已安装；生命周期应通过明确状态交接。 |
| T3 | FAIL · 中 | [HandTrackingSystem.kt:55–76](../../app/src/main/java/com/apexmr/centripetal/practice/HandTrackingSystem.kt#L55)、[MotoPoseSystem.kt:55–60](../../app/src/main/java/com/apexmr/centripetal/practice/MotoPoseSystem.kt#L55) 只有一个采集源，但有两个输入有效性写入者；由手追所有者统一发布和失效。 |
| T4 | FAIL · 中 | [MotoPoseSystem.kt:44–89, 175–200](../../app/src/main/java/com/apexmr/centripetal/practice/MotoPoseSystem.kt#L44) 同时接管手追停止、控制和 Entity 写入；分出清晰的发布与消费边界。 |
| T5 | FAIL · 中 | [MotoPoseSystem.kt:115–125, 175–193](../../app/src/main/java/com/apexmr/centripetal/practice/MotoPoseSystem.kt#L115) 输入有过期规则，但没有输出停用降级契约；需要失效处理及定向运行测试。 |
| S1 | FAIL · 中 | [MotoPoseSystem.kt:73–89](../../app/src/main/java/com/apexmr/centripetal/practice/MotoPoseSystem.kt#L73)、[GripControl.kt:61–70](../../app/src/main/java/com/apexmr/centripetal/practice/GripControl.kt#L61) 持有回放进度、握持历史和油门零点；更新实例更换时不能从显式状态恢复或安全转移。 |
| S2 | FAIL · 中 | [HandTrackingSystem.kt:35–37](../../app/src/main/java/com/apexmr/centripetal/practice/HandTrackingSystem.kt#L35)、[MotoPoseSystem.kt:55–60](../../app/src/main/java/com/apexmr/centripetal/practice/MotoPoseSystem.kt#L55) 跨 System 闭包调用；改成类型化状态交接。 |
| S3 | NOT_VERIFIED | `MotoPoseSystem.kt:41–53` 保留场景 owner；`MainStage.kt:117–126` 注销后实例何时释放，未用 SDK 同版本证据或实测确认。 |
| D1 | FAIL · 中 | [MotoRepository.kt:105–149](../../app/src/main/java/com/apexmr/centripetal/practice/MotoRepository.kt#L105) 的 Component 写姿态、材质并挂子树；副作用应由明确的挂载/写入方执行。 |
| D2 | PASS | `MotoRepository.kt:271–300` 场景索引由挂载句柄移除、销毁。 |
| D3 | FAIL · 中 | [MotoRepository.kt:113–119](../../app/src/main/java/com/apexmr/centripetal/practice/MotoRepository.kt#L113) 虽有请求确认，输入失效仍有两个写入者，见 T3。 |
| H1 | FAIL · 中 | [HandTrackingSystem.kt:35–82](../../app/src/main/java/com/apexmr/centripetal/practice/HandTrackingSystem.kt#L35) 在 System 内构造、启动，外层可直接触发执行停止；启停应归同一个所有者。 |
| H2 | NOT_VERIFIED | `HandTrackingSystem.kt:43–64` 单槽双手快照已证；`sourceTime` 和 `receivedNs` 都是回调接收时刻，独立采集时间未证。 |
| H3 | PASS | `HandTrackingSystem.kt:41–64` SDK 回调只写单槽原子邮箱，ECS 更新发布。 |
| H4 | PASS（接收时钟） | `GripControl.kt:72–83`、`MotoPoseSystem.kt:115–123` 有接收时间去重与 80 ms 超时，不证明设备内部采集延迟。 |
| L1 | FAIL · 中 | [GripRecording.kt:37–64](../../app/src/main/java/com/apexmr/centripetal/practice/GripRecording.kt#L37) 跨会话没有同一路径的单写者，见录制发现。 |
| L2 | NOT_VERIFIED | `MainStage.kt:105–125`、`HandTrackingSystem.kt:67–79`；传感回调不写 ECS。暂停/销毁回调与 SDK 更新是否串行，需要 SDK 6.2.8 的说明或定向线程采样。 |

## 独立审核与实机证据的边界

- 子代理只读审查源码并给出 **REWORK**，未运行设备或构建。主审用当前已编译 Kotlin 类在 JVM 上复现前两项；这些是确定性输入，不是玩家动作或真机故障记录。
- `:app:assembleDebug` 成功，强制重跑 `:app:testDebugUnitTest --rerun` 得到 **15 通过、0 失败**。可选源码扫描器因其要求的 `pico-env-doctor` 指引未从当前安装中定位，未执行；SDK 调度线程和原生资源寿命也未被当成已证事实。
- Swan B3110（Android 16）安装 APK 与本地 APK 的 SHA-256 均为 `a7549e6eb7fe5ee80a642df0a8346a3491826cc11b28ac0819ffa64ddd4271c1`。最新 64 cm 录制 **32.555 秒、2782 帧**，其中 **2731 帧**至少一手握持，求解 P95 **1.023 ms**，高于 **0.5 ms** 预算。四点实际回读最大误差约 **0.00031 mm**。油门和前刹均到过 100%，三次右手搭杆的首帧前刹均为 0；左拨杆在该样本无触发。最新和上一段录制都在设备上，未导出用户手部数据到工作区。
- [历史回放和交接](centripetal-phase-02b-grip-lab-handoff.md) 支撑两套几何及历史卸载结果。54 cm 同动作实骑、当前包独立停用 System、左杆实机触发仍未签收。扭腕带把约 1.5° 是另外的已观测边界，不等同于上述两项控制缺陷。

重新签收时，先重跑两条控制反例，再做一次 Swan 切宽/暂停/退出生命周期检查，并补 54 cm 同动作及左杆触发证据。把性能差额作为明示预算风险；不能把旧回放或静态通过当成当前实骑验收。

## 2026-12-14 返工复核

| 原问题 | 修复证据 | 判定 |
|---|---|---|
| 搭杆即误刹 | `dockingWhileTheOtherHandMovesDoesNotBrake` 在 54/64 cm 重放对侧手转向或压车的反例。以当帧最终姿态建立杆零点，搭杆当帧油门、刹车及杆行程均为 0；后续实际扣动仍出刹由独立油刹回归覆盖。 | 两宽 JVM 回归通过 |
| 双掌持续离开显示握点仍给油 | `persistentDisplayedGripConflictCutsThrottleAndCannotRegrabFromFarAway` 复核两种宽度。显示握点残差超过 75 mm 持续 100 ms 后撤销对应手资格，右手失效即撤油；短时冲突可接管，远处不能重抓，回近处重抓仍需回零才出油。 | 两宽 JVM 回归通过；阈值待实骑采样 |
| 生命周期与姿态所有权 | VM 暴露只读流；HandTracking System 独占 provider 启停和输入发布；`MotoRig` 承载场景会话及前后台代次；控制系统发布带时间和代次的结果，姿态系统自行拒绝过期结果。`publishedLiveOutputCannotSurvivePauseOrMissingProducer` 覆盖过期及换代。Swan 日志确认切回放和返回欢迎页时 provider 停止，三次卸载各清理 27 个 Entity，重进六段骨架检查通过。 | V1、T2–T5、S1–S2、D1、D3、H1 的原代码问题已修复；非零输出下系统暂停和独立停用未做实机验证 |
| 录制竞争 | 同一进程的各录制实例向同一串行执行器提交归档，两个文件分别用 `AtomicFile` 写入。设备上原两份录制仍在，大小分别为 3,968,372 和 134,351 字节。 | L1 的单写者约束已落实；为保留原文件，未在 Swan 上做连续覆盖压力测试 |

`:app:assembleDebug :app:testDebugUnitTest` 成功，18 项测试通过，`git diff --check` 通过。本地与 Swan 安装的 APK SHA-256 一致：`d16cb06119324ef04bc518477cf45b5b6a5a4e7644b9cc7cc2bedc498ad9d0c6`。[Swan 回放与生命周期证据](centripetal-phase-02b-swan-rework-evidence.txt)。

54 cm 跑完 1 次、64 cm 跑完 2 次同一 129 帧回放，每次左杆产生两次独立脉冲，四点回读最大误差小于 0.001 mm。合成回放求解 P95 为 54 cm **4.246 ms**、64 cm **2.542 / 1.841 ms**；均超出 **0.5 ms** 预算，不能替代真人样本。上一版 64 cm 真人握持 P95 为 **1.023 ms**。本轮没有新的佩戴者样本，54 cm 真人同动作、左杆真人触发、前后台带非零输出恢复、原生资源生命周期和 SDK 采集时间仍待验证。
