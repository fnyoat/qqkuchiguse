/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
/*
 * qq-kuchiguse - 给发出的 QQ 消息追加口癖（前缀/后缀）的独立 Xposed 模块设置页。
 *
 * SPDX-License-Identifier: MPL-2.0
 */

package io.github.fnyoat.qqkuchiguse

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import io.github.fnyoat.qqkuchiguse.config.AffixItem
import io.github.fnyoat.qqkuchiguse.config.AffixKind
import io.github.fnyoat.qqkuchiguse.config.CaptionKind
import io.github.fnyoat.qqkuchiguse.config.CaptionKindConfig
import io.github.fnyoat.qqkuchiguse.config.CaptionMode
import io.github.fnyoat.qqkuchiguse.config.ConfigBridge
import io.github.fnyoat.qqkuchiguse.config.ImageDescMode
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.config.ListMode
import io.github.fnyoat.qqkuchiguse.config.PanguMode
import io.github.fnyoat.qqkuchiguse.config.Replacement
import io.github.fnyoat.qqkuchiguse.config.Scope
import io.github.fnyoat.qqkuchiguse.config.StatisticsStore
import io.github.fnyoat.qqkuchiguse.engine.KuchiguseEngine
import io.github.fnyoat.qqkuchiguse.hook.KuchiguseCore
import io.github.fnyoat.qqkuchiguse.ui.Dim
import io.github.fnyoat.qqkuchiguse.ui.M3Colors
import io.github.fnyoat.qqkuchiguse.ui.M3SwitchView
import io.github.fnyoat.qqkuchiguse.ui.m3Switch
import io.github.fnyoat.qqkuchiguse.ui.Shape
import io.github.fnyoat.qqkuchiguse.ui.TextStyle
import io.github.fnyoat.qqkuchiguse.ui.applySystemBars
import io.github.fnyoat.qqkuchiguse.ui.card
import io.github.fnyoat.qqkuchiguse.ui.circle
import io.github.fnyoat.qqkuchiguse.ui.dp
import io.github.fnyoat.qqkuchiguse.ui.filledButton
import io.github.fnyoat.qqkuchiguse.ui.outlinedButton
import io.github.fnyoat.qqkuchiguse.ui.ripple
import io.github.fnyoat.qqkuchiguse.ui.rounded
import io.github.fnyoat.qqkuchiguse.ui.roundedOutlined
import io.github.fnyoat.qqkuchiguse.ui.sectionLabel
import io.github.fnyoat.qqkuchiguse.ui.segmented
import io.github.fnyoat.qqkuchiguse.ui.selectSegment
import io.github.fnyoat.qqkuchiguse.ui.showM3Dialog
import io.github.fnyoat.qqkuchiguse.ui.switchRow
import io.github.fnyoat.qqkuchiguse.ui.text
import io.github.fnyoat.qqkuchiguse.ui.textButton
import io.github.fnyoat.qqkuchiguse.ui.textField
import io.github.fnyoat.qqkuchiguse.ui.withAlpha
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 独立设置页。从桌面图标启动，编辑后写进 QQ 自己的 external files dir
 * 里的配置文件（见 [ConfigBridge]）。
 *
 * 模块 App 不常驻、不轮询、不推送：用户打开才运行，写完就退出。
 * QQ 进程在**启动时**读一次配置并缓存；改动何时生效由用户在悬浮面板
 * 点「立刻重载配置」决定。
 *
 * 界面是 Material You（M3）风格，令牌与控件工厂见 [io.github.fnyoat.qqkuchiguse.ui.M3]。
 * 页面结构：
 *
 * - **目录页**：大标题 + 总开关卡片 + 分组入口列表（list item）+ 单个「保存」按钮；
 * - **分类页**：返回 + 标题（top app bar），下面是若干 section，每个 section 是
 *   一个小标题 + 一张 M3 卡片；页面底部的保存按钮悬浮常驻（底部栏）。
 */
class SettingsActivity : Activity() {

    private companion object {
        const val LOGTAG = "KuchiguseSettings"
        const val REQ_EXPORT = 101
        const val REQ_IMPORT = 102
    }

    private lateinit var c: M3Colors
    private lateinit var root: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var titleBar: LinearLayout
    private lateinit var bottomBar: LinearLayout

    private lateinit var enableSwitch: M3SwitchView
    private lateinit var probabilityEdit: EditText
    private lateinit var lengthGateEdit: EditText
    private lateinit var gradientEdit: EditText
    private lateinit var scopeWholeSwitch: M3SwitchView
    private lateinit var ignoreUrlSwitch: M3SwitchView
    private lateinit var ignoreIpv4Switch: M3SwitchView
    private lateinit var ignoreEmojiSwitch: M3SwitchView
    private lateinit var hideSessionNumberSwitch: M3SwitchView
    private lateinit var ignoreRandomSwitch: M3SwitchView
    private lateinit var commandIgnoreSwitch: M3SwitchView
    private lateinit var strongIgnoreSwitch: M3SwitchView
    private lateinit var suffixBlockKeywordsEdit: EditText
    private lateinit var botPeriodEdit: EditText
    private lateinit var antithesisSwitch: M3SwitchView
    private lateinit var hourWeekView: HourBarView
    private lateinit var statsCardsContainer: LinearLayout
    /** 当前选中的统计时间窗口下标（0..3）。 */
    private var statsTabSelected: Int = 0
    /** 近7日频率图当前选中：-1=7天总览（平均），>=0 表示第几个日期。 */
    private var weekDaySelected: Int = -1
    private lateinit var floatSwitch: M3SwitchView
    private lateinit var blockKeywordsEdit: EditText
    private lateinit var imageDescSwitch: M3SwitchView
    private lateinit var imageDescKindBox: LinearLayout
    private val captionKindViews = mutableMapOf<CaptionKind, CaptionKindViews>()
    private lateinit var imageDescPublicBox: LinearLayout

    /** 随机底句表在设置页上只占一行，表本身在 dialog 里。 */
    private lateinit var imageDescBaseBox: LinearLayout

    private lateinit var testerInput: EditText
    private lateinit var testerButton: TextView
    private lateinit var lengthCurve: LengthCurveView
    private val mainHandler = Handler(Looper.getMainLooper())
    private var testerActive = false
    private var testerOriginal: String = ""
    private lateinit var stabilityEdit: EditText
    private lateinit var stabilityMinGuaranteedEdit: EditText
    private lateinit var lengthAutoAdjustPoolSwitch: M3SwitchView
    private lateinit var floatSizeEdit: EditText
    private lateinit var floatAlphaEdit: EditText

    private lateinit var affixNote: TextView
    private lateinit var affixContainer: LinearLayout
    private lateinit var affixRepeatPenaltyEdit: EditText
    private lateinit var allowPrefixSuffixTogether: M3SwitchView
    private lateinit var panguRow: View
    private lateinit var panguValue: TextView

    /** 弹框里三行的顺序，勾选和回填都按这个下标走。 */
    private val panguOrder = listOf(PanguMode.OFF, PanguMode.AFFIX, PanguMode.WHOLE_MESSAGE)

    /** 弹框里三行的顺序，勾选和回填都按这个下标走。 */
    private val imageDescOrder = listOf(ImageDescMode.OFF, ImageDescMode.DEDICATED, ImageDescMode.MAIN)
    private lateinit var affixSpaceLatinLatin: M3SwitchView
    private lateinit var botChinesePeriod: M3SwitchView
    private lateinit var lineEndsSentence: M3SwitchView
    private lateinit var affixTailTilde: M3SwitchView

    /** 去掉多余的 .0，整数就显示整数。 */
    private fun formatPercent(v: Double): String =
        if (v == Math.floor(v) && !v.isInfinite()) v.toInt().toString() else v.toString()
    private lateinit var replacementContainer: LinearLayout

    /** 哪些页面还有没保存的改动；保存 / 重读 / 导入后清空。 */
    private val dirtyPages = mutableSetOf<Page>()

    /**
     * 从磁盘回填 [current] 时置位：那不算用户的改动，别把保存按钮和星号弹出来。
     * 所有「程序自己写 current」的地方都要包一层。
     */
    private var loadingConfig = false

    private var current: KuchiguseConfig = KuchiguseConfig()
        set(value) {
            field = value
            if (!loadingConfig) markDirty()
        }

    /** 顶栏标题 / 底部保存按钮的引用：改动发生时只更新这两处，不重画整页。 */
    private var pageTitleView: TextView? = null
    private var saveButton: View? = null

    /** 读盘结果；Unreadable 时界面必须明确提示「下面不是 QQ 正在用的配置」。 */
    private var configLoad: ConfigBridge.Load = ConfigBridge.Load.Missing

    override fun onCreate(savedInstanceState: Bundle?) {
        // Intent 已被 ActProxy 换成 QQ 的 stub，ActivityThread 取到的是 stub 的
        // theme，界面会退回老 Android 观感。必须在任何 getString / setContentView
        // 之前换成我们自己的主题；此时 ActProxy 已在 callActivityOnCreate 里把模块
        // 资源挂上，所以这个 style 能被解析到。
        setTheme(R.style.Theme_Kuchiguse)
        super.onCreate(savedInstanceState)
        c = M3Colors.of(this)
        title = getString(R.string.settings_title)
        configLoad = ConfigBridge.load(ConfigBridge.appFile(this))
        loadingConfig = true
        current = (configLoad as? ConfigBridge.Load.Ok)?.cfg ?: KuchiguseConfig()
        loadingConfig = false
        setContentView(buildShell())
        applySystemBars(c)
    }

    /** 页面标识：目录 + 各分类页。 */
    private enum class Page(val titleRes: Int) {
        INDEX(R.string.ui_app_name),
        TESTER(R.string.nav_page_tester),
        GENERAL(R.string.nav_page_general),
        AFFIX(R.string.nav_page_affix),
        IMAGE(R.string.nav_page_image),
        SESSION(R.string.nav_page_session),
        IGNORE(R.string.nav_page_ignore),
        FLOAT(R.string.nav_page_float),
        STATS(R.string.nav_page_stats),
        THEME(R.string.nav_page_theme),
        CONFIG(R.string.nav_page_config),
        ABOUT(R.string.nav_page_about),
    }

    private var currentPage: Page = Page.INDEX

    // -----------------------------------------------------------------------------------------
    // 骨架：状态栏底色 + 竖向三段（标题栏 / 滚动内容 / 底部操作栏）
    // -----------------------------------------------------------------------------------------

