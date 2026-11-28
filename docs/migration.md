# 代码抽取说明

## 来源与边界

来源工程为 `F:/wpsky/wpskyapp`，抽取基线为 `dev` 分支的 `0665b19`。本项目独立位于 `F:/wpsky/ActionRecognitionSdk`，使用 `feature/action-sdk` 分支。手机工程在 `dev` 分支通过 Maven 制品接入 SDK，当前使用 0.2.1。

抽取对象包括 `feature/pose/domain/dynamic` 中的动态动作文件执行器，以及原四类几何动作识别器。输入骨架、加载规则、计算动作和输出结果构成 SDK 的完整运行边界。

| 原文件 | SDK 中的职责 |
|---|---|
| `ActionBundleDefinition.kt` | 动作文件、特征、状态、场景和执行计划模型 |
| `ActionBundleCompiler.kt` | 严格 JSON 解析、Schema、语义与资源检查 |
| `FeatureGraph.kt` | 骨架几何、数值计算和时间窗口 |
| `DynamicActionRuntime.kt` | 逐帧动作状态机、超时和结果生成 |
| `InputArbitrator.kt` | 同帧动作冲突仲裁 |

原文件路径与 SHA-256 记录在 [migration-provenance.json](migration-provenance.json)。两份执行器测试与测试样例一并抽取，用于检查已有规则语义。

## 抽取中的调整

内部包改为 `com.wpsky.action.internal`，执行器类型标为 internal。公共 API 使用 `com.wpsky.action`，包括骨架契约、动作文件加载器和识别器。

删除 FeatureGraph 对 App 领域模型的导入和骨架转换函数。SDK 用自己的 13 关节枚举和明确的坐标单位完成转换。

删除执行器身份中的玩家席位、来源 epoch、会话 epoch 和输入授权 epoch，替换为内部骨架流标识。SDK 识别实例不再执行原业务的席位或授权校验。

保留 v1 文件名称、能力标识、解析限制、特征数学、状态机、事件序号、超时及连续值规则。事件对外同时暴露规则的 `actionId` 与原文件的 `outputId`。

新增公共输入检查：拒绝人物 ID 不匹配、负时间和无效图像尺寸；图像尺寸变化要求显式重置。重置、新场景和新输出集合在改变状态前完成校验。

## 未抽取的代码

MediaPipe、MoveNet、TensorFlow、模型权重、相机采集、图像转换、人员跟踪、加入流程、骨架平滑、UI、账号、下载、网络及 TV/Unity 通信均未纳入本工程。

原 RecognitionPipeline 继续留在 App，负责跟踪、后处理及业务状态组合。0.2.0 将原 ActionRecognizer 的四类状态机、动作特征算术和配置迁入 SDK 的 presets 实现，通过 action-recognition.presets 文件选择版本化算法。没有用近似的动态 DSL 替换已经校准的四类算法。

App 中同名的 ActionRecognizer、FeatureExtractor 和动态执行器只保留 SDK 调用、数据转换及来源身份检查。四类动作配置类型引用 SDK，运行状态和动作阈值不再由 App 实现。SDK 内部保留原浮点计算与规则版本分支；原回归用例及通过公共文件接口的事件时刻比较在 commonTest 执行。

工程使用 Kotlin Multiplatform，包含 Android、JVM、JavaScript、iosArm64 和 iosSimulatorArm64 目标。算法和公共接口位于 commonMain，全部单元测试位于 commonTest。SDK 通过根 Maven 坐标供消费方共享源码调用。

跨平台编译发现原执行器中的 `MutableMap.putIfAbsent` 是 JVM 专用调用，已改为公共 Kotlin 的 `getOrPut`，保留首次持续时间记录。公共接口测试的样例字节由真实 JSON 文件生成，移除 javaClass 和 JVM 字符串构造依赖。

iOS 目标编译 KLIB，并配置静态 XCFramework 打包。声明 iosSimulatorArm64 编译目标不创建模拟器实例，也不运行模拟器测试。

## UI 变更清单

无，保持现有 UI 与交互。示例是命令行程序，只生成骨架和打印动作结果，不新增产品页面。

## 开源准备

提供 Apache-2.0 许可证、NOTICE、贡献说明、Schema、接入文档和 CI 配置。SDK 已接入本地手机 App，尚未连接远程仓库，未推送或公开发布。远程项目地址和正式发布坐标需在确定托管位置后补充。
