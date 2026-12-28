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
import com.xhmood.filemanager.util.DexSmaliTool
import com.xhmood.filemanager.util.DexExplorer
import com.xhmood.filemanager.util.DexClassInfo
import com.xhmood.filemanager.util.DexMethodInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun DexBrowserDialog(path: String, onDismiss: () -> Unit, onModified: (File) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dexEntries by remember(path) { mutableStateOf<List<String>>(emptyList()) }
    var selectedDex by remember(path) { mutableStateOf<String?>(null) }
    var workspace by remember(path) { mutableStateOf<File?>(null) }
    var smaliFiles by remember(path) { mutableStateOf<List<File>>(emptyList()) }
    var dexClasses by remember(path) { mutableStateOf<List<DexClassInfo>>(emptyList()) }
    var selectedClass by remember(path) { mutableStateOf<DexClassInfo?>(null) }
    var selectedMethod by remember(path) { mutableStateOf<DexMethodInfo?>(null) }
    var selectedFile by remember(path) { mutableStateOf<File?>(null) }
    var source by remember(path) { mutableStateOf("") }
    var dirty by remember(path) { mutableStateOf(false) }
    var query by remember(path) { mutableStateOf("") }
    var loading by remember(path) { mutableStateOf(true) }
    var busy by remember(path) { mutableStateOf(false) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var message by remember(path) { mutableStateOf<String?>(null) }
    var showStructure by remember(path) { mutableStateOf(true) }
    var confirmDiscard by remember(path) { mutableStateOf(false) }
    var closeAfterDiscard by remember(path) { mutableStateOf(false) }

    LaunchedEffect(path) {
        runCatching {
            withContext(Dispatchers.IO) {
                java.util.zip.ZipFile(path).use { zip ->
                    val names = zip.entries().asSequence()
                        .filter { !it.isDirectory && it.name.matches(Regex("classes[0-9]*\\.dex")) }
                        .map { it.name }
                        .sortedWith(compareBy<String> { if (it == "classes.dex") 0 else it.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: Int.MAX_VALUE })
                        .toList()
                    require(names.isNotEmpty()) { "APK tidak memiliki file DEX" }
                    names
                }
            }
        }.onSuccess { dexEntries = it }
            .onFailure { error = it.message ?: "Tidak dapat membaca APK" }
        loading = false
    }


    AlertDialog(
        onDismissRequest = { if (!busy) { if (dirty) { closeAfterDiscard = true; confirmDiscard = true } else onDismiss() } },
        title = { Text(selectedFile?.name ?: selectedDex ?: "DEX / SMALI EDITOR") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 590.dp)) {
                Text(File(path).name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (selectedDex != null && workspace == null && selectedFile == null) {
                    val dexPosition = dexEntries.indexOf(selectedDex) + 1
                    Text("DEX $dexPosition dari ${dexEntries.size}", style = MaterialTheme.typography.labelSmall)
                    TextButton(
                        onClick = {
                            selectedDex = null
                            dexClasses = emptyList()
                            selectedClass = null
                            selectedMethod = null
                            query = ""
                            error = null
                            message = "Pilih DEX lain untuk dibuka."
                        },
                        enabled = !busy
                    ) { Text("GANTI DEX / LIHAT SEMUA DEX") }
                }
                when {
                    loading -> Text("Memeriksa file DEX…")
                    error != null -> Text(error ?: "Kesalahan")
                    selectedFile != null -> {
                        TextButton(onClick = {
                            if (dirty) { closeAfterDiscard = false; confirmDiscard = true }
                            else { selectedFile = null; source = ""; dirty = false }
                        }, enabled = !busy) { Text("← Kembali ke daftar Smali") }
                        TextButton(onClick = { showStructure = !showStructure }, enabled = !busy) {
                            Text(if (showStructure) "BUKA EDITOR SMALI" else "LIHAT STRUKTUR CLASS")
                        }
                        if (showStructure) {
                            val declarations = source.lineSequence().map { it.trim() }
                                .filter { line ->
                                    line.startsWith(".class ") || line.startsWith(".super ") ||
                                        line.startsWith(".implements ") || line.startsWith(".field ") ||
                                        line.startsWith(".method ")
                                }.toList()
                            Text("Deklarasi class • ${declarations.size}", style = MaterialTheme.typography.labelSmall)
                            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                                items(declarations) { declaration ->
                                    Text(declaration, modifier = Modifier.padding(vertical = 3.dp),
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                    HorizontalDivider()
                                }
                            }
                        } else {
                            OutlinedTextField(
                                value = source,
                                onValueChange = { source = it; dirty = true },
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                label = { Text(if (dirty) "Smali • belum disimpan" else "Smali source") }
                            )
                        }
                        TextButton(
                            onClick = {
                                busy = true
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            requireNotNull(selectedFile).writeText(source, Charsets.UTF_8)
                                        }
                                    }.onSuccess {
                                        dirty = false
                                        message = "File Smali disimpan di ruang kerja"
                                    }.onFailure { error = it.message ?: "Gagal menyimpan Smali" }
                                    busy = false
                                }
                            },
                            enabled = dirty && !busy
                        ) { Text("SIMPAN FILE SMALI") }
                    }
                    selectedDex == null -> {
                        Text("Pilih DEX untuk dibongkar menjadi file Smali.")
                        LazyColumn(Modifier.weight(1f, fill = false)) {
                            items(dexEntries, key = { it }) { entry ->
                                TextButton(
                                    onClick = {
                                        selectedDex = entry
                                        busy = true
                                        scope.launch {
                                            runCatching {
                                                withContext(Dispatchers.IO) {
                                                    DexExplorer.readDexEntry(path, entry)
                                                }
                                            }.onSuccess { classes ->
                                                dexClasses = classes
                                                smaliFiles = emptyList()
                                                workspace = null
                                                message = "DEX berhasil dibuka. Pilih class untuk melihat field dan method."
                                            }.onFailure {
                                                error = it.message ?: "Gagal membaca struktur DEX"
                                                selectedDex = null
                                            }
                                            busy = false
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(entry) }
                            }
                        }
                    }
                    else -> {
                        if (workspace != null && selectedFile == null && selectedClass == null) {
                            TextButton(onClick = { workspace = null; smaliFiles = emptyList() }, enabled = !busy) {
                                Text("← KEMBALI KE CLASS DEX")
                            }
                            Text("FILE SMALI • ${smaliFiles.size}", style = MaterialTheme.typography.labelMedium)
                            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                                items(smaliFiles, key = { it.relativeTo(requireNotNull(workspace)).path }) { smali ->
                                    Column(Modifier.fillMaxWidth().clickable(enabled = !busy) {
                                        busy = true
                                        scope.launch {
                                            runCatching {
                                                withContext(Dispatchers.IO) {
                                                    require(smali.length() <= 2L * 1024L * 1024L) { "File Smali melebihi batas 2 MB" }
                                                    smali.readText(Charsets.UTF_8)
                                                }
                                            }.onSuccess {
                                                selectedFile = smali
                                                source = it
                                                dirty = false
                                            }.onFailure { error = it.message ?: "Gagal membuka Smali" }
                                            busy = false
                                        }
                                    }.padding(vertical = 6.dp)) {
                                        Text(smali.relativeTo(requireNotNull(workspace)).path, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                    }
                                    HorizontalDivider()
                                }
                            }
                            TextButton(onClick = {
                                val dir = workspace ?: return@TextButton
                                val entry = selectedDex ?: return@TextButton
                                busy = true
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            val outputDex = File(dir, "rebuilt.dex")
                                            DexSmaliTool.assembleSmaliDirectory(File(dir, "smali"), outputDex)
                                            ApkArchiveEditor.replaceFileEntry(path, entry, outputDex)
                                        }
                                    }.onSuccess {
                                        message = "DEX berhasil dirakit dan disimpan ke APK baru: ${it.name}"
                                        onModified(it)
                                    }.onFailure { error = it.message ?: "Gagal merakit DEX" }
                                    busy = false
                                }
                            }, enabled = !busy && smaliFiles.isNotEmpty()) { Text("RAKIT DEX & SIMPAN APK BARU") }
                        } else if (selectedClass != null) {
                            if (selectedMethod != null) {
                                TextButton(onClick = { selectedMethod = null }) { Text("← KEMBALI KE CLASS") }
                                Text(".method ${selectedMethod!!.name}${selectedMethod!!.descriptor}", style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                Text("INSTRUKSI DEX • ${selectedMethod!!.instructions.size}", style = MaterialTheme.typography.labelMedium)
                                if (selectedMethod!!.instructions.isEmpty()) {
                                    Text("Method ini tidak memiliki instruksi (abstract/native atau tanpa implementasi).")
                                } else {
                                    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                                        items(selectedMethod!!.instructions) { instruction ->
                                            Text(instruction, modifier = Modifier.padding(vertical = 2.dp), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                        }
                                    }
                                }
                            } else {
                                TextButton(onClick = { selectedClass = null }) { Text("← KEMBALI KE DAFTAR CLASS") }
                                Text(selectedClass!!.descriptor, style = MaterialTheme.typography.titleSmall)
                                Text("FIELD • ${selectedClass!!.fields.size}", style = MaterialTheme.typography.labelMedium)
                                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                                    items(selectedClass!!.fields) { field ->
                                        Text(".field ${field.name}: ${field.type}", style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                    }
                                    item { Text("METHOD • ${selectedClass!!.methods.size}", style = MaterialTheme.typography.labelMedium) }
                                    items(selectedClass!!.methods) { method ->
                                        Column(Modifier.fillMaxWidth().clickable { selectedMethod = method }.padding(vertical = 5.dp)) {
                                            Text(".method ${method.name}${method.descriptor}", style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                            Text("${method.instructions.size} instruksi", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        HorizontalDivider()
                                    }
                                }
                            }
                            TextButton(onClick = {
                                val entry = selectedDex ?: return@TextButton
                                busy = true
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            val dir = File(context.cacheDir, "xhmood_smali_${File(path).nameWithoutExtension}_${entry.replace('.', '_')}")
                                            if (dir.exists()) dir.deleteRecursively()
                                            DexSmaliTool.disassembleApkEntry(path, entry, dir)
                                            dir.walkTopDown().filter { it.isFile && it.extension.equals("smali", true) }.sortedBy { it.relativeTo(dir).path }.toList()
                                        }
                                    }.onSuccess { files ->
                                        smaliFiles = files
                                        workspace = File(context.cacheDir, "xhmood_smali_${File(path).nameWithoutExtension}_${entry.replace('.', '_')}")
                                        selectedClass = null
                                        message = "Smali siap diedit."
                                    }.onFailure { error = it.message ?: "Disassembly gagal" }
                                    busy = false
                                }
                            }, enabled = !busy) { Text("BUKA CLASS DI EDITOR SMALI") }
                        } else {
                            OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Cari class") })
                            Text("${dexClasses.size} class ditemukan", style = MaterialTheme.typography.labelSmall)
                            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                                items(dexClasses.filter { it.descriptor.contains(query, true) }, key = { it.descriptor }) { clazz ->
                                    Column(Modifier.fillMaxWidth().clickable { selectedClass = clazz }.padding(vertical = 7.dp)) {
                                        Text(clazz.descriptor, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                        Text("${clazz.fields.size} field • ${clazz.methods.size} method", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    HorizontalDivider()
                                }
                            }
                            TextButton(onClick = {
                                val entry = selectedDex ?: return@TextButton
                                busy = true
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            val dir = File(context.cacheDir, "xhmood_smali_${File(path).nameWithoutExtension}_${entry.replace('.', '_')}")
                                            if (dir.exists()) dir.deleteRecursively()
                                            DexSmaliTool.disassembleApkEntry(path, entry, dir)
                                            dir.walkTopDown().filter { it.isFile && it.extension.equals("smali", true) }.sortedBy { it.relativeTo(dir).path }.toList()
                                        }
                                    }.onSuccess { files ->
                                        smaliFiles = files
                                        workspace = File(context.cacheDir, "xhmood_smali_${File(path).nameWithoutExtension}_${entry.replace('.', '_')}")
                                        message = "Smali siap diedit."
                                    }.onFailure { error = it.message ?: "Disassembly gagal" }
                                    busy = false
                                }
                            }, enabled = !busy) { Text("BUKA EDITOR SMALI") }
                        }
                    }

                }
                if (busy) Text("Sedang memproses DEX…", style = MaterialTheme.typography.labelSmall)
                message?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
                error?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (dirty) { closeAfterDiscard = true; confirmDiscard = true } else onDismiss() }, enabled = !busy) { Text("TUTUP") }
        }
    )
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false; closeAfterDiscard = false },
            title = { Text("Perubahan belum disimpan") },
            text = { Text("Perubahan Smali yang belum disimpan akan hilang. Lanjutkan?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    dirty = false
                    source = ""
                    selectedFile = null
                    if (closeAfterDiscard) onDismiss()
                    closeAfterDiscard = false
                }) { Text("BUANG PERUBAHAN") }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false; closeAfterDiscard = false }) { Text("KEMBALI") } }
        )
    }
}
