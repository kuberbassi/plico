package com.plico.app

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.app.NotificationCompat
import androidx.work.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * RFC 8252 localhost loopback OAuth2 PKCE flow via Chrome Custom Tabs — exact same Desktop OAuth
 * client (`PLICO_GOOGLE_CLIENT_ID` / `PLICO_GOOGLE_CLIENT_SECRET`) as Windows, so Android & Windows
 * share the same private Google Drive `appDataFolder` without Play Services SHA-1 mismatch issues.
 */
object Drive {
    private const val GOOGLE_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
    private const val GOOGLE_TOKEN_URL = "https://oauth2.googleapis.com/token"
    private const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.appdata"

    private val oauthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val oauthExchangeMutex = Mutex()
    private var activeOAuthJob: Job? = null
    private var activeLoopbackSocket: ServerSocket? = null

    private data class PendingOAuthExchange(
        val appContext: Context,
        val code: String,
        val verifier: String,
        val redirectUri: String,
        val onConnected: () -> Unit,
        val onError: (String) -> Unit,
    )

    private val pendingOAuth = AtomicReference<PendingOAuthExchange?>(null)

    fun enabled(context: Context) = context.getSharedPreferences("plico", Context.MODE_PRIVATE).getBoolean("drive", false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences("plico", Context.MODE_PRIVATE).edit().putBoolean("drive", enabled).apply()
        if (enabled) schedule(context) else WorkManager.getInstance(context).cancelUniqueWork("plico-sync")
    }

    fun cancelPendingOAuth() {
        runCatching { activeLoopbackSocket?.close() }
        activeLoopbackSocket = null
        activeOAuthJob?.cancel()
        activeOAuthJob = null
        pendingOAuth.set(null)
    }

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("plico-sync", ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    private fun bundledClientId(): String = BuildConfig.PLICO_GOOGLE_CLIENT_ID.trim()
    private fun bundledClientSecret(): String = BuildConfig.PLICO_GOOGLE_CLIENT_SECRET.trim()

    fun launchOneClickSignIn(
        activityContext: Context,
        onConnected: () -> Unit,
        onError: (String) -> Unit,
    ): Result<Unit> {
        val cid = bundledClientId()
        if (cid.isBlank()) {
            val msg = "Google Drive OAuth is not configured in this build."
            onError(msg)
            return Result.failure(IllegalStateException(msg))
        }

        cancelPendingOAuth()
        val appContext = activityContext.applicationContext

        val socket = runCatching {
            ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))
        }.getOrElse { err ->
            val msg = "Could not open local sign-in listener: ${err.message}"
            onError(msg)
            return Result.failure(err)
        }

        activeLoopbackSocket = socket
        val port = socket.localPort
        val redirectUri = "http://127.0.0.1:$port/oauth2/callback"
        val verifier = generatePkceVerifier()
        val challenge = pkceChallenge(verifier)
        val oauthState = generatePkceVerifier().take(24)

