# Action Recognition SDK

## 用途

接收骨架数据，加载动作文件，识别动作并返回结果。骨架可以来自任意姿态模型，也可以来自离线记录或其他传感器。

SDK 没有相机、图像推理、人物跟踪、平滑滤波、网络或 UI。接入方负责把各模型的关键点映射到统一骨架契约。一个识别实例处理一个人的骨架流。

支持两种动作文件：`wpsky.dynamic-actions` v1 定义通用特征和状态机；`action-recognition.presets` v1 选择深蹲、跳跃、开合跳及挥手的版本化几何算法。两种格式均使用相同的骨架输入与结果接口。

源码从手机姿态 App 的动态动作执行器和四类几何动作识别器抽取。SDK 使用 Kotlin Multiplatform，同一份 commonMain 算法支持 Android、JVM、JavaScript 和 iOS。项目采用 Apache-2.0 许可证。

## 构建与验证

准备 JDK 21、Android SDK 36 和 Node.js 24。在 `local.properties` 设置 `sdk.dir`，或设置 `ANDROID_HOME`。构建使用已安装的 Node.js 和 npm。最低 Android 版本沿用原工程的 API 24；JVM 字节码目标为 Java 11。

当前已验证的构建与接入工具链为 Kotlin 2.4.10、AGP 9.0.1 和 Gradle 9.1.0。版本集中在 `gradle/libs.versions.toml`，未验证较旧 Kotlin 编译器读取本 SDK 元数据的兼容性。

```powershell
.\gradlew.bat :action-recognition:compileCommonMainKotlinMetadata :action-recognition:jvmTest :action-recognition:jsNodeTest :action-recognition:assembleAndroidMain :action-recognition:compileKotlinIosArm64 :action-recognition:compileKotlinIosSimulatorArm64 :sample:run
```

macOS 和 Linux 使用 `bash gradlew`。命令不需要设备或模拟器。示例输入两次抬右手的合成骨架，预期输出两条动作事件。

公共 API 和状态机测试位于 `commonTest`，JVM 和 JavaScript 执行同一套用例。iOS 两个架构均编译公共算法及测试源码；这不等于在 iOS 上运行测试。

| KMP 目标 | 用途 |
|---|---|
| `android` | Android Kotlin 应用，AAR |
| `jvm` | JVM、桌面或服务端 Kotlin 工程，JAR |
| `js` | Kotlin/JS 工程，KLIB；测试使用 Node.js |
| `iosArm64` | iPhone/iPad ARM64，KLIB |
| `iosSimulatorArm64` | Apple Silicon iOS 模拟器架构，KLIB；编译不创建或启动设备 |

Apple 最终 Framework/XCFramework 需要 macOS 和 Xcode。已配置 `:action-recognition:assembleActionRecognitionReleaseXCFramework`，输出位于 `action-recognition/build/XCFrameworks/release/ActionRecognition.xcframework`。Windows 可以编译本工程不含 cinterop 的 iOS KLIB，不能链接 Apple 最终二进制。依据见 [Kotlin 发布文档](https://kotlinlang.org/docs/multiplatform/multiplatform-publish-lib-setup.html#host-requirements)。

| 产物 | 位置 |
|---|---|
| Android AAR | `action-recognition/build/outputs/aar/action-recognition.aar` |
| JVM JAR | `action-recognition/build/libs/action-recognition-jvm-0.2.1.jar` |
| KMP 平台制品 | `build/maven/com/wpsky/` 下各平台 KLIB、AAR、JAR 和模块元数据 |
| 测试报告 | `action-recognition/build/reports/tests/jvmTest/index.html` |

## 接入

在当前工程中依赖 `project(":action-recognition")`。独立应用可以使用本地 Maven 仓库：

```powershell
.\gradlew.bat :action-recognition:publishAllPublicationsToLocalDistributionRepository
```

生成的仓库位于 `build/maven`。把该目录配置为消费方 Maven 仓库，并保留 `google()` 和 `mavenCentral()`。KMP 工程在 commonMain 依赖根坐标，由 Gradle 选择对应平台制品：

```kotlin
kotlin {
    // 按消费方工程配置 Android、JVM、JavaScript 或 iOS 目标。
    sourceSets.commonMain.dependencies {
        implementation("com.wpsky:action-recognition:0.2.1")
    }
}
```

手机 App 的 shared/commonMain 可以直接调用 SDK 公共接口。Android、JVM、JS 和 iOS 使用相同的骨架与动作结果类型。单平台项目也可使用 `action-recognition-android` 或 `action-recognition-jvm` 坐标。

这些坐标目前仅在本地生成，没有发布到远程仓库。优先通过 Maven 接入，它会携带 Kotlin 和 JSON 序列化依赖。单独复制 AAR 时，需要另外添加 `org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0` 及兼容的 Kotlin 运行库。

执行 `python tools/package_sdk.py` 可生成 `dist` 下的 AAR、JAR、源码 ZIP、Maven 仓库 ZIP 和 SHA-256 清单。打包前须完成上述构建与本地 Maven 发布。

```kotlin
import com.wpsky.action.*

// Android 示例：assets.open("raise-right-hand.json").use { it.readBytes() }
// 文件读取、缓存和下载由调用方完成，SDK 接收 UTF-8 JSON 字节。
val loaded = when (val result = ActionFileLoader.load(actionFileBytes)) {
    is ActionFileResult.Loaded -> result.actions
    is ActionFileResult.Invalid -> error("动作文件无效：${result.diagnostics}")
}
val recognizer = loaded.createRecognizer(subjectId = "person-1", sceneId = "default")

val result = recognizer.recognize(SkeletonFrame(
    subjectId = "person-1",
    timestampNs = monotonicSampleTimeNs,
    imageWidth = 640,
    imageHeight = 480,
    joints = mappedJoints, // Map<Joint, SkeletonJoint>，由姿态模型适配器提供
    coordinateSpace = CoordinateSpace.ImagePixels,
))
result.events.forEach { event ->
    // event.actionId 是规则名称，例如 raise_right_hand。
    // event.outputId 是动作文件声明的输出编号，例如 00000001。
    handleAction(event)
}
// 发送循环读取当前有效值，不推进识别时间，也不会丢弃正在处理的骨架帧。
val currentAxes = recognizer.readAxes(currentMonotonicTimeNs)
```

完整可运行代码见 [sample](sample/src/main/kotlin/com/wpsky/action/sample/Main.kt)。

## 契约与动作文件

- [骨架输入与动作输出](docs/api-contract.md)：关节名称、坐标、置信度、时间戳、状态和重置。
- [动作文件格式](docs/action-files.md)：特征、状态机、持续时间和输出。
- [抬右手示例](examples/raise-right-hand.json)：仅骨架输入即可执行。
- [四类动作文件](examples/classic-fitness.json)：版本化算法及参数。
- [JSON Schema](schema/action-bundle-v1.schema.json)：v1 格式定义。
- [四类动作 Schema](schema/action-presets-v1.schema.json)：预置算法文件的字段与参数。
- [代码抽取说明](docs/migration.md)：来源、保留能力和排除范围。
- [KMP 接入约束](docs/kmp-integration.md)：跨平台分工、发布完整性和 App 接入边界。
- [验证记录](docs/validation.md)：实际执行结果与限制。

## 贡献与许可

开发约定见 [CONTRIBUTING.md](CONTRIBUTING.md)。许可证见 [LICENSE](LICENSE)，代码来源及依赖声明见 [NOTICE](NOTICE)。
