# One UI Home Tweaks

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · 简体中文 · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

一款面向三星 One UI 主屏幕的 Vector / LSPosed 定制模块，支持自定义主屏与应用抽屉文字颜色、最近任务、动态壁纸联动、音量面板配色以及快捷面板尺寸。

最新的已签名正式版 APK 可通过 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 或 [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest) 获取。

安装需要运行 Android 15（API 35）及以上的 64 位（`arm64-v8a`）Galaxy 设备。在兼容的 Android 15 / 16 设备上可使用主屏解锁动画、动态壁纸翻页通知与时钟左侧日期（Android 16 另支持解锁壁纸动画）；其余完整功能面向 Android 17 及以上。

主屏应用名称与底部搜索栏可按文字周围背景明暗自动选择黑色或白色（同一页面明暗区域互不影响），不修改状态栏颜色。自 0.21.52 起，玻璃效果已独立迁移至 [Galaxy Glass Tools](https://github.com/OneUI-Mods/GalaxyGlassTools)。在 Android 17+ 设备上还支持 **操作时优先 120 Hz**、应用启动/关闭/手势返回/最近任务实时卡片动画轻量化以及空闲缓存释放和低内存保活（初期改进详见 [0.21.235 发布说明](releases/0.21.235.md)）。

## 设置导航

重新设计的 Material 3 设置界面保留全部原有功能并划分为 4 个标签页：

| 标签页 | 可设置内容 |
|---|---|
| 主屏幕 | **标签配色与壁纸** 预览、**动画与行为**（返回文件夹、回主屏去模糊、解锁动画）、**最近任务**（实时渲染与焦点通知）、**DIY Home**（对齐保存与诊断）、**内存与缓存**（最近任务缩略图保留数量 2–20，默认 5） |
| 显示 | **快捷面板布局** 与打开 Galaxy Glass Tools、**System UI**（音量面板配色、日期位置、操作时 120 Hz）、**壁纸与样式** 动态壁纸预览 |
| 状态 | 查看各目标进程状态与 root 权限 |
| 设置 | 应用主题、**Material You**、语言切换、重启/更新目标、重置崩溃保护、许可证与帮助 |

## 支持语言

应用界面支持以下 **10 种语言**：

- English (`en`)、日本語 (`ja`)、한국어 (`ko`)、简体中文 (`zh-CN`)、繁體中文 (`zh-TW`)、Русский (`ru`)、Português (Brasil) (`pt-BR`)、Bahasa Indonesia (`id`)、Türkçe (`tr`)、Español (`es`)

默认跟随系统语言，可通过应用内 **设置 → 语言** 选择器，或在 Android 13+ **设置 → 应用 → One UI Home Tweaks → 语言** 单独切换。

## 主要功能

| 功能 | 说明 |
|---|---|
| 主屏名称与搜索栏 / 抽屉名称 | 按位置局部自动 / 壁纸整体色自动 / 黑 / 白 / One UI 默认；抽屉支持原生自动、黑或白 |
| 防止邻近图标消失 / 回主屏去模糊 | 修复 Home Up 返回动画误隐藏图标（默认开启）；回主屏时仅保留壁纸模糊、关闭图标/小组件模糊（默认关闭） |
| 最近任务实时渲染与焦点通知 | Android 17 手势下实时显示最后一个应用（实验性，默认关闭）；焦点通知支持默认/通知/抑制（抑制需配合 MultiStar，无需逐个游戏勾选作用域） |
| 隐藏即圈即搜 / 隐藏手势条 | 仅隐藏专用搜索任务（默认开启）；仅在手势导航下隐藏最近任务底条 |
| DIY Home 图标对齐与保护 | 保持小组件/贴纸自由摆放的同时将应用和文件夹对齐至网格，支持保存布局、防小组件重叠与旋转保护/诊断日志 |
| 文件夹返回与动态壁纸联动 | 可选上滑返回原文件夹；向动态壁纸通知页码（含 Home Up 自由模式）、“壁纸与样式”实时预览、MultiplePictureWallpaper 竖屏锁定 |
| 快捷面板 / 音量面板 / 状态栏日期 | Android 16 风格共享背景与亮度/音量条、按钮尺寸 25–200% 调节；音量面板主题（含 Sound Assistant）；将已有日期移至时钟左侧 |

## 环境要求与安装

- Android 15（`minSdk 35`）及以上 `arm64-v8a` 三星 Galaxy（`targetSdk 37`，全功能需 Android 17 / One UI 9+）。
- 支持 modern libxposed API 102 的 Xposed 环境（如 Vector，不支持 legacy API 82）。
- 应用内重载进程与重置崩溃保护需要已有 root 环境。从旧版 One UI Live Colors 迁移请参阅 [迁移指南（日语）](package-migration.md)。

1. 从 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 或 [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest) 安装已签名的正式版 APK。
2. 在 Vector 中启用本模块并按需勾选目标：
   - **One UI 主屏幕** (`com.sec.android.app.launcher`)：解锁动画、去模糊、120 Hz（主屏）、文字颜色、翻页通知、DIY Home、最近任务实时显示与隐藏手势条
   - **System UI** (`com.android.systemui`)：快捷面板、音量面板、时钟左侧日期、120 Hz（通知栏）
   - **壁纸与样式** (`com.samsung.android.app.dressroom`)：动态壁纸预览
   - **MultiplePictureWallpaper** (`jp.kamesan.android.multiple_picture_wallpaper_2`)：竖屏锁定与旋转修正（可选）
   - **Android 系统** (`system`)：最近任务焦点通知、主屏/最近任务内存保活与缩略图上限（详见 [设计与约束（日语）](recents-focus.md)）
3. 通过 **设置 → 重启或更新目标** 重载进程，并在 **状态** 中确认已生效。

正式版 APK 通过限定 `arm64-v8a`、R8 代码与资源缩减、DexKit 按功能拆分配置以及 `localeFilters`（仅保留 10 种语言）减小体积与内存占用。开发者动画倍率、按应用音频播放与原生应用列表加速已由 [Galaxy Settings Tools](https://github.com/OneUI-Mods/GalaxySettingsTools) 负责。

## 故障排查与许可证

若目标启动连续崩溃，`CrashGuard` 与 `SystemServerCrashGuard` 会自动暂停该目标的 Hook（不计入后台 ANR），并在版本更新后自动重置，也可在 **设置 → 崩溃保护 → 重置崩溃保护** 手动解除。问题反馈请提交至 [Issues](https://github.com/OneUI-Mods/OneUIHomeTweaks/issues)。

本应用原创代码基于 [MIT License](../LICENSE) 开源，第三方库许可详见 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) 及应用内 **设置 → 许可证**。

## 支持开发

如果这个项目对你有帮助，欢迎通过 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的开发工作。

[![支持开发](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
