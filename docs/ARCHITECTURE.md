# 项目架构设计文档

## 1. 项目定位
`zeroclaw_fui` 是一个跨平台 Flutter 管理端，用来承载 ZeroClaw 本地运行时的管理能力。  
当前代码现实不是“通用 runtime 框架”，而是一个 **ZeroClaw 专用宿主**：

- Flutter 负责 UI、状态管理、配置页、日志页、内嵌 Web Console
- Android 原生宿主负责 runtime 启停、探活、日志文件读取、配置文件读写
- ZeroClaw 核心作为外部进程运行
- Web Dashboard 是主要使用入口之一

## 2. 总体架构
当前项目可以按四层理解：

- 展示层：Flutter 页面和组件
- 状态层：`ServiceManager`
- 平台适配层：`CoreServiceAdapter`
- 宿主运行层：Android `MethodChannel + ForegroundService` / Desktop 本地进程

当前主链路如下：

```text
Flutter UI
  -> ServiceManager
    -> CoreServiceAdapter
      -> AndroidCoreServiceAdapter / DesktopCoreServiceAdapter
        -> MethodChannel / Process
          -> ZeroClawService / Desktop Binary Process
            -> zeroclaw daemon
            -> Dashboard / Health Endpoint
```

Android 侧内部链路如下：

```text
MainActivity
  -> RuntimeMethodChannel
    -> RuntimeRegistry
      -> ZeroClawAndroidHost
        -> ZeroClawService
          -> ProcessBuilder
            -> zeroclaw daemon
```

## 3. 仓库结构
当前关键文件如下：

- Flutter 入口：`lib/main.dart`
- Flutter 状态中枢：`lib/src/core/service_manager.dart`
- Android 通道客户端：`lib/src/core/zeroclaw_channel.dart`
- 平台抽象：`lib/src/native/core_service_adapter.dart`
- Android 适配：`lib/src/native/android_core_service_adapter.dart`
- Desktop 适配：`lib/src/native/desktop_core_service_adapter.dart`
- 主面板：`lib/src/ui/dashboard_page.dart`
- 日志页：`lib/src/ui/log_page.dart`
- 配置页：`lib/src/ui/config_page.dart`
- Web 页：`lib/src/ui/webview_page.dart`
- Android Activity：`android/app/src/main/kotlin/com/sipeed/zeroclaw/MainActivity.kt`
- Android 桥接：`android/app/src/main/kotlin/com/sipeed/zeroclaw/RuntimeMethodChannel.kt`
- Runtime 注册表：`android/app/src/main/kotlin/com/sipeed/zeroclaw/runtime/RuntimeRegistry.kt`
- Android Host：`android/app/src/main/kotlin/com/sipeed/zeroclaw/runtime/ZeroClawAndroidHost.kt`
- Android 服务：`android/app/src/main/kotlin/com/sipeed/zeroclaw/service/ZeroClawService.kt`
- 健康检查：`android/app/src/main/kotlin/com/sipeed/zeroclaw/util/HealthChecker.kt`
- 开机自启：`android/app/src/main/kotlin/com/sipeed/zeroclaw/receiver/BootReceiver.kt`
- 应用初始化：`android/app/src/main/kotlin/com/sipeed/zeroclaw/ZeroClawApp.kt`

## 4. Flutter 启动与状态流
Flutter 启动后大致会：

1. 初始化 Flutter binding
2. 处理 Windows 单实例
3. 处理桌面窗口初始化
4. Android 上初始化后台服务
5. 创建单例 `ServiceManager`
6. 通过 `Provider` 注入整个应用树

`ServiceManager` 仍然是 Flutter 侧控制中枢，负责：

- 服务启停状态
- host / port / publicMode 等运行参数
- 工作目录和配置路径展示
- 轮询原生服务状态与 `/health`
- 配置页读写协同
- 日志展示数据源之一
- 主题、语言和设备反馈逻辑

需要注意的是，Android 平台的默认端口已经收敛到 `42617`，不再使用旧的 `18800`。

## 5. 分层设计

### 展示层
页面职责如下：

- `dashboard_page.dart`：主控制面板、运行状态、访问地址、二维码
- `config_page.dart`：配置与设置
- `webview_page.dart`：内嵌 Dashboard
- `log_page.dart`：双日志窗口

