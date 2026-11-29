package ru.svoitaxi.client

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class ClientUpdateManager(private val activity: Activity) {
    companion object {
        private const val UPDATE_MANIFEST_URL =
            "https://svoi-taxi24.ru/downloads/client-update.json"
        private const val TRUSTED_HOST = "svoi-taxi24.ru"
        private const val APK_MIME = "application/vnd.android.package-archive"
        private const val PREFS = "svoi_client_update"
        private const val LAST_CHECK_AT = "last_check_at"
        private const val CHECK_INTERVAL_MS = 15L * 60L * 1000L
        private const val CONNECT_TIMEOUT_MS = 7_000
        private const val READ_TIMEOUT_MS = 10_000
    }

    private data class Release(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String,
        val sha256: String,
        val mandatory: Boolean
    )

    private val executor = Executors.newSingleThreadExecutor()
    private val checking = AtomicBoolean(false)
    private var receiverRegistered = false
    private var dialogShowing = false
    private var pendingInstallPermission: Release? = null
    private var downloadingRelease: Release? = null
    private var activeDownloadId = -1L

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id != activeDownloadId) return
            handleDownloadComplete(id)
        }
    }

    fun start() {
        if (receiverRegistered) return
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.registerReceiver(downloadReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            activity.registerReceiver(downloadReceiver, filter)
        }
        receiverRegistered = true
    }

    fun onResume() {
        val pending = pendingInstallPermission
        if (pending != null && activity.packageManager.canRequestPackageInstalls()) {
            pendingInstallPermission = null
            beginDownload(pending)
            return
        }
        checkForUpdate()
    }

    fun stop() {
        if (receiverRegistered) {
            runCatching { activity.unregisterReceiver(downloadReceiver) }
            receiverRegistered = false
        }
        executor.shutdownNow()
    }

    private fun checkForUpdate() {
        if (!checking.compareAndSet(false, true)) return
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = prefs.getLong(LAST_CHECK_AT, 0L)
        if (now - last < CHECK_INTERVAL_MS) {
            checking.set(false)
            return
        }
        prefs.edit().putLong(LAST_CHECK_AT, now).apply()

        executor.execute {
            val release = runCatching { fetchRelease() }.getOrNull()
            checking.set(false)
            if (release == null || release.versionCode.toLong() <= installedVersionCode()) return@execute
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) offerUpdate(release)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun installedVersionCode(): Long {
        val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
    }

    private fun fetchRelease(): Release? {
        val connection = URL(UPDATE_MANIFEST_URL).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.useCaches = false
            connection.setRequestProperty("Cache-Control", "no-cache")
            connection.setRequestProperty("Accept", "application/json")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null

            val json = connection.inputStream.bufferedReader().use { it.readText() }
            val payload = JSONObject(json)
            val versionCode = payload.optInt("versionCode", 0)
            val versionName = payload.optString("versionName", versionCode.toString()).trim()
            val apkUrl = payload.optString("apkUrl", "").trim()
            val sha256 = payload.optString("sha256", "").trim().lowercase()
            val mandatory = payload.optBoolean("mandatory", true)

            if (versionCode <= 0) return null
            if (!isTrustedApkUrl(apkUrl)) return null
            if (!sha256.matches(Regex("^[0-9a-f]{64}$"))) return null
            Release(versionCode, versionName, apkUrl, sha256, mandatory)
        } finally {
            connection.disconnect()
        }
    }

    private fun isTrustedApkUrl(raw: String): Boolean {
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return false
        return uri.scheme == "https" &&
            uri.host.equals(TRUSTED_HOST, ignoreCase = true) &&
            uri.path.orEmpty().startsWith("/downloads/") &&
            uri.path.orEmpty().endsWith(".apk")
    }

    private fun offerUpdate(release: Release) {
        if (dialogShowing || activeDownloadId >= 0L) return
        dialogShowing = true
        val message = if (activity.packageManager.canRequestPackageInstalls()) {
            "Версия ${release.versionName} готова. Обновление сохранит вход и данные приложения."
        } else {
            "Версия ${release.versionName} готова. Android попросит один раз разрешить этому приложению устанавливать обновления."
        }

        val builder = AlertDialog.Builder(activity)
            .setTitle("Обновление «Свои Такси»")
            .setMessage(message)
            .setPositiveButton("Обновить") { _, _ ->
                dialogShowing = false
                requestInstall(release)
            }
            .setOnDismissListener { dialogShowing = false }

        if (release.mandatory) {
            builder.setCancelable(false)
        } else {
            builder.setNegativeButton("Позже") { _, _ -> dialogShowing = false }
        }
        builder.show()
    }

    private fun requestInstall(release: Release) {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            pendingInstallPermission = release
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}")
            )
            runCatching { activity.startActivity(settingsIntent) }
                .onFailure {
                    pendingInstallPermission = null
                    showError("Не удалось открыть разрешение на установку обновлений.")
                }
            return
        }
        beginDownload(release)
    }

    private fun beginDownload(release: Release) {
        if (activeDownloadId >= 0L) return
        val manager = activity.getSystemService(DownloadManager::class.java)
        val fileName = "svoi-taxi-client-v${release.versionCode}.apk"
        activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?.let { File(it, fileName) }
            ?.takeIf { it.exists() }
            ?.delete()

        val request = DownloadManager.Request(Uri.parse(release.apkUrl))
            .setTitle("Свои Такси ${release.versionName}")
            .setDescription("Загрузка обновления")
            .setMimeType(APK_MIME)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(activity, Environment.DIRECTORY_DOWNLOADS, fileName)

        downloadingRelease = release
        activeDownloadId = runCatching { manager.enqueue(request) }
            .onFailure {
                downloadingRelease = null
                showError("Не удалось начать загрузку обновления.")
            }
            .getOrDefault(-1L)
    }

    private fun handleDownloadComplete(id: Long) {
        val release = downloadingRelease ?: return
        val manager = activity.getSystemService(DownloadManager::class.java)
        val status = DownloadManager.Query().setFilterById(id).let { query ->
            manager.query(query)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            }
        }

        activeDownloadId = -1L
        downloadingRelease = null
        if (status != DownloadManager.STATUS_SUCCESSFUL) {
            showError("Не удалось скачать обновление.")
            return
        }

        val uri = manager.getUriForDownloadedFile(id)
        if (uri == null) {
            showError("Android не вернул загруженный APK.")
            return
        }

        executor.execute {
            val valid = runCatching { sha256(uri) == release.sha256 }.getOrDefault(false)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (!valid) {
                    showError("Проверка обновления не пройдена. APK не будет установлен.")
                    return@runOnUiThread
                }
                openInstaller(uri)
            }
        }
    }

    private fun sha256(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        activity.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input)
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun openInstaller(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { activity.startActivity(intent) }
            .onFailure { showError("Не удалось открыть системный установщик Android.") }
    }

    private fun showError(message: String) {
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            AlertDialog.Builder(activity)
                .setTitle("Обновление не установлено")
                .setMessage(message)
                .setPositiveButton("ОК", null)
                .show()
        }
    }
}
