package com.xhmood.filemanager.util
import java.io.*
import java.util.zip.*
object ZipUtils {
 fun compress(files:List<File>,zipFile:File) {
  require(files.isNotEmpty() && !zipFile.exists()){"ZIP kosong atau tujuan sudah ada"}
  ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zip -> files.forEach { f -> require(f.exists()); add(f,f.parentFile ?: f,zip) } }
 }
 private fun add(f:File,root:File,z:ZipOutputStream) {
  val n=f.relativeTo(root).path.replace(File.separatorChar,'/').ifBlank{f.name}
  if(f.isDirectory){z.putNextEntry(ZipEntry(n+"/"));z.closeEntry();f.listFiles()?.forEach{add(it,root,z)}}
  else {z.putNextEntry(ZipEntry(n));FileInputStream(f).use{it.copyTo(z)};z.closeEntry()}
 }
 fun extract(zipFile:File,destination:File) {
  require(zipFile.isFile && destination.isDirectory); val base=destination.canonicalFile
  ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { z ->
   while(true){val e=z.nextEntry ?: break;val out=File(base,e.name).canonicalFile
    require(out.path==base.path || out.path.startsWith(base.path+File.separator)){"Path ZIP tidak aman"}
    if(e.isDirectory) out.mkdirs() else {out.parentFile?.mkdirs();require(!out.exists()){"File sudah ada: "+e.name};out.outputStream().use{z.copyTo(it)}}
    z.closeEntry()
   }
  }
 }
}
