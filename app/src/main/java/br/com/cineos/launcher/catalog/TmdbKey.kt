package br.com.cineos.launcher.catalog

/** What opens the catalog: the token of the person who uses this TV, or the one that came with the official APK. */
internal class TmdbKey private constructor(val token: String, val own: Boolean) {
    /** Whoever entered a token can correct it. The one that came with the CineOS is only replaced by a new version. */
    val refusal: CatalogError get() = if (own) CatalogError.INVALID_TOKEN else CatalogError.BUILT_IN_REFUSED

    companion object {
        /** Empty in every build but the official one. See docs/publicar.md. */
        fun builtIn(token: String): TmdbKey? = token.takeIf(TmdbRepository::isTokenFormatValid)?.let { TmdbKey(it, own = false) }

        /** Entering a token is a choice, so it comes before the one that was already here. */
        fun choose(own: String?, builtIn: TmdbKey?): TmdbKey? = own?.let { TmdbKey(it, own = true) } ?: builtIn
    }
}
