# 第三方组件与许可

本项目以 **GPL-3.0** 发布（见根目录 `LICENSE`）。下面是随仓库 / APK 一起分发的第三方组件：

| 组件 | 版本 | 许可 | 引入方式 | 用途 |
|---|---|---|---|---|
| [zip4j](https://github.com/srikanth-lingala/zip4j) | 2.11.5 | Apache-2.0 | `app/libs/zip4j-2.11.5.jar`（file 依赖） | 整包备份 / AES 加密 |
| AndroidX（appcompat、constraintlayout、startup 等） | 见 `gradle/libs.versions.toml` | Apache-2.0 | Gradle 依赖 | UI / 基础库 |
| Material Components | 1.9.0 | Apache-2.0 | Gradle 依赖 | UI 组件 |
| Kotlin 标准库 | 2.3.21 | Apache-2.0 | Gradle 依赖 | 语言运行时 |

说明：

- Apache-2.0 与 GPL-3.0 兼容，可以一起分发；zip4j 的 jar 保留其原始许可与版权信息。
- **不包含** Termux 的任何代码——本项目和 Termux 之间只通过 `RUN_COMMAND` 接口交互。
- 不内置任何模型服务商 SDK：DeepSeek / 智谱等只是用户自行配置的 HTTP 接口地址。
- 本项目不包含遥测 / 统计 / 广告 SDK。
