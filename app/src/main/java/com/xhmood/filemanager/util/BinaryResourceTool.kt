package com.xhmood.filemanager.util

import android.util.Xml
import com.reandroid.apk.ApkModule
import com.reandroid.archive.BlockInputSource
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import com.reandroid.arsc.chunk.xml.ResXmlDocument
import com.reandroid.graphics.AndroidColor
import com.reandroid.arsc.value.ValueType
import com.reandroid.arsc.value.ResValueMap
import com.reandroid.arsc.value.AttributeDataFormat
import com.reandroid.arsc.value.AttributeType
import com.reandroid.arsc.value.DataType
import com.reandroid.arsc.value.attribute.AttributeBag
import com.reandroid.arsc.coder.ValueCoder
import java.io.StringReader
import java.io.File

data class ResourceTableInfo(
    val packageCount: Int,
    val resourceEntryCount: Int,
    val entries: List<String>
) {
    fun asText(): String = buildString {
        appendLine("RESOURCE TABLE (resources.arsc)")
        appendLine("Paket resource: $packageCount")
        appendLine("Entri resource: $resourceEntryCount")
        appendLine("Daftar nama / ID resource (maksimal 500):")
        appendLine()
        entries.forEach { appendLine(it) }
        if (resourceEntryCount > entries.size) {
            appendLine("... ${resourceEntryCount - entries.size} entri lainnya tidak ditampilkan.")
        }
    }
}

