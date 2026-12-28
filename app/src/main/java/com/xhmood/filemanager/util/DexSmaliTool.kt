package com.xhmood.filemanager.util

import org.jf.baksmali.Baksmali
import org.jf.baksmali.BaksmaliOptions
import org.jf.dexlib2.DexFileFactory
import org.jf.dexlib2.Opcodes
import org.jf.smali.Smali
import org.jf.smali.SmaliOptions
import java.io.File
import java.util.zip.ZipFile

/** Converts one APK DEX entry to editable Smali source and assembles it back. */
object DexSmaliTool {
    fun disassembleApkEntry(apkPath: String, entryName: String, workspace: File): File {
        require(entryName.matches(Regex("classes[0-9]*\\.dex"))) { "Entri bukan file DEX APK" }
        require(workspace.exists() || workspace.mkdirs()) { "Folder kerja tidak dapat dibuat" }
        val dexFile = File(workspace, "input.dex")
        ZipFile(apkPath).use { zip ->
            val entry = zip.getEntry(entryName) ?: error("Entri DEX tidak ditemukan")
            require(!entry.isDirectory && entry.size in 112..(128L * 1024L * 1024L)) { "Ukuran DEX tidak didukung" }
            zip.getInputStream(entry).use { input -> dexFile.outputStream().use { input.copyTo(it) } }
        }
        val dex = DexFileFactory.loadDexFile(dexFile, Opcodes.getDefault())
        val sourceDir = File(workspace, "smali")
        require(sourceDir.exists() || sourceDir.mkdirs()) { "Folder Smali tidak dapat dibuat" }
        val options = BaksmaliOptions().apply {
            apiLevel = 35
            parameterRegisters = true
            localsDirective = true
            sequentialLabels = true
            debugInfo = true
            codeOffsets = false
            accessorComments = true
            implicitReferences = false
        }
        check(Baksmali.disassembleDexFile(dex, sourceDir.absolutePath, 2, options)) { "Disassembly DEX gagal" }
        return sourceDir
    }

    fun assembleSmaliDirectory(sourceDir: File, outputDex: File): File {
        require(sourceDir.isDirectory) { "Folder sumber Smali tidak ditemukan" }
        require(sourceDir.walkTopDown().any { it.isFile && it.extension.equals("smali", true) }) {
            "Tidak ada file .smali untuk dirakit"
        }
        outputDex.parentFile?.let { require(it.exists() || it.mkdirs()) { "Folder output tidak dapat dibuat" } }
        val options = SmaliOptions().apply {
            apiLevel = 35
            outputDexFile = outputDex.absolutePath
            jobs = 2
            verboseErrors = true
        }
        check(Smali.assemble(options, listOf(sourceDir.absolutePath))) {
            "Assembly Smali gagal; periksa sintaks dan pesan error"
        }
        require(outputDex.isFile && outputDex.length() >= 112L) { "Hasil assembly bukan DEX yang valid" }

        // Re-open the assembled file with dexlib2 before allowing it to replace an APK entry.
        val verifiedDex = DexFileFactory.loadDexFile(outputDex, Opcodes.getDefault())
        val classCount = verifiedDex.classes.count()
        require(classCount in 1..20000) {
            "Jumlah class DEX hasil assembly tidak valid atau melebihi batas 20.000"
        }
        return outputDex
    }
}
