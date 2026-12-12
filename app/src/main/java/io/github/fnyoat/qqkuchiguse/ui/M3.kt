/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
/*
 * qq-kuchiguse - Material You（M3）设计令牌与轻量 View 工厂。
 *
 * SPDX-License-Identifier: MPL-2.0
 */

package io.github.fnyoat.qqkuchiguse.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.graphics.Canvas
import android.graphics.Paint
import android.widget.TextView

/**
 * Material You（Material 3）色彩令牌。
 *
 * 整个模块只用系统 View，不引 androidx：设置页跑在 QQ 进程里，体积和类依赖都越少越好。
 *
 * - 启动器支持 Material You（Android 12+）时，从系统动态色板里取用户的壁纸主色，其余色位
 *   按「同色相 + M3 明度档位」派生，得到和系统一致的观感；
 * - 取不到（老系统，或 QQ 进程里模块资源被重映射）时退回 M3 baseline 紫色。
 *
 * 深浅模式跟系统走，不看模块自己的 values-night —— 托管 Activity 在 QQ 进程里拿到的是宿主
 * 的 Configuration，模块的 values-night 未必跟着切。
 */
data class M3Colors(
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val secondaryContainer: Int,
    val onSecondaryContainer: Int,
    val tertiaryContainer: Int,
    val onTertiaryContainer: Int,
    val error: Int,
    val errorContainer: Int,
    val onErrorContainer: Int,
    val surface: Int,
    val onSurface: Int,
    val surfaceVariant: Int,
    val onSurfaceVariant: Int,
    val surfaceContainerLowest: Int,
    val surfaceContainerLow: Int,
    val surfaceContainer: Int,
    val surfaceContainerHigh: Int,
    val surfaceContainerHighest: Int,
    val outline: Int,
    val outlineVariant: Int,
    val scrim: Int,
) {
    val dark: Boolean get() = luminance(surface) < 0.5

    companion object {
        /** 主题种子色：偏粉的 #D46A93，整套色位都从它派生。 */
        const val BASELINE_SEED = 0xFFD46A93.toInt()

        /** 能不能拿它当种子：必须不透明、不是纯黑/纯白，且有一点彩度。 */
        private fun isUsableSeed(c: Int): Boolean {
            if (Color.alpha(c) != 255) return false
            val hsv = FloatArray(3)
            Color.colorToHSV(c, hsv)
            return hsv[1] > 0.04f && hsv[2] in 0.08f..0.95f
        }

        /**
         * 读用户配置的种子色（[io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig.themeColor]）。
         *
         * 跑到 QQ 进程里时配置缓存已经就绪；独立进程（桌面说明页）读不到 QQ 的配置，
         * 这时退回默认粉色即可，不需要也不该去要存储权限。
         */
        fun of(context: Context): M3Colors {
            val seed = try {
                io.github.fnyoat.qqkuchiguse.config.ConfigBridge.current(context).themeColor
            } catch (t: Throwable) {
                0
            }
            val effectiveSeed = if (seed == 0) BASELINE_SEED else seed
            val dark = isDarkConfig(context.resources.configuration)
            // 一页设置要问几十次色板，每次重算 20 多个 HSV 转换 + 对比度太浪费；
            // 种子和深浅模式没变就复用上一次那份。
            val hit = cache
            if (hit != null && hit.seed == effectiveSeed && hit.dark == dark) return hit.colors
            val colors = of(effectiveSeed, dark)
            cache = CacheEntry(effectiveSeed, dark, colors)
            return colors
        }

        /**
         * [of] 的单槽缓存。
         *
         * 种子、深浅模式、色板打包成一个不可变对象用一次 volatile 写进去：分三个字段写的
         * 话，另一个线程可能读到「新色板 + 旧种子」的组合。色板本身不可变，共享是安全的。
         */
        private class CacheEntry(val seed: Int, val dark: Boolean, val colors: M3Colors)

        @Volatile
        private var cache: CacheEntry? = null

        /**
         * 按 seed 派生整套色板。
         *
         * 种子不合适（纯黑/纯白/近灰）时回落到 [BASELINE_SEED]，否则会得到一张没上色的页面。
         * 色相和彩度全部沿用种子，只有明度按深浅主题固定，所以整页的色调 = 种子色。
         */
        fun of(seed: Int, dark: Boolean, dynamic: Boolean = false): M3Colors {
            val safeSeed = if (isUsableSeed(seed)) seed else BASELINE_SEED
            val hsv = FloatArray(3)
            Color.colorToHSV(safeSeed, hsv)
            val hue = hsv[0]
            // 系统主色偶尔是灰白（单色壁纸），彩度压个下限，否则整页看起来像没上色。
            val sat = hsv[1].coerceIn(0.35f, 1f)
            fun neutral(v: Int, chroma: Float = 0.02f): Int =
                Color.HSVToColor(floatArrayOf(hue, chroma, v / 255f))
            fun tinted(v: Int, chroma: Float): Int =
                Color.HSVToColor(floatArrayOf(hue, (sat * chroma).coerceIn(0f, 1f), v / 255f))
            // 主色明度按主题固定：浅色压到能衬白字，深色提到能衬深字。色相和彩度一律沿用 seed，
            // 所以传入粉色 seed 时整页就是粉色，不会再被动态取色带回系统紫色。
            val primary = if (dark) tinted(200, 0.95f) else tinted(105, 1f)
            return M3Colors(
                primary = primary,
                onPrimary = if (contrast(primary, 0xFFFFFFFF.toInt()) >= 4.5f) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(),
                primaryContainer = tinted(if (dark) 70 else 225, 0.6f),
                onPrimaryContainer = tinted(if (dark) 230 else 30, 0.7f),
                secondaryContainer = tinted(if (dark) 62 else 230, 0.4f),
                onSecondaryContainer = tinted(if (dark) 228 else 30, 0.55f),
                tertiaryContainer = tinted(if (dark) 58 else 226, 0.45f),
                onTertiaryContainer = tinted(if (dark) 228 else 26, 0.6f),
                error = if (dark) 0xFFF2B8B5.toInt() else 0xFFBA1A1A.toInt(),
                errorContainer = if (dark) 0xFF93000A.toInt() else 0xFFFFDAD6.toInt(),
                onErrorContainer = if (dark) 0xFFFFDAD6.toInt() else 0xFF410002.toInt(),
                surface = tinted(if (dark) 16 else 252, 0.06f),
                onSurface = tinted(if (dark) 232 else 26, 0.12f),
                surfaceVariant = tinted(if (dark) 42 else 232, 0.18f),
                onSurfaceVariant = tinted(if (dark) 200 else 72, 0.2f),
                surfaceContainerLowest = tinted(if (dark) 8 else 255, 0.03f),
                surfaceContainerLow = tinted(if (dark) 20 else 248, 0.08f),
                surfaceContainer = tinted(if (dark) 26 else 243, 0.1f),
                surfaceContainerHigh = tinted(if (dark) 32 else 238, 0.12f),
                surfaceContainerHighest = tinted(if (dark) 38 else 232, 0.14f),
                outline = tinted(if (dark) 150 else 120, 0.25f),
                outlineVariant = tinted(if (dark) 62 else 200, 0.2f),
                scrim = if (dark) 0x99000000.toInt() else 0x52000000,
            )
        }

        @Suppress("unused")
        private fun of(context: Context, dark: Boolean): M3Colors {
            // 刻意不读系统动态取色：用户要的是固定粉色，壁纸是紫色时整页会跟着变紫。
            return of(BASELINE_SEED, dark)
        }

        private fun isDarkConfig(cfg: Configuration): Boolean =
            (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

        /**
         * Android 12+ 的 Material You 动态取色。
         *
         * 系统主题会把壁纸派生的主色挂在颜色资源上，不同版本分别叫
         * `system_accent1_200`（Material You 全套色位）和旧的 `accent_device_default_light`
         * （Android 8~11 的强调色）。整套读取包在 try 里：在 QQ 进程里 `Resources` 属于宿主，
         * 任何一次查表失败都不能让设置页崩。
         */
        @Suppress("unused")
        private fun dynamicSeed(context: Context): Int? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
            val r = context.resources
            return try {
                val names = listOf(
                    "system_accent1_300",
                    "system_accent1_200",
                    "system_accent1_400",
                    "accent_device_default_dark",
                )
                for (name in names) {
                    val id = r.getIdentifier(name, "color", "android")
                    if (id == 0) continue
                    val c = runCatching { r.getColor(id, null) }.getOrNull() ?: continue
                    // 纯黑/纯白说明这一档是中性色，拿它当种子会得到一张灰页。
                    if (Color.alpha(c) == 255 && c != Color.BLACK && c != Color.WHITE) return c
                }
                null
            } catch (_: Throwable) {
                null
            }
        }
    }
}

