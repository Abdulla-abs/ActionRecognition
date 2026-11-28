# 动作文件格式

## v1 格式

动作文件使用 UTF-8 JSON。运行时保持手机项目已有的 `wpsky.dynamic-actions` 格式名称，以便复用现有规则。这个名称只标识文件格式，不要求接入 WPSky App、TV 或任何推理模型。

`schemaVersion`、`runtimeAbi` 和 `featureAbi` 当前均为 1。`pose-2d-v1` 表示二维骨架计算能力，`fsm-v1` 表示状态机，`axis1d-v1` 表示可选的一维连续结果。这些字段不选择模型或推理后端。

根节点包括 `format`、三个版本字段、`requiredCapabilities`、`features`、`actions`、`axes` 和 `scenes`。完整约束见 [JSON Schema](../schema/action-bundle-v1.schema.json)。

文件最大为 256 KiB。加载器拒绝无效 UTF-8、重复 JSON 键、未知字段、未知 ABI、无效引用、特征循环和不满足类型约束的规则。特征最多 256 个，动作最多 16 个，每个动作最多 32 个状态，场景最多 32 个，连续值最多 8 个。

## 骨架特征

| 操作 | 作用 |
|---|---|
| `joint` | 读取约定名称的关节 |
| `midpoint` | 计算两点中点 |
| `torso_scale` | 计算肩部中点与髋部中点的距离 |
| `relative_axis` | 计算相对横向或向上距离，并按尺度归一化 |
| `distance` | 计算按尺度归一化的点间距离 |
| `angle` | 计算三点夹角，单位为度 |
| `image_axis` | 将图像内的 x 或 y 位置转换到以图像中心为 0 的值 |
| `velocity` / `displacement` | 按时间窗口计算速度或位移 |
| `constant` | 定义常量及单位 |
| `add` / `subtract` / `multiply` / `divide` | 标量运算 |
| `clamp` / `deadzone` | 限制范围或设置死区 |

几何缺失、除零和非有限结果不会变成有效动作证据。时间窗口在数据不足时处于 Warmup，包含缺失数据或过长采样间隔时为 Unknown。窗口使用真实时间，不按固定帧数累计。

## 动作状态机

每个动作定义 `id`、`outputId`、`initialState`、`maxEvidenceGapMs`、`requiredJoints` 和 `states`。`id` 使用小写字母开头的名称，最长 64 字符。v1 的 `outputId` 保留现有格式，使用 8 位大写十六进制字符，例如 `00000001`。

每个状态包含有序的 `transitions`。条件支持 `gt`、`gte`、`lt`、`lte`、`between`、`all`、`any` 和 `not`。所有计时字段以毫秒表示。

`holdMs` 要求条件持续成立。缺失证据会打断持续时间。`minResidenceMs` 约束状态最短停留时间。`timeoutMs` 与 `onTimeout` 必须同时声明；超时优先于事件转移。状态的 phase 标签用于描述，不额外提供锁定或跨帧互斥。

转移声明 `emit` 时，取值必须等于该动作的 `outputId`。进入目标状态时输出一次事件。持续保持同一个姿势是否重复触发，取决于文件中的返回状态和冷却规则。

同帧互斥通过 `conflictGroup`、`priority` 和 `conflictResetState` 声明。优先级高的动作获胜；相同优先级按动作 ID 排序。互斥只作用于同一帧，不自动锁定后续帧。

## 抬右手示例

[raise-right-hand.json](../examples/raise-right-hand.json) 以肩髋距离为尺度，计算右手腕相对右肩的向上高度。

1. 高度达到 0.3，并持续 120 ms，从 idle 进入 raised，输出 `raise_right_hand`。
2. 保持抬手不重复输出。
3. 手腕降低到肩部或更低，并持续 120 ms，回到 idle。
4. 再次满足抬手条件时，输出下一条事件。

这些阈值用于演示加载和执行，不代表不同人物、模型或机位的通用标定结果。接入方可以根据自己的骨架数据修改文件。

## 场景与可选连续值

`scenes` 选择需要执行的动作和连续值。创建识别器时必须指定场景，可以再按输出 ID 限制启用集合。切换场景使用 `reset`，会清空旧场景的动作状态和时间历史。

`axes` 是已有文件格式支持的可选输出。最终特征必须经过 `clamp(-1, 1)`，并声明 100 ms 至 500 ms 的 `staleAfterMs`。新帧缺少有效特征时立即失效，tick 到达过期边界时也会失效。只需要离散动作时，设置 `axes: []`。

SDK 加载字节并执行规则。文件选择、路径、读取、下载、版本管理和业务授权由接入方处理。

## 四类预置算法文件

0.2.0 增加 `action-recognition.presets` v1，`runtimeAbi` 和 `algorithmVersion` 均为 1。它选择深蹲、跳跃、开合跳或挥手的已有版本化几何算法，保留基准位置、起落证据、迟滞、冷却和恢复语义。

[classic-fitness.json](../examples/classic-fitness.json) 是完整示例。[预置算法 Schema](../schema/action-presets-v1.schema.json) 描述字段结构。actions 最多 4 项，每项指定 action 和 outputId；action 和 outputId 不能重复。config 可覆盖规则版本与各动作参数，缺省使用当前标定值。

预置文件使用公共骨架输入，不接收姿态模型索引、图像或人物跟踪结果。featureMinConfidence 设置动作证据阈值；allowMissingConfidence 默认为 false，可显式兼容未携带置信度的可信骨架。

两种文件格式保持独立版本。原动态动作 v1 的字段和执行含义不变；预置算法没有增加到旧 DSL 的 Schema 中。

从 0.2.1 起，文件加载与 applyRuleParameters 共用最终配置校验。配置中的四类规则均须满足阈值顺序，minEvidenceNs 和 minCriticalHoldNs 必须小于 timeoutNs；跳跃的 maxEvidenceGapNs 也必须小于超时。规则中的零证据时间和零冷却时间仍可使用。几何参数必须有限且非负，角度不超过 180°，归一化参数不超过 4，挥手方向变化次数为 1 至 8。毫秒参数接口仍要求显式覆盖值为正数。
