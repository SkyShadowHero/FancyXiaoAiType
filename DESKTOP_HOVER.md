# 桌面图标悬停跟随（已放弃）记录

HyperOS 4 桌面（`com.miui.home`）图标「鼠标悬停朝光标位移 + 放大」这个功能已全部撤回，
代码从工作区删掉了，只留这份记录，避免以后有人再从零踩一遍。

桌面进程里没有 ART（不是 R8 能绕过去的 Dex + ART，而是 Flutter + Rust：
`libapp.so` 是 Dart AOT、`libapp_launcher.so` 是 Rust、`libresources_frb.so` 是
flutter_rust_bridge），LSPosed 只能走 native 注入。所以下面是直接改 Dart 堆的做法。

## 结论

- **能做的**：把图标包一层 `FractionalTranslation`，在 `RenderFractionalTranslation.paint`
  入口直接改 `translation` 字段，同一帧就生效。位移、方向、命中都验证过。
- **没做成的**：放大。需要一个 `Transform`/缩放 RenderObject，Dart 侧分配 + 构造代价高；
  在 paint 前置钩子里调 `localToGlobal` 会崩（Dart 帧还没建立）。
- **最大问题**：默认态桌面不重绘，必须自己制造帧；而制造帧 + 悬停事件在小米这套
  多 Flutter view 的桌面上极不稳定（`ACTION_HOVER_EXIT/ENTER` 同一坐标成对抖动、
  多个 RenderView、markNeedsPaint 打到根上的时机），进程反复 SIGSEGV。
  试错成本远高于收益，最后放弃。

## 实测数据（HyperOS 4 / 3200x2136 / density 440）

- 屏幕逻辑尺寸 1163.6 x 776.7；桌面 workspace 1239.7 x 827.5（更大且居中）。
- 图标网格单元 163.7 x 163.7 逻辑像素（包装对象就是这个 cell，不是 59px 的图标图）。
- 图标 render object 头 cid = 0x179c(6044)；手写 `FractionalTranslation` widget
  tag = `0x0216421c`（cid 8548，size 32）。
- `RenderObject` 字段（相对未标记基址）：`+0x08 parentData`、`+0x0c _depth`、
  `+0x14 _parent`、`+0x64 _size`、`+0x68 child`、`+0x6c translation`。
- `BoxParentData.offset` = parentData+0x08（cid 10101 的 Offset，dx/dy 在 +0x08/+0x10）。
  沿 `_parent` 累加它得到 workspace 坐标；和真实屏幕坐标差一个常量平移
  （实测约 E = -38.05, -25.4 逻辑像素，原因是 workspace 居中）。
- `RenderFractionalTranslation.paint` 的 ABI：x1=this、x2=PaintingContext、x3=Offset、
  x15=Dart SP。translation 在 `this+0x6c`，乘 size 后加到 offset 上。
- 符号表：`libapp.so` 的 `.gnu_debugdata` 里有符号，`llvm-nm -n` 可查；
  `RenderObject.markNeedsPaint` 有两份同名符号，`0x11bca88` 是转发 thunk（调用会崩），
  实现是 size 最大的那个（本快照 `0x1263558`，size 488）。必须按 size 最大挑。

## 崩溃（务必记住）

1. **绝对不能缓存并解引用图标的 RenderObject / Element 指针。** 对象被回收后
   Dart 把堆页还给系统，读对象头就是 `SIGSEGV/SEGV_ACCERR`。只能：
   - 缓存 RenderView（引擎生命周期内稳定），或
   - 用 `process_vm_readv` 复查 header/parent 后再用。
2. 在 `SchedulerBinding.handleDrawFrame` 前置钩子里反复 `markNeedsPaint(根)`，
   和桌面自己的重建撞上时会崩（pc=0，null 调用）。selfframe 测试阶段就崩。
3. `Element.findRenderObject` 在指针钩子里对旧 Element 调用 → Dart null error → abort。
4. `RenderBox.localToGlobal` 在 paint 前置钩子里调用 → `SIGSEGV`（fault 0x85）。
5. 多次快速重启会触发 bootguard（`crashguard`），之后模块直接跳过全部钩子；
   清 `/data/user/0/com.miui.home/cache/fancypad_home_bootguard` 才行。

## 如果以后还要做

- 目标效果参考 `FileManagerHooks.kt`：`ICON_SHIFT_DP = 3f`、`ICON_HOVER_SCALE = 0.06f`、
  `HOVER_IN_MS = 180f`、`HOVER_OUT_MS = 135f`，位移 = 归一化偏移(±1) × 3dp，
  缩放 1 → 1.06，指数逼近。
- 放大不要自己造 Transform widget。先确认图标树里已存在 `RenderTransform`（HyperOS
  图标按下有缩放动画，很可能有），有的话在它的 `paint` 入口写 Matrix4 的 16 个 double；
  没有就放弃放大，只做位移。
- 出帧不要靠 `markNeedsPaint(根)`。更可靠的是 hook 引擎 `libflutter.so` 的
  `Animator::RequestFrame`（或 `VsyncWaiter::Schedule`）主动要帧，再配合
  `RenderObject.markNeedsPaint` 精确标脏。
- 坐标先用真鼠标 + 截图量一次常量 E，再写死；不要依赖 `ro.sf.lcd_density`
  （2.75）当 devicePixelRatio，桌面被大屏优化缩放过时它不是真实值。
- 验证 hover 别用 `adb shell input`（不支持 HOVER，注入 MOVE 会被 InputDispatcher
  以 `Inconsistent event` 丢弃）。可以写一个 uHID 虚拟鼠标（`/dev/uhid` 世界可写），
  系统会自己产生真正的 `ACTION_HOVER_*`；但这只适合验证你方逻辑，真实鼠标位置仍不可控。

## 已删除的东西

- `app/src/main/cpp/`（`native_home.cpp`、`dart_hooks.S`、`dart_symtab.*`、内嵌 XZ、CMakeLists）
- `app/src/main/resources/META-INF/xposed/native_init.list`
- `ui/pages/DesktopPage.kt`、`RouteDesktop`、`AppScope.Desktop`、`DESKTOP_HOVER_*` 设置键
- `app/build.gradle.kts` 里的 ndk / externalNativeBuild 配置
- `com.miui.home` 从 `scope.list` 中移除（`com.miui.notes` 已还原）
