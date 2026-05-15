# ZeroClaw 改造方案设计

## 1. 改造目标
建议把目标分成三层：

- 短期：保留现有 Flutter UI，接入 ZeroClaw
- 中期：把当前 ZeroClaw 专用实现全部替换为 ZeroClaw
- 长期：沉淀成以 ZeroClaw 为唯一核心的本地 runtime 管理框架

## 2. 主要差异
ZeroClaw 和当前项目的差异主要在这几方面：

- 运行模型不同：ZeroClaw 是双二进制模型，ZeroClaw 更偏单体 runtime/daemon
- 配置模型不同：当前是 `config.toml`，ZeroClaw 是 `config.toml`
- Web 接入不同：ZeroClaw 更强调 pairing / token / auth boundary
- Android 支持不确定：ZeroClaw 不是 Android-first
- 端口和接口语义不同：不能沿用当前写死的 health 和 web 端口

## 3. 设计原则

- 核心无关：UI 和原生层不能再假设只有 ZeroClaw
- 平台内聚：Android 的复杂性不要泄漏到 Flutter
- 配置抽象：不要把配置格式写死在 UI 里
- 先桌面后 Android：先验证模型，再做高风险平台
- 单核收敛：不保留 ZeroClaw 兼容分支，所有实现以 ZeroClaw 为准

## 4. 建议的新架构
建议把当前抽象升级成两级：

```text
Flutter UI
  -> ServiceManager
    -> RuntimeProfile
    -> CoreServiceAdapter
      -> PlatformRuntimeHost
        -> ZeroClaw / ZeroClaw
```

### `RuntimeProfile`
用于描述某个 runtime 的静态能力，例如：

- `id`
- `displayName`
- `configFormat`
- `defaultHealthEndpoint`
- `defaultDashboardEndpoint`
- `requiresPairing`
- `supportsEmbeddedDashboard`
- `startupMode`
- `binaryLayout`

### `CoreServiceAdapter`
保留平台抽象，但接口语义要升级，建议支持：

- `startService(request)`
- `stopService()`
- `getServiceStatus()`
- `checkHealth()`
- `getRuntimeInfo()`
- `getConfigDescriptor()`
- `readConfigText()`
- `writeConfigText()`
- `getDashboardInfo()`

### `PlatformRuntimeHost`
这是各平台真正执行 runtime 的地方：

- Android：Kotlin service + MethodChannel
- Desktop：Dart process host

## 5. 数据模型建议

### `RuntimeLaunchRequest`
建议包含：

- `profileId`
- `host`
- `port`
- `publicMode`
- `workspacePath`
- `extraArgs`
- `envOverrides`

### `DashboardInfo`
建议包含：

- `url`
- `supportsEmbeddedWebView`
- `requiresAuth`
- `authMode`
- `token`
- `headers`

### `ConfigDescriptor`
建议包含：

- `path`
- `format`
- `editableAsText`
- `editableStructurally`
- `schemaVersion`

## 6. Flutter 层改造

### `ServiceManager`
保留状态中枢角色，但要移除对 ZeroClaw 的默认假设：

- 不再默认把 host/port/health 写死
- 不再默认配置文件一定是 JSON
- dashboard URL、health endpoint、config descriptor 都应由 adapter/profile 提供

### `ZeroClawChannel`
建议改名为通用 channel，例如：

- `NativeRuntimeChannel`
- 或 `AndroidRuntimeChannel`

### `CoreServiceAdapter`
接口需要扩展，让配置和 dashboard 能力也成为一等公民。

## 7. Desktop 改造方案
建议新增独立实现：

- `ZeroClawDesktopAdapter`

不要把 `ZeroClaw` 逻辑塞进现有 `DesktopCoreServiceAdapter` 的大量分支里。更好的方式是先抽一个公共基类，把公共流程放进去：

- 启进程
- 读日志
- 清端口
- 找路径
- 处理 stdout/stderr

