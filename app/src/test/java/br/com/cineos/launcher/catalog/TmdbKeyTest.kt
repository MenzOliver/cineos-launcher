package br.com.cineos.launcher.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Only made-up tokens. */
class TmdbKeyTest {
    private val builtIn = TmdbKey.builtIn("eyJ.do-cineos")

    @Test
    fun theTokenOfTheViewerComesFirst() {
        assertEquals("eyJ.da-pessoa", TmdbKey.choose("eyJ.da-pessoa", builtIn)?.token)
        assertEquals("eyJ.da-pessoa", TmdbKey.choose("eyJ.da-pessoa", null)?.token)
    }

    @Test
    fun withoutItTheCatalogUsesTheOneOfTheApk() {
        assertSame(builtIn, TmdbKey.choose(null, builtIn))
        assertEquals("eyJ.do-cineos", builtIn?.token)
    }

    @Test
    fun aBuildWithoutTokenHasNone() {
        assertNull(TmdbKey.builtIn(""))
        assertNull(TmdbKey.builtIn("com espaço"))
        assertNull(TmdbKey.choose(null, TmdbKey.builtIn("")))
    }

    @Test
    fun aRefusalSaysWhoseTokenItWas() {
        assertEquals(CatalogError.INVALID_TOKEN, TmdbKey.choose("eyJ.da-pessoa", builtIn)?.refusal)
        assertEquals(CatalogError.BUILT_IN_REFUSED, TmdbKey.choose(null, builtIn)?.refusal)
    }
}
