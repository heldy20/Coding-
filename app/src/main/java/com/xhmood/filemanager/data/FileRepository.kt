package com.xhmood.filemanager.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import android.system.Os
import android.system.OsConstants

class FileRepository {
    suspend fun listFiles(path: String): List<FileItem> = withContext(Dispatchers.IO) {
        val dir = File(path)
        require(dir.isDirectory && dir.canRead()) { "Folder tidak dapat dibaca: $path" }
        (dir.listFiles() ?: emptyArray())
            .map(FileItem::from)
            .sortedWith(compareBy<FileItem> { !it.isDirectory }.thenBy { it.name.lowercase() })
    }

    suspend fun copy(src: String, dst: String) = withContext(Dispatchers.IO) {
        val source = File(src)
        val destination = File(dst)
        require(source.exists()) { "Sumber tidak ditemukan" }
        require(!destination.exists()) { "Tujuan sudah ada" }
        require(!destination.canonicalPath.startsWith(source.canonicalPath + File.separator)) {
            "Tujuan di dalam sumber"
        }
        val temporary = temporarySibling(destination)
        try {
            copyRec(source, temporary)
            require(temporary.renameTo(destination)) { "Tidak dapat menyelesaikan penyalinan file" }
        } catch (error: Throwable) {
            temporary.deleteRecursively()
            throw error
        }
    }

    suspend fun move(src: String, dst: String) = withContext(Dispatchers.IO) {
        val source = File(src)
        val destination = File(dst)
        require(source.exists()) { "Sumber tidak ditemukan" }
        require(!destination.exists()) { "Tujuan sudah ada" }
        require(!destination.canonicalPath.startsWith(source.canonicalPath + File.separator)) {
            "Tujuan di dalam sumber"
        }
        destination.parentFile?.let {
            require(it.isDirectory || it.mkdirs()) { "Folder tujuan tidak dapat dibuat" }
        }
        if (source.renameTo(destination)) return@withContext

        val temporary = temporarySibling(destination)
        try {
            copyRec(source, temporary)
            require(temporary.renameTo(destination)) { "Tidak dapat menyelesaikan pemindahan file" }
        } catch (error: Throwable) {
            temporary.deleteRecursively()
            throw error
        }
        if (!source.deleteRecursively()) {
            throw IOException("File sudah disalin ke tujuan, tetapi sumber gagal dihapus")
        }
    }

    suspend fun transferBatch(
        sources: Set<String>, destinationDir: String, move: Boolean
    ): List<File> = withContext(Dispatchers.IO) {
        require(sources.isNotEmpty()) { "Pilih minimal satu file atau folder" }
        val destination = File(destinationDir)
        require(destination.isDirectory && destination.canWrite()) { "Folder tujuan tidak dapat ditulis" }
        require(!isSymbolicLink(destination)) { "Folder tujuan tidak boleh berupa symbolic link" }

        val canonicalDestination = destination.canonicalFile
        val requested = sources.map { raw ->
            val source = File(raw)
            require(source.exists()) { "Sumber tidak ditemukan: ${source.name}" }
            require(!isSymbolicLink(source)) { "Symbolic link tidak didukung: ${source.name}" }
            source.canonicalFile
        }.distinctBy { it.path }
        require(requested.isNotEmpty()) { "Tidak ada sumber yang valid" }

        val selected = requested.filterNot { candidate ->
            requested.any { parent ->
                parent != candidate && parent.isDirectory &&
                    candidate.path.startsWith(parent.path + File.separator)
            }
        }
        selected.forEach { source ->
            require(source != canonicalDestination) { "Folder sumber dan tujuan sama" }
            require(!(source.isDirectory &&
                canonicalDestination.path.startsWith(source.path + File.separator))) {
                "Folder tujuan tidak boleh berada di dalam sumber"
            }
            val target = File(canonicalDestination, source.name)
            require(target.canonicalFile != source) { "Sumber dan tujuan sama: ${source.name}" }
            require(!target.exists()) { "Tujuan sudah ada: ${target.name}" }
        }
        require(selected.map { it.name }.distinct().size == selected.size) {
            "Ada beberapa sumber dengan nama yang sama; proses dibatalkan"
        }

        val staging = File(canonicalDestination, ".xhmood-batch-${System.nanoTime()}.tmp")
        require(staging.mkdir()) { "Tidak dapat membuat folder sementara" }
        val committed = mutableListOf<File>()
        var sourceDeletionStarted = false
        try {
            selected.forEach { source ->
                copyRec(source, File(staging, source.name))
            }
            selected.forEach { source ->
                val staged = File(staging, source.name)
                val target = File(canonicalDestination, source.name)
                require(!target.exists()) { "Tujuan muncul saat proses berlangsung: ${target.name}" }
                require(staged.renameTo(target)) { "Gagal menyimpan: ${target.name}" }
                committed.add(target)
            }
            if (move) {
                sourceDeletionStarted = true
                val failedDeletes = selected.filterNot { it.deleteRecursively() }
                if (failedDeletes.isNotEmpty()) {
                    throw IOException(
                        "Salinan tujuan berhasil dibuat, tetapi sumber gagal dihapus: " +
                            failedDeletes.joinToString { it.name }
                    )
                }
            }
            committed.toList()
        } catch (error: Throwable) {
            // Roll back published copies when the copy/commit phase fails.
            // For move, do not remove destination copies after source deletion has begun.
            if (!sourceDeletionStarted) {
                committed.asReversed().forEach { it.deleteRecursively() }
            }
            throw error
        } finally {
            staging.deleteRecursively()
        }
    }

    suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        val file = File(path)
        require(file.exists() && file.deleteRecursively()) { "Gagal menghapus file" }
    }

    suspend fun deleteBatch(paths: Set<String>): Int = withContext(Dispatchers.IO) {
        require(paths.isNotEmpty()) { "Pilih minimal satu file atau folder" }
        val requested = paths.map { raw ->
            val file = File(raw)
            require(file.exists()) { "Item tidak ditemukan: ${file.name}" }
            require(!isSymbolicLink(file)) { "Penghapusan symbolic link tidak didukung: ${file.name}" }
            file.canonicalFile
        }.distinctBy { it.path }
        val selected = requested.filterNot { candidate ->
            requested.any { parent ->
                parent != candidate && parent.isDirectory &&
                    candidate.path.startsWith(parent.path + File.separator)
            }
        }
        selected.forEach { file ->
            require(file.parentFile != null) { "Tidak dapat menghapus root penyimpanan" }
            require(file.parentFile?.canWrite() == true) { "Folder induk tidak dapat ditulis: ${file.parent}" }
        }
        var deleted = 0
        selected.forEach { file ->
            if (!file.deleteRecursively()) {
                throw IOException("Terhapus $deleted dari ${selected.size}; gagal menghapus: ${file.name}")
            }
            deleted++
        }
        deleted
    }

    suspend fun rename(path: String, newName: String) = withContext(Dispatchers.IO) {
        require(newName.isNotBlank() && newName != "." && newName != ".." &&
            !newName.contains('/') && !newName.contains('\\')) {
            "Nama file tidak valid"
        }
        val source = File(path)
        val destination = File(source.parentFile, newName)
        require(source.exists() && !destination.exists() && source.renameTo(destination)) {
            "Gagal mengubah nama"
        }
    }

    suspend fun createFolder(parent: String, name: String) = withContext(Dispatchers.IO) {
        require(name.isNotBlank() && name != "." && name != ".." &&
            !name.contains('/') && !name.contains('\\')) {
            "Nama folder tidak valid"
        }
        require(File(parent, name).mkdir()) { "Folder gagal dibuat" }
    }

    suspend fun search(root: String, query: String, extension: String? = null): List<FileItem> =
        withContext(Dispatchers.IO) {
            val base = File(root)
            require(base.isDirectory && base.canRead()) { "Folder pencarian tidak dapat dibaca" }
            val ext = extension?.trim()?.removePrefix(".")?.lowercase()?.takeIf { it.isNotEmpty() }
            base.walkTopDown()
                .filter { file ->
                    (query.isBlank() || file.name.contains(query, true)) &&
                        (ext == null || (file.isFile && file.extension.equals(ext, true)))
                }
                .map(FileItem::from)
                .toList()
        }

    private fun temporarySibling(destination: File): File {
        val parent = destination.parentFile ?: error("Folder tujuan tidak tersedia")
        require(parent.isDirectory || parent.mkdirs()) { "Folder tujuan tidak dapat dibuat" }
        val temporary = File(parent, ".${destination.name}.xhmood-${System.nanoTime()}.tmp")
        require(!temporary.exists()) { "Nama file sementara sudah digunakan" }
        return temporary
    }

    private fun isSymbolicLink(file: File): Boolean = runCatching {
        OsConstants.S_ISLNK(Os.lstat(file.absolutePath).st_mode)
    }.getOrDefault(false)

    private fun copyRec(source: File, destination: File) {
        // Never follow symbolic links while copying: they can escape the selected
        // directory tree or create recursive directory cycles.
        require(!isSymbolicLink(source)) {
            "Symbolic link tidak disalin: ${source.path}"
        }
        if (source.isDirectory) {
            if (!destination.mkdirs() && !destination.isDirectory) {
                throw IOException("Gagal membuat ${destination.path}")
            }
            source.listFiles()?.forEach { child -> copyRec(child, File(destination, child.name)) }
                ?: throw IOException("Tidak dapat membaca isi folder ${source.path}")
        } else {
            destination.parentFile?.let {
                if (!it.isDirectory && !it.mkdirs()) throw IOException("Gagal membuat folder ${it.path}")
            }
            source.inputStream().use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
        }
    }
}
