package br.com.cineos.launcher.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextUtils
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.TitleDetails
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.catalog.genreName
import br.com.cineos.launcher.catalog.isExample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** Name, facts and synopsis of the title in focus. It grows upwards, so what sits below never jumps. */
@SuppressLint("ViewConstructor")
internal class Billboard(
    private val tv: Cinema, private val lines: Int = 3, private val reach: Int = 86, /** Lines of the synopsis when there is a reason below it. */ private val shared: Int = lines,
) : LinearLayout(tv.context) {
    private val logo = tv.image(ImageView.ScaleType.FIT_START).apply { adjustViewBounds = true }
    private val name = tv.text("", 38, 700).apply {
        isAccessibilityHeading = true
        letterSpacing = -.02f
        setLineSpacing(0f, .98f)
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
    }
    private val facts = tv.text("", 14, 500, tv.soft).apply { maxLines = 1 }
    private val role = tv.text("", ROLE, 700).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        visibility = View.GONE
    }
    val synopsis = tv.text("", 14, 400, tv.soft).apply {
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        setLineSpacing(tv.px(Gap.LINE).toFloat(), 1f)
    }
    private val reason = tv.text("", 14, 600).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    val title: CharSequence get() = name.text

    init {
        orientation = VERTICAL
        gravity = Gravity.BOTTOM or Gravity.START
        clipChildren = false
        clipToPadding = false
        addView(logo, LayoutParams(-2, -2))
        addView(name, LayoutParams(-1, -2))
        // Wider than the name above it, so a long genre never pushes the score out of the line.
        addView(facts, LayoutParams(tv.px(FACTS_WIDTH), -2).apply { topMargin = tv.px(Gap.BUTTON) })
        addView(role, LayoutParams(tv.px(ROLE_WIDTH), -2).apply { topMargin = tv.px(Gap.BUTTON) })
        addView(synopsis, LayoutParams(tv.px(384), -2).apply { topMargin = tv.px(Gap.TEXT) })
        addView(reason, LayoutParams(tv.px(384), -2).apply { topMargin = tv.px(Gap.TEXT) })
        logo.visibility = View.GONE
    }

    fun title(text: CharSequence) {
        if (name.text.toString() == text.toString()) return
        name.text = text
        name.setTextSize(TypedValue.COMPLEX_UNIT_PX, fit(text))
        logo.contentDescription = text
    }

    /** Long names step down in size before they would ever lose a word. */
    private fun fit(text: CharSequence): Float {
        val paint = tv.paint(38, 700).apply { letterSpacing = -.02f }
        for (size in intArrayOf(44, 36, 30)) {
            paint.textSize = tv.px(size * reach / 86).toFloat()
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, tv.px(WIDTH))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
            if (layout.lineCount <= if (size == 44) 1 else 2) return paint.textSize
        }
        return tv.px(26 * reach / 86).toFloat()
    }

    fun lettering(art: Bitmap?) {
        if (art == null) {
            logo.setImageDrawable(null)
            logo.visibility = View.GONE
            name.visibility = View.VISIBLE
            return
        }
        val scale = minOf(tv.px(300f) / art.width, tv.px(reach.toFloat()) / art.height)
        logo.layoutParams = LayoutParams((art.width * scale).roundToInt(), (art.height * scale).roundToInt())
        logo.setImageBitmap(art)
        logo.visibility = View.VISIBLE
        logo.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        name.visibility = View.GONE
    }

    fun facts(text: CharSequence?) = facts.put(text)
    fun synopsis(text: CharSequence?) = synopsis.put(text)
    fun reason(text: CharSequence?) {
        synopsis.maxLines = if (text.isNullOrBlank()) lines else shared
        reason.put(text)
    }

    /** Who the person plays, in the page of an actor. The character stands out and the verb stays quiet. */
    fun role(character: String?) {
        if (character.isNullOrBlank()) return role.put(null)
        val line = tv.string(R.string.cinema_plays, character)
        val start = line.indexOf(character)
        val text = SpannableStringBuilder(line)
        if (start > 0) {
            text.setSpan(AbsoluteSizeSpan(tv.paint(14, 500).textSize.roundToInt()), 0, start, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(TypefaceSpan(tv.paint(14, 500).typeface), 0, start, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(ForegroundColorSpan(tv.soft), 0, start, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        // A long name steps down once before it would lose a word.
        val paint = tv.paint(ROLE, 700)
        if (Layout.getDesiredWidth(text, paint) > tv.px(ROLE_WIDTH)) paint.textSize = tv.paint(ROLE - 2, 700).textSize
        role.setTextSize(TypedValue.COMPLEX_UNIT_PX, paint.textSize)
        role.put(text)
    }

    private fun android.widget.TextView.put(value: CharSequence?) {
        if (text.toString() != value?.toString().orEmpty()) text = value
        visibility = if (value.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    /** The share of its strength that the page gives it, while [light] follows the title. */
    var presence = 1f
        set(value) {
            if (field == value) return
            field = value
            veil(light * value)
        }
    private var light = 1f
    private var fade: ValueAnimator? = null

    fun light(to: Float, time: Long) {
        fade?.cancel()
        if (light == to) return
        if (time == 0L || !Motion.enabled) {
            light = to
            veil(to * presence)
            return
        }
        fade = ValueAnimator.ofFloat(light, to).apply {
            duration = time
            interpolator = Motion.OUT
            addUpdateListener {
                light = it.animatedValue as Float
                veil(light * presence)
            }
            start()
        }
    }

    override fun hasOverlappingRendering() = false

    companion object {
        const val WIDTH = 408
        private const val FACTS_WIDTH = 560
        private const val ROLE = 18
        private const val ROLE_WIDTH = 460
    }
}

/** Follows the focus: words first, then the light of the room, then the picture in full. */
internal class Spotlight(
    private val tv: Cinema,
    private val scene: SceneView,
    private val board: Billboard,
    private val scope: CoroutineScope,
) {
    private val repository = TmdbRepository.get(tv.context)
    private var job: Job? = null
    private var key: Any? = null
    var onDetails: ((TitleDetails) -> Unit)? = null
    /** Which still of the title is on display. */
    private var shot = 0
    /** A wallpaper chosen in Settings. It stays while the words follow the focus. */
    var fixed: SceneArt? = null

    /** [wait] is false when the title was opened on purpose, not passed by. */
    fun show(title: CatalogTitle, reason: String? = null, extra: String? = null, role: String? = null, wait: Boolean = true, thumbnail: () -> Bitmap? = { null }) {
        val id = Words(title.key, reason, extra, role)
        if (id == key) return
        val same = (key as? Words)?.title == title.key
        key = id
        shot = 0
        job?.cancel()
        if (!same) {
            if (fixed == null) scene.soften()
            if (wait) board.light(.25f, 70)
        }
        job = scope.launch {
            if (wait) delay(SETTLE)
            val details = async { repository.details(title.key).value }
            val logo = async { repository.titleLogo(title.key) }
            // The lettering is usually on disk. Waiting a moment avoids showing the name twice.
            val lettering = withTimeoutOrNull(LETTERING) { logo.await() }
            val known = if (details.isCompleted) details.await() else null
            board.role(role)
            write(title, known, reason, extra, lettering)
            board.light(1f, Motion.SWAP)
            var lit = false
            if (wait) {
                // The room changes light first and the still comes after, so the two never compete for the GPU.
                val art = thumbnail()
                if (fixed == null && art != null && art.width > art.height && !same) {
                    scene.tint(repository.glass(art))
                    lit = true
                }
                delay(REST)
            }
            launch {
                if (lettering == null) logo.await()?.let(board::lettering)
            }
            val art = fixed ?: repository.scene(title.backdrop ?: details.await()?.backdrop)
            scene.show(art, keepLight = lit)
            if (art == null) thumbnail()?.let { scene.tint(repository.glass(it)) }
            if (known == null) details.await()?.let { write(title, it, reason, extra, null, keepLogo = true) }
            details.await()?.let { onDetails?.invoke(it) }
        }
    }

    /** Brings everything a title needs, so that it can replace another one at once. */
    suspend fun prepare(title: CatalogTitle): Ready = coroutineScope {
        val logo = async { repository.titleLogo(title.key) }
        val details = repository.details(title.key).value
        Ready(details, logo.await(), if (fixed == null) repository.scene(title.backdrop ?: details?.backdrop) else null)
    }

    class Ready(val details: TitleDetails?, val logo: Bitmap?, val art: SceneArt?)

    /** The page changes by itself: the pictures melt into each other while the words fade out and come back. */
    fun drift(title: CatalogTitle, ready: Ready, reason: String?, extra: String?) {
        val id = Words(title.key, reason, extra)
        if (id == key) return
        key = id
        shot = 0
        job?.cancel()
        if (fixed == null) if (ready.art != null) scene.dissolve(ready.art) else scene.show(null)
        board.light(0f, WORDS_OUT)
        job = scope.launch {
            delay(WORDS_OUT + 60)
            write(title, ready.details, reason, extra, ready.logo)
            board.light(1f, WORDS_IN)
        }
    }

    /**
     * Goes through the stills of the title on display while the words stay. They share [stay] equally.
     * With [loop] it goes on for as long as the page is in front. Without it, it stops at the last still, and the next title follows.
     */
    suspend fun tour(title: CatalogTitle, stay: Long, loop: Boolean) {
        val began = SystemClock.uptimeMillis()
        job?.join()
        // The page and its shelves load first.
        delay(SEARCH)
        val main = title.backdrop ?: repository.details(title.key).value?.backdrop ?: return
        val shots = repository.shots(title.key, main)
        if (shots.size < 2) return
        val each = stay / shots.size
        var due = began + each
        var left = if (loop) Int.MAX_VALUE else shots.size - 1
        while (left-- > 0) {
            val next = (shot + 1) % shots.size
            val art = repository.scene(shots[next])
            delay(due - SystemClock.uptimeMillis())
            val now = SystemClock.uptimeMillis()
            // After a slow download there is no time left to look at another still.
            if (!loop && now > began + stay - LEAST) return
            if (fixed != null || (key as? Words)?.title != title.key) return
            if (art != null) scene.dissolve(art)
            shot = next
            due = now + each
        }
    }

    /** Downloads what the next title will show. */
    suspend fun warm(title: CatalogTitle) {
        repository.fetchShots(title.key, title.backdrop ?: repository.details(title.key).value?.backdrop ?: return)
    }

    private fun write(title: CatalogTitle, details: TitleDetails?, reason: String?, extra: String?, logo: Bitmap?, keepLogo: Boolean = false) {
        board.title(title.title)
        if (!keepLogo) board.lettering(logo)
        board.facts(tv.facts(title, details, extra))
        board.synopsis(details?.overview ?: title.synopsis)
        board.reason(if (title.key.isExample) tv.string(R.string.example_reason) else reason)
    }

    /** For protected titles and pages that speak with words only. */
    fun say(title: CharSequence, text: CharSequence?, facts: CharSequence? = null, cover: CatalogTitle? = null) {
        val id = listOf(title, text, facts, cover?.key)
        if (id == key) return
        key = id
        job?.cancel()
        board.light(1f, 0)
        board.title(title)
        board.lettering(null)
        board.facts(facts)
        board.role(null)
        board.synopsis(text)
        board.reason(null)
        if (fixed != null || cover == null) return scene.show(fixed)
        scene.soften()
        job = scope.launch {
            delay(SETTLE + REST)
            scene.show(repository.scene(cover.backdrop ?: repository.cachedBackdrop(cover.key) ?: repository.details(cover.key).value?.backdrop))
        }
    }

    /** Lets the same title load again after the page has been away. */
    fun forget() {
        job?.cancel()
        key = null
    }

    /** What is written about a title. The same title may come back with other words. */
    private data class Words(val title: MediaKey, val reason: String?, val extra: String?, val role: String? = null)

    private companion object {
        const val SETTLE = 110L
        const val LETTERING = 140L
        const val REST = 200L
        const val WORDS_OUT = 420L
        const val WORDS_IN = 700L
        const val SEARCH = 1_500L
        const val LEAST = 3_500L
    }
}

/** Year, age rating, length, genres and score, separated by space instead of dots. */
internal fun Cinema.facts(title: CatalogTitle, details: TitleDetails?, extra: String? = null): CharSequence {
    val text = SpannableStringBuilder()
    fun gap() {
        if (text.isEmpty()) return
        text.append(" ")
        text.setSpan(Space(px(Gap.BUTTON)), text.length - 1, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    fun word(value: String?) {
        if (value.isNullOrBlank()) return
        gap()
        text.append(value)
    }
    word(extra)
    word(title.year)
    details?.ageRating?.let { rating ->
        gap()
        text.append(rating)
        text.setSpan(AgeBadge(this, rating), text.length - rating.length, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    val seasons = details?.seasons.orEmpty().count { it.number > 0 }
    word(if (title.key.kind == MediaKind.SERIES && seasons > 0) context.resources.getQuantityString(R.plurals.cinema_seasons, seasons, seasons)
        else details?.minutes?.let(::duration))
    // Two genres when they fit in the line, one when they are long.
    val names = details?.genres.orEmpty().take(2).map(::genreName)
    word(names.joinToString(", ").takeIf { it.length <= 26 } ?: names.firstOrNull())
    (details?.title?.score ?: title.score)?.let { score ->
        gap()
        val start = text.length
        text.append("★ ").append(String.format(Locality.locale, "%.1f", score))
        text.setSpan(ForegroundColorSpan(amber), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    return text
}

internal fun Cinema.duration(minutes: Int): String =
    if (minutes >= 60) string(R.string.cinema_runtime_hours, minutes / 60, minutes % 60) else string(R.string.catalog_minutes, minutes)

private class Space(private val width: Int) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, metrics: Paint.FontMetricsInt?) = width
    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) = Unit
}

/** The coloured square every Brazilian viewer already knows. Other countries keep their own words, inside a plain outline. */
private class AgeBadge(private val tv: Cinema, private val rating: String) : ReplacementSpan() {
    private val size = tv.px(19)
    private val coloured = Locality.country == "BR"
    private val label = tv.paint(12, 800).apply { textAlign = Paint.Align.CENTER }
    private val box = RectF()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val width = if (coloured) size else maxOf(size, (label.measureText(rating) + 2 * tv.px(6)).roundToInt())

    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, metrics: Paint.FontMetricsInt?) = width

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val middle = y + (paint.ascent() + paint.descent()) / 2
        box.set(x, middle - size / 2f, x + width, middle + size / 2f)
        val corner = tv.px(3).toFloat()
        if (coloured) {
            fill.style = Paint.Style.FILL
            fill.color = COLORS[rating] ?: 0xFF1D1815.toInt()
            canvas.drawRoundRect(box, corner, corner, fill)
        }
        if (!coloured || rating == "18") {
            fill.style = Paint.Style.STROKE
            fill.strokeWidth = tv.px(1).toFloat()
            fill.color = 0x99EBE1D8.toInt()
            canvas.drawRoundRect(box, corner, corner, fill)
        }
        label.color = if (!coloured) tv.ink else if (rating == "12") 0xFF17130E.toInt() else 0xFFFFFFFF.toInt()
        canvas.drawText(rating, box.centerX(), box.centerY() - (label.ascent() + label.descent()) / 2, label)
    }

    private companion object {
        val COLORS = mapOf("L" to 0xFF0C9447.toInt(), "10" to 0xFF0F7DC2.toInt(), "12" to 0xFFF8C411.toInt(),
            "14" to 0xFFE67824.toInt(), "16" to 0xFFDB2827.toInt(), "18" to 0xFF1D1815.toInt())
    }
}
