package com.xhmood.filemanager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.xhmood.filemanager.ui.DualPaneScreen
class MainActivity:ComponentActivity(){
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  setContent {
   MaterialTheme(colorScheme=lightColorScheme(primary=Color(0xFF007C91),secondary=Color(0xFF26A69A))){
    DualPaneScreen()
   }
  }
 }
}
