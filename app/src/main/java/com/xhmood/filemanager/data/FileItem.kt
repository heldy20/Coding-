package com.xhmood.filemanager.data
import java.io.File
data class FileItem(val name:String,val path:String,val isDirectory:Boolean,val size:Long,val lastModified:Long,val extension:String,val permissions:String) {
 companion object { fun from(f:File)=FileItem(f.name,f.absolutePath,f.isDirectory,f.length(),f.lastModified(),f.extension.lowercase(),(if(f.canRead()) "r" else "-")+(if(f.canWrite()) "w" else "-")+(if(f.canExecute()) "x" else "-")) }
}
