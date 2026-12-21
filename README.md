# CDBRDP

Android 远程桌面客户端，基于 FreeRDP 3.35.0 构建。

## 功能

- 设备列表与分组管理：添加、编辑、删除设备，支持 `.rdp` 文件导入
- 设备详情：连接配置、订阅与性能参数、设备封面
- 远程桌面会话：触摸手势、虚拟鼠标、物理鼠标、外接显示与剪贴板
- 会话快捷键与自定义按键
- 浅色 / 深色主题
- 设备配置本地加密存储

## 工程结构

```
.
├── client/Android/Studio/          # Android Studio 工程
│   ├── aFreeRDP/                   # 应用模块
│   └── freeRDPCore/                # 核心库、原生 JNI 与界面
├── libfreerdp/                     # FreeRDP 核心源码
├── winpr/                          # WinPR 基础库
├── channels/                       # FreeRDP 通道
├── cmake/                          # CMake 构建脚本
└── include/                        # 头文件
```

Android 工程通过 `client/Android/Studio/freeRDPCore/src/main/cpp/CMakeLists.txt` 引用仓库根目录的 FreeRDP 与 WinPR 源码。

## 构建环境

- JDK 17
- Android SDK：compileSdk / targetSdk 37，build-tools 37.0.0
- Android NDK：29.0.13113456
- CMake：4.1.2
- Gradle 9.6.1（或使用工程内 wrapper）

## 构建步骤

1. 复制 `client/Android/Studio/local.properties.example` 为 `client/Android/Studio/local.properties`，配置本机 SDK 路径和签名信息。该文件已被忽略，不会进入版本库。
2. 在 `client/Android/Studio` 下执行：

```powershell
# 单元测试、Lint 与 Debug 构建
gradle :freeRDPCore:testDebugUnitTest :freeRDPCore:lintDebug :aFreeRDP:assembleDebug --console=plain

# Release 构建（需配置签名）
gradle :aFreeRDP:assembleRelease --console=plain
```

Release APK 输出到 `client/Android/Studio/aFreeRDP/build/outputs/apk/release/aFreeRDP-release.apk`。

## 签名说明

签名密钥、密码和 `local.properties` 仅保存在本地，不提交到仓库。配置项包括：

- `RELEASE_STORE_FILE`
- `RELEASE_KEY_ALIAS`
- `RELEASE_STORE_PASSWORD`
- `RELEASE_KEY_PASSWORD`

## 版本配置

构建版本在 `client/Android/Studio/release.properties` 中配置：

- `VERSION_NAME=3.35.0`
- `VERSION_CODE=33513`
- `ABI_FILTERS=arm64-v8a`

## 许可

FreeRDP 及相关源代码遵循 Apache License 2.0；各源文件头部另有声明的，遵循其对应许可。