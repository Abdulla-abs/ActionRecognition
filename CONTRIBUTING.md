# 参与开发

## 开发检查

使用 JDK 21、Android SDK 36 和 Node.js 24。在 `local.properties` 设置 `sdk.dir`，也可设置 `ANDROID_HOME`。

```shell
./gradlew :action-recognition:compileCommonMainKotlinMetadata :action-recognition:jvmTest :action-recognition:jsNodeTest :action-recognition:assembleAndroidMain :action-recognition:compileKotlinIosArm64 :action-recognition:compileKotlinIosSimulatorArm64 :action-recognition:compileTestKotlinIosArm64 :action-recognition:compileTestKotlinIosSimulatorArm64 :sample:run
```

修改动作文件、特征算法或状态机时，补充对应的骨架回放或边界测试。测试必须区分真实骨架输入和内部特征注入。后者用于验证状态机，不能证明人体动作准确率。

公共算法与测试放在 commonMain/commonTest。不要把 JVM 专用集合方法、反射或文件 API 放入共享源码。消费工程只在 commonMain 依赖 SDK 根坐标。

在 macOS 使用 `:action-recognition:assembleActionRecognitionReleaseXCFramework` 验证 Apple 最终二进制。该任务只打包框架，不创建或启动模拟器。未经用户明确授权，不执行可能自动创建模拟器的测试任务。

## 范围

公共 API 只处理骨架输入、动作文件和动作输出。相机、图像、推理框架、人物检测与跟踪、联网、UI 和业务协议由接入方维护。

同一识别实例的调用保持串行。不要在库内部启动线程、定时任务或网络请求。

## 格式兼容

`schema/action-bundle-v1.schema.json` 与运行时内嵌 Schema 必须一致。修改解析器、能力标识或动作语义时，先评估 `schemaVersion`、`runtimeAbi` 和 `featureAbi` 的兼容性。已有文件的含义不能静默改变。

## 提交

提交标题和正文使用中文。正文说明改动原因、影响范围及实际验证结果。
