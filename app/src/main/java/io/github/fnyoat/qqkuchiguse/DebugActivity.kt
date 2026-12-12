package io.github.fnyoat.qqkuchiguse

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import io.github.fnyoat.qqkuchiguse.config.ConfigBridge
import io.github.fnyoat.qqkuchiguse.ui.Dim
import io.github.fnyoat.qqkuchiguse.ui.M3Colors
import io.github.fnyoat.qqkuchiguse.ui.Shape
import io.github.fnyoat.qqkuchiguse.ui.TextStyle
import io.github.fnyoat.qqkuchiguse.ui.applySystemBars
import io.github.fnyoat.qqkuchiguse.ui.card
import io.github.fnyoat.qqkuchiguse.ui.dp
import io.github.fnyoat.qqkuchiguse.ui.filledButton
import io.github.fnyoat.qqkuchiguse.ui.m3Switch
import io.github.fnyoat.qqkuchiguse.ui.rounded
import io.github.fnyoat.qqkuchiguse.ui.text
import kotlin.math.roundToInt

/**
 * 从桌面图标打开时显示的页面。
 *
 * 设置界面运行在 QQ 进程里（见 [SettingsActivity]，由 ActProxy 通过 stub Intent 拉起），
 * 独立启动的进程既没有 QQ 的 ClassLoader 也没有它的 Resources，配置页在这里打不开。
 * 所以这里只负责：讲清「该在哪配」，外加一个跳转入口，和一个桌面图标开关。
 *
 * 本页跑在自己的进程里，模块资源齐全，但为了和设置页观感一致，同样用 `ui/M3.kt` 的令牌。
 */
class DebugActivity : Activity() {

    private val prefsName = "module_prefs"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(R.style.Theme_Kuchiguse)
        val c = M3Colors.of(this)
        title = getString(R.string.debug_title)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
            setPadding(dp(Dim.SCREEN_MARGIN + 4), dp(12), dp(Dim.SCREEN_MARGIN + 4), dp(32))
            setBackgroundColor(c.surface)
        }

        // 大标题：模块名，M3 headline。
        root.addView(
            text(getString(R.string.debug_title), TextStyle.HEADLINE_MEDIUM, c.onSurface)
                .apply { setPadding(0, dp(16), 0, dp(16)) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )

        // 说明正文：放进主色容器卡片，行距留白。
        val bodyCard = card(c, container = c.primaryContainer, radiusDp = Shape.XL, padH = dp(20), padV = dp(20)).apply {
            addView(
                text(getString(R.string.debug_body), TextStyle.BODY_MEDIUM, c.onPrimaryContainer)
                    .apply {
                        setLineSpacing(dp(4).toFloat(), 1.15f)
                        setTextIsSelectable(true)
                    },
            )
        }
        root.addView(bodyCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // 跳转到 QQ 内的模块设置页：主色胶囊按钮。
        root.addView(
            filledButton(getString(R.string.debug_open_settings), c) { openSettingsInQq() },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(20) },
        )
        root.addView(
            text(getString(R.string.debug_open_settings_hint), TextStyle.BODY_SMALL, c.onSurfaceVariant)
                .apply { setPadding(dp(4), dp(8), dp(4), 0) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )

        // 显示桌面图标的开关：一张卡片里一行，左标题右开关。
        val iconRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(c.surfaceContainerLow, Shape.L)
            setPadding(dp(Dim.CARD_PAD_H), dp(8), dp(12), dp(8))
        }
        iconRow.addView(
            text(getString(R.string.show_launcher_icon), TextStyle.BODY_LARGE, c.onSurface),
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        val iconSwitch = m3Switch(c, prefs().getBoolean(KEY_SHOW_ICON, true))
        iconRow.addView(iconSwitch, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        // 整行可点：点文字也切换。
        iconRow.isClickable = true
        iconRow.isFocusable = true
        iconRow.setOnClickListener {
            val next = !iconSwitch.isChecked
            iconSwitch.isChecked = next
            setLauncherIcon(next)
        }
        root.addView(
            iconRow,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(28) },
        )

        // 版本信息：底部，等宽字体，次要色。
        val versionText = buildString {
            append(getString(R.string.debug_version_line, versionName()))
            val qq = qqVersion()
            if (qq != null) {
                append('\n')
                append(getString(R.string.debug_qq_line, qq))
            }
        }
        val version = text(versionText, TextStyle.BODY_SMALL, c.onSurfaceVariant).apply {
            typeface = Typeface.MONOSPACE
        }
        root.addView(
            version,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(32) },
        )

        setContentView(ScrollView(this).apply { addView(root) })
        // decorView 此时已存在，系统条颜色/图标放在这里设才稳。
        applySystemBars(c)
    }

    /**
     * 打开 QQ 进程里的模块设置页。
     *
     * 借用 QQ 自己的 `JumpActivity`：它在 QQ 清单里是导出的，从模块进程直接 `startActivity`
     * 不会像「指向 QQ 包名下不存在的组件」那样被 system_server 拒绝；QQ 没在跑时这一步也会
     * 把它冷启动。QQ 进程里的 ActProxy 会拦下这条 Intent，真正拉起 [SettingsActivity]。
     */
    private fun openSettingsInQq() {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                component = ComponentName(ConfigBridge.HOST_PACKAGE, ConfigBridge.JUMP_ACTIVITY)
                putExtra(ConfigBridge.JUMP_EXTRA_CMD, ConfigBridge.JUMP_CMD_OPEN_SETTINGS)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (t: Throwable) {
            // QQ 被卸载/冻结时才会走到这里：明确告诉用户，而不是静默无反应或崩掉。
            Toast.makeText(
                this,
                "打不开设置页：请确认 QQ 已安装，且 LSPosed 已启用模块并勾选 QQ",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    /** 启用/禁用本 Activity 的桌面入口（launcher）。 */
    private fun setLauncherIcon(show: Boolean) {
        val state = if (show) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        try {
            packageManager.setComponentEnabledSetting(
                ComponentName(this, DebugActivity::class.java),
                state,
                PackageManager.DONT_KILL_APP,
            )
            prefs().edit().putBoolean(KEY_SHOW_ICON, show).apply()
        } catch (t: Throwable) {
            Toast.makeText(this, "切换桌面图标失败", Toast.LENGTH_SHORT).show()
            // 失败就把开关弹回去，别让 UI 状态和实际不一致。
            prefs().edit().putBoolean(KEY_SHOW_ICON, !show).apply()
        }
    }

    private fun prefs(): android.content.SharedPreferences =
        getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    private fun versionName(): String =
        if (BuildConfig.VERSION_NAME.isEmpty()) "?" else BuildConfig.VERSION_NAME

    private fun qqVersion(): String? = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(ConfigBridge.HOST_PACKAGE, 0).versionName
    } catch (t: Throwable) {
        null
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val KEY_SHOW_ICON = "show_launcher_icon"
    }
}
