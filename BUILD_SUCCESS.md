# LibreTV Android TV — 构建成功报告

## 构建结果

GitHub Actions 全链路编译**已成功**（最近一次 run `46200326705`，对应「源管理三 Tab + 首页热榜网格」改造），所有步骤通过：

| 步骤 | 结果 |
|---|---|
| Rust JNI libs 编译（arm64-v8a + armeabi-v7a） | ✅ |
| JNI libs 校验 | ✅ |
| Kotlin / Compose 编译 | ✅ |
| R8 收缩 + dex + APK 打包 | ✅ |
| 上传 APK artifact | ✅ |

- **构建产物**：`libretv-tv-release`（约 6.93 MB，含两个 ABI 的 so）
- **Actions 页面**：https://github.com/minexxa/libretv/actions/runs/46200326705
- **下载方式**：打开上面的 run 页面 → 页面底部 `Artifacts` → `libretv-tv-release`（需登录 GitHub）

## 搜索结果页 / 播放页（本次改造）

| 页面 | 改造前 | 改造后 |
|---|---|---|
| 搜索结果 | 嵌在搜索页底部的小列表，与键盘挤在一屏 | 搜索出结果后进入**全屏 4 列卡片网格**（海报/标题/年份/类型/源），焦点导航，OK 进详情，返回键回键盘改词 |
| 播放页 | 仅标题 + 进度文字 + 一行提示 | 新增**可视化进度条**、「第 X / Y 集」、上下键**切集**、控制条 5 秒自动隐藏；详情页播放时把整季剧集传入播放器，切集同步更新历史 |

遥控器按键：
- 搜索结果页：方向键选片 · OK 详情 · 返回键修改关键词
- 播放页：OK 暂停/播放 · 左右快退快进 10s · 上下切集（多集时）· 返回退出

## 播放页三项增强（最新改造）

| 功能 | 说明 |
|---|---|
| 剧集侧栏 | 按**菜单键**（KEYCODE_MENU）唤起/收起右侧剧集列表；侧栏内上下选集、OK 播放、左键收起。侧栏随播放区左右分屏，控制条自动收窄 |
| 画质角标 | 按 `source + vodId` 异步调用 Rust `quality` 接口探测整片最高分辨率，控制条标题旁与侧栏标题处显示 `1080P/720P/480P/标清` 角标（影片级，非逐集） |
| 续播提示 | 历史页续播时带上已存 `position`；播放器就绪后自动 seek，顶部弹出「已从 XX:XX 继续播放」4 秒后消失；播放中每推进 5 秒把进度写回 Rust SQLite，退出/切集时立即落盘 |

> 说明：画质探测是整片级（Rust `quality` 接口按 source+vodId 取前几集最高分辨率），因此角标代表整部片而非单集；探测失败不影响播放。续播位置按「一部剧一条历史」记录，取最近一次播放集与进度。

## 源管理 / 首页（对齐原版改造，最新）

| 模块 | 改造前 | 改造后 |
|---|---|---|
| 源管理 | 只有一个「导入订阅链接」入口，点播/直播混在一起 | **三个 Tab**：点播源 / 直播源 / 订阅导入。点播源与直播源可**逐个添加（名称+URL）、编辑、删除、启用/停用、测活**，另有批量测活；订阅 Tab 保留批量导入。配置持久化到 Rust SQLite `settings` |
| 源启用状态 | 无 | `SourceConfig` 加 `enabled` 字段（兼容旧数据）；停用源不参与搜索/直播/推荐/详情，但仍在源管理中可见可改 |
| 首页 | 单行横向豆瓣卡片 | 原版样式：**6 个热榜 chip**（电影周榜/国产剧周榜/海外剧周榜/国内综艺/海外综艺/百度热播剧）+ **4 列多行网格**卡片，带评分角标，数据来自 Rust `hotList`（60s API，缓存 1 小时） |

源管理遥控器：左右切 Tab · 上下选源 · OK 打开操作菜单（测活/编辑/启用停用/删除）· 返回退出。添加/编辑面板支持外接鼠标或手机输入法输入 URL。

## 本次修复的问题（编译迭代记录）

