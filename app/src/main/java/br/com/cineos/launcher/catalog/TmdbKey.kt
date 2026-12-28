package br.com.cineos.launcher.catalog

/** What opens the catalog: the token of the person who uses this TV, or the one that came with the official APK. */
internal class TmdbKey private constructor(val token: String, val own: Boolean) {
    /** Whoever entered a token can correct it. The one that came with the CineOS is only replaced by a new version. */
    val refusal: CatalogError get() = if (own) CatalogError.INVALID_TOKEN else CatalogError.BUILT_IN_REFUSED

    companion object {
        /**
         * The build takes the token apart and puts each part under a mask of its own, so that it is nowhere in the APK as text.
         * This only keeps away whoever looks for keys in bulk: with some patience, anyone can put it together as it is done here.
         */
        fun join(parts: Array<ByteArray>, masks: Array<ByteArray>): String = parts.indices.joinToString("") { index ->
            val mask = masks[index]
            String(ByteArray(parts[index].size) { (parts[index][it].toInt() xor mask[it].toInt()).toByte() })
        }

        /** Empty in every build but the official one. See docs/publicar.md. */
        fun builtIn(token: String): TmdbKey? = token.takeIf(TmdbRepository::isTokenFormatValid)?.let { TmdbKey(it, own = false) }

        /** Entering a token is a choice, so it comes before the one that was already here. */
        fun choose(own: String?, builtIn: TmdbKey?): TmdbKey? = own?.let { TmdbKey(it, own = true) } ?: builtIn
    }
}
