# 骨架输入与动作输出

## 输入骨架

`SkeletonFrame` 表示一个人的一次观测。接入方完成关键点索引转换，并提供稳定的 `subjectId`。SDK 不判断两个骨架是否属于同一个人。

| 字段 | 约定 |
|---|---|
| `subjectId` | 与创建识别器时的 ID 完全相同 |
| `timestampNs` | 驱动动作证据的逻辑时间，使用单调时钟的纳秒值，必须非负 |
| `sampleTimeNs` | 原始观测时间，与逻辑时间同源；null 表示未知，默认等于 timestampNs |
| `imageWidth` / `imageHeight` | 校正后的图像尺寸；像素输入可用 0、0 表示未知尺寸 |
| `coordinateSpace` | 像素坐标或图像归一化坐标 |
| `joints` | 关节枚举到 `SkeletonJoint` 的映射；缺失关节可以省略 |

支持 13 个语义关节：Nose、LeftShoulder、RightShoulder、LeftElbow、RightElbow、LeftWrist、RightWrist、LeftHip、RightHip、LeftKnee、RightKnee、LeftAnkle 和 RightAnkle。左右均指人体的解剖学左右，与预览镜像无关。

坐标原点在校正后图像左上角，x 向右、y 向下，输入不镜像。归一化坐标分别乘以宽、高再计算几何，避免非正方形图像的比例失真。有限的图像外坐标不会被裁剪。SDK 不处理深度，也不猜测坐标单位。

`SkeletonJoint` 的 x、y 使用 Double。动态规则 v1 只使用 `observed = true`、坐标有限、置信度有限且落在 `[0.30, 1.0]` 的关节。预置算法文件可显式设置 `featureMinConfidence`，并通过 `allowMissingConfidence` 兼容没有置信度的可信骨架；默认不接受缺失置信度。插值点、预测点应标为 `observed = false`。

空关节表表示本帧没有可用骨架证据。调用方无需制造零坐标。缺失必需关节会打断动作证据，具体恢复方式由文件中的状态机和 `maxEvidenceGapMs` 控制。

## 时间与调用顺序

同一识别实例必须串行调用。`recognize` 同步返回本次结果，不创建工作线程。接入方按需要在自己的后台线程处理骨架。

同一实例内，骨架时间必须严格递增。重复或倒序帧返回 `Ignored`。`tick` 与骨架采样时间使用同一时钟；早于最近 tick 的骨架帧也会被忽略。动态规则 v1 在相邻观测间隔超过 100 ms 时重置持续时间证据；窗口计算不能跨越超过 100 ms 的间隔。预置算法沿用所选规则版本的证据间隔和恢复规则。

`readAxes(nowNs)` 按原始 sampleTimeNs 判断连续值是否过期，不改变内部识别时间或最后有效采样时间。手机 App 的发送循环使用这个只读接口。缺失、未来或负的 sampleTimeNs 不会生成新鲜的连续值。

无骨架到达时，可以调用 `tick(timestampNs)` 推进动态状态机超时和连续值失效。tick 不生成新的动作观测，也不会触发动作完成。若调用时还有时间较早的骨架等待处理，应先处理骨架。预置算法保留旧版本语义，动作超时在下一帧骨架到来时判定，tick 仅推进接收顺序。

图像尺寸在一次识别周期内保持固定。尺寸变化返回 `Rejected`，诊断为 `IMAGE_SIZE_CHANGED_RESET_REQUIRED`。接入方调用 `reset()` 后再使用新尺寸。像素输入可声明 0、0，此时按图像尺寸计算的特征为 Unknown；归一化输入始终需要正的宽、高。

切换人物、骨架来源、坐标方向或动作文件时，丢弃排队中的旧帧，再重置或新建识别器。SDK 不保存图像来源或人物跟踪状态。

## 加载与重置

`ActionFileLoader.load` 接收 UTF-8 字节或 JSON 字符串。加载失败返回 `ActionFileResult.Invalid`，不产生可执行对象。诊断包含阶段、错误码、路径和 warning 标志。成功结果可能带静态警告，警告不代表动作已通过真人验证。

同一个 `LoadedActions` 可以创建多个识别器，各实例的窗口、状态、计时和事件序号独立。`createRecognizer` 的 `sceneId` 和 `enabledInputIds` 必须存在，否则抛出参数异常。enabled 集合使用动作的 `outputId` 和连续值的 ID；空集合表示不执行任何输出。

`LoadedActions.scenes` 和 `outputs` 提供只读的场景、输出类型、动作名称及连续值过期时间。`selectOutputs(ids)` 返回新的受限选择，不修改原对象，不决定跨文件包版本，也不暴露执行计划。`toJson()` 导出经校验的文件文档，供离线保存或兼容已有文件 DTO。

`reset()` 清空动作状态、几何历史、窗口、计时和事件序号，并保留当前输出选择。传入其他场景时，默认启用该场景全部输出。无效的新场景或输出选择会抛出异常，并保留原有识别状态。序号在重置后从 1 重新开始，调用方不得把序号作为跨重置的全局事件 ID。

`stop(reason)` 将实例锁定为 Stopped，并使连续值归零；只有显式 reset 才能恢复。`stateOf(actionId)` 只读查询规则状态，预置算法另提供 phaseOf 和可选动作诊断。接入方仍负责丢弃旧会话排队帧，SDK 不判断连接权限。

## 输出结果

| 状态 | 含义 |
|---|---|
| `Accepted` | 本帧或 tick 已处理，可能没有动作事件 |
| `Ignored` | 重复、倒序或时间不满足接收顺序，没有推进状态 |
| `Rejected` | 人物 ID、图像尺寸或时间字段无效，没有推进状态 |
| `Stopped` | 调用方显式停止，或资源预算、序号、数值不变量触发故障；处理原因后重置 |

`events` 只包含本次调用新完成的动作。每条事件提供 `subjectId`、规则的 `actionId`、文件的 `outputId`、递增 sequence 和触发帧的逻辑时间 timestampNs。状态机输出是规则判定，不附加虚构的模型分类概率。

`axes` 是动作文件声明的可选连续值输出，范围为 `[-1, 1]`。结果包含当前完整列表；无效值归零并标为不可用。`lastValidSampleNs` 保留最后一次有效采样时间，tick 不延长有效期。`Rejected` 结果不携带先前 axes 快照。

输出集合只描述本次处理结果。SDK 不缓存未消费事件、不回调 UI，也不负责联网、重发或持久化。
