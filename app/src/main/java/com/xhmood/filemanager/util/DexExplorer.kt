package com.xhmood.filemanager.util

import java.io.RandomAccessFile
import java.io.File
import java.util.zip.ZipFile

data class DexMethodInfo(val name: String, val descriptor: String, val accessFlags: Int)
data class DexClassInfo(val descriptor: String, val accessFlags: Int, val methods: List<DexMethodInfo>)

object DexExplorer {
    fun readApk(path: String, maxClasses: Int = 20000): List<DexClassInfo> {
        val result = mutableListOf<DexClassInfo>()
        ZipFile(path).use { zip ->
            val dexEntries = zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.matches(Regex("classes[0-9]*\\.dex")) }
                .sortedBy { if (it.name == "classes.dex") 1 else it.name.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: 1 }
                .toList()
            require(dexEntries.isNotEmpty()) { "File APK tidak memiliki DEX" }
            dexEntries.forEach { entry ->
                require(entry.size in 112..(128L * 1024L * 1024L)) { "Ukuran DEX tidak didukung: ${entry.name}" }
                val temp = File.createTempFile("xh-dex-", ".dex")
                try {
                    zip.getInputStream(entry).use { input -> temp.outputStream().use { input.copyTo(it) } }
                    RandomAccessFile(temp, "r").use { dex ->
                        val parsed = parseDex(dex, maxClasses - result.size)
                        result.addAll(parsed)
                    }
                } finally { temp.delete() }
                if (result.size >= maxClasses) return@forEach
            }
        }
        return result
    }

    private fun parseDex(file: RandomAccessFile, limit: Int): List<DexClassInfo> {
        fun u32(offset: Long): Long { file.seek(offset); return Integer.toUnsignedLong(Integer.reverseBytes(file.readInt())) }
        fun u16(offset: Long): Int { file.seek(offset); return java.lang.Short.toUnsignedInt(java.lang.Short.reverseBytes(file.readShort())) }
        fun uleb(): Int {
            var value = 0; var shift = 0
            while (shift < 35) {
                val b = file.readUnsignedByte()
                value = value or ((b and 0x7f) shl shift)
                if (b and 0x80 == 0) return value
                shift += 7
            }
            error("ULEB128 tidak valid")
        }
        val length = file.length()
        require(length >= 112) { "Header DEX tidak lengkap" }
        file.seek(0)
        val magic = ByteArray(8); file.readFully(magic)
        require(String(magic, Charsets.US_ASCII).startsWith("dex\n")) { "Magic DEX tidak valid" }
        val stringCount = u32(56).toInt(); val stringOff = u32(60)
        val typeCount = u32(64).toInt(); val typeOff = u32(68)
        val methodCount = u32(88).toInt(); val methodOff = u32(92)
        val classCount = u32(96).toInt(); val classOff = u32(100)
        require(stringCount in 0..2_000_000 && typeCount in 0..2_000_000 && methodCount in 0..4_000_000 && classCount in 0..500_000) { "Tabel DEX di luar batas aman" }
        require(stringOff + stringCount * 4L <= length && typeOff + typeCount * 4L <= length && methodOff + methodCount * 8L <= length && classOff + classCount * 32L <= length) { "Offset tabel DEX tidak valid" }
        val strings = Array(stringCount) { index ->
            val off = u32(stringOff + index * 4L)
            require(off in 1 until length) { "Offset string tidak valid" }
            file.seek(off); uleb()
            val bytes = ArrayList<Byte>()
            while (file.filePointer < length) {
                val b = file.readByte()
                if (b.toInt() == 0) break
                bytes.add(b)
                require(bytes.size <= 1_000_000) { "String DEX terlalu panjang" }
            }
            bytes.toByteArray().toString(Charsets.UTF_8)
        }
        val types = Array(typeCount) { index ->
            val stringIndex = u32(typeOff + index * 4L).toInt()
            strings.getOrElse(stringIndex) { "<?>"} 
        }
        data class MethodId(val owner: Int, val name: String)
        val methods = Array(methodCount) { index ->
            val off = methodOff + index * 8L
            MethodId(u16(off), strings.getOrElse(u32(off + 4).toInt()) { "<?>"} )
        }
        val classes = mutableListOf<DexClassInfo>()
        for (ci in 0 until classCount.coerceAtMost(limit.coerceAtLeast(0))) {
            val base = classOff + ci * 32L
            val classIndex = u32(base).toInt()
            val flags = u32(base + 4).toInt()
            val classDataOff = u32(base + 24)
            val className = types.getOrElse(classIndex) { "<?>"} 
            val classMethods = mutableListOf<DexMethodInfo>()
            if (classDataOff > 0 && classDataOff < length) {
                file.seek(classDataOff)
                val staticFields = uleb(); val instanceFields = uleb()
                val directMethods = uleb(); val virtualMethods = uleb()
                repeat((staticFields + instanceFields).coerceAtMost(200_000)) { uleb(); uleb() }
                repeat((directMethods + virtualMethods).coerceAtMost(500_000)) {
                    val methodIndex = uleb()
                    val access = uleb()
                    uleb() // code_off
                    // method_idx_diff is delta encoded across direct and virtual method lists
                    methodIndex
                    access
                }
                // Re-read method records with cumulative indices (both lists share a running index).
                file.seek(classDataOff)
                val sf = uleb(); val inf = uleb(); val dm = uleb(); val vm = uleb()
                repeat((sf + inf).coerceAtMost(200_000)) { uleb(); uleb() }
                var methodIndex = 0
                repeat((dm + vm).coerceAtMost(500_000)) {
                    methodIndex += uleb()
                    val access = uleb()
                    uleb()
                    val id = methods.getOrNull(methodIndex)
                    if (id != null) classMethods += DexMethodInfo(id.name, className, access)
                }
            }
            classes += DexClassInfo(className, flags, classMethods)
        }
        return classes
    }
}
