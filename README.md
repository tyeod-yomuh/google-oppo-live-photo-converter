# Google ↔ OPPO 实况图片转换器（Android）

![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-1.9-7F52FF)
![License](https://img.shields.io/badge/License-MIT-blue)
![Release](https://img.shields.io/github/v/release/tyeod-yomuh/google-oppo-live-photo-converter)

一个把 **任何厂商的动态图片**（iPhone Live Photo / Google / 三星 / 小米 / 华为等）以及 **照片 + 视频** 全部变成 **OPPO 相册可识别的 Live2 实况图片** 的安卓应用，
同时支持 OPPO Live2 反向转回 Google 动态图片。采用 **Material 3 Expressive × Meta 现代设计语言**，完整保留拍摄方向、EXIF 元数据与 Display P3 色彩，全流式低内存处理。

格式逆向与字节布局参考 [Young-Spark/oppo-live-photo-maker](https://github.com/Young-Spark/oppo-live-photo-maker)（MIT 协议），
已在 ColorOS 14+ 真机样本上验证。

---

## 功能

### 1. 双输入模式（主页顶部胶囊切换）

| 模式 | 说明 |
| --- | --- |
| **动态图转换** | iPhone / Google / 三星 / 小米 / 华为等所有厂商动态图 → OPPO Live2（支持反向 → Google 动态图） |
| **照片 + 视频合成** | 选一张封面照片（JPG/HEIC/PNG/WebP）+ 一段视频（MP4/MOV）→ 直接合成 OPPO Live2 实况图 |

### 2. 多种便捷导入方式

- **一键导入**：优先打开 **Google Photos** 选图（可选云端照片），未安装自动回退系统相册（可在设置中切换默认导入来源）
- **文件多选**：支持直接选中 `HEIC + .MOV` 成对导入或从文件管理器读取原图
- **系统分享直达**：在系统相册、Google 相册或文件管理器中点击 **分享 → 实况转换器**（支持单图或 `HEIC + MOV` 多文件）
- **iPhone Live Photo 自动/引导配对**：自动按同名查找 `.MOV`，并在缺失时提供一键补选配对视频；QuickTime `.MOV` 自动无损重封装为标准 MP4（保留旋转与 AAC 音轨）
- **真实方向缩略图预览**：导入后即刻展示摆正后的预览图与格式标签、方向、视频编码信息

### 3. 设置页（主页右上角齿轮）

- **Material 3 Expressive 现代界面**：24dp 超椭圆卡片、胶囊按钮、Tonal 容器与暗色 slate 质感，深浅色全适配
- **液态玻璃效果**：半透明磨砂玻璃质感卡片
- **主题颜色**：Android 12+ 支持 **Material You 壁纸动态取色**，并内置 Google 蓝 / 紫 / 绿 / 粉多套完整色板，即时生效
- **默认导入方式**：自动（Google 相册优先）/ 系统相册 / 文件管理器
- **转换后自动保存到相册**（`Pictures/LivePhotos`，自动避免重复保存）
- **HEVC 兼容性提示**开关
- **一键清理缓存**：实时查看临时工作区占用并一键释放空间
- **Google 相册 Picker API 直连**（可选配置 OAuth Client ID / Secret / API Key）

### 4. 元数据、性能与格式能力

- **完整保留方向与色彩**：
  - JPEG 封面零重压缩透传，支持 **iPhone 大端 (`MM`) / 小端 (`II`) EXIF** 原位追加式注入 `Oplus_8388608`，完整保留 `Orientation`、拍摄时间、GPS、机型与 Display P3 `ICC_PROFILE`
  - 非 JPEG（iPhone HEIC / PNG / WebP）通过 `ImageDecoder` 自动按 `irot`/`EXIF` 摆正并转至 sRGB，同步迁移拍摄时间、GPS 与机型元数据，消除偏色与横竖倒置
- **全厂商识别**：OPPO Live2 / Google Motion Photo（MicroVideo + Container + UltraHDR GainMap）/ 三星（`MotionPhoto_Data` SEF + `SamsungCamera`）/ 小米（`MiCamera`）/ 通用尾插 MP4 / 普通 JPEG / HEIC
- **全流式零 OOM 架构**：大文件直落工作区并按片段流式装配输出，无需将几十 MB 视频全量读入堆内存；跳转 `moov` 盒子精确识别 H.264 / HEVC（兼容 `moov` 在文件末尾的 MOV/MP4）

---

## 工作原理

OPPO 实况图片 = JPEG + 末尾追加 MP4，加上一组 XMP 元数据 + MPF（Multi-Picture Format）APP2 段。

关键 XMP / EXIF / MPF 字段：

- `GCamera:MotionPhoto=1` / `MotionPhotoVersion=1`
- `OpCamera:MotionPhotoOwner=oplus` / `OLivePhotoVersion=2` / `MotionPhotoFeatureFlag=1` / `VideoLength=<视频字节数>`
- `Container:Directory` 包含 Primary JPEG + MotionPhoto MP4 两段
- EXIF `UserComment=Oplus_8388608`（保留原图全部 IFD0 / ExifIFD / GPS 标签）
- MPF `NumberOfImages=1`，`MPImageType=Baseline MP Primary`

核心代码：

| 文件 | 职责 |
| --- | --- |
| `JpegUtil.kt` | JPEG 段扫描（支持递进式多 SOS 与精准 EOI 截断）/ 元数据重写 / 流式拷贝 |
| `ExifUtil.kt` | 端序无关 (`MM`/`II`) 原位追加式 EXIF 补丁与方向读取、紧凑重建兜底 |
| `XmpUtil.kt` | XMP 包构造与解析（兼容属性式/元素式、GainMap/Padding 偏移、时间戳保留） |
| `MpfUtil.kt` | MPF APP2 段构造与解析（支持 `MM`/`II`） |
| `MotionPhotoParser.kt` | 流式多厂商动态图识别、三星 SEF / 小米 / GainMap 解析与 `moov` 编码探测 |
| `MotionPhotoConverter.kt` | 双向重封装与大文件流式组装输出 |
| `CoverTranscoder.kt` | HEIC/非 JPEG 方向自动摆正、Display P3 → sRGB 映射与 EXIF 迁移 |
| `VideoRemuxer.kt` | QuickTime `.MOV` → 标准 MP4 无损重封装（保留旋转与音轨） |
| `WorkspaceStorage.kt` | 流式工作区、SQL 精准 `.MOV` 配对、相册写入与缓存清理 |
| `ThemeHelper.kt` / `UiKit.kt` / `MainViewModel.kt` / `LocalFileProvider.kt` | 原生 Material 3 主题与 API 31+ 动态取色、安全边距、零依赖文件共享与状态持久化 |
| `GoogleAuth.kt` / `GooglePhotosClient.kt` / `GooglePhotosActivity.kt` | Google Photos Picker API OAuth 2.0 PKCE 云端直连流式导入 |

---

## 版本记录

| 版本 | 内容 |
| --- | --- |
| v1.0.0 | 首个可用版：Google ↔ OPPO 双向转换，全本地处理 |
| v1.1.0 | Material Design 3 现代化界面：圆角卡片、动态取色、明暗模式 |
| v1.2.0 | 双输入模式（照片 + 视频合成）+ 设置页 + 液态玻璃 |
| v1.3.0 | Google 相册（云端）Picker API + OAuth PKCE 导入 |
| v1.4.0 | 「用 Google 相册导入」：直接拉起 Google Photos 应用选图 |
| v1.5.0 | iOS 设计语言改造 |
| v2.0.0 | 通用动态图大版本：全厂商支持 + iPhone `.MOV` 配对 + HEIC 转码 |
| v2.1.0 | Fluent Design 设计语言（Windows 11 / WinUI） |
| v2.2.0 | **全面重构与可靠性大版本**：修复 iPhone EXIF 大端/小端方向丢失、Display P3 偏色、HEIC 转码线程崩溃、MPF 偏移、三星 SEF / GainMap / `moov` 在尾部识别、设置页状态与凭据错位等多项漏洞；升级 **Material 3 Expressive × Meta** 胶囊超椭圆设计语言、缩略图预览、系统分享直达与多选；全流式低内存装配 + 缓存自动管理 + R8 Release 瘦身至 ~2.1 MB |
| v2.2.1 | **极致体积优化（`< 0.15 MB`）**：移除 `AppCompat` / `Material Components` / `Lifecycle` / `Core-KTX` 等重型 UI 依赖，重构为纯原生 SDK Material 3 Expressive 控件、`LocalFileProvider`、`FlowRowLayout` 与 Android 12+ 原生 `system_accent1` 动态取色，启用 R8 Full Mode、语言资源裁剪（`zh` / `en`）与包瘦身，保留全部功能并将 Release APK 体积从 `2.1 MB` 极限压缩至 **`141 KB`**（约 `0.14 MB`） |
| v2.2.2 | **超极限体积深度压缩（`< 0.1 MB`）**：零第三方 `implementation` 运行时依赖（替换 `androidx.exifinterface` 为系统原生 `android.media.ExifInterface`），清理 `runCatching` / `Regex` / `Kotlin IO·Sequence·Lambda·Reflection·EmptySet/EmptyList` / `IntRange` 与 `StringsKt` 开销，启用 `-Xlambdas=indy`、`-Xsam-conversions=indy` 及 R8 资源优化裁剪（`enableResourceOptimizations`），100% 保留全部功能并将 Release APK 进一步极限压缩至 **`93.5 KB`**（`95,695 B`，约 `0.09 MB`） |

---

## 构建与测试（命令行）

需要 JDK 17+ 与 Android SDK（platform 34 / build-tools 34）：

```bash
./gradlew testDebugUnitTest lintDebug assembleRelease
# 单元测试：23 个用例全部通过（含 iPhone 大小端 EXIF / Display P3 / 三星 SEF / GainMap / MPF / HEIC irot / 流式输出 / PKCE）
# Release APK 输出：app/build/outputs/apk/release/app-release.apk
```

---

## 许可证

MIT。格式逆向参考了 Google MotionPhoto / GContainer 公开规范与 oppo-live-photo-maker 项目，
未经 OPPO / 欢太 / Oplus 授权，与官方无任何关联。`OpCamera` 等命名空间仅用于格式互操作。