data class EditableResourceItem(
    val packageName: String,
    val type: String,
    val name: String,
    val resourceId: String,
    val qualifiers: String,
    val value: String
)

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
            val decodedCheck = decodeXml(output.absolutePath, entryPath)
            require(decodedCheck.isNotBlank()) { "XML hasil rebuild tidak dapat diverifikasi" }
            output
        }

    fun listEditableResources(apkPath: String, limit: Int = 1000): List<EditableResourceItem> {
        require(File(apkPath).isFile) { "APK sumber tidak ditemukan" }
        require(limit in 1..10000) { "Batas daftar resource tidak valid" }
        ApkModule.loadApkFile(File(apkPath)).use { module ->
            val table = module.getTableBlock(false) ?: error("resources.arsc tidak ditemukan")
            val result = mutableListOf<EditableResourceItem>()
            val iterator = table.getResources()
            while (iterator.hasNext() && result.size < limit) {
                val resource = iterator.next()
                val type = resource.getType() ?: continue
                if (type !in setOf("string", "bool", "integer", "color", "float", "dimen", "fraction", "id", "array", "plurals", "style", "attr")) continue
                val name = resource.getName() ?: continue
                val configIterator = resource.iterator()
                while (configIterator.hasNext() && result.size < limit) {
                    val entry = configIterator.next()
                    val value = if (entry.isComplex()) {
                        val maps = entry.getResValueMapArray() ?: continue
                        val lines = mutableListOf<String>()
                        val attributeBag = if (type == "attr") AttributeBag.create(entry) else null
                        val mapIterator = maps.iterator()
                        while (mapIterator.hasNext() && lines.size < 1000) {
                            val map = mapIterator.next()
                            val key = when (type) {
                                "array" -> map.getArrayIndex().toString()
                                "plurals" -> map.getAttributeType()?.name ?: continue
                                else -> map.decodeName(true) ?: map.getAttributeType()?.name ?: continue
                            }
                            val decoded = when {
                                type == "attr" && map.getAttributeType() == AttributeType.FORMATS ->
                                    AttributeDataFormat.toString(map.getAttributeTypeFormats()) ?: ""
                                type == "attr" && attributeBag != null ->
                                    attributeBag.decodeAttributeValue(map.getData()) ?: map.decodeValue() ?: ""
                                else -> map.decodeValue() ?: ""
                            }
                            lines += "$key=$decoded"
                        }
                        lines.joinToString("\n")
                    } else when (type) {
                        "string" -> entry.getValueAsString() ?: ""
                        "bool" -> entry.getValueAsBoolean()?.toString() ?: ""
                        "integer" -> entry.getValueAsInteger()?.toString() ?: ""
                        "color" -> entry.getValueAsColor()?.toHexString() ?: ""
                        "float" -> entry.getValueAsFloat()?.toString() ?: ""
                        "dimen", "fraction" -> entry.getResValue()?.decodeValue() ?: ""
                        "id" -> entry.getValueAsReference()?.getHexId() ?: continue
                        else -> ""
                    }
                    val qualifiers = entry.getResConfig()?.getQualifiers() ?: ""
                    result += EditableResourceItem(resource.getPackageName(), type, name, resource.getHexId(), qualifiers, value)
                }
            }
            return result
        }
    }

    suspend fun updateEditableResource(
        apkPath: String,
        packageName: String,
        resourceType: String,
        resourceName: String,
        qualifiers: String,
        value: String
    ): File = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(File(apkPath).isFile) { "APK sumber tidak ditemukan" }
        require(packageName.isNotBlank() && resourceName.isNotBlank()) { "Identitas resource tidak lengkap" }
        require(value.toByteArray(Charsets.UTF_8).size <= 1024L * 1024L) { "Nilai resource melebihi 1 MB" }
        val source = File(apkPath)
        val output = File(source.parentFile, source.nameWithoutExtension + "_resources_edited.apk")
        ApkModule.loadApkFile(source).use { module ->
            val table = module.getTableBlock(false) ?: error("resources.arsc tidak ditemukan")
            val resource = table.getResource(packageName, resourceType, resourceName)
                ?: error("Resource tidak ditemukan")
            val entry = resource.get(qualifiers) ?: error("Konfigurasi resource tidak ditemukan: " + qualifiers)
            when (resource.getType()) {
                "string" -> entry.setValueAsString(value)
                "bool" -> {
                    require(value == "true" || value == "false") { "Nilai boolean harus true atau false" }
                    entry.setValueAsBoolean(value.toBooleanStrict())
                }
                "integer" -> {
                    val parsed = value.toIntOrNull() ?: error("Nilai integer tidak valid")
                    entry.setValueAsRaw(ValueType.DEC, parsed)
                }
                "color" -> {
                    val parsed = runCatching { AndroidColor.parseHex(value) }
                        .getOrElse { error("Warna harus menggunakan format hex seperti #RRGGBB atau #AARRGGBB") }
                    entry.setValueAsColor(parsed)
                }
                "float" -> {
                    val parsed = value.toFloatOrNull() ?: error("Nilai float tidak valid")
                    require(parsed.isFinite()) { "Nilai float harus berupa angka terbatas" }
                    entry.setValueAsRaw(ValueType.FLOAT, java.lang.Float.floatToRawIntBits(parsed))
                }
                "dimen" -> {
                    val encoded = ValueCoder.encode(value, ValueType.DIMENSION)
                        ?: error("Dimension tidak valid. Contoh: 16dp, 12sp, atau 8px")
                    require(!encoded.isError) { encoded.error ?: "Dimension tidak valid" }
                    entry.setValueAsRaw(encoded.valueType, encoded.value)
                }
                "fraction" -> {
                    val encoded = ValueCoder.encode(value, ValueType.FRACTION)
                        ?: error("Fraction tidak valid. Contoh: 50% atau 75%p")
                    require(!encoded.isError) { encoded.error ?: "Fraction tidak valid" }
                    entry.setValueAsRaw(encoded.valueType, encoded.value)
                }
                "array", "plurals", "style", "attr" -> {
                    require(entry.isComplex()) { "Resource kompleks tidak valid" }
                    val maps = entry.getResValueMapArray() ?: error("Isi resource kompleks tidak ditemukan")
                    val supplied = value.lineSequence().filter { it.isNotBlank() }.associate { line ->
                        val separator = line.indexOf('=')
                        require(separator > 0) { "Setiap baris harus memakai format kunci=nilai" }
                        line.substring(0, separator).trim() to line.substring(separator + 1)
                    }
                    require(supplied.isNotEmpty()) { "Isi resource tidak boleh kosong" }
                    val existing = mutableSetOf<String>()
                    val mapIterator = maps.iterator()
                    while (mapIterator.hasNext()) {
                        val map = mapIterator.next()
                        val key = when (resource.getType()) {
                            "array" -> map.getArrayIndex().toString()
                            "plurals" -> map.getAttributeType()?.name
                            else -> map.decodeName(true) ?: map.getAttributeType()?.name
                        } ?: continue
                        existing += key
                        val replacement = supplied[key] ?: continue
                        if (resource.getType() == "attr" && map.getAttributeType() == AttributeType.FORMATS) {
                            val formats = AttributeDataFormat.parseValueTypes(replacement)
                                ?: error("Format attr tidak valid. Gunakan string|integer|bool|reference|color|float|dimension|fraction|any")
                            val encoded = ValueCoder.encode(AttributeDataFormat.sum(formats).toString(), DataType.DEC)
                                ?: error("Format attr tidak dapat dienkode")
                            require(!encoded.isError) { encoded.getError() ?: "Format attr tidak valid" }
                            map.setValue(encoded)
                        } else {
                            val encoded = if (resource.getType() == "attr") {
                                val attributeBag = AttributeBag.create(entry)
                                    ?: error("Definisi format attribute tidak ditemukan")
                                attributeBag.encode(replacement)
                            } else {
                                ValueCoder.encode(replacement)
                            } ?: error("Nilai tidak valid untuk $key")
                            require(!encoded.isError) { encoded.getError() ?: "Nilai tidak valid untuk $key" }
                            map.setValue(encoded)
                        }
                    }
                    require(supplied.keys.all { it in existing }) { "Kunci baru tidak didukung; hanya nilai elemen yang sudah ada dapat diedit" }
                    require(existing.all { it in supplied }) { "Semua elemen harus tetap disertakan; ubah nilainya tanpa menghapus baris" }
                }
                "id" -> {
                    val raw = value.trim().removePrefix("@").removePrefix("0x").removePrefix("0X")
                    val parsed = raw.toLongOrNull(16) ?: error("ID referensi harus hexadecimal")
                    require(parsed in 1..0xffffffffL) { "ID referensi di luar rentang" }
                    entry.setValueAsReference(parsed.toInt())
                }
                else -> error("Tipe resource ini belum didukung editor")
            }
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
        require(output.isFile && output.length() > 0L) { "APK hasil resource tidak terbentuk" }
        val verifiedValue = ApkModule.loadApkFile(output).use { checkModule ->
            val checkTable = checkModule.getTableBlock(false) ?: error("Tabel resource hasil tidak ditemukan")
            val checkResource = checkTable.getResource(packageName, resourceType, resourceName)
                ?: error("Resource hasil tidak ditemukan")
            val checkEntry = checkResource.get(qualifiers) ?: error("Konfigurasi resource hasil tidak ditemukan")
            when (checkResource.getType()) {
                "string" -> checkEntry.getValueAsString() ?: ""
                "bool" -> checkEntry.getValueAsBoolean()?.toString() ?: ""
                "integer" -> checkEntry.getValueAsInteger()?.toString() ?: ""
                "color" -> checkEntry.getValueAsColor()?.toHexString() ?: ""
                "float" -> checkEntry.getValueAsFloat()?.toString() ?: ""
                "dimen", "fraction" -> checkEntry.getResValue()?.decodeValue() ?: ""
                "array", "plurals", "style", "attr" -> {
                    val maps = checkEntry.getResValueMapArray() ?: error("Isi resource kompleks hasil tidak ditemukan")
                    val attributeBag = if (resourceType == "attr") AttributeBag.create(checkEntry) else null
                    val lines = mutableListOf<String>()
                    val mapIterator = maps.iterator()
                    while (mapIterator.hasNext()) {
                        val map = mapIterator.next()
                        val key = when (resourceType) {
                            "array" -> map.getArrayIndex().toString()
                            "plurals" -> map.getAttributeType()?.name ?: continue
                            else -> map.decodeName(true) ?: map.getAttributeType()?.name ?: continue
                        }
                        val decoded = when {
                            resourceType == "attr" && map.getAttributeType() == AttributeType.FORMATS ->
                                AttributeDataFormat.toString(map.getAttributeTypeFormats()) ?: ""
                            resourceType == "attr" && attributeBag != null ->
                                attributeBag.decodeAttributeValue(map.getData()) ?: map.decodeValue() ?: ""
                            else -> map.decodeValue() ?: ""
                        }
                        lines += "$key=$decoded"
                    }
                    lines.joinToString("\n")
                }
                "id" -> checkEntry.getValueAsReference()?.getHexId() ?: ""
                else -> ""
            }
        }
        val expectedValue = when (resourceType) {
            "float" -> value.toFloatOrNull()?.toString() ?: error("Nilai float tidak valid")
            "dimen" -> {
                val encoded = ValueCoder.encode(value, ValueType.DIMENSION)
                    ?: error("Dimension tidak valid")
                require(!encoded.isError) { encoded.error ?: "Dimension tidak valid" }
                ValueCoder.decode(encoded.valueType, encoded.value)
            }
            "fraction" -> {
                val encoded = ValueCoder.encode(value, ValueType.FRACTION)
                    ?: error("Fraction tidak valid")
                require(!encoded.isError) { encoded.error ?: "Fraction tidak valid" }
                ValueCoder.decode(encoded.valueType, encoded.value)
            }
            "id" -> {
                val raw = value.trim().removePrefix("@").removePrefix("0x").removePrefix("0X")
                val parsed = raw.toLongOrNull(16) ?: error("ID referensi tidak valid")
                "0x" + java.lang.Long.toHexString(parsed).padStart(8, '0')
            }
            else -> value
        }
        require(verifiedValue == expectedValue) { "Nilai resource hasil rebuild tidak cocok dengan perubahan" }
        output
    }

    fun inspectResourceTable(apkPath: String): ResourceTableInfo {
        require(File(apkPath).isFile) { "APK sumber tidak ditemukan" }
        ApkModule.loadApkFile(File(apkPath)).use { module ->
            val table = module.getTableBlock(false) ?: error("resources.arsc tidak ditemukan atau tidak dapat dibaca")
            var count = 0
            val rows = mutableListOf<String>()
            val iterator = table.getResources()
            while (iterator.hasNext()) {
                val resource = iterator.next()
                count++
                if (rows.size < 500) {
                    val strings = mutableListOf<String>()
                    val values = resource.getStringValues()
                    while (values.hasNext() && strings.size < 3) {
                        strings += values.next()
                    }
                    val label = resource.getPackageName() + ":" +
                        (resource.getType() ?: "unknown") + "/" +
                        (resource.getName() ?: "(unnamed)")
                    val valueText = if (strings.isEmpty()) "" else " = " + strings.joinToString(" | ")
                    rows += resource.getHexId() + "  " + label + valueText
                }
            }
            return ResourceTableInfo(table.size(), count, rows)
        }
    }
}
