package com.xhmood.filemanager.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

object ApkArchiveEditor {
    private const val MAX_TEXT_BYTES = 2L * 1024L * 1024L
    private val textExtensions = setOf("xml", "json", "txt", "csv", "properties", "html", "htm", "js", "css", "smali", "gradle", "md", "yml", "yaml", "cfg", "ini")

    suspend fun readTextEntry(apkPath: String, entryName: String): String = withContext(Dispatchers.IO) {
        val ext = entryName.substringAfterLast('.', "").lowercase()
        require(ext in textExtensions) { "Format ini belum didukung editor teks" }
        ZipFile(apkPath).use { zip ->
            val entry = zip.getEntry(entryName) ?: error("File tidak ditemukan di APK")
            require(!entry.isDirectory && entry.size in 0..MAX_TEXT_BYTES) { "Ukuran file terlalu besar untuk editor teks" }
            val bytes = zip.getInputStream(entry).use { it.readBytes() }
            require(bytes.none { it == 0.toByte() }) { "File terdeteksi sebagai data biner, bukan teks" }
            String(bytes, Charsets.UTF_8)
        }
    }

    suspend fun replaceTextEntry(apkPath: String, entryName: String, text: String): File = withContext(Dispatchers.IO) {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_TEXT_BYTES) { "Teks melebihi batas 2 MB" }
        val source = File(apkPath)
        require(source.isFile) { "APK sumber tidak ditemukan" }
        val output = File(source.parentFile, source.nameWithoutExtension + "_edited.apk")
        val temp = File(source.parentFile, output.name + ".tmp")
        var replaced = false
        try {
            ZipFile(source).use { zip ->
                ZipOutputStream(FileOutputStream(temp)).use { out ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val old = entries.nextElement()
                        require(old.name != entryName || !replaced) { "Arsip memiliki nama entri duplikat" }
                        val fresh = ZipEntry(old.name).apply {
                            time = old.time
                            comment = old.comment
                        }
                        out.putNextEntry(fresh)
                        if (old.name == entryName) {
                            out.write(text.toByteArray(Charsets.UTF_8))
                            replaced = true
                        } else if (!old.isDirectory) {
                            zip.getInputStream(old).use { it.copyTo(out) }
                        }
                        out.closeEntry()
                    }
                }
            }
            require(replaced) { "File target tidak ditemukan di APK" }
            if (output.exists() && !output.delete()) error("Tidak dapat mengganti file hasil sebelumnya")
            if (!temp.renameTo(output)) error("Tidak dapat menyimpan APK hasil")
            output
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }
}
