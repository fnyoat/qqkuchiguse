package io.github.fnyoat.qqkuchiguse

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.fnyoat.qqkuchiguse.config.ConfigBridge
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.config.ListMode
import io.github.fnyoat.qqkuchiguse.ui.Dim
import io.github.fnyoat.qqkuchiguse.ui.M3Colors
import io.github.fnyoat.qqkuchiguse.ui.Shape
import io.github.fnyoat.qqkuchiguse.ui.TextStyle
import io.github.fnyoat.qqkuchiguse.ui.applySystemBars
import io.github.fnyoat.qqkuchiguse.ui.card
import io.github.fnyoat.qqkuchiguse.ui.dp
import io.github.fnyoat.qqkuchiguse.ui.ripple
import io.github.fnyoat.qqkuchiguse.ui.rounded
import io.github.fnyoat.qqkuchiguse.ui.showM3Dialog
import io.github.fnyoat.qqkuchiguse.ui.text
import io.github.fnyoat.qqkuchiguse.ui.textButton
import io.github.fnyoat.qqkuchiguse.ui.withAlpha
import kotlin.math.roundToInt

/**
 * 名单页：四份名单各自一页，一次只看一份。
 *
 * 单独一个页面而不是设置页里的一段，因为四份名单摊在设置页里会把那一页拉得老长，
 * 而设置页本来是给开关和数字用的。
 *
 * 只有当前生效的那一份在这里显示条目；没生效的那三份只说一句话，不铺条目。
 * 想整理没生效的那份，先在上面把生效名单切成它，切过去它就有条目了。
 *
 * 改动一律立刻写盘，不设「保存」按钮：悬浮面板在 QQ 里改的也是同一份文件，
 * 攒着不写只会让两边互相覆盖。写盘走 [ConfigBridge.writeFromApp]，它会顺带刷新
 * 宿主进程里的缓存，所以 QQ 里的面板立刻就能看到这里的删除。
 *
 * 界面风格与设置页一致（Material You，见 `ui/M3.kt`）。
 */
class SessionListsActivity : Activity() {

    private data class ListId(val isGroup: Boolean, val mode: ListMode)

    private val allLists = listOf(
        ListId(false, ListMode.WHITELIST),
        ListId(false, ListMode.BLACKLIST),
        ListId(true, ListMode.WHITELIST),
        ListId(true, ListMode.BLACKLIST),
    )

    private lateinit var c: M3Colors
    private lateinit var nav: LinearLayout
    private lateinit var body: LinearLayout
    private var current: KuchiguseConfig = KuchiguseConfig()
    // 落在单聊生效的那一份上。和 allLists 一样不能用它当初值：属性按声明顺序
    // 初始化，引用下面才声明的 allLists 只会拿到 null。
    private var selected: ListId = ListId(false, ListMode.WHITELIST)

    override fun onCreate(savedInstanceState: Bundle?) {
        // QQ 进程里 ActProxy 换过 Intent，主题必须在任何 getString / setContentView
        // 之前换成我们自己的，否则界面会退回 QQ 的老 Android 观感。
        setTheme(R.style.Theme_Kuchiguse)
        super.onCreate(savedInstanceState)
        c = M3Colors.of(this)
        title = getString(R.string.session_lists_title)
        current = (ConfigBridge.load(ConfigBridge.appFile(this)) as? ConfigBridge.Load.Ok)?.cfg
            ?: KuchiguseConfig()
        // 默认停在单聊生效的那一份上。
        selected = ListId(false, current.singleListMode)
        setContentView(buildUi())
        applySystemBars(c)
    }

    override fun onResume() {
        super.onResume()
        // 面板那边随时可能改过名单，回来时重读一遍，别拿旧快照盖回去。
        current = (ConfigBridge.load(ConfigBridge.appFile(this)) as? ConfigBridge.Load.Ok)?.cfg
            ?: KuchiguseConfig()
        if (this::nav.isInitialized) refresh()
    }

