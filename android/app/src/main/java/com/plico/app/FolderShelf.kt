package com.plico.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Folder ordering uses a dedicated optimistic list while dragging with
 * midpoint crossing and a spring settle animation.
 */
@Composable
fun FolderShelf(
    folders: List<Item>,
    onOpen: (Item) -> Unit,
    onReorder: suspend (List<String>) -> Boolean,
    modifier: Modifier = Modifier,
    onOptions: ((Item) -> Unit)? = null,
) {
    val original = folders.map(Item::id)
    val lookup = folders.associateBy(Item::id)
    val listState = rememberLazyListState()
    var order by remember(original) { mutableStateOf(original) }
    var dragging by remember(original) { mutableStateOf<String?>(null) }
    var initialOffset by remember { mutableFloatStateOf(0f) }
    var delta by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf<String?>(null) }
    var saving by remember(original) { mutableStateOf(false) }
    val settleOffset = remember { Animatable(0f) }
    val scrolling = remember { Channel<Float>(Channel.CONFLATED) }
    val scope = rememberCoroutineScope()
    val feedback = LocalHapticFeedback.current
    val reorder by rememberUpdatedState(onReorder)

    fun dragOffset(): Float {
        val item = listState.layoutInfo.visibleItemsInfo.find { it.key == dragging }
        return if (item == null) 0f else initialOffset + delta - item.offset
    }

    fun crossMidpoint() {
        val dragged = dragging ?: return
        val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == dragged } ?: return
        val center = initialOffset + delta + info.size / 2f
        val target = listState.layoutInfo.visibleItemsInfo.firstOrNull {
            it.key != dragged && center >= it.offset && center < it.offset + it.size
        }
        if (target != null) {
            val from = order.indexOf(dragged)
            val targetId = target.key as? String ?: return
            val to = order.indexOf(targetId)
            if (from >= 0 && to >= 0 && from != to) {
                order = order.toMutableList().apply { add(to, removeAt(from)) }
                feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        } else {
            val left = initialOffset + delta
            val right = left + info.size
            val overscroll = when {
                right > listState.layoutInfo.viewportEndOffset -> right - listState.layoutInfo.viewportEndOffset
                left < listState.layoutInfo.viewportStartOffset -> left - listState.layoutInfo.viewportStartOffset
                else -> 0f
            }.coerceIn(-32f,32f)
            if (overscroll != 0f) scrolling.trySend(overscroll)
        }
    }

    LaunchedEffect(listState) {
        for (distance in scrolling) {
            if (dragging != null) listState.scrollBy(distance)
        }
    }

    fun finish(commit: Boolean) {
        val id = dragging ?: return
        val offset = dragOffset()
        if (!commit) order = original
        dragging = null
        initialOffset = 0f
        delta = 0f
        settling = id
        scope.launch {
            settleOffset.snapTo(offset)
            settleOffset.animateTo(0f, spring(dampingRatio = .72f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = .5f))
            settling = null
        }
        if (commit && order != original) {
            val proposed = order
            saving = true
            scope.launch {
                if (!reorder(proposed)) order = original
                saving = false
            }
        }
    }

    fun moveAccessible(id: String, distance: Int): Boolean {
        val from = order.indexOf(id)
        val to = from + distance
        if (saving || from < 0 || to !in order.indices) return false
        order = order.toMutableList().apply { add(to, removeAt(from)) }
        val proposed = order
        saving = true
        scope.launch {
            if (!reorder(proposed)) order = original
            saving = false
        }
        feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        return true
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Folders", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (folders.size > 1) Text("Hold to reorder", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxWidth().pointerInput(original) {
                if (original.size < 2) return@pointerInput
                detectDragGesturesAfterLongPress(
                    onDragStart = { position ->
                        if (saving) return@detectDragGesturesAfterLongPress
                        val item = listState.layoutInfo.visibleItemsInfo.firstOrNull {
                            position.x >= it.offset && position.x < it.offset + it.size
                        }
                        if (item != null) {
                            dragging = item.key as? String
                            initialOffset = item.offset.toFloat()
                            delta = 0f
                            feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                    onDrag = { change, amount ->
                        if (dragging != null) {
                            change.consume()
                            delta += amount.x
                            crossMidpoint()
                        }
                    },
                    onDragEnd = { finish(true) },
                    onDragCancel = { finish(false) },
                )
            },
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
        ) {
            items(order, key = { it }, contentType = { "folder-card" }) { id ->
                val folder = lookup[id] ?: return@items
                val active = dragging == id
                val interactions = remember { MutableInteractionSource() }
                val shape = PlicoSquircle(18.dp)
                val movement = when {
                    active -> Modifier.zIndex(2f).graphicsLayer { translationX = dragOffset(); scaleX = 1.04f; scaleY = 1.04f }
                    settling == id -> Modifier.zIndex(1f).graphicsLayer { translationX = settleOffset.value }
                    else -> Modifier.animateItem(placementSpec = spring(dampingRatio = .78f, stiffness = Spring.StiffnessMediumLow))
                }
                Box(contentAlignment = Alignment.CenterStart) {
                    if (active) {
                        Column(
                            modifier = Modifier
                                .offset(x = (-6).dp)
                                .height(56.dp)
                                .zIndex(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                            Box(Modifier.width(3.dp).weight(1f).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary))
                        }
                    }
                    Row(
                        movement
                            .width(if (onOptions != null) 164.dp else 146.dp).height(64.dp)
                            .then(if (active) Modifier else Modifier.tactilePress(interactions))
                            .then(
                                if (active) Modifier.clip(shape).background(MaterialTheme.colorScheme.primaryContainer)
                                    .border(1.5.dp, MaterialTheme.colorScheme.primary, shape)
                                else Modifier.plicoCardSurface(shape)
                            )
                            .clickable(interactions, indication = null, role = Role.Button) { onOpen(folder) }
                            .semantics {
                                customActions = listOf(
                                    CustomAccessibilityAction("Move folder earlier") { moveAccessible(id, -1) },
                                    CustomAccessibilityAction("Move folder later") { moveAccessible(id, 1) },
                                )
                            }
                            .padding(start = 12.dp, end = if (onOptions != null) 4.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PhIcon(R.drawable.ph_folder, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(folder.displayTitle, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        if (onOptions != null) {
                            MotionIconButton(onClick = { onOptions(folder) }, modifier = Modifier.size(30.dp)) {
                                PhIcon(R.drawable.ph_dots_three, "Folder options", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
