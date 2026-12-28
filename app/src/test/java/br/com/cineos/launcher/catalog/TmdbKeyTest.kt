package br.com.cineos.launcher.catalog

import br.com.cineos.launcher.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

/** Only made-up tokens, except for the one that this very build may have. No message repeats it. */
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
    fun thePartsGiveTheTokenBack() {
        val masks = arrayOf(byteArrayOf(7, -100, 33), byteArrayOf(-1, 0))
        val parts = arrayOf("eyJ".toByteArray(), ".x".toByteArray())
        for ((part, mask) in parts zip masks) for (index in part.indices) part[index] = (part[index].toInt() xor mask[index].toInt()).toByte()
        assertEquals("eyJ.x", TmdbKey.join(parts, masks))
        assertEquals("", TmdbKey.join(emptyArray(), emptyArray()))
    }

    /** With tmdb.properties, only the release build has the token, and it is the one of the file. */
    @Test
    fun thisBuildHasTheTokenItShould() {
        val file = File("../tmdb.properties").takeIf { it.isFile }
        val given = file?.let { Properties().apply { load(it.readText().removePrefix("\uFEFF").reader()) }.getProperty("tmdb.readToken")?.trim() }.orEmpty()
        assertTrue("O tmdb.properties não tem token.", file == null || given.startsWith("eyJ"))
        val kept = TmdbKey.join(BuildConfig.CATALOG_PARTS, BuildConfig.CATALOG_MASKS)
        val isolated = BuildConfig.APPLICATION_ID.endsWith(".pairingtest")
        assertTrue("O token deste build não é o que devia ser.", kept == if (BuildConfig.DEBUG || isolated) "" else given)
        assertTrue("O token deste build aparece sem máscara.", kept.isEmpty() || BuildConfig.CATALOG_PARTS.none { String(it) in kept })
    }

    @Test
    fun aRefusalSaysWhoseTokenItWas() {
        assertEquals(CatalogError.INVALID_TOKEN, TmdbKey.choose("eyJ.da-pessoa", builtIn)?.refusal)
        assertEquals(CatalogError.BUILT_IN_REFUSED, TmdbKey.choose(null, builtIn)?.refusal)
    }
}
