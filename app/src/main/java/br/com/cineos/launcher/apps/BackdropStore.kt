package br.com.cineos.launcher.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.math.roundToInt

class BackdropStore(context: Context) {
    private val resolver = context.contentResolver
    private val file = AtomicFile(File(context.filesDir, "backdrop.jpg"))

    fun hasPhoto(): Boolean = file.baseFile.isFile

    fun read(): Bitmap? = try {
        synchronized(photoLock) { file.openRead().use { BitmapFactory.decodeStream(it) } }
    } catch (_: FileNotFoundException) {
        null
    } catch (error: IOException) {
        Log.w("CineOS", "Could not read backdrop", error)
        null
    }

    fun savePhoto(uri: Uri): Bitmap? = try {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, image, _ ->
            val size = image.size
            val scale = minOf(1.0, 1280.0 / size.width, 720.0 / size.height)
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE)
            decoder.setTargetSize(
                (size.width * scale).roundToInt().coerceAtLeast(1),
                (size.height * scale).roundToInt().coerceAtLeast(1),
            )
        }
        synchronized(photoLock) {
            val stream = file.startWrite()
            try {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, stream)) throw IOException("Backdrop encoding failed")
                file.finishWrite(stream)
            } catch (error: IOException) {
                file.failWrite(stream)
                throw error
            } catch (error: RuntimeException) {
                file.failWrite(stream)
                throw error
            }
        }
        bitmap
    } catch (error: IOException) {
        Log.w("CineOS", "Could not import backdrop", error)
        null
    } catch (error: RuntimeException) {
        Log.w("CineOS", "Image provider rejected backdrop", error)
        null
    }

    private companion object {
        val photoLock = Any()
    }
}
