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
        val source = File(path)
        require(source.isFile) { "APK sumber tidak ditemukan" }
        val root = File(destination).absoluteFile
        require(!root.exists()) { "Folder hasil sudah ada; ekstraksi dibatalkan agar file lama tidak tertimpa" }
        val parent = root.parentFile ?: error("Folder induk tujuan tidak tersedia")
        require(parent.isDirectory || parent.mkdirs()) { "Folder induk tujuan tidak dapat dibuat" }
        val staging = File(parent, ".${root.name}.xhmood-${System.nanoTime()}.tmp")
        require(staging.mkdir()) { "Folder sementara ekstraksi tidak dapat dibuat" }
        val rootPath = staging.canonicalPath + File.separator
        val seen = mutableSetOf<String>()
        var extracted = 0
        var totalBytes = 0L
        var entryCount = 0
        try {
            ZipFile(source).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    entryCount++
                    require(entryCount <= 20000) { "Arsip melebihi batas 20.000 entri" }
                    val rawName = entry.name
                    val pathName = rawName.trimEnd('/')
                    require(pathName.isNotBlank() && !pathName.startsWith('/') &&
                        !pathName.startsWith('\\') && !pathName.contains('\\') &&
                        !Regex("^[A-Za-z]:").containsMatchIn(pathName)) {
                        "Arsip berisi nama jalur yang tidak aman"
                    }
                    val segments = pathName.split('/')
                    require(segments.none { it.isBlank() || it == "." || it == ".." }) {
                        "Arsip berisi segmen jalur yang tidak aman: $rawName"
                    }
                    val normalized = if (entry.isDirectory) rawName.trimEnd('/') + "/" else rawName
                    require(seen.add(normalized)) { "Arsip memiliki entri duplikat: $normalized" }
                    if (entry.size > 0L) {
                        require(entry.size <= 512L * 1024L * 1024L - totalBytes) {
                            "Ukuran ekstraksi melebihi batas total 512 MB"
                        }
                    }
                    val output = File(staging, rawName)
                    val canonical = output.canonicalPath
                    require(canonical.startsWith(rootPath)) { "Arsip berisi jalur keluar dari folder tujuan" }
                    if (entry.isDirectory) {
                        require(!output.exists() || output.isDirectory) { "Konflik file/folder: $rawName" }
                        if (!output.exists() && !output.mkdirs()) error("Gagal membuat folder: $rawName")
                    } else {
                        output.parentFile?.let {
                            require(!it.exists() || it.isDirectory) { "Konflik file/folder: $rawName" }
                            if (!it.exists() && !it.mkdirs()) error("Gagal membuat folder: ${it.path}")
                        }
                        require(!output.exists()) { "File hasil duplikat: $rawName" }
                        zip.getInputStream(entry).use { input ->
                            FileOutputStream(output).use { target ->
                                val buffer = ByteArray(8192)
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    totalBytes += count
                                    require(totalBytes <= 512L * 1024L * 1024L) {
                                        "Ukuran ekstraksi melebihi batas total 512 MB"
                                    }
                                    target.write(buffer, 0, count)
                                }
                            }
                        }
                        extracted++
                    }
                }
            }
            require(extracted > 0) { "Arsip tidak berisi file untuk diekstrak" }
            require(!root.exists() && staging.renameTo(root)) {
                "Tidak dapat menerbitkan folder hasil ekstraksi"
            }
            extracted
        } catch (error: Throwable) {
            staging.deleteRecursively()
            throw error
        }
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
