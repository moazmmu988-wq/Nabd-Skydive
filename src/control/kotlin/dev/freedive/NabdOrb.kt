package dev.freedive

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.View
import android.view.animation.AnimationUtils
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * نَبْض's orb, drawn where their portrait used to be.
 *
 * Every number here is the number نَبْض draws with: the halo is the largest thing on screen and it
 * carries the state, the glass is obsidian with two gold ribbon groups turning against each other,
 * a 110 degree comet never stops, and the rim wears a champagne bezel. Nine states, because
 * «listening» and «hearing him» are different things to a man looking at it from across a room.
 */
internal enum class OrbLook {
    IDLE, LISTENING, HEARING, THINKING, ACTING, SPEAKING, WAITING, SUCCESS, ERROR;

    val halo: Int
        get() = when (this) {
            IDLE -> 0xFF9A7B44.toInt()
            LISTENING -> 0xFFFFDE9E.toInt()
            HEARING -> 0xFFFFF1CE.toInt()
            THINKING -> 0xFFE8B87A.toInt()
            ACTING -> 0xFF9CC2E6.toInt()
            SPEAKING -> 0xFFF2E8D4.toInt()
            WAITING -> 0xFFFFDE9E.toInt()
            SUCCESS -> 0xFF8CD696.toInt()
            ERROR -> 0xFFE87050.toInt()
        }
}

private enum class Beat { CALM, HEART, BREATH, VOICE, NONE }

private class Mode(
    val arcSpeed: Float, val arcOp: Float, val beat: Beat, val glow: Float, val rib: Float,
    val ribdur: Float, val tint: Int?, val halo: Int,
    val ripplePeriod: Float = 0f, val rippleRings: Int = 0, val rippleAlpha: Float = 0f,
    val shake: Boolean = false
)

private fun modeOf(look: OrbLook): Mode = when (look) {
    OrbLook.IDLE -> Mode(45f, 0.55f, Beat.CALM, 0.16f, 0.42f, 40f, null, 0xFF9A7B44.toInt())
    OrbLook.LISTENING -> Mode(138f, 0.95f, Beat.HEART, 0.50f, 0.75f, 18f, null, 0xFFFFDE9E.toInt(),
        2100f, 1, 0.34f)
    OrbLook.HEARING -> Mode(215f, 1.00f, Beat.HEART, 0.88f, 1.00f, 13f, null, 0xFFFFF1CE.toInt(),
        950f, 2, 0.60f)
    OrbLook.THINKING -> Mode(300f, 1.00f, Beat.BREATH, 0.30f, 0.60f, 9f, null, 0xFFE8B87A.toInt())
    OrbLook.ACTING -> Mode(345f, 1.00f, Beat.BREATH, 0.58f, 0.50f, 7f, null, 0xFF9CC2E6.toInt())
    OrbLook.SPEAKING -> Mode(106f, 0.90f, Beat.VOICE, 0.45f, 0.85f, 12f, null, 0xFFF2E8D4.toInt())
    OrbLook.WAITING -> Mode(60f, 0.85f, Beat.CALM, 0.62f, 0.60f, 26f, null, 0xFFFFDE9E.toInt(),
        1500f, 2, 0.85f)
    OrbLook.SUCCESS -> Mode(0f, 0.90f, Beat.NONE, 0.80f, 0.55f, 30f, 0x8C33D696.toInt(), 0xFF8CD696.toInt())
    OrbLook.ERROR -> Mode(14f, 0.85f, Beat.NONE, 0.70f, 0.35f, 46f, 0xE85070D4.toInt(), 0xFFE87050.toInt(),
        shake = true)
}

private const val SWITCH_MS = 260f
private const val BEAT_MS = 1100f
private const val RIB_BOX = 1.24f

private val GOLD_BEZEL = intArrayOf(
    0xFF5A4520.toInt(), 0xFFC79A55.toInt(), 0xFFE8C98A.toInt(), 0xFFFFF6E0.toInt(), 0xFFD9B25A.toInt(),
    0xFF6B5024.toInt(), 0xFFA9843F.toInt(), 0xFFF3DFB0.toInt(), 0xFF5A4520.toInt()
)

private val SPHERE_STOPS = floatArrayOf(0f, 0.52f, 1f)
private val SPHERE_COLORS = intArrayOf(0xFF12161D.toInt(), 0xFF080A0F.toInt(), 0xFF020306.toInt())

private class Ribbon(val points: FloatArray, val width: Float, val alpha: Float)

