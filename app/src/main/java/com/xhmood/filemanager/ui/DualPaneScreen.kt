package com.xhmood.filemanager.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import com.xhmood.filemanager.data.FileItem
import com.xhmood.filemanager.data.FileRepository
import com.xhmood.filemanager.util.ApkMetadata
import com.xhmood.filemanager.util.ApkArchiveEditor
import com.xhmood.filemanager.util.ApkToolkit
import com.xhmood.filemanager.util.ApkSigningTool
import com.xhmood.filemanager.util.BinaryResourceTool
import com.xhmood.filemanager.util.ArchiveEntryInfo
import com.xhmood.filemanager.util.FileSizeFormatter
import com.xhmood.filemanager.util.PermissionHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DualPaneScreen() {
    val context = LocalContext.current
    val repo = remember { FileRepository() }
    val scope = rememberCoroutineScope()
    val home = remember { Environment.getExternalStorageDirectory().absolutePath }
    var leftPath by remember { mutableStateOf(home) }
    var rightPath by remember { mutableStateOf(home) }
    var leftBackStack by remember { mutableStateOf(emptyList<String>()) }
    var rightBackStack by remember { mutableStateOf(emptyList<String>()) }
    var leftForwardStack by remember { mutableStateOf(emptyList<String>()) }
    var rightForwardStack by remember { mutableStateOf(emptyList<String>()) }
    var leftFiles by remember { mutableStateOf(emptyList<FileItem>()) }
    var rightFiles by remember { mutableStateOf(emptyList<FileItem>()) }
    var leftSelected by remember { mutableStateOf(setOf<String>()) }
    var rightSelected by remember { mutableStateOf(setOf<String>()) }
    var activeLeft by remember { mutableStateOf(true) }
    var hasAccess by remember { mutableStateOf(PermissionHelper.hasStorageAccess(context)) }
    var menuOpen by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    var showCreateFolder by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var showRename by remember { mutableStateOf(false) }
    var propertiesPath by remember { mutableStateOf<String?>(null) }
    var renameName by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var searchBusy by remember { mutableStateOf(false) }
    var apkInfoPath by remember { mutableStateOf<String?>(null) }
    var apkToolsPath by remember { mutableStateOf<String?>(null) }
    var archivePath by remember { mutableStateOf<String?>(null) }
    var archiveEntryName by remember { mutableStateOf<String?>(null) }
    var dexStringsPath by remember { mutableStateOf<String?>(null) }
    var dexBrowserPath by remember { mutableStateOf<String?>(null) }
    var dexOpenWithPath by remember { mutableStateOf<String?>(null) }
    var dexOpenWithEntry by remember { mutableStateOf<String?>(null) }
    var resultTitle by remember { mutableStateOf<String?>(null) }
    var resultText by remember { mutableStateOf("") }
    var signingApkPath by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Siap") }
    val snackbar = remember { SnackbarHostState() }

    fun refresh() {
        scope.launch {
            hasAccess = PermissionHelper.hasStorageAccess(context)
            if (hasAccess) {
                runCatching {
                    leftFiles = repo.listFiles(leftPath)
                    rightFiles = repo.listFiles(rightPath)
                }.onFailure { status = it.message ?: "Gagal membaca folder" }
            }
        }
    }

    val settingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    fun requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            settingsLauncher.launch(PermissionHelper.storageSettingsIntent(context))
        } else {
            permissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun navigateTo(target: String, left: Boolean = activeLeft) {
        val current = if (left) leftPath else rightPath
        if (target == current) return
        if (left) {
            leftBackStack = leftBackStack + current
            leftForwardStack = emptyList()
            leftPath = target
            leftSelected = emptySet()
        } else {
            rightBackStack = rightBackStack + current
            rightForwardStack = emptyList()
            rightPath = target
            rightSelected = emptySet()
        }
    }

    fun navigateBack() {
        val back = if (activeLeft) leftBackStack else rightBackStack
        if (back.isEmpty()) return
        val current = if (activeLeft) leftPath else rightPath
        val target = back.last()
        if (activeLeft) {
            leftBackStack = back.dropLast(1)
            leftForwardStack = listOf(current) + leftForwardStack
            leftPath = target
            leftSelected = emptySet()
        } else {
            rightBackStack = back.dropLast(1)
            rightForwardStack = listOf(current) + rightForwardStack
            rightPath = target
            rightSelected = emptySet()
        }
    }

    fun navigateForward() {
        val forward = if (activeLeft) leftForwardStack else rightForwardStack
        if (forward.isEmpty()) return
        val current = if (activeLeft) leftPath else rightPath
        val target = forward.first()
        if (activeLeft) {
            leftForwardStack = forward.drop(1)
            leftBackStack = leftBackStack + current
            leftPath = target
            leftSelected = emptySet()
        } else {
            rightForwardStack = forward.drop(1)
            rightBackStack = rightBackStack + current
            rightPath = target
            rightSelected = emptySet()
        }
    }

    fun navigateUp() {
        val current = if (activeLeft) leftPath else rightPath
        File(current).parentFile?.let { navigateTo(it.absolutePath) }
    }

    fun transfer(move: Boolean) {
        val selected = if (activeLeft) leftSelected else rightSelected
        val destination = if (activeLeft) rightPath else leftPath
        if (selected.isEmpty()) return
        scope.launch {
            runCatching { repo.transferBatch(selected, destination, move) }
                .onSuccess { outputs ->
                    leftSelected = emptySet()
                    rightSelected = emptySet()
                    refresh()
                    status = if (move) "Berhasil memindahkan ${outputs.size} item" else "Berhasil menyalin ${outputs.size} item"
                }
                .onFailure {
                    refresh()
                    status = (it.message ?: "Operasi batch gagal") +
                        if (move) ". Periksa juga folder tujuan karena sumber mungkin gagal dihapus setelah salinan dibuat." else ""
                }
            snackbar.showSnackbar(status)
        }
    }

    fun installApk(path: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
                val permissionIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + context.packageName)
                )
                context.startActivity(permissionIntent)
                status = "Izinkan pemasangan dari aplikasi ini, lalu tekan INSTALL lagi."
            } else {
                val apkUri = FileProvider.getUriForFile(
                    context,
                    context.packageName + ".fileprovider",
                    File(path)
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(installIntent)
            }
        }.onFailure {
            status = "Tidak dapat membuka pemasang APK: " + (it.message ?: "kesalahan")
            scope.launch { snackbar.showSnackbar(status) }
        }
    }

    LaunchedEffect(Unit) { refresh() }
    LaunchedEffect(leftPath, rightPath, hasAccess) {
        if (hasAccess) {
            runCatching {
                leftFiles = repo.listFiles(leftPath)
                rightFiles = repo.listFiles(rightPath)
            }.onFailure { status = it.message ?: "Gagal membaca folder" }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            if (activeLeft) leftPath else rightPath,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "Folder: " + (if (activeLeft) leftFiles else rightFiles).count { it.isDirectory } +
                                "   File: " + (if (activeLeft) leftFiles else rightFiles).count { !it.isDirectory },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.Menu, "Menu") }
                },
                actions = {
                    IconButton(onClick = { refresh() }) { Icon(Icons.Default.Refresh, "Refresh") }
                    IconButton(onClick = { activeLeft = !activeLeft }) { Icon(Icons.Default.SwapHoriz, "Tukar panel") }
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, "Lainnya") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Izin penyimpanan") },
                                onClick = { menuOpen = false; requestStorageAccess() }
                            )
                            DropdownMenuItem(
                                text = { Text("Cari file") },
                                onClick = { menuOpen = false; searchQuery = ""; searchResults = emptyList(); showSearch = true }
                            )
                            DropdownMenuItem(
                                text = { Text("Folder baru") },
                                onClick = { menuOpen = false; newFolderName = ""; showCreateFolder = true }
                            )
                            DropdownMenuItem(
                                text = { Text("Bersihkan pilihan") },
                                onClick = { menuOpen = false; leftSelected = emptySet(); rightSelected = emptySet() }
                            )
                            DropdownMenuItem(
                                text = { Text("Info XHMOOD") },
                                onClick = {
                                    menuOpen = false
                                    resultTitle = "XHMOOD APK Toolkit"
                                    resultText = "Toolkit lokal untuk memeriksa metadata APK, menjelajahi isi arsip, mengekstrak file, mencari string DEX, dan menghitung SHA-256. Gunakan hanya pada aplikasi yang kamu miliki atau berhak modifikasi."
                                }
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                Row(
                    Modifier.fillMaxWidth().height(54.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { navigateBack() }, enabled = (if (activeLeft) leftBackStack else rightBackStack).isNotEmpty()) { Icon(Icons.Default.ArrowBack, "Kembali") }
                    IconButton(onClick = { navigateForward() }, enabled = (if (activeLeft) leftForwardStack else rightForwardStack).isNotEmpty()) { Icon(Icons.Default.ArrowForward, "Maju") }
                    IconButton(onClick = { newFolderName = ""; showCreateFolder = true }) { Icon(Icons.Default.Add, "Folder baru") }
                    IconButton(onClick = { activeLeft = !activeLeft }) { Icon(Icons.Default.SwapHoriz, "Tukar panel") }
                    IconButton(onClick = { navigateUp() }) { Icon(Icons.Default.ArrowUpward, "Naik folder") }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (!hasAccess) {
                TextButton(onClick = { requestStorageAccess() }, modifier = Modifier.fillMaxWidth()) {
                    Text("IZINKAN AKSES PENYIMPANAN")
                }
            }
            Row(Modifier.weight(1f)) {
                FilePane(
                    title = "KIRI", path = leftPath, files = leftFiles, selected = leftSelected,
                    active = activeLeft, modifier = Modifier.weight(1f),
                    activate = { activeLeft = true },
                    open = { navigateTo(it, left = true) },
                    toggle = { p -> leftSelected = if (p in leftSelected) leftSelected - p else leftSelected + p },
                    onOpenApk = { apkInfoPath = it },
                    onOpenArchive = { archivePath = it }
                )
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FilePane(
                    title = "KANAN", path = rightPath, files = rightFiles, selected = rightSelected,
                    active = !activeLeft, modifier = Modifier.weight(1f),
                    activate = { activeLeft = false },
                    open = { navigateTo(it, left = false) },
                    toggle = { p -> rightSelected = if (p in rightSelected) rightSelected - p else rightSelected + p },
                    onOpenApk = { apkInfoPath = it },
                    onOpenArchive = { archivePath = it }
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "${(if (activeLeft) leftSelected else rightSelected).size} dipilih",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row {
                    TextButton(
                        enabled = (if (activeLeft) leftSelected.size != leftFiles.size else rightSelected.size != rightFiles.size),
                        onClick = {
                            if (activeLeft) leftSelected = leftFiles.map { it.path }.toSet()
                            else rightSelected = rightFiles.map { it.path }.toSet()
                        }
                    ) { Text("PILIH SEMUA") }
                    TextButton(
                        enabled = (if (activeLeft) leftSelected else rightSelected).isNotEmpty(),
                        onClick = {
                            if (activeLeft) leftSelected = emptySet() else rightSelected = emptySet()
                        }
                    ) { Text("BATAL PILIH") }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(enabled = (if (activeLeft) leftSelected else rightSelected).isNotEmpty(), onClick = { transfer(false) }) { Text("Copy") }
                TextButton(enabled = (if (activeLeft) leftSelected else rightSelected).isNotEmpty(), onClick = { transfer(true) }) { Text("Move") }
                TextButton(enabled = (if (activeLeft) leftSelected else rightSelected).size == 1, onClick = {
                    val chosen = (if (activeLeft) leftSelected else rightSelected).single()
                    renameName = File(chosen).name
                    showRename = true
                }) { Text("Rename") }
                TextButton(enabled = (if (activeLeft) leftSelected else rightSelected).size == 1, onClick = {
                    propertiesPath = (if (activeLeft) leftSelected else rightSelected).single()
                }) { Text("Info") }
                TextButton(enabled = (if (activeLeft) leftSelected else rightSelected).isNotEmpty(), onClick = { askDelete = true }) { Text("Delete") }
            }
        }
    }

    propertiesPath?.let { path ->
        val file = File(path)
        AlertDialog(
            onDismissRequest = { propertiesPath = null },
            title = { Text("Properti file") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    Text("Nama", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(file.name)
                    Spacer(Modifier.height(8.dp))
                    Text("Lokasi", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(file.absolutePath, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    Text("Jenis: " + if (file.isDirectory) "Folder" else "File")
                    Text("Ukuran: " + if (file.isDirectory) "— (ukuran isi folder belum dihitung)" else "${file.length()} byte")
                    Text("Terakhir diubah: " + if (file.exists()) java.text.DateFormat.getDateTimeInstance().format(java.util.Date(file.lastModified())) else "Tidak tersedia")
                    Text("Dapat dibaca: " + if (file.canRead()) "Ya" else "Tidak")
                    Text("Dapat ditulis: " + if (file.canWrite()) "Ya" else "Tidak")
                    Text("Tersembunyi: " + if (file.isHidden) "Ya" else "Tidak")
                }
            },
            confirmButton = { TextButton(onClick = { propertiesPath = null }) { Text("TUTUP") } }
        )
    }

    if (showCreateFolder) {
        AlertDialog(
            onDismissRequest = { showCreateFolder = false },
            title = { Text("Buat folder") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("Nama folder") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(enabled = newFolderName.isNotBlank(), onClick = {
                    val parent = if (activeLeft) leftPath else rightPath
                    scope.launch {
                        runCatching { repo.createFolder(parent, newFolderName) }
                            .onSuccess { showCreateFolder = false; refresh(); status = "Folder dibuat" }
                            .onFailure { status = it.message ?: "Gagal membuat folder" }
                        snackbar.showSnackbar(status)
                    }
                }) { Text("BUAT") }
            },
            dismissButton = { TextButton(onClick = { showCreateFolder = false }) { Text("BATAL") } }
        )
    }

    if (showRename) {
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text("Ubah nama") },
            text = {
                OutlinedTextField(
                    value = renameName,
                    onValueChange = { renameName = it },
                    label = { Text("Nama baru") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(enabled = renameName.isNotBlank(), onClick = {
                    val chosen = (if (activeLeft) leftSelected else rightSelected).singleOrNull()
                    if (chosen != null) scope.launch {
                        runCatching { repo.rename(chosen, renameName) }
                            .onSuccess {
                                showRename = false
                                leftSelected = emptySet()
                                rightSelected = emptySet()
                                refresh()
                                status = "Nama berhasil diubah"
                            }
                            .onFailure { status = it.message ?: "Gagal mengubah nama" }
                        snackbar.showSnackbar(status)
                    }
                }) { Text("SIMPAN") }
            },
            dismissButton = { TextButton(onClick = { showRename = false }) { Text("BATAL") } }
        )
    }

    if (showSearch) {
        AlertDialog(
            onDismissRequest = { if (!searchBusy) showSearch = false },
            title = { Text("Cari file dan folder") },
            text = {
                Column {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Nama file atau folder") },
                        singleLine = true
                    )
                    TextButton(enabled = searchQuery.isNotBlank() && !searchBusy, onClick = {
                        searchBusy = true
                        val root = if (activeLeft) leftPath else rightPath
                        scope.launch {
                            runCatching { repo.search(root, searchQuery) }
                                .onSuccess { searchResults = it.take(300) }
                                .onFailure { status = it.message ?: "Pencarian gagal" }
                            searchBusy = false
                        }
                    }) { Text(if (searchBusy) "MENCARI…" else "CARI") }
                    if (searchResults.isNotEmpty()) {
                        LazyColumn(Modifier.heightIn(max = 300.dp)) {
                            items(searchResults, key = { it.path }) { item ->
                                TextButton(
                                    onClick = {
                                        val parent = File(item.path).parentFile
                                        if (parent != null) {
                                            navigateTo(parent.absolutePath)
                                            showSearch = false
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(item.path, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    } else if (!searchBusy && searchQuery.isNotBlank()) {
                        Text("Belum ada hasil pencarian.")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSearch = false }) { Text("TUTUP") } }
        )
    }

    if (askDelete) {
        val chosen = if (activeLeft) leftSelected else rightSelected
        AlertDialog(
            onDismissRequest = { askDelete = false },
            title = { Text("Hapus pilihan?") },
            text = { Text("Item yang dipilih akan dihapus.") },
            confirmButton = {
                TextButton(onClick = {
                    askDelete = false
                    scope.launch {
                        runCatching { repo.deleteBatch(chosen) }
                            .onSuccess { count ->
                                leftSelected = emptySet()
                                rightSelected = emptySet()
                                refresh()
                                status = "Berhasil menghapus $count item"
                            }
                            .onFailure { status = it.message ?: "Gagal menghapus pilihan" }
                        snackbar.showSnackbar(status)
                    }
                }) { Text("Hapus") }
            },
            dismissButton = { TextButton(onClick = { askDelete = false }) { Text("Batal") } }
        )
    }

    apkInfoPath?.let { path ->
        ApkInfoDialog(
            path = path,
            onDismiss = { apkInfoPath = null },
            onFunctions = { apkInfoPath = null; apkToolsPath = path },
            onView = { apkInfoPath = null; archivePath = path },
            onInstall = { installApk(path) }
        )
    }

    apkToolsPath?.let { path ->
        ApkFunctionsDialog(
            path = path,
            onDismiss = { apkToolsPath = null },
            onInfo = { apkToolsPath = null; apkInfoPath = path },
            onBrowse = { apkToolsPath = null; archivePath = path },
            onExtract = {
                apkToolsPath = null
                scope.launch {
                    val output = File(File(path).parentFile, File(path).nameWithoutExtension + "_extracted")
                    runCatching { ApkToolkit.extract(path, output.absolutePath) }
                        .onSuccess { status = "Berhasil mengekstrak " + it + " file ke " + output.name; refresh() }
                        .onFailure { status = "Ekstraksi gagal: " + (it.message ?: "kesalahan") }
                    snackbar.showSnackbar(status)
                }
            },
            onStrings = { apkToolsPath = null; dexStringsPath = path },
            onDexBrowser = { apkToolsPath = null; dexBrowserPath = path },
            onHash = {
                apkToolsPath = null
                scope.launch {
                    runCatching { ApkToolkit.sha256(path) }
                        .onSuccess { resultTitle = "SHA-256"; resultText = it }
                        .onFailure { resultTitle = "Hash gagal"; resultText = it.message ?: "Kesalahan" }
                }
            }
        )
    }

    archivePath?.let { path ->
        ArchiveBrowserDialog(
            path = path,
            onDismiss = { archivePath = null },
            onModified = { output -> archivePath = null; signingApkPath = output.absolutePath },
            onOpenEntry = { entry ->
                if (entry.matches(Regex("classes[0-9]*\\.dex"))) {
                    dexOpenWithPath = path
                    dexOpenWithEntry = entry
                } else {
                    archiveEntryName = entry
                }
            }
        )
    }

    archiveEntryName?.let { entryName ->
        archivePath?.let { path ->
            ArchiveEntryEditorDialog(
                apkPath = path,
                entryName = entryName,
                onDismiss = { archiveEntryName = null },
                onSaved = { output ->
                    archiveEntryName = null
                    archivePath = null
                    signingApkPath = output.absolutePath
                }
            )
        }
    }

    dexStringsPath?.let { path ->
        DexStringsDialog(path = path, onDismiss = { dexStringsPath = null })
    }

    dexBrowserPath?.let { path ->
        DexBrowserDialog(path = path, onDismiss = { dexBrowserPath = null }, onModified = { output -> dexBrowserPath = null; signingApkPath = output.absolutePath })
    }

    if (dexOpenWithPath != null && dexOpenWithEntry != null) {
        val sourceApk = dexOpenWithPath!!
        val dexEntry = dexOpenWithEntry!!
        AlertDialog(
            onDismissRequest = { dexOpenWithPath = null; dexOpenWithEntry = null },
            title = {
                Column {
                    Text("Buka dengan…")
                    Text(dexEntry, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            text = {
                Column(Modifier.heightIn(max = 520.dp)) {
                    DexOpenWithItem("Editor Dex plus", "Penjelajah package, class, method, field dan editor Smali", true) {
                        dexOpenWithPath = null
                        dexOpenWithEntry = null
                        dexBrowserPath = sourceApk
                    }
                    DexOpenWithItem("Editor Dex", "Buka penjelajah dan editor DEX", true) {
                        dexOpenWithPath = null
                        dexOpenWithEntry = null
                        dexBrowserPath = sourceApk
                    }
                    DexOpenWithItem("Perbaiki file dex", "Belum tersedia pada build ini", false) {}
                    DexOpenWithItem("Properti Dex", "Informasi ukuran dan atribut entri DEX", true) {
                        scope.launch {
                            val info = withContext(Dispatchers.IO) {
                                java.util.zip.ZipFile(sourceApk).use { zip ->
                                    val item = zip.getEntry(dexEntry) ?: error("Entri DEX tidak ditemukan")
                                    listOf(
                                        "Nama: " + item.name,
                                        "Ukuran: " + FileSizeFormatter.format(item.size),
                                        "Ukuran terkompresi: " + FileSizeFormatter.format(item.compressedSize),
                                        "CRC: " + item.crc
                                    ).joinToString("\n")
                                }
                            }
                            resultTitle = "Properti DEX"
                            resultText = info
                            dexOpenWithPath = null
                            dexOpenWithEntry = null
                        }
                    }
                    DexOpenWithItem("Dex2Jar", "Belum tersedia pada build ini", false) {}
                    DexOpenWithItem("Dex2Smali", "Buka DEX melalui workspace Smali", true) {
                        dexOpenWithPath = null
                        dexOpenWithEntry = null
                        dexBrowserPath = sourceApk
                    }
                    DexOpenWithItem("Dekripsi string dex", "Gunakan pencari string DEX", true) {
                        dexOpenWithPath = null
                        dexOpenWithEntry = null
                        dexStringsPath = sourceApk
                    }
                    DexOpenWithItem("Modus terjemahan", "Belum tersedia pada build ini", false) {}
                }
            },
            confirmButton = {
                TextButton(onClick = { dexOpenWithPath = null; dexOpenWithEntry = null }) { Text("BATAL") }
            }
        )
    }

    signingApkPath?.let { unsignedPath ->
        ApkSigningDialog(
            unsignedApkPath = unsignedPath,
            onDismiss = {
                signingApkPath = null
                resultTitle = "APK belum ditandatangani"
                resultText = unsignedPath + "\nGunakan keystore milikmu untuk menandatangani APK sebelum dipasang."
            },
            onSigned = { signed ->
                signingApkPath = null
                resultTitle = "APK berhasil ditandatangani"
                resultText = signed.absolutePath + "\nUkuran: " + FileSizeFormatter.format(signed.length())
            },
            onError = { error ->
                resultTitle = "Penandatanganan gagal"
                resultText = error
            }
        )
    }

    resultTitle?.let { title ->
        AlertDialog(
            onDismissRequest = { resultTitle = null },
            title = { Text(title) },
            text = { Text(resultText) },
            confirmButton = { TextButton(onClick = { resultTitle = null }) { Text("TUTUP") } }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FilePane(
    title: String,
    path: String,
    files: List<FileItem>,
    selected: Set<String>,
    active: Boolean,
    activate: () -> Unit,
    open: (String) -> Unit,
    toggle: (String) -> Unit,
    onOpenApk: (String) -> Unit,
    onOpenArchive: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Column(modifier.fillMaxHeight()) {
        Text(
            title,
            Modifier.padding(start = 9.dp, top = 8.dp),
            style = MaterialTheme.typography.titleSmall,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
        Text(
            path,
            Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            Modifier.fillMaxWidth().combinedClickable(
                onClick = { activate(); File(path).parentFile?.let { open(it.absolutePath) } },
                onLongClick = { activate() }
            ).padding(9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.FolderOpen, null)
            Spacer(Modifier.width(9.dp))
            Text("..")
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        LazyColumn {
            items(files, key = { it.path }) { item ->
                val chosen = item.path in selected
                val isApk = !item.isDirectory && item.extension.equals("apk", true)
                val isArchive = !item.isDirectory && item.extension.lowercase() in listOf("apks", "xapk", "zip")
                val metadata = remember(item.path, item.lastModified) {
                    if (isApk) runCatching { ApkToolkit.inspect(context, item.path) }.getOrNull() else null
                }
                val appIcon = remember(item.path, item.lastModified) {
                    if (isApk) runCatching {
                        val info = context.packageManager.getPackageArchiveInfo(item.path, 0)
                        val appInfo = info?.applicationInfo
                        if (appInfo != null) {
                            appInfo.sourceDir = item.path
                            appInfo.publicSourceDir = item.path
                            appInfo.loadIcon(context.packageManager).toBitmap(64, 64).asImageBitmap()
                        } else null
                    }.getOrNull() else null
                }
                Row(
                    Modifier.fillMaxWidth().combinedClickable(
                        onClick = {
                            activate()
                            when {
                                item.isDirectory && selected.isEmpty() -> open(item.path)
                                isApk -> onOpenApk(item.path)
                                isArchive -> onOpenArchive(item.path)
                                else -> toggle(item.path)
                            }
                        },
                        onLongClick = { activate(); toggle(item.path) }
                    ).padding(horizontal = 9.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (appIcon != null) {
                        Image(appIcon, contentDescription = metadata?.label ?: item.name, modifier = Modifier.size(34.dp))
                    } else {
                        Icon(
                            if (item.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                            null,
                            tint = if (item.isDirectory) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(29.dp)
                        )
                    }
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            metadata?.label ?: item.name,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            if (item.isDirectory) "Folder" else FileSizeFormatter.format(item.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (chosen) Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant, thickness = 0.5.dp)
            }
        }
    }
}


@Composable
private fun DexOpenWithItem(title: String, subtitle: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Text(title, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ApkInfoDialog(
    path: String,
    onDismiss: () -> Unit,
    onFunctions: () -> Unit,
    onView: () -> Unit,
    onInstall: () -> Unit
) {
    val context = LocalContext.current
    val metadata = remember(path) { runCatching { ApkToolkit.inspect(context, path) }.getOrNull() }
    val file = remember(path) { File(path) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(metadata?.label ?: file.name)
                Text(
                    metadata?.versionName ?: "APK",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InfoLine("Nama paket", metadata?.packageName ?: "Tidak terbaca")
                InfoLine("Kode versi", metadata?.versionCode?.toString() ?: "-")
                InfoLine("Ukuran file", FileSizeFormatter.format(file.length()))
                InfoLine("SDK Minimum", metadata?.minSdk?.toString() ?: "-")
                InfoLine("SDK Target", metadata?.targetSdk?.toString() ?: "-")
                Text("SHA-256 sertifikat", style = MaterialTheme.typography.labelMedium)
                Text(
                    metadata?.signerSha256 ?: "Tidak tersedia",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onFunctions) { Text("FUNGSI") }
                TextButton(onClick = onView) { Text("MELIHAT") }
                TextButton(onClick = onInstall) { Text("INSTALL") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("TUTUP") } }
    )
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Text(value, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ApkFunctionsDialog(
    path: String,
    onDismiss: () -> Unit,
    onInfo: () -> Unit,
    onBrowse: () -> Unit,
    onExtract: () -> Unit,
    onStrings: () -> Unit,
    onDexBrowser: () -> Unit,
    onHash: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ALAT APK XHMOOD") },
        text = {
            Column(Modifier.heightIn(max = 520.dp)) {
                ToolRow("Informasi APK", "Paket, versi, SDK, sertifikat", onInfo)
                ToolRow("Jelajahi isi APK", "Buka daftar file di dalam arsip", onBrowse)
                ToolRow("Ekstrak isi APK", "Ekstrak resource dan file ke folder", onExtract)
                ToolRow("DEX Class & Method Browser", "Jelajahi classes.dex, class, dan daftar method", onDexBrowser)
                ToolRow("Pencari string DEX", "Cari teks yang tersimpan di classes.dex", onStrings)
                ToolRow("Hitung SHA-256", "Periksa hash file APK", onHash)
                Text(
                    "Alat analisis ini tidak menghapus proteksi, lisensi, atau verifikasi tanda tangan.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("TUTUP") } }
    )
}

@Composable
private fun ToolRow(title: String, subtitle: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Text(title, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private data class ArchiveBrowserRow(
    val name: String,
    val entryPath: String,
    val isDirectory: Boolean,
    val size: Long,
    val compressedSize: Long,
    val crc: Long,
    val method: Int,
    val modifiedTime: Long
)

@Composable
private fun ArchiveBrowserDialog(path: String, onDismiss: () -> Unit, onModified: (File) -> Unit, onOpenEntry: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var entries by remember(path) { mutableStateOf<List<ArchiveEntryInfo>>(emptyList()) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var loading by remember(path) { mutableStateOf(true) }
    var query by remember(path) { mutableStateOf("") }
    var folder by remember(path) { mutableStateOf("") }
    var actionEntry by remember(path) { mutableStateOf<ArchiveBrowserRow?>(null) }
    var renameValue by remember(path) { mutableStateOf("") }
    var transferDestination by remember(path) { mutableStateOf("") }
    var operationBusy by remember(path) { mutableStateOf(false) }
    var operationError by remember(path) { mutableStateOf<String?>(null) }
    var confirmArchiveDelete by remember(path) { mutableStateOf(false) }
    var showEntryInfo by remember(path) { mutableStateOf(false) }
    var selectedArchiveEntries by remember(path) { mutableStateOf<Set<String>>(emptySet()) }
    var batchDestination by remember(path) { mutableStateOf("") }
    var compressionLevel by remember(path) { mutableStateOf(6) }

    val addFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            operationBusy = true
            scope.launch {
                val temporaryFiles = mutableListOf<File>()
                runCatching {
                    withContext(Dispatchers.IO) {
                        val imports = uris.map { uri ->
                            val displayName = context.contentResolver.query(
                                uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
                            )?.use { cursor ->
                                if (cursor.moveToFirst()) cursor.getString(0) else null
                            } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "imported_file"
                            val safeName = displayName.substringAfterLast('/').substringAfterLast('\\')
                                .replace('/', '_').replace('\\', '_').ifBlank { "imported_file" }
                            val temp = File(context.cacheDir, "xhmood_import_${System.nanoTime()}_${temporaryFiles.size}")
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                temp.outputStream().use { output -> input.copyTo(output) }
                            } ?: error("File sumber tidak dapat dibaca: $safeName")
                            temporaryFiles.add(temp)
                            val target = if (folder.isEmpty()) safeName else folder.trimEnd('/') + "/" + safeName
                            target to temp
                        }
                        ApkArchiveEditor.addFileEntries(path, imports)
                    }
                }.onSuccess { output -> onModified(output) }
                    .onFailure { operationError = it.message ?: "Gagal menambahkan file" }
                temporaryFiles.forEach { it.delete() }
                operationBusy = false
            }
        }
    }

    val rows = remember(entries, folder, query) {
        val prefix = if (folder.isEmpty()) "" else folder.trimEnd('/') + "/"
        val children = linkedMapOf<String, ArchiveBrowserRow>()
        entries.forEach { entry ->
            if (!entry.name.startsWith(prefix)) return@forEach
            val remainder = entry.name.removePrefix(prefix).trimEnd('/')
            if (remainder.isEmpty()) return@forEach
            val slash = remainder.indexOf('/')
            val row = if (slash >= 0) {
                val child = remainder.substring(0, slash)
                ArchiveBrowserRow(child, prefix + child + "/", true, 0L, 0L, 0L, -1, -1L)
            } else {
                ArchiveBrowserRow(remainder, entry.name, entry.isDirectory, entry.size, entry.compressedSize, entry.crc, entry.method, entry.modifiedTime)
            }
            children.putIfAbsent(row.name, row)
        }
        children.values.filter { it.name.contains(query, true) }
            .sortedWith(compareBy<ArchiveBrowserRow> { !it.isDirectory }.thenBy { it.name.lowercase() })
    }

    LaunchedEffect(path) {
        runCatching { ApkToolkit.listEntries(path) }
            .onSuccess { entries = it }
            .onFailure { error = it.message ?: "Arsip tidak dapat dibuka" }
        loading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = true)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("☰", style = MaterialTheme.typography.headlineSmall)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(File(path).name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Text("Folder: ${entries.count { it.isDirectory }}  File: ${entries.count { !it.isDirectory }}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = onDismiss, enabled = !operationBusy) { Text("TUTUP") }
                }
                HorizontalDivider()
                Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
                Text(File(path).name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    TextButton(onClick = { folder = folder.trimEnd('/').substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } }, enabled = folder.isNotEmpty()) {
                        Text("← Naik")
                    }
                    Text(folder.ifEmpty { "/" }, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Cari di folder ini") })
                TextButton(onClick = { addFileLauncher.launch(arrayOf("*/*")) }, enabled = !operationBusy) { Text("TAMBAH FILE KE APK") }
                if (selectedArchiveEntries.isNotEmpty()) {
                    OutlinedTextField(
                        value = batchDestination,
                        onValueChange = { batchDestination = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Folder tujuan di dalam APK") },
                        placeholder = { Text("Contoh: assets/ atau res/drawable/") },
                        supportingText = { Text("Kosongkan untuk folder root APK") }
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        TextButton(enabled = !operationBusy, onClick = {
                            operationBusy = true
                            scope.launch {
                                runCatching { ApkArchiveEditor.transferEntriesToFolder(path, selectedArchiveEntries, batchDestination, move = false) }
                                    .onSuccess { selectedArchiveEntries = emptySet(); onModified(it) }
                                    .onFailure { operationError = it.message ?: "Gagal menyalin pilihan" }
                                operationBusy = false
                            }
                        }) { Text("SALIN PILIHAN") }
                        TextButton(enabled = !operationBusy, onClick = {
                            operationBusy = true
                            scope.launch {
                                runCatching { ApkArchiveEditor.transferEntriesToFolder(path, selectedArchiveEntries, batchDestination, move = true) }
                                    .onSuccess { selectedArchiveEntries = emptySet(); onModified(it) }
                                    .onFailure { operationError = it.message ?: "Gagal memindahkan pilihan" }
                                operationBusy = false
                            }
                        }) { Text("PINDAHKAN PILIHAN") }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("${selectedArchiveEntries.size} entri dipilih", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                        TextButton(enabled = !operationBusy, onClick = {
                            operationBusy = true
                            scope.launch {
                                runCatching {
                                    val destination = File(File(path).parentFile, "XHMOOD_Extracted")
                                    ApkArchiveEditor.extractEntries(path, selectedArchiveEntries, destination)
                                }.onSuccess {
                                    selectedArchiveEntries = emptySet()
                                    operationError = "Berhasil diekstrak ke: " + it.absolutePath
                                }.onFailure { operationError = it.message ?: "Gagal mengekstrak pilihan" }
                                operationBusy = false
                            }
                        }) { Text("EKSTRAK PILIHAN") }
                        TextButton(enabled = !operationBusy, onClick = {
                            operationBusy = true
                            scope.launch {
                                runCatching { ApkArchiveEditor.deleteEntries(path, selectedArchiveEntries) }
                                    .onSuccess { selectedArchiveEntries = emptySet(); actionEntry = null; onModified(it) }
                                    .onFailure { operationError = it.message ?: "Gagal menghapus entri terpilih" }
                                operationBusy = false
                            }
                        }) { Text("HAPUS PILIHAN") }
                        TextButton(onClick = { selectedArchiveEntries = emptySet() }, enabled = !operationBusy) { Text("BATAL") }
                    }
                }
                Text("Kompresi ulang seluruh arsip", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    listOf(0, 1, 6, 9).forEach { level ->
                        TextButton(enabled = !operationBusy, onClick = { compressionLevel = level }) {
                            Text(if (compressionLevel == level) "[$level]" else "$level")
                        }
                    }
                    TextButton(enabled = !operationBusy, onClick = {
                        operationBusy = true
                        scope.launch {
                            runCatching { ApkArchiveEditor.recompressArchive(path, compressionLevel) }
                                .onSuccess { onModified(it) }
                                .onFailure { operationError = it.message ?: "Gagal mengompresi ulang arsip" }
                            operationBusy = false
                        }
                    }) { Text("TERAPKAN") }
                }
                Text("0 = cepat/tanpa penghematan • 9 = kompresi maksimum", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                operationError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                when {
                    loading -> Text("Membaca isi arsip…")
                    error != null -> Text(error ?: "Kesalahan")
                    else -> LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(rows, key = { it.entryPath }) { row ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(
                                    checked = row.entryPath in selectedArchiveEntries,
                                    onCheckedChange = { checked ->
                                        selectedArchiveEntries = if (checked) selectedArchiveEntries + row.entryPath else selectedArchiveEntries - row.entryPath
                                    },
                                    enabled = !operationBusy
                                )
                                TextButton(
                                    onClick = { if (row.isDirectory) folder = row.entryPath else onOpenEntry(row.entryPath) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        val ext = row.name.substringAfterLast('.', "").lowercase()
                                        val glyph = when {
                                            row.isDirectory -> "📁"
                                            ext == "dex" -> "▤"
                                            ext == "xml" -> "▧"
                                            ext == "apk" -> "◉"
                                            ext in listOf("png", "jpg", "jpeg", "webp") -> "▣"
                                            else -> "▤"
                                        }
                                        Text(glyph, style = MaterialTheme.typography.headlineSmall)
                                        Column(Modifier.weight(1f)) {
                                            Text(row.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(if (row.isDirectory) "Folder" else FileSizeFormatter.format(row.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                TextButton(onClick = { actionEntry = row; renameValue = row.name; transferDestination = row.entryPath; operationError = null; showEntryInfo = false }) { Text("⋮") }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                        }
                    }
                }
                }
            }
        }
    }
    actionEntry?.let { selectedEntry ->
        AlertDialog(
            onDismissRequest = { if (!operationBusy) actionEntry = null },
            title = { Text(selectedEntry.name) },
            text = {
                Column {
                    OutlinedTextField(renameValue, { renameValue = it }, label = { Text(if (selectedEntry.isDirectory) "Nama folder baru" else "Nama file baru") }, singleLine = true)
                    OutlinedTextField(
                        transferDestination,
                        { transferDestination = it },
                        label = { Text("Path tujuan di dalam APK") },
                        supportingText = { Text("Contoh: res/drawable/icon.png atau assets/folder/") },
                        singleLine = true
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(enabled = !operationBusy && transferDestination.isNotBlank(), onClick = {
                            operationBusy = true
                            scope.launch {
                                runCatching { ApkArchiveEditor.copyEntry(path, selectedEntry.entryPath, transferDestination.trim()) }
                                    .onSuccess { actionEntry = null; onModified(it) }
                                    .onFailure { operationError = it.message ?: "Gagal menyalin entri" }
                                operationBusy = false
                            }
                        }) { Text("SALIN") }
                        TextButton(enabled = !operationBusy && transferDestination.isNotBlank(), onClick = {
                            operationBusy = true
                            scope.launch {
                                runCatching { ApkArchiveEditor.moveEntry(path, selectedEntry.entryPath, transferDestination.trim()) }
                                    .onSuccess { actionEntry = null; onModified(it) }
                                    .onFailure { operationError = it.message ?: "Gagal memindahkan entri" }
                                operationBusy = false
                            }
                        }) { Text("PINDAHKAN") }
                    }
                    TextButton(onClick = { showEntryInfo = !showEntryInfo }) { Text(if (showEntryInfo) "SEMBUNYIKAN INFO" else "INFO ENTRI") }
                    if (showEntryInfo) {
                        val compression = when (selectedEntry.method) {
                            0 -> "Stored (tanpa kompresi)"
                            8 -> "Deflate"
                            -1 -> "Informasi folder turunan tidak tersedia"
                            else -> "Metode ${selectedEntry.method}"
                        }
                        val ratio = if (selectedEntry.size > 0L && selectedEntry.compressedSize >= 0L) {
                            "%.1f%%".format(java.util.Locale.US, (1.0 - selectedEntry.compressedSize.toDouble() / selectedEntry.size.toDouble()) * 100.0)
                        } else "Tidak tersedia"
                        Text("Path: ${selectedEntry.entryPath}", style = MaterialTheme.typography.bodySmall)
                        Text("Ukuran asli: ${FileSizeFormatter.format(selectedEntry.size)}", style = MaterialTheme.typography.bodySmall)
                        Text("Ukuran terkompresi: ${FileSizeFormatter.format(selectedEntry.compressedSize)}", style = MaterialTheme.typography.bodySmall)
                        Text("Penghematan: $ratio", style = MaterialTheme.typography.bodySmall)
                        Text("CRC-32: ${if (selectedEntry.crc >= 0L) "%08X".format(selectedEntry.crc) else "Tidak tersedia"}", style = MaterialTheme.typography.bodySmall)
                        Text("Kompresi: $compression", style = MaterialTheme.typography.bodySmall)
                        val timeText = if (selectedEntry.modifiedTime > 0L) java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(selectedEntry.modifiedTime)) else "Tidak tersedia"
                        Text("Waktu arsip: $timeText", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(enabled = !operationBusy && renameValue.isNotBlank(), onClick = {
                        operationBusy = true
                        scope.launch {
                            runCatching {
                                val normalized = selectedEntry.entryPath.trimEnd('/')
                                val parent = normalized.substringBeforeLast("/", "")
                                val suffix = if (selectedEntry.isDirectory) "/" else ""
                                val target = (if (parent.isEmpty()) "" else "$parent/") + renameValue.trim().trim('/') + suffix
                                ApkArchiveEditor.renameEntry(path, selectedEntry.entryPath, target)
                            }.onSuccess { actionEntry = null; onModified(it) }
                                .onFailure { operationError = it.message ?: "Gagal mengganti nama" }
                            operationBusy = false
                        }
                    }) { Text(if (selectedEntry.isDirectory) "GANTI NAMA FOLDER" else "GANTI NAMA FILE") }
                    TextButton(enabled = !operationBusy, onClick = { confirmArchiveDelete = true }) { Text(if (selectedEntry.isDirectory) "HAPUS FOLDER DARI APK" else "HAPUS DARI APK") }
                    TextButton(enabled = !operationBusy, onClick = {
                        operationBusy = true
                        scope.launch {
                            runCatching {
                                val destination = File(File(path).parentFile, "XHMOOD_Extracted")
                                ApkArchiveEditor.extractEntry(path, selectedEntry.entryPath, destination)
                            }.onSuccess { operationError = "Diekstrak ke: " + it.absolutePath }
                                .onFailure { operationError = it.message ?: "Gagal mengekstrak file" }
                            operationBusy = false
                        }
                    }) { Text(if (selectedEntry.isDirectory) "EKSTRAK FOLDER" else "EKSTRAK FILE") }
                    operationError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = { TextButton(onClick = { if (!operationBusy) actionEntry = null }) { Text("SELESAI") } }
        )
    }
    if (confirmArchiveDelete) {
        AlertDialog(
            onDismissRequest = { if (!operationBusy) confirmArchiveDelete = false },
            title = { Text("Konfirmasi penghapusan") },
            text = { Text("Hapus ${actionEntry?.name ?: "entri terpilih"} dari APK hasil? APK sumber tidak akan ditimpa.") },
            confirmButton = {
                TextButton(enabled = !operationBusy, onClick = {
                    confirmArchiveDelete = false
                    operationBusy = true
                    val targetEntry = actionEntry
                    if (targetEntry != null) {
                        scope.launch {
                            runCatching { ApkArchiveEditor.deleteEntry(path, targetEntry.entryPath) }
                                .onSuccess { actionEntry = null; onModified(it) }
                                .onFailure { operationError = it.message ?: "Gagal menghapus entri" }
                            operationBusy = false
                        }
                    } else operationBusy = false
                }) { Text("HAPUS") }
            },
            dismissButton = { TextButton(onClick = { confirmArchiveDelete = false }) { Text("BATAL") } }
        )
    }
}

@Composable
private fun ArchiveEntryEditorDialog(
    apkPath: String,
    entryName: String,
    onDismiss: () -> Unit,
    onSaved: (File) -> Unit
) {
    val scope = rememberCoroutineScope()
    var content by remember(apkPath, entryName) { mutableStateOf("") }
    var hexContent by remember(apkPath, entryName) { mutableStateOf("") }
    var isHex by remember(apkPath, entryName) { mutableStateOf(false) }
    var loading by remember(apkPath, entryName) { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var error by remember(apkPath, entryName) { mutableStateOf<String?>(null) }
    var preview by remember(apkPath, entryName) { mutableStateOf<String?>(null) }
    var imagePreview by remember(apkPath, entryName) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var previewTitle by remember(apkPath, entryName) { mutableStateOf("Pratinjau HEX") }
    var binaryXml by remember(apkPath, entryName) { mutableStateOf(false) }
    var xmlLoaded by remember(apkPath, entryName) { mutableStateOf(false) }
    var showStringResources by remember(apkPath, entryName) { mutableStateOf(false) }

    LaunchedEffect(apkPath, entryName) {
        val extension = entryName.substringAfterLast('.', "").lowercase()
        when {
            extension == "xml" -> {
                binaryXml = true
                previewTitle = "Binary XML • hasil decode"
                runCatching { withContext(Dispatchers.IO) { BinaryResourceTool.decodeXml(apkPath, entryName) } }
                    .onSuccess { content = it; xmlLoaded = true }
                    .onFailure { error = it.message ?: "Binary XML tidak dapat didekode" }
            }
            extension == "arsc" -> {
                previewTitle = "Tabel resource terstruktur"
                runCatching { withContext(Dispatchers.IO) { BinaryResourceTool.inspectResourceTable(apkPath).asText() } }
                    .onSuccess { preview = it }
                    .onFailure { error = it.message ?: "resources.arsc tidak dapat dibaca" }
            }
            extension in setOf("png", "jpg", "jpeg", "webp", "bmp", "gif") -> {
                runCatching { ApkArchiveEditor.readImageEntry(apkPath, entryName) }
                    .onSuccess { imagePreview = it }
                    .onFailure { error = it.message ?: "Gambar tidak dapat dibuka" }
            }
            else -> {
                runCatching { ApkArchiveEditor.readTextEntry(apkPath, entryName) }
                    .onSuccess { content = it }
                    .onFailure {
                        runCatching { ApkArchiveEditor.readHexData(apkPath, entryName) }
                            .onSuccess { hexContent = it; isHex = true }
                            .onFailure {
                                runCatching { ApkArchiveEditor.readHexPreview(apkPath, entryName) }
                                    .onSuccess { preview = it }
                                    .onFailure { error = it.message ?: "File tidak dapat dibuka" }
                            }
                    }
            }
        }
        loading = false
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(entryName.substringAfterLast('/')) },
        text = {
            Column {
                Text(entryName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                when {
                    loading -> Text("Membuka file…")
                    error != null -> Text(error ?: "File tidak dapat dibuka")
                    imagePreview != null -> {
                        Text("Pratinjau gambar • " + imagePreview!!.width + " × " + imagePreview!!.height, style = MaterialTheme.typography.labelMedium)
                        Image(
                            bitmap = imagePreview!!.asImageBitmap(),
                            contentDescription = entryName,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                            contentScale = ContentScale.Fit
                        )
                    }
                    binaryXml && xmlLoaded -> {
                        Text("XML hasil decode • edit lalu simpan untuk membangun ulang binary XML", style = MaterialTheme.typography.labelMedium)
                        OutlinedTextField(
                            value = content,
                            onValueChange = { content = it },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 420.dp),
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                            label = { Text("Sumber XML") }
                        )
                    }
                    preview != null -> {
                        Text(previewTitle, style = MaterialTheme.typography.labelMedium)
                        if (entryName.substringAfterLast('.', "").equals("arsc", true)) {
                            TextButton(onClick = { showStringResources = true }) {
                                Text("BUKA EDITOR RESOURCE")
                            }
                        }
                        val scroll = androidx.compose.foundation.rememberScrollState()
                        Text(preview ?: "", modifier = Modifier.heightIn(max = 360.dp).verticalScroll(scroll), style = MaterialTheme.typography.bodySmall)
                    }
                    isHex -> OutlinedTextField(
                        value = hexContent,
                        onValueChange = { hexContent = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 420.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                        label = { Text("HEX bytes (pisahkan dengan spasi)") }
                    )
                    else -> OutlinedTextField(
                        value = content,
                        onValueChange = { content = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 420.dp),
                        textStyle = MaterialTheme.typography.bodySmall,
                        label = { Text("Isi file UTF-8") }
                    )
                }
                if (saving) Text("Menyimpan perubahan ke salinan APK…", style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = onDismiss, enabled = !saving) { Text("BATAL") }
                TextButton(
                    onClick = {
                        saving = true
                        scope.launch {
                            runCatching {
                                when {
                                    binaryXml -> BinaryResourceTool.replaceXmlEntry(apkPath, entryName, content)
                                    isHex -> ApkArchiveEditor.replaceHexEntry(apkPath, entryName, hexContent)
                                    else -> ApkArchiveEditor.replaceTextEntry(apkPath, entryName, content)
                                }
                            }.onSuccess { onSaved(it) }
                                .onFailure { error = it.message ?: "Gagal menyimpan"; saving = false }
                        }
                    },
                    enabled = !loading && error == null && preview == null && imagePreview == null && (!binaryXml || xmlLoaded) && !saving
                ) { Text("SIMPAN APK") }
            }
        }
    )
    if (showStringResources) {
        StringResourceEditorDialog(
            apkPath = apkPath,
            onDismiss = { showStringResources = false },
            onSaved = { output -> showStringResources = false; onSaved(output) }
        )
    }
}

@Composable
private fun StringResourceEditorDialog(
    apkPath: String,
    onDismiss: () -> Unit,
    onSaved: (File) -> Unit
) {
    val scope = rememberCoroutineScope()
    var resources by remember(apkPath) { mutableStateOf<List<com.xhmood.filemanager.util.EditableResourceItem>>(emptyList()) }
    var selected by remember(apkPath) { mutableStateOf<com.xhmood.filemanager.util.EditableResourceItem?>(null) }
    var value by remember(apkPath) { mutableStateOf("") }
    var query by remember(apkPath) { mutableStateOf("") }
    var typeFilter by remember(apkPath) { mutableStateOf("Semua") }
    var loading by remember(apkPath) { mutableStateOf(true) }
    var saving by remember(apkPath) { mutableStateOf(false) }
    var error by remember(apkPath) { mutableStateOf<String?>(null) }

    LaunchedEffect(apkPath) {
        runCatching { withContext(Dispatchers.IO) { BinaryResourceTool.listEditableResources(apkPath, 10000) } }
            .onSuccess { resources = it }
            .onFailure { error = it.message ?: "Resource tidak dapat dibaca" }
        loading = false
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(selected?.name ?: "RESOURCE EDITOR") },
        text = {
            Column(Modifier.heightIn(max = 560.dp)) {
                if (selected != null) {
                    TextButton(onClick = { selected = null; value = "" }, enabled = !saving) { Text("← Kembali ke daftar") }
                    Text(selected!!.resourceId + " • " + selected!!.packageName + ":" + selected!!.type + "/" + selected!!.name + " • " + (selected!!.qualifiers.ifBlank { "default" }), style = MaterialTheme.typography.labelSmall)
                    Text("Perubahan hanya diterapkan pada konfigurasi yang ditampilkan di atas.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (selected!!.type == "array") {
                        Text("Array: ubah baris indeks=nilai, tambah elemen dengan +nilai, atau hapus elemen dengan -indeks.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (selected!!.type == "plurals") {
                        Text("Plurals: ubah kategori=nilai, tambah dengan +kategori=nilai, atau hapus dengan -kategori. Kategori: zero, one, two, few, many, other.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (selected!!.type == "style") {
                        Text("Style: ubah nama-atribut=nilai, tambah dengan +nama-atribut=nilai, atau hapus dengan -nama-atribut. Gunakan nama atribut yang dikenali resource table.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (selected!!.type == "attr") {
                        Text("Attr: ubah nilai pilihan dengan nama=nilai, tambah pilihan enum/flag dengan +nama=integer, atau hapus dengan -nama. Baris format wajib dipertahankan.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedTextField(value = value, onValueChange = { value = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp, max = 360.dp), label = { Text("Nilai ${selected!!.type}") })
                } else {
                    OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Cari nama, paket, atau nilai resource") })
                    Text(
                        "Menampilkan hingga 10.000 konfigurasi resource yang didukung.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Semua", "string", "bool", "integer", "color", "float", "dimen", "fraction", "array", "plurals", "style", "attr", "id").forEach { type ->
                            FilterChip(selected = typeFilter == type, onClick = { typeFilter = type }, label = { Text(type) })
                        }
                    }
                    when {
                        loading -> Text("Membaca resources.arsc…")
                        error != null -> Text(error ?: "Gagal membaca resource")
                        resources.isEmpty() -> Text("Tidak ada resource scalar, dimension, fraction, array, plurals, style, attribute, atau ID referensi yang dapat diedit.")
                        else -> LazyColumn(Modifier.weight(1f, fill = false)) {
                            items(resources.filter { (typeFilter == "Semua" || it.type == typeFilter) && (it.name.contains(query, true) || it.packageName.contains(query, true) || it.value.contains(query, true) || it.qualifiers.contains(query, true)) }, key = { it.resourceId + ":" + it.qualifiers }) { item ->
                                TextButton(onClick = { selected = item; value = item.value }, modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(item.name, style = MaterialTheme.typography.bodySmall)
                                        Text(item.resourceId + " • " + (item.qualifiers.ifBlank { "default" }) + " • " + item.value.take(90), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
                if (saving) Text("Menyimpan tabel resource…", style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = {
            TextButton(enabled = selected != null && !saving && error == null, onClick = {
                val item = selected ?: return@TextButton
                saving = true
                scope.launch {
                    runCatching { BinaryResourceTool.updateEditableResource(apkPath, item.packageName, item.type, item.name, item.qualifiers, value) }
                        .onSuccess { onSaved(it) }
                        .onFailure { error = it.message ?: "Gagal menyimpan resource"; saving = false }
                }
            }) { Text("SIMPAN APK") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("TUTUP") } }
    )
}

@Composable
private fun ApkSigningDialog(
    unsignedApkPath: String,
    onDismiss: () -> Unit,
    onSigned: (File) -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var keystoreUri by remember(unsignedApkPath) { mutableStateOf<Uri?>(null) }
    var alias by remember(unsignedApkPath) { mutableStateOf("") }
    var storePassword by remember(unsignedApkPath) { mutableStateOf("") }
    var keyPassword by remember(unsignedApkPath) { mutableStateOf("") }
    var busy by remember(unsignedApkPath) { mutableStateOf(false) }
    var error by remember(unsignedApkPath) { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        keystoreUri = uri
        error = null
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("TANDA TANGANI APK") },
        text = {
            Column(Modifier.heightIn(max = 520.dp)) {
                Text("Pilih keystore milikmu. Kunci dan password tidak disimpan oleh XHMOOD.", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy) {
                    Text(if (keystoreUri == null) "PILIH KEYSTORE" else "GANTI KEYSTORE")
                }
                OutlinedTextField(alias, { alias = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Alias") })
                OutlinedTextField(storePassword, { storePassword = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Password keystore") }, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                OutlinedTextField(keyPassword, { keyPassword = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Password private key") }, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                if (busy) Text("Menandatangani APK…", style = MaterialTheme.typography.labelSmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && keystoreUri != null && alias.isNotBlank() && storePassword.isNotEmpty() && keyPassword.isNotEmpty(),
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                val uri = requireNotNull(keystoreUri)
                                val tempKey = File(context.cacheDir, "xhmood-keystore-temp")
                                context.contentResolver.openInputStream(uri)?.use { source ->
                                    tempKey.outputStream().use { target -> source.copyTo(target) }
                                } ?: error("Keystore tidak dapat dibaca")
                                try {
                                    val unsigned = File(unsignedApkPath)
                                    val output = File(unsigned.parentFile, unsigned.nameWithoutExtension + "_signed.apk")
                                    ApkSigningTool.sign(unsigned, tempKey, storePassword.toCharArray(), alias.trim(), keyPassword.toCharArray(), output)
                                } finally {
                                    tempKey.delete()
                                }
                            }
                        }.onSuccess { onSigned(it) }
                            .onFailure {
                                error = it.message ?: "Penandatanganan gagal"
                                onError(error!!)
                                busy = false
                            }
                    }
                }
            ) { Text("TANDA TANGANI") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("BATAL") } }
    )
}

@Composable
private fun DexStringsDialog(path: String, onDismiss: () -> Unit) {
    var strings by remember(path) { mutableStateOf<List<String>>(emptyList()) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var loading by remember(path) { mutableStateOf(true) }
    LaunchedEffect(path) {
        runCatching { ApkToolkit.findDexStrings(path) }
            .onSuccess { strings = it }
            .onFailure { error = it.message ?: "Pemindaian gagal" }
        loading = false
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("STRING DEX") },
        text = {
            Column {
                Text(File(path).name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                when {
                    loading -> Text("Memindai DEX…")
                    error != null -> Text(error ?: "Kesalahan")
                    strings.isEmpty() -> Text("Tidak ditemukan string yang dapat dibaca.")
                    else -> LazyColumn(Modifier.heightIn(max = 430.dp)) {
                        items(strings, key = { it }) { value ->
                            Text(value, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("TUTUP") } }
    )
}
