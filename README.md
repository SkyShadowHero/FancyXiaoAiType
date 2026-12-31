# FancyPad

面向小米平板（HyperOS 4 / Android 17）的 LSPosed 综合模块，覆盖输入法与随手写、系统光标、平板动画与分栏、小窗控制器、右键菜单、文件管理器键鼠、负一屏与小部件、带壳截图等增强。

> 本分支（`fancypad`）是合并版；`master` 仍是原 **FancyType**（只有输入法外观）。

---

## 功能域

| 域 | 作用域 | 做什么 |
|---|---|---|
| 小爱输入法 | `com.xiaomi.type` | 虚拟/悬浮键盘外观与尺寸、分离键盘间隙、按键圆角与间距、候选栏和悬浮工具栏样式、悬浮键盘缩放解锁；按输入法版本自动匹配混淆类 |
| 随手写 | `com.xiaomi.type`、`system`、`com.miui.securitycore`（目标 App 另加） | 触控笔手写、笔迹覆盖与手势，补齐输入法 / system_server 的 stylus 回调，并保护默认输入法不被系统改写 |
| 光标主题 | `system` | 接管 25 种系统光标，提供多套预设、改色及 PNG/SVG 导入 |
| 平板动画修复 | `com.android.systemui`、`system`，以及「一镜到底」的目标 App | 调整平行窗口的 Folme、转场合并和跳切行为；为小红书、B 站等恢复平板端一镜到底共享元素动画 |
| 小窗控制器 | `com.android.systemui` | 自定义小窗 / 多分屏按钮的显隐、顺序，以及强制关闭、新窗口等动作 |
| 右键菜单 | 目标 App | 将列表长按或右键菜单替换为 Miuix 外观 |
| 文件管理器 | `com.android.fileexplorer` | 小米文件管理器键鼠适配：悬停 / 按下遮罩、图标跟随、右键玻璃菜单、Ctrl / Shift 多选 |
| 负一屏与小部件 | `com.miui.home`、`com.miui.personalassistant` | 解锁平板滑出负一屏与桌面入口；修复平板小部件网格，适配选择器 / 编辑弹层，解锁快捷功能、手机版小部件与小部件堆叠；「解锁手机版小部件」适配桌面 4x1→2x1、2x1→1x1（保持原比例与胶囊大圆角），「解锁快捷功能小组件」把 1x1 快捷卡片缩为应用图标大小并加圆角 |
| 带壳截图 | `com.miui.screenshot` | 给平板截图工具补齐壳素材，放开机型与方向判定并支持取色上色 |
| 应用工具 | 模块 App（Root） | 多选批量强制关闭已配置的目标应用 |

---

## 适用环境

| 项目 | 说明 |
|---|---|
| 设备 | 小米平板 `2410CRP4CC`（uke）/ HyperOS 4.0 / Android 17（SDK 37） |
| 框架 | LSPosed（libxposed **API 102**；模块 `minApiVersion=102`，使用了 102 才有的热重载回调与 `libxposed:service`） |
| 目标输入法 | 超级小爱输入法 `com.xiaomi.type`（已验证 0.2.910、0.2.974、0.2.1053、0.2.1246、0.2.1363、0.2.1448、0.2.1571、0.2.1788、0.2.1789，运行时会按混淆类名打分自动选档） |
| 系统桌面 / 智能助理 | 系统桌面 8.01.03.330 ~ 8.01.03.1675（native 特征扫描）；智能助理 25.41.89.00 ~ 25.41.97.00（按类名/方法签名与版本字节码适配） |
| 最低 Android | 15（minSdk 35；targetSdk 37） |

## 安装

1. 安装 APK
2. LSPosed 管理器 → 模块 → 启用 **FancyPad**
3. 作用域勾选：
   - 基础：`com.xiaomi.type`、`system`、`com.android.systemui`、`com.miui.securitycore`
   - 「负一屏与小部件」另加：`com.miui.home`、`com.miui.personalassistant`
   - 「文件管理器」另加：`com.android.fileexplorer`；「带壳截图」另加：`com.miui.screenshot`
   - 「右键菜单」「分栏无级」另加目标应用；「一镜到底」另加目标 App 自身（如 `com.xingin.xhs`、`tv.danmaku.bili`）
4. 修改作用域后需让目标进程重新注入：`system` / `com.android.systemui` / 安全中心 / 桌面 / 智能助理等常驻或开机注入的进程需**重启平板**（或强制关闭对应应用）；输入法侧只需重启输入法进程。

## 构建

需要 JDK 21+、Android SDK `compileSdk 37` / `compileSdkMinor 2`，以及负一屏 native 补丁所需的 NDK `28.2.13676358` 与 CMake `4.1.2`。

| 组件 | 版本 |
|---|---|
| Gradle | 9.9.4 |
| AGP | 9.3.0 |
| Kotlin Compose 插件 | 2.5.0 |
| Miuix | 0.9.5-rc06 |

```bash
echo "sdk.dir=/path/to/Android/SDK" > local.properties
./gradlew :app:assembleDebug         # 或 assembleRelease
./gradlew :app:testDebugUnitTest     # 纯 JVM 单测
```

> Hook 与 UI 依赖系统环境，仍需真机验收。

## 工程结构

```
app/src/main/
├── java/io/github/skyshadowhero/fancypad/
│   ├── hooks/       # LSPosed Hook、目标版本分档与随手写引擎（Kotlin + 少量 Java）
│   ├── ui/          # Jetpack Compose + Miuix 设置界面
│   └── data/        # 配置、更新与持久化
├── cpp/             # home_unlock.cpp：桌面 Flutter AOT 的负一屏 native 补丁
├── res/             # Android 资源与光标素材
└── resources/META-INF/xposed/ # 模块入口、native 入口和默认作用域
app/src/test/        # 纯 JVM 单测
tools/               # 光标 / 图标 / 带壳截图等素材生成工具
```

## 许可

仅供个人学习与设备定制使用。
素材遵循各自仓库许可：AOSP 矢量（Tech-Tac/aosp-cursors，Apache-2.0）、material-cursors（varlesh）、apple_cursor（ful1e5，GPL-3.0）、Google_Cursor / BreezeX_Cursor（ful1e5）。
