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
    var workspace by remember(path) { mutableStateOf<File?>(null) }
    var smaliRoot by remember(path) { mutableStateOf<File?>(null) }
    var smaliFiles by remember(path) { mutableStateOf<List<File>>(emptyList()) }
    var selectedFile by remember(path) { mutableStateOf<File?>(null) }
    var source by remember(path) { mutableStateOf("") }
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

    fun openSmaliFile(file: File) {
        if (dirty) {
            error = "Simpan perubahan file saat ini sebelum berpindah class."
            return
        }
        busy = true
        error = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    require(file.isFile && file.extension == "smali") { "File Smali tidak valid" }
                    require(file.length() <= 2L * 1024L * 1024L) { "File Smali melebihi batas 2 MB" }
                    file.readText(Charsets.UTF_8)
                }
            }.onSuccess {
                selectedFile = file
                source = it
                dirty = false
            }.onFailure { error = it.message ?: "Gagal membuka file Smali" }
            busy = false
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (busy) return@AlertDialog
            if (dirty) error = "Simpan perubahan Smali sebelum menutup editor."
            else onDismiss()
        },
        title = {
            Text(selectedFile?.name ?: selectedDex ?: "DEX / SMALI EDITOR")
        },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 590.dp)) {
                Text(File(path).name, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)

                when {
                    loading -> Text("Memeriksa daftar DEX…")
                    error != null && dexEntries.isEmpty() -> Text(error ?: "Kesalahan")
                    selectedFile != null -> {
                        TextButton(onClick = {
                            if (dirty) error = "Simpan perubahan sebelum kembali ke daftar class."
                            else { selectedFile = null; source = ""; error = null }
                        }, enabled = !busy) { Text("← DAFTAR CLASS") }

                        OutlinedTextField(
                            value = source,
                            onValueChange = { source = it; dirty = true },
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            label = { Text(if (dirty) "Smali • belum disimpan" else "Editor Smali") }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                val target = selectedFile ?: return@TextButton
                                busy = true
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) { target.writeText(source, Charsets.UTF_8) }
                                    }.onSuccess {
                                        dirty = false
                                        message = "Perubahan Smali tersimpan."
                                    }.onFailure { error = it.message ?: "Gagal menyimpan Smali" }
                                    busy = false
                                }
                            }, enabled = dirty && !busy) { Text("SIMPAN") }

                            TextButton(onClick = {
                                val dir = workspace ?: return@TextButton
                                val entry = selectedDex ?: return@TextButton
                                busy = true
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            require(!dirty) { "Simpan perubahan Smali terlebih dahulu." }
                                            val output = File(dir, "rebuilt.dex")
                                            DexSmaliTool.assembleSmaliDirectory(File(dir, "smali"), output)
                                            ApkArchiveEditor.replaceFileEntry(path, entry, output)
                                        }
                                    }.onSuccess {
                                        message = "DEX berhasil dirakit: ${it.name}. APK perlu ditandatangani ulang sebelum dipasang."
                                        onModified(it)
                                    }.onFailure { error = it.message ?: "Gagal merakit DEX" }
                                    busy = false
                                }
                            }, enabled = !busy && !dirty) { Text("RAKIT DEX & APK BARU") }
                        }
                    }

                    selectedDex != null -> {
                        TextButton(onClick = {
                            if (dirty) error = "Simpan perubahan sebelum kembali."
                            else { selectedDex = null; workspace = null; smaliRoot = null; smaliFiles = emptyList(); message = null; error = null }
                        }, enabled = !busy) { Text("← SEMUA DEX") }
                        Text(
                            "SEMUA CLASS • ${smaliFiles.size} file",
                            style = MaterialTheme.typography.labelMedium
                        )
                        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                            val root = smaliRoot
                            items(smaliFiles, key = { it.absolutePath }) { file ->
                                val label = root?.let { file.relativeTo(it).invariantSeparatorsPath } ?: file.name
                                Column(Modifier.fillMaxWidth().clickable(enabled = !busy) { openSmaliFile(file) }.padding(vertical = 9.dp)) {
                                    Text(label, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                    Text("Buka editor Smali", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                                HorizontalDivider()
                            }
                        }
                    }

                    else -> {
                        Text("PILIH DEX • ${dexEntries.size} file", style = MaterialTheme.typography.labelMedium)
                        Text("Ketuk satu DEX untuk langsung membukanya sebagai daftar class Smali yang dapat diedit.",
                            style = MaterialTheme.typography.bodySmall)
                        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                            items(dexEntries, key = { it }) { entry ->
                                TextButton(
                                    onClick = {
                                        selectedDex = entry
                                        busy = true
                                        error = null
                                        message = null
                                        scope.launch {
                                            runCatching {
                                                withContext(Dispatchers.IO) {
                                                    val dir = File(context.cacheDir,
                                                        "xhmood_smali_${File(path).nameWithoutExtension}_${entry.replace('.', '_')}")
                                                    if (dir.exists()) dir.deleteRecursively()
                                                    val root = DexSmaliTool.disassembleApkEntry(path, entry, dir)
                                                    val files = root.walkTopDown()
                                                        .filter { it.isFile && it.extension == "smali" }
                                                        .take(20001).toList()
                                                    require(files.isNotEmpty()) { "DEX tidak menghasilkan file Smali." }
                                                    require(files.size <= 20000) { "Jumlah class melebihi batas 20.000." }
                                                    Triple(dir, root, files.sortedBy { it.relativeTo(root).invariantSeparatorsPath })
                                                }
                                            }.onSuccess { (dir, root, files) ->
                                                workspace = dir
                                                smaliRoot = root
                                                smaliFiles = files
                                                message = "${files.size} class siap dibuka dan diedit."
                                            }.onFailure {
                                                error = it.message ?: "Gagal membuka DEX"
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
                }

                if (busy) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(
                            if (selectedDex != null) "Membaca seluruh class DEX. Daftar akan muncul otomatis…" else "Menyiapkan editor DEX…",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
                message?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
                if (error != null && dexEntries.isNotEmpty()) {
                    Text(error ?: "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (dirty) error = "Simpan perubahan Smali sebelum menutup."
                else onDismiss()
            }, enabled = !busy) { Text("TUTUP") }
        }
    )
}
