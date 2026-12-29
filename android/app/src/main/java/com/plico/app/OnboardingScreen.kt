package com.plico.app

import android.Manifest
import android.app.AlarmManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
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
import android.content.res.Configuration
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
internal fun OnboardingScreen(
    isDark: Boolean,
    connected: Boolean,
    onConnectDrive: () -> Unit,
    onFinish: () -> Unit,
) {
    val pager = rememberPagerState(pageCount = { 3 })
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
                if (pager.currentPage < 2) {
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
                    else -> SyncSlide(backdropInk, backdropSub, connected, onConnectDrive, onFinish)
                }
            }

            // Animated dot indicator
            Row(
                Modifier.padding(vertical = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(3) { index ->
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
                                else backdropInk.copy(alpha = 0.28f)
                            )
                    )
                }
            }

            val nextLabel = when (pager.currentPage) {
                0 -> "Continue"
                1 -> "Next"
                else -> if (connected) "Open Plico" else "Start on this device"
            }
            Button(
                onClick = {
                    if (pager.currentPage < 2) scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                    else onFinish()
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
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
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
            "Fast local notes, newest-first todos, and nested folders — all in one quiet workspace.",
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
    var notifyGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < 33 ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }
    val alarmManager = remember { context.getSystemService(AlarmManager::class.java) }
    var exactGranted by remember {
        mutableStateOf(Build.VERSION.SDK_INT < 31 || alarmManager.canScheduleExactAlarms())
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
                                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
                            )
                            exactGranted = alarmManager.canScheduleExactAlarms()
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
            "Grant notification access now so repeating reminders arrive right on time.",
            style = MaterialTheme.typography.bodyLarge,
            color = backdropSub,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

@Composable
private fun SyncSlide(
    backdropInk: Color,
    backdropSub: Color,
    connected: Boolean,
    onConnectDrive: () -> Unit,
    onFinish: () -> Unit,
) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.fillMaxWidth().height(if (landscape) 196.dp else 276.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.fillMaxWidth().plicoCardSurface(PlicoSquircle(26.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().clip(PlicoSquircle(18.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (connected) 1f else 0.7f))
                    .clickable(onClick = onConnectDrive)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PhIcon(R.drawable.ph_globe, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(22.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (connected) "Google Drive connected" else "Connect Google Drive",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "Private app-data sync with Windows",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                PhIcon(
                    if (connected) R.drawable.ph_check_square else R.drawable.ph_caret_right,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
            Row(
                Modifier.fillMaxWidth().clip(PlicoSquircle(18.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outline, PlicoSquircle(18.dp))
                    .clickable(onClick = onFinish)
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
                        "Offline SQLite · connect anytime in Settings",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                PhIcon(R.drawable.ph_caret_right, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }
        }
        Spacer(Modifier.height(28.dp))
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
            "Everything works offline immediately. Add Google Drive whenever you want desktop sync.",
            style = MaterialTheme.typography.bodyLarge,
            color = backdropSub,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}