runtime-specific 逻辑单独放在各自 adapter 中。

## 8. Android 改造方案
Android 不建议直接在现有 `ZeroClawService` 上堆分支。  
更稳的方式是新增通用 runtime 宿主结构。

推荐两种方案里选更稳的一个：

- 方案 A：一个通用 AndroidService，按 profile 启动不同 runtime
- 方案 B：保留统一桥接层，但每个 runtime 有独立 host

建议选 **方案 B**，因为 Android 端已经足够复杂，按 runtime 分开更清晰。

可参考结构：

```text
MainActivity
  -> RuntimeMethodChannel
    -> RuntimeRegistry
      -> ZeroClawAndroidHost
      -> ZeroClawAndroidHost
```

## 8.1 二进制文件诉求
ZeroClaw 如果是 Rust 原生程序，Android 侧应该按“可执行二进制”而不是“`.so` 共享库”来设计。  
当前前提是：**Android 上可执行的二进制文件已经存在，并且可以稳定本地运行**，因此改造方案重点不在“生成 binary”，而在“打包、分发、解压、校验和执行”。

### 推荐的二进制形态

- Desktop: 直接使用平台可执行文件
- Android: 使用按 ABI 区分的原生可执行文件，例如 `zeroclaw`

### 推荐的 Android 分发路径

1. 将已有的对应 ABI 可执行文件纳入 APK 打包流程
2. 随 APK 打包进 `jniLibs/` 或 `assets/`
3. 首次启动时解压到应用私有目录
4. `chmod +x`
5. 使用 `ProcessBuilder` 直接执行

### 设计约束

- 不建议把 Rust 可执行文件硬伪装成 `.so` 作为长期方案
- 现有 `ZeroClaw` 的 `.so` 方案只作为历史实现参考，不作为 ZeroClaw 主路径
- ZeroClaw 的设计应以“原生可执行文件”作为主路径

## 9. ZeroClaw 接入策略

### Desktop 优先
这是最值得优先做的第一步：

- 新增 `ZeroClawDesktopAdapter`
- 适配 `zeroclaw version`
- 适配启动命令
- 适配 `config.toml`
- 适配 dashboard/health 的实际语义

这样可以最快验证 UI 和抽象是否合理。

### Android 稳定本地运行
Android 这里不再是后置验证项，因为当前前提已经是：**本地运行可稳定使用**。  
因此 Android 迁移重点转为：

- 保持本地 runtime 稳定
- 去除 ZeroClaw 专用命名和流程
- 让宿主层收敛到 ZeroClaw-only

### 二进制落地优先级
如果你的实际目标是“Android 也要本地跑 ZeroClaw，且已经稳定使用”，那么二进制落地方案的优先级仍然要高于 UI 适配：

- 维持已有 Rust 可执行文件的稳定启动
- 确保配置、日志、health、web dashboard 持续可用
- 最后再谈页面和体验优化

## 8.2 Android 已有 binary 的接入方案
既然 Android 侧已经存在可执行二进制，那么 ZeroClaw 迁移时的关键不再是“如何产出 binary”，而是“如何把 binary 纳入 APK，并在运行时稳定执行”。

### 推荐落点

建议把已有的可执行文件纳入以下两类落点之一：

- `jniLibs/<abi>/zeroclaw`
- `assets/bin/<abi>/zeroclaw`

两者都可以用，区别在于：

- `jniLibs` 更贴近当前项目的历史打包方式，便于沿用 `nativeLibraryDir` 查找逻辑
- `assets` 更符合“资源包”语义，但需要额外的解压逻辑

如果目标是尽量少改当前 Android 宿主，优先继续走 `jniLibs` 路线；如果目标是彻底摆脱历史 `.so` 包装方式，则优先走 `assets` 路线。

### 推荐目录结构

建议最终在 APK 内形成类似结构：

```text
app/src/main/
  jniLibs/
    arm64-v8a/
      zeroclaw
    armeabi-v7a/
      zeroclaw
```

