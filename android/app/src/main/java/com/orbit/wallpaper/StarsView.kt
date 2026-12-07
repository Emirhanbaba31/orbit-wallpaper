package com.orbit.wallpaper

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import java.util.Random

/**
 * Static cosmic background inspired by Windows Orbit:
 * 170 deterministically seeded stars plus a subtly shaded ringed planet in the bottom-right corner.
 */
class StarsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class Star(val xNorm: Float, val yNorm: Float, val radiusDp: Float, val alpha: Int)

    private val density = resources.displayMetrics.density
    private val stars: List<Star> = buildList(STAR_COUNT) {
        val rnd = Random(STAR_SEED)
        repeat(STAR_COUNT) {
            val sizeDp = if (rnd.nextDouble() < 0.9) 1f else 2f
            val alpha = ((0.12 + rnd.nextDouble() * 0.6) * 255.0).toInt().coerceIn(0, 255)
            val xNorm = rnd.nextDouble().toFloat()
            val yNorm = rnd.nextDouble().toFloat()
            add(Star(xNorm, yNorm, sizeDp * 0.5f, alpha))
        }
    }

    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val planetFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val planetStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1C1C1C")
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#222222")
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }

    private var planetCx = 0f
    private var planetCy = 0f
    private var planetRadius = 0f
    private val ringRect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        val base = minOf(w, h).toFloat()
        planetRadius = base * 0.56f
        planetCx = w * 1.02f
        planetCy = h * 1.13f

        planetFillPaint.shader = RadialGradient(
            planetCx - planetRadius * 0.4f,
            planetCy - planetRadius * 0.5f,
            planetRadius * 1.8f,
            Color.parseColor("#151515"),
            Color.BLACK,
            Shader.TileMode.CLAMP
        )

        val ringCx = planetCx
        val ringCy = planetCy - planetRadius * 0.16f
        val ringRx = planetRadius * 1.5f
        val ringRy = planetRadius * 0.41f
        ringRect.set(
            ringCx - ringRx,
            ringCy - ringRy,
            ringCx + ringRx,
            ringCy + ringRy
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawColor(Color.BLACK)

        for (star in stars) {
            starPaint.alpha = star.alpha
            canvas.drawCircle(star.xNorm * w, star.yNorm * h, star.radiusDp * density, starPaint)
        }

        if (planetRadius > 0f) {
            canvas.drawCircle(planetCx, planetCy, planetRadius, planetFillPaint)
            canvas.drawCircle(planetCx, planetCy, planetRadius, planetStrokePaint)

            canvas.save()
            canvas.rotate(-14f, ringRect.centerX(), ringRect.centerY())
            canvas.drawOval(ringRect, ringPaint)
            canvas.restore()
        }
    }

    companion object {
        private const val STAR_SEED = 7L
        private const val STAR_COUNT = 170
    }
}
