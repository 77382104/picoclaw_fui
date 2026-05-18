# ZeroClaw Flutter UI 研发与产品文档

## 1. 文档目的
本文档用于快速说明本项目的定位、功能、架构和当前实现边界，供产品、研发、测试和交付团队统一理解。

说明：

- 以当前仓库代码为准
- 不复用仓库内已过时描述
- 不记录密钥、令牌、私有地址等敏感信息

## 2. 项目概述

### 2.1 项目定位
`zeroclaw_fui` 是一个面向 Android 的 Flutter 管理端，用于启动、配置、查看和控制 `ZeroClaw` 本地运行时。

它当前主要承担两类职责：

- 管理端能力：服务启停、状态展示、配置编辑、日志查看、内嵌 Dashboard、运行时初始化与重置
- 运行时承载能力：在 Android 上打包 ZeroClaw 二进制及种子配置，并在应用内完成运行时初始化与托管

### 2.2 目标用户
当前主要面向以下角色：

- 设备端部署人员：需要在 Android 设备上开箱即用运行 ZeroClaw
- 研发与测试人员：需要查看服务状态、日志、配置、Dashboard 与运行时文件路径
- 集成与运维人员：需要管理端口、工作目录、自启动、版本与运行时健康状态
- 受控场景运营者：当前内置配置存在 `cron`、`webchat`、`gateway` 等能力，适合带任务编排的本地 AI 终端场景

### 2.3 核心价值
- 降低本地 Runtime 的部署和管理成本
- 提供统一的 Android 控制界面
- 在 Android 上把“运行时初始化、配置、日志、健康检查、开机自启”纳入一个可交付 APK
- 让最终用户主要通过 Dashboard 和配置页完成日常操作，而不是直接接触命令行


## 3. 产品能力与版本特性

### 3.1 功能地图
当前产品可理解为 5 个主要页面加一组 Android 系统能力。

#### A. Dashboard 主控页
- 展示服务运行状态
- 启动/停止 ZeroClaw 服务
- Android 上执行 Runtime 初始化或重置
- 展示访问地址和二维码
- 在公共访问模式下展示局域网访问入口

#### B. Web 管理页
- 内嵌 ZeroClaw Dashboard
- 根据服务状态决定是否可进入
- 在 Android 上支持通过原生返回的 Dashboard 信息载入页面
- 为后续 token/header 注入预留结构

#### C. 日志页
- 查看 Flutter/UI 侧应用日志
- Android 上轮询读取 Runtime 日志文件
- 支持日志导出
- 针对 Android 遥控器/焦点导航场景做适配

#### D. 配置页
- 查看与编辑运行参数
- Android 上直接读取和保存 `config.toml`
- 支持主题切换、语言切换、关于信息展示
- 处理未保存变更提示

#### E. Chat 调试页
- 从 `config.toml` 的 `channels_config.webchat` 自动解析端口和路径
- 向本地 webchat 接口发起请求
- 支持普通请求和流式响应调试
- 适合作为 Runtime 能力联调入口，而非最终消费级聊天产品

### 3.2 系统级产品特性
- Android Runtime 随包交付：通过 `jniLibs` 和构建任务把 Runtime 及种子文件打进 APK/AAB
- 开机自启：Android 通过 `BootReceiver` 实现开机后按配置拉起服务
- 前台服务保活：Android 使用原生前台服务管理 Runtime
- TV/遥控器友好：有明显焦点态和遥控器/键盘导航适配
- 国际化：当前包含中、英、日、韩、德、法、西、葡、俄、阿、印地语、印尼语等多语言资源
- 多主题：内置 6 套视觉主题，覆盖深色与浅色变体

当前版本的核心能力可以概括为：

- 服务管理：启动、停止、状态查看、开机自启
- Runtime 管理：Android 初始化/重置、私有目录落地、版本与路径查看
- Web 管理：内嵌 Dashboard、本机和局域网访问入口、二维码展示
- 配置与日志：编辑 `config.toml`、查看应用日志与 Runtime 日志、导出日志
- 调试能力：本地 `webchat` 通道联调

从当前配置和代码看，这个项目承载的不只是一个后台服务，而是一个本地 AI Runtime 的管理控制台。

## 4. 研发架构总览

当前工程可以概括为 4 层：

```text
Flutter UI
  -> ServiceManager
    -> AndroidCoreServiceAdapter
      -> MethodChannel
        -> ZeroClawService
          -> ZeroClaw Runtime
            -> Health Endpoint / Dashboard / WebChat / Logs
```

- Flutter UI：页面展示与交互
- `ServiceManager`：统一状态与业务协调
- `AndroidCoreServiceAdapter` / `ZeroClawChannel`：Flutter 与原生桥接入口
- Android 宿主层：实际控制 Runtime 启停、配置、探活和日志

Android 侧关键入口主要是 `MainActivity.kt`、`RuntimeMethodChannel.kt`、`ZeroClawService.kt`。

### 4.1 项目整体架构图