    private fun buildUi(): ScrollView {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Dim.SCREEN_MARGIN), dp(20), dp(Dim.SCREEN_MARGIN), dp(32))
            setBackgroundColor(c.surface)
        }

        root.addView(
            text(getString(R.string.lists_section_hint), TextStyle.BODY_LARGE, c.onSurfaceVariant),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )

        nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(nav, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(16)
            bottomMargin = dp(8)
        })

        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        refresh()
        return ScrollView(this).apply { addView(root) }
    }

    /** 标签栏和下面这一页一起重画。标签要跟着高亮，所以整条都过一遍。 */
    private fun refresh() {
        nav.removeAllViews()
        allLists.forEach { id ->
            nav.addView(tab(id), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                if (id != allLists.first()) leftMargin = dp(8)
            })
        }
        body.removeAllViews()
        val id = selected
        val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        val active = id.mode == current.listModeFor(id.isGroup)
        val shown = current.sessionsIn(id.isGroup, id.mode)

        // 状态摘要卡片：生效的那份用主色容器，没生效的用低层容器。
        val status = card(
            c,
            container = if (active) c.primaryContainer else c.surfaceContainerLow,
            radiusDp = Shape.L,
            padH = dp(20),
            padV = dp(16),
        )
        status.addView(
            text(
                getString(
                    if (active) R.string.session_list_title_active else R.string.session_list_title_inactive,
                    listNameOf(id), shown.size,
                ),
                TextStyle.TITLE_MEDIUM,
                if (active) c.onPrimaryContainer else c.onSurfaceVariant,
            ),
        )
        // 不生效要讲清楚「这些条目现在不起作用」，否则用户会以为规则丢了。
        if (!active) {
            status.addView(
                text(getString(R.string.session_list_off_notice), TextStyle.BODY_SMALL, c.onSurfaceVariant)
                    .apply { setPadding(0, dp(4), 0, 0) },
            )
        }
        body.addView(status, lp)

        // 空名单不给「清空」：清空一份本来就空的名单没有意义，白占一个按钮。
        if (shown.isEmpty()) {
            body.addView(
                text(getString(R.string.session_list_empty), TextStyle.BODY_MEDIUM, c.onSurfaceVariant)
                    .apply { setPadding(dp(20), dp(16), dp(20), 0) },
                lp,
            )
        } else {
            body.addView(
                textButton(getString(R.string.session_list_clear_all), c.error) {
                    showM3Dialog(
                        this, c,
                        getString(R.string.session_list_clear_all),
                        text(getString(R.string.session_list_clear_all_confirm, shown.size), TextStyle.BODY_MEDIUM, c.onSurface),
                        listOf(
                            getString(R.string.cancel) to {},
                            getString(R.string.ok) to { clearList(id) },
                        ),
                    )
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) },
            )
            // 条目列表：每行一条 M3 list item，危险色删除按钮在右。
            shown.forEach { key ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(56)
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                }
                row.addView(
                    text(
                        getString(if (id.isGroup) R.string.group_chat else R.string.single_chat, key),
                        TextStyle.BODY_LARGE,
                        if (active) c.onSurface else c.onSurfaceVariant,
                    ),
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(12) },
                )
                row.addView(textButton(getString(R.string.delete), c.error) { removeKey(id, key) })
                body.addView(row, lp)
            }
        }
    }

    /**
     * 一个标签：选中态用次级容器色填充，生效态用主色文字。
     *
     * 选中态必须还能一眼看出来，不能被「生效」盖掉：选中的用填充色 + 加粗，
     * 生效只用文字颜色表示。否则四份名单里生效的那份永远高亮，切换标签时看上去
     * 什么都没变。
     */
    private fun tab(id: ListId): TextView {
        val picked = id == selected
        // 当前生效的那份用主色 —— 同类里白/黑只有一份在生效，那份才决定判定结果。
        val effective = id.mode == current.listModeFor(id.isGroup)
        val label = StringBuilder(getString(
            when (id) {
                ListId(false, ListMode.WHITELIST) -> R.string.tab_single_whitelist
                ListId(false, ListMode.BLACKLIST) -> R.string.tab_single_blacklist
                ListId(true, ListMode.WHITELIST) -> R.string.tab_group_whitelist
                else -> R.string.tab_group_blacklist
            },
        ))
        val tv = text(
            label,
            if (picked) TextStyle.LABEL_LARGE else TextStyle.LABEL_MEDIUM,
            when {
                picked -> c.onSecondaryContainer
                effective -> c.primary
                else -> c.onSurfaceVariant
            },
        ).apply {
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(12), dp(6), dp(12))
            background = if (picked) ripple(rounded(c.secondaryContainer, Shape.PILL), withAlpha(c.onSecondaryContainer, 0x1A))
            else ripple(rounded(if (effective) withAlpha(c.primary, 0x1A) else Color.TRANSPARENT, Shape.PILL), withAlpha(c.onSurface, 0x14))
            // 带上标签文案本身：这四条都是 %1$s 开头，不传参的话读屏会念出字面的 "%1$s"。
            contentDescription = getString(
                when {
                    picked && effective -> R.string.tab_state_picked_effective
                    picked -> R.string.tab_state_picked
                    effective -> R.string.tab_state_effective
                    else -> R.string.tab_state_plain
                },
                label.toString(),
            )
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (id == selected) return@setOnClickListener
                selected = id
                refresh()
            }
        }
        return tv
    }

    /** 移出名单 = 不再特殊规定；不是「反过来塞进同一类的另一份名单」。 */
    private fun removeKey(id: ListId, key: String) {
        val next = current.withoutListedIn(id.isGroup, id.mode, key)
        if (!persist(next)) return
        current = next
        refresh()
    }

    /** 只清这一页这一份：同一类的另一份和另一类都原样留着。 */
    private fun clearList(id: ListId) {
        val next = current.withClearedList(id.isGroup, id.mode)
        if (!persist(next)) return
        current = next
        refresh()
    }

    private fun persist(next: KuchiguseConfig): Boolean {
        if (ConfigBridge.writeFromApp(this, next)) return true
        Toast.makeText(this, R.string.save_failed_toast, Toast.LENGTH_LONG).show()
        return false
    }

    /** 「单聊白名单」这样的全名，标题里要用。 */
    private fun listNameOf(id: ListId): String = getString(
        if (id.isGroup) R.string.scope_group_short else R.string.scope_single_short) +
        getString(if (id.mode == ListMode.WHITELIST) R.string.list_name_whitelist else R.string.list_name_blacklist)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}
