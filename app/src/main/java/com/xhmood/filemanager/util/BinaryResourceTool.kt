package com.xhmood.filemanager.util

import com.reandroid.apk.ApkModule
import java.io.File

data class ResourceTableInfo(
    val packageCount: Int,
    val resourceEntryCount: Int
) {
    fun asText(): String = buildString {
        appendLine("RESOURCE TABLE (resources.arsc)")
        appendLine("Paket resource: $packageCount")
        appendLine("Entri resource: $resourceEntryCount")
        appendLine()
        append("Ini adalah hasil pembacaan tabel resource terstruktur, bukan HEX mentah.")
    }
}

/** Decodes compiled Android XML and inspects the structured resource table. */
object BinaryResourceTool {
    fun decodeXml(apkPath: String, entryPath: String): String {
        require(File(apkPath).isFile) { "APK sumber tidak ditemukan" }
        require(entryPath.endsWith(".xml", ignoreCase = true)) { "Entri bukan file XML" }
        ApkModule.loadApkFile(File(apkPath)).use { module ->
            val document = if (entryPath == "AndroidManifest.xml") {
                module.androidManifest ?: error("AndroidManifest.xml tidak ditemukan")
            } else {
                module.loadResXmlDocument(entryPath)
            }
            return document.serializeToXml()
        }
    }

    fun inspectResourceTable(apkPath: String): ResourceTableInfo {
        require(File(apkPath).isFile) { "APK sumber tidak ditemukan" }
        ApkModule.loadApkFile(File(apkPath)).use { module ->
            val table = module.tableBlock ?: error("resources.arsc tidak ditemukan atau tidak dapat dibaca")
            var count = 0
            val iterator = table.resources
            while (iterator.hasNext()) {
                iterator.next()
                count++
            }
            return ResourceTableInfo(table.size(), count)
        }
    }
}