private fun luminance(c: Int): Double {
    fun lin(v: Int): Double {
        val s = v / 255.0
        return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
    }
    return 0.2126 * lin(Color.red(c)) + 0.7152 * lin(Color.green(c)) + 0.0722 * lin(Color.blue(c))
}

/** WCAG 对比度，1..21。 */
internal fun contrast(a: Int, b: Int): Float {
    val l1 = luminance(a)
    val l2 = luminance(b)
    return ((maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)).toFloat()
}

/** M3 圆角档位（dp）。 */
object Shape {
    const val XS = 4
    const val S = 8
    const val M = 12
    const val L = 16
    const val XL = 24
    const val XXL = 28
    const val PILL = 100
}

/** 4dp 栅格上的几个常用值。 */
object Dim {
    const val SCREEN_MARGIN = 16
    const val GAP = 12
    const val CARD_PAD_H = 8
    const val CARD_PAD_V = 6
    const val TOUCH_MIN = 48
}

/**
 * M3 文字语义类别（字号按 M3 type scale）。
 */
enum class TextStyle(val sizeSp: Float, val bold: Boolean, val extraLetterSpacing: Float = 0f) {
    HEADLINE_MEDIUM(28f, false),
    HEADLINE_SMALL(24f, false),
    TITLE_LARGE(22f, false, 0f),
    TITLE_MEDIUM(16f, true),
    TITLE_SMALL(14f, true),
    BODY_LARGE(16f, false, 0.5f),
    BODY_MEDIUM(14f, false, 0.25f),
    BODY_SMALL(12f, false, 0.4f),
    LABEL_LARGE(14f, true, 0.1f),
    LABEL_MEDIUM(12f, true, 0.5f),
    LABEL_SMALL(11f, true, 0.5f),
}

