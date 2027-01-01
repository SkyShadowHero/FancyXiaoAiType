package io.github.skyshadowhero.fancypad

/** 设置项键名（RemotePreferences 共用的 group 与 key） */
object PrefKeys {
    /**
     * 三个功能域（输入法外观 / 光标主题 / 平行窗口动画）共用同一个偏好组：
     * Hook 侧三种进程都读这一份，UI 侧也只有一份配置，不再各存各的。
     */
    const val GROUP = "fancypad"

    /**
     * 「虚拟键盘」总开关（默认关闭）。
     *
     * 关闭后整个虚拟键盘页的调节（分离键盘宽度 / 按键圆角 / 间距 / 边距 / 候选词 /
     * 悬浮键盘大小）全部失效、回到输入法默认。Hook 侧据此统一短路，无需逐项判断。
     */
    const val VIRTUAL_KB_ENABLED = "virtual_kb_enabled"
    const val VIRTUAL_KB_ENABLED_DEFAULT = false

    const val GAP_ENABLED = "gap_enabled"

    /** 横屏中心间隙（dip） */
    const val GAP_LAND = "gap_land"

    /** 竖屏中心间隙（dip） */
    const val GAP_PORT = "gap_port"

    /** 兼容旧键：早期版本只有一个 gap_dp */
    const val GAP_LEGACY = "gap_dp"

    /** 主题模式（ThemeMode 序号），跨启动记忆 */
    const val THEME_MODE = "theme_mode"

    // ---- 按键圆角（不分横竖屏，统一一个值） ----
    const val CORNER_ENABLED = "corner_enabled"
    const val CORNER_DP = "corner_dp"

    /** 按键预览气泡圆角（dip）。与按键圆角独立，默认 14dp。 */
    const val BUBBLE_CORNER_DP = "bubble_corner_dp"

    /** 圆角范围（dip） */
    const val CORNER_MIN = 0f
    const val CORNER_MAX = 48f
    const val CORNER_DEFAULT = 8f
    const val BUBBLE_CORNER_DEFAULT = 14f

    // ---- 键盘外边距（离屏幕左/右的距离，dip） ----
    const val MARGIN_ENABLED = "margin_enabled"
    const val MARGIN_HORIZONTAL_DP = "margin_horizontal_dp"

    const val MARGIN_MIN = 0f
    const val MARGIN_MAX = 80f

    /** 默认参考值：平板横屏左右 25dp */
    const val MARGIN_HORIZONTAL_DEFAULT = 25f

    // ---- 按键间距 / 键高（二级「间距」页，横竖屏各一套） ----
    const val SPACE_ENABLED = "space_enabled"
    const val SPACE_KEY_H_LAND = "space_key_h_land"
    const val SPACE_KEY_H_PORT = "space_key_h_port"
    const val SPACE_KEY_HORIZ_LAND = "space_key_horiz_land"
    const val SPACE_KEY_HORIZ_PORT = "space_key_horiz_port"
    const val SPACE_ROW_LAND = "space_row_land"
    const val SPACE_ROW_PORT = "space_row_port"

    /** 间距范围（dip） */
    const val SPACE_MIN = 0f
    const val SPACE_MAX = 40f

    /**
     * 按键高度上限（dip）。比横向/行间距高：
     * 默认键高就有 51.5dp，若沿用 40 的上限则「上限 6/10 = 24dp」的默认值本身就会误报，
     * 所以键高单独给 100dp，安全阈值 60dp，默认值落在安全区内。
     */
    const val SPACE_KEY_H_MAX = 100f

    /** 默认（dip） */
    const val SPACE_KEY_H_LAND_DEFAULT = 51.5f
    const val SPACE_KEY_H_PORT_DEFAULT = 51.5f
    const val SPACE_KEY_HORIZ_LAND_DEFAULT = 8f
    const val SPACE_KEY_HORIZ_PORT_DEFAULT = 8f
    const val SPACE_ROW_LAND_DEFAULT = 10f
    const val SPACE_ROW_PORT_DEFAULT = 10f

    /**
     * 间隙范围（dip）。默认横屏 284 / 竖屏 113。
     *
     * 上限不写死：按「对应朝向的屏幕宽度 × 0.9」动态计算
     * （横屏用长边、竖屏用短边），[GAP_MAX_FALLBACK] 仅作下限兜底。
     */
    const val GAP_MIN = 0f
    const val GAP_MAX_FALLBACK = 600f

    /** 默认值 */
    const val GAP_DEFAULT_LAND = 284f
    const val GAP_DEFAULT_PORT = 113f

    /** 动态上限占对应屏幕宽度的比例 */
    const val GAP_MAX_RATIO = 0.9f

    // ==================================================================
    // 悬浮候选词窗口（圆角 / 间距）
    // ==================================================================

    const val CANDIDATE_ENABLED = "candidate_enabled"

    /** 候选项圆角（dip），默认 8dp */
    const val CANDIDATE_CORNER_DP = "candidate_corner_dp"

    /** 候选项横向间距（dip），默认 5dp */
    const val CANDIDATE_SPACING_DP = "candidate_spacing_dp"

    const val CANDIDATE_CORNER_MIN = 0f
    const val CANDIDATE_CORNER_MAX = 48f
    const val CANDIDATE_CORNER_DEFAULT = 8f

    const val CANDIDATE_SPACING_MIN = 0f
    const val CANDIDATE_SPACING_MAX = 40f
    const val CANDIDATE_SPACING_DEFAULT = 5f

    // ==================================================================
    // 悬浮键盘（工具栏 + 候选窗口）
    //
    // 术语：界面上把 App 内部的 movable_bar_* 叫「工具栏」，
    //       floating_bar_* 叫「候选窗口」。
    // 圆角由两者各自独立调节。
    // ==================================================================

    /** 整页总开关 */
    const val FLOATBAR_ENABLED = "floatbar_enabled"

