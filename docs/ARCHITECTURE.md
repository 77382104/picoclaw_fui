# 项目架构设计文档

## 1. 项目定位
`zeroclaw_fui` 不是单纯的 Android App，而是一个跨平台 Flutter 管理端，外加平台原生宿主层和内嵌核心运行时。它的核心思路是：

- Flutter 负责统一 UI、状态、页面切换
- 平台宿主负责启动、停止、探活本地核心
- 核心二进制作为外部进程运行
- Web Console 作为主要操作界面之一

## 2. 总体架构
项目可以拆成四层：

- 展示层：Flutter 页面和组件
- 状态层：`ServiceManager`
- 平台适配层：`CoreServiceAdapter`
- 核心运行层：Android 前台服务或 Desktop 本地进程

整体链路是：

```text
Flutter UI
  -> ServiceManager
    -> CoreServiceAdapter
      -> Android MethodChannel / Desktop Process
        -> ZeroClaw Core Binary
        -> Web Console / Health Endpoint
```

## 3. 仓库结构
关键文件大致分布如下：

- Flutter 入口：`lib/main.dart`
- 业务状态：`lib/src/core/service_manager.dart`
- 平台抽象：`lib/src/native/core_service_adapter.dart`
- Android 适配：`lib/src/native/android_core_service_adapter.dart`
- Desktop 适配：`lib/src/native/desktop_core_service_adapter.dart`
- Android 桥接：`android/app/src/main/kotlin/com/sipeed/zeroclaw/ZeroClawMethodChannel.kt`
- Android 服务：`android/app/src/main/kotlin/com/sipeed/zeroclaw/service/ZeroClawService.kt`
- 开机自启：`android/app/src/main/kotlin/com/sipeed/zeroclaw/receiver/BootReceiver.kt`
- 应用初始化：`android/app/src/main/kotlin/com/sipeed/zeroclaw/ZeroClawApp.kt`

## 4. 启动流程
Flutter 启动后会：

1. 初始化绑定
2. 处理 Windows 单实例
3. 初始化桌面窗口
4. Android 上初始化后台服务
5. 创建 `ServiceManager`
6. 用 `Provider` 注入到整个应用树

`ServiceManager` 是整个 Flutter 侧的控制中枢，负责：

- 服务启停状态
- 端口和 host
- 工作目录
- 配置读写
- 自动启动
- 主题和语言
- 遥测和反馈逻辑

## 5. 分层设计

### 展示层
页面职责比较清晰：

- `dashboard_page.dart`：主控制面板
- `config_page.dart`：配置与设置
- `webview_page.dart`：内嵌 Web Console
- `log_page.dart`：日志查看

这一层不直接接触平台实现，只依赖 `ServiceManager` 暴露的数据和方法。

### 状态层
`ServiceManager` 是 `ChangeNotifier`，统一管理应用状态并驱动 UI 刷新。它本质上是一个“单状态源”。

### 平台适配层
`CoreServiceAdapter` 把平台差异封装起来，核心能力包括：

- 启动/停止服务
- 获取服务状态
- 健康检查
- 自动启动开关
- 核心版本获取
- 配置路径与工作目录操作

### 运行层
桌面端和 Android 端实现方式不同：

- Desktop 直接 `Process.start` 拉起本地程序
- Android 通过 `MethodChannel` 调原生 Kotlin，再由前台服务拉起核心二进制

## 6. Android 架构

### `MainActivity`
`MainActivity.kt` 的职责是 Flutter 宿主和原生桥接入口，不负责核心业务。

### `ZeroClawMethodChannel`
这是 Android 的原生桥接层，把 Flutter 调用转换为 Kotlin 原生行为。它暴露的方法覆盖：

- 启停服务
- 获取状态
- 健康检查
- 读写配置
- 自动启动
- 版本读取
- 工作目录
- 存储权限
- 设备信息
- token

### `ZeroClawService`
这是 Android 端最核心的运行时监管器，负责：

- 启动本地核心
- 读取日志
- 处理 `onboard`
- 注入 token
- 管理工作目录和环境变量
- 启动 Web Console
- 处理重启和异常退出

### `BootReceiver`
开机后检查自动启动配置，如果开启则拉起 `ZeroClawService`。

### `ZeroClawApp`
负责创建通知渠道，并初始化统计/埋点。

## 7. Android 核心运行模型
当前 Android 端对 `ZeroClaw` 的假设非常强：

- 二进制名固定为 `libzeroclaw.so` 和 `libzeroclaw-web.so`
- 配置目录固定为 `filesDir/zeroclaw`
- 配置文件是 `config.toml`
- health 固定访问 `127.0.0.1:18790/health`
- Web Console 固定跑在 `18800`

启动顺序一般是：

1. 找到 gateway binary
2. 执行 `version`
3. 若无配置则执行 `onboard`
4. 修改配置启用 `pico` channel
5. 启动 web binary
6. 监听日志
7. 出错则重启

## 8. 通信链路
项目里有三条关键通信链路：

- Flutter -> Android Native：`MethodChannel`
- Native -> Core Binary：`ProcessBuilder`
- Flutter -> Web Console：`WebView` + 本地 HTTP

## 9. 优点

- Flutter 和平台实现隔离得还可以
- Android 和 Desktop 的运行方式各自采用最合适的模型
- 核心二进制与 UI 解耦，后续替换内核有空间
- UI 页面主要关注“服务状态”，平台细节没有过度泄漏

## 10. 硬耦合点
当前项目虽然有抽象层，但仍然强耦合 `ZeroClaw`：

- 类名和方法名大量使用 `ZeroClaw`
- 配置文件模型写死为 JSON
- 端口和 health path 写死
- 启动命令写死为 `zeroclaw version/onboard`
- Android 打包逻辑写死二进制名和布局

## 11. 结论
这个项目的核心结构是“Flutter 管理端 + 平台宿主 + 本地核心进程”。  
它已经有跨平台 UI 的基础，但底层运行时仍然是 **ZeroClaw 专用宿主**，并不是真正可插拔的通用核心容器。
