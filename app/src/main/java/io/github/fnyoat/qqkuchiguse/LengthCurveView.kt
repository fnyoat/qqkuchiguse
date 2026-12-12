/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig

/**
 * Small chart for the sentence-length probability gate. X axis = sentence length
 *  (0..maxLength), Y axis = probability (0..1). Redraw via [setParams].
 */
class LengthCurveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var maxLength: Int = 5
    private var gradient: Double = 1.0
    private var isEnabled: Boolean = true

    /**
     * 曲线色默认取 M3 baseline 主色；设置页建好之后用 [setColors] 换成当前的动态主色，
     * 让曲线跟整页一起换色。
     */
    private var accent: Int = 0xFF6750A4.toInt()
    private var label: Int = 0xFF49454F.toInt()

    private val axisPaint = Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = label
        strokeWidth = dpF(1f)
        style = Paint.Style.STROKE
    }
    private val gridPaint = Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x228A8A8E.toInt()
        strokeWidth = dpF(1f)
        style = Paint.Style.STROKE
    }
    private val curvePaint = Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF7FA8.toInt()
        strokeWidth = dpF(2f)
        style = Paint.Style.STROKE
    }
    private val dotPaint = Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF7FA8.toInt()
        style = Paint.Style.FILL
    }
    private val labelPaint = Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = label
        textSize = sp(10)
    }
    /** 曲线下方填充：20% 不透明度（0x33 / 255）。 */
    private val curveFill = paintFill()

    private fun paintFill(): Paint = Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF7FA8.toInt()
        style = Paint.Style.FILL
    }

    /** 换成 M3 令牌里的主色与次要文字色。 */
    fun setColors(accent: Int, label: Int) {
        this.accent = accent
        this.label = label
        axisPaint.color = label
        labelPaint.color = label
        curvePaint.color = accent
        dotPaint.color = accent
        // 颜色保持不透明；填充的半透明由 onDraw 里的 alpha 统一控制（见 FILL_ALPHA）。
        curveFill.color = Color.rgb(Color.red(accent), Color.green(accent), Color.blue(accent))
        invalidate()
    }

    fun setParams(maxLength: Int, gradient: Double) {
        this.maxLength = maxLength.coerceAtLeast(0)
        this.gradient = if (gradient.isFinite() && gradient > 0) gradient else 1.0
        curveDirty = true
        invalidate()
    }

    override fun setEnabled(enabled: Boolean) {
        this.isEnabled = enabled
        invalidate()
    }

    private companion object {
        /** 曲线下方填充的不透明度：20%（0x33 = 51 / 255）。 */
        const val FILL_ALPHA = 0x33

        /** Y 轴网格线位置，从下往上。 */
        val QUANTILES = doubleArrayOf(0.0, 0.25, 0.5, 0.75, 1.0)

        /** 与 [QUANTILES] 对应的右侧百分比文案，避免每帧 `"${...}%"` 拼字符串。 */
        val PCT_LABELS = arrayOf("0%", "25%", "50%", "75%", "100%")
    }

    /** 长度 → 概率的曲线，参数变了才重算。 */
    private var curveDirty = true
    private var curveProbCache: DoubleArray = DoubleArray(0)

    private fun curveProbs(): DoubleArray {
        if (!curveDirty && curveProbCache.size == maxLength + 1) return curveProbCache
        // 整条曲线共用一个 config：lengthProbability 只读 maxLength 和 lengthGradient。
        val cfg = KuchiguseConfig(maxLength = maxLength, lengthGradient = gradient)
        val out = DoubleArray(maxLength + 1)
        for (len in 0..maxLength) out[len] = cfg.lengthProbability(len)
        curveProbCache = out
        curveDirty = false
        return out
    }

    private fun dpF(v: Float): Float = v * resources.displayMetrics.density
    private fun dpI(v: Int): Float = dpF(v.toFloat())
    private fun sp(v: Int): Float = v * resources.displayMetrics.scaledDensity

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = android.view.View.MeasureSpec.getSize(widthMeasureSpec)
        val h = dpI(120)
        setMeasuredDimension(w, h.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val padL = dpI(6)
        val padR = dpI(6)
        val padT = dpI(10)
        val padB = dpI(18)
        val plotW = w - padL - padR
        val plotH = h - padT - padB

        val alpha = if (isEnabled) 1f else 0.4f
        val a = (255 * alpha).toInt()

        axisPaint.alpha = a
        gridPaint.alpha = a
        curvePaint.alpha = a
        dotPaint.alpha = a
        labelPaint.alpha = a
        // 填充色自己带 0x33（20%），控件禁用时再整体降到 40%：
        // 0x33 × 0.4 ≈ 0x14。直接写 255 会把填充涂成实心，和曲线同色就看不出差别了。
        curveFill.alpha = (FILL_ALPHA * alpha).toInt()

        val steps = if (maxLength <= 0) 0 else maxLength
        fun xOf(len: Float): Float = padL + (len / steps) * plotW
        fun yOf(p: Double): Float = padT + ((1.0 - p.coerceIn(0.0, 1.0)) * plotH).toFloat()

        // gridlines at y = 100%, 75%, 50%, 25%, 0%
        for ((qi, qt) in QUANTILES.withIndex()) {
            val gy = yOf(qt)
            canvas.drawLine(padL, gy, w - padR, gy, if (qt == 0.0 || qt == 1.0) axisPaint else gridPaint)
            canvas.drawText(
                PCT_LABELS[qi], w - padR, gy - dpI(3),
                labelPaint.apply { textAlign = Paint.Align.RIGHT }
            )
        }
        // x axis line
        canvas.drawLine(padL, yOf(0.0), w - padR, yOf(0.0), axisPaint)

        if (steps == 0) {
            canvas.drawText(
                "off", padL, padT + dpI(12),
                labelPaint.apply { textAlign = Paint.Align.LEFT }
            )
            return
        }

        // 曲线概率只跟 maxLength/gradient 有关，缓存起来：每帧重算 steps+1 次 Math.pow 纯属浪费。
        // 每帧只按当前控件尺寸重投影坐标。
        val probs = curveProbs()
        val path = Path()
        val fill = Path()
        fill.moveTo(xOf(0f), yOf(1.0))
        var started = false
        for (len in 0..steps) {
            val p = probs[len]
            val x = xOf(len.toFloat())
            val y = yOf(p)
            if (!started) {
                path.moveTo(x, y)
                fill.lineTo(x, y)
                started = true
            } else {
                path.lineTo(x, y)
                fill.lineTo(x, y)
            }
            canvas.drawCircle(x, y, dpI(2), dotPaint)
        }
        fill.lineTo(w - padR, yOf(0.0))
        fill.lineTo(padL, yOf(0.0))
        fill.close()
        canvas.drawPath(fill, curveFill)
        canvas.drawPath(path, curvePaint)

        canvas.drawText(
            "0", padL, h - dpI(3),
            labelPaint.apply { textAlign = Paint.Align.LEFT }
        )
        canvas.drawText(
            maxLength.toString(), w - padR, h - dpI(3),
            labelPaint.apply { textAlign = Paint.Align.RIGHT }
        )
    }
}