/** dp -> px。 */
/**
 * 屏幕密度缓存。
 *
 * [dp] 在设置页里一次构建要调几百次，每次 `resources.displayMetrics` 都是一次跨层调用，
 * 换算下来纯属重复劳动。缓存按 Resources 实例对比，换屏（新 Resources）时自动重取。
 *
 * 用 `HashMap`（很短的同步块）而不是单槽字段：设置页和悬浮面板同时在不同线程取密度时，
 * 单槽会互相覆盖，谁后写谁命中，另一个每次都得重新查一遍。
 */
private val densityCache = java.util.WeakHashMap<android.content.res.Resources, Float>()

/** 无锁快路径：上一次查的 Resources 和密度。绝大多数连续调用都是同一个 Resources。 */
@Volatile
private var lastDensityResources: android.content.res.Resources? = null
@Volatile
private var lastDensity: Float = 0f

fun Context.dp(v: Int): Int = (v * densityOf(resources)).toInt()

private fun densityOf(r: android.content.res.Resources): Float {
    if (lastDensityResources === r) return lastDensity
    val d = synchronized(densityCache) { densityCache.getOrPut(r) { r.displayMetrics.density } }
    lastDensity = d
    lastDensityResources = r
    return d
}

/**
 * 给 [activity] 的窗口配好状态栏/导航条：颜色跟页面底色一致，深浅模式下的图标反色。
 *
 * 不开 edge-to-edge：QQ 的宿主窗口自己处理 inset，模块页贴边会压在 QQ 的标题栏下面。
 *
 * 两处坑：
 * - `PhoneWindow.getInsetsController()`（即 `window.insetsController`）会在 decorView 还不存在时
 *   主动 `installDecor()`，MIUI 上 `getWindowInsetsController()` 读到 null 的 DecorView 直接 NPE，
 *   崩的是宿主进程（QQ）。所以只读 `decorView.windowInsetsController`，decor 不存在就不动 inset；
 * - 系统条颜色/图标的处理整体吞异常：这是纯装饰，不能因为它把设置页带崩。
 */
