package dev.kurosu.ledgerexporter.export

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream

/**
 * 把 CSV 落到用户能直接找到的位置：`Download/LedgerExporter/`。
 *
 * Android 10 起用 MediaStore 写入公共下载目录，不需要任何存储权限；
 * Android 9 及以下没有分区存储豁免，写公共目录需要 WRITE_EXTERNAL_STORAGE，
 * 这里退化为应用专属外部目录，并在返回的路径里如实体现。
 */
object CsvFileStore {

    data class SavedFile(val uri: Uri?, val displayPath: String, val fileName: String)

    fun save(context: Context, fileName: String, write: (OutputStream) -> Unit): SavedFile =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStore(context, fileName, write)
        } else {
            saveToAppExternalDir(context, fileName, write)
        }

    private fun saveViaMediaStore(
        context: Context,
        fileName: String,
        write: (OutputStream) -> Unit,
    ): SavedFile {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, MIME_TYPE)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$SUBDIR")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("无法在下载目录创建文件")
        try {
            resolver.openOutputStream(uri)?.use(write) ?: throw IllegalStateException("无法写入下载目录")
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return SavedFile(uri, "${Environment.DIRECTORY_DOWNLOADS}/$SUBDIR/$fileName", fileName)
    }

    private fun saveToAppExternalDir(
        context: Context,
        fileName: String,
        write: (OutputStream) -> Unit,
    ): SavedFile {
        val directory = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), SUBDIR)
        if (!directory.exists()) directory.mkdirs()
        val file = File(directory, fileName)
        file.outputStream().use(write)
        return SavedFile(null, file.absolutePath, fileName)
    }

    private const val SUBDIR = "LedgerExporter"
    private const val MIME_TYPE = "text/csv"
}
