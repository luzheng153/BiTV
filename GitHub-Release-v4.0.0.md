# BiTV v4.0.0 更新文档（GitHub main v3.2.6 → 本地 v4.0.0）

> 对比基准：`luzheng153/BiTV` 的 `main` 分支，commit `95ae93d`（2026-12-21，`versionCode 35` / `versionName "3.2.6"`）  
> 本地当前版本：`versionCode 40` / `versionName "4.0.0"`，包名仍为 `com.dsfish.bilitv`  
> 预期完整对比：https://github.com/luzheng153/BiTV/compare/v3.2.6...v4.0.0 （发版打 tag 后生效）

本次更新不是单一功能改动，而是一次较大的架构整理与播放稳定性升级：版本号从 `3.2.6` 升到 `4.0.0`。在保持原有 UI、遥控器操作和播放功能的前提下，拆分了 API、播放器和首页三个巨型类，并补上目标 SDK、R8、预取、缓存优选、网络监听、看门狗、播放统计、字幕/倍速等能力。

---

## 一、版本与构建变更

| 项目 | GitHub main | 本地 v4.0.0 |
|---|---|---|
| versionCode / versionName | `35` / `3.2.6` | `40` / `4.0.0` |
| minSdk | 23 | 23（不变，继续支持 Android 6.0.1 小米盒子4） |
| targetSdk | 23 | 28 |
| release 混淆 | `minifyEnabled false` | `minifyEnabled true` + `shrinkResources true` + `proguard-rules.pro` |
| R8 mapping | 无 | release 构建后自动导出到 `mapping/BiTV-v4.0.0-mapping.txt` |
| 单元测试 | 无 | JUnit 4.13.2；15 个测试类，当前源码共 72 个 `@Test` 用例 |
| release APK 体积 | 约 8.43 MB | 约 2.72 MB |

### 1. targetSdk 提升到 28

- `minSdk` 保持 23，小米盒子4（Android 6.0.1）兼容性不变。
- `targetSdk` 从 23 提升到 28，满足 Android 15 及以上设备的安装要求。
- 已在 Android 6.0.1 小米盒子4 实测；Android 15 真机尚未验证，仅确认安装包满足最低 targetSdk 要求。

### 2. R8 混淆与资源压缩：APK 从 8.43 MB 降到约 2.72 MB

旧版 v3.2.6 的 release 没有开启混淆，代码和资源基本按原样打包；v4.0.0 开启了 R8 与资源压缩，体积变化主要来自构建阶段的裁剪，而不是压缩视频或图片。

**实际体积对比**

| 项目 | v3.2.6（未混淆） | v4.0.0（R8 + 资源压缩） |
|---|---:|---:|
| APK 文件 | 8.43 MB | 约 2.72 MB |
| APK 内总未压缩体积 | 17.90 MB | 4.33 MB |
| DEX 文件数量 | 8 个 | 1 个 |
| DEX 未压缩总大小 | 16.16 MB | 2.75 MB |
| DEX 压缩后总大小 | 6.88 MB | 1.33 MB |
| resources.arsc | 850 KB | 823 KB |

**主要原因**

1. **R8 代码裁剪（tree-shaking）**：移除未被引用的类、方法、字段，尤其是依赖库中只用到少量功能却被整体打进包的部分。
2. **R8 混淆与优化**：类/方法/字段名改成短名，减少常量池和符号表体积；同时做内联、合并、删除无用分支等优化。
3. **DEX 合并**：旧版未混淆时有 8 个 DEX 文件，R8 处理后代码大幅减少，合并成 1 个 `classes.dex`（未压缩约 2.75 MB）。
4. **`shrinkResources true`**：删除没有被代码或布局引用的资源，资源表和资源路径也随之变小。
5. **打包排除项**：`packagingOptions` 排除了 `META-INF/DEPENDENCIES`、`META-INF/LICENSE*`、`META-INF/NOTICE*` 等非运行必需文件。
6. **不涉及视频/图片重压**：APK 里本来没有原生库，主要体积就是 DEX 和资源；体积下降来自代码与资源裁剪，所以安装后加载的 DEX 也更小，对 1GB/2GB 盒子更友好。

**代价与注意事项**

