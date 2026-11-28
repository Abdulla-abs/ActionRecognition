# SDK 协作范围

本工程只封装动作识别：骨架输入、动作文件加载、动作计算与结果输出。

- 禁止加入相机、图像推理、人物检测与跟踪、MediaPipe、MoveNet、TensorFlow、网络、账号、电视通信或 UI。
- 所有算法代码位于 `action-recognition/src/commonMain`，不依赖 Android 类型。
- SDK 必须支持 KMP。Android、JVM、JavaScript、iosArm64 和 iosSimulatorArm64 使用同一份算法和公共测试。
- App 的 commonMain 直接依赖 SDK 根坐标，不以 Android 专用适配层代替跨平台支持。
- 不创建模拟器或虚拟设备。iOS 架构编译和 XCFramework 打包只构建二进制，不启动模拟器测试。
- 公共骨架契约与输出结果位于 `com.wpsky.action`。内部执行器不得成为接入方依赖。
- 修改后运行公共元数据编译、JVM/JavaScript 测试、Android 构建、iOS KLIB 和测试源码编译。涉及发布配置时，同时验证从根坐标接入的独立 KMP 工程。
- 手机 App 接入修改须限于用户明确授权的 SDK 接入任务。未经要求不提交、推送或公开发布。
- UI 变更清单：无，保持现有 UI 与交互。
