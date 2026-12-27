package br.com.cineos.launcher

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import android.text.format.DateFormat
import java.text.Collator
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** The languages of the interface. The default resources are in Portuguese, and values-en says the same in English. */
internal enum class Language(val tag: String, /** In the language itself, for whoever cannot read the other one. */ val label: String) {
    PORTUGUESE("pt-BR", "Português"), ENGLISH("en-US", "English");

    val locale: Locale = Locale.forLanguageTag(tag)
}

/**
 * The language of the interface and the country whose streaming services are shown. Both follow the TV until the viewer
 * chooses another one in Configurações. The catalog answers in the same language.
 */
internal object Locality {
    private const val LANGUAGE = "language"
    private const val COUNTRY = "country"
    private lateinit var choices: SharedPreferences

    /** Null when it follows the TV. */
    @Volatile var chosenLanguage: Language? = null
        private set
    @Volatile var chosenCountry: String? = null
        private set

    /** Untouched by the language that the CineOS uses for itself. */
    private val system: Locale get() = Resources.getSystem().configuration.locales[0]
    val tvLanguage: Language get() = if (system.language == "pt") Language.PORTUGUESE else Language.ENGLISH
    val tvCountry: String get() = system.country.takeIf { it.length == 2 } ?: if (tvLanguage == Language.PORTUGUESE) "BR" else "US"

    val language: Language get() = chosenLanguage ?: tvLanguage
    val country: String get() = chosenCountry ?: tvCountry
    val locale: Locale get() = language.locale

    /** Changes with anything that a page on screen has already said. */
    val stamp: String get() = "${language.tag}/$country"

    fun load(context: Context) {
        choices = context.getSharedPreferences("cineos-locality", Context.MODE_PRIVATE)
        chosenLanguage = Language.entries.firstOrNull { it.name == choices.getString(LANGUAGE, null) }
        chosenCountry = choices.getString(COUNTRY, null)
    }

    /** The same context, speaking the language of the CineOS. Everything else keeps following the TV. */
    fun wrap(context: Context): Context = context.createConfigurationContext(Configuration().apply {
        fontScale = 0f
        setLocale(language.locale)
    })

    fun choose(language: Language?) {
        chosenLanguage = language
        choices.edit().putString(LANGUAGE, language?.name).apply()
    }

    fun chooseCountry(code: String?) {
        chosenCountry = code
        choices.edit().putString(COUNTRY, code).apply()
    }

    fun countryName(code: String = country): String = Locale.Builder().setRegion(code).build().getDisplayCountry(locale).ifEmpty { code }

    /** Those with streaming services listed in TMDB, by name. */
    fun countries(): List<String> = COUNTRIES.sortedWith(compareBy(collator()) { countryName(it) })

    fun collator(): Collator = Collator.getInstance(locale)

    private val COUNTRIES = ("AR AT AU BE BG BO BR CA CH CL CO CR CZ DE DK DO EC EE EG ES FI FR GB GR GT HK HN HR HU ID IE IL IN IS IT JP " +
        "KR LT LU LV MX MY NG NI NL NO NZ PA PE PH PL PT PY RO RS SA SE SG SI SK SV TH TR TW UA US UY VE ZA").split(' ')
}

/** How each language writes a day. */
internal object Dates {
    private fun of(portuguese: String, english: String) =
        DateTimeFormatter.ofPattern(if (Locality.language == Language.ENGLISH) english else portuguese, Locality.locale)

    /** 27/12/2026, or Dec 27, 2026, which reads the same on both sides of the Atlantic. */
    fun full(date: LocalDate): String = of("dd/MM/uuuu", "MMM d, uuuu").format(date)
    /** 27/12 or Dec 27. */
    fun short(date: LocalDate): String = of("dd/MM", "MMM d").format(date)
    /** Domingo, 27 de dezembro, or Sunday, December 27. */
    fun today(date: LocalDate): String = capital(of("EEEE, d 'de' MMMM", "EEEE, MMMM d").format(date))
    /** Domingo, 27 de dezembro de 2026, or Sunday, December 27, 2026. */
    fun long(date: LocalDate): String = of("EEEE, d 'de' MMMM 'de' uuuu", "EEEE, MMMM d, uuuu").format(date)
    /** dom, 27 dez, or Sun, Dec 27. */
    fun near(date: LocalDate): String = of("EEE, d MMM", "EEE, MMM d").format(date).replace(".", "")
    /** Dom, 27, or Sun, 27. */
    fun weekday(date: LocalDate): String = capital(of("EEE, d", "EEE, d").format(date).replace(".", ""))
    /** dezembro, or December. */
    fun month(month: Month): String = month.getDisplayName(TextStyle.FULL, Locality.locale)
    /** dez, or Dec. */
    fun shortMonth(month: Month): String = month.getDisplayName(TextStyle.SHORT, Locality.locale).removeSuffix(".").take(3)

    /** 20:41. In English it is 8:41 PM, unless the TV itself uses 24 hours. */
    val clock: String get() = if (Locality.language == Language.ENGLISH) "h:mm a" else DAY_CLOCK
    const val DAY_CLOCK = "HH:mm"

    fun time(context: Context, time: LocalTime): String =
        DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) DAY_CLOCK else clock, Locality.locale).format(time)

    fun capital(text: String): String = text.replaceFirstChar { it.titlecase(Locality.locale) }
}
