package com.xhmood.filemanager.data
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
class FileRepository {
 suspend fun listFiles(path:String):List<FileItem> = withContext(Dispatchers.IO) {
  val dir=File(path); require(dir.isDirectory && dir.canRead()) { "Folder tidak dapat dibaca: "+path }
  (dir.listFiles() ?: emptyArray()).map(FileItem::from).sortedWith(compareBy<FileItem>{!it.isDirectory}.thenBy{it.name.lowercase()})
 }
 suspend fun copy(src:String,dst:String) = withContext(Dispatchers.IO) {
  val s=File(src); val d=File(dst); require(s.exists()){"Sumber tidak ditemukan"}; require(!d.exists()){"Tujuan sudah ada"}
  require(!d.canonicalPath.startsWith(s.canonicalPath+File.separator)){"Tujuan di dalam sumber"}; copyRec(s,d)
 }
 suspend fun move(src:String,dst:String) = withContext(Dispatchers.IO) {
  val s=File(src); val d=File(dst); require(s.exists()){"Sumber tidak ditemukan"}; require(!d.exists()){"Tujuan sudah ada"}
  require(!d.canonicalPath.startsWith(s.canonicalPath+File.separator)){"Tujuan di dalam sumber"}
  d.parentFile?.let { require(it.exists() || it.mkdirs()) }
  if(!s.renameTo(d)){ copyRec(s,d); if(!s.deleteRecursively()) throw IOException("Salinan berhasil, sumber gagal dihapus") }
 }
 suspend fun delete(path:String) = withContext(Dispatchers.IO) { val f=File(path); require(f.exists() && f.deleteRecursively()){"Gagal menghapus file"} }
 suspend fun rename(path:String,newName:String) = withContext(Dispatchers.IO) {
  require(newName.isNotBlank() && newName!="." && newName!=".." && !newName.contains('/'))
  val s=File(path); val d=File(s.parentFile,newName); require(!d.exists() && s.renameTo(d)){"Gagal mengubah nama"}
 }
 suspend fun createFolder(parent:String,name:String) = withContext(Dispatchers.IO) {
  require(name.isNotBlank() && name!="." && name!=".." && !name.contains('/')); require(File(parent,name).mkdir()){"Folder gagal dibuat"}
 }
 suspend fun search(root:String,query:String,extension:String?=null):List<FileItem> = withContext(Dispatchers.IO) {
  val base=File(root); require(base.isDirectory && base.canRead()); val ext=extension?.trim()?.removePrefix(".")?.lowercase()?.takeIf{it.isNotEmpty()}
  base.walkTopDown().filter { f -> (query.isBlank() || f.name.contains(query,true)) && (ext==null || (f.isFile && f.extension.equals(ext,true))) }.map(FileItem::from).toList()
 }
 private fun copyRec(s:File,d:File) {
  if(s.isDirectory){ if(!d.mkdirs() && !d.isDirectory) throw IOException("Gagal membuat "+d.path); s.listFiles()?.forEach{copyRec(it,File(d,it.name))} }
  else { d.parentFile?.mkdirs(); s.inputStream().use{input->d.outputStream().use{output->input.copyTo(output)}} }
 }
}
