package com.lumiai.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import java.util.Calendar
import kotlin.math.sin
import kotlin.random.Random

class WeatherBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    // "auto", "morning", "noon", "night", "rain", "snow", "off"
    private var mode: String = "auto"
    private var liveIsRaining: Boolean = false
    private var liveIsSnowing: Boolean = false

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var timeTick: Float = 0f

    private data class Star(val x: Float, val y: Float, val r: Float, val phase: Float)
    private data class Drop(var x: Float, var y: Float, val speed: Float, val len: Float)
    private data class Flake(var x: Float, var y: Float, val speed: Float, val r: Float, val drift: Float)

    private val stars = List(42) {
        Star(Random.nextFloat(), Random.nextFloat() * 0.58f, 1.3f + Random.nextFloat() * 2.5f, Random.nextFloat() * 6.28f)
    }
    private val drops = List(55) {
        Drop(Random.nextFloat(), Random.nextFloat(), 0.018f + Random.nextFloat() * 0.022f, 26f + Random.nextFloat() * 34f)
    }
    private val flakes = List(40) {
        Flake(Random.nextFloat(), Random.nextFloat(), 0.002f + Random.nextFloat() * 0.003f, 2.5f + Random.nextFloat() * 4.5f, Random.nextFloat() * 6.28f)
    }

    fun setBackdropMode(newMode: String) {
        mode = newMode
        invalidate()
    }

    fun setLiveWeather(isRaining: Boolean, isSnowing: Boolean) {
        liveIsRaining = isRaining
        liveIsSnowing = isSnowing
        invalidate()
    }

    private fun resolveActiveScene(): String {
        if (mode != "auto") return mode
        if (liveIsSnowing) return "snow"
        if (liveIsRaining) return "rain"
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (hour) {
            in 5..10 -> "morning"
            in 11..16 -> "noon"
            in 17..18 -> "morning" // warm twilight
            else -> "night"
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val scene = resolveActiveScene()
        if (scene == "off") return

        timeTick += 0.03f

        when (scene) {
            "morning" -> {
                bgPaint.shader = LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(
                        Color.argb(95, 255, 198, 130),
                        Color.argb(32, 255, 224, 178),
                        Color.argb(0, 0, 0, 0)
                    ),
                    floatArrayOf(0f, 0.35f, 0.72f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, bgPaint)

                // Soft morning sunbeam glow from top-right
                rayPaint.shader = RadialGradient(
                    w * 0.85f, h * 0.08f, w * 0.7f,
                    intArrayOf(Color.argb(115, 255, 232, 170), Color.argb(0, 255, 200, 120)),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(w * 0.85f, h * 0.08f, w * 0.7f, rayPaint)
            }
            "noon" -> {
                bgPaint.shader = LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(
                        Color.argb(90, 135, 206, 250),
                        Color.argb(28, 224, 242, 254),
                        Color.argb(0, 0, 0, 0)
                    ),
                    floatArrayOf(0f, 0.38f, 0.75f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, bgPaint)

                // Bright overhead sun shimmer
                rayPaint.shader = RadialGradient(
                    w * 0.5f, h * 0.02f, w * 0.65f,
                    intArrayOf(Color.argb(120, 255, 250, 220), Color.argb(0, 186, 230, 253)),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(w * 0.5f, h * 0.02f, w * 0.65f, rayPaint)
            }
            "night" -> {
                bgPaint.shader = LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(
                        Color.argb(115, 8, 12, 34),
                        Color.argb(40, 15, 23, 42),
                        Color.argb(0, 0, 0, 0)
                    ),
                    floatArrayOf(0f, 0.45f, 0.82f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, bgPaint)

                // Twinkling stars
                for (s in stars) {
                    val alpha = (95 + 145 * ((sin(timeTick + s.phase) + 1f) * 0.5f)).toInt().coerceIn(40, 240)
                    particlePaint.color = Color.argb(alpha, 240, 249, 255)
                    canvas.drawCircle(s.x * w, s.y * h, s.r, particlePaint)
                }
                postInvalidateOnAnimation()
            }
            "rain" -> {
                bgPaint.shader = LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(
                        Color.argb(95, 15, 23, 42),
                        Color.argb(45, 30, 58, 138),
                        Color.argb(15, 15, 23, 42)
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, bgPaint)

                particlePaint.color = Color.argb(145, 186, 230, 253)
                particlePaint.strokeWidth = 2.4f
                for (d in drops) {
                    val sx = d.x * w
                    val sy = d.y * h
                    canvas.drawLine(sx, sy, sx - 6f, sy + d.len, particlePaint)
                    d.y += d.speed
                    d.x -= 0.002f
                    if (d.y > 1.05f) {
                        d.y = -0.06f
                        d.x = Random.nextFloat() * 1.15f
                    }
                }
                postInvalidateOnAnimation()
            }
            "snow" -> {
                bgPaint.shader = LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(
                        Color.argb(85, 148, 163, 184),
                        Color.argb(30, 226, 232, 240),
                        Color.argb(0, 0, 0, 0)
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, bgPaint)

                for (f in flakes) {
                    val sx = (f.x * w) + sin(timeTick + f.drift) * 18f
                    val sy = f.y * h
                    particlePaint.color = Color.argb(190, 248, 250, 252)
                    canvas.drawCircle(sx, sy, f.r, particlePaint)
                    f.y += f.speed
                    if (f.y > 1.04f) {
                        f.y = -0.04f
                        f.x = Random.nextFloat()
                    }
                }
                postInvalidateOnAnimation()
            }
        }
    }
}