fun Activity.applySystemBars(c: M3Colors) {
    val w = window ?: return
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            w.statusBarColor = c.surface
            w.navigationBarColor = c.surface
        }
    }
    val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        // 注意用 decorView 自己的 controller，不碰 window.insetsController（会装 decor）。
        runCatching {
            w.decorView?.windowInsetsController?.setSystemBarsAppearance(if (c.dark) 0 else light, light)
        }
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        runCatching {
            var flags = if (c.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !c.dark) {
                flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
            @Suppress("DEPRECATION")
            w.decorView.systemUiVisibility = flags
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Drawable 小工具
// ---------------------------------------------------------------------------------------------

/** 实色圆角矩形。 */
fun Context.rounded(fill: Int, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = dp(radiusDp).toFloat()
    setColor(fill)
}

/** 圆角 + 1dp 描边。 */
fun Context.roundedOutlined(fill: Int, radiusDp: Int, stroke: Int): GradientDrawable =
    rounded(fill, radiusDp).apply { setStroke(dp(1).coerceAtLeast(1), stroke) }

/** 胶囊形。 */
fun Context.pill(fill: Int): GradientDrawable = rounded(fill, Shape.PILL)

/** 圆形。 */
fun Context.circle(fill: Int): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.OVAL
    setColor(fill)
}

/** 带透明度的同色。 */
fun withAlpha(c: Int, alpha: Int): Int = Color.argb(alpha, Color.red(c), Color.green(c), Color.blue(c))

/** M3 状态层：按下时罩一层 [rippleColor] 的涟漪（API 21+）。 */
fun ripple(content: android.graphics.drawable.Drawable, rippleColor: Int): android.graphics.drawable.Drawable =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
        RippleDrawable(ColorStateList.valueOf(rippleColor), content, null)
    } else {
        content
    }

// ---------------------------------------------------------------------------------------------
// 控件工厂
// ---------------------------------------------------------------------------------------------

/** 一个 [TextStyle] 的 TextView。 */
fun Context.text(text: CharSequence, style: TextStyle, color: Int): TextView =
    TextView(this).apply {
        setText(text)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, style.sizeSp)
        setTextColor(color)
        if (style.bold) setTypeface(Typeface.DEFAULT_BOLD)
        letterSpacing = style.extraLetterSpacing / 100f
    }

/** 主色标题（M3 headline）。 */
fun Context.headline(text: CharSequence, c: M3Colors): TextView =
    text(text, TextStyle.HEADLINE_MEDIUM, c.onSurface)

/**
 * M3 表面卡片。
 *
 * [container] 决定填充色位（默认 surfaceContainerLow，悬浮球/统计卡片用 High）。
 * 可点卡片自带涟漪。
 */
fun Context.card(
    c: M3Colors,
    container: Int = c.surfaceContainerLow,
    radiusDp: Int = Shape.L,
    onClick: (() -> Unit)? = null,
    padH: Int = Dim.CARD_PAD_H,
    padV: Int = Dim.CARD_PAD_V,
): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    val base = rounded(container, radiusDp)
    background = if (onClick != null) ripple(base, withAlpha(c.onSurface, 0x1A)) else base
    setPadding(dp(padH), dp(padV), dp(padH), dp(padV))
    if (onClick != null) {
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }
}

/** 分区小标题：放在卡片上方，主色 label。 */
fun Context.sectionLabel(text: CharSequence, c: M3Colors): TextView =
    text(text, TextStyle.LABEL_LARGE, c.primary).apply {
        setPadding(dp(4), dp(12), dp(4), dp(6))
    }

/**
 * M3 填充按钮。
 *
 * [tonal] 为 true 时是 secondary container 的 tonal 按钮；否则是主色填充按钮。
 */
