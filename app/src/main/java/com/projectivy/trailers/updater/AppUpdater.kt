package com.projectivy.trailers.updater

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object AppUpdater {

    fun checkForUpdates(activity: Activity, isManual: Boolean) {
        if (isManual) {
            activity.runOnUiThread {
                Toast.makeText(activity, "Comprobando actualizaciones...", Toast.LENGTH_SHORT).show()
            }
        }
        Thread {
            try {
                val updateUrl = "https://raw.githubusercontent.com/todout/trailers-projectivy/main/app/src/main/assets/version.json?t=${System.currentTimeMillis()}"
                val conn = (URL(updateUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    useCaches = false
                }
                val jsonStr = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(jsonStr)

                val remoteVersionCode = json.optInt("versionCode", 1)
                val apkUrl = json.optString("apkUrl", "")
                val currentVersionCode = getAppVersionCode(activity)

                if (remoteVersionCode > currentVersionCode && apkUrl.isNotEmpty()) {
                    activity.runOnUiThread {
                        Toast.makeText(activity, "Descargando nueva versión (v${json.optString("versionName", "")})...", Toast.LENGTH_LONG).show()
                    }
                    downloadAndInstallApk(activity, apkUrl)
                } else if (isManual) {
                    val vName = getAppVersionName(activity)
                    activity.runOnUiThread {
                        Toast.makeText(activity, "Tenés la última versión (v$vName)", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                if (isManual) {
                    activity.runOnUiThread {
                        Toast.makeText(activity, "No se pudo comprobar la actualización.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }.start()
    }

    fun getAppVersionName(activity: Activity): String {
        return try {
            activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "3.0"
        } catch (_: Exception) {
            "3.0"
        }
    }

    private fun getAppVersionCode(activity: Activity): Long {
        return try {
            val pInfo = activity.packageManager.getPackageInfo(activity.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pInfo.versionCode.toLong()
            }
        } catch (_: Exception) {
            1L
        }
    }

    private fun downloadAndInstallApk(activity: Activity, apkUrl: String) {
        try {
            val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android TV)")
                connectTimeout = 15000
                readTimeout = 20000
            }

            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                activity.runOnUiThread {
                    Toast.makeText(activity, "APK aún no disponible en GitHub (HTTP ${conn.responseCode})", Toast.LENGTH_LONG).show()
                }
                return
            }

            val downloadDir = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            val apkFile = File(downloadDir, "app-update.apk")
            if (apkFile.exists()) apkFile.delete()

            conn.inputStream.use { input ->
                FileOutputStream(apkFile).use { output ->
                    val buffer = ByteArray(8192)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                    }
                }
            }

            activity.runOnUiThread { installApkFile(activity, apkFile) }
        } catch (e: Exception) {
            e.printStackTrace()
            activity.runOnUiThread {
                Toast.makeText(activity, "Error descargando actualización: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun installApkFile(activity: Activity, apkFile: File) {
        try {
            val apkUri: Uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(activity, "Error al abrir instalador de APK.", Toast.LENGTH_SHORT).show()
        }
    }
}
