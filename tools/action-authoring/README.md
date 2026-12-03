# 开发者动作文件工具

第一期生成动作规则并校验，不录制视频，不训练模型。现成预置动作和举手示例位于 `skills/wpsky-actions/assets`。四类预置动作并非都经过充分真人验证，试玩结果应单独记录。

维护者运行 `gradlew.bat :action-cli:test :action-cli:standaloneJar`，将 `action-cli/build/libs/wpsky-actions.jar` 与 `wpsky-actions.cmd` 放在同一目录。用户只需要 Java 11 或更高版本，不需要 Android SDK 或 Gradle。也可设置 `WPSKY_ACTIONS_JAR` 指向构建产物。

用户在交付目录运行以下命令。报告采用 UTF-8 JSON。

```powershell
.\wpsky-actions.cmd validate --rules "D:/Game/actions.json" --contract "D:/Game/game-input.json"
```

维护者可用仓库内示例验证独立 JAR：

```powershell
java -jar action-cli/build/libs/wpsky-actions.jar validate --rules tools/action-authoring/skills/wpsky-actions/assets/raise-right-hand.json --contract tools/action-authoring/skills/wpsky-actions/assets/game-input.json
```

退出码 0 表示通过，1 表示规则或契约无效，2 表示参数或文件读取失败。`loadable` 仅表示 SDK 和首期限制通过；`bindable` 额外表示给定游戏需求得到覆盖。两者都不表示真人识别效果通过。

首期最大 8 KiB、单场景、单人离散事件。ID 使用 8 位大写十六进制。部署到游戏时，场景与 ID 必须和游戏声明一致。生成新文件后，使用开发者 TV 导入工具的 `--actions` 参数随游戏导入。工具本身不连接 TV、不自动导入、不修改游戏。

Skill 作为交付目录提供，不自动安装。支持 Skill 的 AI 客户端可读取 `skills/wpsky-actions/SKILL.md`；安装由用户另行决定。
