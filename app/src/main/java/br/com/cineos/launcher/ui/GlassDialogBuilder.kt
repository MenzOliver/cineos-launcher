package br.com.cineos.launcher.ui

import android.app.Activity
import android.app.Dialog
import android.content.DialogInterface
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import br.com.cineos.launcher.R
import kotlin.math.roundToInt

internal val Int.confirms: Boolean
    get() = this == KeyEvent.KEYCODE_DPAD_CENTER || this == KeyEvent.KEYCODE_ENTER || this == KeyEvent.KEYCODE_NUMPAD_ENTER

/** Holding OK or pressing Menu opens the options of an item. It answers while the key is still down. */
internal fun holdable(view: View, options: (() -> Unit)?) {
    if (options == null) return
    view.isLongClickable = true
    view.setOnLongClickListener { options(); true }
    view.setOnKeyListener { target, key, event ->
        when {
            key == KeyEvent.KEYCODE_MENU -> {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) options()
                true
            }
            key.confirms -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (event.repeatCount == 0) target.isPressed = true
                    else if (target.isPressed) {
                        target.isPressed = false
                        options()
                    }
                } else if (event.action == KeyEvent.ACTION_UP && target.isPressed) {
                    target.isPressed = false
                    if (!event.isCanceled) target.performClick()
                }
                true
            }
            else -> false
        }
    }
}

/** Questions and forms, in the middle of the screen. Lists of options open in a [Sheet]. */
internal class GlassDialogBuilder(private val activity: Activity, private val width: Int?) {
    private val tv = Cinema(activity)
    private var title: CharSequence? = null
    private var message: CharSequence? = null
    private var content: View? = null
    private val actions = mutableMapOf<Int, Pair<Int, DialogInterface.OnClickListener?>>()

    fun setTitle(text: CharSequence) = apply { title = text }
    fun setTitle(label: Int) = setTitle(activity.getString(label))
    fun setMessage(text: CharSequence) = apply { message = text }
    fun setMessage(label: Int) = setMessage(activity.getString(label))
    fun setView(view: View) = apply { content = view }

    fun setPositiveButton(label: Int, action: DialogInterface.OnClickListener?) =
        button(DialogInterface.BUTTON_POSITIVE, label, action)

    fun setNegativeButton(label: Int, action: DialogInterface.OnClickListener?) =
        button(DialogInterface.BUTTON_NEGATIVE, label, action)

    fun setNeutralButton(label: Int, action: DialogInterface.OnClickListener?) =
        button(DialogInterface.BUTTON_NEUTRAL, label, action)

    private fun button(which: Int, label: Int, action: DialogInterface.OnClickListener?) =
        apply { actions[which] = label to action }

    fun show() = create().apply { show() }

    fun create(): GlassDialog {
        val dialog = GlassDialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val heading = title?.let { text ->
            tv.heading(text, 22).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
        }
        val body = ScrollView(activity).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            clipToPadding = false
            addView(tv.column().apply {
                message?.let { tv.add(this, tv.text(it, 15, color = tv.soft).apply { setLineSpacing(tv.px(Gap.LINE).toFloat(), 1f) }) }
                content?.let { tv.add(this, it, if (message == null) 0 else Gap.BLOCK) }
            })
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                isFocusable = canScrollVertically(1) || canScrollVertically(-1)
            }
        }
        val footer = tv.row().apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            for (which in listOf(DialogInterface.BUTTON_POSITIVE, DialogInterface.BUTTON_NEUTRAL, DialogInterface.BUTTON_NEGATIVE)) {
                val (label, action) = actions[which] ?: continue
                val button = tv.button(label) {
                    dialog.dismiss()
                    action?.onClick(dialog, which)
                }
                dialog.buttons[which] = button
                tv.append(this, button)
            }
        }
        val maxHeight = (activity.resources.displayMetrics.heightPixels * .8f).roundToInt()
        val panel = BoundedDialogPanel(activity, maxHeight, body).apply {
            val inset = tv.px(Gap.ROW)
            setPadding(inset, inset, inset, inset)
            heading?.let { tv.add(this, it) }
            tv.add(this, body, if (heading == null) 0 else Gap.BUTTON)
            if (footer.childCount > 0) tv.add(this, footer, Gap.CARD)
        }
        dialog.setContentView(panel)
        // A question starts on the answer that changes nothing, so a second press of OK never confirms it.
        if (message != null && content == null && DialogInterface.BUTTON_POSITIVE in actions)
            dialog.buttons[DialogInterface.BUTTON_NEGATIVE]?.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        glassWindow(activity, dialog, width ?: tv.px(440))
        return dialog
    }
}

internal class GlassDialog(private val activity: Activity) : Dialog(activity, R.style.Theme_CineOS_Dialog) {
    internal val buttons = mutableMapOf<Int, Button>()
    private var behind: Sheet? = null
    fun getButton(which: Int): Button = buttons.getValue(which)

    override fun onStart() {
        super.onStart()
        behind = Sheet.of(activity)?.also(Sheet::cover)
        window?.decorView?.let { FocusTrace.watch(it, "Janela") }
    }

    override fun onStop() {
        super.onStop()
        behind?.uncover()
        behind = null
    }
}

private class BoundedDialogPanel(
    activity: Activity, private val maxHeight: Int, private val body: View,
) : LinearLayout(activity) {
    init {
        orientation = VERTICAL
        // A long text scrolls behind the title and the buttons, never over them.
        clipChildren = true
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val limit = if (MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED) maxHeight
            else minOf(maxHeight, MeasureSpec.getSize(heightSpec))
        val insideWidth = MeasureSpec.makeMeasureSpec(
            (MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight).coerceAtLeast(1), MeasureSpec.EXACTLY)
        val naturalHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        var fixed = paddingTop + paddingBottom
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            fixed += (child.layoutParams as LayoutParams).topMargin
            if (child !== body) {
                child.measure(insideWidth, naturalHeight)
                fixed += child.measuredHeight
            }
        }
        body.measure(insideWidth, MeasureSpec.makeMeasureSpec((limit - fixed).coerceAtLeast(0), MeasureSpec.AT_MOST))
        body.layoutParams.height = body.measuredHeight
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec((fixed + body.measuredHeight).coerceAtMost(limit), MeasureSpec.EXACTLY))
    }
}
