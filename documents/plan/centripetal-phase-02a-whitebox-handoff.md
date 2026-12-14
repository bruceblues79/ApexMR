# Phase 02-A｜代码白模候选与验收交接

基线：`feature/simple-moto` 与 `main` 接手时均为 `3696cf9`。**P2-A 已在 PICO Emulator 6.3 验收**：入场、回放、退出重进、两类故障诊断与回滚均通过。未启动 Spatial Editor，无真实资产交付。

最终 APK：`app/build/outputs/apk/debug/app-debug.apk`。SHA-256：`9ed402d5c2ef44314fe8d5ad50652e09df1b39107822c26500421f8bab72e8b2`。

## 几何和交互交接

开场仍是原欢迎页。点 **LET'S RIDER** 进入白模台；入场会自动播放零位、单独横滚、单独转向、左右杆动作与归零。**Replay rig check** 重播，**Back to welcome** 退出。输入是确定性的关节姿态，未读取手追。

[MotoGeometry.kt](../../app/src/main/java/com/apexmr/centripetal/practice/MotoGeometry.kt) 是唯一几何定义，含尺寸、父节点、轴框、机械合法域和正向求值。[MotoRepository.kt](../../app/src/main/java/com/apexmr/centripetal/practice/MotoRepository.kt) 将其转换成 SDK 局部位姿，通过 Entity 实际名称绑定逻辑 ID；使用 SDK 箱体和圆柱，未加载模型文件。[MotoPoseSystem.kt](../../app/src/main/java/com/apexmr/centripetal/practice/MotoPoseSystem.kt) 负责变换和校验。ViewModel 持有 Repository，Compose 负责入场、退出和重播请求。

车体零位坐标：右 `+X`、上 `+Y`、前 `−Z`，长度单位米、角度单位弧度。下表是代码定义的**零位骨架**；平移列为用车体零位轴表达的相对父节点偏移。实际 SDK 父空间平移须先转入父节点的零位基底；SDK 零位局部朝向为子节点零位朝向减父节点零位朝向。本表用于交接和检查，代码是运行数据源。

| 逻辑 ID | 父节点 | 零位偏移 X/Y/Z（m） | 节点局部轴；相对车体零位轴框 |
| --- | --- | --- | --- |
| `bike_root` | `whitebox_placement`（白模入场布置） | 0 / 0 / 0 | 车体参考，单位朝向 |
| `roll_pivot` | `bike_root` | 0 / 0 / 0 | +Z，单位朝向；负角右倾 |
| `steering_pivot` | `roll_pivot` | 0 / .96 / −.43 | +Y，绕 X 俯仰 +.40 rad；负角右转 |
| `seat_anchor` | `roll_pivot` | 0 / .79 / .26 | 单位朝向 |
| `rear_wheel_anchor` | `roll_pivot` | 0 / .30 / .68 | +X，单位朝向 |
| `front_wheel_anchor` | `steering_pivot` | 0 / −.66 / −.30 | +X，单位朝向 |
| `grip_left` | `steering_pivot` | −.32 / .08 / .11 | +X，单位朝向 |
| `grip_right` | `steering_pivot` | .32 / .08 / .11 | +X，单位朝向 |
| `lever_left_pivot` | `steering_pivot` | −.255 / .08 / .055 | +Y，单位朝向 |
| `lever_right_pivot` | `steering_pivot` | .255 / .08 / .055 | +Y，绕 X 俯仰 π rad |
| `lever_left_contact` | `lever_left_pivot` | −.075 / 0 / −.012 | 接触参考原点 |
| `lever_right_contact` | `lever_right_pivot` | .075 / 0 / −.012 | 接触参考原点 |

基准握点间距 0.64 m，轴距 1.41 m，轮半径 0.30 m。杆角 0 是释放，正值向本侧握把扣合，当前机械范围为 0–0.32 rad；横滚和转向范围分别为 ±0.65、±0.52 rad。杆释放零位与右手腕油门零位是不同的参考，后者交 P2-B 定标。

节点局部点、方向分别由 `position`、`direction` 转到 `bike_root` 坐标。未来手追首先从追踪空间显式转换到同一车体参考，再做几何匹配。获取使用已提交的可见姿态；维持从前一有效控制姿态连续求解。P2-A 当前只有 ECS 回放姿态；P2-B 接入后由控制系统持有唯一有效姿态，回放和手追只能有一个活动输入，Entity 写入继续拒绝越界角。宽度为几何输入参数；第二套白模与手部资格、脱把、油刹仲裁留在 P2-B 独立验收。

## 已有证据与放行步骤

- `:app:dependencyInsight` 确认调试 APK 解析到 Spatial Core 6.2.8；`aapt dump badging` 确认包名、入口和 `arm64-v8a`，`apksigner verify` 通过。首次模拟器启动被沙箱拦截；重试官方命令成功，实际运行目标为 PICO Emulator 6.3.0 / `Pico_Emulator_6_3` / `emulator-5554`。
- 使用 PICO 自带 JDK 21 执行 `./gradlew --offline -Pkotlin.compiler.execution.strategy=in-process :app:assembleDebug :app:testDebugUnitTest` 成功。白模测试 4/4，原有示例测试 1/1：校验零位尺寸、缺失／重复 ID 诊断、两侧杆方向和分支隔离、局部轴框与组合姿态、非法角判定。结果在 `app/build/test-results/testDebugUnitTest/`。实验 API 检查通过，源码审计以及模拟器欢迎页、白模页的无障碍场景审计均为 0 错误、0 警告。
- APK ZIP 清单没有 `.bundle` 或 `.scenes.json`；P2-D 真实资产为待交付。收到用户同批资产后另验运行时场景键、APK 包内路径和实际必需节点。
- 独立审核先分别检查 Entity 证据链和控制／几何契约，首轮均为 `REVISION`。修复后末轮判定 **P2-A 源码证据链 PASS、A 范围几何契约 PASS**。该独立复核早于本次模拟器运行。
- [模拟器原始日志](centripetal-phase-02a-emulator-evidence.txt)：最终 APK 入场和重进各完成六段，共 12/12 个检查点通过。正常卸载检查摆放根、逻辑节点和占位几何共 27 个 Entity，均已失效且脱离 Scene。末尾 Android crash buffer 为空。
- 隔离构建首次让 `lever_right_contact` 无法按 ID 绑定，第二次在 `rear_wheel_anchor` 的网格创建入口注入异常。两次都显示含逻辑 ID 的错误，分别清理 27、12 个 Entity；同一进程第三次正常入场，六段回放通过，退出清理 27 个 Entity。最终 APK 不含注入逻辑。

复查时使用实际设备序列号安装同一构建并启动：

```bash
pico-cli app install app/build/outputs/apk/debug/app-debug.apk --device <serial> --replace
pico-cli app launch com.apexmr.centripetal --device <serial> --activity .platform.LaunchActivity
pico-cli app logcat --device <serial> --tag MotoWhitebox --lines 80
pico-cli app logcat --device <serial> --buffer crash --lines 30
```

接下来用 [P2-B 启动提示词](../prompt/phase-02b-kickoff.md)继续静止把台与两套几何。P2-C 制动直道到 T1、Swan 手追和舒适性均未验收。
