package com.xhmood.filemanager.ui
import android.Manifest
import android.os.Build
import android.os.Environment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xhmood.filemanager.data.FileItem
import com.xhmood.filemanager.data.FileRepository
import com.xhmood.filemanager.util.PermissionHelper
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DualPaneScreen(){
 val context=LocalContext.current
 val repo=remember{FileRepository()}
 val scope=rememberCoroutineScope()
 val home=remember{Environment.getExternalStorageDirectory().absolutePath}
 var leftPath by remember{mutableStateOf(home)}
 var rightPath by remember{mutableStateOf(home)}
 var leftFiles by remember{mutableStateOf(emptyList<FileItem>())}
 var rightFiles by remember{mutableStateOf(emptyList<FileItem>())}
 var leftSelected by remember{mutableStateOf(setOf<String>())}
 var rightSelected by remember{mutableStateOf(setOf<String>())}
 var activeLeft by remember{mutableStateOf(true)}
 var hasAccess by remember{mutableStateOf(PermissionHelper.hasStorageAccess(context))}
 var status by remember{mutableStateOf("Izin penyimpanan diperlukan")}
 var askDelete by remember{mutableStateOf(false)}
 val snackbar=remember{SnackbarHostState()}

 fun refresh(){
  scope.launch {
   if(!PermissionHelper.hasStorageAccess(context)){hasAccess=false;status="Berikan izin akses semua file terlebih dahulu.";return@launch}
   hasAccess=true
   runCatching { leftFiles=repo.listFiles(leftPath);rightFiles=repo.listFiles(rightPath) }
    .onSuccess { status="Daftar file diperbarui" }
    .onFailure { status=it.message ?: "Tidak dapat membaca folder" }
   snackbar.showSnackbar(status)
  }
 }
 val settingsLauncher=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){
  hasAccess=PermissionHelper.hasStorageAccess(context)
  if(hasAccess) refresh() else status="Izin akses file belum diberikan."
 }
 val readPermissionLauncher=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
  hasAccess=granted
  if(granted) refresh() else status="Izin penyimpanan ditolak."
 }
 fun requestAccess(){
  if(Build.VERSION.SDK_INT>=30) settingsLauncher.launch(PermissionHelper.storageSettingsIntent(context))
  else readPermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
 }
 LaunchedEffect(Unit){if(hasAccess) refresh() else status="Tekan tombol Beri izin untuk mengakses penyimpanan."}
 LaunchedEffect(leftPath,rightPath,hasAccess){if(hasAccess){
  runCatching{leftFiles=repo.listFiles(leftPath)}.onFailure{status=it.message ?: "Folder kiri gagal dibuka"}
  runCatching{rightFiles=repo.listFiles(rightPath)}.onFailure{status=it.message ?: "Folder kanan gagal dibuka"}
 }}
 fun transfer(move:Boolean){
  val selected=if(activeLeft) leftSelected else rightSelected
  val dest=if(activeLeft) rightPath else leftPath
  scope.launch{
   runCatching {
    selected.forEach { source->repo.run { if(move) move(source,File(dest,File(source).name).absolutePath) else copy(source,File(dest,File(source).name).absolutePath) } }
   }.onSuccess {
    if(activeLeft) leftSelected=emptySet() else rightSelected=emptySet()
    status=if(move) "Pemindahan selesai" else "Penyalinan selesai"
    leftFiles=repo.listFiles(leftPath);rightFiles=repo.listFiles(rightPath)
   }.onFailure{status=it.message ?: "Operasi gagal"}
   snackbar.showSnackbar(status)
  }
 }
 Scaffold(
  topBar={TopAppBar(title={Text("XHMOOD")},actions={
   IconButton(onClick={refresh()}){Icon(Icons.Default.Refresh,"Refresh")}
   IconButton(onClick={activeLeft=!activeLeft}){Icon(Icons.Default.SwapHoriz,"Ganti panel aktif")}
  })},
  snackbarHost={SnackbarHost(snackbar)},
  bottomBar={Row(Modifier.fillMaxWidth().padding(4.dp),horizontalArrangement=Arrangement.SpaceEvenly){
   val count=if(activeLeft) leftSelected.size else rightSelected.size
   TextButton(enabled=count>0,onClick={transfer(false)}){Text("Copy")}
   TextButton(enabled=count>0,onClick={transfer(true)}){Text("Move")}
   TextButton(enabled=count>0,onClick={askDelete=true}){Text("Delete")}
  }}
 ){padding->
  Column(Modifier.fillMaxSize().padding(padding)){
   Text("Panel aktif: "+if(activeLeft) "KIRI" else "KANAN",style=MaterialTheme.typography.labelMedium,modifier=Modifier.padding(8.dp))
   if(!hasAccess){
    Card(Modifier.fillMaxWidth().padding(horizontal=8.dp, vertical=4.dp)){
     Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
      Text("XHMOOD memerlukan izin penyimpanan agar dapat menampilkan dan mengelola file.")
      Button(onClick={requestAccess()},modifier=Modifier.fillMaxWidth()){Text("Beri izin akses file")}
      Text("Android akan membuka halaman izin sistem. Aktifkan “Izinkan akses untuk mengelola semua file”, lalu kembali ke XHMOOD.",style=MaterialTheme.typography.bodySmall)
     }
    }
   }
   Row(Modifier.weight(1f)){
    FilePane("KIRI",leftPath,leftFiles,leftSelected,activeLeft,
     {activeLeft=true},{leftPath=it;leftSelected=emptySet()},
     {p->leftSelected=if(p in leftSelected) leftSelected-p else leftSelected+p},Modifier.weight(1f))
    VerticalDivider()
    FilePane("KANAN",rightPath,rightFiles,rightSelected,!activeLeft,
     {activeLeft=false},{rightPath=it;rightSelected=emptySet()},
     {p->rightSelected=if(p in rightSelected) rightSelected-p else rightSelected+p},Modifier.weight(1f))
   }
  }
 }
 if(askDelete){
  AlertDialog(onDismissRequest={askDelete=false},title={Text("Hapus item?")},
   text={Text("Item terpilih akan dihapus permanen.")},
   confirmButton={TextButton(onClick={
    askDelete=false
    val paths=if(activeLeft) leftSelected else rightSelected
    scope.launch{
     runCatching{paths.forEach{repo.delete(it)}}
      .onSuccess{leftSelected=emptySet();rightSelected=emptySet();leftFiles=repo.listFiles(leftPath);rightFiles=repo.listFiles(rightPath);status="Penghapusan selesai"}
      .onFailure{status=it.message ?: "Gagal menghapus"}
     snackbar.showSnackbar(status)
    }
   }){Text("Hapus")}},
   dismissButton={TextButton(onClick={askDelete=false}){Text("Batal")}})
 }
}

