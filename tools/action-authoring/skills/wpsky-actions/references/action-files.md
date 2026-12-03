# 文件与能力边界

使用仓库 `docs/action-files.md` 和 `schema/` 中的现有 SDK 契约，公开来源为 https://github.com/Abdulla-abs/ActionRecognition 。不复制或扩展规则解释器。

动态规则使用 `wpsky.dynamic-actions` v1。`schemaVersion`、`runtimeAbi` 和 `featureAbi` 均为 1。单次事件由状态转换产生；使用恢复状态防止保持姿势连续触发。左右指人体解剖学左右，预览镜像不能改变规则含义。

预置文件使用 `action-recognition.presets` v1，选择 Squat、Jump、JumpingJack 或 Wave，不要求训练。预置输出名必须改为游戏约定的 8 位大写十六进制 ID，不能直接使用 SDK 示例里的 Squat 等名称。

本期入口最大 8,192 字节、单场景、1 至 16 个 event，不包含 axes。场景使用小写字母开头，最多 64 字符，只包含小写字母、数字和下划线。保留 SDK 的字段、能力、置信度和时钟约定。

游戏输入契约格式为 `wpsky.game-input-contract` v1，包含 sceneId 和 inputs，每项有 id 与 type。只校验提供的事件是否覆盖游戏需求。缺少契约只能报告 loadable，提供并匹配才报告 bindable。

阈值示例是起点，不是跨人标定结果。AI 生成和 SDK 加载成功都不证明实际准确率。