```mermaid
flowchart TD
    U[用户] --> FUI[Flutter UI]

    subgraph Flutter层
        FUI --> Pages[Dashboard / Config / Log / WebView / Chat]
        Pages --> SM[ServiceManager]
        SM --> CH[ZeroClawChannel]
        SM --> ACA[AndroidCoreServiceAdapter]
    end

    subgraph Android宿主层
        ACA --> MC[MethodChannel]
        CH --> MC
        MC --> RMC[RuntimeMethodChannel]
        RMC --> HOST[ZeroClawAndroidHost]
        HOST --> ZCS[ZeroClawService]
        BR[BootReceiver] --> ZCS
        MA[MainActivity] --> RMC
    end

    subgraph Runtime层
        ZCS --> RT[ZeroClaw Runtime]
        RT --> DASH[Dashboard Web]
        RT --> HEALTH[/health]
        RT --> WC[webchat]
        RT --> LOGS[Runtime Logs]
        RT --> CFG[config.toml]
    end

    Pages --> DASH
    Pages --> LOGS
    Pages --> CFG
    ChatPage[Chat页] --> WC
```

### 4.2 架构图图片生成 Prompt
如果需要生成正式图片，可直接使用下面的提示词：

```text
请生成一张中文软件架构图，风格专业、清晰、适合研发汇报和产品方案文档，白色背景，扁平化企业架构图风格，线条简洁，颜色克制，分层明确。

主题：ZeroClaw Flutter UI 项目整体架构图

要求分为 4 层，自上而下布局：

第 1 层：用户与 Flutter UI 层
- 用户
- Flutter UI
- 页面模块：Dashboard、Config、Log、WebView、Chat
- ServiceManager
- ZeroClawChannel
- AndroidCoreServiceAdapter

第 2 层：宿主控制层
- Android 宿主：
  - MainActivity
  - MethodChannel
  - RuntimeMethodChannel
  - ZeroClawAndroidHost
  - ZeroClawService
  - BootReceiver

第 3 层：ZeroClaw Runtime 层
- ZeroClaw Runtime
- Dashboard Web
- /health
- webchat
- Runtime Logs
- config.toml

连接关系要求：
- 用户 -> Flutter UI
- Flutter UI -> 页面模块 -> ServiceManager
- ServiceManager -> ZeroClawChannel
- ServiceManager -> AndroidCoreServiceAdapter
- AndroidCoreServiceAdapter 和 ZeroClawChannel 都连接到 MethodChannel
- MethodChannel -> RuntimeMethodChannel -> ZeroClawAndroidHost -> ZeroClawService -> ZeroClaw Runtime
- MainActivity -> RuntimeMethodChannel
- BootReceiver -> ZeroClawService
- ZeroClaw Runtime 向外连接 Dashboard Web、/health、webchat、Runtime Logs、config.toml
- Dashboard/WebView 页面连接 Dashboard Web
- Log 页面连接 Runtime Logs
- Config 页面连接 config.toml
- Chat 页面连接 webchat

视觉要求：
- 用分层容器或泳道表示 3 层
- 每层有中文标题
- 模块用圆角矩形
- 核心链路高亮显示
- 适合放入技术文档，避免花哨风格
- 输出为高分辨率横版架构图
```

## 5. 项目实现说明

关键目录：

- `lib/`：Flutter 主代码
- `android/`：Android 宿主工程
- `docs/`：项目文档
- `tools/`：运行时下载和辅助脚本

关键模块：

- `lib/main.dart`：应用入口、Android 后台服务初始化、Provider 注入
- `lib/src/core/service_manager.dart`：全局状态中枢
- `lib/src/core/zeroclaw_channel.dart`：Android MethodChannel 客户端
- `MainActivity`：注册 MethodChannel，并在恢复时引导管理全部文件权限
- `RuntimeMethodChannel`：暴露 `startService`、`stopService`、`getConfig`、`saveConfig`、`initializeRuntime`、`getDashboardInfo` 等方法
- `ZeroClawService`：实际的 Android Runtime 控制中心

### 5.1 目录与模块

### 5.2 启动链路与运行时序

主链路可以简化为：

1. 初始化 Flutter Binding 和启动追踪
2. Android 初始化后台服务辅助能力
3. 创建并初始化 `ServiceManager`
4. Android 上读取端口、自启动、工作目录和 Runtime 初始化状态
5. 通过 `Provider` 注入应用
6. 用户在 Dashboard 上发起启动、停止或初始化操作

Android 启动服务链路如下：

```text
Dashboard / ServiceManager.start()
  -> AndroidCoreServiceAdapter.startService()
    -> MethodChannel(startService)
      -> RuntimeMethodChannel
        -> ZeroClawAndroidHost.startService()
          -> ZeroClawService.start(...)
            -> Android ForegroundService
              -> ZeroClaw Runtime
```

初始化链路如下：