private val RIBBONS_A = listOf(
    Ribbon(floatArrayOf(6f, 64f, 24f, 46f, 38f, 72f, 56f, 50f, 80f, 24f, 96f, 40f), 4.4f, 0.95f),
    Ribbon(floatArrayOf(10f, 33f, 28f, 53f, 44f, 24f, 62f, 43f, 84f, 63f, 97f, 55f), 2.8f, 0.62f)
)
private val RIBBONS_B = listOf(
    Ribbon(floatArrayOf(18f, 82f, 33f, 58f, 50f, 78f, 64f, 56f, 79f, 42f, 92f, 48f), 2.6f, 0.55f),
    Ribbon(floatArrayOf(4f, 52f, 22f, 66f, 40f, 40f, 58f, 62f, 78f, 74f, 95f, 64f), 1.8f, 0.38f)
)

internal class NabdOrbView(context: Context) : View(context) {
    var look: OrbLook = OrbLook.IDLE
        set(value) {
            if (field == value) return
            from = field
            field = value
            since = 0f
            invalidate()
        }

    private var from = OrbLook.IDLE
    private var since = 1000f
    private var clock = 0f
    private var arc = 0f
    private var lastFrame = 0L
    private var running = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glass = Path()
    private val ribbons = Path()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        lastFrame = 0L
        postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        running = false
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        running = isVisible
        lastFrame = 0L
        if (isVisible) postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val now = AnimationUtils.currentAnimationTimeMillis()
        val dt = if (lastFrame == 0L) 16f else (now - lastFrame).toFloat().coerceIn(0f, 64f)
        lastFrame = now
        clock += dt
        since += dt
        val mode = modeOf(look)
        arc = (arc + mode.arcSpeed * dt / 1000f) % 360f