- R8 会改类名和方法名，崩溃堆栈需要用 `mapping/BiTV-v4.0.0-mapping.txt` 还原。
- 通过反射、XML 自定义 View 或依赖注入加载的类必须保留，已新增 `app/proguard-rules.pro` 保留自定义 View（`RatioFrame`、`DanmakuView`、`LoadingCircle`、`PauseWatermark`、`ThinProgressBar`）、ExoPlayer `PlayerView`、Glide 模块等。
- 以后新增反射类或第三方库时，需要同步检查 keep 规则，否则 release 包可能出现 `ClassNotFoundException` 或运行时找不到资源。

### 3. 单元测试

新增 `src/test/java/com/dsfish/bilitv/` 下的纯 JVM 测试，覆盖：

- `WbiTest`：WBI 签名排序、特殊字符过滤、`w_rid` 校验
- `RecommendRulesTest`：推荐过滤、去重、补页
- `HistoryProgressTest`：历史续播与已看完判断
- `CdnRulesTest`：CDN 换源、PCDN 代理、测速地址
- `LiveStreamRulesTest`：直播 HLS/FLV 识别与地址拼接
- `PlaybackSpeedTest`：倍速档位匹配
- `SubtitleTimelineTest`：字幕时间轴查找
- `LiveRetryPolicyTest`：直播重试与退避
- `PlaybackPrefetchCacheTest`：预取缓存命中、过期与清理
- `CdnPreferCacheTest`：CDN 优选缓存 TTL 与清理
- `HomeFeedDedupeTest`：首页信息流去重与补页规则
- `LiveAreaRulesTest`：直播二级分区剥离“全部…”聚合项与重名去重
- `LiveDanmakuCodecTest`：直播弹幕解压与消息解码
- `PlaybackSourceResolverTest`：充电专属拦截、已充电放行与取流参数
- `PlaybackErrorRulesTest`：播放错误分类、解码回退与直播落后窗口识别

> 注：当前源码实际有 15 个测试类、72 个 `@Test` 用例；README / CHANGELOG 中的旧数字尚未同步。

---

## 二、巨型类拆分与架构调整

### 1. API 层拆分：`BiliApi` 2885 行 → 495 行

`BiliApi` 保留为接口门面，具体业务按职责拆到同包类：

| 新增类 | 职责 |
|---|---|
| `BiliRequest` | 请求参数、签名与通用请求封装 |
| `ApiUtils` | 播放量等通用格式化工具 |
| `AccountApi` | 账号、登录态、关注与 UP 主相关接口 |
| `BrowseApi` | 首页推荐、动态、历史、搜索、排行等浏览接口 |
| `VideoApi` | 视频详情、播放地址、字幕轨道与字幕内容 |
| `PgcApi` | 番剧 / 影视详情与取流 |
| `LiveApi` | 直播推荐、关注开播、直播取流与清晰度 |
| `LibraryApi` | 收藏夹与收藏内容 |
| `CdnApi` | CDN 换源、测速与 PCDN 中转 |
| `PlayUrlSupport` | 播放地址解析、清晰度/编码选择等公共逻辑 |
| `RecommendApi` | App / Web / 桌面推荐源与补页去重 |

直播接口进一步拆出 `LiveAreaRules`（二级分区“全部…”聚合项剥离与重名去重）、`LiveParsers`、`LiveStreamResolver`、`LiveDanmakuCodec` 等纯规则类，分区树、地址解析与弹幕解码都可以独立单测。

同时 `Http` 统一了底层网络配置：

- 全局共享 `ConnectionPool(5, 5 分钟)` 和 `DnsCache`，B 站接口、CDN 探测、直播弹幕复用连接池与 DNS 缓存。
- 新增直播弹幕专用 `webSocketClient()`，读超时设为 0，复用统一连接池 / DNS / 线程池。
- 超时时间集中为常量：普通请求 12s / 20s / 12s，CDN 探测 4s，测速 5s。
- 新增 `ActiveCalls` 取消钩子：同步请求绑定 OkHttp `Call.cancel()`，`Async.Job.cancel()` 可以真正取消工作线程上的阻塞请求。
- POST 请求补上 HTTP 状态码检查，避免把错误响应当正常 JSON 解析。

### 2. 播放器拆分：`PlayerActivity` 2885 行 → 411 行

`PlayerActivity` 只保留页面入口、生命周期、控制器装配和事件分发；播放器包从 main 的 6 个类增加到 39 个类，按职责分为：

- **播放会话与引擎**
  - `PlayerSession`：页面会话状态、模式与编码偏好常量。
  - `PlayerPlaybackEngine`：取流、清晰度/解码回退、点播与直播换源重试、起播和续播定位。
  - `PlayerPlaybackBridge`：创建并绑定 ExoPlayer、缓冲参数、播放状态回调、看门狗 Host。
  - `PlayerPlaybackMonitor`：临近片尾预取、直播/点播卡死看门狗。