    /** 工具栏圆角（dip）：展开态 + mini 收起态共用，默认 16dp。 */
    const val FLOATBAR_CORNER_DP = "floatbar_corner_dp"

    /** 候选窗口圆角（dip）：默认 16dp。 */
    const val FLOATBAR_CANDIDATE_CORNER_DP = "floatbar_candidate_corner_dp"

    const val FLOATBAR_CORNER_MIN = 0f
    const val FLOATBAR_CORNER_MAX = 48f
    const val FLOATBAR_CORNER_DEFAULT = 16f

    // ---- 工具栏 ----

    /** 工具栏独立阴影（dip）。 */
    const val TOOLBAR_SHADOW_DP = "toolbar_shadow_dp"

    /** 按钮间距（dip），默认 20dp */
    const val TOOLBAR_BUTTON_SPACING_DP = "toolbar_button_spacing_dp"

    /** 行上下内边距（dip），默认 11dp */
    const val TOOLBAR_VPADDING_DP = "toolbar_vpadding_dp"

    /** 左内边距（dip），默认 32dp */
    const val TOOLBAR_PADDING_START_DP = "toolbar_padding_start_dp"

    /** 右内边距（dip），默认 18dp */
    const val TOOLBAR_PADDING_END_DP = "toolbar_padding_end_dp"

    /** 拖拽竖条的左边距（dip），默认 14dp */
    const val TOOLBAR_HANDLE_OFFSET_START_DP = "toolbar_handle_offset_start_dp"

    const val TOOLBAR_SHADOW_MIN = 0f
    const val TOOLBAR_SHADOW_MAX = 32f
    const val TOOLBAR_SHADOW_DEFAULT = 8f

    const val TOOLBAR_BUTTON_SPACING_MIN = 0f
    const val TOOLBAR_BUTTON_SPACING_MAX = 48f
    const val TOOLBAR_BUTTON_SPACING_DEFAULT = 20f

    const val TOOLBAR_VPADDING_MIN = 0f
    const val TOOLBAR_VPADDING_MAX = 48f
    const val TOOLBAR_VPADDING_DEFAULT = 11f

    const val TOOLBAR_SIDE_PADDING_MIN = 0f
    const val TOOLBAR_SIDE_PADDING_MAX = 64f
    const val TOOLBAR_PADDING_START_DEFAULT = 32f
    const val TOOLBAR_PADDING_END_DEFAULT = 18f

    const val TOOLBAR_HANDLE_OFFSET_START_MIN = 0f
    const val TOOLBAR_HANDLE_OFFSET_START_MAX = 64f
    const val TOOLBAR_HANDLE_OFFSET_START_DEFAULT = 14f

    // ---- 候选窗口 ----

    /** 候选窗口最大宽度（dip），默认 560dp。实际宽度还会与可用宽度取小，见 Target.NAME_CAND_WIN_MAX_WIDTH */
    const val CAND_WIN_MAX_WIDTH_DP = "candwin_max_width_dp"

    /** 候选窗口左右内边距（dip），默认 16dp。拼音行与候选行共用，且参与宽度计算 */
    const val CAND_WIN_H_PADDING_DP = "candwin_h_padding_dp"

    /** 拼音行上边距（dip），默认 12dp */
    const val CAND_WIN_PINYIN_TOP_DP = "candwin_pinyin_top_dp"

    /** 拼音行下边距（dip），默认 8dp */
    const val CAND_WIN_PINYIN_BOTTOM_DP = "candwin_pinyin_bottom_dp"

    /** 候选窗口独立阴影（dip）。 */
    const val CAND_WIN_SHADOW_DP = "candwin_shadow_dp"

    /** 候选词之间的间距（dip），默认 22dp */
    const val CAND_WIN_SPACING_DP = "candwin_spacing_dp"

    /** 候选词行的上下内边距（dip），上下默认都是 12dp */
    const val CAND_WIN_ROW_PADDING_DP = "candwin_row_padding_dp"

    // ==================================================================
    // 悬浮候选窗口 · 字号覆盖（独立开关，三个字号）
    //
    // 输入法自带的「候选词大小」设置是虚拟键盘与悬浮候选窗口共用的，
    // 这里覆盖的是悬浮窗口专属的三个基准字号资源，因此只影响悬浮窗口。
    // 三个行高按各自字号等比联动，不单独设。
    // ==================================================================

    /** 「覆盖候选窗口字体大小」独立开关；不开启时完全不碰字号资源 */
    const val CAND_FONT_ENABLED = "cand_font_enabled"

    /** 候选词字号（dip），默认 22dp */
    const val CAND_WIN_CAND_FONT_DP = "candwin_cand_font_dp"

    /** 候选词序号字号（dip），默认 16dp */
    const val CAND_WIN_NUMBER_FONT_DP = "candwin_number_font_dp"

    /** 拼音字号（dip），默认 17dp */
    const val CAND_WIN_PINYIN_FONT_DP = "candwin_pinyin_font_dp"

    const val CAND_WIN_CAND_FONT_MIN = 10f
    const val CAND_WIN_CAND_FONT_MAX = 48f
    const val CAND_WIN_CAND_FONT_DEFAULT = 22f

    const val CAND_WIN_NUMBER_FONT_MIN = 8f
    const val CAND_WIN_NUMBER_FONT_MAX = 40f
    const val CAND_WIN_NUMBER_FONT_DEFAULT = 16f

    const val CAND_WIN_PINYIN_FONT_MIN = 8f
    const val CAND_WIN_PINYIN_FONT_MAX = 40f
    const val CAND_WIN_PINYIN_FONT_DEFAULT = 17f

    const val CAND_WIN_MAX_WIDTH_MIN = 100f
    const val CAND_WIN_MAX_WIDTH_MAX = 1000f
    const val CAND_WIN_MAX_WIDTH_DEFAULT = 560f

    const val CAND_WIN_H_PADDING_MIN = 0f
    const val CAND_WIN_H_PADDING_MAX = 64f
    const val CAND_WIN_H_PADDING_DEFAULT = 16f