fun Context.filledButton(
    text: String,
    c: M3Colors,
    tonal: Boolean = false,
    onClick: () -> Unit,
): TextView = TextView(this).apply {
    setText(text)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
    setTypeface(Typeface.DEFAULT_BOLD)
    setTextColor(if (tonal) c.onSecondaryContainer else c.onPrimary)
    gravity = Gravity.CENTER
    minimumHeight = dp(Dim.TOUCH_MIN)
    setPadding(dp(24), dp(12), dp(24), dp(12))
    background = ripple(
        rounded(if (tonal) c.secondaryContainer else c.primary, Shape.PILL),
        withAlpha(if (tonal) c.onSecondaryContainer else c.onPrimary, 0x1F),
    )
    isClickable = true
    isFocusable = true
    setOnClickListener { onClick() }
}

/** M3 描边按钮。 */
fun Context.outlinedButton(text: String, c: M3Colors, onClick: () -> Unit): TextView = TextView(this).apply {
    setText(text)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
    setTypeface(Typeface.DEFAULT_BOLD)
    setTextColor(c.primary)
    gravity = Gravity.CENTER
    minimumHeight = dp(Dim.TOUCH_MIN)
    setPadding(dp(24), dp(12), dp(24), dp(12))
    background = ripple(roundedOutlined(Color.TRANSPARENT, Shape.PILL, c.outline), withAlpha(c.primary, 0x14))
    isClickable = true
    isFocusable = true
    setOnClickListener { onClick() }
}

/** M3 文字按钮：无底色，只有主/危险色文字 + 涟漪。 */
fun Context.textButton(text: String, color: Int, onClick: () -> Unit): TextView = TextView(this).apply {
    setText(text)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
    setTypeface(Typeface.DEFAULT_BOLD)
    setTextColor(color)
    gravity = Gravity.CENTER
    minimumHeight = dp(Dim.TOUCH_MIN)
    setPadding(dp(16), dp(12), dp(16), dp(12))
    background = ripple(ColorDrawable(Color.TRANSPARENT), withAlpha(color, 0x24))
    isClickable = true
    isFocusable = true
    setOnClickListener { onClick() }
}

/**
 * M3 filled 输入框：surfaceContainerHighest 底 + 顶部 4dp 圆角 + 底部 1dp 线。
 *
 * 不用 TextInputLayout 是刻意的：模块不带 androidx（见 [M3Colors] 文件头）。
 */
