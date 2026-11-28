# 验证记录

## 本地环境

验证日期：2026-11-28，SDK 版本为 0.2.1。环境为 Windows、JDK 21、Gradle 9.1.0、Kotlin 2.4.10、AGP 9.0.1、Android SDK 36 和 Node.js 24.14.0。

## SDK 与发布制品

```powershell
.\gradlew.bat :action-recognition:compileCommonMainKotlinMetadata :action-recognition:compileKotlinIosArm64 :action-recognition:compileKotlinIosSimulatorArm64 :action-recognition:compileTestKotlinIosArm64 :action-recognition:compileTestKotlinIosSimulatorArm64 :action-recognition:jvmTest :action-recognition:jsNodeTest :action-recognition:assembleAndroidMain :sample:run :action-recognition:publishAllPublicationsToLocalDistributionRepository --rerun-tasks
python tools/check_project.py
python tools/create_consumer_check.py
.\gradlew.bat -p build/consumer-check :jvm-consumer:run :android-consumer:assemble :kmp-consumer:compileCommonMainKotlinMetadata :kmp-consumer:compileKotlinIosArm64 :kmp-consumer:compileKotlinIosSimulatorArm64 :kmp-consumer:compileTestKotlinIosArm64 :kmp-consumer:compileTestKotlinIosSimulatorArm64 :kmp-consumer:jvmTest :kmp-consumer:jsNodeTest :kmp-consumer:assembleAndroidMain
```

| 检查 | 结果 |
|---|---|
| 公共 SDK 接口、接入契约与预置参数校验 | JVM 和 JS 各 21 项通过 |
| 原动态文件编译器与执行器回归 | JVM 和 JS 各 34 项通过 |
| 四类原动作与特征回归 | JVM 和 JS 各 26 项通过 |
| 四类动作公共接口一致性 | JVM 和 JS 各 1 项通过；同一测试比较四类动作的骨架输入和事件时刻 |
| SDK 测试合计 | 同一套 82 项测试在两个运行时重新执行，共 164 次通过，0 失败、0 错误、0 跳过 |
| commonMain 元数据编译 | 通过 |
| iOS 两个架构 | 算法与公共测试源码均编译通过，未运行 iOS 测试 |
| Android AAR 与 JVM JAR | 构建成功 |
| 本地 Maven 发布 | Android、JVM、JS、iosArm64、iosSimulatorArm64 和根元数据均生成成功 |
| 示例运行 | 200 ms 和 640 ms 各输出一次 `raise_right_hand` |
| 独立 JVM 消费工程 | 仅通过 Maven 坐标依赖 SDK，编译和两次动作输出成功 |
| 独立 Android 消费工程 | 仅通过 Maven 坐标依赖 SDK，公共 API 调用编译和 AAR 构建成功 |
| 独立 KMP 消费工程 | commonMain 根坐标依赖成功；公共元数据、Android、JVM、JS 和两个 iOS 架构均编译通过 |
| 独立 KMP 公共接口测试 | JVM 和 JS 各 21 项通过，共 42 次；两个 iOS 架构的测试源码编译通过 |
| 源码依赖边界 | commonMain 仅导入 Kotlin、JSON 序列化与 SDK 内部类型 |
| Schema 镜像 | 独立 Schema 与执行器内嵌 Schema 内容一致 |
| KMP 发布完整性 | 根元数据引用的五个平台模块及其文件全部存在 |
| AAR 内容 | 没有模型 assets、JNI 库或权限声明 |

公共接口测试覆盖像素与归一化坐标等价、文件加载、抬手与重新触发、缺失和低置信度关节、非有限数值、重复与倒序帧、人物隔离、尺寸变化、tick、重置和无效文件。

接入契约测试包括逻辑时间与原始采样时间、处理耗时计入连续值有效期、未知采样时间、只读查询不推进识别时钟、输出选择、停止与重置、预置文件校验和参数转换。四类动作的原始回归覆盖既有规则版本与状态迁移；公共接口一致性测试使用骨架比较预置文件入口与迁入的原识别器。

独立消费工程由 `tools/create_consumer_check.py` 生成在 `build/consumer-check`。该工程不引用 SDK 源码模块，以验证发布元数据及传递依赖。新增的 kmp-consumer 只在 commonMain 依赖 SDK 根坐标，覆盖与手机 App 对应的 Android 和两个 iOS 目标，并增加 JVM/JS 测试。

