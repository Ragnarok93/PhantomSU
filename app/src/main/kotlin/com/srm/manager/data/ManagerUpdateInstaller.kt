package com.srm.manager.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest

/**
 * Verifies a downloaded Manager APK before any installer handoff. Android still
 * enforces package identity, version and signer checks during installation.
 */
internal object ManagerUpdateInstaller {
    private fun digest(signatures: Array<android.content.pm.Signature>?): List<String> =
        signatures.orEmpty().map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }

    private fun signerDigests(info: SigningInfo?): List<String> {
        if (info == null) return emptyList()
        val current = digest(info.apkContentsSigners)
        return current.ifEmpty { digest(info.signingCertificateHistory) }
    }

    fun currentSignerDigests(context: Context): List<String> {
        val pm = context.packageManager
        val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        return signerDigests(info.signingInfo)
    }

    fun apkSignerDigests(context: Context, apkFile: File): List<String> {
        val archive = context.packageManager.getPackageArchiveInfo(
            apkFile.absolutePath,
            PackageManager.GET_SIGNING_CERTIFICATES,
        ) ?: return emptyList()
        return signerDigests(archive.signingInfo)
    }

    /** Returns null when the APK is an upgrade of this app with a matching signer. */
    fun verifyUpgrade(
        context: Context,
        apkFile: File,
        currentVersionCode: Long,
        currentSigners: List<String> = currentSignerDigests(context),
    ): String? {
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(
            apkFile.absolutePath,
            PackageManager.GET_SIGNING_CERTIFICATES,
        ) ?: return "The downloaded file is not a readable Android package."
        return upgradeRejectionReason(
            installedPackage = context.packageName,
            candidatePackage = archive.packageName,
            currentVersionCode = currentVersionCode,
            candidateVersionCode = archive.longVersionCode,
            currentSigners = currentSigners,
            candidateSigners = signerDigests(archive.signingInfo),
        )
    }

    /** Pure pre-handoff gate used by tests and [verifyUpgrade]. */
    internal fun upgradeRejectionReason(
        installedPackage: String,
        candidatePackage: String?,
        currentVersionCode: Long,
        candidateVersionCode: Long?,
        currentSigners: List<String>,
        candidateSigners: List<String>,
    ): String? {
        if (candidatePackage.isNullOrBlank()) {
            return "The downloaded file is not a readable Android package."
        }
        if (candidatePackage != installedPackage) {
            return "The downloaded package belongs to another application."
        }
        if (candidateVersionCode == null || candidateVersionCode <= currentVersionCode) {
            return "The downloaded package is not newer than the installed Manager."
        }
        val installed = currentSigners.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val candidate = candidateSigners.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (candidate.isEmpty() || installed.isEmpty() || candidate.none { it in installed }) {
            return "The downloaded package signing certificate does not match the installed Manager. " +
                "Install it manually only if you trust the source."
        }
        return null
    }

    fun installerIntent(context: Context, apkFile: File): Intent {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            clipData = android.content.ClipData.newRawUri(apkFile.name, uri)
        }
    }

    fun canRequestInstalls(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun unknownSourcesSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
}
