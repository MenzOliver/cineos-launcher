package br.com.cineos.launcher.ui

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.KeyEvent
import android.view.View
import br.com.cineos.launcher.Dates
import br.com.cineos.launcher.Language
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.R
import br.com.cineos.launcher.personal.Rating
import br.com.cineos.launcher.personal.ratingLabel
import br.com.cineos.launcher.personal.ratingText
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A value changed directly by the arrows, inside a sheet. OK keeps what is on screen. */
@SuppressLint("ViewConstructor")
internal abstract class Picker(protected val tv: Cinema, private val room: Int, private val confirm: () -> Unit) : View(tv.context) {
    protected val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val inset = tv.px(Gap.BLOCK)
    private var down = false

    init {
        id = generateViewId()
        isFocusable = true
        defaultFocusHighlightEnabled = false
    }

    /** Returns whether this arrow belongs to the picker. The others move the focus. */
    protected abstract fun arrow(code: Int, repeat: Int): Boolean
    protected abstract fun describe(): CharSequence

    protected fun changed() {
        contentDescription = describe()
        invalidate()
        if (isFocused) announceForAccessibility(contentDescription)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), tv.px(room))

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        if (code.confirms) {
            if (event.repeatCount == 0) down = true
            return true
        }
        return arrow(code, event.repeatCount) || super.onKeyDown(code, event)
    }

    override fun onKeyUp(code: Int, event: KeyEvent): Boolean {
        if (!code.confirms) return super.onKeyUp(code, event)
        // The press that opened the sheet ends here, and it is not an answer.
        if (down && !event.isCanceled) confirm()
        down = false
        return true
    }

    /** The surface of a group, with the ring of the focus around what is being adjusted. */
    protected fun drawSurface(canvas: Canvas) {
        val round = tv.px(14f)
        fill.style = Paint.Style.FILL
        fill.color = 0x12EBE1D8
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), round, round, fill)
        if (!isFocused) return
        val stroke = tv.px(2.5f)
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = stroke
        fill.color = tv.ink
        canvas.drawRoundRect(stroke / 2, stroke / 2, width - stroke / 2, height - stroke / 2, round, round, fill)
        fill.style = Paint.Style.FILL
    }

    override fun onFocusChanged(gain: Boolean, direction: Int, previous: Rect?) {
        super.onFocusChanged(gain, direction, previous)
        down = false
        invalidate()
    }
}

/** The rating of the viewer, one tenth at a time. A held arrow takes half points, so the other end of the scale is close. */
@SuppressLint("ViewConstructor")
internal class RatingPicker(tv: Cinema, var value: Int, confirm: () -> Unit) : Picker(tv, 112, confirm) {
    private val label = tv.paint(44, 700).apply { fontFeatureSettings = "tnum" }
    private val scale = tv.paint(18, 500)
    private val box = RectF()

    init {
        contentDescription = describe()
    }

    override fun describe(): CharSequence = context.ratingLabel(Rating.of(value))

    override fun arrow(code: Int, repeat: Int): Boolean {
        val step = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> return false
        }
        val next = when {
            repeat < HELD -> value + step
            // Half points answer at a pace the eye can follow.
            repeat % 3 != 0 -> return true
            step > 0 -> (value / HALF + 1) * HALF
            else -> (value - 1) / HALF * HALF
        }.coerceIn(Rating.MIN, Rating.MAX)
        if (next != value) {
            value = next
            changed()
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        drawSurface(canvas)
        label.color = if (isFocused) tv.ink else tv.muted
        val base = tv.px(Gap.BUTTON) - label.ascent()
        val number = ratingText(Rating.of(value))
        canvas.drawText(number, inset.toFloat(), base, label)
        scale.color = tv.muted
        canvas.drawText(tv.string(R.string.personal_rating_scale), inset + label.measureText(number) + tv.px(Gap.TEXT), base, scale)
        val thick = tv.px(6f)
        val y = tv.px(88f)
        box.set(inset.toFloat(), y - thick / 2, (width - inset).toFloat(), y + thick / 2)
        fill.color = 0x38EBE1D8
        canvas.drawRoundRect(box, thick, thick, fill)
        val end = box.left + box.width() * value / Rating.MAX
        box.right = end.coerceAtLeast(box.left + thick)
        fill.color = tv.amber
        canvas.drawRoundRect(box, thick, thick, fill)
        if (isFocused) {
            fill.color = tv.ink
            canvas.drawCircle(end.coerceIn(inset + tv.px(9f), width - inset - tv.px(9f)), y, tv.px(9f), fill)
        }
    }

    private companion object {
        const val HALF = 5
        /** Repeats of a held arrow before it speeds up. */
        const val HELD = 8
    }
}