```text
Dashboard initialize button
  -> ServiceManager.initializeRuntime()
    -> ZeroClawChannel.initializeRuntime()
      -> RuntimeMethodChannel.initializeRuntime()
        -> ZeroClawAndroidHost.initializeRuntime()
          -> ZeroClawService.initializeRuntime()
```

开机自启由 `BootReceiver` 负责，前提是用户已开启自启动且 Runtime 已初始化。

### 5.3 Android Runtime 打包与落地模型

当前模型可以简化理解为：

- Runtime 二进制和种子配置随 APK 打包
- 构建阶段会把 `jniLibs` 和 `.zeroclaw` 种子内容转换为可恢复资产
- 首次初始化时，内容落到 Android 应用私有目录
- 当前真实根目录为 `context.filesDir/zeroclaw`

关键路径：
- `home`：`context.filesDir/zeroclaw`
- `workspace`：`context.filesDir/zeroclaw/.zeroclaw`
- `config`：`context.filesDir/zeroclaw/.zeroclaw/config.toml`
- `web dist`：`context.filesDir/zeroclaw/web/dist`
- `runtime log`：`context.filesDir/zeroclaw/zeroclaw.log`

同时保留了历史路径迁移逻辑，并在启动时注入 `ZEROCLAW_HOME`、`ZEROCLAW_CONFIG`、`ZEROCLAW_TOKEN` 等环境变量。

### 5.4 配置、端口与通信模型

当前配置分两层：

- 宿主级配置：`host`、`port`、`binaryPath`、`arguments`、`publicMode`
- Runtime 原始配置：`config.toml` 文本本身

当前端口语义：

- `42618`：Gateway / Dashboard 默认端口
- `42617`：`webchat` 默认端口

主要通信方式：

- Flutter <-> Android：`MethodChannel`
- App <-> Runtime 状态：轮询 `/health`
- Chat 页 <-> Runtime：HTTP POST 到 `channels_config.webchat`
- Web 管理页 <-> Runtime：WebView 访问 Dashboard URL

### 5.5 页面职责

页面职责可简化为：

- Dashboard：服务控制、状态展示、二维码与访问入口
- Config：宿主参数和 `config.toml` 编辑、主题语言切换
- Log：应用日志和 Runtime 日志查看与导出
- WebView：内嵌 Dashboard
- Chat：本地 `webchat` 通道调试

其中 Chat 更偏研发/集成工具，Config 页当前也承担了较多高级配置能力。

## 6. 项目特征与当前约束

### 6.1 非功能性特征

当前非功能性特征主要包括：

- Android 支持 APK/AAB 打包
- Runtime 可随包交付
- 有服务状态、PID、健康检查和运行日志
- 支持导出日志
- 可查看 config、workspace、home 等路径
- TV/遥控器和键盘焦点适配
- 多语言与多主题
- Android 使用应用私有目录保存 Runtime
- 提供 Runtime token 和必要系统权限声明
- 原始 `config.toml` 可直接编辑，灵活但存在误操作风险

### 6.2 当前实现的已知约束与技术债

当前主要约束有 5 点：

- `ServiceManager` 职责偏重，状态、配置、初始化和日志协调耦合在一起
- `ZeroClawService` 职责偏多，路径、安装、控制、探测、日志都集中在同一处
- `ConfigPage` 同时承担基础设置和原始配置编辑，普通用户使用门槛较高
- 仓库内部分旧文档与当前代码存在漂移，应以本文件为准
- 已移除的设备反馈/遥测能力仍保留部分空接口，尚未彻底清理

## 7. 建议的产品演进方向

### 7.1 产品层
- 把 Chat 页明确标注为“开发者工具”或移到调试入口
- 将 Config 页拆成“基础设置”和“高级配置”
- 为 Runtime 初始化、重置、日志导出加入更完整的用户指引
- 针对 Android 设备场景增加“运行诊断页”

### 7.2 研发层
- 拆分 `ServiceManager`
- 拆分 `ZeroClawService`
- 为 `RuntimeProfile` 扩展多 Runtime 或多部署模式的能力
- 把 `config.toml` 结构化编辑能力做成 schema 驱动，而不是仅原始文本编辑
- 为 Android Runtime 初始化和启动链路补充集成测试

## 8. 结论
当前项目已经不是一个简单的 Flutter 外壳，而是一个围绕 ZeroClaw Runtime 的 Android 管理控制台。其产品核心价值在于“把本地 AI Runtime 的部署、启动、配置、日志、Dashboard 与 Android 宿主控制收敛到一个应用内”。

从工程实现看，当前架构已经形成清晰主链路：

- Flutter 负责体验与统一状态
- Android 原生负责 Runtime 托管与系统能力接入
- ZeroClaw Runtime 负责实际 Agent/Gateway/WebChat/Web Dashboard 能力

从后续演进看，下一阶段最重要的不是继续堆页面，而是：

- 巩固 Android Runtime 模型
- 降低配置与初始化复杂度
- 清理历史文档漂移
- 把状态管理与宿主逻辑做进一步模块化拆分
