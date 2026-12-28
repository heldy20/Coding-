package com.xhmood.filemanager.util

import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate

/** Signs a rebuilt APK with a keystore explicitly selected by its owner. */
object ApkSigningTool {
    suspend fun sign(
        unsignedApk: File,
        keystoreFile: File,
        storePassword: CharArray,
        keyAlias: String,
        keyPassword: CharArray,
        outputApk: File
    ): File = withContext(Dispatchers.IO) {
        require(unsignedApk.isFile) { "APK input tidak ditemukan" }
        require(keystoreFile.isFile) { "File keystore tidak ditemukan" }
        require(unsignedApk.canonicalFile != outputApk.canonicalFile) { "File output harus berbeda dari input" }
        require(keyAlias.isNotBlank()) { "Alias sertifikat wajib diisi" }
        outputApk.parentFile?.let { require(it.exists() || it.mkdirs()) { "Folder output tidak dapat dibuat" } }

        val keyStoreType = if (keystoreFile.extension.equals("p12", true) || keystoreFile.extension.equals("pfx", true)) "PKCS12" else "JKS"\n        val keyStore = KeyStore.getInstance(keyStoreType)
        FileInputStream(keystoreFile).use { keyStore.load(it, storePassword) }
        val privateKey = keyStore.getKey(keyAlias, keyPassword) as? PrivateKey
            ?: error("Alias tidak berisi private key")
        val certificate = keyStore.getCertificate(keyAlias) as? X509Certificate
            ?: error("Sertifikat X.509 tidak ditemukan untuk alias ini")

        val signer = ApkSigner.SignerConfig.Builder(
            keyAlias,
            privateKey,
            listOf(certificate)
        ).build()

        ApkSigner.Builder(listOf(signer))
            .setInputApk(unsignedApk)
            .setOutputApk(outputApk)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .build()
            .sign()

        require(outputApk.isFile && outputApk.length() > 0L) { "APK bertanda tangan tidak terbentuk" }
        val verification = ApkVerifier.Builder(outputApk).build().verify()
        require(verification.isVerified) { "Verifikasi tanda tangan APK gagal" }
        outputApk
    }
}