如果当前二进制已经以别的名字存在，也可以先保留原文件名，但在架构上建议统一为 `zeroclaw`，避免继续沿用 `zeroclaw` 命名。

### 运行时落点

APK 内的 binary 不建议直接执行，推荐在首次启动时复制到应用私有目录，例如：

- `/data/data/<package>/files/zeroclaw/zeroclaw`

这样做的原因是：

- APK 内资源路径不稳定，不适合直接执行
- 私有目录可控，便于设置权限和做版本替换
- 后续升级时可以先删旧文件，再原子替换新文件

### 启动流程

Android 启动 ZeroClaw 的推荐流程如下：

1. `MainActivity` 或 `MethodChannel` 收到启动请求
2. 检查本地私有目录中是否已有可执行 binary
3. 若没有，则从 APK 的 `jniLibs` 或 `assets` 中解压/复制
4. 对落地文件执行 `chmod +x`
5. 组装运行环境变量和启动参数
6. 使用 `ProcessBuilder` 直接执行
7. 启动日志线程并监听 stdout/stderr
8. 进程退出后根据退出码决定是否重启

### 现有 `ZeroClawService` 需要改的点

当前 `ZeroClawService.kt` 里有几处必须替换：

- `GATEWAY_BINARY_NAME` / `WEB_BINARY_NAME`
  - ZeroClaw 不应继续按双 binary 模型硬编码
- `buildEnvironment()`
  - 需要改成 ZeroClaw 自己的环境变量命名和目录约定
- `ensureOnboarded()`
  - 如果 ZeroClaw 有自己的初始化命令，需要替换掉 ZeroClaw 的 `onboard`
- `runWebService()`
  - 如果 ZeroClaw 是单 binary 或不同的 daemon/web 模式，这里要重写
- `HealthChecker`
  - 不能继续写死 `127.0.0.1:18790/health`

### 现有 `ZeroClawMethodChannel` 需要改的点

当前原生桥接层应从“ZeroClaw 专用 API”转成“ZeroClaw runtime API”。建议调整为：

- `startService`
- `stopService`
- `getServiceStatus`
- `checkHealth`
- `getConfig`
- `saveConfig`
- `getCoreVersion`
- `getWorkspacePath`
- `getDashboardInfo`
- `getRuntimeProfile`

而下面这些 ZeroClaw 专属语义应逐步移除：

- `getRuntimeToken`
- `publicMode` 的 ZeroClaw 旧语义
- 直接操作 `channels.pico` 的配置逻辑

### 资源更新策略

既然 binary 已经存在，升级时建议把资源更新做成明确流程：

1. 新版本 APK 带上新 binary
2. App 启动时检查 binary 版本号或 hash
3. 若有更新，则覆盖私有目录中的旧 binary
4. 先验证可执行权限，再启动 runtime

这样可以避免“APK 已更新，但旧 binary 还在私有目录里被继续使用”的问题。

### 校验建议

至少做两类校验：

- 文件存在性校验：确认 binary 已正确落地
- 可执行性校验：确认文件有执行权限且能启动

如果需要更稳，还可以加：

- hash 校验
- 版本号校验
- 启动后 health 校验

### 结论

对 ZeroClaw 来说，Android 的 binary 接入重点不是“是否能编译成某种特殊格式”，而是“已有可执行文件如何被 APK 承载并在运行时稳定执行”。  
当前最合理的方案是：**APK 内打包已有 binary，首次启动解压到私有目录，`chmod +x` 后通过 `ProcessBuilder` 启动**。

## 10. 配置页改造
当前配置页默认只理解 `config.toml`。  
迁移到 ZeroClaw 后，建议分两层：

- 第一层：纯文本编辑器，支持 JSON/TOML
- 第二层：再做 ZeroClaw 专属结构化表单

