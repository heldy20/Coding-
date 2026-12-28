package com.xhmood.filemanager.util

import android.util.Xml
import com.reandroid.apk.ApkModule
import com.reandroid.archive.BlockInputSource
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import com.reandroid.arsc.chunk.xml.ResXmlDocument
import java.io.StringReader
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
            if (module.hasTableBlock()) module.getTableBlock(false)
            val document = if (entryPath == "AndroidManifest.xml") {
                module.getAndroidManifest() ?: error("AndroidManifest.xml tidak ditemukan")
            } else {
                module.loadResXmlDocument(entryPath)
            }
            return document.serializeToXml()
        }
    }

    suspend fun replaceXmlEntry(apkPath: String, entryPath: String, xmlText: String): File =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(File(apkPath).isFile) { "APK sumber tidak ditemukan" }
            require(entryPath.endsWith(".xml", ignoreCase = true)) { "Entri bukan file XML" }
            require(xmlText.toByteArray(Charsets.UTF_8).size <= 4L * 1024L * 1024L) {
                "XML melebihi batas 4 MB"
            }
            val source = File(apkPath)
            val output = File(source.parentFile, source.nameWithoutExtension + "_xml_edited.apk")
            ApkModule.loadApkFile(source).use { module ->
                val isManifest = entryPath == "AndroidManifest.xml"
                if (module.hasTableBlock()) module.getTableBlock(false)
                val oldDocument = if (isManifest) {
                    module.getAndroidManifest() ?: error("AndroidManifest.xml tidak ditemukan")
                } else {
                    module.loadResXmlDocument(entryPath)
                }
                val parser = Xml.newPullParser().apply {
                    setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                    setInput(StringReader(xmlText))
                }
                if (isManifest) {
                    val replacement = AndroidManifestBlock()
                    replacement.setApkFile(module)
                    replacement.setPackageBlock(oldDocument.getPackageBlock())
                    replacement.parse(parser)
                    module.setManifest(replacement)
                } else {
                    val replacement = ResXmlDocument()
                    replacement.setApkFile(module)
                    replacement.setPackageBlock(oldDocument.getPackageBlock())
                    replacement.parse(parser)
                    module.add(BlockInputSource(entryPath, replacement))
                }

                // A changed archive must not retain stale v1 or v2/v3 signatures.
                module.setApkSignatureBlock(null)
                module.getInputSources()
                    .map { it.getAlias() }
                    .filter { alias ->
                        val upper = alias.uppercase(java.util.Locale.ROOT)
                        upper.startsWith("META-INF/") &&
                            !upper.removePrefix("META-INF/").contains('/') &&
                            (upper.endsWith(".SF") || upper.endsWith(".RSA") ||
                                upper.endsWith(".DSA") || upper.endsWith(".EC") ||
                                upper == "META-INF/MANIFEST.MF")
                    }
                    .forEach { module.removeInputSource(it) }
                module.writeApk(output)
            }
            require(output.isFile && output.length() > 0L) { "APK hasil XML tidak terbentuk" }
            output
        }

    fun inspectResourceTable(apkPath: String): ResourceTableInfo {
        require(File(apkPath).isFile) { "APK sumber tidak ditemukan" }
        ApkModule.loadApkFile(File(apkPath)).use { module ->
            val table = module.getTableBlock(false) ?: error("resources.arsc tidak ditemukan atau tidak dapat dibaca")
            var count = 0
            val iterator = table.getResources()
            while (iterator.hasNext()) {
                iterator.next()
                count++
            }
            return ResourceTableInfo(table.size(), count)
        }
    }
}