公共序列化类型需要的 serialization-core 已声明为 API 依赖；JS 消费方无需补充该依赖。

## 手机 App 接入

手机工程在 shared/commonMain 使用 com.wpsky:action-recognition:0.2.1。全部 Maven 制品归档在手机工程自身的 third_party/action-recognition，文件摘要记录在 artifacts.json，不依赖相邻 SDK 工程。

在手机工程执行：

```powershell
.\gradlew.bat :shared:compileCommonMainKotlinMetadata :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64 :shared:testAndroidHostTest :androidApp:testConsumerDebugUnitTest :androidApp:testDeveloperDebugUnitTest
.\gradlew.bat :androidApp:assembleConsumerDebug :androidApp:assembleDeveloperDebug -PalphaMinifyDebug=true --max-workers=2
```

| 检查 | 结果 |
|---|---|
| App 公共元数据、iosArm64、iosSimulatorArm64 | 通过，实际手机共享源码使用 SDK 发布制品编译 |
| shared:testAndroidHostTest | 1710 项，1709 通过、1 跳过，0 失败、0 错误 |
| consumerDebug 单元测试 | 268 项通过 |
| developerDebug 单元测试 | 270 项通过 |
| App 测试合计 | 2247 项通过、1 项跳过 |
| 两套普通 Debug APK | 0.2.0 接入阶段构建通过；本轮直接验证 R8 变体 |
| 两套启用 R8 的 Debug APK | 使用 0.2.1 的 consumer、developer 均构建通过，生成新的 APK 和 mapping.txt |

跳过项为 DynamicRecordingReplayTest.replayLocalRecordingWhenRequested，需要调用方提供外部录制文件的输入、输出目录。未将缺少录制文件记为回放通过。现有合成骨架、识别流水线、来源失效、动作包选择、发送背压与队列相关测试均包含在共享层测试中。

## 0.2.1 评审问题回归

PresetValidationTest 将两个复现配置纳入公共测试：深蹲进入阈值 140°、退出阈值 130°；挥手关键证据 3 秒、超时 1 秒。两种配置在文件接口均返回 INVALID_PRESET，参数接口均抛出参数异常。测试同时覆盖四类动作的迟滞关系、证据时间等于超时、跳跃间隔等于超时、参数范围、未启用动作中的错误配置，以及合法零持续时间。

RemoteActionBundleRepositoryTest 新增混合格式包测试。预置深蹲文件能参与版本选择，动态包保留未被覆盖的连续值。包顺序不影响结果，预置与动态输出的同版本冲突、类型冲突仍被拒绝。无效预置文件不能替换上一份有效缓存。

DynamicPhoneSessionTest.presetFileEventsReachTheGameJournalAndWireSequence 使用预置文件、合成深蹲骨架和测试 transport，确认事件进入既有发送队列，并使用协议序号 1 发出。此测试不连接真实电视。

ActionExecutionPlan 只持有 LoadedActions；生产运行、输出选择与离线回放均使用 SDK 描述。旧格式 DTO 的兼容读取移入 commonTest，不参与预置文件加载。

## 验证限制

上述测试没有使用设备或模拟器，没有创建虚拟设备。另已将接入 SDK 0.2.1 的 consumer R8 APK 覆盖安装到 Android 真机，核对版本号 4、版本名 1.0-alpha-action-sdk-0.2.1 和更新时间，保留原应用数据。安装检查不等于真实姿态推理、真人动作准确率或手机与电视的现场联调。示例和公共几何测试使用合成骨架；部分执行器回归测试直接注入特征，只证明对应状态机规则。

本机 Android 工具对 SDK XML 版本输出了兼容性警告，未阻止构建。Windows 上 iOS 模拟器测试任务不可运行，编译任务不受影响。Kotlin/JS 插件输出配置阶段解析 npm 配置的性能提示，未阻止编译与测试。

App 的 R8 构建对现有 wechat-sdk-android-6.8.40 输出了缺少 stack map table 的警告，两套 APK 均成功生成。构建通过证明编译、依赖解析和优化打包可完成，不代表已经在设备上验证识别结果。

Windows 已编译 SDK、独立消费工程和手机共享层的 iOS KLIB，但未链接或运行 Apple 最终二进制。GitHub CI 包含 macOS XCFramework 编译任务，尚未上传或在 GitHub 执行。没有发布到 Maven Central，没有推送或公开发布。

## UI 变更清单

无，保持现有 UI 与交互。
