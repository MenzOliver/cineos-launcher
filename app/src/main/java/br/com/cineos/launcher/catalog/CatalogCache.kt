package br.com.cineos.launcher.catalog

import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal class CatalogCache(private val directory: File, private val maxBytes: Long, private val maxEntry: Int) {
    data class Entry(val bytes: ByteArray, val age: Long)

    @Synchronized
    fun read(key: String): Entry? {
        val file = entryFile(key)
        // AtomicFile owns replacement. A cache miss can always be downloaded again.
        if (file.length() !in 1..maxEntry.toLong()) return null
        return try {
            val age = (System.currentTimeMillis() - file.lastModified()).coerceAtLeast(0)
            Entry(AtomicFile(file).readFully(), age)
        } catch (_: IOException) {
            null
        }
    }

    @Synchronized
    fun has(key: String): Boolean = entryFile(key).length() > 0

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
        val entries = directory.listFiles { child -> child.isFile && child.name.endsWith(".cache") }.orEmpty()
        var size = entries.sumOf(File::length)
        for (entry in entries.sortedBy(File::lastModified)) {
            if (size <= maxBytes) break
            val length = entry.length()
            if (entry.delete()) size -= length
        }
    }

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
}