这一层原则上不直接触碰平台实现，只依赖 `ServiceManager` 和 `ZeroClawChannel` 暴露出来的数据。

### 状态层
`ServiceManager` 是 Flutter 侧单状态源，统一管理：

- 启停状态
- health 状态
- 当前日志列表
- 主题和语言
- 配置保存后的本地状态
- Android 轮询原生状态

### 平台适配层
`CoreServiceAdapter` 是平台边界。  
Android 通过 `MethodChannel` 调用原生宿主；Desktop 通过本地进程方式运行。

### 宿主运行层
宿主层负责真正执行 ZeroClaw：

- Desktop：直接拉起本地二进制
- Android：`RuntimeMethodChannel -> ZeroClawAndroidHost -> ZeroClawService`

## 6. Android 架构

### `MainActivity`
`MainActivity` 只负责 Flutter 宿主能力、Intent 接收和桥接初始化，不直接管理 ZeroClaw 生命周期。

### `RuntimeMethodChannel`
`RuntimeMethodChannel` 是 Android 原生桥接层。  
它把 Dart 调用转换成 runtime 语义，当前主要负责：

- `startService` / `stopService`
- `getServiceStatus`
- `checkHealth`
- `getConfig` / `saveConfig`
- `parseConfig`
- `getConfigPath`
- `getRuntimeToken`
- `getDashboardInfo`
- `getRuntimeLogFileContent`
- 自动启动开关
- 存储权限与日志导出

### `RuntimeRegistry`
当前注册表非常薄，只注册一个 `zeroclaw` profile。  
默认 metadata 包括：

- health endpoint：`http://127.0.0.1:42617/health`
- dashboard endpoint：`http://127.0.0.1:42617`
- startup mode：`daemon`

### `ZeroClawAndroidHost`
这是 Android 上的 ZeroClaw 宿主适配器。  
它把 RuntimeMethodChannel 的调用映射到 `ZeroClawService`，并组装：

- 服务状态
- dashboard 信息
- runtime profile
- config descriptor
- home / workspace / config path
- core version

### `ZeroClawService`
这是 Android 侧最核心的本地 runtime 监管器。  
它负责：

- 固定 home / workspace / config 路径
- 读取和写入 `config.toml`
- 解析启动请求
- 生成环境变量
- 定位或从 APK 解压 `zeroclaw` 二进制
- 启动 `zeroclaw daemon`
- 读取 stdout/stderr
- 维护前台服务通知
- 在异常退出时按策略重启
- 识别系统里已经存在的 `zeroclaw` 进程
- 停止时按 PID 尝试真正杀掉已有 runtime

### `BootReceiver`
系统开机后读取 `zeroclaw_prefs`，如果开启自动启动则拉起 `ZeroClawService`。

### `ZeroClawApp`
负责通知渠道初始化和统计/埋点预初始化。

## 7. Android 当前运行模型
当前 Android 端已经收敛为单 runtime binary 模式，不再采用历史双 binary / onboard 模型。

### 固定路径
当前代码中，以下路径已经写死：

- `home = /data/coclaw`
- `workspace = /data/coclaw/.zeroclaw`
- `config = /data/coclaw/.zeroclaw/config.toml`
- `runtime log = /data/coclaw/zeroclaw.log`

### 固定参数
当前默认假设包括：

- 二进制主名为 `zeroclaw`
- dashboard 默认端口为 `42617`
- health endpoint 默认是 `http://127.0.0.1:42617/health`
- dashboard 默认地址是 `http://127.0.0.1:42617`
- runtime token 存在 `SharedPreferences`

### 环境变量
当前 Android 启动时会注入：

- `HOME=/data/coclaw`
- `ZEROCLAW_HOME=/data/coclaw`
- `ZEROCLAW_WORKSPACE=.zeroclaw`
- `ZEROCLAW_CONFIG=/data/coclaw/.zeroclaw/config.toml`
- `ZEROCLAW_TOKEN=<shared preferences token>`

### 启动命令
当前 Android 运行时实际执行的是：

```text
zeroclaw daemon [extraArgs...] [--public]
```

不再使用旧的 `version/onboard/web binary` 模型，也不再使用旧的 `--host --port configPath` 启动链路。

### 启动流程
当前启动过程大致如下：