- **输入与界面控制**
  - `PlayerKeyDispatcher`：遥控器按键分发。
  - `PlayerInputBridge`：遥控器 / 触摸 / 长按快进 Host 与动作。
  - `PlayerOverlayController`：标题、提示、加载圈、暂停水印等画面叠层。
  - `PlayerSettingsController`：播放设置面板（清晰度、解码、画面比例、弹幕、倍速、字幕）。
  - `PlayerSettingsBridge`：设置面板 Host。
  - `PlaylistController`：分 P / 合集 / 相关视频右侧面板。
  - `PlayerDanmakuController`：弹幕加载与开关控制。
- **内容与状态桥**
  - `PlayerContentBridge`：分 P、合集、相关视频切换与画面标题提供。
  - `PlayerStatusBridge`：弹幕、历史记录 Host。
  - `PlayerDiagnostics`：卡顿诊断日志任务。
- **取流、媒体源与预取**
  - `PlaybackSource`：一次取流结果的快照（直链、选轨、清晰度、编码、时长等）。
  - `PlaybackSourceResolver`：后台取流，把 Intent 与清晰度/解码偏好解析成 `PlaybackSource`。
  - `PlaybackMediaSourceFactory`：把取流结果包装成 ExoPlayer `MediaSource`，统一处理直播 HLS/FLV、番剧分轨合并与普通 MP4。
  - `PlaybackPrefetcher`：只预解析下一 P / 下一集 / 相关推荐第一条的播放地址，不预载视频流。
  - `PlaybackPrefetchCache`：预取结果缓存，跨 `PlayerActivity` 存活。
  - `PlayerPrefetchPlanner`：起播后与临近片尾的预取调度。
  - `PlaybackErrorRules`：播放错误分类与恢复策略。
  - `PlaybackErrorRecovery`：点播断流换源、杜比/Hi-Res 音轨回退、HEVC→AVC 与降清晰度回退的具体执行；直播落后窗口单独归类。
  - `LiveRecoveryController`：直播重试、退避、换源与卡死恢复的编排。
  - `LiveRetryPolicy`：直播重试次数与指数退避。
  - `PlayerQuality` / `PlayerViewportController` / `PlayerTimeFormat`：清晰度、画面比例与时间文案。
  - `PlayerSubtitleController`：点播字幕轨道拉取、选择与逐帧显示。

### 3. 首页拆分：`MainActivity` 3249 行 → 428 行

首页经过三轮拆分：先把信息流、焦点导航、各 Tab 菜单和设置面板拆到控制器，再把剩余的 Tab 切换、输入分发、搜索入口、启动逻辑和卡片路由拆出，最后把信息流缓存/去重/查询和菜单焦点链路独立出来。当前结构：

- **列表、焦点与菜单**
  - `HomeFeedLoader`：推荐 / 动态 / 关注等信息流加载、分页、去重与补页。
  - `HomeFocusNavigator`：顶栏、菜单行、列表之间的焦点链路与跨页聚焦。
  - `HomeMenuFocusRouter`：直播 / 排行榜 / 热门 / 搜索二级菜单的遥控器上下左右焦点链路由，只移动焦点、不直接刷新数据。
  - `HomeListController`：网格列表状态、位置记忆与焦点落点。
  - `HomeFeedQuery` / `HomeFeedLoader`：信息流查询参数与加载、分页、补页。
  - `HomeFeedCache` / `HomeFeedDedupe`：信息流缓存与去重/过滤规则。
  - `MenuSelectDispatcher`：菜单按确定键后的页面切换与去抖。
  - `HotController`：热门 / 每周必看。
  - `RankController`：排行榜 21 分类。
  - `SearchController`：搜索分类、排序与当前关键词。
  - `LiveTabController`：直播一级频道与二级分区。
  - `SettingsDialogController`：设置面板与二级面板。
  - `UserHeaderController`：头像、账号菜单与登录态入口。
  - `SubTabStyle`：子 Tab 样式。
