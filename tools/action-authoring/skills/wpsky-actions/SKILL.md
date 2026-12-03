---
name: wpsky-actions
description: 为 WPSky 开发者游戏生成或调整骨架动作 JSON，使用真实 ActionRecognition SDK CLI 校验并匹配游戏输入契约。适用于现成预置动作、左右手举手及可用规则表达的简单动作。不用于视频录制、样本训练、模型训练、自动导入游戏或修改游戏逻辑。
---

# 制作动作文件

读取游戏已声明的场景和输入 ID。缺少游戏契约时，只询问无法从项目确定的触发条件与绑定信息。允许先生成待绑定候选，禁止声称已匹配游戏。

选择 [右手举手](assets/raise-right-hand.json)、[左手举手](assets/raise-left-hand.json) 或 [四类预置](assets/classic-fitness.json)。修改前阅读 [动作格式与边界](references/action-files.md)。[游戏契约示例](assets/game-input.json) 只用于示例，不代表用户游戏的真实需求。

把候选写到用户指定路径，或项目独立输出目录。保留旧文件。根据明确需求填写场景和 8 位大写十六进制输出 ID。保持姿势默认只触发一次，恢复后允许再触发。复杂组合无法可靠表达时说明限制，不编造 SDK 算子或算法。

使用已交付的 `wpsky-actions.jar` 或 `wpsky-actions.cmd`：

```text
wpsky-actions validate --rules candidate.json
wpsky-actions validate --rules candidate.json --contract game-input.json
```

工具路径从当前交付目录或 `WPSKY_ACTIONS_JAR` 获取，不猜测固定电脑路径。找不到工具时报告“未校验”，不得改用提示词推断通过。维护者可按工具目录上级 README 构建；终端用户不要求安装 Android SDK。

校验失败时根据错误码修正并重跑。成功后报告输出路径、SHA-256、场景、输入 ID、`loadable` 或 `bindable` 状态，以及“识别效果待实际试玩”。不写“训练成功”或虚构准确率。

按用户“误触发太多”等反馈调整模板参数时，另存候选并重新校验。不要声称自动学习。不要调用录制、标注、拟合或视频上传工具。

完成生成与校验即交付。只有用户明确要求导入或修改游戏，才进入相应已授权工具流程；本 Skill 本身不执行导入、覆盖游戏或更换动作绑定。不创建、克隆、导入或重建模拟器，不下载系统镜像或安装模拟器组件。
