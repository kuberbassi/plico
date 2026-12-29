package com.plico.app

import android.Manifest
import android.app.AlarmManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch

private const val ONBOARDING_PAGES = 4

@Composable
internal fun OnboardingScreen(
    isDark: Boolean,
    connected: Boolean,
    connectingDrive: Boolean,
    driveError: String?,
    geminiConfigured: Boolean,
    snackbar: SnackbarHostState,
    onConnectDrive: () -> Unit,
    onSaveGeminiKey: (String) -> Unit,
    onFinish: () -> Unit,
) {
    val pager = rememberPagerState(pageCount = { ONBOARDING_PAGES })
    val scope = rememberCoroutineScope()
    val backdropInk = if (isDark) Color.White else Color(0xFF0F172A)
    val backdropSub = if (isDark) Color(0xCCFFFFFF) else Color(0xCC0F172A)

    Box(Modifier.fillMaxSize()) {
        PlicoGrainBackdrop(isDark)
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .displayCutoutPadding()
                .imePadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Image(
                        painterResource(R.drawable.plico_icon),
                        contentDescription = null,
                        modifier = Modifier.size(30.dp).clip(PlicoSquircle(9.dp)),
                    )
                    Text(
                        "Plico.",
                        fontFamily = PlicoDisplayFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = 19.sp,
                        color = backdropInk,
                    )
                }
                if (pager.currentPage < ONBOARDING_PAGES - 1) {
                    TextButton(onClick = onFinish) {
                        Text("Skip", color = backdropSub, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            HorizontalPager(
                state = pager,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) { page ->
                when (page) {
                    0 -> WelcomeSlide(backdropInk, backdropSub)
                    1 -> RemindersSlide(backdropInk, backdropSub)
                    2 -> SyncSlide(
                        isDark = isDark,
                        backdropInk = backdropInk,
                        backdropSub = backdropSub,
                        connected = connected,
                        connecting = connectingDrive,
                        driveError = driveError,
                        onConnectDrive = onConnectDrive,
                        onContinueLocal = { scope.launch { pager.animateScrollToPage(3) } },
                    )
                    else -> GeminiSlide(
                        backdropInk = backdropInk,
                        backdropSub = backdropSub,
                        geminiConfigured = geminiConfigured,
                        onSaveKey = onSaveGeminiKey,
                    )
                }
            }

            // Animated dot indicator
            Row(
                Modifier.padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(ONBOARDING_PAGES) { index ->
                    val width by animateDpAsState(
                        targetValue = if (pager.currentPage == index) 24.dp else 8.dp,
                        animationSpec = spring(dampingRatio = .78f, stiffness = Spring.StiffnessMedium),
                        label = "onboarding dot",
                    )
                    Box(
                        Modifier
                            .height(8.dp)
                            .width(width)
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (pager.currentPage == index) backdropInk
                                else backdropInk.copy(alpha = 0.28f),
                            ),
                    )
                }
            }

            val nextLabel = when (pager.currentPage) {
                0 -> "Continue"
                1 -> "Next"
                2 -> if (connected) "Continue" else "Set up later"
                else -> if (connected || geminiConfigured) "Open Plico" else "Start Plico"
            }
            Button(
                onClick = {
                    if (pager.currentPage < ONBOARDING_PAGES - 1) {
                        scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                    } else {
                        onFinish()
                    }
                },
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = Color.White,
                ),
                modifier = Modifier.fillMaxWidth().height(54.dp),
            ) {
                AnimatedContent(nextLabel, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "cta") { label ->
                    Text(label, fontFamily = PlicoBodyFont, fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp)
                }
            }
            Spacer(Modifier.height(6.dp))
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 92.dp),
        )
    }
}

@Composable
private fun StatusBadge(label: String, bg: Color, fg: Color) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        PhIcon(R.drawable.ph_check_square, tint = fg, modifier = Modifier.size(13.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = fg)
    }
}