- **本轮继续拆出的首页职责**
  - `MainTabController`：Tab 栏点击与焦点样式、当前 Tab 状态、切页时菜单显隐与列表复位、返回层级回退、推荐页双击退出、菜单键循环切 Tab、收藏 Tab 显示/隐藏。
  - `MainInputRouter`：遥控器按键分发、触摸点击跟焦与鼠标滚轮。
  - `MainSearchEntry`：打开搜索输入页、回填关键词、取消搜索后等 `onResume` 恢复焦点。
  - `MainStartup`：异常退出解码自愈、编码偏好读取、外部 Intent 直达视频 / 直播 / 番剧 / UP 主。
  - `CardOpenRouter`：首页卡片跳转（收藏夹、失效视频、UP 主、直播、番剧、普通视频）。

`MainActivity` 当前只保留生命周期、控制器装配和 Host 回调（约 428 行），其中大部分是各控制器之间的薄适配代码。其余 `FavActivity`、`LoginActivity`、`SeasonActivity`、`SpaceActivity`、`CardAdapter` 也同步补充了生命周期保护、请求代际丢弃、空页状态和图片采样处理。

### 4. 工具与基础组件

新增 `BiliApplication`（Glide 缓存上限初始化）、`Diag`（接口/播放错误最近记录）、`PlaybackStats`（本地播放统计）、`CdnPreferCache` / `CdnRules`（CDN 优选与换源规则）、`NetworkMonitor`（网络变化监听）、`PlaybackSpeed`（倍速偏好）、`SubtitleTimeline`（字幕时间轴查找）、`HistoryProgress`（续播判断）、`RecommendRules`（推荐过滤补页）、`LiveStreamRules`（直播流规则）、`ActiveCalls`（阻塞请求取消）等。

---

## 三、播放、网络与体验增强

### 1. ExoPlayer 缓冲参数调整

针对电视端 Wi-Fi 抖动调整 `LoadControl`：

- 点播：最小缓冲 30 秒、最大缓冲 60 秒；起播需 2.5 秒缓冲，卡顿恢复需 6 秒缓冲。
- 直播：最小缓冲 8 秒、最大缓冲 32 秒；起播需 1.5 秒缓冲，卡顿恢复需 3 秒缓冲。
- 目标是比原来的 20s / 50s 更能扛电视网络波动，同时避免在 2GB 内存盒子上占用过多内存。

### 2. 播放地址预取

- 起播后预解析“下一 P / 下一集 / 相关推荐第一条”的播放地址，只取地址与选轨结果，不创建媒体源、不预载视频流。
- 预取结果存入 `PlaybackPrefetchCache`；切集或返回详情页再选下一集时可以直接命中。
- 临近片尾再次刷新预取，减少切集等待。
- 预取任务纳入 `Async.Job` 跟踪，切换视频、退出播放器或页面销毁时可以取消，避免旧结果写回。
- 播放统计里记录预取完成 / 命中 / 失败次数。

### 3. CDN 优选结果缓存

- 新增 `CdnPreferCache`：以候选 URL 的 host 集合为 key，在 TTL 内记住上次探测最快的 CDN 地址，下次取流优先使用。
- 切换 CDN 线路或手动调整设置时清理 CDN 优选结果与已解析的预取地址，保证下次重新探测。
- `CdnApi` 的测速/换源 Job 支持取消，关闭面板或离开页面不会继续占用线程。

### 4. 网络变化监听与重试策略

- 新增 `NetworkMonitor`：使用兼容 API 21 的 `NetworkRequest` 监听网络变化，只在网络可用或切换到另一张网时回调一次，避免 `onLost → onAvailable` 触发重复重载。
- 点播/直播检测到网络恢复后按需重新取流。
- 直播重连使用 `LiveRetryPolicy`：最多重新拉流 3 次，指数退避 `800ms → 1.6s → 3.2s → 6.4s`（封顶 8s）。
- 点播看门狗与直播看门狗分别检测长时间缓冲/画面不更新；重试次数耗尽后给出换清晰度提示，不再无限重试。
- 直播弹幕重连增加防重入、旧连接隔离与 token 获取失败继续重试，避免断线后旧连接的回调影响新连接。

### 5. 播放设置新增倍速与字幕

- **倍速**：播放设置面板新增 `0.75x / 1.0x / 1.25x / 1.5x / 2.0x` 档位，全局记忆；点播生效，直播固定 `1.0x`。
- **字幕**：点播支持 B 站 CC / AI 字幕，可选择“关闭 / 自动 / 指定语言”；直播直接隐藏字幕；拉取失败静默忽略，不影响播放。
- 字幕使用 `SubtitleTimeline` 按时间轴查找当前应显示的字幕，减少逐帧扫描开销。

### 6. 本地播放质量统计与诊断

