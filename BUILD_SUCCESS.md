# LibreTV Android TV — 构建成功报告

## 构建结果

GitHub Actions 全链路编译**已成功**（run `46157476742`），所有 18 个步骤通过：

| 步骤 | 结果 |
|---|---|
| Rust JNI libs 编译（arm64-v8a + armeabi-v7a） | ✅ |
| JNI libs 校验 | ✅ |
| Kotlin / Compose 编译 | ✅ |
| R8 收缩 + dex + APK 打包 | ✅ |
| 上传 APK artifact | ✅ |

- **构建产物**：`libretv-tv-release`（约 6.77 MB，含两个 ABI 的 so）
- **Actions 页面**：https://github.com/minexxa/libretv/actions/runs/46157476742
- **下载方式**：打开上面的 run 页面 → 页面底部 `Artifacts` → `libretv-tv-release`（需登录 GitHub）

## 本次修复的问题（编译迭代记录）

| 阶段 | 错误 | 修复 |
|---|---|---|
| Rust | `api` 模块重复定义、`Arc<AppState>` 类型不匹配、`get_string` 需可变借用 | 移除重复 import、`Arc::new(st)`、`jstr(&mut JNIEnv)` |
| Gradle CI | `setup-android@v3` 在 Node 24 环境失败 | 改用 runner 预装 SDK + 手动 `sdkmanager` 装 NDK |
| Kotlin | `HistoryItem` 缺 `episodeName` 字段 | 补全字段 + fromJson/toJson |
| Kotlin | R8 会混淆 JNI native 方法 | proguard 加 `-keep class com.mytv.core.Libretv` |
| Kotlin | `HomeScreen` 局部变量 `items` 遮蔽 DSL 函数 | 改名为 `movieList` |
| Kotlin | Media3 1.4.1 的 `DataSpec` 无 `userAgent` / `httpHeaders` 属性 | 统一用 `defaultHeaders` 传 Referer/UA |

## 工程结构

```
libretv-tv/
├── rust/                      # Rust JNI 核心（axum router 进程内分发，无 HTTP/无端口）
│   ├── Cargo.toml             #   crate-type = ["cdylib"]，crate 名 libretv
│   └── src/lib.rs             #   5 个 JNI 导出：init/call/streamOpen/Read/Close
├── app/src/main/
│   ├── java/com/mytv/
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

## 后续可选项

1. 需要正式签名包：在仓库 Secrets 配置 `SIGNING_KEYSTORE_FILE` 等 4 个变量，CI 会自动签名。
2. 想本地构建：需安装 Android SDK/NDK 并设 `ANDROID_HOME`，然后 `cargo ndk` 编 so 到 `jniLibs` 再 `./gradlew assembleRelease`。
3. 功能回填：目前 UI 为精简可用版，可按需增强搜索输入法、EPG 展示、画质选择交互等。