        activeOAuthJob = oauthScope.launch {
            try {
                socket.soTimeout = 180_000
                val client = socket.accept()
                client.use { conn ->
                    val reader = BufferedReader(InputStreamReader(conn.getInputStream()))
                    val requestLine = reader.readLine().orEmpty()
                    val pathWithQuery = requestLine.split(" ").getOrNull(1).orEmpty()
                    val params = parseQueryParams(pathWithQuery.substringAfter("?", ""))

                    val error = params["error"]
                    val code = params["code"]
                    val returnedState = params["state"].orEmpty()
                    val stateOk = MessageDigest.isEqual(
                        returnedState.toByteArray(Charsets.UTF_8),
                        oauthState.toByteArray(Charsets.UTF_8),
                    )
                    val ok = error.isNullOrBlank() && !code.isNullOrBlank() && stateOk
                    val html = buildLoopbackHtml(ok)
                    val htmlBytes = html.toByteArray(Charsets.UTF_8)
                    val response = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: text/html; charset=utf-8\r\n")
                        append("Content-Length: ${htmlBytes.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    conn.getOutputStream().write(response.toByteArray(Charsets.UTF_8))
                    conn.getOutputStream().write(htmlBytes)
                    conn.getOutputStream().flush()

                    if (!ok) {
                        val reason = when {
                            !error.isNullOrBlank() && error == "access_denied" -> "Google sign-in was cancelled."
                            !error.isNullOrBlank() -> "Google sign-in failed ($error)."
                            else -> "Google sign-in verification failed. Please try again."
                        }
                        withContext(Dispatchers.Main) { onError(reason) }
                        return@launch
                    }

                    pendingOAuth.set(
                        PendingOAuthExchange(
                            appContext = appContext,
                            code = code,
                            verifier = verifier,
                            redirectUri = redirectUri,
                            onConnected = onConnected,
                            onError = onError,
                        ),
                    )
                    // Fallback if browser doesn't auto-return to com.plico.app:/oauth2redirect
                    oauthScope.launch {
                        delay(1_400L)
                        completePendingOAuth()
                    }
                }
            } catch (err: Exception) {
                val msg = when {
                    err.message?.contains("Socket closed", true) == true -> "Google sign-in was cancelled."
                    err is SocketTimeoutException -> "Google sign-in timed out. Please try again."
                    else -> err.message?.takeIf { it.isNotBlank() } ?: "Google Drive sign-in failed."
                }
                withContext(Dispatchers.Main) { onError(msg) }
            } finally {
                runCatching { socket.close() }
                if (activeLoopbackSocket === socket) activeLoopbackSocket = null
            }
        }

        val authUri = Uri.parse(GOOGLE_AUTH_URL).buildUpon()
            .appendQueryParameter("client_id", cid)
            .appendQueryParameter("redirect_uri", redirectUri)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", DRIVE_SCOPE)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent")
            .appendQueryParameter("state", oauthState)
            .build()

        return runCatching {
            CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(activityContext, authUri)
        }.recoverCatching {
            val browserIntent = Intent(Intent.ACTION_VIEW, authUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activityContext.startActivity(browserIntent)
        }.onFailure { err ->
            cancelPendingOAuth()
            val msg = err.message?.takeIf { it.isNotBlank() } ?: "Could not open browser for Google sign-in."
            onError(msg)
        }
    }

    suspend fun completePendingOAuth() = oauthExchangeMutex.withLock {
        val pending = pendingOAuth.getAndSet(null) ?: return@withLock
        withContext(Dispatchers.IO) {
            // Brief settle pause so Android finishes foreground network/DNS handoff after Custom Tab closes.
            delay(250L)
            runCatching {
                val tokenJson = exchangeCodeForTokens(pending.appContext, pending.code, pending.verifier, pending.redirectUri)
                val accessToken = tokenJson.optString("access_token")
                val refreshToken = tokenJson.optString("refresh_token")
                if (accessToken.isBlank() || refreshToken.isBlank()) {
                    throw IllegalStateException("Google did not return offline access. Please try again and allow permission.")
                }
                Core.call(
                    pending.appContext,
                    "drive_config",
                    obj(
                        "clientId" to bundledClientId(),
                        "clientSecret" to bundledClientSecret(),
                        "refreshToken" to refreshToken,
                        "accessToken" to accessToken,
                    ),
                )
                Core.call(pending.appContext, "sync")
                Reminders.schedule(pending.appContext)
                setEnabled(pending.appContext, true)
            }.onSuccess {
                withContext(Dispatchers.Main) { pending.onConnected() }
            }.onFailure { err ->
                setEnabled(pending.appContext, false)
                val msg = err.message?.takeIf { it.isNotBlank() } ?: "Couldn't finish Google Drive connection."
                withContext(Dispatchers.Main) { pending.onError(msg) }
            }
        }
    }

    fun sync(context: Context) {
        val cid = bundledClientId()
        val secret = bundledClientSecret()
        if (cid.isNotBlank()) {
            Core.call(context, "drive_config", obj("clientId" to cid, "clientSecret" to secret))
        }
        Core.call(context, "sync")
        Reminders.schedule(context)
    }

