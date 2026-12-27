package br.com.cineos.launcher.catalog

import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Nothing stays longer than [maxAge], not even for a TV without network: TMDB lets nobody keep its content for more than six months. */
internal class CatalogCache(private val directory: File, private val maxBytes: Long, private val maxEntry: Int,
    private val maxAge: Long = HALF_YEAR) {
    data class Entry(val bytes: ByteArray, val age: Long)

    private var swept = false

    @Synchronized
    fun read(key: String): Entry? {
        sweep()
        val file = entryFile(key)
        // AtomicFile owns replacement. A cache miss can always be downloaded again.
        if (file.length() !in 1..maxEntry.toLong()) return null
        return try {
            val age = file.age()
            if (age >= maxAge) {
                file.delete()
                return null
            }
            Entry(AtomicFile(file).readFully(), age)
        } catch (_: IOException) {
            null
        }
    }

    @Synchronized
    fun has(key: String): Boolean = entryFile(key).let { it.length() > 0 && it.age() < maxAge }

    @Synchronized
    fun write(key: String, bytes: ByteArray) {
        if (bytes.size !in 1..maxEntry || (!directory.isDirectory && !directory.mkdirs())) return
        val file = AtomicFile(entryFile(key))
        try {
            val stream = file.startWrite()
            try {
                stream.write(bytes)
                file.finishWrite(stream)
            } catch (error: IOException) {
                file.failWrite(stream)
                throw error
            }
        } catch (_: IOException) {
            return
        }
        val entries = entries()
        var size = entries.sumOf(File::length)
        for (entry in entries.sortedBy(File::lastModified)) {
            if (size <= maxBytes) break
            val length = entry.length()
            if (entry.delete()) size -= length
        }
    }

    /** Once in each run, for what nobody asks for any more. */
    private fun sweep() {
        if (swept) return
        swept = true
        for (entry in entries()) if (entry.age() >= maxAge) entry.delete()
    }

    private fun entries(): Array<out File> = directory.listFiles { child -> child.isFile && child.name.endsWith(".cache") }.orEmpty()

    private fun File.age() = (System.currentTimeMillis() - lastModified()).coerceAtLeast(0)

    private fun entryFile(key: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray())
        val name = buildString(hash.size * 2 + 6) {
            for (byte in hash) {
                val value = byte.toInt() and 0xff
                append("0123456789abcdef"[value ushr 4])
                append("0123456789abcdef"[value and 15])
            }
            append(".cache")
        }
        return File(directory, name)
    }

    companion object {
        /** A little less than any six months of the calendar. */
        const val HALF_YEAR = 180 * 24 * 60 * 60 * 1_000L
    }
}