    const val CAND_WIN_PINYIN_TOP_DEFAULT = 12f
    const val CAND_WIN_PINYIN_BOTTOM_DEFAULT = 8f

    /** 拼音行边距范围（dip），上下共用 */
    const val CAND_WIN_PINYIN_MIN = 0f
    const val CAND_WIN_PINYIN_MAX = 48f

    const val CAND_WIN_SHADOW_DEFAULT = 3f

    const val CAND_WIN_SPACING_MIN = 0f
    const val CAND_WIN_SPACING_MAX = 48f
    const val CAND_WIN_SPACING_DEFAULT = 22f

    const val CAND_WIN_ROW_PADDING_DEFAULT = 12f

    // ==================================================================
    // 悬浮键盘 · 描边宽度
    //
    // 描边**宽度**是 dimen 资源，走和其它尺寸一样的资源覆写通道。
    //
    // 注意：描边**颜色**不在这里 —— 见文件末尾的说明。
    // ==================================================================

    const val TOOLBAR_BORDER_WIDTH_DP = "toolbar_border_width_dp"
    const val CAND_WIN_BORDER_WIDTH_DP = "candwin_border_width_dp"

    const val BORDER_WIDTH_MIN = 0f
    const val BORDER_WIDTH_MAX = 8f
    const val BORDER_WIDTH_DEFAULT = 0.5f

    // ==================================================================
    // 悬浮键盘 · 解锁最大尺寸
    //
    // 悬浮键盘（平板上可拖动、可缩放的触屏键盘）不是按像素定尺寸的，
    // 而是按「自然宽度的倍率」布局，输入法把这个倍率夹在 0.65 ~ 1.1 之间
    // （窗口宽度同理夹在 0.65× ~ 1.1× 自然宽度）。于是平板上最大也只能到
    // 自然尺寸的 110%，看着很小。
    //
    // 这里只抬**上限**，下限的 0.65 保持不动 —— 下限决定键盘最小能缩到多小，
    // 不该被这个开关影响。
    // ==================================================================

    /** 解锁悬浮键盘最大尺寸 */
    const val FLOAT_KB_UNLOCK = "float_kb_unlock"

    /** 解锁后的最大倍率（相对键盘自然宽度） */
    const val FLOAT_KB_MAX_SCALE = "float_kb_max_scale"

    /** 输入法自身的缩放下限，只用于识别与换算，不修改 */
    const val FLOAT_KB_NATIVE_MIN_SCALE = 0.65f

    /** 输入法自身的缩放上限；不高于它就等于没解锁 */
    const val FLOAT_KB_NATIVE_MAX_SCALE = 1.1f

    const val FLOAT_KB_MAX_SCALE_MIN = 1f

    /**
     * 上限给到 4 倍。实际能被屏幕装下多少由输入法自己再夹一次
     * （窗口位置会按可用区域收拢），所以这里放宽不会把键盘顶出屏幕。
     */
    const val FLOAT_KB_MAX_SCALE_MAX = 4f

    /**
     * 默认值就是输入法原本的上限 1.1 倍 —— 滑块上的吸附点也在这里，
     * 标出「不放大」的位置，方便随时拖回来对照。
     */
    const val FLOAT_KB_MAX_SCALE_DEFAULT = FLOAT_KB_NATIVE_MAX_SCALE

    // ==================================================================
    // 颜色功能已全部移除（背景色与描边色）
    //
    // 两个窗口的背景色与描边色**不是资源**，是运行时 Compose Color，
    // 装在两个主题数据类里（工具栏 na.y、候选窗口 na.g），
    // 因此只能 hook 它们的构造函数、用 Chain.proceed(newArgs) 改写参数。
    //
    // **实测这条路会把悬浮 UI 搞挂**：改背景色后打不开；只改描边色同样打不开。
    // 第二次尝试已经加了 runCatching 降级保护（改写失败就用原始参数继续，
    // proceed 只调用一次），仍然复现 —— 说明问题不在「我的代码抛异常」，
    // 而在「改写主题构造参数」这个机制本身，或 App 对颜色值有额外依赖。
    //
    // 所以颜色相关功能（键、配置字段、界面项、hook）已**全部删除**。
    // 若将来还要做，不要再走构造函数改写这条路，考虑改 hook 绘制调用点
    // （例如 a/a.java:198 与 fa/l.java:335 的 Modifier.background / Modifier.border）。
    // ==================================================================

    // ==================================================================
    // FancyPad：光标主题（原 os4光标主题模块）
    //
    // 这一组的键名与 Hook 侧 CursorHooks 完全一致，**不能改名**：
    // 键同时决定 RemotePreferences 里的存储名与 Hook 侧读取名。
    // ==================================================================

    /** 接管系统光标（总开关）。关闭后不接管光标渲染，两个只读 aconfig flag 也交回系统。 */
    const val CURSOR_ENABLED = "cursor_enabled"

    /** 光标大小百分比（30~300），与 CursorHooks 的 scale 语义一致 */
    const val CURSOR_SCALE = "scale"

    /** 预设：0=AOSP 1=Material 2=MacOS 3=GoogleDot 4=BreezeX 9=自定义 ≥10=导入的主题 */
    const val CURSOR_PRESET = "preset"

    /** 每个可改色主题各自的填充色（键名 = "fill_" + 主题键） */
    const val CURSOR_FILL_PREFIX = "fill_"

    /** 每个可改色主题各自的描边色（键名 = "stroke_" + 主题键） */
    const val CURSOR_STROKE_PREFIX = "stroke_"

    /** 导入的主题键名列表（`|` 分隔），索引 + [CURSOR_THEME_BASE] 即 preset id */
    const val CURSOR_THEMES = "themes"

    /** 导入主题的显示名列表（`|` 分隔，与 [CURSOR_THEMES] 同序） */
    const val CURSOR_THEME_LABELS = "theme_labels"

