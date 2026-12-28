package com.xhmood.filemanager.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

object ApkArchiveEditor {
    private const val MAX_TEXT_BYTES = 2L * 1024L * 1024L
    private const val MAX_BINARY_EDIT_BYTES = 1024L * 1024L

    /** Reads at most maxBytes even when an archive entry's declared size is dishonest. */
    private fun readBounded(input: java.io.InputStream, maxBytes: Long): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "Isi file melebihi batas pembacaan" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    suspend fun readTextEntry(apkPath: String, entryName: String): String = withContext(Dispatchers.IO) {
        ZipFile(apkPath).use { zip ->
            val entry = zip.getEntry(entryName) ?: error("File tidak ditemukan di APK")
            require(!entry.isDirectory && entry.size in 0..MAX_TEXT_BYTES) { "Ukuran file terlalu besar untuk editor teks" }
            val bytes = zip.getInputStream(entry).use { readBounded(it, MAX_TEXT_BYTES) }
            require(bytes.none { it == 0.toByte() }) { "File terdeteksi sebagai data biner" }
            val decoded = Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            decoded.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        }
    }

    suspend fun readHexData(apkPath: String, entryName: String): String = withContext(Dispatchers.IO) {
        ZipFile(apkPath).use { zip ->
            val entry = zip.getEntry(entryName) ?: error("File tidak ditemukan di APK")
            require(!entry.isDirectory && entry.size in 0..MAX_BINARY_EDIT_BYTES) {
                "Editor HEX dibatasi untuk file sampai 1 MB"
            }
            zip.getInputStream(entry).use { input ->
                readBounded(input, MAX_BINARY_EDIT_BYTES)
                    .joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
            }
        }
    }