        val radius = min(width, height) * 0.40f
        if (radius <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val k = radius / 35f

        val settled = (since / SWITCH_MS).coerceIn(0f, 1f)
        val ease = 1f - (1f - settled) * (1f - settled)
        val halo = blend(modeOf(from).halo, mode.halo, ease)

        val beat = beat(clock, mode.beat)
        val amp = when (mode.beat) {
            Beat.HEART -> 0.052f * beat
            Beat.CALM -> 0.016f * beat
            Beat.BREATH -> 0.024f * beat
            Beat.VOICE -> 0.030f * beat
            Beat.NONE -> 0f
        }
        val glowAdd = when (mode.beat) {
            Beat.HEART -> 0.38f * beat
            Beat.VOICE -> 0.22f * beat
            else -> 0.05f * beat
        }
        val glow = min(1f, mode.glow + glowAdd)
        val wobble = if (mode.shake) sin(clock / 55f) * 3.2f * k else 0f

        canvas.save()
        canvas.scale(1f + amp, 1f + amp, cx, cy)

        // The halo: the largest surface says which state this is before the eye reaches the mark.
        val haloRadius = radius * 1.92f
        fill.shader = RadialGradient(
            cx, cy, haloRadius,
            intArrayOf(
                withAlpha(halo, 0.85f * glow), withAlpha(darken(halo, 0.85f), 0.44f * glow),
                Color.TRANSPARENT, Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.34f, 0.68f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, haloRadius, fill)
        fill.shader = null

        // Rings leaving the sphere: a slow swell listening, a fast one hearing him, a knock waiting.
        if (mode.rippleRings > 0 && mode.rippleAlpha > 0.01f) {
            val phase = (clock % mode.ripplePeriod) / mode.ripplePeriod
            for (i in 0 until mode.rippleRings) {
                val p = (phase + i.toFloat() / mode.rippleRings) % 1f
                val fade = (1f - p) * (1f - p)
                line.color = withAlpha(halo, mode.rippleAlpha * fade)
                line.strokeWidth = (1.3f + 1.6f * (1f - p)) * k
                canvas.drawCircle(cx, cy, radius * (1.02f + p * 0.86f), line)
            }
        }

        // The shadow it floats on.
        fill.shader = RadialGradient(
            cx, cy + radius * 1.03f, radius * 0.88f,
            intArrayOf(0x9E000000.toInt(), 0x47000000, Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 0.72f), Shader.TileMode.CLAMP
        )
        canvas.drawOval(RectF(cx - radius * 0.88f, cy + radius * 0.83f, cx + radius * 0.88f, cy + radius * 1.23f), fill)
        fill.shader = null

        // Obsidian glass.
        fill.shader = RadialGradient(cx, cy - radius * 0.12f, radius * 1.41f, SPHERE_COLORS, SPHERE_STOPS,
            Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, fill)
        fill.shader = null

        // The ribbons inside the glass, two groups turning against each other.
        glass.reset()
        glass.addOval(cx - radius, cy - radius, cx + radius, cy + radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(glass)
        drawRibbons(canvas, cx, cy, radius, k, ribbonAngle(clock, mode.ribdur), first = true, strength = mode.rib)
        drawRibbons(canvas, cx, cy, radius, k, -ribbonAngle(clock, mode.ribdur * 1.55f), first = false,
            strength = mode.rib)
        canvas.restore()

        // Bottom warmth, then the inner shadow of the glass.
        fill.shader = RadialGradient(cx + radius * 0.48f, cy + radius * 0.8f, radius * 0.9f,
            intArrayOf(0x33E8C98A, 0x00B8894A, Color.TRANSPARENT), floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP)
        canvas.drawOval(RectF(cx - radius * 0.5f, cy + radius * 0.1f, cx + radius * 1.46f, cy + radius * 1.1f), fill)
        fill.shader = null
        fill.shader = LinearGradient(cx, cy - radius, cx, cy + radius,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, 0xE6000000.toInt()), floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, fill)
        fill.shader = null

        // A success or an error tints the whole glass.
        mode.tint?.let { tint ->
            fill.shader = RadialGradient(cx, cy, radius,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, tint), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, radius, fill)
            fill.shader = null
        }

        // The specular highlight, fixed to the upper left.
        fill.shader = RadialGradient(cx - radius * 0.38f, cy - radius * 0.66f, radius * 0.92f,
            intArrayOf(0x26FFFFFF, 0x0BFFFFFF, Color.TRANSPARENT, Color.TRANSPARENT), floatArrayOf(0f, 0.34f, 0.62f, 1f),
            Shader.TileMode.CLAMP)
        canvas.drawOval(RectF(cx - radius * 0.92f, cy - radius * 1.06f, cx + radius * 0.92f, cy + radius * 0.22f), fill)
        fill.shader = null

        // 36 ticks round the rim, every third one longer, all in the state's colour.
        for (i in 0 until 36) {
            val a = (i * 10f - 90f) * PI.toFloat() / 180f
            val major = i % 3 == 0
            val r1 = radius * (if (major) 41.5f else 43f) / 50f
            val r2 = radius * 46.5f / 50f
            line.color = if (major) withAlpha(halo, 0.85f * 0.52f) else withAlpha(darken(halo, 0.88f), 0.5f * 0.52f)
            line.strokeWidth = (if (major) 1.1f else 0.8f) * k
            canvas.drawLine(cx + cos(a) * r1, cy + sin(a) * r1, cx + cos(a) * r2, cy + sin(a) * r2, line)
        }

        // The comet: transparent for 250 degrees, then it fades up to a solid white-gold tip.
        val cometRadius = radius - 1.15f * k
        val segments = 44
        for (i in 0 until segments) {
            val t = i / segments.toFloat()
            val sweep = 110f / segments
            line.color = withAlpha(0xFFFFF6E0.toInt(), mode.arcOp * t * t)
            line.strokeWidth = 2.3f * k
            canvas.drawArc(
                RectF(cx - cometRadius, cy - cometRadius, cx + cometRadius, cy + cometRadius),
                arc + wobble + i * sweep, sweep * 0.9f, false, line
            )
        }

        // The champagne bezel, fixed.
        canvas.save()
        canvas.rotate(110f, cx, cy)
        line.color = Color.WHITE
        line.strokeWidth = 1.8f * k
        line.shader = SweepGradient(cx, cy, GOLD_BEZEL, null)
        canvas.drawCircle(cx, cy, radius - 0.9f * k, line)
        line.shader = null
        canvas.restore()

        drawMark(canvas, cx, cy, radius, k)
        canvas.restore()

        if (running && ValueAnimator.areAnimatorsEnabled()) postInvalidateOnAnimation()
    }

    private fun drawMark(canvas: Canvas, cx: Float, cy: Float, radius: Float, k: Float) {
        val color = when (look) {
            OrbLook.SUCCESS -> 0xFF3CB88A.toInt()
            OrbLook.ERROR -> 0xFFD46464.toInt()
            else -> return
        }
        line.color = color
        line.strokeWidth = 4.2f * k
        val p = Path()
        if (look == OrbLook.SUCCESS) {
            p.moveTo(cx - radius * 0.34f, cy + radius * 0.02f)
            p.lineTo(cx - radius * 0.08f, cy + radius * 0.28f)
            p.lineTo(cx + radius * 0.36f, cy - radius * 0.3f)
        } else {
            p.moveTo(cx - radius * 0.24f, cy - radius * 0.24f)
            p.lineTo(cx + radius * 0.24f, cy + radius * 0.24f)
            p.moveTo(cx + radius * 0.24f, cy - radius * 0.24f)
            p.lineTo(cx - radius * 0.24f, cy + radius * 0.24f)
        }
        canvas.drawPath(p, line)
    }