- 新增 `PlaybackStats`：在设备本地累计播放会话数、首帧时间、卡顿次数/时长、重试次数、直播/点播卡死次数、丢帧数、网络变化次数、预取命中/失败次数、最近清晰度与码率等；不上传服务器。
- 设置 →「缓存 / 诊断 / 关于」可直接查看统计摘要，并支持一键清空播放统计。
- 新增 `Diag`：记录最近一次接口错误、播放错误、最近播放源（类型 / 清晰度 / 编码 / 音轨 / 线路 / CDN / host），不记录 Cookie 和账号信息，方便电视端不接 ADB 时排查。
- 设置页仍保留封面缓存清理入口，并展示 Glide 缓存上限说明。

---

## 四、稳定性与交互修复

本次同时修复了拆分后以及前期评审发现的一批中低优先级问题，主要包括：

- **长按按键防重复**：遥控器长按重复事件增加去重，避免一次长按触发多次切换/跳转。
- **每周必看**：空列表或请求失败时回退到热门视频，并允许重新进入重试。
- **直播弹幕**：重连防重入；旧连接延迟回调不再写入新连接；token 失败后继续按退避重试。
- **弹幕渲染缓存**：`DanmakuView` 增加 epoch 校验，切换视频或重建弹幕时旧缓存不会串到新视频。
- **首页焦点与分页**：修复空页分页状态未复位、菜单/首页焦点时序错乱、焦点回到错误 Tab 等问题。
- **收藏夹空页**：`FavActivity` 空列表状态与重试逻辑补齐。
- **登录后重开依赖登录的 Tab**：登录成功返回首页后，自动刷新此前因未登录无法打开的页面。
- **点播看门狗**：重试耗尽后给出明确提示，不再静默卡住。
- **异步回调生命周期保护**：`Async.go(Activity, Task, Callback)` 在主线程回调前统一检查 `isFinishing()` / `isDestroyed()`；列表、收藏夹、每周必看、直播分区、账号昵称等请求增加序号/代际校验，旧结果直接丢弃。
- **`needReloadOnResume` 语义修正**：从设置页返回播放器时按真实需要重载，避免无意义重新取流。
- **播放诊断生命周期**：`PlayerDiagnostics` 跟随播放页创建与销毁，退出后不再继续写日志/任务。
- **HTTP POST 状态码检查**：非 2xx 响应按错误处理，避免解析异常。
- **预取任务跟踪**：所有预取 Job 统一跟踪并在离开页面时取消，防止回调泄漏。

---

## 五、图片内存与列表稳定性

- 新增 `BiliApplication`，启动时明确设置 Glide 上限：内存缓存 20 MB、Bitmap 池 16 MB、磁盘缓存 80 MB。
- 列表封面统一按 `480×270` 采样并使用 `RGB_565`（覆盖 1080P 四列卡片与动态卡片）；空封面时主动 `Glide.clear`，防止复用错图。
- 首页右上角头像按 `128×128` + `RGB_565` 加载。
- `Async` 增加 Activity 生命周期保护后，全工程 Activity 异步调用统一接入，减少页面销毁后的空指针与内存泄漏风险。

---

## 六、验证情况

- 已完成 API、播放器、首页三轮拆分；2026-12-23 重新执行：

  ```bash
  gradle --no-daemon --max-workers=2 testDebugUnitTest assembleRelease
  ```

  15 个测试类、72 个单元测试全部通过，release 构建通过，release APK 约 2.72 MB（2,857,327 字节），`mapping/BiTV-v4.0.0-mapping.txt` 已重新生成。

- 已在小米盒子4（Android 6.0.1）实机验证：
  - 普通视频：10 个不同视频正常起播、显示画面与弹幕；
  - 直播：5 个不同频道直播间正常起播（AVC/H.264 HLS，含虚拟主播、虚拟歌势、知识分享等区）；
  - 番剧：`小马宝莉友谊魔法特别篇 中文配音` 第 1 话正常播放；
  - 影视：`人生开门红` 正片正常播放，首次起播约 15～20 秒，随后正常显示画面与弹幕；
  - 解码切换：设置改为 `HEVC / H.265 优先` 并保存后，复测 10 个历史视频、番剧、影视及 1 个直播间均可播放；播放设置面板确认 HEVC 已选中，视频 HUD 出现 `1080P · HEVC/H.265 · AAC · 分轨`，未出现花屏、黑屏或解码器初始化失败；
  - 全程无应用 FATAL / PlaybackException / MediaCodec 解码错误。

