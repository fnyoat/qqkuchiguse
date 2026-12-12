/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
/*
 * qq-kuchiguse - 统计页的柱状图与日历热力网格（自绘 View）。
 *
 * SPDX-License-Identifier: MPL-2.0
 */

package io.github.fnyoat.qqkuchiguse

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import io.github.fnyoat.qqkuchiguse.ui.M3Colors

/**
 * 24 小时消息分布柱状图。
 *
 * 画法（参照 M3 的 data-viz）：
 *  - 左侧 Y 轴四档 25/50/75/100%（相对当前最大值的百分比），外加基线；
 *  - 每根柱子按值着色（主色，未达峰值时降低不透明度），柱顶在柱高足够时标出实际条数；
 *  - X 轴每 3 小时一个刻度：0/3/6/…/21，底部再标一行"时"；
 *  - 全为零时只保留坐标轴，不画占位文字。
 *
 * 不用子 View 拼柱子的原因：24 个 View + 标签在本页反复重建（切 Tab、开关）时开销明显，
 * 而且柱子之间的留白和刻度对齐在布局阶段很难跟标签对齐；自绘一次到位。
 */
class HourBarView(context: Context) : View(context) {

    private var hours: LongArray = LongArray(24)
    private var palette: M3Colors? = null

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9f * resources.displayMetrics.scaledDensity
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9f * resources.displayMetrics.scaledDensity
    }

    /** 复用的柱子矩形，见 [onDraw]。 */
    private val barRect = RectF()

    /** 数据换了才重算最大值；[onDraw] 在滑动/重绘时会反复进来。 */
    private var hoursDirty = true
    private var maxHour = 0L

    fun setData(data: LongArray, c: M3Colors) {
        hours = LongArray(24).also { out -> data.copyInto(out, 0, 0, minOf(24, data.size)) }
        palette = c
        hoursDirty = true
        invalidate()
    }

    private companion object {
        /** Y 轴 25/50/75/100%，常量化，避免每帧 `"${step * 25}%"` 拼字符串。 */
        val Y_LABELS = arrayOf("", "25%", "50%", "75%", "100%")

        /** X 轴 0/3/…/21。 */
        val HOUR_LABELS = Array(8) { (it * 3).toString() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wantedH = (140f * resources.displayMetrics.density).toInt()
        setMeasuredDimension(
            resolveSize(
                MeasureSpec.getSize(widthMeasureSpec),
                widthMeasureSpec,
            ),
            resolveSize(wantedH, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val c = palette ?: return
        val d = resources.displayMetrics.density

        val padL = 30f * d
        val padR = 4f * d
        val padT = 14f * d
        val padB = 30f * d
        val plotL = padL
        val plotR = width - padR
        val plotT = padT
        val plotB = height - padB
        val plotW = plotR - plotL
        val plotH = plotB - plotT
        if (plotW <= 0 || plotH <= 0) return

        val max = if (hoursDirty) {
            (hours.maxOrNull() ?: 0L).also {
                maxHour = it
                hoursDirty = false
            }
        } else {
            maxHour
        }
        val slot = plotW / 24f

        // 网格 + Y 轴刻度：25% / 50% / 75% / 100%
        gridPaint.color = c.outlineVariant
        labelPaint.color = c.onSurfaceVariant
        labelPaint.textAlign = Paint.Align.RIGHT
        for (step in 1..4) {
            val y = plotB - plotH * step / 4f
            canvas.drawLine(plotL, y, plotR, y, gridPaint)
            canvas.drawText(Y_LABELS[step], plotL - 4f * d, y + 3f * d, labelPaint)
        }
        gridPaint.color = c.outline
        canvas.drawLine(plotL, plotB, plotR, plotB, gridPaint)
        canvas.drawText("0", plotL - 4f * d, plotB + 3f * d, labelPaint)

        // 空数据：坐标轴已经画完，直接返回，不再放「暂无数据」这类占位文字。
        if (max <= 0L) return

        // 柱子
        val barW = slot * 0.62f
        valuePaint.color = c.onSurface
        valuePaint.textAlign = Paint.Align.CENTER
        for (h in 0 until 24) {
            val v = hours[h]
            val cx = plotL + slot * (h + 0.5f)
            val barH = if (v <= 0L) 0f else (plotH * (v.toFloat() / max)).coerceAtLeast(2f * d)
            if (barH > 0f) {
                // 非峰值柱子半透明：0x99 = 60% 不透明度，峰值柱子保持全色。
                barPaint.color = if (v == max) c.primary else withAlphaLocal(c.primary, 0x99)
                // 复用同一个 RectF：每帧 new 24 个矩形纯属给 GC 添活。
                barRect.set(cx - barW / 2f, plotB - barH, cx + barW / 2f, plotB)
                val r = minOf(3f * d, barW / 2f, barH)
                canvas.drawRoundRect(barRect, r, r, barPaint)
                // 柱顶数值：柱太矮就不标，免得压到基线上
                if (barH > 18f * d) {
                    canvas.drawText(v.toString(), cx, plotB - barH - 4f * d, valuePaint)
                }
            }
        }

        // X 轴刻度：每 3 小时
        labelPaint.textAlign = Paint.Align.CENTER
        labelPaint.color = c.onSurfaceVariant
        for (h in 0 until 24 step 3) {
            val cx = plotL + slot * (h + 0.5f)
            canvas.drawText(HOUR_LABELS[h / 3], cx, plotB + 13f * d, labelPaint)
        }
    }

    private fun withAlphaLocal(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha shl 24)
}

/**
 * 近 30 天日历热力网格：7 列对齐到星期，格子颜色深浅表示当日消息数。
 *
 * 日期来源是 `YYYY-MM-DD`，按实际日期算出星期几再排进对应列，不会因为缺天而错位。
 */
class CalendarGridView(context: Context) : View(context) {

    private var days: List<Pair<String, Long>> = emptyList()
    private var palette: M3Colors? = null

    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val weekPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val weekNames = arrayOf("一", "二", "三", "四", "五", "六", "日")

    /** 解析 `yyyy-MM-dd` 用的格式化器。SimpleDateFormat 构造很贵，每线程一份。 */
    private val DAY_FORMAT = ThreadLocal.withInitial {
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT)
    }

    /** 复用的格子矩形，见 [onDraw]。 */
    private val cellRect = RectF()

    /** 日期 → 星期几（星期一 = 0 … 星期日 = 6）。[onDraw] 和 [onMeasure] 都会问。 */
    private val dowCache = HashMap<String, Int>()

    private var maxCount = 0L

    fun setData(data: List<Pair<String, Long>>, c: M3Colors) {
        days = data
        palette = c
        dowCache.clear()
        maxCount = data.maxOfOrNull { it.second } ?: 0L
        invalidate()
    }

    private fun dowOf(day: String): Int {
        dowCache[day]?.let { return it }
        val v = try {
            // 用国际标准：星期一 = 0 … 星期日 = 6
            val calendar = java.util.Calendar.getInstance()
            calendar.time = DAY_FORMAT.get()!!.parse(day)!!
            (calendar.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7
        } catch (t: Throwable) {
            0
        }
        dowCache[day] = v
        return v
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val cell = (w / 7f)
        val rows = if (days.isEmpty()) 1 else {
            val first = dowOf(days.first().first)
            (first + days.size + 6) / 7
        }
        val wantedH = (16 + rows * (cell + 4f) + 4f * d).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(wantedH, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val c = palette ?: return
        val d = resources.displayMetrics.density
        val cellW = width / 7f
        val headerH = 14f * d
        val gap = 3f * d
        val max = maxCount

        weekPaint.color = c.onSurfaceVariant
        for (column in 0 until 7) {
            canvas.drawText(weekNames[column], cellW * (column + 0.5f), headerH - 3f * d, weekPaint)
        }

        // 没有日期数据时同样只留星期表头，不画占位文字。
        if (days.isEmpty()) return

        val firstDow = dowOf(days.first().first)
        days.forEachIndexed { index, (day, count) ->
            val slot = firstDow + index
            val row = slot / 7
            val column = slot % 7
            val left = cellW * column + gap / 2f
            val top = headerH + row * (cellW + gap) + gap / 2f
            // 复用同一个矩形：30 个格子每帧 new 30 个 RectF 没必要。
            val rect = cellRect.apply { set(left, top, left + cellW - gap, top + cellW - gap) }
            val v = if (max > 0) count.toFloat() / max else 0f
            cellPaint.color = when {
                count <= 0L -> c.surfaceContainerHighest
                v < 0.25f -> withAlphaLocal(c.primary, 0x40)
                v < 0.5f -> withAlphaLocal(c.primary, 0x73)
                v < 0.75f -> withAlphaLocal(c.primary, 0xA6)
                else -> c.primary
            }
            val r = 4f * d
            canvas.drawRoundRect(rect, r, r, cellPaint)
            textPaint.color = if (v >= 0.5f) c.onPrimary else c.onSurfaceVariant
            canvas.drawText(
                day.substring(8).trimStart('0'),
                rect.centerX(),
                rect.centerY() + 3f * d,
                textPaint,
            )
        }
    }

    private fun withAlphaLocal(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha shl 24)
}
