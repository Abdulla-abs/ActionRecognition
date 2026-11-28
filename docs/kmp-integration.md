# KMP 接入约束

## 跨平台是必要条件

SDK 的骨架类型、动作文件加载、特征计算、状态机和输出类型均由 commonMain 提供。Android、JVM、JavaScript 和两个 iOS 架构共享实现。App 的 commonMain 直接依赖 `com.wpsky:action-recognition:0.2.1`。

App 仍负责将不同姿态模型的输出转换为 SDK 骨架。模型运行、相机、人物跟踪和平台时钟不属于动作 SDK。各平台可以使用不同推理框架，但必须遵循相同的坐标、置信度和时间契约。

## 发布完整性

根模块元数据会引用目标平台制品。只发布根模块、Android AAR 和 JVM JAR，不能满足 iOS 或 JavaScript 消费方。发布包必须同时提供 Android、JVM、JS、iosArm64 和 iosSimulatorArm64 制品及源代码。

`tools/check_project.py` 检查这些制品及元数据引用。`tools/create_consumer_check.py` 创建独立工程，在 commonMain 仅依赖根坐标，再编译公共 API 调用和 iOS 测试源码，并在 JVM、Node.js 执行公共接口测试。

这套消费检查不使用相邻工程源码，不使用 Android 专用桥接来绕过 iOS 平台依赖。

## Apple 构建与设备边界

纯 Kotlin、无 cinterop 的 iOS KLIB 可以在 Windows 上交叉编译。Framework/XCFramework 最终链接需要 macOS 和 Xcode。项目已提供 Apple 框架编译 CI，但 CI 尚未在远程执行。

iosSimulatorArm64 是编译架构名称，不是模拟器实例。KLIB 编译、测试源码编译和 XCFramework 打包不要求创建或启动模拟器。当前验证不运行 iOS 模拟器测试。

构建要求依据：[KMP 发布](https://kotlinlang.org/docs/multiplatform/multiplatform-publish-lib-setup.html#host-requirements)、[Native 平台支持](https://kotlinlang.org/docs/native-target-support.html)、[XCFramework](https://kotlinlang.org/docs/multiplatform/multiplatform-build-native-binaries.html#build-xcframeworks)。

## 手机 App 接入

跨平台产物补齐后，App 通过共享层直接使用 SDK，无需因 AAR 限制增加平台专用动作执行层。App 仍需保留资源包版本选择、下载缓存、人物绑定、席位、连接权限和协议发送。

0.2.1 已提供动作逻辑时间与原始采样时间的区分、只读连续值查询、只读场景和输出描述，以及四类内置动作的版本化规则。手机 App 使用归档在自身 third_party 目录的 Maven 制品，不依赖 SDK 工程源码或绝对本地路径。

App 的动态执行器只保留来源身份匹配、骨架转换及结果转换。发送循环通过 SDK 的 readAxes 查询新鲜度，仍使用原有 journal 分配网络序号。旧四类动作通过 PresetActionFile 生成配置文件，再调用 SDK 公共骨架接口，保留现有规则版本、阈值、事件名称和诊断结果。

App 的 ActionBundleCompiler 直接保存 SDK 加载器返回的 LoadedActions。ActionExecutionPlan 名称仅保留为句柄兼容层，不解码旧文件 DTO。动态文件和预置文件共用多包版本选择、输出冲突检查和游戏发送流程。旧 DTO 仅用于旧格式兼容，网络封套的严格 JSON 校验仍在 App，规则校验由 SDK 完成。

## UI 变更清单

无，保持现有 UI 与交互。
