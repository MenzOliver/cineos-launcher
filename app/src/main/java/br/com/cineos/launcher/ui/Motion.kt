package br.com.cineos.launcher.ui

import android.animation.ValueAnimator
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.exp

/** One clock for the whole launcher. Only the backdrop may take longer than a key press can feel. */
internal object Motion {
    const val PRESS = 110L
    const val FOCUS = 150L
    const val SWAP = 180L
    const val PANEL_IN = 260L
    const val PANEL_OUT = 160L
    const val ART = 380L
    /** A change that nobody asked for with the remote. It should be noticed only after it has happened. */
    const val DRIFT = 1_400L

    /** Covers most of the distance in the first frames, so the reply to the remote reads as immediate. */
    val OUT = PathInterpolator(.23f, 1f, .32f, 1f)
    /** Starts and ends slowly. */
    val EASE = PathInterpolator(.45f, 0f, .55f, 1f)
    val PANEL = PathInterpolator(.32f, .72f, 0f, 1f)

    val enabled: Boolean get() = ValueAnimator.areAnimatorsEnabled()
}

/**
 * Sets the opacity of what is inside a group, one view at a time. On Android 9 a group with its own
 * alpha repaints everything through a filter, and on the Fire TV that alone cost half of the frames.
 */
internal fun View.veil(value: Float) {
    if (this is ViewGroup) {
        (background as? GlassPane)?.veil(value)
        (this as? Veiled)?.veiled(value)
        for (index in 0 until childCount) getChildAt(index).veil(value)
    } else if (alpha != value) alpha = value
}

/**
 * Critically damped movement. A new target keeps the current speed, so holding an arrow is one
 * continuous glide instead of a chain of animations that brake at every step.
 */
internal class Glide(
    var response: Float = .36f,
    private val onStep: (Float) -> Unit,
) : Choreographer.FrameCallback {
    var value = 0f
        private set
    var target = 0f
        private set
    private var velocity = 0f
    private var previousFrame = 0L
    private var running = false

    fun jump(to: Float) {
        stop()
        target = to
        value = to
        onStep(to)
    }

    fun glide(to: Float) {
        if (!Motion.enabled) return jump(to)
        target = to
        if (running || value == to) return
        running = true
        previousFrame = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun stop() {
        if (running) Choreographer.getInstance().removeFrameCallback(this)
        running = false
        velocity = 0f
    }

    override fun doFrame(now: Long) {
        val elapsed = if (previousFrame == 0L) FIRST_FRAME else ((now - previousFrame) / 1e9f).coerceIn(.001f, .064f)
        previousFrame = now
        val omega = TURN / response
        val distance = value - target
        val push = velocity + omega * distance
        val decay = exp(-omega * elapsed)
        value = target + (distance + push * elapsed) * decay
        velocity = (velocity - omega * push * elapsed) * decay
        if (abs(value - target) < .5f && abs(velocity) < 40f) {
            value = target
            velocity = 0f
            running = false
        } else Choreographer.getInstance().postFrameCallback(this)
        onStep(value)
    }

    private companion object {
        const val TURN = 6.2831855f
        const val FIRST_FRAME = 1f / 60
    }
}
