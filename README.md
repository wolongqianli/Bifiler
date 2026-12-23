# Bifiler

一款原生 **Android 双栏文件管理器与局域网 Wi-Fi 无线传输工具**（Kotlin 编写），支持手机本地双栏互拷、ZIP 内浏览解压、内置文本/Hex/数据库工具、FTP 连接，以及电脑浏览器扫码无线互传。

> 仓库、工程名、包名、代码标识与发布文件名均已统一为 **Bifiler** 命名体系（`Bi-` 双栏 + `filer` 文件管理器）。Android 应用列表名称、主界面标题、Wi-Fi 网页标题、通知栏与「关于」弹窗品牌也全部统一为 **Bifiler**，包名为 `com.bifiler.files`。本项目为个人学习作品。

## 📥 下载（v1.0.5）

| 类型 | 下载链接 |
|---|---|
| **安装包 APK** | [Bifiler-v1.0.5.apk](https://github.com/wolongqianli/Bifiler/releases/download/v1.0.5/Bifiler-v1.0.5.apk) |
| **v1.0.5 完整源码压缩包** | [Bifiler-v1.0.5-source.zip](https://github.com/wolongqianli/Bifiler/releases/download/v1.0.5/Bifiler-v1.0.5-source.zip) |
| **GitHub Tag 源码归档** | [v1.0.5.zip](https://github.com/wolongqianli/Bifiler/archive/refs/tags/v1.0.5.zip) |
| **Release 发布页** | [Releases / v1.0.5](https://github.com/wolongqianli/Bifiler/releases/tag/v1.0.5) |
| **仓库内直接下载 APK** | [apk/Bifiler-v1.0.5.apk](https://github.com/wolongqianli/Bifiler/raw/main/apk/Bifiler-v1.0.5.apk) |

> 本仓库 `main` 分支与 `v1.0.5` 标签（tag）存放的即为 **v1.0.5 功能版本的完整 Bifiler 命名源码**（包名 `com.bifiler.files`），并附带由这份源码直接编译出的 `Bifiler-v1.0.5.apk`。

## 📦 安装包信息

| 项目 | 值 |
|---|---|
| 应用名称 | **Bifiler** |
| 包名（applicationId） | `com.bifiler.files` |
| 版本号 | **1.0.5**（versionCode `6`） |
| 系统要求 | Android 8.0（API 26）及以上，目标 SDK 34（Android 14） |
| 文件大小 | 6,217,439 字节（约 5.93 MB） |
| APK SHA-256 | `d388ccb87cb31f48df795c8debd047055f99c5158af99325d481602642c0e2fb` |
| 签名 | Android Debug 测试签名 |

> ⚠️ **包名变更提示**：本安装包的包名是 `com.bifiler.files`。如果手机里以前装过旧包名的同名应用，系统会把它当作一个新应用并排安装（不会直接覆盖旧应用）。首次使用前请备份旧应用内个人配置，确认无误后可卸载旧版本。

## ✨ v1.0.5 更新亮点

1. **整个文件夹打包 ZIP 下载**
   - Wi-Fi 网页端可将整个文件夹打包为 ZIP 下载到电脑，也支持多选文件一起打包。
   - 手机端**流式边压边传**，不在手机存储里生成临时 ZIP 文件；支持中文文件名，并做了路径越界、软链接与循环目录防护。
2. **修复电脑端 Edge 浏览器 PDF 预览空白**
   - 内置 **PDF.js 3.11.174** 引擎及中文 CMap/字体资源（打包在 `app/src/main/assets/pdfjs/`，不依赖外网 CDN）。
   - 使用 Canvas 连续渲染 PDF 页面并支持缩放，解决 Edge 自带 PDF 插件在网页内嵌预览时空白的问题。
3. **网页稳定性与防缓存**
   - 文件与文件夹名称稳定显示；内置网页版本自检、防缓存响应头与「彻底刷新网页」按钮。

## ✅ 质量验证

本仓库源码在统一改名为 Bifiler 后，使用 JDK 17 + AGP 8.5.2 + Kotlin 1.9.24 + Gradle 8.7 完成全量构建验证：

- **单元测试**：`testDebugUnitTest` **19/19 通过**（0 failures / 0 errors）；
- **静态检查**：`lintDebug` **0 Error**；
- **APK 内部全量核对**：`aapt` 校验包名为 `com.bifiler.files`、`versionCode 6`、`versionName 1.0.5`、应用名 `Bifiler`；APK 内**所有条目**（dex 字节码、`resources.arsc` 字符串表、内嵌网页 HTML/JS、PDF.js 资源）逐字节扫描，所有旧英文品牌拼写变体及中文旧名均为 **0 残留**。

## 📱 功能清单

### 本机文件管理
- **双栏并排 / 单栏切换**：左右栏独立目录导航与历史记录，跨目录直接复制/移动。
- 多选、复制、移动、删除、重命名、新建文件夹/文本文件、属性查看（含 MD5）、分享。
- 列表/网格切换、排序、显示隐藏文件、递归搜索、快捷位置与收藏夹。
- **ZIP 压缩包浏览**：像文件夹一样进入 ZIP/JAR/APK 并解压选中项（带 Zip Slip 路径穿越防护）。
- **内置工具**：文本/代码编辑器（UTF-8/GBK 等编码）、Hex 十六进制查看器、图片查看器、SQLite 查看器、媒体播放器。
- **APK 与应用管理**：查看 APK 权限/包名/版本、浏览内部文件、提取已安装应用安装包。
- **FTP 客户端**：自定义端口/账号密码、PASV/PORT 模式、UTF-8/GBK 编码，保存最近连接。
- **Root 模式（可选，默认关闭）**：检测 `su` 后访问受限目录。

### Wi-Fi 无线传输（v1.0.5）
- 手机开启服务后生成局域网地址与二维码，电脑在同一 Wi-Fi 下扫码访问。
- 目录浏览、点击名称进入文件夹、随机令牌（`t=` 参数）鉴权与路径越界防护。
- 在线预览：图片、音频、视频、文本/代码、PDF（内置 PDF.js）。
- 下载：单文件下载、**整个文件夹打包 ZIP 下载**。
- 上传：点击选择或拖拽上传、多文件上传；支持新建文件夹。
- 删除：单个删除与批量删除（带确认与根目录保护）。

> ⚠️ **v1.0.5 删除提示**：此版本删除操作是**直接删除文件（尚未加入回收站）**，删除前请确认。

## 🛠 从源码构建

本工程是标准 Gradle Android 工程，未内置 `gradle-wrapper` 二进制，推荐使用 **Gradle 8.7** 构建：

1. **环境准备**
   - JDK **17**
   - Android SDK **Platform 34** 与 **Build-Tools 34.0.0**
   - Gradle **8.7**（或用 Android Studio 打开后让其使用 Gradle 8.7）
2. **配置 SDK 路径**（二选一）
   - 在工程根目录新建 `local.properties`（已被 `.gitignore` 忽略），写入：
     ```properties
     sdk.dir=C:\\Users\\你的用户名\\AppData\\Local\\Android\\Sdk
     ```
   - 或设置系统环境变量 `ANDROID_HOME` 指向 SDK 目录。
3. **执行编译**

   Windows 可直接双击运行 `build-apk.bat`（会自动检测环境变量或回退到 `C:\AndroidToolchain` 默认工具链路径），或在终端运行：

   ```powershell
   gradle clean testDebugUnitTest assembleDebug --no-daemon
   ```

4. **产物与测试**
   - APK 输出路径：`app/build/outputs/apk/debug/app-debug.apk`
   - 运行单元测试：`gradle testDebugUnitTest`
   - 默认使用本机 debug 签名（`~/.android/debug.keystore`）。不同电脑生成的 debug 证书不同，跨电脑覆盖安装同一应用时需证书一致。

## 📂 源码结构简介

```text
app/
  build.gradle                         # namespace/applicationId com.bifiler.files，versionCode 6 / 1.0.5
  src/main/
    AndroidManifest.xml
    assets/pdfjs/                      # 内置 PDF.js 3.11.174、CMap 与字体（离线渲染 PDF）
    java/com/bifiler/files/
      MainActivity.kt                  # 双栏主界面
      BifilerApp.kt                    # Application 入口类
      ui/                              # FileAdapter、FilePaneView 等界面组件
      model/FileItem.kt
      util/                            # FileOps、FormatUtils、RootShell、OpenHelper 等
      net/                             # WifiShareActivity、FtpManager、AppsActivity、TransferManager
      network/                         # WifiServerService（前台服务）、WifiHttpServer（内嵌网页与 HTTP 服务）
      viewer/                          # 文本、Hex、图片、SQLite、媒体播放器
  src/test/java/com/bifiler/files/     # JUnit / Robolectric 单元测试
build.gradle                           # AGP 8.5.2 / Kotlin 1.9.24
settings.gradle                        # rootProject.name = "Bifiler"
gradle.properties
build-apk.bat                          # 一键测试+打包脚本
apk/Bifiler-v1.0.5.apk                 # 对应预编译安装包
scripts/publish-release.py             # GitHub Release / APK 上传脚本
```

## 📱 安装与使用

1. 下载 `Bifiler-v1.0.5.apk` 到手机安装；首次安装需允许浏览器/文件管理器「安装未知应用」。
2. 首次启动按提示授予「**所有文件访问权限**」（Android 11+），否则只能访问公共媒体目录。
3. 使用 Wi-Fi 传输时，确保**手机与电脑在同一个 Wi-Fi** 下，传完及时在手机端停止服务。

## ⚠️ 安全与边界说明

- 安装包为 **Debug 测试签名**构建，适合个人学习与测试；若需正式分发或上架商店，请更换正式签名密钥。
- Wi-Fi 服务带随机令牌校验与 canonicalPath 根目录限制，防止 `../` 越界读取；但局域网 HTTP 为明文传输，请在**可信 Wi-Fi** 下使用。
- FTP 协议本身为明文传输，建议在可信局域网使用。
- Root 模式下删除/移动系统文件可能导致系统异常，请谨慎操作。

## 许可说明

个人学习项目，当前未附加开源许可证（All rights reserved）。代码仅供学习交流参考。