    /** preset ≥ 该值表示「导入的主题」 */
    const val CURSOR_THEME_BASE = 10

    /** 光标预设的默认配色（AOSP：黑填充 / 白描边） */
    const val CURSOR_FILL_DEFAULT = 0xFF000000.toInt()
    const val CURSOR_STROKE_DEFAULT = 0xFFFFFFFF.toInt()

    /** 光标大小范围与默认值（百分比） */
    const val CURSOR_SCALE_MIN = 0.3f
    const val CURSOR_SCALE_MAX = 3f
    const val CURSOR_SCALE_DEFAULT = 100

    // ==================================================================
    // FancyPad：平板动画修复（平行窗口 / 分栏无级 / 一镜到底）
    //
    // 作用域 com.android.systemui + system + 各目标应用。
    // 整域只有一个总开关 [PARALLEL_ENABLED]（默认关）；关掉后下面所有子开关
    // 一律不生效 —— Hook 侧 EmbeddingHooks / EmbeddingRatioHooks /
    // HyperViewScaleHooks 都先过这一层，首页的小绿点也只认它。
    // ==================================================================

    /** 平板动画修复总开关（默认关）。关掉 = 整个域完全还原系统原行为。 */
    const val PARALLEL_ENABLED = "parallel_enabled"

    // ==================================================================
    // FancyPad：平行窗口动画（原 os4平行窗口动画fix模块）
    //
    // 作用域 com.android.systemui，Hook 侧 EmbeddingHooks 读取。
    // 本组只在 [PARALLEL_ENABLED] 打开后才有意义。
    // 四项各自独立：禁用 Folme 引擎 / 禁止转场合并 / 禁止跳切；
    // 只关跳切时转场会露背景边，Folme 与合并一起打开才正常，故都保留。
    // ==================================================================

    /** 平行窗口动画修复开关（总开关下的子开关） */
    const val EMBEDDING_ENABLED = "embedding_enabled"

    /** 禁用小米 Folme 动画引擎（改用 AOSP DefaultAnimationProvider） */
    const val EMBEDDING_FOLME_DISABLE = "embedding_folme_disable"

    /** 禁止转场合并（合并失败会把正在播的动画取消掉） */
    const val EMBEDDING_MERGE_DISABLE = "embedding_merge_disable"

    /** 禁止跳切（跳切等于这次转场不播动画） */
    const val EMBEDDING_JUMPCUT_DISABLE = "embedding_jumpcut_disable"

    // ==================================================================
    // FancyPad：平行视界分栏比例无级调节
    //
    // 作用域 = 目标应用自身（与右键菜单一致，需逐 app 勾选），
    // Hook 侧 EmbeddingRatioHooks 读取。默认关。
    // ==================================================================

    /**
     * 平行视界分栏「无级调节」总开关（默认关）。
     *
     * 两件事：
     * 1) 拖动中间的分割线松手时不再吸附回 1/2（居中）或 min/max（甩动），拖到哪停哪；
     * 2) 两侧比例上下限改成用户配置的值（[EMBEDDING_RATIO_MIN] / [EMBEDDING_RATIO_MAX]），
     *    默认就是系统原值 0.35 / 0.65。
     *
     * 比例本身仍由系统按连续浮点计算并保存（miui_split_ratio_prefs）。
     */
    const val EMBEDDING_RATIO_ENABLED = "embedding_ratio_enabled"

    /** 分栏下限（左/上侧最窄比例），默认 0.35 = 系统原值。 */
    const val EMBEDDING_RATIO_MIN = "embedding_ratio_min"

    /** 分栏上限（右/下侧最窄比例），默认 0.65 = 系统原值。 */
    const val EMBEDDING_RATIO_MAX = "embedding_ratio_max"

    /** 范围滑块的量程与默认值。 */
    const val EMBEDDING_RATIO_SLIDER_MIN = 0.10f
    const val EMBEDDING_RATIO_SLIDER_MAX = 0.90f
    const val EMBEDDING_RATIO_DEFAULT_MIN = 0.35f
    const val EMBEDDING_RATIO_DEFAULT_MAX = 0.65f
    /** 滑块步进（0.01 = 1%）。 */
    const val EMBEDDING_RATIO_STEP = 0.01f

    /**
     * 平行视界无级调节的生效应用白名单（换行分隔的包名，编解码见 [PackageListCodec]）。
     * 空 = 谁都不生效；hook 侧按当前进程包名判断，与右键菜单 APPMENU_APPS 同款。
     */
    const val EMBEDDING_RATIO_APPS = "embedding_ratio_apps"

    // ==================================================================
    // FancyPad：小窗控制菜单（窗口控制点弹出的那个按钮条）
    //
    // 作用域 com.android.systemui，Hook 侧 CaptionHooks 读取。
    // 平板上窗口顶部居中那三个点（无障碍名 "Window control bar"）点一下会弹出按钮条，
    // 由 MiuiCaptionContainerView 在 SystemUI 进程里**纯代码**搭出来（没有 layout XML）：
    // 每个按钮是 MiuiCaptionStateButton，图标是它下面那个子 View 的 background drawable。
    // ==================================================================

    /**
     * 小窗控制器**总开关**（默认关闭）。
     *
     * 关掉后这一页所有设置立即失效，完全回到 HyperOS 原样（Hook 侧三处拦截点全部直接放行）。
     */
    const val CAPTION_ENABLED = "caption_enabled"

    /** 把控制菜单里「关闭」按钮的 × 图标换成 −（只换图标，点击仍然是关闭） */
    const val CAPTION_CLOSE_AS_MINUS = "caption_close_as_minus"

    /**
     * 在控制菜单里**追加**一个红色「彻底关闭」按钮。
     *
     * 点它的顺序是：代点小米自己的「关闭」（带动画）→ `IActivityTaskManager.removeTask(taskId)`
     * 摘掉任务（最近任务里的卡片才会消失）→ `IActivityManager.forceStopPackage(pkg, userId)`
     * 杀进程。所以后台不留进程、也不留卡片，不是普通「关闭」那种只关窗口。
     */
    const val CAPTION_FORCE_CLOSE = "caption_force_close"

