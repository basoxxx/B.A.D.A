package app.bada.rapstudio

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Aggiornamenti automatici dalle release del repo B.A.D.A. Le release di Rap Studio hanno tag
 * "studio-v1.0.N" (quelle di Offtrack sono "v1.0.N"): ognuna delle due app guarda solo le sue.
 * Android chiede sempre una conferma prima di installare, e rifiuta un APK con firma diversa.
 */
object Updater {
    private const val API = "https://api.github.com/repos/basoxxx/B.A.D.A/releases?per_page=40"
    const val TAG_PREFIX = "studio-v"
    val APK_NAME = BuildConfig.APK_NAME  // rapstudio.apk o freemusic.apk, stessa release
    private const val CHECK_EVERY_MS = 6 * 3_600_000L
    const val ACTION_INSTALL_STATUS = "app.bada.rapstudio.INSTALL_STATUS"

    data class Release(val code: Int, val name: String, val apkUrl: String, val notes: String)

    /** "studio-v1.0.57" -> 57; i tag di Offtrack ("v1.0.20") -> null. */
    fun releaseCode(tag: String): Int? =
        if (!tag.startsWith(TAG_PREFIX)) null else tag.substringAfterLast('.').toIntOrNull()

    /** La release più nuova di Rap Studio con l'APK allegato, dalla risposta JSON dell'API GitHub. */
    fun newest(json: String): Release? {
        val arr = JSONArray(json)
        var best: Release? = null
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            if (r.optBoolean("draft") || r.optBoolean("prerelease")) continue
            val code = releaseCode(r.optString("tag_name")) ?: continue
            if (best != null && code <= best.code) continue
            val apk = apkUrl(r) ?: continue
            best = Release(code, r.optString("name", r.optString("tag_name")), apk, r.optString("body"))
        }
        return best
    }

    private fun apkUrl(r: JSONObject): String? {
        val assets = r.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name") == APK_NAME) return a.optString("browser_download_url")
        }
        return null
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)
    fun isEnabled(ctx: Context) = prefs(ctx).getBoolean("enabled", true)
    fun setEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("enabled", on).apply()

    fun pending(ctx: Context): Release? {
        val p = prefs(ctx)
        val code = p.getInt("code", 0)
        val url = p.getString("url", null) ?: return null
        return if (code > BuildConfig.VERSION_CODE) Release(code, p.getString("name", "") ?: "", url, p.getString("notes", "") ?: "") else null
    }

    /** Controlla al massimo ogni 6 ore (o subito se [force]); il risultato arriva sul main thread. */
    fun check(ctx: Context, force: Boolean, onResult: (Release?, String?) -> Unit) {
        val app = ctx.applicationContext
        val p = prefs(app)
        if (!force && (!isEnabled(app) || System.currentTimeMillis() - p.getLong("last_check", 0) < CHECK_EVERY_MS)) {
            onResult(pending(app), null); return
        }
        thread {
            val error = try {
                val conn = URL(API).openConnection() as HttpURLConnection
                conn.connectTimeout = 10_000; conn.readTimeout = 10_000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                val body = try {
                    if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
                    conn.inputStream.bufferedReader().readText()
                } finally { conn.disconnect() }
                val r = newest(body)
                p.edit().putLong("last_check", System.currentTimeMillis()).apply()
                if (r != null) p.edit().putInt("code", r.code).putString("url", r.apkUrl).putString("name", r.name).putString("notes", r.notes).apply()
                null
            } catch (e: Exception) {
                "Controllo aggiornamenti non riuscito: ${e.message}"
            }
            Handler(Looper.getMainLooper()).post { onResult(pending(app), error) }
        }
    }

    /** Scarica l'APK e lo passa al PackageInstaller: Android mostra la richiesta di conferma. */
    fun install(activity: Activity, r: Release, onProgress: (Float) -> Unit, onError: (String) -> Unit) {
        val app = activity.applicationContext
        val main = Handler(Looper.getMainLooper())
        thread {
            try {
                val apk = File(app.cacheDir, APK_NAME)
                val conn = URL(r.apkUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 15_000; conn.readTimeout = 30_000
                try {
                    if (conn.responseCode != 200) error("download HTTP ${conn.responseCode}")
                    val total = conn.contentLengthLong
                    conn.inputStream.use { input ->
                        apk.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (total > 0) main.post { onProgress(done.toFloat() / total) }
                            }
                        }
                    }
                } finally { conn.disconnect() }
                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("rapstudio", 0, apk.length()).use { out ->
                        apk.inputStream().use { it.copyTo(out) }
                        session.fsync(out)
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val status = PendingIntent.getActivity(
                        app, 1, Intent(app, MainActivity::class.java).setAction(ACTION_INSTALL_STATUS), flags,
                    )
                    session.commit(status.intentSender)
                }
                apk.delete()
            } catch (e: Exception) {
                main.post { onError("Aggiornamento non riuscito: ${e.message}") }
            }
        }
    }

    /** Il PackageInstaller risponde con un intent: se serve la conferma dell'utente la mostriamo. */
    fun handleInstallStatus(activity: Activity, intent: Intent): String? {
        if (intent.action != ACTION_INSTALL_STATUS) return null
        return when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                confirm?.let { activity.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                null
            }
            PackageInstaller.STATUS_SUCCESS -> "Aggiornamento installato"
            else -> "Installazione non riuscita: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "errore"}"
        }
    }
}