/** How much of the title was watched, in steps of five. */
@SuppressLint("ViewConstructor")
internal class ProgressPicker(tv: Cinema, var value: Int, confirm: () -> Unit) : Picker(tv, 100, confirm) {
    private val label = tv.paint(38, 700).apply { fontFeatureSettings = "tnum" }
    private val box = RectF()

    init {
        contentDescription = describe()
    }

    override fun describe(): CharSequence = tv.string(R.string.personal_percent, value)

    override fun arrow(code: Int, repeat: Int): Boolean {
        val next = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> (value - 1) / STEP * STEP
            KeyEvent.KEYCODE_DPAD_RIGHT -> (value / STEP + 1) * STEP
            else -> return false
        }.coerceIn(0, 100)
        if (next != value) {
            value = next
            changed()
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        drawSurface(canvas)
        label.color = if (isFocused) tv.ink else tv.muted
        canvas.drawText(tv.string(R.string.sheet_percent, value), inset.toFloat(), tv.px(Gap.BUTTON) - label.ascent(), label)
        val thick = tv.px(6f)
        val y = tv.px(78f)
        box.set(inset.toFloat(), y - thick / 2, (width - inset).toFloat(), y + thick / 2)
        fill.color = 0x38EBE1D8
        canvas.drawRoundRect(box, thick, thick, fill)
        val end = box.left + box.width() * value / 100f
        box.right = end.coerceAtLeast(box.left + thick)
        fill.color = tv.amber
        canvas.drawRoundRect(box, thick, thick, fill)
        if (isFocused) {
            fill.color = tv.ink
            canvas.drawCircle(end.coerceIn(inset + tv.px(9f), width - inset - tv.px(9f)), y, tv.px(9f), fill)
        }
    }

    private companion object {
        const val STEP = 5
    }
}

/** Day, month and year side by side. Up and down turn the column in use, and the neighbours show where each one leads. */
@SuppressLint("ViewConstructor")
internal class DateWheel(tv: Cinema, var value: LocalDate, confirm: () -> Unit) : Picker(tv, 176, confirm) {
    private var column = 0
    private val number = tv.paint(20, 650).apply { textAlign = Paint.Align.CENTER; fontFeatureSettings = "tnum" }
    private val caption = tv.paint(14, 500)
    private val box = RectF()
    /** In the order that the language writes them. */
    private val units = if (Locality.language == Language.ENGLISH) listOf(ChronoUnit.MONTHS, ChronoUnit.DAYS, ChronoUnit.YEARS)
        else listOf(ChronoUnit.DAYS, ChronoUnit.MONTHS, ChronoUnit.YEARS)

    init {
        contentDescription = describe()
    }

    override fun describe(): CharSequence = Dates.long(value)

    override fun arrow(code: Int, repeat: Int): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> column = (column - 1).coerceAtLeast(0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> column = (column + 1).coerceAtMost(units.lastIndex)
            KeyEvent.KEYCODE_DPAD_UP -> value = moved(column, -1)
            KeyEvent.KEYCODE_DPAD_DOWN -> value = moved(column, 1)
            else -> return false
        }
        changed()
        return true
    }

    private fun moved(column: Int, by: Long) = value.plus(by, units[column]).coerceIn(FIRST, LAST)

    private fun text(column: Int, date: LocalDate) = when (units[column]) {
        ChronoUnit.DAYS -> date.dayOfMonth.toString()
        ChronoUnit.MONTHS -> Dates.shortMonth(date.month)
        else -> date.year.toString()
    }

    override fun onDraw(canvas: Canvas) {
        val gap = tv.px(Gap.TEXT).toFloat()
        val wide = (width - 2 * inset - 2 * gap) / units.size
        val tall = tv.px(44f)
        val middle = tv.px(70f)
        for (index in units.indices) {
            val left = inset + index * (wide + gap)
            val active = isFocused && index == column
            box.set(left, middle - tall / 2, left + wide, middle + tall / 2)
            fill.color = if (active) tv.ink else 0x1FEBE1D8
            canvas.drawRoundRect(box, tv.px(10f), tv.px(10f), fill)
            val base = middle - (number.ascent() + number.descent()) / 2
            number.color = if (active) tv.surface else tv.ink
            canvas.drawText(text(index, value), box.centerX(), base, number)
            number.color = if (active) 0x99EBE1D8.toInt() else 0x4DEBE1D8
            for (side in intArrayOf(-1, 1)) canvas.drawText(text(index, moved(index, side.toLong())), box.centerX(), base + side * tall * .92f, number)
        }
        caption.color = tv.soft
        canvas.drawText(Dates.capital(contentDescription.toString()), inset.toFloat(), tv.px(148f) - caption.ascent(), caption)
    }

    private companion object {
        val FIRST: LocalDate = LocalDate.of(1, 1, 1)
        val LAST: LocalDate = LocalDate.of(9999, 12, 31)
    }
}