    // ---- 控制菜单里每个按钮的稳定标识 ----
    //
    // `caption_button_hidden` / `caption_button_order` 都是这些 key 拼出来的字符串。
    // **改名等于丢掉用户已有配置**，别随手改。
    const val CB_FULLSCREEN = "fullscreen"
    const val CB_CASTING = "casting"
    const val CB_SPLIT_LEFT = "split_left"
    const val CB_SPLIT_RIGHT = "split_right"
    const val CB_FREEFORM = "freeform"
    const val CB_NEW_WINDOW = "new_window"
    const val CB_CLOSE = "close"
    /** OS4 新增：多分屏入口（框架 id `state_extend_mode`）。 */
    const val CB_EXTEND_MODE = "extend_mode"
    const val CB_FORCE_CLOSE = "force_close"

    /** 隐藏哪些按钮（逗号分隔的 [CB_FULLSCREEN] 等 key）；空串 = 全部显示 */
    const val CAPTION_BUTTON_HIDDEN = "caption_button_hidden"

    /** 按钮顺序（逗号分隔的 key）；默认值就是框架自己的自然顺序 */
    const val CAPTION_BUTTON_ORDER = "caption_button_order"

    /**
     * 框架的自然顺序 —— 就是 `MiuiCaptionContainerView.init` 里的添加顺序：
     * 全屏 → 投屏 → 分屏左/上 → 分屏右/下 → 小窗 → 多分屏 → 新窗口 → 关闭。
     * 红色「强制关闭」是模块追加的，排最后。
     *
     * 注：普通小窗的「分屏·左/上」和多分屏顶栏里的「多分屏」按钮复用同一个
     * `state_splitleftortop` id，但它们由**两张不同的 id→key 表**解析：前者归
     * [CB_SPLIT_LEFT]，后者归 [CB_EXTEND_MODE]（多分屏菜单里那个 id 表示「多分屏」入口）。
     */
    const val CAPTION_BUTTON_DEFAULT_ORDER =
        "$CB_FULLSCREEN,$CB_CASTING,$CB_SPLIT_LEFT,$CB_SPLIT_RIGHT," +
            "$CB_FREEFORM,$CB_EXTEND_MODE,$CB_NEW_WINDOW,$CB_CLOSE,$CB_FORCE_CLOSE"

    /**
     * 隐藏「当前状态对应的那个按钮」：已经是全屏就藏「全屏」，已经是小窗就藏「小窗」。
     * 省得菜单里留一个点了没变化的按钮。
     */
    const val CAPTION_HIDE_CURRENT_STATE = "caption_hide_current_state"

    /**
     * 始终显示「新窗口」按钮。
     *
     * 框架只在「支持多实例」时才加它；打开这个开关，模块会自己补一个 —— 补的时候
     * 复用框架的 id 与 {@code MiuiCaptionClickListener}，所以点击行为跟原生完全一致。
     */
    const val CAPTION_ALWAYS_NEW_WINDOW = "caption_always_new_window"

    /**
     * 「始终显示新窗口」的应用名单模式：true = 白名单，false = 黑名单。
     *
     * 只决定模块**补出来**的那个「新窗口」按钮给不给当前应用显示，
     * 不影响框架自带的按钮，也不影响小窗控制器其它功能。
     */
    const val CAPTION_NEW_WINDOW_WHITELIST = "caption_new_window_whitelist"
    const val CAPTION_NEW_WINDOW_WHITELIST_DEFAULT = true

    /**
     * 「始终显示新窗口」的白/黑名单包名（换行分隔，编码见 [PackageListCodec]）。
     *
     * 白名单模式下**空名单 = 谁都不生效**（必须显式勾选）；
     * 黑名单模式下空名单 = 不排除任何应用。
     */
    const val CAPTION_NEW_WINDOW_APPS = "caption_new_window_apps"

    /**
     * 隐藏三个控制点。
     *
     * 只是不画（hook {@code MiuiDecorationDotView.onDraw}）—— surface 还在，
     * 所以那块区域仍然点得开控制菜单。
     */
    const val CAPTION_HIDE_DOTS = "caption_hide_dots"

    // ==================================================================
    // FancyPad：右键菜单（应用进程内弹的菜单）
    //
    // 作用域 = 目标应用自身，Hook 侧 AppMenuHooks 读取。
    //
    // 长按/选中菜单走的是另一条路径（SystemUI 的 RemoteSelectionToolbar，模块已不再介入）；
    // 右键菜单是**应用自己** PopupWindow.showAsDropDown() 弹出来的。
    // 真机实测（sendevent 合成右键 + screencap 取证）：
    //
    //     Window{u0 PopupWindow:...}: mOwnerUid=<应用> ty=APPLICATION_PANEL
    //     mParentWindow=Window{u0 mark.via/mark.via.Shell}
    //
    // 所以这一域必须把目标应用逐个加进作用域（本机先只挂 mark.via）。
    // ==================================================================

    /** 右键菜单改用 Miuix 外观（总开关，默认关闭） */
    const val APPMENU_ENABLED = "appmenu_enabled"

    /**
     * 生效的应用白名单（逗号分隔的包名）。
     *
     * **空 = 谁都不生效（默认关闭）**，只有列表里勾选的应用会被改造 ——
     * 注意这跟 LSPosed 作用域是两件事：作用域决定「模块能不能注入」，这里决定「注入后做不做」。
     */
    const val APPMENU_APPS = "appmenu_apps"

    /** 菜单项是否显示宿主自带的图标（只影响外观，默认开启）。 */
    const val APPMENU_ICONS = "appmenu_icons"

    const val APPMENU_ICONS_DEFAULT = true

