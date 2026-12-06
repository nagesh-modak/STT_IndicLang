package com.lelekaka.sarvamstt

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

/** Small live microphone indicator that grows and shrinks with the captured sound level. */
class AudioBarsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.brand_error)
    }
    private var level = 0f

    fun setLevel(value: Float) {
        level = value.coerceIn(0f, 1f)
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val gap = width * 0.08f
        val barWidth = (width - gap * 3) / 4f
        val factors = floatArrayOf(0.45f, 0.75f, 1f, 0.62f)
        factors.forEachIndexed { index, factor ->
            val barHeight = max(
                this.height * 0.16f,
                this.height * (0.16f + level * 0.84f * factor),
            )
            val left = index * (barWidth + gap)
            val top = (this.height - barHeight) / 2f
            val bottom = top + barHeight
            canvas.drawRoundRect(
                left,
                top,
                left + barWidth,
                bottom,
                barWidth / 2f,
                barWidth / 2f,
                paint,
            )
        }
    }
}