fun Context.textField(c: M3Colors, hint: String?, multiline: Boolean = false): EditText =
    EditText(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(c.onSurface)
        setHintTextColor(c.onSurfaceVariant)
        setHint(hint)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        if (multiline) {
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        } else {
            maxLines = 1
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        background = GradientDrawable().apply {
            // 只画描边、不填充：就是 M3 filled 输入框那条底部指示线（未聚焦时用 outline 色）。
            shape = GradientDrawable.RECTANGLE
            val r = dp(Shape.XS).toFloat()
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setStroke(dp(1).coerceAtLeast(1), c.outline)
            setColor(android.graphics.Color.TRANSPARENT)
        }
    }

/**
 * M3 开关。
 *
 * **不要用 `Switch` + `trackDrawable`/`thumbDrawable`**：不同 ROM（MIUI、ColorOS）的
 * Switch 实现会用它自己的 tint / `mThumbDrawable` 路径覆盖掉 Drawable，tint 一透明或
 * Drawable 被重设，轨道和滑块就整个画不出来——用户看到的就是「开关行只有文字、右边一片空」。
 *
 * 所以改成自绘的 [M3SwitchView]，外观完全由我们控制。它不继承 Switch，见下方类的注释。
 */
fun Context.m3Switch(c: M3Colors, checked: Boolean): M3SwitchView =
    M3SwitchView(this, c).apply { isChecked = checked }

/**
 * M3 开关控件本体：自绘，静态外观，不做位移动画。
 *
 * 尺寸按 Material 3 规格：轨道 52×32dp、圆角 16dp；滑块直径 24dp，选中靠右、未选中靠左，
 * 内边距 4dp；选中时轨道 primary + 滑块 onPrimary，未选中时轨道 surfaceContainerHighest +
 * 2dp 描边 outline、滑块 outline。滑块外圈画一层低透明度大圆（≈16dp 光环），在浅色卡片
 * 上也有边界感，这是之前那种"光秃秃"的观感的主要差别。
 *
 * 不用原生 [android.widget.Switch]：MIUI / ColorOS 会按自己的 tint 重新着色轨道和滑块，
 * 在 QQ 进程里经常直接画不出来。
 */
class M3SwitchView(context: Context, private val c: M3Colors) : View(context) {

    private val trackOn = c.primary
    private val trackOff = c.surfaceContainerHighest
    private val borderOff = c.outline
    private val thumbOn = c.onPrimary
    private val thumbOff = c.outline
    private val haloOff = withAlpha(c.outline, 0x1F)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(2f)
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    var isChecked: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private fun dpF(v: Float): Float = v * resources.displayMetrics.density

    // 尺寸比 M3 默认小 20%：轨道 42×26dp、滑块 20dp、内边距 3dp，避免在紧凑卡片里显得笨重。
    private val trackW = dpF(42f)
    private val trackH = dpF(26f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wantedW = dpF(50f).toInt()
        val wantedH = dpF(32f).toInt()
        setMeasuredDimension(
            resolveSize(wantedW, widthMeasureSpec),
            resolveSize(wantedH, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = resources.displayMetrics.density
        val trackW = this.trackW
        val trackH = this.trackH
        val left = (width - trackW) / 2f
        val top = (height - trackH) / 2f
        val right = left + trackW
        val bottom = top + trackH
        val radius = trackH / 2f

        // 轨道
        trackPaint.color = if (isChecked) trackOn else trackOff
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, trackPaint)
        if (!isChecked) {
            // 描边画在轨道内侧半线宽处，圆角与轨道一致
            val inset = strokePaint.strokeWidth / 2f
            strokePaint.color = borderOff
            canvas.drawRoundRect(
                left + inset, top + inset, right - inset, bottom - inset,
                radius - inset, radius - inset, strokePaint,
            )
        }

        // 滑块：直径 20dp，左右内边距 3dp
        val thumbD = 20f * d
        val pad = 3f * d
        val cx = if (isChecked) right - pad - thumbD / 2f else left + pad + thumbD / 2f
        val cy = (height / 2f)
        if (!isChecked) {
            // 未选中时滑块外一圈低透明度光环，避免直接贴在描边轨道上看不清
            canvas.drawCircle(cx, cy, thumbD / 2f + 2f * d, haloPaint)
        }
        thumbPaint.color = if (isChecked) thumbOn else thumbOff
        canvas.drawCircle(cx, cy, thumbD / 2f, thumbPaint)
    }
}

/**
 * M3 开关行：左边标题（可带一行说明），右边开关。整行都能点，点哪儿都切换。
 *
 * 返回的 Switch 在 `tag` 里挂着，调用方要再改监听时自己取。
 */
fun Context.switchRow(
    c: M3Colors,
    label: CharSequence,
    checked: Boolean,
    hint: CharSequence? = null,
    onChange: (Boolean) -> Unit,
): LinearLayout {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(Dim.TOUCH_MIN)
        setPadding(0, dp(4), 0, dp(4))
    }
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    col.addView(text(label, TextStyle.BODY_LARGE, c.onSurface))
    if (!hint.isNullOrEmpty()) {
        col.addView(text(hint, TextStyle.BODY_SMALL, c.onSurfaceVariant).apply { setPadding(0, dp(2), 0, 0) })
    }
    val sw = m3Switch(c, checked)
    sw.isClickable = false
    sw.isFocusable = false
    row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    row.addView(sw, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    row.isClickable = true
    row.isFocusable = true
    row.tag = sw
    row.setOnClickListener {
        val next = !sw.isChecked
        sw.isChecked = next
        onChange(next)
    }
    return row
}

/**
 * M3 分段按钮组（segmented button）：一排胶囊，选中段 primaryContainer。
 *
 * 返回容器；[onSelect] 带下标，调用方负责记住当前选中并重画（或就地更新外观）。
 */
fun Context.segmented(
    c: M3Colors,
    labels: List<CharSequence>,
    selected: Int,
    onSelect: (Int) -> Unit,
): LinearLayout {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        background = ripple(roundedOutlined(Color.TRANSPARENT, Shape.PILL, c.outline), withAlpha(c.primary, 0x10))
    }
    labels.forEachIndexed { i, label ->
        val seg = text(label, if (i == selected) TextStyle.LABEL_LARGE else TextStyle.LABEL_MEDIUM,
            if (i == selected) c.onPrimaryContainer else c.onSurfaceVariant)
        seg.gravity = Gravity.CENTER
        seg.minimumHeight = dp(36)
        seg.setPadding(dp(4), dp(8), dp(4), dp(8))
        seg.isClickable = true
        seg.isFocusable = true
        seg.background = if (i == selected) rounded(c.primaryContainer, Shape.PILL) else null
        seg.setOnClickListener { onSelect(i) }
        row.addView(seg, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
    // 记住颜色和项数，切换选中项时就地重排，不用整页重建。放进弱引用表而不是 View.tag：
    // tag 在这套界面里已经被开关行占着用，不该跟别的用途抢。
    segmentedStates[row] = SegmentedState(labels.size, c)
    return row
}

/** [segmented] 就地更新选中项需要的东西。 */
private class SegmentedState(val count: Int, val c: M3Colors)

/** 分段按钮组 → 重建用的状态。弱引用，View 被丢弃时条目自动消失。 */
private val segmentedStates =
    java.util.Collections.synchronizedMap(java.util.WeakHashMap<LinearLayout, SegmentedState>())

/**
 * 就地切换分段按钮的选中项（不重建整页）。
 *
 * 统计页的「今天/近7天/近30天/总历史」每点一下都整页重建的话，要重新创建上百个 View；
 * 这里只改四个标签的字重、颜色和底色。
 */
fun LinearLayout.selectSegment(index: Int) {
    val state = segmentedStates[this] ?: return
    for (i in 0 until minOf(childCount, state.count)) {
        val seg = getChildAt(i) as? android.widget.TextView ?: continue
        val on = i == index
        seg.setTextSize(
            android.util.TypedValue.COMPLEX_UNIT_SP,
            if (on) TextStyle.LABEL_LARGE.sizeSp else TextStyle.LABEL_MEDIUM.sizeSp,
        )
        seg.setTextColor(if (on) state.c.onPrimaryContainer else state.c.onSurfaceVariant)
        seg.background = if (on) seg.context.rounded(state.c.primaryContainer, Shape.PILL) else null
    }
}

/**
 * 弹出一个 M3 对话框：surfaceContainerHigh 圆角卡片，标题 + 内容 + 右对齐文字按钮。
 *
 * 不用 AlertDialog：它的标题区、按钮区在宿主主题下会走 QQ 的样式，自定义视图也没有
 * 圆角卡片。这里统一按 Material 3 的对话框规格排。
 *
 * [buttons] 从右往左排，所以列表约定「最后一个才是主操作」——为了方便调用方按
 * 「次要在前、主操作在后」的自然顺序写。点击后先执行回调再关闭。
 */
fun showM3Dialog(context: Context, c: M3Colors, title: CharSequence?, content: View, buttons: List<Pair<CharSequence, () -> Unit>>): Dialog {
    val d = Dialog(context)
    d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
    val section = title?.let { context.text(it, TextStyle.HEADLINE_SMALL, c.onSurface) }
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = context.dp(Shape.XXL).toFloat()
            setColor(c.surfaceContainerHigh)
        }
        setPadding(context.dp(24), context.dp(24), context.dp(24), context.dp(16))
        if (section != null) addView(section)
        addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = if (section != null) context.dp(16) else 0
        })
    }
    val actionRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
    }
    // 主操作在最右：倒序加。
    buttons.asReversed().forEach { (label, action) ->
        actionRow.addView(context.textButton(label.toString(), c.primary) { d.dismiss(); action() }.apply {
            minWidth = context.dp(64)
        })
    }
    root.addView(actionRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = context.dp(16)
    })
    val scroll = ScrollView(context).apply {
        isFillViewport = true
        addView(root)
    }
    d.setContentView(scroll)
    d.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setLayout(
            (context.resources.displayMetrics.widthPixels * 0.92f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
        )
    }
    d.show()
    return d
}