## 11. WebView 改造
当前 WebView 默认把本地控制台当作一个固定 URL。  
ZeroClaw 下建议引入 `DashboardInfo`：

- 如果允许内嵌，就嵌入 WebView
- 如果需要 token/cookie/header，就按能力注入
- 如果不适合内嵌，就跳外部浏览器或给出引导

## 11.1 UI 扩展模块
在 ZeroClaw-only 的 UI 方案里，除了基础的运行态、配置、控制台和日志之外，还建议预留以下展示型模块。  
这些模块当前可以先只做 UI 展示，不接真实功能实现，目的是先把产品形态和信息架构定下来。

### 11.1.1 性能检测
建议新增一个“性能检测”入口，用于展示运行时的性能信息和检测结果。当前阶段可先只做展示，不接真实监测逻辑。

建议展示内容：

- CPU 占用
- 内存占用
- 启动耗时
- 当前运行时延迟
- 最近一次健康检查结果

建议交互形态：

- Dashboard 内新增卡片入口
- 单独性能页，展示概览和趋势图占位
- 先以静态 mock 数据或空状态呈现

### 11.1.2 定时任务管理
建议新增“定时任务管理”入口，用于展示 ZeroClaw 相关的定时任务、自动执行任务或计划操作。当前阶段只展示 UI，不实现调度逻辑。

建议展示内容：

- 任务名称
- 任务状态
- 下次执行时间
- 最近执行结果
- 任务类型

建议交互形态：

- 列表页
- 任务详情抽屉或详情页
- 新建任务按钮可以先保留，但只展示表单不提交

### 11.1.3 Skill 管理
建议新增“Skill 管理”入口，用于展示可用 skill、已安装 skill、推荐 skill 等内容。当前阶段先做展示层，不接真实安装和调用逻辑。

建议展示内容：

- skill 名称
- skill 描述
- skill 状态
- 版本信息
- 来源信息

建议交互形态：

- 卡片列表
- 详情页
- 搜索框和筛选器可以先保留

### 11.1.4 Node 展示
建议新增“Node 展示”入口，用于展示当前运行环境中的 node、节点状态或节点角色信息。当前阶段只做 UI 展示，不接真实节点发现逻辑。

建议展示内容：

- node 名称
- node 类型
- 在线状态
- 角色
- 最近心跳

建议交互形态：

- 表格页或卡片页
- 支持点击查看详情
- 支持空状态和 mock 数据展示

### 11.1.5 在线对话
建议在 UI 中提供一个“在线对话”入口，形式可以是独立对话框或对话页。当前阶段先做对话 UI 展示，不接真实对话能力。

建议展示形态：

- 右下角浮动按钮或顶部入口
- 对话弹窗
- 对话历史列表
- 输入框和发送按钮

建议展示内容：

- 用户消息气泡
- 系统回复气泡
- 时间戳
- 当前会话状态

建议交互约束：

- 发送按钮可以保留，但先不接后端
- 可以支持本地 mock 回复，或直接显示“功能开发中”
- 不要让对话 UI 侵入主控制流，避免影响运行控制台

### 11.1.6 UI 分层建议
这些新模块建议不要塞进 Dashboard 主区块里，而是作为独立一级页面或二级入口挂在侧边导航/底部导航中。

推荐顺序：

1. `Overview`
2. `Runtime`
3. `Console`
4. `Logs`
5. `Performance`
6. `Tasks`
7. `Skills`
8. `Nodes`
9. `Chat`

这样做的好处是：

- 主控制台不被复杂功能淹没
- 新模块可以先用展示型 UI 落地
- 后续功能实现时只需要补数据源，不需要重做页面结构

### 11.1.7 当前阶段的实现边界
这些模块在第一阶段只做以下内容：

- 页面和入口
- 空状态
- mock 数据展示
- 基础导航

暂不实现：

- 性能采集
- 任务调度
- skill 安装/调用
- node 发现/同步
- 真正的在线对话后端