    // ==================================================================
    // FancyPad：小米文件管理器（com.android.fileexplorer）键鼠适配
    //
    // 作用域 = 文件管理器自身（HyperOS 4 的平板版 UI）。总开关默认**关闭**，
    // 打开后只改「键盘/鼠标进得来之后的交互」，触摸路径完全不动，
    // 而且全部 hook 都是 runCatching 兜底 —— 出问题最多是功能没生效。
    //
    // 现状（真机 + 反编译取证，9.3.0.8）：
    // - PC 那套（右键菜单 / hover / Ctrl·Shift 多选）只存在于 `mirror/*`（PC 模式变体），
    //   平板版走的是 `CheckableChildRecyclerViewAdapter`，完全没看过鼠标按键；
    // - 列表项（`GridItemView`）没有焦点态背景 → 方向键/Tab 移动焦点时**屏幕上看不出焦点在哪**；
    // - `dispatchKeyEvent` 只认一个 Ctrl+C（keycode 31），Esc / Backspace / Delete / Ctrl+A 全无。
    // ==================================================================

    /** 文件管理器键鼠适配总开关。**默认关闭**：全部功能都要用户显式打开。 */
    const val FILEMGR_ENABLED = "filemgr_enabled"

    /**
     * 右键菜单显示哪些操作（逗号分隔的 key）。
     *
     * key 与宿主菜单 id 的对应关系在 [io.github.skyshadowhero.fancypad.hooks.FileManagerHooks.MENU_ACTIONS]：
     * 各 key 按 `R.id.<名字>` 去宿主菜单里找，找不到就不显示。
     */
    const val FILEMGR_MENU_ITEMS = "filemgr_menu_items"

    const val FILEMGR_MENU_ITEMS_DEFAULT =
        "send,move,delete,more"

    /**
     * 右键菜单的全部动作 key（与
     * [io.github.skyshadowhero.fancypad.hooks.FileManagerHooks.MENU_ACTIONS] 一一对应）。
     *
     * 只用来过滤历史偏好里已删除的 key（例如早期的 `open_with`），不参与宿主调用。
     */
    val FILEMGR_MENU_ALL_KEYS = listOf(
        "copy", "send", "move", "delete", "rename", "detail", "more",
    )

    /**
     * 右键菜单是否显示图标（Miuix Symbol）。只看外观，不影响动作。
     */
    const val FILEMGR_MENU_ICONS = "filemgr_menu_icons"

    const val FILEMGR_MENU_ICONS_DEFAULT = true

    /**
     * 右键菜单的完整顺序（逗号分隔的 key，含未启用的项）。
     *
     * 只有出现在 [FILEMGR_MENU_ITEMS] 里的 key 才会真正显示；显示顺序由本字段决定。
     * 与 [io.github.skyshadowhero.fancypad.hooks.FileManagerHooks.MENU_ACTIONS] 里的
     * key 一一对应，老版本偏好里缺的 key 会按 MENU_ACTIONS 的自然顺序补到末尾。
     */
    const val FILEMGR_MENU_ORDER = "filemgr_menu_order"

    const val FILEMGR_MENU_ORDER_DEFAULT =
        "copy,send,move,delete,rename,detail,more"

    /** 全部默认关闭：这一域会改变宿主交互，必须用户逐项打开。 */
    const val FILEMGR_ENABLED_DEFAULT = false

    /** 子开关：右键操作菜单（默认开；总开关打开后生效）。 */
    const val FILEMGR_RIGHT_CLICK = "filemgr_right_click"

    /** 子开关：Shift / Ctrl + 左键多选（默认开）。 */
    const val FILEMGR_MODIFIER_SELECT = "filemgr_modifier_select"

    /** 子开关：鼠标悬浮遮罩与图标跟随（默认开）。 */
    const val FILEMGR_HOVER = "filemgr_hover"

    /** 三个子开关的默认值：总开关打开时保持原有"全开"行为。 */
    const val FILEMGR_SUB_DEFAULT = true

    // ==================================================================
    // FancyPad：一镜到底（HyperViewScale）
    //
    // 作用域：system（system_server）+ **逐个目标 App**（小红书 / B 站 / 以后自加的）。
    //
    // OS4 里「列表点开→详情页封面展开、返回收回」是小米的 HyperViewScale：
    // App 抓点击处的卡片截图 → ActivityOptions.makeRemoteTransition →
    // system_server 的 WM 用 SurfaceControl 做形变。逐 App 的卡片类名表在
    // `/system_ext/etc/view_scale/view_scale_config.json`（小红书和 B 站都已收录）。
    //
    // 三个关键类的闸都是 `... && !Build.IS_TABLET`，所以平板永远拿不到 —— 这个开关
    // 就是把这三种闸的返回值改成 true，动画本体仍由 ROM 执行。
    // ==================================================================

    /** 一镜到底总开关（默认关闭）。 */
    const val HYPER_VIEW_SCALE_ENABLED = "hyper_view_scale_enabled"

    // ==================================================================
    // FancyPad：随手写（触控笔手写）
    //
    // 作用域 com.xiaomi.type，Hook 侧 StylusImeHooks 读取。
    //
    // 「随手写」= AOSP Android 14+ 的**触控笔手写**（stylus handwriting）：
    // 笔直接在输入框上写字、笔迹转文字上屏 —— 和输入法里那个「手写键盘」不是一件事。
    //
    // 小爱输入法缺这条线的原因很具体：它的 `res/xml/method.xml` 里没有
    // `android:supportsStylusHandwriting="true"`，系统的 InputMethodInfo 判定它
    // 「不支持随手写」，于是从不把手写会话交给它（MIUI 侧会直接弹「输入法不支持」）。
    //
    // 识别能力也不用另找引擎：小爱自带讯飞手写核心（libgeneralcore-jni 里的
    // `XFHWRCore` / `ProcessStroke`，Java 层 `XFInputHwrCore`），系统另外还带一份
    // 小米笔引擎（`/system_ext/framework/xiaomi-pencilengine-pad.jar` + 本地
    // `/system_ext/etc/ocr_model.tflite`），两条路都能出字。
    // ==================================================================