> 说明：网页端播放器信息接口 `/x/player/v2` 在番剧 / 影视播放期间偶发返回“请求错误”，诊断页会记录一次接口错误，但不影响取流和播放，后续可继续优化 PGC 字幕请求参数。

---

## 七、2026-12-23 追加修复

### 1. 首页 / 直播二级菜单交互统一

- 直播、排行榜、热门、搜索页的二级菜单统一为“焦点移动只移动焦点框，按确定键才切换页面并刷新内容”；顶栏 → 一级菜单 → 二级菜单 → 列表的上下焦点链路由 `HomeMenuFocusRouter` 统一处理，在一级 / 二级菜单按返回回到当前 Tab。
- 直播二级分区由 `LiveAreaRules` 剥离接口自带的“全部…”聚合项并按名称去重，修复“全部 / 全部手游”等重复项。
- 首页信息流继续拆出 `HomeFeedQuery`、`HomeFeedCache`、`HomeFeedDedupe`、`HomeListController`；直播拆出 `LiveParsers`、`LiveStreamResolver`、`LiveDanmakuCodec`；播放错误恢复拆出 `PlaybackErrorRecovery`、`LiveRecoveryController`。
- Tab 列表位置、播放列表翻页位置增加记忆；同类提示文案统一到 `UiTexts`。
- 新增 `HomeFeedDedupeTest`、`LiveAreaRulesTest`、`LiveDanmakuCodecTest`、`PlaybackSourceResolverTest`、`PlaybackErrorRulesTest`，测试总数增至 15 个测试类 / 72 个 `@Test` 用例。

### 2. 充电专属视频支持与提示

- `BiliApi.VideoInfo` 增加 `upowerExclusive` / `upowerPlay` / `upowerPreview`，`VideoApi.videoInfo` 解析 `is_upower_exclusive` / `is_upower_play` / `is_upower_preview`。
- `PlaybackSourceResolver` 在 `upowerExclusive && !upowerPlay` 时抛出 `UpowerExclusiveException`，提前拦截，避免只返回试看 / 空流时一直转圈；已充电解锁（`upowerPlay=true`）照常取流播放完整视频。
- `PlayerPlaybackBridge` 收到充电专属异常后停止加载圈，提示“该视频为充电专属，1.5 秒后自动播放下一条”，1.5 秒后自动跳过；连续超过 3 条停止自动跳过，用户手动切视频时取消待执行的跳过任务。
- 自动跳过时优先切下一 P / 合集下一集，否则选择相关推荐第一条；`PlaylistRelatedController` 在相关推荐为空或失败时明确回调 `null`，避免停在等待状态；预取遇到充电专属不计为预取失败。

### 3. UP 主个人空间投稿分页修复

- `AccountApi.upVideos` 修正总数读取层级：总数位于 `data.page.count`，此前误读 `data.list.count` 导致 `count=0`、`hasMore` 恒为 false，只能看到最新 30 条。
- 接口未返回总数时，按本页返回满 30 条继续翻页。
- 补齐 `dm_img_list` / `dm_img_str` / `dm_img_cover_str` / `dm_img_inter` 等 WBI 校验参数，降低 `-352` / `-412` 风控概率。
- 命中 `-352` / `-412` / `-799` / `412` 风控码时回退到 `/x/series/recArchivesByKeywords`，解析 `data.archives` 与 `data.page.total`，仍可继续分页。

### 4. 诊断与统计修正

- `Diag.recordApiError` 过滤 `Canceled` / `CancellationException` / `InterruptedIOException` 等主动取消，避免把切页取消的请求误记为接口错误。
- `PlaybackStats` 新增原因 `REASON_LIVE_BEHIND = "直播落后窗口"`；`PlaybackErrorRecovery` 遇到 `ERROR_CODE_BEHIND_LIVE_WINDOW` 时单独归类，不再混入普通直播中断。

---

## 八、升级说明

- 版本号：`versionCode 40` / `versionName "4.0.0"`。
- 包名不变，可直接覆盖安装：`adb install -r BiTV-v4.0.0.apk`，登录态、设置、历史记录和收藏数据保留。
- release 包已开启 R8 混淆与资源压缩；排查崩溃时请使用构建生成的 `mapping/BiTV-v4.0.0-mapping.txt` 还原堆栈。
- 本轮未要求上传 GitHub；当前 GitHub `main` 仍为 `3.2.6`。待本地验证确认后再同步源码与版本 tag。