    private fun buildHttpClient(context: Context): OkHttpClient {
        val appContext = context.applicationContext
        val resilientDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val activeNet = cm?.activeNetwork
                if (activeNet != null) {
                    val resolved = runCatching { activeNet.getAllByName(hostname).toList() }.getOrNull()
                    if (!resolved.isNullOrEmpty()) return resolved
                }
                return Dns.SYSTEM.lookup(hostname)
            }
        }
        return OkHttpClient.Builder()
            .dns(resilientDns)
            .retryOnConnectionFailure(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private fun isNetworkAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun executeWithRetry(context: Context, http: OkHttpClient, request: Request, maxAttempts: Int = 4): Response {
        var lastError: IOException? = null
        val delaysMs = longArrayOf(450L, 1000L, 1800L, 2800L)
        for (attempt in 0 until maxAttempts) {
            if (!isNetworkAvailable(context) && attempt == maxAttempts - 1) {
                throw IOException("No internet connection. Check Wi-Fi or mobile data and try again.")
            }
            try {
                return http.newCall(request).execute()
            } catch (e: IOException) {
                val isTransient = e is UnknownHostException || e is SocketTimeoutException || e is ConnectException
                lastError = e
                if (!isTransient || attempt == maxAttempts - 1) break
                runCatching { http.connectionPool.evictAll() }
                runCatching { Thread.sleep(delaysMs.getOrElse(attempt) { 1500L }) }
            }
        }
        val err = lastError
        if (err is UnknownHostException) {
            throw IOException("Could not reach Google servers (DNS unavailable). Check your connection and retry.", err)
        }
        throw err ?: IOException("Network request failed. Please try again.")
    }

    private fun exchangeCodeForTokens(context: Context, code: String, verifier: String, redirectUri: String): JSONObject {
        val http = buildHttpClient(context)
        val cid = bundledClientId()
        val secret = bundledClientSecret()
        val form = FormBody.Builder()
            .add("client_id", cid)
            .add("code", code)
            .add("code_verifier", verifier)
            .add("grant_type", "authorization_code")
            .add("redirect_uri", redirectUri)
            .apply { if (secret.isNotBlank()) add("client_secret", secret) }
            .build()
        val req = Request.Builder().url(GOOGLE_TOKEN_URL).post(form).build()
        return executeWithRetry(context, http, req).use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Google sign-in failed (${resp.code}). Please try again.")
            }
            JSONObject(raw)
        }
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else URLDecoder.decode(pair.substring(0, idx), "UTF-8") to
                URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
        }.toMap()
    }

    private fun generatePkceVerifier(): String {
        val bytes = ByteArray(48)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun pkceChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun buildLoopbackHtml(success: Boolean): String = if (success) {
        """
        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <meta http-equiv="refresh" content="0;url=com.plico.app:/oauth2redirect?done=1">
        <script>setTimeout(function(){window.location.replace("com.plico.app:/oauth2redirect?done=1");},60);</script>
        <style>body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#151722;color:#F4F4F6;font-family:system-ui,sans-serif;text-align:center;padding:24px}.card{background:#1C1C20;border:1px solid rgba(255,255,255,.12);border-radius:24px;padding:28px;max-width:340px}h2{margin:0 0 8px;color:#6D98FA}p{color:#B4B4BD;font-size:14px}a{display:inline-block;margin-top:16px;padding:10px 22px;border-radius:99px;background:#3B6EF5;color:#fff;text-decoration:none;font-weight:700;font-size:14px}</style>
        </head><body><div class="card"><h2>Connected to Plico</h2><p>Finishing Google Drive sync in Plico...</p><a href="com.plico.app:/oauth2redirect?done=1">Return to Plico</a></div></body></html>
        """.trimIndent()
    } else {
        """
        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <style>body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#151722;color:#F4F4F6;font-family:system-ui,sans-serif;text-align:center;padding:24px}.card{background:#1C1C20;border:1px solid rgba(255,255,255,.12);border-radius:24px;padding:28px;max-width:340px}p{color:#B4B4BD;font-size:14px}</style>
        </head><body><div class="card"><h2>Sign-in cancelled</h2><p>You can close this tab and return to Plico.</p></div></body></html>
        """.trimIndent()
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!Drive.enabled(applicationContext)) return@withContext Result.success()
        if (runAttemptCount >= 4) return@withContext Result.failure()
        val prefs = applicationContext.getSharedPreferences("plico", Context.MODE_PRIVATE)
        if (prefs.getLong("sync_backoff_until_ms", 0L) > System.currentTimeMillis()) {
            return@withContext Result.retry()
        }
        try {
            Drive.sync(applicationContext)
            prefs.edit().remove("sync_backoff_until_ms").remove("sync_backoff_streak").apply()
            Result.success()
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            val isAuthError = msg.contains("HTTP 401") ||
                msg.contains("invalid_grant", true) ||
                msg.contains("authorization expired", true) ||
                msg.contains("Connect Google Drive first", true)
            if (isAuthError) {
                prefs.edit().remove("sync_backoff_until_ms").remove("sync_backoff_streak").apply()
                return@withContext Result.failure()
            }
            if (msg.contains("rate limit", true) || msg.contains("HTTP 429") || msg.contains("HTTP 403")) {
                val streak = (prefs.getInt("sync_backoff_streak", 0) + 1).coerceAtMost(6)
                val steps = longArrayOf(60L, 120L, 300L, 600L, 1200L, 1800L)
                val retryAfter = Regex("retry_after=(\\d+)").find(msg)?.groupValues?.get(1)?.toLongOrNull()
                val waitSecs = maxOf(steps[streak - 1], (retryAfter ?: 0L).coerceIn(5L, 1800L))
                prefs.edit()
                    .putInt("sync_backoff_streak", streak)
                    .putLong("sync_backoff_until_ms", System.currentTimeMillis() + waitSecs * 1000L)
                    .apply()
                return@withContext Result.retry()
            }
            Result.retry()
        } finally {
            TodoWidgetProvider.refresh(applicationContext)
        }
    }
}

