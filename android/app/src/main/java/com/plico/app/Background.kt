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
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

object Drive {
    fun enabled(context: Context) = context.getSharedPreferences("plico",Context.MODE_PRIVATE).getBoolean("drive",false)
    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences("plico",Context.MODE_PRIVATE).edit().putBoolean("drive",enabled).apply()
        if (enabled) schedule(context) else WorkManager.getInstance(context).cancelUniqueWork("plico-sync")
    }
    fun request(): AuthorizationRequest = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.appdata"))).build()
    fun schedule(context: Context) {
        val request=PeriodicWorkRequestBuilder<SyncWorker>(15,TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("plico-sync",ExistingPeriodicWorkPolicy.KEEP,request)
    }
    fun sync(context: Context) {
        val auth=Tasks.await(Identity.getAuthorizationClient(context).authorize(request()),30,TimeUnit.SECONDS)
        check(!auth.hasResolution()) { "Google Drive needs your authorization. Open Settings to reconnect." }
        val token=checkNotNull(auth.accessToken) { "Google did not return an access token" }
        Core.call(context,"drive_config",obj("accessToken" to token))
        Core.call(context,"sync")
        Reminders.schedule(context)
    }
}

class SyncWorker(context: Context, params: WorkerParameters): CoroutineWorker(context,params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if(!Drive.enabled(applicationContext)) return@withContext Result.success()
        try { Drive.sync(applicationContext); Result.success() } catch (_: Exception) { Result.retry() }
    }
}

object Reminders {
    private fun alarmIntent(context: Context) = PendingIntent.getBroadcast(context,42,
        Intent(context,ReminderReceiver::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun schedule(context: Context) {
        val alarm=context.getSystemService(AlarmManager::class.java)
        val pending=alarmIntent(context)
        alarm.cancel(pending)
        val next=Core.list(context).filter { it.kind=="todo"&&!it.completed&&!it.archived }.mapNotNull { it.reminder }.minOrNull() ?: return
        val time=next.coerceAtLeast(System.currentTimeMillis()+1000)
        if(Build.VERSION.SDK_INT<31 || alarm.canScheduleExactAlarms()) alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,time,pending)
        else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,time,pending)
    }
    fun createChannel(context: Context) {
        val manager=context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("reminders","Todo reminders",NotificationManager.IMPORTANCE_HIGH).apply {
            description="Alerts for scheduled Plico todos"
        })
    }
    fun sendTest(context: Context): Boolean {
        createChannel(context)
        if(Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) return false
        val manager=context.getSystemService(NotificationManager::class.java)
        val open=PendingIntent.getActivity(context,999,Intent(context,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(999,NotificationCompat.Builder(context,"reminders")
            .setSmallIcon(R.drawable.plico_adaptive_monochrome).setContentTitle("Reminders are ready")
            .setContentText("You'll see Plico todo alerts here.").setContentIntent(open).setAutoCancel(true).build())
        return true
    }
    fun deliver(context: Context) {
        createChannel(context)
        val manager=context.getSystemService(NotificationManager::class.java)
        if(Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) return
        val due=(Core.call(context,"due") as JSONArray).items()
        for(item in due) {
            val open=PendingIntent.getActivity(context,item.id.hashCode(),Intent(context,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            manager.notify(item.id.hashCode(),NotificationCompat.Builder(context,"reminders")
                .setSmallIcon(R.drawable.plico_adaptive_monochrome).setContentTitle(item.displayTitle)
                .setContentText("Plico reminder").setContentIntent(open).setAutoCancel(true).build())
        }
        schedule(context)
    }
}

class ReminderReceiver: BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending=goAsync()
        Thread { try { Reminders.deliver(context) } finally { pending.finish() } }.start()
    }
}
class BootReceiver: BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending=goAsync()
        Thread { try { Reminders.schedule(context); if(Drive.enabled(context))Drive.schedule(context) } finally { pending.finish() } }.start()
    }
}

class BinWorker(context: Context, params: WorkerParameters): CoroutineWorker(context,params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try { Core.call(applicationContext,"purge_bin"); Result.success() } catch (_: Exception) { Result.retry() }
    }
    companion object {
        fun schedule(context: Context) {
            val request=PeriodicWorkRequestBuilder<BinWorker>(1,TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("plico-bin",ExistingPeriodicWorkPolicy.KEEP,request)
        }
    }
}