    private fun buildShell(): View {
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.surface)
        }
        titleBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(16), dp(10))
        }
        shell.addView(titleBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        scroll = ScrollView(this).apply {
            isFillViewport = true
            setClipToPadding(false)
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Dim.SCREEN_MARGIN), 0, dp(Dim.SCREEN_MARGIN), dp(24))
        }
        scroll.addView(root, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        shell.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Dim.SCREEN_MARGIN), dp(8), dp(Dim.SCREEN_MARGIN), dp(12))
        }
        shell.addView(bottomBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // 主题色改完会重建整个 shell，这时要回到用户所在的页面，而不是弹回目录。
        showPage(currentPage)
        return shell
    }

    /**
     * 切换当前显示的页面：清空 [root] 并按 [page] 重建。每次从 [current] 读值回填，
     * 所有控件在改动时都即时写回 [current]（见各控件绑定的 listener / TextWatcher），
     * 所以来回切页不会丢未保存的编辑。
     */
    private fun showPage(page: Page) {
        // 离开检测器页时把预览态清掉，免得切回来还带着上一份高亮/锁定。
        if (currentPage == Page.TESTER && page != Page.TESTER) {
            testerActive = false
            testerOriginal = ""
        }
        currentPage = page
        titleBar.removeAllViews()
        root.removeAllViews()
        bottomBar.removeAllViews()
        scroll.scrollTo(0, 0)
        renderTopBar(page)
        if (configLoad is ConfigBridge.Load.Unreadable) {
            root.addView(configUnreadableBanner(), MATCH_LP())
        }
        if (page == Page.INDEX) {
            buildIndexPage()
        } else {
            buildPageBody(page)
            renderSaveBar()
        }
        updateDirtyUi()
    }

    private fun MATCH_LP() = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

    /** 顶栏：目录页是纯标题；分类页左边返回箭头、右边标题。 */
    private fun renderTopBar(page: Page) {
        pageTitleView = null
        if (page != Page.INDEX) {
            titleBar.addView(iconButton("←", getString(R.string.nav_back)) { showPage(Page.INDEX) })
            val titleView = text(getString(page.titleRes), TextStyle.TITLE_LARGE, c.onSurface)
            pageTitleView = titleView
            titleBar.addView(
                titleView,
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(4) },
            )
        } else {
            titleBar.addView(
                text(getString(R.string.ui_app_name), TextStyle.TITLE_LARGE, c.onPrimaryContainer).apply {
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
        }
    }

    /** 圆形图标按钮（返回箭头等），触控目标至少 48dp。 */
    private fun iconButton(glyph: String, description: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = glyph
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 22f)
            setTextColor(c.onSurfaceVariant)
            gravity = Gravity.CENTER
            contentDescription = description
            background = ripple(circle(Color.TRANSPARENT), withAlpha(c.onSurface, 0x1A))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(dp(Dim.TOUCH_MIN), dp(Dim.TOUCH_MIN))
            setOnClickListener { onClick() }
        }

    /** 底部「保存」栏：只在有未保存改动时才出现。 */
    private fun renderSaveBar() {
        val button = filledButton(getString(R.string.save), c) { save() }
        saveButton = button
        bottomBar.addView(button, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    /** 记下当前页有未保存改动（[current] 的 setter 会调用）。 */
    private fun markDirty() {
        if (dirtyPages.add(currentPage)) updateDirtyUi()
    }

    /**
     * 只刷新和「有没有改动」有关的两处：顶栏标题的星号/斜体、底部保存按钮的显隐。
     * 不重建页面，否则用户正在输入的框会被换掉。
     */
    private fun updateDirtyUi() {
        val pageDirty = dirtyPages.contains(currentPage)
        pageTitleView?.let { title ->
            if (currentPage != Page.INDEX) {
                title.text = getString(currentPage.titleRes) + if (pageDirty) " *" else ""
                title.setTypeface(title.typeface, if (pageDirty) Typeface.ITALIC else Typeface.NORMAL)
            }
        }
        val anyDirty = dirtyPages.isNotEmpty()
        saveButton?.visibility = if (anyDirty) View.VISIBLE else View.GONE
        if (::bottomBar.isInitialized) {
            bottomBar.visibility = if (anyDirty) View.VISIBLE else View.GONE
        }
    }

    override fun onBackPressed() {
        // 分类页里按返回回到目录；目录页交给系统默认（退出设置页）。
        if (currentPage != Page.INDEX) {
            showPage(Page.INDEX)
            return
        }
        super.onBackPressed()
    }

    // -----------------------------------------------------------------------------------------
    // 目录页
    // -----------------------------------------------------------------------------------------

    /** 目录页：模块标题 + 总开关 + 分类入口卡片 + 保存/重新读取。 */
    private fun buildIndexPage() {
        root.addView(
            text(getString(R.string.nav_index_subtitle), TextStyle.BODY_LARGE, c.onSurfaceVariant).apply {
                setPadding(0, dp(4), 0, dp(12))
            },
            MATCH_LP(),
        )

        // 总开关放目录最顶：大卡片，标题 + 说明 + 开关，一眼看到、随手关掉整个插件。
        val enableCard = card(c, container = c.primaryContainer).apply {
            val head = LinearLayout(this@SettingsActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val col = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL }
            col.addView(text(getString(R.string.enable_module), TextStyle.TITLE_LARGE, c.onPrimaryContainer))
            val summary = text(
                getString(if (current.enabled) R.string.ui_enabled_summary_on else R.string.ui_enabled_summary_off),
                TextStyle.BODY_MEDIUM, c.onPrimaryContainer,
            )
            col.addView(summary)
            enableSwitch = m3Switch(c, current.enabled)
            head.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            head.addView(enableSwitch, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(head)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val next = !current.enabled
                current = current.copy(enabled = next)
                enableSwitch.isChecked = next
                summary.setText(if (next) R.string.ui_enabled_summary_on else R.string.ui_enabled_summary_off)
            }
        }
        root.addView(enableCard, MATCH_LP())

        // 分组入口：每组一张低层容器卡片，里面是 list item。
        val groups = listOf(
            R.string.ui_group_message to listOf(
                Page.TESTER, Page.GENERAL, Page.AFFIX, Page.IMAGE,
            ),
            R.string.ui_group_scope to listOf(
                Page.SESSION, Page.IGNORE,
            ),
            R.string.ui_group_app to listOf(
                Page.FLOAT, Page.STATS, Page.THEME, Page.CONFIG, Page.ABOUT,
            ),
        )
        groups.forEach { (titleRes, pages) ->
            root.addView(sectionLabel(getString(titleRes), c), MATCH_LP())
            val groupCard = card(c, container = c.surfaceContainerLow, padV = dp(6), padH = dp(8))
            pages.forEachIndexed { i, page ->
                if (i > 0) {
                    groupCard.addView(
                        View(this).apply {
                            setBackgroundColor(c.outlineVariant)
                            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                                leftMargin = dp(Dim.CARD_PAD_H)
                            }
                        },
                    )
                }
                groupCard.addView(navItem(page), MATCH_LP())
            }
            root.addView(groupCard, MATCH_LP())
        }

        root.addView(
            outlinedButton(getString(R.string.reload_config_label), c) { reloadFromDisk() },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(20) },
        )
        // 目录页也放保存：用户可能只改了总开关就退出。
        renderSaveBar()
    }

    /** 目录里一个分类入口（M3 list item）：图标圈 + 标题 + 条数 + 箭头。 */
    private fun navItem(page: Page): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(12), dp(8), dp(8), dp(8))
            background = ripple(rounded(Color.TRANSPARENT, Shape.S), withAlpha(c.onSurface, 0x1A))
            isClickable = true
            isFocusable = true
            setOnClickListener { showPage(page) }
        }
        val badge = TextView(this).apply {
            text = navIcon(page)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(c.onSecondaryContainer)
            gravity = Gravity.CENTER
            background = circle(c.secondaryContainer)
        }
        row.addView(badge, LinearLayout.LayoutParams(dp(40), dp(40)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // 有未保存改动的页：标题加星号并斜体，一眼看出改过哪一页。
        val pageDirty = dirtyPages.contains(page)
        val titleView = text(
            getString(page.titleRes) + if (pageDirty) " *" else "",
            TextStyle.TITLE_MEDIUM,
            c.onSurface,
        )
        if (pageDirty) titleView.setTypeface(titleView.typeface, Typeface.ITALIC)
        col.addView(titleView)
        // 检测器、配置、关于这三页不显示「N 项设置」：它们不是一组开关。
        if (page != Page.TESTER && page != Page.CONFIG && page != Page.ABOUT) {
            col.addView(
                text(getString(R.string.ui_category_subtitle, countFor(page)), TextStyle.BODY_SMALL, c.onSurfaceVariant),
            )
        }
        row.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(16) })
        row.addView(
            text("›", TextStyle.TITLE_LARGE, c.onSurfaceVariant).apply { setPadding(dp(8), 0, dp(8), 0) },
        )
        return row
    }

    /** 目录 item 上的小图标（纯文字，不引矢量资源）。 */
    private fun navIcon(page: Page): String = when (page) {
        Page.TESTER -> "⌁"
        Page.GENERAL -> "%"
        Page.AFFIX -> "字"
        Page.IMAGE -> "▣"
        Page.SESSION -> "☷"
        Page.IGNORE -> "⊘"
        Page.FLOAT -> "●"
        Page.STATS -> "▥"
        Page.THEME -> "◐"
        Page.CONFIG -> "⚙"
        Page.ABOUT -> "ⓘ"
        Page.INDEX -> "■"
    }

    /** 目录上每类显示「N 项设置」。只是大致条目数，帮助用户判断这页有多长。 */
    private fun countFor(page: Page): Int = when (page) {
        Page.TESTER -> 1
        Page.GENERAL -> 8
        Page.AFFIX -> 4 + current.affixes.size + current.replacements.size
        Page.IMAGE -> 1 + CaptionKind.entries.size
        Page.SESSION -> 4
        Page.IGNORE -> 3 + current.blockKeywords.size + current.suffixBlockKeywords.size
        Page.FLOAT -> 3
        Page.STATS -> (if (current.statisticsEnabled) 1 else 0) + (if (current.statsHourlyEnabled) 1 else 0)
        Page.THEME -> 2
        Page.CONFIG -> 4
        Page.ABOUT -> 2
        Page.INDEX -> 0
    }

    private fun buildPageBody(page: Page) {
        when (page) {
            Page.TESTER -> buildTesterPage()
            Page.GENERAL -> buildGeneralPage()
            Page.AFFIX -> buildAffixPage()
            Page.IMAGE -> buildImagePage()
            Page.SESSION -> buildSessionPage()
            Page.IGNORE -> buildIgnorePage()
            Page.FLOAT -> buildFloatPage()
            Page.STATS -> buildStatsPage()
            Page.THEME -> buildThemePage()
            Page.CONFIG -> buildConfigPage()
            Page.ABOUT -> buildAboutPage()
            Page.INDEX -> Unit
        }
    }

    // -----------------------------------------------------------------------------------------
    // M3 小部件
    // -----------------------------------------------------------------------------------------

    /** section = 小标题 + 卡片。卡片内容建在 [fill] 里。 */
    private fun section(titleRes: Int?, fill: (LinearLayout) -> Unit): LinearLayout {
        if (titleRes != null) root.addView(sectionLabel(getString(titleRes), c), MATCH_LP())
        val card = card(c)
        card.layoutParams = MATCH_LP().apply { if (titleRes == null) topMargin = dp(4) }
        fill(card)
        root.addView(card)
        return card
    }

    /** 卡片里的一行字段标签。 */
    private fun field(text: String): TextView =
        text(text, TextStyle.LABEL_MEDIUM, c.onSurfaceVariant).apply {
            setPadding(0, dp(8), 0, dp(4))
        }

    /** 卡片里的说明小字。 */
    private fun caption(text: String): TextView =
        text(text, TextStyle.BODY_SMALL, c.onSurfaceVariant).apply {
            setPadding(0, dp(4), 0, 0)
        }

    /** 单行文本输入。 */
    private fun fieldInput(initial: String): EditText = textField(c, null).apply { setText(initial) }

    /** 多行文本输入。 */
    private fun fieldMultiline(initial: String, hint: String? = null): EditText =
        textField(c, hint, multiline = true).apply { setText(initial) }

    /** 一个把输入即时写进 [current] 的 TextWatcher。 */
    private fun textWatcher(onValue: (String) -> Unit): TextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = onValue(s?.toString().orEmpty())
    }

    /** 卡片里的可点行（点开 dialog）：标题 + 当前值 + 箭头。 */
    private fun dialogRow(title: String, value: String, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(Dim.TOUCH_MIN)
            setPadding(0, dp(6), 0, dp(6))
            background = ripple(rounded(Color.TRANSPARENT, Shape.S), withAlpha(c.onSurface, 0x14))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        row.addView(text(title, TextStyle.BODY_LARGE, c.onSurface), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(text(value, TextStyle.BODY_MEDIUM, c.onSurfaceVariant))
        row.addView(text("›", TextStyle.TITLE_LARGE, c.onPrimary).apply { setPadding(dp(10), 0, 0, 0) })
        return row
    }

    /** 删除用的文字按钮（危险色）。 */
    private fun deleteButton(onDelete: () -> Unit): TextView =
        textButton(getString(R.string.delete), c.error) { onDelete() }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    // -----------------------------------------------------------------------------------------
    // 各分类页
    // -----------------------------------------------------------------------------------------

    private fun buildTesterPage() {
        section(R.string.tester_section) { card ->
            testerInput = fieldMultiline("", getString(R.string.ui_tester_hint)).apply {
                textSize = 15f
            }
            card.addView(testerInput)
            testerButton = filledButton(getString(R.string.tester_run), c, tonal = true) { runTester() }
            card.addView(testerButton, MATCH_LP().apply { topMargin = dp(12) })
        }
    }

    private fun buildGeneralPage() {
        section(R.string.probability_pool_label) { card ->
            card.addView(field(getString(R.string.probability_pool_label)))
            probabilityEdit = fieldInput(current.probabilityExpr).apply {
                addTextChangedListener(textWatcher {
                    current = current.copy(probabilityExpr = it.trim().ifEmpty { "1" })
                })
            }
            card.addView(probabilityEdit, MATCH_LP())
            card.addView(caption(getString(R.string.probability_pool_hint)))
        }

        section(R.string.length_prob_label) { card ->
            card.addView(field(getString(R.string.length_prob_label)))
            lengthGateEdit = fieldInput(current.maxLength.toString()).apply {
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        current = current.copy(
                            maxLength = s?.toString()?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: current.maxLength,
                        )
                        updateLengthGateState()
                        refreshCurve()
                    }
                })
            }
            card.addView(lengthGateEdit, MATCH_LP())
            card.addView(caption(getString(R.string.length_prob_hint)))

            card.addView(field(getString(R.string.length_gradient_label)))
            gradientEdit = fieldInput(current.lengthGradient.toString()).apply {
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        current = current.copy(
                            lengthGradient = s?.toString()?.trim()?.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 1.0,
                        )
                        refreshCurve()
                    }
                })
            }
            card.addView(gradientEdit, MATCH_LP())
            card.addView(caption(getString(R.string.length_gradient_hint)))

            lengthCurve = LengthCurveView(this).apply {
                setColors(c.primary, c.onSurfaceVariant)
            }
            card.addView(lengthCurve, LinearLayout.LayoutParams(MATCH_PARENT, dp(110)).apply { topMargin = dp(12) })
            updateLengthGateState()

            card.addView(dividerLine())
            val autoRow = switchRow(
                c,
                getString(R.string.length_auto_adjust_pool_label),
                current.lengthAutoAdjustPool,
                getString(R.string.length_auto_adjust_pool_hint),
            ) { current = current.copy(lengthAutoAdjustPool = it) }
            lengthAutoAdjustPoolSwitch = autoRow.tag as M3SwitchView
            card.addView(autoRow)
        }

        section(R.string.stability_label) { card ->
            card.addView(field(getString(R.string.stability_label)))
            stabilityEdit = fieldInput(if (current.stability > 0) current.stability.toString() else "0").apply {
                addTextChangedListener(textWatcher {
                    current = current.copy(stability = it.toDoubleOrNull()?.coerceIn(0.0, 1.0) ?: 0.4)
                })
            }
            card.addView(stabilityEdit, MATCH_LP())
            card.addView(caption(getString(R.string.stability_hint)))

            card.addView(field(getString(R.string.stability_min_guaranteed_label)))
            stabilityMinGuaranteedEdit = fieldInput(current.stabilityMinGuaranteed.toString()).apply {
                addTextChangedListener(textWatcher {
                    current = current.copy(stabilityMinGuaranteed = it.toIntOrNull()?.coerceAtLeast(0) ?: 3)
                })
            }
            card.addView(stabilityMinGuaranteedEdit, MATCH_LP())
            card.addView(caption(getString(R.string.stability_min_guaranteed_hint)))
        }
    }

    private fun buildAffixPage() {
        section(R.string.affix_section) { card ->
            val scopeRow = switchRow(
                c,
                getString(R.string.scope_whole),
                current.scope == Scope.WHOLE_MESSAGE,
                getString(R.string.scope_sentence),
            ) { checked ->
                current = current.copy(scope = if (checked) Scope.WHOLE_MESSAGE else Scope.PER_SENTENCE)
            }
            scopeWholeSwitch = scopeRow.tag as M3SwitchView
            card.addView(scopeRow)

            // 口癖长什么样直接摆在说明这一行后面，别逼用户点进编辑框才看得到
            affixNote = caption("").apply { setPadding(0, dp(10), 0, dp(4)) }
            card.addView(affixNote)
            affixContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            card.addView(affixContainer)
            card.addView(
                filledButton(getString(R.string.add_affix), c, tonal = true) { showAffixEditor(null) },
                MATCH_LP().apply { topMargin = dp(12) },
            )
        }

        // 盘古与空格
        section(R.string.pangu_label) { card ->
            // 跟开关一样的一行：左边名字、右边当前值。点一下弹 dialog，选项不常驻占地方。
            panguRow = dialogRow(getString(R.string.pangu_label), "", { showPanguPicker() })
            panguValue = ((panguRow as LinearLayout).getChildAt(1) as TextView)
            card.addView(panguRow)
            card.addView(caption(getString(R.string.pangu_hint)))
            showPanguValue(current.panguMode)

            card.addView(dividerLine())
            val latin = switchRow(
                c,
                getString(R.string.affix_space_latin_latin_label),
                current.affixSpaceLatinLatin,
                getString(R.string.affix_space_latin_latin_hint) + "\n" + getString(R.string.affix_space_neither_hint),
            ) { current = current.copy(affixSpaceLatinLatin = it) }
            affixSpaceLatinLatin = latin.tag as M3SwitchView
            card.addView(latin)
        }

        // 人机与句尾
        section(R.string.bot_chinese_period_label) { card ->
            val bot = switchRow(
                c,
                getString(R.string.bot_chinese_period_label),
                current.botChinesePeriod,
                getString(R.string.bot_chinese_period_hint),
            ) { current = current.copy(botChinesePeriod = it) }
            botChinesePeriod = bot.tag as M3SwitchView
            card.addView(bot)
            // 句号自定义项默认收起：一件小事不值得每屏都占地方。
            botPeriodEdit = fieldInput(current.botPeriod).apply {
                visibility = View.GONE
                addTextChangedListener(textWatcher { current = current.copy(botPeriod = it.ifBlank { "。" }) })
            }
            card.addView(
                textButton("⋯ " + getString(R.string.bot_period_label), c.primary) {
                    botPeriodEdit.visibility = if (botPeriodEdit.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
            )
            card.addView(botPeriodEdit, MATCH_LP().apply { topMargin = dp(4) })
            card.addView(caption(getString(R.string.bot_period_hint)))

            card.addView(dividerLine())
            val lineEnd = switchRow(
                c,
                getString(R.string.line_ends_sentence_label),
                current.lineEndsSentence,
                getString(R.string.line_ends_sentence_hint),
            ) { current = current.copy(lineEndsSentence = it) }
            lineEndsSentence = lineEnd.tag as M3SwitchView
            card.addView(lineEnd)

            val tilde = switchRow(
                c,
                getString(R.string.affix_tail_tilde_label),
                current.affixTailTilde,
                getString(R.string.affix_tail_tilde_hint),
            ) { current = current.copy(affixTailTilde = it) }
            affixTailTilde = tilde.tag as M3SwitchView
            card.addView(tilde)
        }

        // 重复削减与混合
        section(R.string.affix_repeat_penalty_label) { card ->
            card.addView(field(getString(R.string.affix_repeat_penalty_label)))
            affixRepeatPenaltyEdit = fieldInput(formatPercent(current.affixRepeatPenalty)).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                addTextChangedListener(textWatcher {
                    current = current.copy(affixRepeatPenalty = it.toDoubleOrNull()?.coerceIn(0.0, 99.0) ?: 20.0)
                })
            }
            card.addView(affixRepeatPenaltyEdit, MATCH_LP())
            card.addView(caption(getString(R.string.affix_repeat_penalty_hint)))

            card.addView(dividerLine())
            val mix = switchRow(
                c,
                getString(R.string.affix_mix_kinds_label),
                current.allowPrefixSuffixTogether,
                getString(R.string.affix_mix_kinds_hint),
            ) { current = current.copy(allowPrefixSuffixTogether = it) }
            allowPrefixSuffixTogether = mix.tag as M3SwitchView
            card.addView(mix)
        }

        // 替换
        section(R.string.replace_section) { card ->
            card.addView(caption(getString(R.string.replace_note)))
            replacementContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            card.addView(replacementContainer, MATCH_LP().apply { topMargin = dp(4) })
            card.addView(
                filledButton(getString(R.string.add_replacement), c, tonal = true) { showReplacementEditor(null) },
                MATCH_LP().apply { topMargin = dp(12) },
            )
        }

        refreshList()
    }

    private fun buildImagePage() {
        // 外显总开关
        section(R.string.image_desc_section) { card ->
            val master = switchRow(
                c,
                getString(R.string.image_desc_master_label),
                current.imageDescMode != ImageDescMode.OFF,
            ) { checked ->
                current = current.copy(imageDescMode = if (checked) ImageDescMode.MAIN else ImageDescMode.OFF)
                showImageDescMode(current.imageDescMode)
            }
            imageDescSwitch = master.tag as M3SwitchView
            card.addView(master)
        }

        // 分类型配置：四类各一行下拉。
        section(null) { card ->
            imageDescKindBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            card.addView(imageDescKindBox)
            for (kind in CaptionKind.entries) {
                imageDescKindBox.addView(buildCaptionKindBlock(kind), MATCH_LP())
            }
            // 公共口癖表：四类里选了「用公共口癖表」的都从这一张抽。
            imageDescPublicBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            imageDescKindBox.addView(imageDescPublicBox, MATCH_LP())
            renderPublicAffix()

            // 随机底句表：四类各一张，收在下面，四张表一次全看见。
            imageDescBaseBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            imageDescKindBox.addView(imageDescBaseBox, MATCH_LP())
            renderCaptionBases()
            showImageDescMode(current.imageDescMode)
        }
    }

    /**
     * 一类一行：左边类型名，右边一个下拉选这一类怎么拿口癖。
     *
     * 监听器是建完下拉、选好当前档之后才挂的：早挂一步，setSelection 自己就会触发一次
     * onItemSelected，把还没读完的配置先改掉。
     */
    private fun buildCaptionKindBlock(kind: CaptionKind): View {
        val views = CaptionKindViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(4))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(text(getString(kindLabel(kind)), TextStyle.BODY_LARGE, c.onSurface),
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        val modeAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            CaptionMode.entries.map { getString(captionModeLabel(it)) },
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        views.modeSpinner = Spinner(this).apply {
            adapter = modeAdapter
            setSelection(current.captionKind(kind).mode.ordinal, false)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    val mode = CaptionMode.entries.getOrNull(pos) ?: return
                    if (current.captionKind(kind).mode == mode) return
                    updateCaptionKind(kind) { it.copy(mode = mode) }
                    renderCaptionKindBody(kind, views)
                    renderCaptionBases()
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        head.addView(views.modeSpinner, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        box.addView(head, MATCH_LP())

        views.body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(views.body, MATCH_LP())

        captionKindViews[kind] = views
        renderCaptionKindBody(kind, views)
        return box
    }

    /**
     * 底下那块按当前档位重画。
     *
     * 这里不再给每一档配说明文字：档位名本身已经说清用哪张表，公共口癖表和随机底句表
     * 就在同一页下面，不需要再指路。
     */
    private fun renderCaptionKindBody(kind: CaptionKind, views: CaptionKindViews) {
        views.body.removeAllViews()
    }

    private fun captionModeLabel(mode: CaptionMode): Int = when (mode) {
        CaptionMode.OFF -> R.string.caption_mode_off
        CaptionMode.MAIN_AFFIX -> R.string.caption_mode_main_affix
        CaptionMode.AFFIX -> R.string.caption_mode_affix
        CaptionMode.RANDOM_WHOLE_MSG -> R.string.caption_mode_random_whole
    }

    /**
     * 改某一类的配置。改完清一次抽签计数，免得旧计数按新配置继续算。
     *
     * 不动总闸 [KuchiguseConfig.imageDescMode]，只改 [KuchiguseConfig.imageDescKinds]。
     */
    private fun updateCaptionKind(kind: CaptionKind, block: (CaptionKindConfig) -> CaptionKindConfig) {
        val next = current.imageDescKinds.toMutableMap()
        next[kind] = block(current.captionKind(kind))
        current = current.copy(imageDescKinds = next)
        KuchiguseEngine.resetAffixStreaks()
    }

    /** 列表里的一条：正文 + 删除。点击整条进入编辑，删除按钮单独可点。 */
    private fun listItem(text: String, caption: String?, onClick: () -> Unit, onDelete: () -> Unit): View {
        val card = card(c, container = c.surfaceContainerHigh, radiusDp = Shape.M, onClick = onClick,
            padH = dp(16), padV = dp(12))
        card.layoutParams = MATCH_LP().apply { topMargin = dp(8) }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(text, TextStyle.BODY_LARGE, c.onSurface))
        if (!caption.isNullOrEmpty()) col.addView(caption(caption))
        row.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(deleteButton(onDelete))
        card.addView(row)
        return card
    }

    private fun renderCaptionBaseCard(into: LinearLayout, text: String, onClick: () -> Unit, onDelete: () -> Unit) {
        into.addView(listItem(text, null, onClick, onDelete))
    }

    private fun showCaptionBaseEditor(kind: CaptionKind, target: Int?, onChanged: () -> Unit) {
        val list = current.captionKind(kind).bases
        val existing = target?.let { list[it] }
        val edit = textField(c, getString(R.string.caption_base_placeholder)).apply {
            setText(existing.orEmpty())
        }
        showM3Dialog(
            this, c,
            getString(if (existing == null) R.string.add_caption_base else R.string.edit_caption_base),
            edit,
            listOf(
                getString(R.string.cancel) to {},
                getString(R.string.ok) to {
                    val text = edit.text.toString().trim()
                    if (text.isNotEmpty()) {
                        val next = list.toMutableList()
                        if (target == null) next.add(text) else next[target] = text
                        updateCaptionKind(kind) { it.copy(bases = next) }
                        onChanged()
                    }
                },
            ),
        )
    }

    /** 改公共口癖表。这一张四类共用，改完把公共表重画一遍。 */
    private fun showPublicAffixEditor(target: Int?, onChanged: () -> Unit) {
        val list = current.imageDescAffixes
        val existing = target?.let { list[it] }
        editAffix(existing) { item ->
            val next = list.toMutableList()
            if (target == null) next.add(item) else next[target] = item
            current = current.copy(imageDescAffixes = next)
            KuchiguseEngine.resetAffixStreaks()
            onChanged()
        }
    }

    /** 公共口癖表那一块：标题、留空提示、表本身、加一条。 */
    private fun renderPublicAffix() {
        val box = imageDescPublicBox
        box.removeAllViews()
        box.addView(caption(getString(R.string.caption_public_affix_label)).apply {
            setPadding(0, dp(18), 0, dp(2))
        })
        box.addView(caption(getString(R.string.caption_public_affix_hint)))
        if (current.imageDescAffixes.isEmpty()) {
            box.addView(caption(getString(R.string.caption_public_affix_empty)))
        } else {
            val total = sumWeights(current.imageDescAffixes)
            current.imageDescAffixes.forEachIndexed { idx, item -> renderPublicAffix(item, idx, total) }
        }
        box.addView(
            filledButton(getString(R.string.ui_add_affix), c, tonal = true) { showPublicAffixEditor(null) { renderPublicAffix() } },
            MATCH_LP().apply { topMargin = dp(12) },
        )
    }

    /**
     * 随机底句表：设置页上只有这一行，**表本身在 dialog 里**。
     *
     * 只列档位是「随机底句（整条消息）」的类：没在用的那些改了也不生效，摆出来是误导。
     */
    private fun renderCaptionBases() {
        // 这一行是 `lateinit`，而下拉框的 `onItemSelected` 在建 `imageDescKindBox` 那圈之前
        // 就挂上了，所以这里必须挡住未初始化的情况。
        if (!::imageDescBaseBox.isInitialized) return
        val box = imageDescBaseBox
        box.removeAllViews()
        val inUse = CaptionKind.entries.filter { current.captionKind(it).mode == CaptionMode.RANDOM_WHOLE_MSG }
        if (inUse.isEmpty()) {
            box.visibility = View.GONE
            return
        }
        box.visibility = View.VISIBLE
        box.addView(dividerLine())
        box.addView(dialogRow("${getString(R.string.caption_base_section_label)}（${inUse.size}）", getString(R.string.show_list)) {
            showCaptionBaseDialog()
        })
    }

    /**
     * 随机底句表的编辑弹窗。在用底句的类各一段：类型名、表、加一条。
     *
     * 自己往 dialog 里塞一个 ScrollView，而不是走 `setItems` 那种列表对话框：每一段下面
     * 还要带一个输入框和按钮，`setItems` 放不下。
     */
    private fun showCaptionBaseDialog() {
        val inUse = CaptionKind.entries.filter { current.captionKind(it).mode == CaptionMode.RANDOM_WHOLE_MSG }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // 每一类输入框里打了还没提交的字，存这里：重建会连输入框一起换掉。
        val pending = mutableMapOf<CaptionKind, String>()
        fun fill() {
            content.removeAllViews()
            inUse.forEachIndexed { i, kind ->
                if (i > 0) content.addView(dividerLine(), MATCH_LP())
                fillBaseGroup(kind, content, pending) { fill() }
            }
        }
        fill()
        val scroller = ScrollView(this).apply {
            addView(content, MATCH_LP())
        }
        val d = showM3Dialog(
            this, c, getString(R.string.caption_base_section_label), scroller,
            listOf(getString(R.string.ui_done) to {}),
        )
        // 弹窗高度别顶满屏：内容不多时给一个合理的固定高，多了在里面滚。
        d.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            (resources.displayMetrics.heightPixels * 0.6f).toInt(),
        )
    }

    /**
     * 弹窗里一类的那一段：类型名、表、留空提示或表本身、加一条的输入框。
     */
    private fun fillBaseGroup(
        kind: CaptionKind,
        into: LinearLayout,
        pending: MutableMap<CaptionKind, String>,
        onChanged: () -> Unit,
    ) {
        val cfg = current.captionKind(kind)
        // 类型名必须挂上：几张表长得一模一样，不标出来根本分不清哪句配的是哪一类。
        into.addView(field(getString(kindLabel(kind))))
        if (cfg.bases.isEmpty()) {
            into.addView(caption(getString(R.string.caption_base_fallback)))
        } else {
            cfg.bases.forEachIndexed { idx, text ->
                renderCaptionBaseCard(
                    into,
                    text,
                    onClick = { showCaptionBaseEditor(kind, idx) { onChanged() } },
                    onDelete = {
                        updateCaptionKind(kind) { cf -> cf.copy(bases = cf.bases.filterIndexed { k, _ -> k != idx }) }
                        onChanged()
                    },
                )
            }
        }
        val input = textField(c, getString(R.string.caption_base_placeholder)).apply {
            setText(pending[kind].orEmpty())
            setSelection(pending[kind].orEmpty().length)
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                pending[kind] = s?.toString().orEmpty()
            }
        })
        into.addView(input, MATCH_LP().apply { topMargin = dp(8) })
        into.addView(
            filledButton(getString(R.string.ui_add_caption_base), c, tonal = true) {
                val text = input.text.toString().trim()
                if (text.isNotEmpty()) {
                    updateCaptionKind(kind) { it.copy(bases = it.bases + text) }
                    pending.remove(kind)
                    onChanged()
                }
            },
            MATCH_LP().apply { topMargin = dp(8) },
        )
    }

    private fun renderPublicAffix(item: AffixItem, idx: Int, totalWeight: Int) {
        renderAffixCardInto(
            imageDescPublicBox,
            item,
            totalWeight,
            onClick = { showPublicAffixEditor(idx) { renderPublicAffix() } },
            onDelete = {
                current = current.copy(
                    imageDescAffixes = current.imageDescAffixes.filterIndexed { k, _ -> k != idx },
                )
                KuchiguseEngine.resetAffixStreaks()
                renderPublicAffix()
            },
        )
    }

    private fun kindLabel(kind: CaptionKind): Int = when (kind) {
        CaptionKind.PICTURE -> R.string.caption_kind_picture
        CaptionKind.ANIMATED_EMOJI -> R.string.caption_kind_animated
        CaptionKind.EMOJI -> R.string.caption_kind_emoji
        CaptionKind.FACE_BUBBLE -> R.string.caption_kind_face_bubble
    }

    /** 一类的那一行控件。建的时候填进 [captionKindViews]，之后按类型取。 */
    private class CaptionKindViews {
        lateinit var modeSpinner: Spinner
        lateinit var body: LinearLayout
    }

    // -----------------------------------------------------------------------------------------
    // 口癖 / 替换 编辑与渲染
    // -----------------------------------------------------------------------------------------

    /** 主表的口癖编辑器。 */
    private fun showAffixEditor(target: Int?) {
        val list = current.affixes
        val existing = target?.let { list[it] }
        editAffix(existing) { item ->
            val edited = list.toMutableList()
            if (target == null) edited.add(item) else edited[target] = item
            current = current.copy(affixes = edited)
            KuchiguseEngine.resetAffixStreaks()
            refreshAffixes()
        }
    }

    /**
     * 口癖表单本体，回调拿到编好的那一条。
     *
     * 主表和分类型那份表用的是同一张表，拆出来是为了 UI 那边不用关心它写到哪张表上去。
     */
    private fun editAffix(existing: AffixItem?, onSave: (AffixItem) -> Unit) {
        var kind = existing?.kind ?: AffixKind.SUFFIX
        val kindRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun renderKind() {
            kindRow.removeAllViews()
            kindRow.addView(
                segmented(c, listOf(getString(R.string.kind_prefix), getString(R.string.kind_suffix)),
                    if (kind == AffixKind.PREFIX) 0 else 1) { i ->
                    kind = if (i == 0) AffixKind.PREFIX else AffixKind.SUFFIX
                    renderKind()
                },
                MATCH_LP(),
            )
        }
        renderKind()
        val textEdit = textField(c, getString(R.string.affix_text)).apply { setText(existing?.text.orEmpty()) }
        val weightEdit = textField(c, getString(R.string.affix_weight)).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText((existing?.weight ?: 100).toString())
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(kindRow)
            addView(textEdit, MATCH_LP().apply { topMargin = dp(12) })
            addView(weightEdit, MATCH_LP().apply { topMargin = dp(12) })
        }
        showM3Dialog(
            this, c,
            getString(if (existing == null) R.string.add_affix else R.string.edit_affix),
            form,
            listOf(
                getString(R.string.cancel) to {},
                getString(R.string.ok) to {
                    val text = textEdit.text.toString().trim()
                    if (text.isEmpty()) {
                        // 以前直接 return：对话框照常关掉，什么都没加，用户以为存上了
                        Toast.makeText(this, "口癖不能为空", Toast.LENGTH_SHORT).show()
                    } else {
                        val weight = weightEdit.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 100
                        onSave(AffixItem(kind, text, weight))
                    }
                },
            ),
        )
    }

    private fun refreshList() {
        refreshAffixes()
        refreshReplacements()
    }

    private fun refreshAffixes() {
        affixContainer.removeAllViews()
        if (current.affixes.isEmpty()) {
            affixNote.text = getString(R.string.affix_note) + "\n" + getString(R.string.affix_empty)
            return
        }
        // 汇总跟在说明后面。权重不重复：每张卡片上本来就写着「权重 100」
        affixNote.text = getString(R.string.affix_note) + "\n" + current.affixes.joinToString("  ") { item ->
            val kind = getString(if (item.kind == AffixKind.PREFIX) R.string.prefix_short else R.string.suffix_short)
            "$kind「${item.text}」"
        }
        // 总和算一次给所有卡片用，别在循环里每张算一遍。
        val total = sumWeights(current.affixes)
        current.affixes.forEachIndexed { idx, item ->
            renderAffixCard(item, idx, total) { i ->
                current = current.copy(affixes = current.affixes.filterIndexed { k, _ -> k != i })
                KuchiguseEngine.resetAffixStreaks()
                refreshAffixes()
            }
        }
    }

    /**
     * 一张口癖卡片。点卡片进编辑器，点删除调 [onDelete]。
     *
     * [totalWeight] 由调用方一次算好传进来：每张卡片都重算一遍总和就是 O(n²)。
     */
    private fun renderAffixCard(item: AffixItem, idx: Int, totalWeight: Int, onDelete: (Int) -> Unit) {
        renderAffixCardInto(affixContainer, item, totalWeight, onClick = { showAffixEditor(idx) }, onDelete = { onDelete(idx) })
    }

    /** 一张表的权重总和。权重最低按 1 算，跟 [KuchiguseEngine.pickWeighted] 里 `coerceAtLeast(1)` 对齐。 */
    private fun sumWeights(items: List<AffixItem>): Int = items.sumOf { it.weight.coerceAtLeast(1) }

    /**
     * 这一条的基准占比，一位小数，整数不带 `.0`。
     *
     * **这是近似值，不是实时概率。** 带上 [Locale.ROOT]：设备语言用逗号作小数点时，
     * `String.format` 默认会印出 `33,3%`。
     */
    private fun sharePercent(weight: Int, totalWeight: Int): String {
        val s = String.format(Locale.ROOT, "%.1f%%", weight.coerceAtLeast(1) * 100.0 / totalWeight)
        return if (s.endsWith(".0%")) s.dropLast(2) + "%" else s
    }

    private fun renderAffixCardInto(
        into: LinearLayout,
        item: AffixItem,
        totalWeight: Int,
        onClick: () -> Unit,
        onDelete: () -> Unit,
    ) {
        val card = card(c, container = c.surfaceContainerHigh, radiusDp = Shape.M, onClick = onClick,
            padH = dp(12), padV = dp(10))
        card.layoutParams = MATCH_LP().apply { topMargin = dp(8) }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val prefix = item.kind == AffixKind.PREFIX
        val tag = TextView(this).apply {
            text = getString(if (prefix) R.string.prefix_short else R.string.suffix_short)
            setTextColor(if (prefix) c.onPrimaryContainer else c.onTertiaryContainer)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            background = circle(if (prefix) c.primaryContainer else c.tertiaryContainer)
        }
        row.addView(tag, LinearLayout.LayoutParams(dp(28), dp(28)))
        // 口癖和权重同一行：权重收在右边同行，一眼还能对上是哪条。
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
        }
        body.addView(text(item.text, TextStyle.BODY_LARGE, c.onSurface))
        // 权重后面跟上这一条在表里的占比：光看权重看不出「100」是 1% 还是 50%。
        body.addView(
            text(
                getString(R.string.weight_of, item.weight) + " · " +
                    getString(R.string.affix_share, sharePercent(item.weight, totalWeight)),
                TextStyle.BODY_SMALL, c.onSurfaceVariant,
            ),
        )
        row.addView(body, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(deleteButton(onDelete))
        card.addView(row)
        into.addView(card)
    }

    private fun refreshReplacements() {
        replacementContainer.removeAllViews()
        if (current.replacements.isEmpty()) {
            replacementContainer.addView(caption(getString(R.string.replace_empty)))
            return
        }
        current.replacements.forEachIndexed { idx, r ->
            replacementContainer.addView(
                listItem(
                    getString(R.string.from_to, r.from, r.to),
                    null,
                    onClick = { showReplacementEditor(idx) },
                    onDelete = {
                        current = current.copy(replacements = current.replacements.filterIndexed { i, _ -> i != idx })
                        refreshReplacements()
                    },
                ),
            )
        }
    }

    private fun showReplacementEditor(target: Int?) {
        val existing = target?.let { current.replacements[it] }
        val fromEdit = textField(c, getString(R.string.replace_from)).apply { setText(existing?.from.orEmpty()) }
        val toEdit = textField(c, getString(R.string.replace_to)).apply { setText(existing?.to.orEmpty()) }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(fromEdit)
            addView(toEdit, MATCH_LP().apply { topMargin = dp(12) })
        }
        showM3Dialog(
            this, c,
            getString(if (existing == null) R.string.add_replacement else R.string.edit_replacement),
            form,
            listOf(
                getString(R.string.cancel) to {},
                getString(R.string.ok) to {
                    val from = fromEdit.text.toString()
                    val to = toEdit.text.toString()
                    if (from.isNotEmpty()) {
                        val r = Replacement(from, to)
                        val list = current.replacements.toMutableList()
                        if (target == null) list.add(r) else list[target] = r
                        current = current.copy(replacements = list)
                        refreshReplacements()
                    }
                },
            ),
        )
    }

    private fun buildSessionPage() {
        // 会话作用域：单聊/群聊模式（分段按钮）+ 名单入口
        section(R.string.session_scope_section) { card ->
            card.addView(caption(getString(R.string.session_scope_hint)))

            card.addView(field(getString(R.string.single_scope_label)))
            card.addView(
                modeSegment(isGroup = false) { mode ->
                    current = current.copy(singleListMode = mode)
                },
                MATCH_LP(),
            )

            card.addView(field(getString(R.string.group_scope_label)))
            card.addView(
                modeSegment(isGroup = true) { mode ->
                    current = current.copy(groupListMode = mode)
                },
                MATCH_LP(),
            )

            card.addView(
                outlinedButton(getString(R.string.session_lists_entry), c) { openSessionLists() },
                MATCH_LP().apply { topMargin = dp(16) },
            )
        }

        // 显示号码
        section(R.string.hide_session_number) { card ->
            val row = switchRow(
                c,
                getString(R.string.hide_session_number),
                current.hideSessionNumber,
                getString(R.string.hide_session_number_hint),
            ) { current = current.copy(hideSessionNumber = it) }
            hideSessionNumberSwitch = row.tag as M3SwitchView
            card.addView(row)
        }
    }

    /**
     * 一份名单的模式分段按钮。选中态就地重画这一个分段，不重画整页。
     *
     * 两个选项是互斥的，切过去很快，重画整页会让滚动位置跳回去。
     */
    private fun modeSegment(isGroup: Boolean, onChange: (ListMode) -> Unit): LinearLayout {
        val host = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun currentMode(): ListMode =
            if (isGroup) current.groupListMode else current.singleListMode
        fun render() {
            host.removeAllViews()
            host.addView(
                segmented(
                    c,
                    listOf(getString(R.string.list_mode_whitelist), getString(R.string.list_mode_blacklist)),
                    if (currentMode() == ListMode.WHITELIST) 0 else 1,
                ) { i ->
                    onChange(if (i == 0) ListMode.WHITELIST else ListMode.BLACKLIST)
                    render()
                },
                MATCH_LP(),
            )
        }
        render()
        return host
    }

    private fun buildIgnorePage() {
        // 对仗与忽略
        section(R.string.antithesis_label) { card ->
            val anti = switchRow(
                c,
                getString(R.string.antithesis_label),
                current.antithesisEnabled,
                getString(R.string.antithesis_hint),
            ) { current = current.copy(antithesisEnabled = it) }
            antithesisSwitch = anti.tag as M3SwitchView
            card.addView(anti)

            card.addView(dividerLine())
            card.addView(caption(getString(R.string.ignore_note)).apply { setPadding(0, dp(4), 0, dp(4)) })

            val url = switchRow(
                c, getString(R.string.ignore_url), current.ignoreUrl,
            ) { current = current.copy(ignoreUrl = it) }
            ignoreUrlSwitch = url.tag as M3SwitchView
            card.addView(url)

            val v4 = switchRow(
                c, getString(R.string.ignore_ipv4), current.ignoreIpv4,
                getString(R.string.ignore_ipv4_hint),
            ) { current = current.copy(ignoreIpv4 = it) }
            ignoreIpv4Switch = v4.tag as M3SwitchView
            card.addView(v4)

            val emoji = switchRow(
                c, getString(R.string.ignore_emoji), current.ignoreEmoji,
            ) { current = current.copy(ignoreEmoji = it) }
            ignoreEmojiSwitch = emoji.tag as M3SwitchView
            card.addView(emoji)

            val rnd = switchRow(
                c, getString(R.string.ignore_random), current.ignoreRandomLike,
            ) { current = current.copy(ignoreRandomLike = it) }
            ignoreRandomSwitch = rnd.tag as M3SwitchView
            card.addView(rnd)

            // @/ 命令消息：整条不处理，避免把命令也加上口癖。
            card.addView(dividerLine())
            val command = switchRow(
                c, getString(R.string.ignore_command), current.commandIgnore,
                getString(R.string.ignore_command_hint),
            ) { current = current.copy(commandIgnore = it) }
            commandIgnoreSwitch = command.tag as M3SwitchView
            card.addView(command)
        }

        // 强忽略
        section(R.string.strong_ignore_label) { card ->
            val strong = switchRow(
                c,
                getString(R.string.strong_ignore_label),
                current.strongIgnoreChineseOnly,
                getString(R.string.strong_ignore_hint),
            ) { current = current.copy(strongIgnoreChineseOnly = it) }
            strongIgnoreSwitch = strong.tag as M3SwitchView
            card.addView(strong)
        }

        // 禁用关键词
        section(R.string.block_section) { card ->
            card.addView(caption(getString(R.string.block_hint)))
            blockKeywordsEdit = fieldMultiline(current.blockKeywords.joinToString("\n")).apply {
                textSize = 14f
                addTextChangedListener(textWatcher {
                    current = current.copy(
                        blockKeywords = it.lines().map { s -> s.trim() }.filter { s -> s.isNotEmpty() },
                    )
                })
            }
            card.addView(blockKeywordsEdit, MATCH_LP().apply { topMargin = dp(10) })

            card.addView(field(getString(R.string.suffix_block_label)))
            suffixBlockKeywordsEdit = fieldMultiline(current.suffixBlockKeywords.joinToString("\n")).apply {
                textSize = 14f
                addTextChangedListener(textWatcher {
                    current = current.copy(
                        suffixBlockKeywords = it.lines().map { s -> s.trim() }.filter { s -> s.isNotEmpty() },
                    )
                })
            }
            card.addView(suffixBlockKeywordsEdit, MATCH_LP())
            card.addView(caption(getString(R.string.suffix_block_hint)))
        }
    }

    private fun buildFloatPage() {
        // 悬浮球开关
        section(R.string.float_enable) { card ->
            val row = switchRow(
                c, getString(R.string.float_enable), current.floatEnabled,
            ) { current = current.copy(floatEnabled = it) }
            floatSwitch = row.tag as M3SwitchView
            card.addView(row)
        }

        // 悬浮球样式
        section(R.string.float_style_label) { card ->
            card.addView(field(getString(R.string.float_style_size_hint)))
            floatSizeEdit = fieldInput(current.floatSizeDp.toString()).apply {
                addTextChangedListener(textWatcher {
                    current = current.copy(floatSizeDp = it.toIntOrNull()?.coerceIn(10, 96) ?: 20)
                })
            }
            card.addView(floatSizeEdit, MATCH_LP())

            card.addView(field(getString(R.string.float_style_alpha_hint)))
            floatAlphaEdit = fieldInput(current.floatAlpha.toString()).apply {
                addTextChangedListener(textWatcher {
                    current = current.copy(floatAlpha = it.toFloatOrNull()?.coerceIn(0.0f, 1.0f) ?: 0.5f)
                })
            }
            card.addView(floatAlphaEdit, MATCH_LP())
        }
    }

    /** 关于页：版本、功能说明、开源许可证直接摆在这一页，不再用弹窗。 */
    /**
     * 主题配色页。
     *
     * 只存一个种子色（[KuchiguseConfig.themeColor]），整套 M3 色位由 [M3Colors.of] 按它的
     * 色相/彩度派生，所以这里给的是「色相」而不是逐项配色；选完立即写盘并重建界面，
     * 所见即所得，不需要再点保存。
     */
    private fun buildThemePage() {
        val presets = listOf(
            0xFFD46A93.toInt() to "粉",
            0xFFE05263.toInt() to "玫红",
            0xFFCF5A3C.toInt() to "珊瑚",
            0xFFCE7B22.toInt() to "橙",
            0xFFB08A1E.toInt() to "琥珀",
            0xFF5F8F3E.toInt() to "绿",
            0xFF2E8F82.toInt() to "青",
            0xFF3572B8.toInt() to "蓝",
            0xFF6750A4.toInt() to "紫",
            0xFF8C5A9E.toInt() to "淡紫",
            0xFF8A6F5A.toInt() to "棕",
            0xFF5C6B73.toInt() to "灰蓝",
        )

        section(R.string.theme_section_title) { card ->
            card.addView(
                text(getString(R.string.theme_section_hint), TextStyle.BODY_SMALL, c.onSurfaceVariant),
                MATCH_LP(),
            )
            val currentSeed = if (current.themeColor == 0) M3Colors.BASELINE_SEED else current.themeColor
            presets.chunked(6).forEachIndexed { rowIndex, rowColors ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                rowColors.forEach { (color, name) ->
                    val selected = color == currentSeed
                    val swatch = themeSwatch(color, selected, name) { applyThemeColor(color) }
                    row.addView(
                        swatch,
                        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                    )
                }
                card.addView(
                    row,
                    MATCH_LP().apply { if (rowIndex > 0) topMargin = dp(4) },
                )
            }
        }

        section(R.string.theme_custom_title) { card ->
            val input = textField(c, getString(R.string.theme_custom_hint)).apply {
                setText(
                    String.format(
                        Locale.ROOT,
                        "#%06X",
                        (if (current.themeColor == 0) M3Colors.BASELINE_SEED else current.themeColor) and 0xFFFFFF,
                    ),
                )
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            card.addView(input, MATCH_LP())

            // 输入框下方的实时预览：字号小圆点演示「这就是结果色」，右边给出规范化的 #RRGGBB。
            // 只读，点「应用」才真正写盘；输入还不合法时显示中性灰而不是报错。
            val previewRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val previewDot = TextView(this).apply {
                text = "Aa"
                gravity = Gravity.CENTER
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
            }
            val previewCode = text("", TextStyle.BODY_MEDIUM, c.onSurfaceVariant).apply {
                typeface = Typeface.MONOSPACE
                setPadding(dp(12), 0, 0, 0)
            }
            previewRow.addView(previewDot, LinearLayout.LayoutParams(dp(36), dp(36)))
            previewRow.addView(previewCode, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            card.addView(previewRow, MATCH_LP().apply { topMargin = dp(12) })

            fun renderPreview(raw: String) {
                val hex = raw.trim().removePrefix("#")
                val value = hex.toLongOrNull(16)
                if (hex.length == 6 && value != null) {
                    val color = (0xFF000000L or value).toInt()
                    previewDot.background = circle(color)
                    previewDot.setTextColor(if (isDarkColor(color)) Color.WHITE else Color.BLACK)
                    previewCode.text = String.format(Locale.ROOT, "#%06X", value)
                    previewCode.setTextColor(c.onSurface)
                } else {
                    previewDot.background = circle(c.surfaceContainerHighest)
                    previewDot.setTextColor(c.onSurfaceVariant)
                    previewCode.text = getString(R.string.theme_preview_invalid)
                    previewCode.setTextColor(c.onSurfaceVariant)
                }
            }
            renderPreview(input.text.toString())
            input.addTextChangedListener(textWatcher { renderPreview(it) })

            card.addView(
                filledButton(getString(R.string.theme_apply), c) {
                    val raw = input.text.toString().trim().removePrefix("#")
                    val value = raw.toLongOrNull(16)
                    if (raw.length != 6 || value == null) {
                        Toast.makeText(this, R.string.theme_invalid, Toast.LENGTH_SHORT).show()
                    } else {
                        applyThemeColor((0xFF000000L or value).toInt())
                    }
                },
                MATCH_LP().apply { topMargin = dp(12) },
            )
        }
    }

    /** 一个圆形色块；选中的那一个加描边和对勾。 */
    private fun themeSwatch(
        color: Int,
        selected: Boolean,
        name: String,
        onClick: () -> Unit,
    ): View {
        val swatch = TextView(this).apply {
            text = if (selected) "✓" else ""
            contentDescription = name
            gravity = Gravity.CENTER
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(if (isDarkColor(color)) Color.WHITE else Color.BLACK)
            background = ripple(
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    if (selected) setStroke(dp(3).coerceAtLeast(1), c.onSurface)
                },
                withAlpha(c.onSurface, 0x24),
            )
            isClickable = true
            isFocusable = true
            minimumWidth = 0
            minimumHeight = 0
            setOnClickListener { onClick() }
        }
        val holder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(4), dp(4), dp(4))
            addView(swatch, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(
                text(name, TextStyle.LABEL_SMALL, if (selected) c.primary else c.onSurfaceVariant),
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(2) },
            )
        }
        holder.isClickable = true
        holder.isFocusable = true
        holder.setOnClickListener { onClick() }
        return holder
    }

    private fun isDarkColor(color: Int): Boolean = Color.luminance(color) < 0.5f

    /**
     * 写入新的种子色并重建界面。
     *
     * 和 [save] 一样先从磁盘取回四份名单再写：这一页不该把悬浮面板刚改好的名单覆盖回去。
     * 写完立刻重建 shell，让所有使用 [c] 的控件一起换色。
     */
    private fun applyThemeColor(color: Int) {
        val onDisk = ConfigBridge.read(ConfigBridge.appFile(this))
        val cfg = current.copy(
            themeColor = color,
            singleWhitelist = onDisk.singleWhitelist,
            singleBlacklist = onDisk.singleBlacklist,
            groupWhitelist = onDisk.groupWhitelist,
            groupBlacklist = onDisk.groupBlacklist,
        )
        loadingConfig = true
        current = cfg
        loadingConfig = false
        val ok = ConfigBridge.writeFromApp(this, cfg)
        if (!ok) {
            Toast.makeText(this, R.string.save_failed_toast, Toast.LENGTH_LONG).show()
            // 没落盘就等于还没保存：让底部保存按钮出现，用户还能再存一次。
            dirtyPages.add(Page.THEME)
            updateDirtyUi()
            return
        }
        // 这一页是即改即存，而且写的是整份 current，其它页的改动也一并落盘了。
        dirtyPages.clear()
        c = M3Colors.of(this)
        setContentView(buildShell())
        applySystemBars(c)
        Toast.makeText(this, R.string.theme_applied, Toast.LENGTH_SHORT).show()
    }

    private fun buildAboutPage() {
        // 关于页不放卡片：文字直接放在页面底色上、水平居中，像 M3 的"关于"页的居中版式。
        fun centered(v: TextView): TextView = v.apply {
            gravity = Gravity.CENTER_HORIZONTAL
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }
        section(null) { card ->
            // section(null) 的卡片只是个竖向容器，这里把它变透明，文字直接落在页面上。
            card.background = null
            card.setPadding(0, dp(24), 0, 0)
            card.gravity = Gravity.CENTER_HORIZONTAL

            card.addView(
                centered(text(getString(R.string.app_name), TextStyle.HEADLINE_SMALL, c.onSurface)),
                MATCH_LP(),
            )
            card.addView(
                centered(
                    text(
                        getString(
                            R.string.about_version_line,
                            if (BuildConfig.VERSION_NAME.isEmpty()) "?" else BuildConfig.VERSION_NAME,
                        ),
                        TextStyle.LABEL_LARGE, c.onSurfaceVariant,
                    ),
                ),
                MATCH_LP().apply { topMargin = dp(8) },
            )
            card.addView(
                centered(text(getString(R.string.about_dialog_message), TextStyle.BODY_MEDIUM, c.onSurfaceVariant)),
                MATCH_LP().apply { topMargin = dp(16) },
            )
        }

        // 开源许可证：同样直接铺在页面底色上。
        root.addView(
            centered(text(getString(R.string.about_license_title), TextStyle.TITLE_SMALL, c.primary)),
            MATCH_LP().apply { topMargin = dp(32) },
        )
        root.addView(
            centered(text(getString(R.string.about_license_body), TextStyle.BODY_SMALL, c.onSurfaceVariant)),
            MATCH_LP().apply { topMargin = dp(8) },
        )
    }

    /** 配置页：配置文件位置说明 + 操作（导出/导入/重置）。 */
    private fun buildConfigPage() {
        // 变量声明必须先于任何 showM3Dialog 回调里的 `this`：Lambda 里的 `this` 指向
        // SettingsActivity，这里显式取一次，读起来也清楚。
        val act = this
        // 配置文件位置
        section(R.string.about_config_path_title) { card ->
            val path = try {
                ConfigBridge.appFile(this).absolutePath
            } catch (t: Throwable) {
                "未知"
            }
            card.addView(
                text(path, TextStyle.BODY_SMALL, c.onSurfaceVariant).apply {
                    typeface = Typeface.MONOSPACE
                    setTextIsSelectable(true)
                    setBackgroundColor(c.surfaceContainerHighest)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                },
                MATCH_LP(),
            )
            card.addView(
                outlinedButton(getString(R.string.about_config_path_copy), c) {
                    try {
                        val cm = getSystemService(android.content.ClipboardManager::class.java)
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("config path", path))
                        Toast.makeText(this@SettingsActivity, R.string.about_config_path_copied, Toast.LENGTH_SHORT).show()
                    } catch (_: Throwable) {}
                },
                MATCH_LP().apply { topMargin = dp(12) },
            )
        }

        // 导出 / 导入 / 重置
        section(null) { card ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(
                filledButton(getString(R.string.about_export), c, tonal = false) { exportConfig() },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
            row.addView(
                outlinedButton(getString(R.string.about_import), c) { importConfig() },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(8) },
            )
            card.addView(row, MATCH_LP())

            card.addView(
                textButton(getString(R.string.reset_config_label), c.error) {
                    showM3Dialog(
                        act, act.c,
                        act.getString(R.string.reset_config_label),
                        act.text(act.getString(R.string.ui_reset_confirm), TextStyle.BODY_MEDIUM, act.c.onSurface),
                        listOf(
                            act.getString(R.string.cancel) to {},
                            act.getString(R.string.ok) to {
                                ConfigBridge.delete(act)
                                act.loadingConfig = true
                                act.current = KuchiguseConfig()
                                act.loadingConfig = false
                                act.dirtyPages.clear()
                                act.showPage(Page.CONFIG)
                                Toast.makeText(act, R.string.ui_reset_done, Toast.LENGTH_SHORT).show()
                            },
                        ),
                    )
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) },
            )
        }
    }

    // -----------------------------------------------------------------------------------------
    // 统计页
    // -----------------------------------------------------------------------------------------

    /** 统计页：总开关卡片、SegmentedButton 切换时段、2×2 计数网格、时段柱状图、日历。 */
    private fun buildStatsPage() {
        // 头部：总开关 + 时段频率统计开关
        val headerCard = card(c, container = c.secondaryContainer)
        val statsRow = switchRow(
            c,
            getString(R.string.stats_enable),
            current.statisticsEnabled,
        ) { checked ->
            current = current.copy(statisticsEnabled = checked)
            showPage(Page.STATS)
        }
        headerCard.addView(statsRow)
        if (current.statisticsEnabled) {
            headerCard.addView(dividerLine())
            val hourlyRow = switchRow(
                c,
                getString(R.string.stats_hourly_enable),
                current.statsHourlyEnabled,
            ) { checked ->
                current = current.copy(statsHourlyEnabled = checked)
                showPage(Page.STATS)
            }
            headerCard.addView(hourlyRow)
        }
        headerCard.layoutParams = MATCH_LP()
        root.addView(headerCard, MATCH_LP().apply { topMargin = dp(4) })

        if (!current.statisticsEnabled) return

        val snap = StatisticsStore.snapshot(this)

        // 顶部 SegmentedButton：今天 / 近7天 / 近30天 / 总历史。字号小，四段挤得下。
        // 切换时只重画下面那张计数网格，不整页重建：另外两张图和日历跟时间窗口无关，
        // 重建一遍等于白造几十个 View。
        lateinit var statsSeg: LinearLayout
        statsSeg = segmented(
            c,
            listOf(
                getString(R.string.stats_today),
                getString(R.string.stats_week),
                getString(R.string.stats_month),
                getString(R.string.stats_total),
            ),
            statsTabSelected,
        ) { index ->
            statsTabSelected = index
            statsSeg.selectSegment(index)
            renderStatsCards()
        }
        root.addView(statsSeg, MATCH_LP().apply { topMargin = dp(16) })

        // 统计卡片容器
        statsCardsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(statsCardsContainer, MATCH_LP().apply { topMargin = dp(16) })

        renderStatsCards()

        // 时段分布（仅 statsHourlyEnabled 开启时显示）
        if (current.statsHourlyEnabled) {
            val hourlyCard = card(c)
            hourlyCard.addView(text(getString(R.string.stats_hourly_distribution), TextStyle.TITLE_MEDIUM, c.onSurface))
            hourlyCard.addView(
                text(getString(R.string.ui_hour_today), TextStyle.LABEL_MEDIUM, c.onSurfaceVariant)
                    .apply { setPadding(0, dp(16), 0, dp(8)) },
            )
            hourlyCard.addView(HourBarView(this).apply { setData(snap.todayByHour, c) }, MATCH_LP())

            hourlyCard.addView(
                text(getString(R.string.ui_hour_week), TextStyle.LABEL_MEDIUM, c.onSurfaceVariant)
                    .apply { setPadding(0, dp(16), 0, dp(8)) },
            )
            hourlyCard.addView(HourBarView(this).apply { setData(snap.weekByHour, c) }, MATCH_LP())

            // 近7日每日时段频率图：可切换总览/单日
            hourlyCard.addView(
                text(getString(R.string.stats_week_daily_label), TextStyle.LABEL_MEDIUM, c.onSurfaceVariant)
                    .apply { setPadding(0, dp(16), 0, dp(8)) },
            )

            val daySel = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val dayLabels = mutableListOf(getString(R.string.stats_week_overview))
            snap.weekDailyRows.forEach { (day, _) -> dayLabels.add(day.substring(5)) }
            // 单日/总览切换同理：只重算这张频率图的数据，整页不动。
            lateinit var daySeg: LinearLayout
            daySeg = segmented(c, dayLabels, if (weekDaySelected < 0) 0 else weekDaySelected + 1) { i ->
                weekDaySelected = i - 1
                daySeg.selectSegment(i)
                refreshWeekDaily()
            }
            daySel.addView(daySeg, MATCH_LP())
            hourlyCard.addView(daySel, MATCH_LP().apply { topMargin = dp(4) })

            // 单日/总览切换后的频率图；选中的那一天变了就调 refreshWeekDaily 重填数据。
            hourWeekView = HourBarView(this)
            hourlyCard.addView(hourWeekView, MATCH_LP().apply { topMargin = dp(4) })
            refreshWeekDaily()
            root.addView(hourlyCard, MATCH_LP().apply { topMargin = dp(16) })
        } else {
            root.addView(
                caption(getString(R.string.stats_hourly_hint)).apply {
                    setPadding(dp(Dim.CARD_PAD_H), dp(Dim.CARD_PAD_V), dp(Dim.CARD_PAD_H), dp(Dim.CARD_PAD_V))
                    background = rounded(c.surfaceContainerLow, dp(Shape.L))
                },
                MATCH_LP().apply { topMargin = dp(16) },
            )
        }

        // 近30天日历
        val calendarCard = card(c)
        calendarCard.addView(text(getString(R.string.stats_month), TextStyle.TITLE_MEDIUM, c.onSurface))
        calendarCard.addView(
            CalendarGridView(this).apply { setData(snap.dayList, c) },
            MATCH_LP().apply { topMargin = dp(8) },
        )
        root.addView(calendarCard, MATCH_LP().apply { topMargin = dp(16) })

        // 清除统计
        root.addView(
            textButton(getString(R.string.stats_clear), c.error) {
                showM3Dialog(
                    this, c,
                    getString(R.string.stats_clear),
                    caption(getString(R.string.stats_clear_confirm)),
                    listOf(
                        getString(R.string.cancel) to {},
                        getString(R.string.ok) to {
                            StatisticsStore.clear(this)
                            showPage(Page.STATS)
                            Toast.makeText(this, R.string.stats_cleared, Toast.LENGTH_SHORT).show()
                        },
                    ),
                )
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) },
        )
    }

    /**
     * 按 [statsTabSelected] 重画统计计数卡片：一张大卡片，里面 2×2 网格放
     * 「消息 / 前缀 / 后缀 / 替换」四项，每项大数字 + 小标签。
     */
    private fun renderStatsCards() {
        val snap = StatisticsStore.snapshot(this)
        val counts = when (statsTabSelected) {
            0 -> snap.today
            1 -> snap.week
            2 -> snap.month
            else -> snap.total
        }
        // 每一项一个大数字 + 小标签；主数字用主色，网格格之间用间距分开。
        val cells = listOf(
            R.string.stats_messages to counts.messages,
            R.string.stats_prefixes to counts.prefixes,
            R.string.stats_suffixes to counts.suffixes,
            R.string.stats_replacements to counts.replacements,
        )
        val container = statsCardsContainer
        container.removeAllViews()

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (row in 0 until 2) {
            val rowL = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                if (row > 0) setPadding(0, dp(10), 0, 0)
            }
            for (col in 0 until 2) {
                val (labelRes, value) = cells[row * 2 + col]
                val cell = card(c, container = c.surfaceContainerHighest, radiusDp = Shape.L,
                    padH = dp(16), padV = dp(16))
                cell.addView(text(value.toString(), TextStyle.HEADLINE_MEDIUM, c.primary))
                cell.addView(text(getString(labelRes), TextStyle.LABEL_MEDIUM, c.onSurfaceVariant))
                rowL.addView(cell, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (col > 0) leftMargin = dp(10)
                })
            }
            grid.addView(rowL, MATCH_LP())
        }
        container.addView(grid, MATCH_LP())
    }

    /** 按 [weekDaySelected] 重算频率图数据：「7天平均」或某一天的实际每小时数。 */
    private fun refreshWeekDaily() {
        if (!this::hourWeekView.isInitialized) return
        val snap = StatisticsStore.snapshot(this)
        val hours: LongArray = if (weekDaySelected < 0 || weekDaySelected >= snap.weekDailyRows.size) {
            // 7天总览 = 近7日每小时求和后取平均（用总小时数兜底，避免除 0）。
            val total = snap.weekByHour.copyOf()
            val denom = maxOf(1, snap.weekDailyRows.size)
            for (i in 0 until 24) total[i] = total[i] / denom
            total
        } else {
            snap.weekDailyRows[weekDaySelected].second
        }
        hourWeekView.setData(hours, c)
    }

    // -----------------------------------------------------------------------------------------
    // 杂项：检测器、状态联动、提示条
    // -----------------------------------------------------------------------------------------

    /** 打开会话名单页（SessionListsActivity）。 */
    private fun openSessionLists() {
        try {
            // 包名写 QQ、类名写我们，和齿轮按钮同一个写法：设置页本身是被
            // ActProxy 换过 Intent 拉起来的，在这里再 Intent(this, ...)
            // 会用 QQ 当包名，QQ 的 PackageManager 里没有这条记录，直接
            // ActivityNotFoundException。名单页也得在 ActProxy 的白名单里。
            startActivity(
                Intent()
                    .setClassName(
                        ConfigBridge.HOST_PACKAGE,
                        ConfigBridge.LISTS_ACTIVITY,
                    )
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (t: Throwable) {
            Log.w(LOGTAG, "open lists page failed", t)
            Toast.makeText(this@SettingsActivity, R.string.open_lists_failed_toast, Toast.LENGTH_SHORT).show()
        }
    }

    /** 长度门槛的状态联动：门槛关闭时梯度输入框和曲线一起禁用。 */
    private fun updateLengthGateState() {
        val enabled = (lengthGateEdit.text.toString().trim().toIntOrNull() ?: 0) > 0
        gradientEdit.isEnabled = enabled
        gradientEdit.alpha = if (enabled) 1f else 0.4f
        lengthCurve.setEnabled(enabled)
        lengthCurve.alpha = if (enabled) 1f else 0.4f
    }

    /** 1dp 分隔线（卡片内部用）。 */
    private fun dividerLine(): View = View(this).apply {
        setBackgroundColor(c.outlineVariant)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
            topMargin = dp(8)
            bottomMargin = dp(0)
        }
    }

    /** 「读不到配置文件」的告警条：说清现状 + 用 errorContainer 强调。 */
    private fun configUnreadableBanner(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            background = rounded(c.errorContainer, dp(Shape.L))
        }
        box.addView(text(getString(R.string.config_unreadable_title), TextStyle.TITLE_MEDIUM, c.onErrorContainer))
        box.addView(
            text(getString(R.string.config_unreadable_hint), TextStyle.BODY_SMALL, c.onErrorContainer)
                .apply { setPadding(0, dp(4), 0, 0) },
        )
        box.layoutParams = MATCH_LP().apply { topMargin = dp(8) }
        return box
    }

    /** 那一行右边显示当前档位。 */
    private fun showPanguValue(mode: PanguMode) {
        panguValue.setText(
            when (mode) {
                PanguMode.OFF -> R.string.pangu_mode_off
                PanguMode.AFFIX -> R.string.pangu_mode_affix
                PanguMode.WHOLE_MESSAGE -> R.string.pangu_mode_whole
            },
        )
    }

    private fun showImageDescMode(mode: ImageDescMode) {
        imageDescSwitch.isChecked = mode != ImageDescMode.OFF
        // 总开关关了，分类型那一摊全都用不上，整块收起来。
        imageDescKindBox.visibility = if (mode != ImageDescMode.OFF) View.VISIBLE else View.GONE
        captionKindViews.forEach { (kind, views) -> renderCaptionKindBody(kind, views) }
    }

    /**
     * 盘古模式选择。用 M3 单选框列表，选中即写进 [current]，跟名单模式的分段按钮一样。
     */
    private fun showPanguPicker() {
        val labels = panguOrder.map { getString(panguLabel(it)) }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var dialog: android.app.Dialog? = null
        fun render() {
            list.removeAllViews()
            panguOrder.forEachIndexed { i, mode ->
                val picked = current.panguMode == mode
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(Dim.TOUCH_MIN)
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    background = ripple(rounded(Color.TRANSPARENT, Shape.S), withAlpha(c.onSurface, 0x14))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        current = current.copy(panguMode = mode)
                        showPanguValue(current.panguMode)
                        dialog?.dismiss()
                    }
                }
                // M3 radio button：外圈主色、选中时实心点。
                val radio = TextView(this).apply {
                    background = if (picked) {
                        roundedOutlined(withAlpha(c.primary, 0x22), Shape.PILL, c.primary).apply {
                            setStroke(dp(2).coerceAtLeast(2), c.primary)
                        }
                    } else {
                        roundedOutlined(Color.TRANSPARENT, Shape.PILL, c.outline)
                    }
                }
                row.addView(radio, LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(12) })
                row.addView(text(labels[i], TextStyle.BODY_LARGE, c.onSurface))
                list.addView(row, MATCH_LP())
            }
        }
        render()
        dialog = showM3Dialog(this, c, getString(R.string.pangu_label), list, listOf(getString(R.string.cancel) to {}))
    }

    private fun panguLabel(mode: PanguMode): Int = when (mode) {
        PanguMode.OFF -> R.string.pangu_mode_off
        PanguMode.AFFIX -> R.string.pangu_mode_affix
        PanguMode.WHOLE_MESSAGE -> R.string.pangu_mode_whole
    }

    private fun refreshCurve() {
        val maxLen = lengthGateEdit.text.toString().trim().toIntOrNull() ?: current.maxLength
        val grad = gradientEdit.text.toString().trim().toDoubleOrNull() ?: current.lengthGradient
        lengthCurve.setParams(maxLen, grad)
    }

    private fun runTester() {
        val raw = testerInput.text.toString()
        if (raw.isBlank()) return
        if (testerActive) { cancelTester(); return }

        val engine = KuchiguseEngine
        val previews = engine.previewChunks(raw, current)
        testerOriginal = raw
        testerActive = true

        val ss = SpannableStringBuilder()
        val pink = c.primary
        previews.forEach { p ->
            // 一条预览自带自己的前后空白（换行、行尾空格），渲染前先摘出来。
            // 直接拿整条去找位置的话，「%」会被拼到换行之后、显示到下一行，命中时
            // 的粉色也会因为尾巴上还挂着换行而定位不到。
            val (lead, rawBody, trail) = engine.splitChunkWhitespace(p.text)
            if (rawBody.isEmpty()) {
                // 整块都是空白（空行），原样显示
                ss.append(p.text)
            } else if (p.hit) {
                // 命中：仅把新增的前后缀文本染色，其余保持原色
                val body = p.result.removePrefix(lead).removeSuffix(trail)
                ss.append(lead)
                val start = ss.length
                ss.append(body)
                // 用这一条预览自己报上来的口癖定位，不要另外抽一次去猜
                val affixText = p.affix?.text.orEmpty()
                if (affixText.isNotEmpty()) {
                    val affixStart: Int
                    val affixEnd: Int
                    if (p.affix?.kind == AffixKind.PREFIX) {
                        // 前缀在句身开头
                        affixStart = start
                        affixEnd = start + affixText.length
                    } else {
                        // 后缀在句身的 emoji 串与标点之前（句身之外的换行不算）
                        val punct = engine.trailingPunct(body)
                        val head = body.removeSuffix(punct)
                        val core = head.removeSuffix(engine.trailingEmojiRun(head))
                        if (core.endsWith(affixText)) {
                            affixStart = start + core.length - affixText.length
                            affixEnd = start + core.length
                        } else {
                            affixStart = start
                            affixEnd = start
                        }
                    }
                    if (affixEnd > affixStart) {
                        ss.setSpan(ForegroundColorSpan(pink), affixStart, affixEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        ss.setSpan(StyleSpan(Typeface.BOLD), affixStart, affixEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                ss.append(trail)
            } else if (p.probability > 0) {
                // 可能被处理但本次未命中：句身 + 概率，概率标在这一句自己的行尾
                val punct = engine.trailingPunct(rawBody)
                val head = rawBody.removeSuffix(punct)
                val emojiTail = engine.trailingEmojiRun(head)
                val core = head.removeSuffix(emojiTail)
                ss.append(lead)
                ss.append(core)
                val start = ss.length
                ss.append(java.lang.String.format(Locale.ROOT, "%.0f%%", p.probability * 100))
                ss.setSpan(ForegroundColorSpan(pink), start, ss.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ss.setSpan(StyleSpan(Typeface.BOLD), start, ss.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ss.append(emojiTail)
                ss.append(punct)
                ss.append(trail)
            } else {
                // 不该处理的地方：不标概率，原样显示
                ss.append(p.text)
            }
        }
        testerInput.setText(ss)
        lockTester(true)
        testerButton.setText(R.string.tester_cancel)
    }

    private fun lockTester(locked: Boolean) {
        testerInput.isFocusableInTouchMode = !locked
        testerInput.isFocusable = !locked
        testerInput.isEnabled = !locked
        testerInput.isClickable = locked
        testerInput.setOnClickListener { if (locked) cancelTester() }
        testerInput.setShowSoftInputOnFocus(!locked)
    }

    private fun cancelTester() {
        if (testerActive) testerInput.setText(testerOriginal)
        testerActive = false
        lockTester(false)
        testerButton.setText(R.string.tester_run)
    }

    /**
     * 丢掉界面上没保存的改动，重新读盘并刷新进程内缓存。
     *
     * 缓存只在用户手动点这个按钮时才回到磁盘，所以「改了 QQ 目录里的文件/重装了配置」
     * 之后，得有个明确的入口来重读——原来这个按钮在悬浮面板上，随手一点就丢改动，
     * 挪到设置页并且在提示里说清代价。
     */
    private fun reloadFromDisk() {
        val fresh = KuchiguseCore.syncConfigNow(this)
        // 用重新读盘的配置替换界面上的编辑，再重画当前页，丢掉未保存改动。
        loadingConfig = true
        current = fresh
        loadingConfig = false
        dirtyPages.clear()
        showPage(currentPage)
        Toast.makeText(
            this,
            getString(
                R.string.ui_reload_done,
                getString(if (fresh.enabled) R.string.ui_reload_enabled else R.string.ui_reload_disabled),
            ),
            Toast.LENGTH_SHORT,
        ).show()
    }

    override fun onResume() {
        super.onResume()
        val before = configLoad
        // 多数 onResume 是从悬浮面板或名单页回来的，配置常常没变，而 load() 要读整份文件
        // 再解析一遍 JSON。文件大小和修改时间都没动就跳过重读，省掉这次无谓的 IO；
        // 尺寸/时间变了（面板里改了配置）照样重读，页面不会停在旧值上。
        configLoad = if (before != null && !before.needsReload(ConfigBridge.appFile(this))) {
            before
        } else {
            ConfigBridge.load(ConfigBridge.appFile(this))
        }
        // 用户点「去授权」跳到系统设置再回来，读得到性可能变了；变了就重建界面，
        // 否则告警条会一直挂在上面，而下面的字段已经是真实配置了。
        if ((before is ConfigBridge.Load.Unreadable) != (configLoad is ConfigBridge.Load.Unreadable)) {
            recreate()
            return
        }
        // 有未保存改动时不要把界面上的编辑换回磁盘版本：用户只是去系统设置授权、
        // 或者去选导出/导入文件，回来还得接着改。
        if (dirtyPages.isEmpty()) {
            loadingConfig = true
            current = (configLoad as? ConfigBridge.Load.Ok)?.cfg ?: KuchiguseConfig()
            loadingConfig = false
        }
        // 多页面结构下，当前页的控件只构建了当前页那一份；从其它页面（比如名单页）回来
        // 时不能 loadIntoFields()（那会碰还没构建的 lateinit 字段），重画当前页即可。
        c = M3Colors.of(this)
        applySystemBars(c)
        showPage(currentPage)
    }

    override fun onDestroy() {
        // 设置页现在跑在 QQ 进程里，QQ 自己就常驻着一大堆东西；这里再漏一批 EditText
        // （每个都带着字体、CursorDrawable、InputConnection）就太浪费了。整棵 View 树
        // 主动从 window 上摘掉，让这一页的内存立刻变成可回收的垃圾，而不是等 GC 挑时机。
        detachContentView()
        super.onDestroy()
        if (testerActive) {
            testerInput.setText(testerOriginal)
            testerActive = false
        }
        // 自己都是垃圾了，就别再让 Handler 的待办队列攥着这些 View 的引用。
        mainHandler.removeCallbacksAndMessages(null)
        // 主动催一次回收：这一页的 View 树刚被整棵丢掉，等 GC 自然跑会白占一阵内存。
        // 只在低内存档位才 hint，避免无谓的 GC 抖动。
        if (Build.VERSION.SDK_INT >= 21) {
            val am = getSystemService(android.app.ActivityManager::class.java)
            if (am != null && am.isLowRamDevice) {
                System.gc()
            }
        }
    }

    /** 把 content view 置空并清掉根容器引用，让整棵 View 树可被 GC 回收。 */
    private fun detachContentView() {
        try {
            val view: View? = findViewById(android.R.id.content)
            view?.let { (it as? ViewGroup)?.removeAllViews() }
        } catch (t: Throwable) {
            Log.w(LOGTAG, "detach content view failed", t)
        }
    }

    private fun save() {
        // copy() on purpose: building a fresh KuchiguseConfig here silently reset
        // every field this screen does not render, including the per-conversation
        // overrides the bubble panel manages.
        //
        // Those overrides are also *concurrently* editable from the bubble panel
        // inside QQ, so re-read them from disk instead of trusting the snapshot
        // this screen was opened with -- otherwise saving here silently reverts
        // whatever the user toggled in the panel in the meantime.
        val onDisk = ConfigBridge.read(ConfigBridge.appFile(this))
        // 四份名单归 [SessionListsActivity] 和 QQ 里的悬浮面板管，这一页不再动它们，
        // 原样带上磁盘值，免得在这里存个盘把人家刚删的条目又还回去。
        val cfg = current.copy(
            singleWhitelist = onDisk.singleWhitelist,
            singleBlacklist = onDisk.singleBlacklist,
            groupWhitelist = onDisk.groupWhitelist,
            groupBlacklist = onDisk.groupBlacklist,
        )
        loadingConfig = true
        current = cfg
        loadingConfig = false
        val ok = ConfigBridge.writeFromApp(this, cfg)
        if (ok) {
            dirtyPages.clear()
            updateDirtyUi()
            Toast.makeText(this, R.string.saved_toast, Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, R.string.save_failed_toast, Toast.LENGTH_LONG).show()
        }
    }

    /** 导出：把当前配置写到用户选的位置（SAF）。 */
    private fun exportConfig() {
        try {
            val cfg = ConfigBridge.read(ConfigBridge.appFile(this))
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, "qqkuchiguse-config.json")
            }
            exportPending = cfg
            startActivityForResult(intent, REQ_EXPORT)
        } catch (t: Throwable) {
            Toast.makeText(this, R.string.export_failed, Toast.LENGTH_LONG).show()
        }
    }

    /** 导入：从用户选的文件读配置并应用。 */
    private fun importConfig() {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
            }
            startActivityForResult(intent, REQ_IMPORT)
        } catch (t: Throwable) {
            Toast.makeText(this, R.string.import_failed, Toast.LENGTH_LONG).show()
        }
    }

    /** 临时存一下待导出的配置，等 onActivityResult 拿到文件 uri 时再写。 */
    private var exportPending: KuchiguseConfig? = null

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return
        try {
            when (requestCode) {
                REQ_EXPORT -> {
                    val uri = data?.data ?: return
                    val cfg = exportPending ?: return
                    contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(cfg.toJson().toByteArray(Charsets.UTF_8))
                        os.flush()
                    }
                    exportPending = null
                    Toast.makeText(
                        this,
                        getString(R.string.export_done, uri.lastPathSegment ?: uri.toString()),
                        Toast.LENGTH_LONG,
                    ).show()
                }
                REQ_IMPORT -> {
                    val uri = data?.data ?: return
                    val text = contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                        ?: return
                    // 解析失败会整份回默认，等于清配置——所以先试解析成功再写盘。
                    val parsed = KuchiguseConfig.fromJson(text)
                    val ok = ConfigBridge.writeFromApp(this, parsed)
                    if (ok) {
                        loadingConfig = true
                        current = parsed
                        loadingConfig = false
                        dirtyPages.clear()
                        Toast.makeText(this, R.string.import_ok, Toast.LENGTH_SHORT).show()
                        showPage(currentPage)
                    } else {
                        Toast.makeText(this, R.string.import_failed, Toast.LENGTH_LONG).show()
                    }
                }
            }
        } catch (t: Throwable) {
            Toast.makeText(this, R.string.import_failed, Toast.LENGTH_LONG).show()
        }
    }
}
