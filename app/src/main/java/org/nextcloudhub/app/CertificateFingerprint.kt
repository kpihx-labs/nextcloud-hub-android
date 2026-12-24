package org.nextcloudhub.app

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import java.security.MessageDigest

/** Computes this APK's SHA-256 signing certificate fingerprint at runtime. */
object CertificateFingerprint {
    fun format(bytes: ByteArray): String =
        bytes.joinToString(":") { "%02X".format(it) }

    fun current(context: Context): String? = runCatching {
        val packageManager = context.packageManager
        val signatures: List<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES
            )
            val history = info.signingInfo?.signingCertificateHistory
            history?.toList() ?: emptyList()
        } else {
            @Suppress("DEPRECATION")
            val info = packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNATURES
            )
            @Suppress("DEPRECATION")
            val legacy = info.signatures
            legacy?.toList() ?: emptyList()
        }
        val certificate = signatures.firstOrNull() ?: return@runCatching null
        val digest = MessageDigest.getInstance("SHA-256").digest(certificate.toByteArray())
        format(digest)
    }.getOrNull()
}
