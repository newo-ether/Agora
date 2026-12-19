# 快速开始

Agora 支持 Android 8.0 及更高版本。首次使用时可选择在线提供商或本地模型。

## 安装

可从 F-Droid、Google Play 或 GitHub Releases 安装。Google Play 和 F-Droid 版均提供可选的[本地 Linux 沙箱](sandbox.md)。

## 首次配置

1. 打开对话抽屉并进入**设置**。
2. 打开**提供商**。可以登录 **ChatGPT Account** 或 **DeepSeek Account**，填写 API 提供商的凭据，或[配置本地模型](local-model.md)。欢迎页也支持账号登录。
3. 打开**模型**，同步提供商模型并启用需要的模型。
4. 回到对话，在底栏选择模型。
5. 发送消息。

请求会直接发往所选提供商配置的端点。参见[提供商](provider.md)、[模型](models.md)和[隐私与安全](privacy.md)。

## 从源码构建

当前项目目标为 Android SDK 36，并按仓库工作流使用 JDK 21。请安装 Android Studio 及所需 SDK/NDK 组件，并使用根目录构建脚本，不要沿用旧的 SDK/JDK 基线。