    private fun drawRibbons(
        canvas: Canvas, cx: Float, cy: Float, radius: Float, k: Float, angle: Float, first: Boolean, strength: Float
    ) {
        val alpha = 0.55f * strength
        if (alpha <= 0.01f) return
        canvas.save()
        canvas.rotate(angle, cx, cy)
        for (ribbon in if (first) RIBBONS_A else RIBBONS_B) {
            val p = ribbon.points
            ribbons.reset()
            ribbons.moveTo(px(p[0], cx, radius), py(p[1], cy, radius))
            ribbons.cubicTo(px(p[2], cx, radius), py(p[3], cy, radius), px(p[4], cx, radius), py(p[5], cy, radius),
                px(p[6], cx, radius), py(p[7], cy, radius))
            // The preview's S command: the first control point mirrors the one before it.
            ribbons.cubicTo(px(2f * p[6] - p[4], cx, radius), py(2f * p[7] - p[5], cy, radius),
                px(p[8], cx, radius), py(p[9], cy, radius), px(p[10], cx, radius), py(p[11], cy, radius))
            val width = ribbon.width * 2f * radius * RIB_BOX / 100f * 0.55f
            val a = alpha * ribbon.alpha
            line.shader = LinearGradient(
                px(0f, cx, radius), py(20f, cy, radius), px(100f, cx, radius), py(80f, cy, radius),
                intArrayOf(Color.TRANSPARENT, withAlpha(0xFFEFC6, a), withAlpha(0xF0CE84, a * 0.85f),
                    withAlpha(0xC9A227, 0f)),
                floatArrayOf(0f, 0.34f, 0.62f, 1f), Shader.TileMode.CLAMP
            )
            line.strokeWidth = width
            // The preview blurs these by 0.9px: a wider, fainter pass underneath does the same.
            line.alpha = (255 * 0.12f).toInt()
            canvas.drawPath(ribbons, line)
            line.alpha = 255
            canvas.drawPath(ribbons, line)
        }
        line.shader = null
        canvas.restore()
    }

    private fun px(x: Float, cx: Float, radius: Float) = cx - radius * RIB_BOX + x / 100f * 2f * radius * RIB_BOX
    private fun py(y: Float, cy: Float, radius: Float) = cy - radius * RIB_BOX + y / 100f * 2f * radius * RIB_BOX

    private fun ribbonAngle(ms: Float, seconds: Float) = (ms / (seconds * 1000f) * 360f) % 360f

    private fun withAlpha(color: Int, alpha: Float): Int =
        Color.argb((255 * alpha.coerceIn(0f, 1f)).toInt(), Color.red(color), Color.green(color), Color.blue(color))

    private fun darken(color: Int, factor: Float): Int =
        Color.rgb((Color.red(color) * factor).toInt(), (Color.green(color) * factor).toInt(), (Color.blue(color) * factor).toInt())

    private fun blend(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
    )

    private companion object {
        fun easeOutQuad(t: Float) = 1f - (1f - t) * (1f - t)

        fun pulse(p: Float, start: Float, attack: Float, decay: Float, amp: Float): Float {
            val x = p - start
            if (x < 0f) return 0f
            if (x < attack) return amp * easeOutQuad(x / attack)
            val y = (x - attack) / decay
            if (y >= 1f) return 0f
            return amp * (1f - y).pow(2.2f)
        }

        fun beat(ms: Float, kind: Beat): Float = when (kind) {
            Beat.CALM -> 0.5f - 0.5f * cos(((ms % 2600f) / 2600f) * 2f * PI.toFloat())
            Beat.BREATH -> 0.5f - 0.5f * cos(((ms % 2400f) / 2400f) * 2f * PI.toFloat())
            Beat.VOICE -> {
                val s = sin(ms / 137f) * 0.42f + sin(ms / 61f + 1.7f) * 0.3f +
                    sin(ms / 233f + 0.6f) * 0.22f + sin(ms / 33f) * 0.08f
                (0.55f + s).coerceIn(0f, 1f)
            }
            Beat.HEART -> {
                val p = ms % BEAT_MS
                min(1.15f, pulse(p, 0f, 88f, 300f, 1f) + pulse(p, 232f, 66f, 205f, 0.44f))
            }
            Beat.NONE -> 0f
        }
    }
}
