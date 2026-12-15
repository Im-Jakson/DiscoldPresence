package com.discold.presence

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

object C {
    const val ACCENT = 0xFF8B97FF.toInt()
    const val TEXT = 0xFFECEDF2.toInt()
    const val MUTED = 0xFFA3A7B8.toInt()
    const val GREEN = 0xFF6EE7A0.toInt()
    const val AMBER = 0xFFF6B26B.toInt()
    const val GLASS = 0x1CFFFFFF
    const val GLASS_STRONG = 0x2EFFFFFF
    const val STROKE = 0x30FFFFFF
    const val DARK = 0xFF0B0C10.toInt()
}

class Ui(private val ctx: Context) {
    fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

    fun glass(radiusDp: Int, fill: Int = C.GLASS, stroke: Int = C.STROKE): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(1), stroke)
        }

    fun solid(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(radiusDp).toFloat() }

    /** Built-in wallpaper styles: top, bottom, glow A, glow B. */
    private val presets = arrayOf(
        intArrayOf(0xFF14151C.toInt(), 0xFF0A0B0F.toInt(), 0x488B97FF, 0x286EE7A0),
        intArrayOf(0xFF0D1B2A.toInt(), 0xFF05080F.toInt(), 0x4838BDF8, 0x2822D3EE),
        intArrayOf(0xFF241226.toInt(), 0xFF0C0810.toInt(), 0x48FB7185, 0x28F59E0B),
        intArrayOf(0xFF0F1D17.toInt(), 0xFF070B09.toInt(), 0x4834D399, 0x2884CC16),
        intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt(), 0x00000000, 0x00000000)
    )

    fun background(preset: Int = 0): LayerDrawable {
        val p = presets[preset.coerceIn(0, presets.size - 1)]
        val base = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(p[0], p[1]))
        val glowA = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = dp(420).toFloat()
            setGradientCenter(0.85f, 0.06f)
            colors = intArrayOf(p[2], p[2] and 0x00FFFFFF)
        }
        val glowB = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = dp(380).toFloat()
            setGradientCenter(0.1f, 0.95f)
            colors = intArrayOf(p[3], p[3] and 0x00FFFFFF)
        }
        return LayerDrawable(arrayOf(base, glowA, glowB))
    }

    fun text(s: String, sizeSp: Float, color: Int = C.TEXT, bold: Boolean = false): TextView =
        TextView(ctx).apply {
            text = s
            textSize = sizeSp
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
           top: Int = 0, bottom: Int = 0, weight: Float = 0f): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top); bottomMargin = dp(bottom) }

    fun card(radiusDp: Int = 20, pad: Int = 16): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = glass(radiusDp)
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
    }

    fun primary(label: String, onClick: () -> Unit): Button = Button(ctx).apply {
        text = label
        isAllCaps = false
        setTextColor(C.DARK)
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        background = solid(C.ACCENT, 14)
        stateListAnimator = null
        minimumHeight = dp(48)
        setOnClickListener { onClick() }
    }

    fun ghost(label: String, onClick: () -> Unit): Button = Button(ctx).apply {
        text = label
        isAllCaps = false
        setTextColor(C.TEXT)
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        background = glass(14, C.GLASS_STRONG)
        stateListAnimator = null
        minimumHeight = dp(48)
        setOnClickListener { onClick() }
    }

    fun pill(label: String, color: Int, bg: Int): TextView = TextView(ctx).apply {
        text = label
        textSize = 12f
        setTextColor(color)
        typeface = Typeface.DEFAULT_BOLD
        background = solid(bg, 999)
        setPadding(dp(12), dp(6), dp(12), dp(6))
    }

    fun avatar(sizeDp: Int): ImageView = ImageView(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        scaleType = ImageView.ScaleType.CENTER_CROP
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
    }

    fun gravityCenter(v: LinearLayout): LinearLayout { v.gravity = Gravity.CENTER; return v }
}

/** Simple bar chart drawn with Canvas. */
class BarChart(ctx: Context) : View(ctx) {
    var values: DoubleArray = DoubleArray(0)
        set(v) { field = v; invalidate() }
    var labels: List<String> = emptyList()
        set(v) { field = v; invalidate() }
    var highlight: Int = -1

    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = C.MUTED
        textAlign = Paint.Align.CENTER
        textSize = 11f * ctx.resources.displayMetrics.scaledDensity
    }

    override fun onDraw(canvas: Canvas) {
        val n = values.size
        if (n == 0) return
        val labelH = label.textSize * 1.6f
        val h = height - labelH
        val max = (values.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
        val slot = width.toFloat() / n
        val bw = slot * 0.62f
        val r = minOf(bw / 2f, 10f * resources.displayMetrics.density)
        for (i in 0 until n) {
            val bh = (values[i] / max * (h - 6f)).toFloat().coerceAtLeast(if (values[i] > 0) 4f else 2f)
            val left = i * slot + (slot - bw) / 2f
            bar.color = if (i == highlight) C.ACCENT else 0xFF3A4070.toInt()
            canvas.drawRoundRect(RectF(left, h - bh, left + bw, h), r, r, bar)
            val l = labels.getOrNull(i)
            if (!l.isNullOrEmpty()) canvas.drawText(l, i * slot + slot / 2f, height - 4f, label)
        }
    }
}
