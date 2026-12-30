package com.plico.app.updates

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.plico.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun cleanReleaseNotes(raw: String): String {
    return raw.lineSequence()
        .map { it.trim() }
        .filter { line ->
            line.isNotEmpty() &&
                !Regex("^#{1,6}\\s*(what's changed|full changelog|new contributors)", RegexOption.IGNORE_CASE).containsMatchIn(line) &&
                !Regex("^\\*\\*full changelog\\*\\*", RegexOption.IGNORE_CASE).containsMatchIn(line)
        }
        .map { line ->
            line.replace(Regex("^[-*]\\s+"), "")
                .replace(Regex("\\s+by\\s+@\\S+\\s+in\\s+https?://\\S+", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\[([^\\]]+)]\\(https?://[^)]+\\)"), "$1")
                .trim()
        }
        .filter { it.isNotEmpty() }
        .take(4)
        .joinToString(" • ")
}

@Composable
fun AndroidUpdateCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember(context) { AndroidUpdateManager(context) }

    val knownUpdate by AndroidUpdateManager.availableUpdate.collectAsState()
    var release by remember { mutableStateOf<AndroidRelease?>(knownUpdate) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var checking by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var lastCheckAtMs by remember { mutableLongStateOf(0L) }
    var message by remember { mutableStateOf(knownUpdate?.let { "Plico v${it.version} is available." } ?: "Version v${BuildConfig.VERSION_NAME} • Checks for updates automatically.") }
    var isError by remember { mutableStateOf(false) }

    LaunchedEffect(knownUpdate) {
        if (knownUpdate != null && release == null) {
            release = knownUpdate
            message = "Plico v${knownUpdate!!.version} is available."
        }
    }

    suspend fun installApk(apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !manager.canInstallPackages()) {
            context.startActivity(manager.installPermissionIntent())
            message = "Allow Plico to install updates, then tap Install update again."
            return
        }
        val sessionOk = runCatching { manager.installViaPackageInstaller(apk) }.getOrDefault(false)
        if (!sessionOk) {
            context.startActivity(manager.installerIntent(apk))
        } else {
            message = "Update handed off to Android installer."
        }
    }

    fun checkNow() {
        val now = System.currentTimeMillis()
        if (checking || downloading || now - lastCheckAtMs < 2500L) return
        lastCheckAtMs = now
        checking = true
        isError = false
        message = "Checking for updates..."
        scope.launch {
            try {
                val found = withContext(Dispatchers.IO) { manager.checkForUpdate() }
                manager.recordSuccessfulCheck(found != null)
                AndroidUpdateManager.setAvailableUpdate(found)
                release = found
                if (found == null) {
                    message = "You're on the latest version (v${BuildConfig.VERSION_NAME})."
                } else {
                    message = "Plico v${found.version} is available."
                }
            } catch (e: UpdateFeedNotPublishedException) {
                manager.recordSuccessfulCheck(false)
                message = "No public release published yet."
            } catch (e: Exception) {
                isError = true
                message = e.message ?: "Update check failed."
            } finally {
                checking = false
            }
        }
    }

    fun downloadAndInstall(target: AndroidRelease) {
        if (checking || downloading) return
        downloading = true
        isError = false
        message = "Downloading v${target.version}..."
        scope.launch {
            try {
                val apk = downloadedApk ?: withContext(Dispatchers.IO) { manager.downloadAndVerify(target) }
                downloadedApk = apk
                installApk(apk)
            } catch (e: Exception) {
                isError = true
                message = e.message ?: "Update download failed."
            } finally {
                downloading = false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (knownUpdate == null && manager.isAutomaticCheckDue()) {
            checkNow()
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Text("Updates", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
        val notes = release?.notes?.let(::cleanReleaseNotes).orEmpty()
        if (notes.isNotEmpty()) {
            Text(
                notes,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val found = release
            if (found != null) {
                TextButton(onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(found.releaseUrl)))
                }) { Text("Notes", maxLines = 1) }
            }
            androidx.compose.material3.OutlinedButton(
                enabled = !checking && !downloading,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                onClick = ::checkNow,
            ) {
                if (checking) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (checking) "Checking..." else "Check now", maxLines = 1)
            }
            if (found != null) {
                Button(
                    enabled = !downloading,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                    onClick = { downloadAndInstall(found) },
                ) {
                    if (downloading) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(if (downloading) "Installing..." else "Install v${found.version}", maxLines = 1)
                }
            }
        }
    }
}