### 11.1.8 与 ZeroClaw 的关系
这些模块不要求一开始就和 ZeroClaw 深度耦合，但 UI 上应预留与 runtime 绑定的位置。  
也就是说，后续如果 ZeroClaw 暴露了相关能力，这些页面可以直接接入；如果暂时没有，也不会阻塞 UI 的搭建。

## 12. 日志和健康检查
健康检查不要再写死：

- host
- port
- path

都应由 runtime profile 或 adapter 提供。  
日志层也建议区分：

- process log
- runtime log

## 13. 分阶段实施计划

### 阶段 1：去 ZeroClaw 硬编码
目标是把项目从 ZeroClaw 专用壳，变成可插拔 runtime 框架。

要做的事：

- 引入 `RuntimeProfile`
- 扩展 `CoreServiceAdapter`
- 把 host/port/health/config/dashboard 抽出去
- 保持 ZeroClaw 功能不回归

### 阶段 2：接入 ZeroClaw Desktop
目标是先让桌面版跑通 ZeroClaw。

要做的事：

- 新增 `ZeroClawDesktopAdapter`
- 适配启动与版本读取
- 适配 TOML 配置
- 适配 dashboard 和 health

### 阶段 3：Android 本地 ZeroClaw Runtime
Android 本地 ZeroClaw runtime 已经存在，当前阶段的重点是规范化和稳定化。

要做的事：

- 固化 Android Rust binary 分发方式
- 收敛为 `ZeroClawAndroidHost`
- 重写/清理前台服务和启动逻辑中的 ZeroClaw 残留
- 验证稳定性、权限和升级流程在重构后不退化

### 不做 ZeroClaw 兼容的额外约束

- 不新增 ZeroClaw 的回退逻辑
- 不保留双核心切换入口
- 不再引入 ZeroClaw 命名的新接口、新类和新配置
- 迁移完成后删除 ZeroClaw 专用代码和资源

### Android 稳定性验收标准

既然 Android 本地运行已经可稳定使用，迁移完成后至少要满足以下稳定性标准：

- 冷启动后 binary 可稳定拉起，不依赖人工干预
- 服务异常退出后可按策略自动恢复
- 配置保存后立即生效，重启后状态可恢复
- WebView / dashboard 在本地模式下可持续访问
- 日志输出可持续读取，不出现阻塞或丢失主链路
- 权限、存储、前台服务在主流 Android 版本上行为一致

### Android 宿主层改造重点

Android 既然已经能稳定本地跑 ZeroClaw，那么宿主层改造的目标不是“先把它跑起来”，而是：

- 去掉 ZeroClaw 命名
- 去掉 ZeroClaw 专属启动/配置语义
- 保持现有稳定启动链路不回退
- 将启动、健康检查、日志、配置、dashboard 全部收敛到 ZeroClaw 语义

## 14. 主要风险

- Android 本地执行 ZeroClaw 的工程化风险最大
- Dashboard 认证机制可能让 WebView 接入变复杂
- 配置语义和现有 UI 差异较大
- 迁移过程中若未彻底清理 ZeroClaw 语义，容易出现“运行时稳定但代码层双轨”的维护风险

## 15. 推荐决策
最稳的路线是：

1. 先抽象 runtime
2. 先接桌面 ZeroClaw
3. Android 直接按本地稳定运行方案收敛
4. 不保留 ZeroClaw 兼容层，直接完成 ZeroClaw-only 迁移

如果明确选择只做 ZeroClaw，则所有新代码和重构都应按单核路线推进，不保留 ZeroClaw 兼容层。

## 16. 一句话总结
迁移到 ZeroClaw 的关键，不在 Flutter UI，而在把当前 ZeroClaw 专用宿主改造成可插拔 runtime 框架。  
如果不做 ZeroClaw 兼容，且 Android 本地运行已经稳定，最稳的方式是 **先抽象、再桌面、后 Android 收敛；最终只保留 ZeroClaw 一条主线**。