    /** 随手写**总开关**（默认关闭：属于实验功能，默认不改变输入法任何行为） */
    const val STYLUS_ENABLED = "stylus_enabled"

    /**
     * **让小爱进入系统的「随手写白名单」**（默认关闭）。
     *
     * 对应 system_server 侧两个 hook：`InputMethodInfo.supportsStylusHandwriting()`
     * 与 `InputMethodBindingController.getSupportsStylusHandwriting()` —— 也就是
     * 「让系统认定小爱支持随手写」这件事。
     *
     * HyperOS 自己有一份硬编码的 IME 白名单
     * （`InputMethodManagerStubImpl.sHandwritingSupportedInputMethodPkgName`
     * = 百度 / 搜狗 / 讯飞，**不含小爱**），系统据此决定谁能接随手写、以及"不支持"时把用户切给谁。
     * 打开这个开关等于把小爱补进那份白名单的效果。
     *
     * ⚠ 使用随手写时应先显式打开本项：关着时小爱被标为不支持，MIUI 设置页里的
     * 「随手写」开关会打不开。
     */
    const val STYLUS_WHITELIST = "stylus_whitelist"

    // ==================================================================
    // 随手写 · 笔迹显示
    //
    // 画布挂在框架自己的手写窗口里（`InputMethodService.getStylusHandwritingWindow()`
    // 返回的就是框架的 `InkWindow`：透明、MATCH_PARENT、NOT_TOUCHABLE）。
    // 窗口本身看不见，**可见的只有容器里那一条横带** ——
    // 所以「书写区域高度」是那条带子的高度，不是窗口高度。
    // ==================================================================

    /**
     * 笔迹颜色（ARGB int）。
     *
     * 默认给 HyperOS 蓝：笔迹叠在**宿主应用**的内容上，深浅背景都可能遇到，
     * 纯黑在深色底上看不见、纯白在浅色底上看不见，所以默认用一个两侧都看得见的彩色。
     */
    const val STYLUS_INK_COLOR = "stylus_ink_color"

    /**
     * 默认笔迹色 `0xFF3482FF`。
     *
     * 用 `@JvmField val` 而不是 `const val`：`const` 的初始化式不接受
     * `0xFF3482FF.toInt()` 这类带方法调用的写法（`0xFF3482FF` 超出 Int 范围，
     * 在 Kotlin 里是 Long 字面量）。`@JvmField` 让 Java 侧照样能写成
     * `PrefKeys.STYLUS_INK_COLOR_DEFAULT`。
     */
    const val STYLUS_INK_COLOR_DEFAULT = 0xFF3482FF.toInt()

    /**
     * 笔迹线宽（**px**，不是 dp）。
     *
     * 画布是裸 Canvas，`Paint.strokeWidth` 本来就是 px；这条线画在系统的手写窗口上，
     * 不需要跟着密度缩放（而且这台机器 density 2.58，按 dp 走会粗得离谱）。
     */
    const val STYLUS_INK_WIDTH_PX = "stylus_ink_width_px"

    const val STYLUS_INK_WIDTH_DEFAULT = 4f
    const val STYLUS_INK_WIDTH_MIN = 1f
    const val STYLUS_INK_WIDTH_MAX = 12f

    // ==================================================================
    // 随手写 · 书写手势（圈选选中 / 划掉删除 / 尖尖插入 / 折线换行 / 短竖线连接·拆分）
    //
    // 识别不自己写：直接复用系统笔引擎里的
    // `com.miui.penengine.impl.algorithm.gesture.GestureFacade` ——
    // 它的 `getGoogleGestureResult(List<PointF>)` 会**直接返回框架的 HandwritingGesture**
    //（SelectGesture / InsertModeGesture / DeleteGesture / JoinOrSplitGesture / NewLine），
    // 我们再交给 `InputConnection.performHandwritingGesture()` 由宿主应用执行。
    //
    // ⚠ 这个门面构造时会给全局 P2PManager 注册 MotionPoint 解析器，与文字识别共用引擎状态；
    // 早先"每次抬笔都调它"导致识别越来越差。所以现在是**懒建 + 几何预筛**：
    // 只有形状上像手势的笔画才真正进这条路，正常写字完全不碰。
    // ==================================================================

    /** 书写手势总开关（默认关：它会改动宿主应用里的选区/文本，属于要用户明确开启的行为）。 */
    const val STYLUS_GESTURE_ENABLED = "stylus_gesture_enabled"

    // ==================================================================
    // 随手写 · 识别引擎
    //
    // 只用**系统笔引擎**（`/system_ext/framework/xiaomi-pencilengine-pad.jar`
    // + `/system_ext/etc/ocr_model.tflite`，见 [PencilEngine]）。
    //
    // 曾经还有一条「借小爱自带讯飞 HCR」的路线（反射它的混淆类 `v4.x`），已整体删除：
    // 那条路要吃小爱内部实现、随版本改名就断，而且和系统笔引擎抢同一份引擎状态。
    // ==================================================================

    // ==================================================================
    // 系统桌面 · 解锁平板负一屏（作用域 com.miui.home）
    //
    // 桌面是 Flutter AOT（libapp.so 里是 Dart 机器码），没有 Java 层可 hook，
    // 只能靠 native 注入改三处分支判定（src/main/cpp/home_unlock.cpp）。
    //
    // ⚠ 这个开关的状态**不能**只存在 RemotePreferences 里：桌面进程没有 ART，
    // 读不到 LSPosed 的远端配置。UI 侧每次改动都会同步写一份
    // `/sdcard/Android/media/<模块包名>/home_unlock.conf`，native 侧启动时读它。
    // ==================================================================

    /** 「解锁平板负一屏」总开关（默认关）。 */
    const val HOME_UNLOCK_ENABLED = "home_unlock_enabled"
    const val HOME_UNLOCK_ENABLED_DEFAULT = false