@Composable
private fun FilePane(
 title:String,path:String,files:List<FileItem>,selected:Set<String>,active:Boolean,
 activate:()->Unit,open:(String)->Unit,toggle:(String)->Unit,modifier:Modifier=Modifier
){
 Column(modifier.fillMaxHeight().clickable{activate()}.padding(horizontal=3.dp)){
  Text(title,color=if(active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,style=MaterialTheme.typography.titleSmall)
  Text(path,style=MaterialTheme.typography.labelSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
  TextButton(onClick={File(path).parentFile?.let{open(it.absolutePath)}},enabled=File(path).parentFile!=null){Text(".. Naik")}
  HorizontalDivider()
  LazyColumn{
   items(files,key={it.path}){item->
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
     Checkbox(checked=item.path in selected,onCheckedChange={toggle(item.path)})
     Icon(if(item.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile,null,
      tint=MaterialTheme.colorScheme.primary,modifier=Modifier.size(18.dp))
     Column(Modifier.weight(1f).clickable{
      activate();if(item.isDirectory) open(item.path) else toggle(item.path)
     }.padding(vertical=6.dp,horizontal=3.dp)){
      Text(item.name,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall)
      Text(if(item.isDirectory) "Folder" else item.size.toString()+" B",
       style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
     }
    }
   }
  }
 }
}
