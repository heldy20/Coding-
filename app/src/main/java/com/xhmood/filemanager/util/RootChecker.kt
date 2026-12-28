package com.xhmood.filemanager.util
import java.io.File
object RootChecker {
 // Deteksi binary su saja; tidak menjalankan perintah dengan hak root.
 fun isRootBinaryPresent()=listOf("/system/bin/su","/system/xbin/su","/sbin/su","/system_ext/bin/su").any{File(it).exists()}
}