    suspend fun readImageEntry(apkPath: String, entryName: String): Bitmap = withContext(Dispatchers.IO) {
        ZipFile(apkPath).use { zip ->
            val entry = zip.getEntry(entryName) ?: error("File tidak ditemukan di APK")
            require(!entry.isDirectory && entry.size in 1..(64L * 1024L * 1024L)) {
                "Ukuran gambar tidak didukung untuk pratinjau"
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, bounds) }
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Format gambar tidak didukung" }
            var sample = 1
            while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            zip.getInputStream(entry).use { input ->
                BitmapFactory.decodeStream(input, null, options)
            } ?: error("Gambar gagal didekode")
        }
    }

    suspend fun readHexPreview(apkPath: String, entryName: String, maxBytes: Int = 4096): String = withContext(Dispatchers.IO) {
        ZipFile(apkPath).use { zip ->
            val entry = zip.getEntry(entryName) ?: error("File tidak ditemukan di APK")
            require(!entry.isDirectory) { "Folder tidak dapat dibuka sebagai file" }
            val bytes = zip.getInputStream(entry).use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                var remaining = maxBytes
                while (remaining > 0) {
                    val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                    if (count <= 0) break
                    out.write(buffer, 0, count)
                    remaining -= count
                }
                out.toByteArray()
            }
            buildString {
                append("HEX VIEW • ").append(entry.size).append(" byte")
                if (entry.size > bytes.size) append(" • pratinjau ").append(bytes.size).append(" byte pertama")
                append('\n')
                bytes.indices.step(16).forEach { offset ->
                    append("%08X  ".format(offset))
                    val end = minOf(offset + 16, bytes.size)
                    for (i in offset until offset + 16) {
                        if (i < end) append("%02X ".format(bytes[i].toInt() and 0xFF)) else append("   ")
                    }
                    append(" ")
                    for (i in offset until end) {
                        val v = bytes[i].toInt() and 0xFF
                        append(if (v in 32..126) v.toChar() else '.')
                    }
                    append('\n')
                }
            }
        }
    }

    suspend fun replaceTextEntry(
        apkPath: String,
        entryName: String,
        text: String,
        maxBytes: Long = MAX_TEXT_BYTES
    ): File = withContext(Dispatchers.IO) {
        require(maxBytes in 1L..(4L * 1024L * 1024L)) { "Batas ukuran teks tidak valid" }
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size.toLong() <= maxBytes) { "Teks melebihi batas ${maxBytes / (1024L * 1024L)} MB" }
        replaceEntryBytesInternal(apkPath, entryName, bytes)
    }

    suspend fun replaceHexEntry(apkPath: String, entryName: String, hex: String): File = withContext(Dispatchers.IO) {
        val clean = hex.filterNot { it.isWhitespace() }
        require(clean.length % 2 == 0) { "HEX harus memiliki pasangan dua digit" }
        require(clean.length / 2 <= MAX_BINARY_EDIT_BYTES) { "Editor HEX dibatasi untuk file sampai 1 MB" }
        require(clean.all { it in "0123456789abcdefABCDEF" }) { "HEX hanya boleh berisi angka 0-9 dan huruf A-F" }
        val bytes = ByteArray(clean.length / 2) { index ->
            clean.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
        replaceEntryBytesInternal(apkPath, entryName, bytes)
    }

    suspend fun replaceFileEntry(apkPath: String, entryName: String, replacement: File): File = withContext(Dispatchers.IO) {
        require(replacement.isFile) { "File pengganti tidak ditemukan" }
        require(replacement.length() <= 128L * 1024L * 1024L) { "File pengganti melebihi batas 128 MB" }
        replaceEntryBytesInternal(apkPath, entryName, null, replacement)
    }

    private suspend fun replaceEntryBytesInternal(
        apkPath: String,
        entryName: String,
        bytes: ByteArray?,
        replacementFile: File? = null
    ): File =
        withContext(Dispatchers.IO) {
            val source = File(apkPath)
            require(source.isFile) { "APK sumber tidak ditemukan" }
            val parent = source.parentFile ?: error("Folder APK sumber tidak tersedia")
            val baseName = source.nameWithoutExtension + "_edited"
            var output = File(parent, "$baseName.apk")
            var suffix = 2
            while (output.exists()) {
                output = File(parent, "${baseName}_$suffix.apk")
                suffix++
            }
            val temp = File(parent, output.name + ".tmp")
            val expectedSize = replacementFile?.length() ?: requireNotNull(bytes).size.toLong()
            val expectedCrc = java.util.zip.CRC32().apply {
                if (replacementFile != null) {
                    replacementFile.inputStream().use { input ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            update(buffer, 0, count)
                        }
                    }
                } else {
                    update(requireNotNull(bytes))
                }
            }.value
            var replaced = false
            try {
                ZipFile(source).use { zip ->
                    ZipOutputStream(FileOutputStream(temp)).use { out ->
                        val entries = zip.entries()
                        while (entries.hasMoreElements()) {
                            val old = entries.nextElement()
                            // A modified APK cannot retain its original v1 signature metadata.
                            if (isStaleSignatureEntry(old.name)) continue
                            require(old.name != entryName || !replaced) { "Arsip memiliki nama entri duplikat" }
                            val fresh = if (old.name == entryName) ZipEntry(old.name).apply { time = old.time; comment = old.comment; method = ZipEntry.DEFLATED } else copiedEntryMetadata(old)
                            out.putNextEntry(fresh)
                            if (old.name == entryName) {
                                if (replacementFile != null) {
                                    replacementFile.inputStream().use { it.copyTo(out) }
                                } else {
                                    out.write(requireNotNull(bytes))
                                }
                                replaced = true
                            } else if (!old.isDirectory) {
                                zip.getInputStream(old).use { it.copyTo(out) }
                            }
                            out.closeEntry()
                        }
                    }
                }
                require(replaced) { "File target tidak ditemukan di APK" }
                require(temp.isFile && temp.length() > 0L) { "Arsip sementara tidak terbentuk" }
                ZipFile(temp).use { verify ->
                    val names = mutableSetOf<String>()
                    val entries = verify.entries()
                    val buffer = ByteArray(8192)
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        require(names.add(entry.name)) { "Arsip hasil memiliki nama entri duplikat: ${entry.name}" }
                        if (!entry.isDirectory) {
                            verify.getInputStream(entry).use { input ->
                                while (input.read(buffer) != -1) { /* Membaca sampai akhir untuk memeriksa CRC. */ }
                            }
                        }
                    }
                    require(entryName in names) { "File hasil tidak ditemukan setelah rebuild" }
                    val savedEntry = verify.getEntry(entryName)
                        ?: error("File hasil tidak dapat dibuka setelah rebuild")
                    require(savedEntry.size == expectedSize && savedEntry.crc == expectedCrc) {
                        "Data file hasil tidak sama dengan konten pengganti"
                    }
                }
                if (!temp.renameTo(output)) error("Tidak dapat menyimpan APK hasil")
                output
            } catch (error: Throwable) {
                temp.delete()
                throw error
            }
        }


    suspend fun recompressArchive(apkPath: String, compressionLevel: Int): File = withContext(Dispatchers.IO) {
        require(compressionLevel in 0..9) { "Level kompresi harus antara 0 dan 9" }
        val source = File(apkPath)
        require(source.isFile) { "APK sumber tidak ditemukan" }
        val parent = source.parentFile ?: error("Folder APK sumber tidak tersedia")
        val baseName = source.nameWithoutExtension + "_compressed"
        var output = File(parent, "$baseName.apk")
        var suffix = 2
        while (output.exists()) { output = File(parent, "${baseName}_$suffix.apk"); suffix++ }
        val temp = File(parent, output.name + ".tmp")
        try {
            ZipFile(source).use { zip ->
                ZipOutputStream(FileOutputStream(temp)).use { out ->
                    out.setLevel(compressionLevel)
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val old = entries.nextElement()
                        if (isStaleSignatureEntry(old.name)) continue
                        val fresh = ZipEntry(old.name).apply {
                            time = old.time
                            comment = old.comment
                            method = ZipEntry.DEFLATED
                        }
                        out.putNextEntry(fresh)
                        if (!old.isDirectory) zip.getInputStream(old).use { it.copyTo(out) }
                        out.closeEntry()
                    }
                }
            }
            ZipFile(temp).use { verify ->
                val names = mutableSetOf<String>()
                val entries = verify.entries()
                val buffer = ByteArray(8192)
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    require(names.add(entry.name)) { "Arsip hasil memiliki nama entri duplikat: ${entry.name}" }
                    if (!entry.isDirectory) verify.getInputStream(entry).use { input ->
                        while (input.read(buffer) != -1) { /* CRC validation */ }
                    }
                }
                require(names.isNotEmpty()) { "Arsip hasil kosong" }
            }
            require(!output.exists()) { "File hasil sudah ada" }
            if (!temp.renameTo(output)) error("Tidak dapat menyimpan APK terkompresi")
            output
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    private fun copiedEntryMetadata(old: ZipEntry, newName: String = old.name): ZipEntry =
        ZipEntry(newName).apply {
            time = old.time
            comment = old.comment
            when (old.method) {
                ZipEntry.STORED -> {
                    method = ZipEntry.STORED
                    size = old.size
                    compressedSize = old.size
                    crc = old.crc
                }
                ZipEntry.DEFLATED -> method = ZipEntry.DEFLATED
                else -> error("Metode kompresi ZIP tidak didukung: ${old.method}")
            }
        }

    suspend fun transferEntriesToFolder(
        apkPath: String, entryNames: Set<String>, destinationFolder: String, move: Boolean
    ): File = withContext(Dispatchers.IO) {
        require(entryNames.isNotEmpty()) { "Pilih minimal satu entri" }
        val destination = if (destinationFolder.isBlank() || destinationFolder == "/") "" else
            normalizeEntryName(destinationFolder.trimEnd('/') + "/", allowDirectory = true)
        val source = File(apkPath)
        require(source.isFile) { "APK sumber tidak ditemukan" }
        val parent = source.parentFile ?: error("Folder APK sumber tidak tersedia")
        val baseName = source.nameWithoutExtension + if (move) "_batch_moved" else "_batch_copied"
        var output = File(parent, "$baseName.apk")
        var suffix = 2
        while (output.exists()) { output = File(parent, "${baseName}_$suffix.apk"); suffix++ }
        val temp = File(parent, output.name + ".tmp")
        try {
            ZipFile(source).use { zip ->
                val all = mutableListOf<ZipEntry>()
                val iterator = zip.entries()
                while (iterator.hasMoreElements()) all.add(iterator.nextElement())
                val requested = entryNames.map { normalizeEntryName(it, allowDirectory = it.endsWith("/")) }
                    .distinct()
                val roots = requested.filterNot { candidate ->
                    requested.any { other -> other != candidate && other.endsWith("/") && candidate.startsWith(other) }
                }
                require(roots.none { it.endsWith("/") && destination.startsWith(it) }) {
                    "Folder tidak dapat disalin atau dipindahkan ke dalam dirinya sendiri"
                }
                require(roots.none { root ->
                    val leaf = root.trimEnd('/').substringAfterLast('/')
                    val targetRoot = destination + leaf + (if (root.endsWith("/")) "/" else "")
                    targetRoot == root
                }) {
                    "Folder tujuan sama dengan lokasi sumber"
                }
                val selected = all.filter { entry ->
                    roots.any { root -> entry.name == root || (root.endsWith("/") && entry.name.startsWith(root)) }
                }
                require(roots.all { root -> selected.any { it.name == root || (root.endsWith("/") && it.name.startsWith(root)) } }) {
                    "Satu atau beberapa entri pilihan tidak ditemukan"
                }
                require(selected.isNotEmpty() && selected.size <= 20000) { "Jumlah entri tidak valid atau melebihi 20.000" }
                val movingNames = selected.map { it.name }.toSet()
                val existing = all.filterNot { move && it.name in movingNames }
                    .filterNot { isStaleSignatureEntry(it.name) }.map { it.name }.toMutableSet()
                val mapping = selected.associateWith { old ->
                    val root = roots.first { old.name == it || (it.endsWith("/") && old.name.startsWith(it)) }
                    val rootLeaf = root.trimEnd('/').substringAfterLast('/')
                    destination + rootLeaf + if (root.endsWith("/")) "/" + old.name.removePrefix(root) else ""
                }
                val targetNames = mapping.values
                require(targetNames.toSet().size == targetNames.size) { "Nama tujuan duplikat" }
                targetNames.forEach { require(existing.add(it)) { "Nama tujuan sudah ada atau bentrok: $it" } }
                ZipOutputStream(FileOutputStream(temp)).use { out ->
                    for (old in all) {
                        if (isStaleSignatureEntry(old.name) || (move && old.name in movingNames)) continue
                        out.putNextEntry(copiedEntryMetadata(old))
                        if (!old.isDirectory) zip.getInputStream(old).use { it.copyTo(out) }
                        out.closeEntry()
                    }
                    for (old in selected) {
                        val target = mapping.getValue(old)
                        out.putNextEntry(copiedEntryMetadata(old, target))
                        if (!old.isDirectory) zip.getInputStream(old).use { it.copyTo(out) }
                        out.closeEntry()
                    }
                }
                ZipFile(temp).use { verify ->
                    val names = mutableSetOf<String>()
                    val check = verify.entries()
                    val buffer = ByteArray(8192)
                    while (check.hasMoreElements()) {
                        val entry = check.nextElement()
                        require(names.add(entry.name)) { "Arsip hasil memiliki entri duplikat: ${entry.name}" }
                        if (!entry.isDirectory) verify.getInputStream(entry).use { input ->
                            while (input.read(buffer) != -1) { /* CRC validation */ }
                        }
                    }
                    require(targetNames.all { it in names }) { "Sebagian entri tujuan tidak ditemukan" }
                    if (move) require(movingNames.none { it in names }) { "Entri sumber masih ada setelah pemindahan" }
                }
            }
            if (!temp.renameTo(output)) error("Tidak dapat menyimpan arsip hasil")
            output
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    suspend fun extractEntries(apkPath: String, entryNames: Set<String>, destination: File): File = withContext(Dispatchers.IO) {
        require(entryNames.isNotEmpty()) { "Pilih minimal satu entri" }
        require(destination.isDirectory || destination.mkdirs()) { "Folder tujuan tidak dapat dibuat" }
        val normalized = entryNames.map { name ->
            normalizeEntryName(name, allowDirectory = name.endsWith("/"))
        }.toSet()
        val base = destination.canonicalFile
        val output = File(base, "XHMOOD_Batch_Extracted").canonicalFile
        require(output.path.startsWith(base.path + File.separator)) { "Path tujuan tidak aman" }
        require(!output.exists()) { "Folder hasil ekstraksi sudah ada" }
        val staging = File(base, ".xhmood-batch-${System.nanoTime()}.tmp")
        require(staging.mkdir()) { "Folder sementara tidak dapat dibuat" }
        var totalBytes = 0L
        var fileCount = 0
        try {
            ZipFile(apkPath).use { zip ->
                val all = mutableListOf<ZipEntry>()
                val iterator = zip.entries()
                while (iterator.hasMoreElements()) all.add(iterator.nextElement())
                val found = normalized.filter { target ->
                    all.any { it.name == target || (target.endsWith("/") && it.name.startsWith(target)) }
                }
                require(found.size == normalized.size) { "Satu atau beberapa entri pilihan tidak ditemukan" }
                val selected = all.filter { entry ->
                    normalized.any { target -> entry.name == target || (target.endsWith("/") && entry.name.startsWith(target)) }
                }
                require(selected.size <= 20000) { "Jumlah entri melebihi batas 20.000" }
                for (entry in selected) {
                    val relative = normalizeEntryName(entry.name, allowDirectory = entry.isDirectory)
                    val target = File(staging, relative).canonicalFile
                    require(target.path.startsWith(staging.canonicalPath + File.separator)) { "Path entri tidak aman" }
                    if (entry.isDirectory) {
                        require(target.isDirectory || target.mkdirs()) { "Folder gagal dibuat: ${entry.name}" }
                    } else {
                        val parent = target.parentFile ?: error("Folder induk tidak valid")
                        require(parent.isDirectory || parent.mkdirs()) { "Folder induk gagal dibuat" }
                        require(!target.exists()) { "Nama entri duplikat: ${entry.name}" }
                        zip.getInputStream(entry).use { input ->
                            target.outputStream().use { out ->
                                val buffer = ByteArray(8192)
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    totalBytes += count
                                    require(totalBytes <= 512L * 1024L * 1024L) { "Total ekstraksi melebihi 512 MB" }
                                    out.write(buffer, 0, count)
                                }
                            }
                        }
                        fileCount++
                    }
                }
            }
            require(fileCount > 0) { "Pilihan tidak berisi file untuk diekstrak" }
            if (!staging.renameTo(output)) error("Tidak dapat menyimpan hasil ekstraksi")
            output
        } catch (error: Throwable) {
            staging.deleteRecursively()
            throw error
        }
    }

    suspend fun deleteEntries(apkPath: String, entryNames: Set<String>): File = withContext(Dispatchers.IO) {
        require(entryNames.isNotEmpty()) { "Pilih minimal satu entri" }
        val normalized = entryNames.map { name ->
            normalizeEntryName(name, allowDirectory = name.endsWith("/"))
        }.toSet()
        val source = File(apkPath)
        require(source.isFile) { "APK sumber tidak ditemukan" }
        val parent = source.parentFile ?: error("Folder APK sumber tidak tersedia")
        val baseName = source.nameWithoutExtension + "_batch_deleted"
        var output = File(parent, "$baseName.apk")
        var suffix = 2
        while (output.exists()) { output = File(parent, "${baseName}_$suffix.apk"); suffix++ }
        val temp = File(parent, output.name + ".tmp")
        try {
            ZipFile(source).use { zip ->
                val all = mutableListOf<ZipEntry>()
                val iterator = zip.entries()
                while (iterator.hasMoreElements()) all.add(iterator.nextElement())
                val found = normalized.filter { target -> all.any { it.name == target || (target.endsWith("/") && it.name.startsWith(target)) } }
                require(found.size == normalized.size) { "Satu atau beberapa entri pilihan tidak ditemukan" }
                ZipOutputStream(FileOutputStream(temp)).use { out ->
                    for (old in all) {
                        if (isStaleSignatureEntry(old.name)) continue
                        val remove = normalized.any { target -> old.name == target || (target.endsWith("/") && old.name.startsWith(target)) }
                        if (remove) continue
                        out.putNextEntry(copiedEntryMetadata(old))
                        if (!old.isDirectory) zip.getInputStream(old).use { it.copyTo(out) }
                        out.closeEntry()
                    }
                }
            }
            ZipFile(temp).use { verify ->
                val names = mutableSetOf<String>()
                val iterator = verify.entries()
                val buffer = ByteArray(8192)
                while (iterator.hasMoreElements()) {
                    val entry = iterator.nextElement()
                    require(names.add(entry.name)) { "Arsip hasil memiliki nama entri duplikat" }
                    if (!entry.isDirectory) verify.getInputStream(entry).use { input ->
                        while (input.read(buffer) != -1) { /* CRC validation */ }
                    }
                }
                require(normalized.none { target -> names.any { it == target || (target.endsWith("/") && it.startsWith(target)) } }) {
                    "Sebagian entri pilihan masih ada setelah penghapusan"
                }
            }
            if (!temp.renameTo(output)) error("Tidak dapat menyimpan arsip hasil")
            output
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    suspend fun deleteEntry(apkPath: String, entryName: String): File = withContext(Dispatchers.IO) {
        rebuildArchive(apkPath, entryName, null, null)
    }

    suspend fun renameEntry(apkPath: String, entryName: String, newEntryName: String): File = withContext(Dispatchers.IO) {
        val isDirectory = entryName.endsWith("/")
        val cleanName = normalizeEntryName(newEntryName, allowDirectory = isDirectory)
        require(cleanName != entryName) { "Nama baru sama dengan nama lama" }
        rebuildArchive(apkPath, entryName, cleanName, null)
    }

    suspend fun addFileEntries(apkPath: String, files: List<Pair<String, File>>): File = withContext(Dispatchers.IO) {
        require(files.isNotEmpty()) { "Pilih minimal satu file untuk ditambahkan" }
        require(files.size <= 1000) { "Maksimal 1.000 file untuk satu operasi" }
        val normalized = files.map { (name, file) ->
            require(file.isFile && file.canRead()) { "File sumber tidak dapat dibaca: ${file.name}" }
            require(file.length() <= 128L * 1024L * 1024L) { "File melebihi batas 128 MB: ${file.name}" }
            normalizeEntryName(name) to file
        }
        val targetNames = normalized.map { it.first }
        require(targetNames.distinct().size == targetNames.size) { "Ada nama file tujuan yang duplikat" }
        require(normalized.sumOf { it.second.length() } <= 512L * 1024L * 1024L) {
            "Total file yang ditambahkan melebihi batas 512 MB"
        }

        val source = File(apkPath)
        require(source.isFile) { "APK sumber tidak ditemukan" }
        val parent = source.parentFile ?: error("Folder APK sumber tidak tersedia")
        val baseName = source.nameWithoutExtension + "_archive_imported"
        var output = File(parent, "$baseName.apk")
        var suffix = 2
        while (output.exists()) { output = File(parent, "${baseName}_$suffix.apk"); suffix++ }
        val temp = File(parent, output.name + ".tmp")
        try {
            ZipFile(source).use { zip ->
                val existing = linkedMapOf<String, Boolean>()
                val iterator = zip.entries()
                while (iterator.hasMoreElements()) {
                    val entry = iterator.nextElement()
                    if (!isStaleSignatureEntry(entry.name)) existing[entry.name] = entry.isDirectory
                }
                targetNames.forEach { target ->
                    require(target !in existing) { "Nama entri sudah ada: $target" }
                    var parentName = target.substringBeforeLast('/', "")
                    while (parentName.isNotEmpty()) {
                        require(existing[parentName] != false) {
                            "Lokasi tujuan berada di dalam file arsip: $parentName"
                        }
                        parentName = parentName.substringBeforeLast('/', "")
                    }
                    require(existing.keys.none { it.startsWith("$target/") }) {
                        "Nama tujuan sudah digunakan sebagai folder: $target"
                    }
                }
                val allTargets = targetNames.toSet()
                require(allTargets.none { candidate ->
                    allTargets.any { other -> other != candidate && other.startsWith("$candidate/") }
                }) { "Nama file tujuan saling bertabrakan sebagai file dan folder" }

                ZipOutputStream(FileOutputStream(temp)).use { out ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val old = entries.nextElement()
                        if (isStaleSignatureEntry(old.name)) continue
                        out.putNextEntry(copiedEntryMetadata(old))
                        if (!old.isDirectory) zip.getInputStream(old).use { it.copyTo(out) }
                        out.closeEntry()
                    }
                    normalized.forEach { (target, file) ->
                        out.putNextEntry(ZipEntry(target).apply { time = file.lastModified() })
                        file.inputStream().use { it.copyTo(out) }
                        out.closeEntry()
                    }
                }
            }
            ZipFile(temp).use { verify ->
                val names = mutableSetOf<String>()
                val iterator = verify.entries()
                val buffer = ByteArray(8192)
                while (iterator.hasMoreElements()) {
                    val entry = iterator.nextElement()
                    require(names.add(entry.name)) { "Arsip hasil memiliki entri duplikat: ${entry.name}" }
                    if (!entry.isDirectory) verify.getInputStream(entry).use { input ->
                        while (input.read(buffer) != -1) { /* CRC validation */ }
                    }
                }
                require(targetNames.all { it in names }) { "Sebagian file tidak ditemukan setelah rebuild" }
            }
            require(!output.exists()) { "File hasil sudah ada; operasi dibatalkan" }
            if (!temp.renameTo(output)) error("Tidak dapat menyimpan APK hasil")
            output
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    suspend fun addFileEntry(apkPath: String, archiveName: String, sourceFile: File): File = withContext(Dispatchers.IO) {
        require(sourceFile.isFile) { "File sumber tidak ditemukan" }
        require(sourceFile.length() <= 128L * 1024L * 1024L) { "File melebihi batas 128 MB" }
        val cleanName = normalizeEntryName(archiveName)
        rebuildArchive(apkPath, null, cleanName, sourceFile)
    }

    suspend fun extractEntry(apkPath: String, entryName: String, destination: File): File = withContext(Dispatchers.IO) {
        require(destination.isDirectory || destination.mkdirs()) { "Folder tujuan tidak dapat dibuat" }
        val base = destination.canonicalFile
        val isFolder = entryName.endsWith("/")
        val cleanName = normalizeEntryName(entryName, allowDirectory = isFolder)
        val output = File(base, cleanName).canonicalFile
        require(output.path.startsWith(base.path + File.separator)) { "Path entri tidak aman" }
        require(!output.exists()) { "Lokasi hasil ekstraksi sudah ada" }
        val parent = output.parentFile ?: error("Folder tujuan tidak valid")
        require(parent.isDirectory || parent.mkdirs()) { "Folder tujuan gagal dibuat" }
        val staging = File(parent, ".${output.name}.xhmood-${System.nanoTime()}.tmp")
        try {
            ZipFile(apkPath).use { zip ->
                if (!isFolder) {
                    val entry = zip.getEntry(entryName) ?: error("Entri tidak ditemukan")
                    require(!entry.isDirectory) { "Pilih file, bukan folder" }
                    var totalBytes = 0L
                    val buffer = ByteArray(8192)
                    zip.getInputStream(entry).use { input -> staging.outputStream().use { out ->
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            totalBytes += count
                            require(totalBytes <= 512L * 1024L * 1024L) { "Ekstraksi file melebihi batas 512 MB" }
                            out.write(buffer, 0, count)
                        }
                    } }
                } else {
                    val matches = mutableListOf<ZipEntry>()
                    val iterator = zip.entries()
                    while (iterator.hasMoreElements()) {
                        val entry = iterator.nextElement()
                        if (entry.name.startsWith(entryName)) matches.add(entry)
                    }
                    require(matches.isNotEmpty()) { "Folder tidak ditemukan atau kosong di arsip" }
                    require(matches.size <= 20000) { "Folder berisi terlalu banyak entri untuk diekstrak sekaligus" }
                    require(staging.mkdirs()) { "Folder sementara gagal dibuat" }
                    var totalBytes = 0L
                    val buffer = ByteArray(8192)
                    for (entry in matches) {
                        val relative = entry.name.removePrefix(entryName)
                        if (relative.isEmpty()) continue
                        val target = File(staging, relative).canonicalFile
                        require(target.path.startsWith(staging.canonicalPath + File.separator)) { "Path entri tidak aman" }
                        if (entry.isDirectory) {
                            require(target.isDirectory || target.mkdirs()) { "Folder hasil gagal dibuat: $relative" }
                        } else {
                            require(!target.exists()) { "Nama entri duplikat atau file tujuan sudah ada: $relative" }
                            target.parentFile?.let { require(it.isDirectory || it.mkdirs()) { "Folder hasil gagal dibuat" } }
                            zip.getInputStream(entry).use { input -> target.outputStream().use { out ->
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    totalBytes += count
                                    require(totalBytes <= 512L * 1024L * 1024L) { "Ekstraksi folder melebihi batas 512 MB" }
                                    out.write(buffer, 0, count)
                                }
                            } }
                        }
                    }
                }
            }
            require(!output.exists()) { "Lokasi hasil ekstraksi sudah ada" }
            if (!staging.renameTo(output)) error("Tidak dapat memindahkan hasil ekstraksi ke lokasi tujuan")
            output
        } catch (error: Throwable) {
            if (staging.exists()) staging.deleteRecursively()
            throw error
        }
    }
    private fun normalizeEntryName(name: String, allowDirectory: Boolean = false): String {
        val clean = name.replace('\\', '/').trimStart('/')
        require(clean.isNotBlank() && (allowDirectory || !clean.endsWith("/"))) { "Nama entri file tidak valid" }
        require(!allowDirectory || (clean.endsWith("/") && !clean.endsWith("//"))) { "Nama folder harus diakhiri satu '/'" }
        require(clean.trimEnd('/').split('/').none { it.isBlank() || it == "." || it == ".." }) { "Nama entri mengandung path tidak valid" }
        require(!clean.contains(':')) { "Nama entri tidak boleh mengandung ':'" }
        return clean
    }

    private suspend fun rebuildArchive(
        apkPath: String, sourceEntryName: String?, targetEntryName: String?, addedFile: File?
    ): File = withContext(Dispatchers.IO) {
        val source = File(apkPath)
        require(source.isFile) { "APK sumber tidak ditemukan" }
        val parent = source.parentFile ?: error("Folder APK sumber tidak tersedia")
        val baseName = source.nameWithoutExtension + "_archive_edited"
        var output = File(parent, "$baseName.apk")
        var suffix = 2
        while (output.exists()) { output = File(parent, "${baseName}_$suffix.apk"); suffix++ }
        val temp = File(parent, output.name + ".tmp")
        var foundSource = sourceEntryName == null
        var foundTarget = false
        val outputNames = mutableSetOf<String>()
        try {
            ZipFile(source).use { zip ->
                ZipOutputStream(FileOutputStream(temp)).use { out ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val old = entries.nextElement()
                        if (isStaleSignatureEntry(old.name)) continue
                        // A folder row may be synthetic: ZIP archives often omit explicit directory entries.
                        // Treat every descendant as part of the folder for both rename and delete.
                        val sourceIsFolder = sourceEntryName?.endsWith("/") == true
                        val folderOperation = sourceIsFolder && (targetEntryName == null || targetEntryName.endsWith("/"))
                        val matchesSource = old.name == sourceEntryName ||
                            (folderOperation && old.name.startsWith(sourceEntryName!!))
                        if (matchesSource) {
                            foundSource = true
                            if (targetEntryName == null) continue
                        }
                        val nextName = if (!matchesSource) old.name
                            else if (folderOperation) targetEntryName!! + old.name.removePrefix(sourceEntryName!!)
                            else targetEntryName!!
                        require(outputNames.add(nextName)) { "Nama entri tujuan bentrok: $nextName" }
                        if (matchesSource && (nextName == targetEntryName || folderOperation)) foundTarget = true
                        val fresh = copiedEntryMetadata(old, nextName)
                        out.putNextEntry(fresh)
                        if (!old.isDirectory) zip.getInputStream(old).use { it.copyTo(out) }
                        out.closeEntry()
                    }
                    if (addedFile != null) {
                        require(outputNames.add(targetEntryName!!)) { "Nama entri tujuan sudah ada" }
                        out.putNextEntry(ZipEntry(targetEntryName))
                        addedFile.inputStream().use { it.copyTo(out) }
                        out.closeEntry()
                        foundTarget = true
                    }
                }
            }
            require(foundSource) { "Entri sumber tidak ditemukan" }
            if (targetEntryName != null) require(foundTarget) { "Entri tujuan gagal dibuat" }
            // Validate the temporary archive completely before publishing the output file.
            ZipFile(temp).use { verify ->
                val names = mutableSetOf<String>()
                val entries = verify.entries()
                val buffer = ByteArray(8192)
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    require(names.add(entry.name)) { "Arsip hasil memiliki nama entri duplikat: ${entry.name}" }
                    if (!entry.isDirectory) {
                        verify.getInputStream(entry).use { input ->
                            while (input.read(buffer) != -1) { /* Read to EOF so ZIP CRC is checked. */ }
                        }
                    }
                }
                if (targetEntryName != null) {
                    val targetExists = if (targetEntryName.endsWith("/")) {
                        targetEntryName in names || names.any { it.startsWith(targetEntryName) }
                    } else targetEntryName in names
                    require(targetExists) { "Entri hasil tidak ditemukan setelah rebuild" }
                }
                if (sourceEntryName != null && targetEntryName == null) {
                    val remains = if (sourceEntryName.endsWith("/")) {
                        names.any { it.startsWith(sourceEntryName) }
                    } else sourceEntryName in names
                    require(!remains) { "Entri yang dihapus masih ada pada hasil" }
                }
            }
            require(!output.exists()) { "File hasil sudah ada; operasi dibatalkan agar tidak menimpa file" }
            if (!temp.renameTo(output)) error("Tidak dapat menyimpan arsip hasil")
            output
        } catch (error: Throwable) { temp.delete(); throw error }
    }

    suspend fun copyEntry(apkPath: String, entryName: String, destinationName: String): File =
        transferEntry(apkPath, entryName, destinationName, move = false)

    suspend fun moveEntry(apkPath: String, entryName: String, destinationName: String): File =
        transferEntry(apkPath, entryName, destinationName, move = true)

    private suspend fun transferEntry(
        apkPath: String, entryName: String, destinationName: String, move: Boolean
    ): File = withContext(Dispatchers.IO) {
        val source = File(apkPath)
        require(source.isFile) { "APK sumber tidak ditemukan" }
        val isFolder = entryName.endsWith("/")
        val sourceName = normalizeEntryName(entryName, allowDirectory = isFolder)
        val targetName = normalizeEntryName(destinationName, allowDirectory = isFolder)
        require(sourceName != targetName) { "Sumber dan tujuan sama" }
        require(!isFolder || !targetName.startsWith(sourceName)) { "Folder tidak dapat dipindahkan atau disalin ke dalam dirinya sendiri" }
        val parent = source.parentFile ?: error("Folder APK sumber tidak tersedia")
        val baseName = source.nameWithoutExtension + if (move) "_archive_moved" else "_archive_copied"
        var output = File(parent, "$baseName.apk")
        var suffix = 2
        while (output.exists()) { output = File(parent, "${baseName}_$suffix.apk"); suffix++ }
        val temp = File(parent, output.name + ".tmp")
        val copiedNames = mutableSetOf<String>()
        try {
            ZipFile(source).use { zip ->
                val all = mutableListOf<ZipEntry>()
                val iterator = zip.entries()
                while (iterator.hasMoreElements()) all.add(iterator.nextElement())
                val matches = all.filter { it.name == sourceName || (isFolder && it.name.startsWith(sourceName)) }
                require(matches.isNotEmpty()) { "Entri sumber tidak ditemukan" }
                require(matches.size <= 20000) { "Entri terlalu banyak untuk satu operasi" }
                val existing = all.filterNot { it.name == sourceName || (isFolder && it.name.startsWith(sourceName)) }
                    .filterNot { isStaleSignatureEntry(it.name) }.map { it.name }.toMutableSet()
                val mapping = matches.associateWith { old ->
                    targetName + if (isFolder) old.name.removePrefix(sourceName) else ""
                }
                mapping.values.forEach { target ->
                    require(existing.add(target)) { "Nama tujuan sudah ada atau bentrok: $target" }
                    require(copiedNames.add(target)) { "Nama tujuan duplikat: $target" }
                }
                ZipOutputStream(FileOutputStream(temp)).use { out ->
                    for (old in all) {
                        if (isStaleSignatureEntry(old.name)) continue
                        val isSource = old.name == sourceName || (isFolder && old.name.startsWith(sourceName))
                        if (move && isSource) continue
                        val fresh = copiedEntryMetadata(old)
                        out.putNextEntry(fresh)
                        if (!old.isDirectory) zip.getInputStream(old).use { it.copyTo(out) }
                        out.closeEntry()
                    }
                    for (old in matches) {
                        val target = mapping.getValue(old)
                        val fresh = copiedEntryMetadata(old, target)
                        out.putNextEntry(fresh)
                        if (!old.isDirectory) zip.getInputStream(old).use { it.copyTo(out) }
                        out.closeEntry()
                    }
                }
            }
            ZipFile(temp).use { verify ->
                val names = mutableSetOf<String>()
                val iterator = verify.entries()
                val buffer = ByteArray(8192)
                while (iterator.hasMoreElements()) {
                    val entry = iterator.nextElement()
                    require(names.add(entry.name)) { "Arsip hasil memiliki entri duplikat: ${entry.name}" }
                    if (!entry.isDirectory) verify.getInputStream(entry).use { input ->
                        while (input.read(buffer) != -1) { /* CRC validation */ }
                    }
                }
                require(copiedNames.all { it in names }) { "Sebagian entri tujuan tidak ditemukan setelah rebuild" }
                if (move) require(matchesSourceAbsent(names, sourceName, isFolder)) {
                    "Entri sumber masih ada setelah pemindahan"
                }
            }
            if (!temp.renameTo(output)) error("Tidak dapat menyimpan APK hasil")
            output
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    private fun matchesSourceAbsent(names: Set<String>, sourceName: String, isFolder: Boolean): Boolean =
        if (isFolder) names.none { it.startsWith(sourceName) } else sourceName !in names

    private fun isStaleSignatureEntry(name: String): Boolean {
        val upper = name.uppercase(java.util.Locale.ROOT)
        if (!upper.startsWith("META-INF/") || upper.removePrefix("META-INF/").contains('/')) return false
        val leaf = upper.substringAfterLast('/')
        return leaf == "MANIFEST.MF" || leaf.endsWith(".SF") ||
            leaf.endsWith(".RSA") || leaf.endsWith(".DSA") || leaf.endsWith(".EC")
    }
}
