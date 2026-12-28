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
import java.util.zip.ZipFile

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
    private fun createUniqueOutput(source: File, suffix: String): File {
        val parent = source.parentFile ?: error("Folder sumber tidak tersedia")
        val base = source.nameWithoutExtension + suffix
        var candidate = File(parent, "$base.apk")
        var index = 2
        while (candidate.exists()) {
            candidate = File(parent, "${base}_$index.apk")
            index++
        }
        return candidate
    }

    /** Rejects malformed or incomplete XML before either plain or compiled XML is replaced. */
    private fun validateXmlText(xmlText: String) {
        val parser = Xml.newPullParser().apply {
            setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(StringReader(xmlText))
        }
        var rootSeen = false
        while (true) {
            when (parser.next()) {
                org.xmlpull.v1.XmlPullParser.START_TAG -> rootSeen = true
                org.xmlpull.v1.XmlPullParser.END_DOCUMENT -> break
            }
        }
        require(rootSeen) { "Dokumen XML tidak memiliki elemen akar" }
    }

    /** Returns UTF-8 text for ordinary XML entries; compiled Android XML is binary. */
    private fun readPlainXml(apkPath: String, entryPath: String): String? {
        ZipFile(apkPath).use { zip ->
            val entry = zip.getEntry(entryPath) ?: error("Entri XML tidak ditemukan")
            require(!entry.isDirectory) { "Entri XML adalah folder" }
            if (entry.size > 4L * 1024L * 1024L) return null
            val bytes = zip.getInputStream(entry).use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > 4 * 1024 * 1024) return null
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            if (bytes.isEmpty()) return null
            var offset = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
            while (offset < bytes.size && bytes[offset].toInt().toChar().isWhitespace()) offset++
            if (offset >= bytes.size || bytes[offset].toInt().toChar() != '<') return null
            return bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        }
    }
    fun decodeXml(apkPath: String, entryPath: String): String {
        require(File(apkPath).isFile) { "APK sumber tidak ditemukan" }
        require(entryPath.endsWith(".xml", ignoreCase = true)) { "Entri bukan file XML" }
        readPlainXml(apkPath, entryPath)?.let { return it }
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
            validateXmlText(xmlText)
            val source = File(apkPath)
            if (readPlainXml(apkPath, entryPath) != null) {
                return@withContext ApkArchiveEditor.replaceTextEntry(
                    apkPath, entryPath, xmlText, maxBytes = 4L * 1024L * 1024L
                )
            }
            val output = createUniqueOutput(source, "_xml_edited")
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
            // Re-parse the serialized result too; non-empty output alone does not prove
            // that the rebuilt binary XML is structurally readable.
            validateXmlText(decodedCheck)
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
        val output = createUniqueOutput(source, "_resources_edited")
        var expectedArrayItemCount: Int? = null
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
                    val type = resource.getType()
                    val lines = value.lineSequence().map { it.trimEnd() }.filter { it.isNotBlank() }.toList()
                    require(lines.isNotEmpty()) { "Isi resource tidak boleh kosong" }

                    if (type == "array" || type == "plurals") {
                        val updates = mutableMapOf<String, String>()
                        val additions = mutableListOf<Pair<String, String>>()
                        val removals = mutableSetOf<String>()
                        lines.forEach { line ->
                            when {
                                line.startsWith("-") -> {
                                    val key = line.substring(1).trim()
                                    require(key.isNotBlank()) { "Format hapus: -kunci" }
                                    require(removals.add(key)) { "Kunci hapus duplikat: $key" }
                                }
                                type == "array" && line.startsWith("+") -> {
                                    require(line.length > 1) { "Format tambah array: +nilai" }
                                    additions += ("" to line.substring(1).trimStart())
                                }
                                type == "plurals" && line.startsWith("+") -> {
                                    val separator = line.indexOf('=')
                                    require(separator > 1) { "Format tambah plurals: +other=nilai" }
                                    additions += line.substring(1, separator).trim() to line.substring(separator + 1)
                                }
                                else -> {
                                    val separator = line.indexOf('=')
                                    require(separator > 0) { "Gunakan kunci=nilai, -kunci, atau format tambah +" }
                                    val key = line.substring(0, separator).trim()
                                    require(key.isNotBlank() && !updates.containsKey(key)) { "Kunci kosong atau duplikat: $key" }
                                    updates[key] = line.substring(separator + 1)
                                }
                            }
                        }
                        require(removals.intersect(updates.keys).isEmpty()) { "Kunci yang sama tidak boleh diubah dan dihapus" }
                        val existingByKey = linkedMapOf<String, ResValueMap>()
                        val iterator = maps.iterator()
                        while (iterator.hasNext()) {
                            val map = iterator.next()
                            val key = if (type == "array") map.getArrayIndex().toString()
                                else map.getAttributeType()?.name ?: continue
                            require(!existingByKey.containsKey(key)) { "Kunci resource duplikat: $key" }
                            existingByKey[key] = map
                        }
                        require(removals.all { existingByKey.containsKey(it) }) { "Kunci yang akan dihapus tidak ditemukan" }
                        require(updates.keys.all { existingByKey.containsKey(it) }) { "Kunci edit tidak ditemukan" }
                        if (type == "array") {
                            expectedArrayItemCount = maps.size() - removals.size + additions.size
                            require(expectedArrayItemCount!! >= 0) { "Jumlah elemen array tidak valid" }
                        }
                        additions.forEach { (key, _) ->
                            if (type == "plurals") {
                                val attributeType = runCatching { AttributeType.valueOf(key.uppercase(java.util.Locale.ROOT)) }
                                    .getOrNull() ?: error("Jenis plurals tidak valid: $key")
                                require(attributeType.isPlural()) { "Kunci bukan kategori plurals: $key" }
                                require(existingByKey.keys.none { it.equals(attributeType.name, true) } &&
                                    additions.count { it.first.equals(key, true) } == 1) {
                                    "Kategori plurals sudah ada atau duplikat: $key"
                                }
                            }
                        }
                        removals.forEach { key -> maps.remove(existingByKey.getValue(key)) }
                        if (type == "array") {
                            for (index in 0 until maps.size()) {
                                maps.get(index)?.setArrayIndex(index)
                            }
                        }
                        updates.forEach { (key, replacement) ->
                            val encoded = ValueCoder.encode(replacement) ?: error("Nilai tidak valid untuk $key")
                            require(!encoded.isError) { encoded.error ?: "Nilai tidak valid untuk $key" }
                            existingByKey.getValue(key).setValue(encoded)
                        }
                        additions.forEach { (key, replacement) ->
                            val map = maps.createNext()
                            if (type == "array") {
                                val nextIndex = (0 until maps.size() - 1).mapNotNull { maps.get(it)?.getArrayIndex()?.takeIf { index -> index >= 0 } }.maxOrNull()?.plus(1) ?: 0
                                map.setArrayIndex(nextIndex)
                            } else {
                                val attributeType = AttributeType.valueOf(key.uppercase(java.util.Locale.ROOT))
                                map.setAttributeType(attributeType)
                            }
                            val encoded = ValueCoder.encode(replacement) ?: error("Nilai baru tidak valid")
                            require(!encoded.isError) { encoded.error ?: "Nilai baru tidak valid" }
                            map.setValue(encoded)
                        }
                        if (type == "array") maps.sort()
                    } else {
                        val updates = linkedMapOf<String, String>()
                        val additions = linkedMapOf<String, String>()
                        val removals = linkedSetOf<String>()
                        lines.forEach { line ->
                            when {
                                line.startsWith("-") -> {
                                    val key = line.substring(1).trim()
                                    require(key.isNotBlank() && removals.add(key)) { "Kunci hapus kosong atau duplikat" }
                                }
                                line.startsWith("+") -> {
                                    val separator = line.indexOf('=')
                                    require(separator > 1) { "Format tambah: +nama=nilai" }
                                    val key = line.substring(1, separator).trim()
                                    require(key.isNotBlank() && !additions.containsKey(key)) { "Nama baru kosong atau duplikat" }
                                    additions[key] = line.substring(separator + 1)
                                }
                                else -> {
                                    val separator = line.indexOf('=')
                                    require(separator > 0) { "Gunakan nama=nilai, +nama=nilai, atau -nama" }
                                    val key = line.substring(0, separator).trim()
                                    require(key.isNotBlank() && !updates.containsKey(key)) { "Kunci kosong atau duplikat" }
                                    updates[key] = line.substring(separator + 1)
                                }
                            }
                        }
                        require(removals.intersect(updates.keys + additions.keys).isEmpty()) {
                            "Kunci yang sama tidak boleh diubah, ditambah, dan dihapus"
                        }
                        val existingByKey = linkedMapOf<String, ResValueMap>()
                        val mapIterator = maps.iterator()
                        while (mapIterator.hasNext()) {
                            val map = mapIterator.next()
                            val key = map.decodeName(true) ?: map.getAttributeType()?.name ?: continue
                            require(!existingByKey.containsKey(key)) { "Kunci resource duplikat: $key" }
                            existingByKey[key] = map
                        }
                        require(removals.all { existingByKey.containsKey(it) }) { "Kunci yang akan dihapus tidak ditemukan" }
                        require(updates.keys.all { existingByKey.containsKey(it) }) { "Kunci edit tidak ditemukan" }
                        require(additions.keys.none { newKey -> existingByKey.keys.any { it.equals(newKey, true) } }) {
                            "Nama resource yang ditambahkan sudah ada"
                        }
                        if (type == "attr") {
                            require(removals.none { existingByKey[it]?.getAttributeType() == AttributeType.FORMATS }) {
                                "Format attr wajib dipertahankan"
                            }
                            require(additions.isEmpty() || AttributeBag.create(entry)?.isEnumOrFlag() == true) {
                                "Penambahan pilihan hanya didukung untuk attr enum/flag"
                            }
                        }
                        removals.forEach { key -> maps.remove(existingByKey.getValue(key)) }
                        updates.forEach { (key, replacement) ->
                            val map = existingByKey.getValue(key)
                            if (type == "attr" && map.getAttributeType() == AttributeType.FORMATS) {
                                val formats = AttributeDataFormat.parseValueTypes(replacement)
                                    ?: error("Format attr tidak valid. Gunakan string|integer|bool|reference|color|float|dimension|fraction|any")
                                val encoded = ValueCoder.encode(AttributeDataFormat.sum(formats).toString(), DataType.DEC)
                                    ?: error("Format attr tidak dapat dienkode")
                                require(!encoded.isError) { encoded.error ?: "Format attr tidak valid" }
                                map.setValue(encoded)
                            } else if (type == "attr") {
                                val attributeBag = AttributeBag.create(entry)
                                    ?: error("Definisi format attribute tidak ditemukan")
                                val encoded = attributeBag.encode(replacement)
                                require(!encoded.isError) { encoded.error ?: "Nilai attr tidak valid" }
                                map.setValue(encoded)
                            } else {
                                val encoded = map.encodeStyle(true, key, replacement)
                                require(!encoded.isError) { encoded.error ?: "Nilai style tidak valid untuk $key" }
                                map.setValue(encoded)
                            }
                        }
                        additions.forEach { (key, replacement) ->
                            val map = maps.createNext()
                            if (type == "style") {
                                val encoded = map.encodeStyle(true, key, replacement)
                                require(!encoded.isError) { encoded.error ?: "Entri style baru tidak valid: $key" }
                                map.setValue(encoded)
                            } else {
                                map.encodeAttrName(key)
                                    ?: error("Nama enum/flag tidak dikenali sebagai resource attr: $key")
                                val numeric = replacement.trim().toLongOrNull()
                                    ?: error("Nilai enum/flag baru harus berupa integer desimal")
                                require(numeric in 0..0xffffffffL) { "Nilai enum/flag di luar rentang" }
                                val encoded = ValueCoder.encode(numeric.toString(), DataType.DEC)
                                    ?: error("Nilai enum/flag tidak dapat dienkode")
                                require(!encoded.isError) { encoded.error ?: "Nilai enum/flag tidak valid" }
                                map.setValue(encoded)
                            }
                        }
                    }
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
        if (resourceType in setOf("array", "plurals", "style", "attr")) {
            require(verifiedValue.isNotBlank()) { "Resource kompleks hasil rebuild kosong atau tidak dapat dibaca" }
            val keys = verifiedValue.lineSequence().mapNotNull { line ->
                val separator = line.indexOf('=')
                if (separator <= 0) null else line.substring(0, separator)
            }.toList()
            require(keys.size == keys.toSet().size) { "Resource hasil rebuild memiliki kunci duplikat" }
            val requestedKeys = value.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
                if (line.startsWith("-")) null else {
                    val normalized = if (line.startsWith("+")) line.substring(1) else line
                    val separator = normalized.indexOf('=')
                    if (separator <= 0) null else normalized.substring(0, separator).trim()
                }
            }.toSet()
            if (resourceType == "array") {
                val expectedCount = expectedArrayItemCount
                    ?: error("Jumlah elemen array yang diharapkan tidak tersedia")
                require(keys.size == expectedCount) {
                    "Jumlah elemen array hasil rebuild tidak sesuai: diharapkan $expectedCount, ditemukan ${keys.size}"
                }
                val indices = keys.mapNotNull { it.toIntOrNull() }.sorted()
                require(indices.size == expectedCount && indices == (0 until expectedCount).toList()) {
                    "Indeks array hasil rebuild tidak berurutan atau tidak lengkap"
                }
            } else {
                require(requestedKeys.all { requested -> keys.any { it.equals(requested, true) } }) {
                    "Sebagian entri yang diminta tidak ditemukan pada hasil rebuild"
                }
                val removedKeys = value.lineSequence().filter { it.startsWith("-") }
                    .map { it.substring(1).trim() }.toSet()
                require(removedKeys.none { removed -> keys.any { it.equals(removed, true) } }) {
                    "Entri yang diminta dihapus masih ada pada hasil rebuild"
                }
            }
        } else {
            require(verifiedValue == expectedValue) { "Nilai resource hasil rebuild tidak cocok dengan perubahan" }
        }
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
