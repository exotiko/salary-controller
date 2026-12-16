package br.com.salarycontroller.updates

import android.content.Context
import android.os.Build
import java.io.File
import java.security.MessageDigest

data class ArchiveIdentity(val packageName: String?, val versionCode: Long?)

object UpdateVerifier {
    const val EXPECTED_PACKAGE = "br.com.salarycontroller"

    @JvmStatic
    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @JvmStatic
    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    @JvmStatic
    fun verifyChecksum(file: File, manifest: UpdateManifest) {
        if (!file.isFile) throw IllegalArgumentException("APK de atualização não encontrado.")
        if (manifest.sizeBytes != null && file.length() != manifest.sizeBytes) {
            throw IllegalArgumentException("O tamanho do APK não corresponde aos metadados.")
        }
        if (!sha256Hex(file).equals(manifest.sha256, ignoreCase = true)) {
            throw IllegalArgumentException("O SHA-256 do APK não corresponde aos metadados.")
        }
    }

    @JvmStatic
    fun verifyIdentity(identity: ArchiveIdentity?, manifest: UpdateManifest, currentVersionCode: Long) {
        if (identity == null || identity.packageName.isNullOrBlank() || identity.versionCode == null) {
            throw IllegalArgumentException("O APK baixado não é um aplicativo válido.")
        }
        if (identity.packageName != EXPECTED_PACKAGE) {
            throw IllegalArgumentException("O APK baixado pertence a outro aplicativo.")
        }
        if (identity.versionCode != manifest.versionCode) {
            throw IllegalArgumentException("A versão do APK não corresponde aos metadados.")
        }
        if (identity.versionCode <= currentVersionCode) {
            throw IllegalArgumentException("A versão do APK não é mais recente que a instalada.")
        }
    }

    @JvmStatic
    fun verifyApk(
        file: File,
        manifest: UpdateManifest,
        currentVersionCode: Long,
        inspect: (File) -> ArchiveIdentity?
    ) {
        verifyChecksum(file, manifest)
        verifyIdentity(inspect(file), manifest, currentVersionCode)
    }

    @JvmStatic
    @Suppress("DEPRECATION")
    fun inspectArchive(context: Context, file: File): ArchiveIdentity? {
        val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0) ?: return null
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        return ArchiveIdentity(info.packageName, code)
    }
}

object AppVersion {
    @JvmStatic
    @Suppress("DEPRECATION")
    fun versionCode(context: Context): Long {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    }

    @JvmStatic
    fun versionName(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
}
