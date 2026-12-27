package br.com.cineos.launcher.ui

import br.com.cineos.launcher.Language
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.R

/** The lines that change the language, for Configurações and for the tutorial. [kept] runs when the words stay the same. */
internal fun CinemaActivity.languageRows(kept: () -> Unit = {}): List<SheetRow> = (listOf(null) + Language.entries).map { choice ->
    SheetRow(choice?.label ?: getString(R.string.locality_automatic),
        if (choice == null) getString(R.string.locality_automatic_detail, Locality.tvLanguage.label) else null,
        checked = choice == Locality.chosenLanguage, tag = "language/${choice?.tag}") { changeLocality(kept) { Locality.choose(choice) } }
}

internal fun CinemaActivity.chooseLanguage() = sheet(SheetPage(getString(R.string.locality_language)) { languageRows() })

internal fun CinemaActivity.chooseCountry(kept: () -> Unit = {}) = sheet(SheetPage(getString(R.string.locality_country), getString(R.string.locality_country_detail)) {
    fun line(code: String?, label: String, detail: String? = null) = SheetRow(label, detail, checked = code == Locality.chosenCountry, tag = "country/$code") {
        changeLocality(kept) { Locality.chooseCountry(code) }
    }
    listOf(line(null, getString(R.string.locality_automatic), getString(R.string.locality_automatic_detail, Locality.countryName(Locality.tvCountry)))) +
        Locality.countries().map { line(it, Locality.countryName(it)) }
})
