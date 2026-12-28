package com.xhmood.filemanager.ui
import android.Manifest
import android.os.Build
import android.os.Environment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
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
 var lp by remember{mutableStateOf(home)}
 var rp by remember{mutableStateOf(home)}
 var lf by remember{mutableStateOf(emptyList<FileItem>())}
 var rf by remember{mutableStateOf(emptyList<FileItem>())}
 var ls by remember{mutableStateOf(setOf<String>())}
 var rs by remember{mutableStateOf(setOf<String>())}
 var left by remember{mutableStateOf(true)}
 var access by remember{mutableStateOf(PermissionHelper.hasStorageAccess(context))}
 var menu by remember{mutableStateOf(false)}
 var deleting by remember{mutableStateOf(false)}
 var status by remember{mutableStateOf("Siap")}
 val snack=remember{SnackbarHostState()}
 fun refresh(){
  scope.launch {
   access=PermissionHelper.hasStorageAccess(context)
   if(access){
    runCatching { lf=repo.listFiles(lp); rf=repo.listFiles(rp) }
     .onFailure { status=it.message ?: "Gagal membaca folder" }
   }
  }
 }
 val settings=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){refresh()}
 val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){refresh()}
 fun askAccess(){if(Build.VERSION.SDK_INT>=30)settings.launch(PermissionHelper.storageSettingsIntent(context)) else permission.launch(Manifest.permission.READ_EXTERNAL_STORAGE)}
 LaunchedEffect(Unit){refresh()}
 LaunchedEffect(lp,rp,access){if(access){runCatching{lf=repo.listFiles(lp);rf=repo.listFiles(rp)}}}
 fun up(){val p=if(left)lp else rp;File(p).parentFile?.let{if(left)lp=it.absolutePath else rp=it.absolutePath}}
 fun transfer(move:Boolean){
  val selected=if(left)ls else rs
  val dest=if(left)rp else lp
  scope.launch{
   runCatching{selected.forEach{src->if(move)repo.move(src,File(dest,File(src).name).absolutePath) else repo.copy(src,File(dest,File(src).name).absolutePath)}}
    .onSuccess{ls=emptySet();rs=emptySet();refresh();status=if(move)"Dipindahkan" else "Disalin"}
    .onFailure{status=it.message?: "Operasi gagal"}
   snack.showSnackbar(status)
  }
 }
 Scaffold(
  containerColor=MaterialTheme.colorScheme.background,
  topBar={TopAppBar(
   title={Column{Text(if(left)lp else rp,maxLines=1,overflow=TextOverflow.Ellipsis);Text("Folder: "+(if(left)lf else rf).count{it.isDirectory}+"  File: "+(if(left)lf else rf).count{!it.isDirectory},style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}},
   navigationIcon={IconButton(onClick={menu=true}){Icon(Icons.Default.Menu,"Menu")}},
   actions={IconButton(onClick={refresh()}){Icon(Icons.Default.Refresh,"Refresh")};IconButton(onClick={left=!left}){Icon(Icons.Default.SwapHoriz,"Tukar panel")};Box{IconButton(onClick={menu=true}){Icon(Icons.Default.MoreVert,"Lainnya")};DropdownMenu(expanded=menu,onDismissRequest={menu=false}){DropdownMenuItem(text={Text("Izin penyimpanan")},onClick={ {menu=false;askAccess()} });DropdownMenuItem(text={Text("Bersihkan pilihan")},onClick={ {menu=false;ls=emptySet();rs=emptySet()} })}}}
  )},
  bottomBar={Surface(color=MaterialTheme.colorScheme.surfaceVariant){Row(Modifier.fillMaxWidth().height(54.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically){IconButton(onClick={up()}){Icon(Icons.Default.ArrowBack,"Kembali")};IconButton(onClick={up()}){Icon(Icons.Default.ArrowForward,"Maju")};IconButton(onClick={ {status="Gunakan tekan lama untuk memilih file"} }){Icon(Icons.Default.Add,"Tambah")};IconButton(onClick={left=!left}){Icon(Icons.Default.SwapHoriz,"Tukar panel")};IconButton(onClick={up()}){Icon(Icons.Default.ArrowUpward,"Naik")}}}},
  snackbarHost={SnackbarHost(snack)}
 ){padding->
  Column(Modifier.fillMaxSize().padding(padding)){
   if(!access)TextButton(onClick={askAccess()},modifier=Modifier.fillMaxWidth()){Text("IZINKAN AKSES PENYIMPANAN")}
   Row(Modifier.weight(1f)){
    Pane("KIRI",lp,lf,ls,left,{left=true},{lp=it;ls=emptySet()},{p->ls=if(p in ls)ls-p else ls+p},Modifier.weight(1f))
    VerticalDivider(color=MaterialTheme.colorScheme.outlineVariant)
    Pane("KANAN",rp,rf,rs,!left,{left=false},{rp=it;rs=emptySet()},{p->rs=if(p in rs)rs-p else rs+p},Modifier.weight(1f))
   }
   Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
    TextButton(enabled=(if(left)ls else rs).isNotEmpty(),onClick={transfer(false)}){Text("Copy")}
    TextButton(enabled=(if(left)ls else rs).isNotEmpty(),onClick={transfer(true)}){Text("Move")}
    TextButton(enabled=(if(left)ls else rs).isNotEmpty(),onClick={deleting=true}){Text("Delete")}
   }
  }
 }
 if(deleting)AlertDialog(onDismissRequest={deleting=false},title={Text("Hapus pilihan?")},text={Text("File yang dipilih akan dihapus.")},confirmButton={TextButton(onClick={
  deleting=false;val chosen=if(left)ls else rs
  scope.launch{runCatching{chosen.forEach{repo.delete(it)}}.onSuccess{ls=emptySet();rs=emptySet();refresh();status="Dihapus"}.onFailure{status=it.message?: "Gagal"};snack.showSnackbar(status)}
 }){Text("Hapus")}},dismissButton={TextButton(onClick={deleting=false}){Text("Batal")}})
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Pane(title:String,path:String,files:List<FileItem>,selected:Set<String>,active:Boolean,activate:()->Unit,open:(String)->Unit,toggle:(String)->Unit,modifier:Modifier=Modifier){
 Column(modifier.fillMaxHeight()){
  Text(title,Modifier.padding(start=9.dp,top=8.dp),style=MaterialTheme.typography.titleSmall,color=if(active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
  Text(path,Modifier.padding(horizontal=9.dp,vertical=3.dp),maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
  Row(Modifier.fillMaxWidth().combinedClickable(onClick={activate()},onLongClick={File(path).parentFile?.let{open(it.absolutePath)}}).padding(9.dp),verticalAlignment=Alignment.CenterVertically){Icon(Icons.Default.FolderOpen,null);Spacer(Modifier.width(9.dp));Text("..")}
  HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
  LazyColumn{items(files,key={it.path}){item->
   val chosen=item.path in selected
   Row(Modifier.fillMaxWidth().combinedClickable(onClick={activate();if(item.isDirectory&&selected.isEmpty())open(item.path)else toggle(item.path)},onLongClick={activate();toggle(item.path)}).padding(horizontal=9.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically){
    Icon(if(item.isDirectory)Icons.Default.Folder else Icons.Default.InsertDriveFile,null,tint=if(item.isDirectory)MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,modifier=Modifier.size(25.dp))
    Spacer(Modifier.width(9.dp))
    Column(Modifier.weight(1f)){Text(item.name,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodyMedium);Text(if(item.isDirectory)"Folder" else item.size.toString()+" B",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    if(chosen)Icon(Icons.Default.Check,null,tint=MaterialTheme.colorScheme.primary)
   }
   HorizontalDivider(color=MaterialTheme.colorScheme.surfaceVariant,thickness=0.5.dp)
  }}
 }
}