object Reminders {
    private fun alarmIntent(context: Context) = PendingIntent.getBroadcast(context, 42,
        Intent(context, ReminderReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun schedule(context: Context) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        val pending = alarmIntent(context)
        alarm.cancel(pending)
        val next = Core.list(context).filter { it.kind == "todo" && !it.completed && !it.archived }.mapNotNull { it.reminder }.minOrNull() ?: return
        val time = next.coerceAtLeast(System.currentTimeMillis() + 1000)
        if (Build.VERSION.SDK_INT < 31 || alarm.canScheduleExactAlarms()) alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pending)
        else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pending)
    }
    fun createChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("reminders", "Todo reminders", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Alerts for scheduled Plico todos"
        })
    }
    fun sendTest(context: Context): Boolean {
        createChannel(context)
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        val open = PendingIntent.getActivity(context, 999, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(999, NotificationCompat.Builder(context, "reminders")
            .setSmallIcon(R.drawable.plico_adaptive_monochrome).setContentTitle("Reminders are ready")
            .setContentText("You'll see Plico todo alerts here.").setContentIntent(open).setAutoCancel(true).build())
        return true
    }
    fun deliver(context: Context) {
        createChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val due = (Core.call(context, "due") as JSONArray).items()
        for (item in due) {
            val open = PendingIntent.getActivity(context, item.id.hashCode(), Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            manager.notify(item.id.hashCode(), NotificationCompat.Builder(context, "reminders")
                .setSmallIcon(R.drawable.plico_adaptive_monochrome).setContentTitle(item.displayTitle)
                .setContentText("Plico reminder").setContentIntent(open).setAutoCancel(true).build())
        }
        schedule(context)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Thread { try { Reminders.deliver(context) } finally { pending.finish() } }.start()
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Thread { try { Reminders.schedule(context); if (Drive.enabled(context)) Drive.schedule(context) } finally { pending.finish() } }.start()
    }
}

class BinWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try { Core.call(applicationContext, "purge_bin"); Result.success() } catch (_: Exception) { Result.retry() }
    }
    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<BinWorker>(1, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("plico-bin", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