| 阶段 | 错误 | 修复 |
|---|---|---|
| Rust | `api` 模块重复定义、`Arc<AppState>` 类型不匹配、`get_string` 需可变借用 | 移除重复 import、`Arc::new(st)`、`jstr(&mut JNIEnv)` |
| Gradle CI | `setup-android@v3` 在 Node 24 环境失败 | 改用 runner 预装 SDK + 手动 `sdkmanager` 装 NDK |
| Kotlin | `HistoryItem` 缺 `episodeName` 字段 | 补全字段 + fromJson/toJson |
| Kotlin | R8 会混淆 JNI native 方法 | proguard 加 `-keep class com.libretv.tv.core.Libretv` |
| Kotlin | `HomeScreen` 局部变量 `items` 遮蔽 DSL 函数 | 改名为 `movieList` |
| Kotlin | Media3 1.4.1 的 `DataSpec` 无 `userAgent` / `httpHeaders` 属性 | 统一用 `defaultHeaders` 传 Referer/UA |

## 工程结构

```
libretv-tv/
├── rust/                      # Rust JNI 核心（axum router 进程内分发，无 HTTP/无端口）
│   ├── Cargo.toml             #   crate-type = ["cdylib"]，crate 名 libretv
│   └── src/lib.rs             #   5 个 JNI 导出：init/call/streamOpen/Read/Close
├── app/src/main/
│   ├── java/com/libretv/tv/
│   │   ├── core/Libretv.kt    #   JNI 桥接
│   │   ├── data/              #   model + Repository（全功能）
│   │   ├── player/            #   JniDataSource + PlayerViewModel
│   │   └── ui/                #   6 个 TV 页面 + 播放器
│   └── jniLibs/               #   CI 交叉编译后注入的 so（本地为空属正常）
└── .github/workflows/build.yml
```

## 设计要点

- **无 HTTP / 无端口**：业务调用走 `oneshot` 直接把请求喂给 axum router，16 个 handler 零改造复用。
- **视频流**：ExoPlayer 的 `JniDataSource` 逐块读 Rust 的 reqwest 流，覆盖 HLS 分片与直播流。
- **无登录 / 无鉴权**：`ensure_login` 已改为无条件放行。
- **数据持久化**：继续用 Rust 侧 SQLite（`context.filesDir`）。
- **自用侧载**：AGPL-3.0，未做商店上架合规。

## 如何导入视频源

首页顶部导航 → **源管理**，有三个 Tab：

**方式一：单个添加（点播源 / 直播源 Tab）**
1. 左右切到「点播源」或「直播源」Tab。
2. 下移到列表末尾的 `＋ 添加点播 API…` / `＋ 添加直播源…`，按 OK 打开表单。
3. 填写「名称 + 接口地址」（直播源还可填 EPG 地址，点播源可填详情页地址）。TV 输入不便可接鼠标或用手机输入法/剪贴板。
4. 点「保存」。之后在列表中选中该源按 OK → 可测活 / 编辑 / 启用停用 / 删除。

**方式二：订阅批量导入（订阅导入 Tab）**
1. 切到「订阅导入」Tab → 打开订阅导入面板。
2. 填入订阅地址（LibreTV `{sources:[...]}` / TVBox `{urls:[...]}` / 接口目录 JSON），点「解析订阅」。
   - TV 输入不便时，可连接鼠标或开启输入法/剪贴板粘贴。
3. 引擎会拉取订阅、逐个校验地址（点播源拒绝非公网），解析成功后点「确认导入」，按 URL 去重合并。

两种方式的配置都写入 Rust SQLite 的 `settings` 分区，重启后仍生效（启动时优先读已保存源，为空才回退内置默认）。**停用的源仍在列表可见，但不会参与搜索/直播/推荐。**

**源管理页按键**：上下选择 · OK 测活 · 左键删除选中源 · 返回退出。
订阅地址本身只是"源的清单"，真正播放时由引擎直连各采集站，不经过任何中间服务器。

## 后续可选项

1. 需要正式签名包：在仓库 Secrets 配置 `SIGNING_KEYSTORE_FILE` 等 4 个变量，CI 会自动签名。
2. 想本地构建：需安装 Android SDK/NDK 并设 `ANDROID_HOME`，然后 `cargo ndk` 编 so 到 `jniLibs` 再 `./gradlew assembleRelease`。
3. 功能回填：目前 UI 为精简可用版，可按需增强搜索输入法、EPG 展示、画质选择交互等。
