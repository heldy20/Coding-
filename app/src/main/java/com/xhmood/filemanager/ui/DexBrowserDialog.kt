package com.xhmood.filemanager.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.xhmood.filemanager.util.ApkArchiveEditor
import com.xhmood.filemanager.util.DexClassInfo
import com.xhmood.filemanager.util.DexExplorer
import com.xhmood.filemanager.util.DexMethodInfo
import com.xhmood.filemanager.util.DexSmaliTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

@Composable
fun DexBrowserDialog(path: String, onDismiss: () -> Unit, onModified: (File) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dexEntries by remember(path) { mutableStateOf<List<String>>(emptyList()) }
    var selectedDex by remember(path) { mutableStateOf<String?>(null) }
    var dexClasses by remember(path) { mutableStateOf<List<DexClassInfo>>(emptyList()) }
    var allClasses by remember(path) { mutableStateOf<List<DexClassInfo>>(emptyList()) }
    var dexStrings by remember(path) { mutableStateOf<List<String>>(emptyList()) }
    var showStrings by remember(path) { mutableStateOf(false) }
    var globalSearch by remember(path) { mutableStateOf(false) }
    var selectedClass by remember(path) { mutableStateOf<DexClassInfo?>(null) }
    var selectedMethod by remember(path) { mutableStateOf<DexMethodInfo?>(null) }
    var workspace by remember(path) { mutableStateOf<File?>(null) }
    var selectedFile by remember(path) { mutableStateOf<File?>(null) }
    var source by remember(path) { mutableStateOf("") }
    var query by remember(path) { mutableStateOf("") }
    var dirty by remember(path) { mutableStateOf(false) }
    var loading by remember(path) { mutableStateOf(true) }
    var busy by remember(path) { mutableStateOf(false) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var message by remember(path) { mutableStateOf<String?>(null) }

    LaunchedEffect(path) {
        runCatching {
            withContext(Dispatchers.IO) {
                ZipFile(path).use { zip ->
                    zip.entries().asSequence()
                        .filter { !it.isDirectory && it.name.matches(Regex("classes[0-9]*\\.dex")) }
                        .map { it.name }
                        .sortedWith(compareBy<String> {
                            if (it == "classes.dex") 0
                            else it.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: Int.MAX_VALUE
                        }).toList()
                }
            }.also { require(it.isNotEmpty()) { "APK tidak memiliki file DEX" } }
        }.onSuccess { dexEntries = it }
            .onFailure { error = it.message ?: "Tidak dapat membaca APK" }
        loading = false
    }

    fun openClassEditor(clazz: DexClassInfo) {
        val entry = clazz.dexEntry.ifBlank { selectedDex ?: return }
        selectedDex = entry
        selectedClass = clazz
        selectedMethod = null
        error = null
        busy = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "xhmood_smali_${File(path).nameWithoutExtension}_${entry.replace('.', '_')}")
                    if (dir.exists()) dir.deleteRecursively()
                    DexSmaliTool.disassembleApkEntry(path, entry, dir)
                    val relative = clazz.descriptor.removePrefix("L").removeSuffix(";") + ".smali"
                    val target = File(File(dir, "smali"), relative)
                    require(target.isFile) { "File Smali untuk class ${clazz.descriptor} tidak ditemukan" }
                    require(target.length() <= 2L * 1024L * 1024L) { "File Smali class melebihi batas 2 MB" }
                    Triple(dir, target, target.readText(Charsets.UTF_8))
                }
            }.onSuccess { (dir, target, text) ->
                workspace = dir
                selectedFile = target
                source = text
                dirty = false
                message = "Editor Smali membuka class ${clazz.descriptor}"
            }.onFailure { error = it.message ?: "Gagal membuka class di editor Smali" }
            busy = false
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy && !dirty) Unit else if (!busy) error = "Simpan atau buang perubahan Smali sebelum menutup editor." },
        title = { Text(selectedFile?.name ?: selectedClass?.descriptor ?: selectedDex ?: "DEX / SMALI EDITOR") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 590.dp)) {
                Text(File(path).name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                when {
                    loading -> Text("Memeriksa file DEX…")
                    error != null -> Text(error ?: "Kesalahan")
                    selectedFile != null -> {
                        TextButton(onClick = {
                            if (dirty) error = "Simpan perubahan Smali terlebih dahulu."
                            else { selectedFile = null; source = ""; selectedMethod = null }
                        }, enabled = !busy) { Text("← Kembali ke class") }
                        OutlinedTextField(
                            value = source,
                            onValueChange = { source = it; dirty = true },
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            label = { Text(if (dirty) "Smali • belum disimpan" else "Editor Smali") }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                busy = true
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) { requireNotNull(selectedFile).writeText(source, Charsets.UTF_8) }
                                    }.onSuccess { dirty = false; message = "File Smali tersimpan di ruang kerja." }
                                        .onFailure { error = it.message ?: "Gagal menyimpan Smali" }
                                    busy = false
                                }
                            }, enabled = dirty && !busy) { Text("SIMPAN SMALI") }
                            TextButton(onClick = {
                                val dir = workspace ?: return@TextButton
                                val entry = selectedDex ?: return@TextButton
                                busy = true
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            require(!dirty) { "Simpan file Smali sebelum merakit DEX." }
                                            val output = File(dir, "rebuilt.dex")
                                            DexSmaliTool.assembleSmaliDirectory(File(dir, "smali"), output)
                                            ApkArchiveEditor.replaceFileEntry(path, entry, output)
                                        }
                                    }.onSuccess {
                                        message = "DEX berhasil dirakit. APK baru: ${it.name}. APK perlu ditandatangani ulang sebelum dipasang."
                                        onModified(it)
                                    }.onFailure { error = it.message ?: "Gagal merakit DEX" }
                                    busy = false
                                }
                            }, enabled = !busy && !dirty) { Text("RAKIT DEX & APK BARU") }
                        }
                    }
                    selectedMethod != null -> {
                        TextButton(onClick = { selectedMethod = null }) { Text("← Kembali ke class") }
                        Text(".method ${selectedMethod!!.name}${selectedMethod!!.descriptor}", style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                        Text("INSTRUKSI • ${selectedMethod!!.instructions.size}", style = MaterialTheme.typography.labelMedium)
                        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                            items(selectedMethod!!.instructions) { instruction ->
                                Text(instruction, modifier = Modifier.padding(vertical = 2.dp), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                            }
                        }
                    }
                    selectedClass != null -> {
                        TextButton(onClick = { selectedClass = null; selectedMethod = null }, enabled = !busy) { Text("← Kembali ke daftar class") }
                        Text("DEX: ${selectedClass!!.dexEntry}", style = MaterialTheme.typography.labelSmall)
                        Text("FIELD • ${selectedClass!!.fields.size}", style = MaterialTheme.typography.labelMedium)
                        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                            items(selectedClass!!.fields) { field ->
                                Text(".field ${field.name}: ${field.type}", modifier = Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                            }
                            item { Text("METHOD • ${selectedClass!!.methods.size}", style = MaterialTheme.typography.labelMedium) }
                            items(selectedClass!!.methods) { method ->
                                Column(Modifier.fillMaxWidth().clickable {
                                    selectedMethod = method.copy(instructions = emptyList())
                                    busy = true
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                DexExplorer.readMethodInstructions(
                                                    path,
                                                    selectedClass!!.dexEntry,
                                                    selectedClass!!.descriptor,
                                                    method.name,
                                                    method.descriptor
                                                )
                                            }
                                        }.onSuccess { instructions ->
                                            selectedMethod = method.copy(instructions = instructions)
                                        }.onFailure { error = it.message ?: "Gagal membaca instruksi method" }
                                        busy = false
                                    }
                                }.padding(vertical = 5.dp)) {
                                    Text(".method ${method.name}${method.descriptor}", style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                    Text("${method.instructions.size} instruksi", style = MaterialTheme.typography.labelSmall)
                                }
                                HorizontalDivider()
                            }
                        }
                        Button(onClick = { openClassEditor(selectedClass!!) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text("BUKA EDITOR SMALI")
                        }
                    }
                    selectedDex == null -> {
                        Text("DAFTAR DEX • ${dexEntries.size} file", style = MaterialTheme.typography.labelMedium)
                        LazyColumn(Modifier.weight(1f, fill = false)) {
                            items(dexEntries, key = { it }) { entry ->
                                TextButton(onClick = {
                                    selectedDex = entry
                                    busy = true
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                DexExplorer.readDexEntry(path, entry).map { it.copy(dexEntry = entry) } to
                                                    DexExplorer.readDexStrings(path, entry)
                                            }
                                        }.onSuccess { (classes, strings) ->
                                            dexClasses = classes
                                            dexStrings = strings
                                            showStrings = false
                                            globalSearch = false
                                            message = "${classes.size} class dan ${strings.size} string ditemukan di $entry"
                                        }.onFailure {
                                            error = it.message ?: "Gagal membaca DEX"
                                            selectedDex = null
                                        }
                                        busy = false
                                    }
                                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(entry) }
                            }
                        }
                    }
                    else -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                selectedDex = null
                                dexClasses = emptyList()
                                selectedClass = null
                                selectedMethod = null
                                globalSearch = false
                                showStrings = false
                                query = ""
                                error = null
                            }, enabled = !busy) { Text("← SEMUA DEX") }
                            Text("${dexEntries.indexOf(selectedDex) + 1}/${dexEntries.size} • $selectedDex", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it; globalSearch = false },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Cari class / method / field") }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = {
                                if (query.isBlank()) { error = "Masukkan kata pencarian terlebih dahulu."; return@TextButton }
                                busy = true
                                scope.launch {
                                    runCatching { withContext(Dispatchers.IO) { DexExplorer.readApk(path) } }
                                        .onSuccess { allClasses = it; globalSearch = true; message = "Pencarian mencakup semua DEX." }
                                        .onFailure { error = it.message ?: "Pencarian lintas DEX gagal" }
                                    busy = false
                                }
                            }, enabled = !busy) { Text("CARI SEMUA DEX") }
                            TextButton(onClick = { showStrings = !showStrings; globalSearch = false }, enabled = !busy) {
                                Text(if (showStrings) "SEMBUNYIKAN STRING" else "LIHAT STRING (${dexStrings.size})")
                            }
                        }
                        if (globalSearch) {
                            val matches = allClasses.filter { clazz ->
                                clazz.descriptor.contains(query, true) ||
                                    clazz.methods.any { it.name.contains(query, true) || it.descriptor.contains(query, true) } ||
                                    clazz.fields.any { it.name.contains(query, true) || it.type.contains(query, true) }
                            }
                            Text("HASIL LINTAS DEX • ${matches.size} class cocok", style = MaterialTheme.typography.labelMedium)
                            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                                items(matches, key = { "${it.dexEntry}:${it.descriptor}" }) { clazz ->
                                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                        Text(clazz.descriptor, modifier = Modifier.fillMaxWidth().clickable {
                                            selectedDex = clazz.dexEntry
                                            selectedClass = clazz
                                            selectedMethod = null
                                            error = null
                                        }, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                        Text("${clazz.dexEntry} • ${clazz.methods.size} method • ${clazz.fields.size} field", style = MaterialTheme.typography.labelSmall)
                                        Button(onClick = { error = null; openClassEditor(clazz) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                                            Text("BUKA EDITOR SMALI")
                                        }
                                    }
                                    HorizontalDivider()
                                }
                            }
                        } else if (showStrings) {
                            Text("STRING DI ${selectedDex} • ${dexStrings.size}", style = MaterialTheme.typography.labelMedium)
                            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                                items(dexStrings.filter { query.isBlank() || it.contains(query, true) }) { value ->
                                    Text(value, modifier = Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                    HorizontalDivider()
                                }
                            }
                        } else {
                            Text("CLASS • ${dexClasses.size}", style = MaterialTheme.typography.labelMedium)
                            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                                items(dexClasses.filter { it.descriptor.contains(query, true) }, key = { it.descriptor }) { clazz ->
                                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                        Text(clazz.descriptor, modifier = Modifier.fillMaxWidth().clickable {
                                            selectedClass = clazz
                                            selectedMethod = null
                                            error = null
                                        }, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                        Text("${clazz.fields.size} field • ${clazz.methods.size} method", style = MaterialTheme.typography.labelSmall)
                                        Button(onClick = { error = null; openClassEditor(clazz) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                                            Text("BUKA EDITOR SMALI")
                                        }
                                    }
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
                if (busy) Text("Memproses DEX…", style = MaterialTheme.typography.labelSmall)
                message?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
                error?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (dirty) error = "Simpan atau buang perubahan Smali sebelum menutup."
                else onDismiss()
            }, enabled = !busy) { Text("TUTUP") }
        }
    )
}
