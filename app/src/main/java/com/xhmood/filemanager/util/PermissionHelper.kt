package com.xhmood.filemanager.util
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
object PermissionHelper {
 fun hasStorageAccess(c:Context)=if(Build.VERSION.SDK_INT>=30) Environment.isExternalStorageManager() else c.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)==android.content.pm.PackageManager.PERMISSION_GRANTED
 fun storageSettingsIntent(c:Context)=if(Build.VERSION.SDK_INT>=30) Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,Uri.parse("package:"+c.packageName)) else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+c.packageName))
}
