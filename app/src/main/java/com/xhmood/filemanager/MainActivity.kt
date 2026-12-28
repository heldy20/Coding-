package com.xhmood.filemanager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import com.xhmood.filemanager.ui.DualPaneScreen
class MainActivity:ComponentActivity(){
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  window.statusBarColor=android.graphics.Color.rgb(18,18,18)
  window.navigationBarColor=android.graphics.Color.rgb(18,18,18)
  setContent {
   MaterialTheme(colorScheme=darkColorScheme(
    primary=Color(0xFF9CFF00),secondary=Color(0xFFB7B7B7),
    background=Color(0xFF171717),surface=Color(0xFF242424),
    surfaceVariant=Color(0xFF303030),onBackground=Color(0xFFF2F2F2),
    onSurface=Color(0xFFF2F2F2),outlineVariant=Color(0xFF454545)
   )) { DualPaneScreen() }
  }
 }
}
