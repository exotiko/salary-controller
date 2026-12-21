package br.com.salarycontroller.updates

import org.json.JSONObject

data class UpdateManifest(
    val versionCode: Long,
    val versionName: String,
    val apkFile: String,
    val sha256: String,
    val sizeBytes: Long? = null,
    val notes: String? = null
) {
    fun isNewerThan(currentVersionCode: Long): Boolean = versionCode > currentVersionCode

    companion object {
        private val APK_FILE_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,120}\\.apk$")
        private val SHA256_PATTERN = Regex("^[0-9a-fA-F]{64}$")

        @JvmStatic
        fun parse(json: String): UpdateManifest {
            try {
                val root = JSONObject(json)
                val versionValue = root.opt("versionCode")
                if (versionValue !is Int && versionValue !is Long) {
                    throw IllegalArgumentException("Metadados de atualização inválidos: versionCode.")
                }
                val versionCode = (versionValue as Number).toLong()
                if (versionCode <= 0) {
                    throw IllegalArgumentException("Metadados de atualização inválidos: versionCode.")
                }
                val versionName = (root.opt("versionName") as? String)?.trim()
                if (versionName.isNullOrEmpty()) {
                    throw IllegalArgumentException("Metadados de atualização inválidos: versionName.")
                }
                val apkFile = root.opt("apkFile") as? String
                if (apkFile == null || !APK_FILE_PATTERN.matches(apkFile)) {
                    throw IllegalArgumentException("Metadados de atualização inválidos: apkFile.")
                }
                val sha256 = root.opt("sha256") as? String
                if (sha256 == null || !SHA256_PATTERN.matches(sha256)) {
                    throw IllegalArgumentException("Metadados de atualização inválidos: sha256.")
                }
                var sizeBytes: Long? = null
                if (root.has("sizeBytes") && !root.isNull("sizeBytes")) {
                    val sizeValue = root.opt("sizeBytes")
                    if (sizeValue !is Int && sizeValue !is Long) {
                        throw IllegalArgumentException("Metadados de atualização inválidos: sizeBytes.")
                    }
                    sizeBytes = (sizeValue as Number).toLong()
                    if (sizeBytes <= 0 || sizeBytes > UpdateLimits.MAX_APK_BYTES) {
                        throw IllegalArgumentException("Metadados de atualização inválidos: sizeBytes.")
                    }
                }
                var notes: String? = null
                if (root.has("notes") && !root.isNull("notes")) {
                    val notesValue = root.opt("notes")
                    if (notesValue !is String) {
                        throw IllegalArgumentException("Metadados de atualização inválidos: notes.")
                    }
                    notes = notesValue.trim().takeIf { it.isNotEmpty() }
                }
                return UpdateManifest(
                    versionCode, versionName, apkFile,
                    sha256.lowercase(), sizeBytes, notes
                )
            } catch (e: IllegalArgumentException) {
                throw e
            } catch (e: Exception) {
                throw IllegalArgumentException("Metadados de atualização inválidos.", e)
            }
        }
    }
}

object UpdateLimits {
    const val MAX_APK_BYTES = 100L * 1024 * 1024
    const val MAX_MANIFEST_BYTES = 64 * 1024
    const val CONNECT_TIMEOUT_MS = 10_000
    const val READ_TIMEOUT_MS = 20_000
    const val MANIFEST_CONNECT_TIMEOUT_MS = 1_500
    const val MANIFEST_READ_TIMEOUT_MS = 2_000
}
