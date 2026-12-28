package com.xhmood.filemanager.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xhmood.filemanager.util.DexClassInfo
import com.xhmood.filemanager.util.DexExplorer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun DexBrowserDialog(path: String, onDismiss: () -> Unit) {
    var classes by remember(path) { mutableStateOf<List<DexClassInfo>>(emptyList()) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var query by remember(path) { mutableStateOf("") }
    var selected by remember(path) { mutableStateOf<DexClassInfo?>(null) }
    var loading by remember(path) { mutableStateOf(true) }
    LaunchedEffect(path) {
        runCatching { withContext(Dispatchers.IO) { DexExplorer.readApk(path) } }
            .onSuccess { classes = it }
            .onFailure { error = it.message ?: "DEX gagal dibaca" }
        loading = false
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(selected?.descriptor ?: "DEX CLASS BROWSER") },
        text = {
            Column(Modifier.heightIn(max = 560.dp)) {
                Text(File(path).name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (selected == null) {
                    OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Cari class / package") })
                    when {
                        loading -> Text("Membaca class dan method dari DEX…")
                        error != null -> Text(error ?: "Kesalahan")
                        else -> {
                            Text("${classes.size} class ditemukan", style = MaterialTheme.typography.labelSmall)
                            LazyColumn(Modifier.weight(1f, fill = false)) {
                                items(classes.filter { it.descriptor.contains(query, true) }, key = { it.descriptor }) { item ->
                                    Column(Modifier.fillMaxWidth().clickable { selected = item }.padding(vertical = 8.dp)) {
                                        Text(item.descriptor, style = MaterialTheme.typography.bodySmall)
                                        Text("${item.methods.size} method", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                } else {
                    TextButton(onClick = { selected = null }) { Text("← Kembali ke daftar class") }
                    Text("${selected!!.methods.size} method", style = MaterialTheme.typography.labelSmall)
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        items(selected!!.methods, key = { it.name + it.descriptor + it.accessFlags }) { method ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Text(method.name, style = MaterialTheme.typography.bodyMedium)
                                Text("Owner: ${method.descriptor} • access: 0x${method.accessFlags.toString(16)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            HorizontalDivider()
                        }
                    }
                    Text("Ini adalah browser tabel DEX. Disassembly Smali dan pengeditan bytecode belum tersedia pada build ini.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("TUTUP") } }
    )
}
