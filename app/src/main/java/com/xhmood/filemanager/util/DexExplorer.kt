package com.xhmood.filemanager.util

import org.jf.dexlib2.DexFileFactory
import org.jf.dexlib2.Opcodes
import java.io.File
import java.util.zip.ZipFile

data class DexFieldInfo(val name: String, val type: String, val accessFlags: Int)
data class DexMethodInfo(val name: String, val descriptor: String, val accessFlags: Int, val instructions: List<String> = emptyList())
data class DexClassInfo(
    val descriptor: String,
    val accessFlags: Int,
    val methods: List<DexMethodInfo>,
    val fields: List<DexFieldInfo> = emptyList(),
    val dexEntry: String = ""
)

/** Reads class, member and string indexes from individual APK DEX entries. */
object DexExplorer {
    private fun dexEntries(path: String): List<String> =
        ZipFile(path).use { zip ->
            zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.matches(Regex("classes[0-9]*\\.dex")) }
                .map { it.name }
                .sortedWith(compareBy<String> {
                    if (it == "classes.dex") 0
                    else it.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: Int.MAX_VALUE
                }).toList()
        }

    fun readApk(path: String, maxClasses: Int = 20000): List<DexClassInfo> {
        require(maxClasses > 0) { "Batas class harus lebih besar dari nol" }
        val entries = dexEntries(path)
        require(entries.isNotEmpty()) { "File APK tidak memiliki DEX" }
        val result = mutableListOf<DexClassInfo>()
        for (entry in entries) {
            if (result.size >= maxClasses) break
            result += readDexEntry(path, entry, maxClasses - result.size)
        }
        return result
    }

    fun readDexStrings(path: String, entryName: String, maxStrings: Int = 50000): List<String> {
        require(entryName.matches(Regex("classes[0-9]*\\.dex"))) { "Nama entry DEX tidak valid" }
        val temp = File.createTempFile("xhmood-strings-", ".dex")
        try {
            ZipFile(path).use { zip ->
                val entry = zip.getEntry(entryName) ?: error("DEX tidak ditemukan: $entryName")
                require(!entry.isDirectory && entry.size in 112L..(128L * 1024L * 1024L)) { "Ukuran DEX tidak didukung" }
                zip.getInputStream(entry).use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
            }
            val dex = DexFileFactory.loadDexFile(temp, Opcodes.getDefault())
            return dex.stringReferences.asSequence().map { it.string }.distinct().take(maxStrings).toList()
        } finally {
            temp.delete()
        }
    }

    fun readMethodInstructions(
        path: String,
        entryName: String,
        classDescriptor: String,
        methodName: String,
        methodDescriptor: String,
        maxInstructions: Int = 5000
    ): List<String> {
        require(entryName.matches(Regex("classes[0-9]*\\\\.dex"))) { "Nama entry DEX tidak valid" }
        require(maxInstructions > 0) { "Batas instruksi harus lebih besar dari nol" }
        val temp = File.createTempFile("xhmood-method-", ".dex")
        try {
            ZipFile(path).use { zip ->
                val entry = zip.getEntry(entryName) ?: error("DEX tidak ditemukan: $entryName")
                require(!entry.isDirectory && entry.size in 112L..(128L * 1024L * 1024L)) { "Ukuran DEX tidak didukung" }
                zip.getInputStream(entry).use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
            }
            val dex = DexFileFactory.loadDexFile(temp, Opcodes.getDefault())
            val clazz = dex.classes.firstOrNull { it.type == classDescriptor }
                ?: error("Class tidak ditemukan: $classDescriptor")
            val method = clazz.methods.firstOrNull { candidate ->
                val parameters = candidate.parameterTypes.joinToString(separator = "") { it.toString() }
                candidate.name == methodName && "($parameters)${candidate.returnType}" == methodDescriptor
            } ?: error("Method tidak ditemukan: $methodName$methodDescriptor")
            return method.implementation?.instructions?.take(maxInstructions)?.map { instruction ->
                instruction.opcode.name + " " + instruction.toString()
            } ?: emptyList()
        } finally {
            temp.delete()
        }
    }

    fun readDexEntry(path: String, entryName: String, maxClasses: Int = 20000): List<DexClassInfo> {
        require(maxClasses > 0) { "Batas class harus lebih besar dari nol" }
        require(entryName.matches(Regex("classes[0-9]*\\.dex"))) { "Nama entry DEX tidak valid" }
        val result = mutableListOf<DexClassInfo>()
        ZipFile(path).use { zip ->
            val entry = zip.getEntry(entryName) ?: error("DEX tidak ditemukan: $entryName")
            require(!entry.isDirectory && entry.size in 112L..(128L * 1024L * 1024L)) { "Ukuran DEX tidak didukung: $entryName" }
            val temp = File.createTempFile("xhmood-dex-", ".dex")
            try {
                zip.getInputStream(entry).use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
                val dex = DexFileFactory.loadDexFile(temp, Opcodes.getDefault())
                for (clazz in dex.classes) {
                    if (result.size >= maxClasses) break
                    val fields = clazz.fields.map { field -> DexFieldInfo(field.name, field.type, field.accessFlags) }
                    // Index signatures first; decode bytecode only when a method is opened.
                    val methods = clazz.methods.map { method ->
                        val parameters = method.parameterTypes.joinToString(separator = "") { it.toString() }
                        DexMethodInfo(
                            method.name,
                            "($parameters)${method.returnType}",
                            method.accessFlags,
                            emptyList()
                        )
                    }
                    result += DexClassInfo(clazz.type, clazz.accessFlags, methods, fields, entryName)
                }
            } finally {
                temp.delete()
            }
        }
        return result
    }
}
