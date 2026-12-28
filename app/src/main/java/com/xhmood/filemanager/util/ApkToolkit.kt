package com.xhmood.filemanager.util

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ApkMetadata(
    val label: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val signerSha256: String
)

data class ArchiveEntryInfo(val name: String, val size: Long, val compressedSize: Long, val isDirectory: Boolean, val crc: Long, val method: Int, val modifiedTime: Long)

object FileSizeFormatter {
    fun format(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(java.util.Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(java.util.Locale.US, "%.2f MB", mb)
        val gb = mb / 1024.0
        return String.format(java.util.Locale.US, "%.2f GB", gb)
    }
}

object ApkToolkit {
    fun inspect(context: Context, path: String): ApkMetadata? {
        val file = File(path)
        if (!file.isFile || !file.extension.equals("apk", true)) return null
        val pm = context.packageManager
        val info: PackageInfo = pm.getPackageArchiveInfo(path, 0) ?: return null
        val appInfo = info.applicationInfo
        if (appInfo != null) {
            appInfo.sourceDir = path
            appInfo.publicSourceDir = path
        }
        val label = if (appInfo != null) pm.getApplicationLabel(appInfo).toString() else file.name
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        val fingerprint = signatures?.firstOrNull()?.toByteArray()?.let { sha256Bytes(it) } ?: "Tidak tersedia"
        val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        return ApkMetadata(
            label = label,
            packageName = info.packageName ?: "-",
            versionName = info.versionName ?: "-",
            versionCode = versionCode,
            minSdk = appInfo?.minSdkVersion ?: 0,
            targetSdk = appInfo?.targetSdkVersion ?: 0,
            signerSha256 = fingerprint
        )
    }

    fun sha256(path: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        File(path).inputStream().buffered().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count <= 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02X".format(it) }
    }

    suspend fun listEntries(path: String): List<ArchiveEntryInfo> = withContext(Dispatchers.IO) {
        ZipFile(path).use { zip ->
            val result = mutableListOf<ArchiveEntryInfo>()
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                result += ArchiveEntryInfo(entry.name, entry.size, entry.compressedSize, entry.isDirectory, entry.crc, entry.method, entry.time)
            }
            result.sortedWith(compareBy<ArchiveEntryInfo> { !it.isDirectory }.thenBy { it.name.lowercase() })
        }
    }

    suspend fun extract(path: String, destination: String): Int = withContext(Dispatchers.IO) {
        val root = File(destination)
        if (!root.exists() && !root.mkdirs()) error("Folder tujuan tidak dapat dibuat")
        val rootPath = root.canonicalPath + File.separator
        var extracted = 0
        ZipFile(path).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val output = File(root, entry.name)
                val canonical = output.canonicalPath
                require(canonical.startsWith(rootPath) || canonical == root.canonicalPath) {
                    "Arsip berisi jalur file yang tidak aman"
                }
                if (entry.isDirectory) {
                    if (!output.exists() && !output.mkdirs()) error("Gagal membuat folder")
                } else {
                    output.parentFile?.let { if (!it.exists() && !it.mkdirs()) error("Gagal membuat folder") }
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(output).use { target -> input.copyTo(target) }
                    }
                    extracted++
                }
            }
        }
        extracted
    }

    suspend fun findDexStrings(path: String, limit: Int = 1500): List<String> = withContext(Dispatchers.IO) {
        val found = linkedSetOf<String>()
        val pattern = Regex("[\\x20-\\x7E]{4,}")
        ZipFile(path).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements() && found.size < limit) {
                val entry = entries.nextElement()
                if (!entry.isDirectory && entry.name.matches(Regex("classes[0-9]*\\.dex")) && entry.size in 1..(64L * 1024L * 1024L)) {
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    val text = String(bytes, Charsets.ISO_8859_1)
                    pattern.findAll(text).forEach { match ->
                        if (found.size < limit) found.add(match.value)
                    }
                }
            }
        }
        found.toList()
    }

    private fun sha256Bytes(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02X".format(it) }
    }
}