1. 收到 `RuntimeLaunchRequest`
2. 检查当前 app 内部是否已持有进程
3. 检查 `/health` 是否已经可访问
4. 使用 `pidof` / `ps` 扫描系统里是否已有 `zeroclaw`
5. 若已存在，则直接复用，不再重复启动
6. 若不存在，则定位二进制
7. 执行 `zeroclaw version` 做可执行性检查
8. 准备工作目录和配置文件
9. 注入 `ZEROCLAW_*` 环境变量
10. 执行 `zeroclaw daemon`
11. 持续读取 stdout/stderr
12. 异常退出后按次数重启

### 停止流程
当前停止逻辑不只是清理 app 自己持有的 `Process`，还会：

- 根据当前 PID
- 或重新探测已有 runtime PID
- 发送 `TERM`
- 必要时发送 `KILL`

目标是“停止服务”尽可能真正停掉当前存在的 `zeroclaw` 进程，而不是只更新 UI 状态。

## 8. 配置模型
当前 Android 配置已经收敛到 `config.toml`。

### 当前能力
原生侧已经具备：

- 读取 `config.toml` 文本
- 保存 `config.toml` 文本
- 简单解析 `[runtime]` 部分

当前 `parseConfigToml()` 只覆盖少数字段：

- `host`
- `port`
- `public_mode`
- `profile`

因此，当前配置页实际上是“部分结构化编辑 + 文本重写”的过渡方案，还不是完整 TOML 结构化编辑器。

## 9. 日志架构
当前日志页已经是双窗口模型：

- `App Logs`
- `ZeroClaw Logs`

### App Logs
来源于 Flutter 侧 `ServiceManager.logs`，主要记录：

- 启停事件
- 原生状态同步结果
- UI 层错误或状态提示

### ZeroClaw Logs
来源于：

- Android 原生从 `zeroclaw` 子进程 stdout/stderr 读到的内存 buffer
- 日志文件 `/data/coclaw/zeroclaw.log`

当前 UI 里的 `ZeroClaw Logs` 窗口主要通过 `getRuntimeLogFileContent` 读取日志文件内容。

## 10. Dashboard / Web Console 接入
当前项目有两种与 Dashboard 相关的地址来源：

- Flutter 本地拼装的 `service.webUrl`
- 原生 runtime 返回的 `getDashboardInfo()`

当前最新实现已经优先使用 `getDashboardInfo()` 驱动内嵌 WebView。

### `getDashboardInfo()` 返回内容
当前字段包括：

- `url`
- `supportsEmbeddedWebView`
- `requiresAuth`
- `authMode`
- `token`
- `headers`

### 当前策略
Web 页面优先加载 runtime 返回的 `url`，只有在它为空时才回退到本地 `service.webUrl`。  
这样做的原因是：

- 避免 Flutter 自己猜 dashboard 地址
- 为后续支持非根路径 dashboard 做准备
- 为 token / header 认证留出入口

当前 Android WebView 已经能够接受 `headers`，但认证链路是否完全打通仍取决于 ZeroClaw Dashboard 的真实要求。

## 11. 通信链路
当前关键通信链路有四条：

- Flutter -> Android Native：`MethodChannel`
- Android Native -> ZeroClaw Binary：`ProcessBuilder`
- Android Native -> ZeroClaw Health / Dashboard：本地 HTTP
- Flutter -> Dashboard：嵌入式 `WebView`

## 12. 当前硬耦合点
虽然项目保留了一层平台抽象，但当前代码仍然强耦合 ZeroClaw：

- runtime profile 只注册 `zeroclaw`
- 路径模型写死为 `/data/coclaw`
- 端口和 health path 写死为 `42617` / `/health`
- 启动命令写死为 `zeroclaw daemon`
- Dashboard 获取逻辑依赖 ZeroClaw runtime 的 `dashboardInfo`
- Android 日志路径写死为 `/data/coclaw/zeroclaw.log`

## 13. 结论
当前项目的真实形态是：

- Flutter 跨平台管理 UI
- Android 原生 ZeroClaw 专用宿主
- 通过前台服务运行 `zeroclaw daemon`
- 通过 Dashboard 和日志页作为主要可视化入口

它已经不再是早期文档里描述的双 binary / onboard 模型，而是一个 **固定路径、固定端口、固定启动命令的 ZeroClaw 专用运行容器**。  
如果后续要继续抽象成通用 runtime 宿主，路径、启动命令、认证方式、dashboard 地址和配置模型都需要进一步解耦。
