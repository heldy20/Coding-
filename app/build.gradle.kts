plugins {
 id("com.android.application")
 id("org.jetbrains.kotlin.android")
 id("org.jetbrains.kotlin.plugin.compose")
 id("com.google.devtools.ksp")
}
android { namespace = "com.xhmood.filemanager"; compileSdk = 35
 defaultConfig { applicationId = "com.xhmood.filemanager"; minSdk = 24; targetSdk = 34; versionCode = 1; versionName = "1.0.0" }
}
kotlin { jvmToolchain(17) }
dependencies {
 implementation("androidx.core:core-ktx:1.15.0")
 implementation("androidx.activity:activity-compose:1.9.3")
 implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
 implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
 implementation("androidx.compose.ui:ui:1.7.6")
 implementation("androidx.compose.ui:ui-tooling-preview:1.7.6")
 implementation("androidx.compose.material3:material3:1.3.1")
 implementation("androidx.compose.material:material-icons-extended:1.7.6")
 implementation("androidx.navigation:navigation-compose:2.8.5")
 implementation("androidx.documentfile:documentfile:1.0.1")
 implementation("androidx.room:room-runtime:2.6.1")
 implementation("androidx.room:room-ktx:2.6.1")
 ksp("androidx.room:room-compiler:2.6.1")
 implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
 // DEX disassembly and assembly support for authorized APK projects.
 implementation("org.smali:dexlib2:2.5.2")
 implementation("org.smali:baksmali:2.5.2")
 implementation("org.smali:smali:2.5.2")
 // Official APK signing library; uses a keystore supplied by the app owner.
 implementation("com.android.tools.build:apksig:8.7.3")
 // Binary Android XML and resources.arsc decoding/encoding library.
 implementation("io.github.reandroid:ARSCLib:1.4.0")
 debugImplementation("androidx.compose.ui:ui-tooling:1.7.6")
}
