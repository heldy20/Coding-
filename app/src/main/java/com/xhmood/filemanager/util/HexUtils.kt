package com.xhmood.filemanager.util
import java.io.File
object HexUtils {
 fun format(file:File,maxBytes:Int=1048576):String {
  require(file.isFile);val bytes=file.inputStream().use{it.readNBytes(maxBytes)}
  return buildString { bytes.asList().chunked(16).forEachIndexed{index,row->
   append("%08X  ".format(index*16));append(row.joinToString(" "){ "%02X".format(it.toInt() and 255) });append("   ")
   append(row.joinToString(""){val c=it.toInt() and 255;if(c in 32..126)c.toChar().toString() else "."});append('\n')
  };if(file.length()>bytes.size)append("\n[Preview dibatasi: "+maxBytes+" byte]") }
 }
}