    /** 「解锁负一屏入口」：放开桌面设置里的智能助理设置入口（默认关）。 */
    const val HOME_ENTRY_ENABLED = "home_entry_enabled"
    const val HOME_ENTRY_ENABLED_DEFAULT = false

    /** 「平板端负一屏优化」总开关（默认关）：修复负一屏小部件网格并归一化桌面小部件占格。 */
    const val HOME_OPTIMIZE_ENABLED = "home_optimize_enabled"
    const val HOME_OPTIMIZE_ENABLED_DEFAULT = false

    /** 「解锁小部件堆叠」：放开平板下被禁用的负一屏小部件拖拽堆叠（默认关）。 */
    const val HOME_STACK_ENABLED = "home_stack_enabled"
    const val HOME_STACK_ENABLED_DEFAULT = false

    /**
     * 「解锁快捷功能入口」：在负一屏小部件选择器的「推荐」下面补回「快捷功能」
     * （1x1 快捷卡片）入口（默认关）。
     *
     * 宿主的 `PickerNavRepository` 只在折叠屏上往导航栏里加这个入口，
     * `PickerHomeFragment` 也只在非平板设备上创建对应的内容页。
     */
    const val HOME_SHORTCUT_ENTRY_ENABLED = "home_shortcut_entry_enabled"
    const val HOME_SHORTCUT_ENTRY_ENABLED_DEFAULT = false

    /**
     * 「解锁手机版小部件」：允许在平板负一屏的小部件选择器里拉取并添加手机版
     * （含手机端付费 MAML）小部件（默认关）。
     *
     * 宿主在平板上有四道限制，本开关统一放行：
     * 1. `CommonParamsUtil.a` 发出的 `terminal=pad`，服务端因此不下发手机版卡片；
     * 2. `MamlConfigUtil.f12234b` 仅在 `s.C()`（PHONE）时才置 true，
     *    导致 `supportPay` 参数恒为 false，付费小部件被服务端过滤；
     * 3. `MamlutilKt.themeManagerSupportPaidWidget` 依赖主题包元数据；
     * 4. `GridDisplayTransformer` 要求卡片带 `gridId >= 0`，手机版卡片无 gridId
     *    会被整批丢弃，需要回退 `DefaultDisplayTransformer`。
     */
    const val HOME_PHONE_WIDGETS_ENABLED = "home_phone_widgets_enabled"
    const val HOME_PHONE_WIDGETS_ENABLED_DEFAULT = false

    /**
     * 「适配手机版智能助理布局」：放宽负一屏底部弹层的手机宽度（默认开）。
     *
     * 手机版智能助理在平板上原生会放大且错位，因此开启「解锁平板负一屏」后默认启用；
     * 该开关独立于「解锁平板负一屏」总开关，总开关关闭时仍可单独设置。
     */
    const val HOME_ASSISTANT_LAYOUT_FIT = "home_assistant_layout_fit"
    const val HOME_ASSISTANT_LAYOUT_FIT_DEFAULT = true

    /**
     * 负一屏小部件缩放（%）。
     *
     * 100% 是平板优化后的默认大小；可调小或放大（50%–200%）。
     * 旧键 `home_widget_scale_percent` 直接存屏幕短边比例，已废弃。
     * 只在「平板端负一屏优化」打开时生效。
     */
    const val HOME_WIDGET_ZOOM_PERCENT = "home_widget_zoom_percent"
    const val HOME_WIDGET_ZOOM_DEFAULT = 100f
    const val HOME_WIDGET_ZOOM_MIN = 50f
    const val HOME_WIDGET_ZOOM_MAX = 200f

    /**
     * 系统桌面 Dock 右侧显示的最近任务数量（0..10，默认 10；0 关闭并隐藏分隔线）。
     *
     * 桌面 native 通过 home_unlock.conf 的 `home_dock_recent` 读取，重启桌面后生效。
     */
    const val HOME_DOCK_RECENT_COUNT = "home_dock_recent_count"
    const val HOME_DOCK_RECENT_DEFAULT = 3
    const val HOME_DOCK_RECENT_MIN = 0
    const val HOME_DOCK_RECENT_MAX = 10

    /** 「解锁 Dock 最近任务数量」总开关（默认关）。 */
    const val HOME_DOCK_RECENT_ENABLED = "home_dock_recent_enabled"
    const val HOME_DOCK_RECENT_ENABLED_DEFAULT = false

    /** 「Windows 风格底栏」：仅工作台模式底栏全宽、直角并紧贴屏幕底部（默认关）。 */
    const val HOME_DOCK_WINDOWS_STYLE_ENABLED = "home_dock_windows_style_enabled"
    const val HOME_DOCK_WINDOWS_STYLE_ENABLED_DEFAULT = false

    // ==================================================================
    // 带壳截图（作用域 com.miui.screenshot）
    //
    // 截图编辑页「带壳」按 Build.DEVICE 查一张硬编码的机型表（都是手机），
    // 平板（uke）查不到 → 按钮不出现。这里补一套平板壳素材并绕开机型判定。
    // ==================================================================

    /** 带壳截图总开关（默认关）。 */
    const val SCREENSHOT_SHELL_ENABLED = "screenshot_shell_enabled"
    const val SCREENSHOT_SHELL_ENABLED_DEFAULT = false

    /**
     * 带壳截图的后盖颜色（ARGB int）。默认白色，用 Miuix 取色器自己选。
     *
     * 壳素材本身是黑版（黑色玻璃 + 亮灰外缘/按键）；hook 拷贝素材时按这个颜色
     * 把「非黑」的像素（外缘线、按键）重新上色 —— 后盖色就是选出来的颜色。
     */
    const val SCREENSHOT_SHELL_COLOR = "screenshot_shell_color"
    const val SCREENSHOT_SHELL_COLOR_DEFAULT = 0xFFFFFFFF.toInt()  // 白
}