@Composable
private fun WelcomeSlide(backdropInk: Color, backdropSub: Color) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val float = rememberInfiniteTransition(label = "welcome float")
    val dy by float.animateFloat(
        initialValue = -5f,
        targetValue = 5f,
        animationSpec = infiniteRepeatable(tween(2400), RepeatMode.Reverse),
        label = "float offset",
    )
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.fillMaxWidth().height(if (landscape) 196.dp else 276.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.graphicsLayer { translationY = dy }) {
                Column(
                    Modifier.fillMaxWidth().plicoCardSurface(PlicoSquircle(26.dp)).padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            Modifier.size(44.dp).clip(PlicoSquircle(14.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            PhIcon(R.drawable.ph_file_text, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(22.dp))
                        }
                        Column {
                            Text("Weekend ideas", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                            Text("Rich blocks · Markdown", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().clip(PlicoSquircle(14.dp)).background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f))
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PhIcon(R.drawable.ph_check_square, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(20.dp))
                        Text("Sketch the next steps", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("/heading", "/todo", "/callout").forEach { chip ->
                            Box(
                                Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(chip, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(28.dp))
        Text(
            "Notes. Todos.\nClarity.",
            fontFamily = PlicoDisplayFont,
            fontSize = 36.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 38.sp,
            letterSpacing = (-1.0).sp,
            color = backdropInk,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Fast local notes, newest-first todos, and nested folders in one quiet workspace.",
            style = MaterialTheme.typography.bodyLarge,
            color = backdropSub,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

@Composable
private fun RemindersSlide(backdropInk: Color, backdropSub: Color) {
    val context = LocalContext.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val alarmManager = remember { context.getSystemService(AlarmManager::class.java) }

    fun checkNotify() = Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    fun checkExact() = Build.VERSION.SDK_INT < 31 || alarmManager.canScheduleExactAlarms()

    var notifyGranted by remember { mutableStateOf(checkNotify()) }
    var exactGranted by remember { mutableStateOf(checkExact()) }

    val lifecycle = (context as? ComponentActivity)?.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notifyGranted = checkNotify()
                exactGranted = checkExact()
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifyGranted = granted
        if (granted) Reminders.createChannel(context)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.fillMaxWidth().height(if (landscape) 196.dp else 276.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.fillMaxWidth().plicoCardSurface(PlicoSquircle(26.dp)).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier.size(44.dp).clip(PlicoSquircle(14.dp)).background(MaterialTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        PhIcon(R.drawable.ph_bell_fill, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(21.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Reminders", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text("Quiet alerts when todos are due", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (notifyGranted) {
                        StatusBadge(
                            "On",
                            MaterialTheme.colorScheme.secondaryContainer,
                            MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
                        .background(if (notifyGranted) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer)
                        .clickable {
                            if (!notifyGranted && Build.VERSION.SDK_INT >= 33) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else if (BuildConfig.DEBUG) {
                                Reminders.sendTest(context)
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PhIcon(
                        if (notifyGranted) R.drawable.ph_check_square else R.drawable.ph_bell,
                        tint = if (notifyGranted) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            !notifyGranted -> "Enable notifications"
                            BuildConfig.DEBUG -> "Notifications enabled · Send test"
                            else -> "Notifications enabled"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = if (notifyGranted) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                if (Build.VERSION.SDK_INT >= 31 && !exactGranted) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(50))
                            .clickable {
                                context.startActivity(
                                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")),
                                )
                            }
                            .padding(horizontal = 16.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PhIcon(R.drawable.ph_clock, modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(8.dp))
                        Text("Allow exact alarm timing", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
        Spacer(Modifier.height(28.dp))
        Text(
            "Never miss\na deadline.",
            fontFamily = PlicoDisplayFont,
            fontSize = 36.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 38.sp,
            letterSpacing = (-1.0).sp,
            color = backdropInk,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Allow notifications so repeating reminders arrive right on time.",
            style = MaterialTheme.typography.bodyLarge,
            color = backdropSub,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

@Composable
private fun SyncSlide(
    isDark: Boolean,
    backdropInk: Color,
    backdropSub: Color,
    connected: Boolean,
    connecting: Boolean,
    driveError: String?,
    onConnectDrive: () -> Unit,
    onContinueLocal: () -> Unit,
) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val errTint = if (isDark) Color(0xFFFCA5A5) else Color(0xFFB91C1C)
    val errBg = if (isDark) Color(0x2EF87171) else Color(0x1AEF4444)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.fillMaxWidth().height(if (landscape) 210.dp else 290.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.fillMaxWidth().plicoCardSurface(PlicoSquircle(26.dp)).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().clip(PlicoSquircle(18.dp))
                        .background(
                            when {
                                connected -> MaterialTheme.colorScheme.secondaryContainer
                                else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
                            },
                        )
                        .border(
                            width = if (connected) 1.dp else 0.dp,
                            color = if (connected) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.35f) else Color.Transparent,
                            shape = PlicoSquircle(18.dp),
                        )
                        .clickable(enabled = !connecting && !connected, onClick = onConnectDrive)
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (connecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.4.dp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    } else {
                        PhIcon(
                            if (connected) R.drawable.ph_check_square else R.drawable.ph_globe,
                            tint = if (connected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                connected -> "Google Drive connected"
                                connecting -> "Connecting..."
                                driveError != null -> "Retry Google Drive"
                                else -> "Connect Google Drive"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            when {
                                connected -> "Synced with your Windows app"
                                connecting -> "Finishing account authorization"
                                else -> "Private app-data sync with Windows"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (connected) {
                        StatusBadge(
                            "Synced",
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                            MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    } else if (!connecting) {
                        PhIcon(
                            R.drawable.ph_caret_right,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                AnimatedVisibility(visible = !driveError.isNullOrBlank()) {
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(PlicoSquircle(14.dp))
                            .background(errBg)
                            .border(1.dp, errTint.copy(alpha = 0.35f), PlicoSquircle(14.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            driveError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = errTint,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                if (!connected) {
                    Row(
                        Modifier.fillMaxWidth().clip(PlicoSquircle(18.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outline, PlicoSquircle(18.dp))
                            .clickable(onClick = onContinueLocal)
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PhIcon(R.drawable.ph_folder, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Keep on this device",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                "Stored on this device · connect anytime in Settings",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        PhIcon(R.drawable.ph_caret_right, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(
            "Sync only if\nyou want to.",
            fontFamily = PlicoDisplayFont,
            fontSize = 36.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 38.sp,
            letterSpacing = (-1.0).sp,
            color = backdropInk,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            if (connected) "You're all set. Your notes and todos will stay in sync."
            else "Everything works offline immediately. Connect Google Drive whenever you want desktop sync.",
            style = MaterialTheme.typography.bodyLarge,
            color = backdropSub,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

@Composable
private fun GeminiSlide(
    backdropInk: Color,
    backdropSub: Color,
    geminiConfigured: Boolean,
    onSaveKey: (String) -> Unit,
) {
    val context = LocalContext.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var keyInput by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.fillMaxWidth().height(if (landscape) 210.dp else 290.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.fillMaxWidth().plicoCardSurface(PlicoSquircle(26.dp)).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier.size(44.dp).clip(PlicoSquircle(14.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        PhIcon(R.drawable.ph_text_align_left, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(21.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Gemini formatter", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text("Optional · notes stay local until you ask", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (geminiConfigured) {
                        StatusBadge(
                            "Saved",
                            MaterialTheme.colorScheme.secondaryContainer,
                            MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
                TextField(
                    value = keyInput,
                    onValueChange = { keyInput = it },
                    label = { Text(if (geminiConfigured) "API key saved" else "Gemini API key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = PlicoSquircle(14.dp),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
                    }) {
                        Text("Get API key")
                    }
                    Spacer(Modifier.weight(1f))
                    if (geminiConfigured) {
                        TextButton(onClick = { onSaveKey("") }) { Text("Remove") }
                        Spacer(Modifier.width(4.dp))
                    }
                    Button(
                        enabled = keyInput.isNotBlank(),
                        shape = RoundedCornerShape(50),
                        onClick = { onSaveKey(keyInput.trim()); keyInput = "" },
                    ) {
                        Text("Save key")
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(
            "Smart cleanup,\non your terms.",
            fontFamily = PlicoDisplayFont,
            fontSize = 36.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 38.sp,
            letterSpacing = (-1.0).sp,
            color = backdropInk,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Add a free Gemini key to tidy and restructure notes. Offline formatting works without it.",
            style = MaterialTheme.typography.bodyLarge,
            color = backdropSub,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}
