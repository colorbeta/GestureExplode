package com.gesture.explode.ui.search

import android.Manifest
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.gesture.explode.R
import com.gesture.explode.data.SearchItem
import com.gesture.explode.data.SearchItemType
import com.gesture.explode.domain.SearchEngine
import com.gesture.explode.domain.StrokePoint
import com.gesture.explode.ui.components.AppShortcutsDialog
import com.gesture.explode.ui.components.BackspaceIcon
import com.gesture.explode.ui.components.CachedAppIcon
import com.gesture.explode.ui.components.CandidateCorrectionBar
import com.gesture.explode.ui.components.CategoryIconBadge
import com.gesture.explode.ui.components.ContactAvatar
import com.gesture.explode.ui.components.DraggableFastScroller
import com.gesture.explode.ui.components.EmptyGesturePrompt
import com.gesture.explode.ui.components.GestureGuideBottomSheet
import com.gesture.explode.ui.components.HapticCue
import com.gesture.explode.ui.components.HapticEngine
import com.gesture.explode.ui.components.NoSearchResultsHint
import com.gesture.explode.ui.components.ScrollSessionBanner
import com.gesture.explode.ui.components.ShortcutsSymbol
import com.gesture.explode.ui.components.SmsBubbleIcon
import com.gesture.explode.ui.components.groupedCardShape
import com.gesture.explode.ui.settings.SettingsScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

private const val HOLD_SCROLL_MS = 220L
private const val MAX_TAP_DURATION_MS = 450L

private enum class GestureCaptureMode { UNDECIDED, WRITING, SCROLLING }

/**
 * Non-UI mutable runtime references held outside Compose snapshot state so touch/scroll/timer
 * updates never trigger root recompositions.
 */
private class GestureRuntimeRefs {
    var isFastScrollerDragging: Boolean = false
    var scrollSessionTimeoutJob: Job? = null
    var flingJob: Job? = null
    var recognizeJob: Job? = null
    val pendingStrokes: MutableList<List<StrokePoint>> = mutableListOf()
    var activeStrokePoints: MutableList<StrokePoint>? = null
}

private fun View.triggerHaptic(enabled: Boolean, feedbackConstant: Int, strength: Float) {
    val cue = when (feedbackConstant) {
        HapticFeedbackConstants.CONFIRM -> HapticCue.CONFIRM
        HapticFeedbackConstants.GESTURE_START -> HapticCue.SCROLL_START
        HapticFeedbackConstants.GESTURE_END,
        HapticFeedbackConstants.SEGMENT_TICK -> HapticCue.DELETE
        HapticFeedbackConstants.REJECT -> HapticCue.CLEAR
        else -> HapticCue.TICK
    }
    HapticEngine.trigger(context, this, enabled, strength, cue)
}

private fun openDigitalAssistantSettings(context: Context) {
    val candidates = listOf(
        Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
        Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        Intent(Settings.ACTION_SETTINGS)
    )
    for (intent in candidates) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return
        } catch (_: Exception) {
        }
    }
}

private fun populateSmoothPath(target: Path, points: List<Offset>) {
    target.reset()
    if (points.isEmpty()) return
    target.moveTo(points.first().x, points.first().y)
    if (points.size == 1) {
        target.lineTo(points.first().x + 0.1f, points.first().y + 0.1f)
        return
    }
    for (i in 1 until points.size - 1) {
        val midX = (points[i].x + points[i + 1].x) / 2f
        val midY = (points[i].y + points[i + 1].y) / 2f
        target.quadraticTo(points[i].x, points[i].y, midX, midY)
    }
    target.lineTo(points.last().x, points.last().y)
}

private fun buildSmoothPath(points: List<Offset>): Path = Path().apply {
    populateSmoothPath(this, points)
}

@Composable
fun HighlightedText(item: SearchItem, query: String) {
    val colorScheme = MaterialTheme.colorScheme
    val matchColor = colorScheme.primary
    val normalColor = colorScheme.onSurface
    val dimColor = colorScheme.onSurface.copy(alpha = 0.68f)
    val text = item.title

    val annotatedString = remember(item.uniqueKey, text, query, matchColor, normalColor, dimColor) {
        buildAnnotatedString {
            val matchStyle = SpanStyle(color = matchColor, fontWeight = FontWeight.ExtraBold)
            val dimStyle = SpanStyle(color = dimColor, fontWeight = FontWeight.Normal)

            if (query.isEmpty()) {
                withStyle(SpanStyle(color = normalColor, fontWeight = FontWeight.Medium)) { append(text) }
                return@buildAnnotatedString
            }

            when (val hl = SearchEngine.computeTitleHighlightRangeOrSet(item, query)) {
                is SearchEngine.TitleHighlight.Span -> {
                    withStyle(dimStyle) { append(text.substring(0, hl.start)) }
                    withStyle(matchStyle) { append(text.substring(hl.start, hl.endExclusive)) }
                    withStyle(dimStyle) { append(text.substring(hl.endExclusive)) }
                }
                is SearchEngine.TitleHighlight.Indices -> {
                    for (i in text.indices) {
                        if (i in hl.positions) withStyle(matchStyle) { append(text[i]) }
                        else withStyle(dimStyle) { append(text[i]) }
                    }
                }
                SearchEngine.TitleHighlight.None -> {
                    withStyle(SpanStyle(color = normalColor, fontWeight = FontWeight.Medium)) { append(text) }
                }
            }
        }
    }
    Text(
        text = annotatedString,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
fun HighlightedSubtitle(text: String, query: String) {
    val colorScheme = MaterialTheme.colorScheme
    val matchColor = colorScheme.primary
    val dimColor = colorScheme.onSurfaceVariant

    val annotatedString = remember(text, query, matchColor, dimColor) {
        buildAnnotatedString {
            val lowerT = text.lowercase()
            val lowerQ = query.lowercase()

            val matchStyle = SpanStyle(color = matchColor, fontWeight = FontWeight.Bold)
            val dimStyle = SpanStyle(color = dimColor, fontWeight = FontWeight.Normal)

            if (query.isEmpty()) {
                withStyle(dimStyle) { append(text) }
                return@buildAnnotatedString
            }

            var directIdx = lowerT.indexOf(lowerQ)
            if (directIdx == -1) {
                directIdx = SearchEngine.indexOfFuzzy(lowerT, lowerQ)
            }

            if (directIdx != -1) {
                withStyle(dimStyle) { append(text.substring(0, directIdx)) }
                withStyle(matchStyle) { append(text.substring(directIdx, directIdx + lowerQ.length)) }
                withStyle(dimStyle) { append(text.substring(directIdx + lowerQ.length)) }
            } else {
                withStyle(dimStyle) { append(text) }
            }
        }
    }
    Text(
        text = annotatedString,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun GestureSearchScreen(viewModel: SearchViewModel) {
    val context = LocalContext.current
    val view = LocalView.current
    val coroutineScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val uriHandler = LocalUriHandler.current
    val flingDecay = rememberSplineBasedDecay<Float>()

    val prefs by viewModel.preferences.collectAsState()
    val isReady by viewModel.isModelReady.collectAsState()
    val hasContactPermission by viewModel.hasContactPermission.collectAsState()
    val hasShortcutHostPermission by viewModel.hasShortcutHostPermission.collectAsState()
    val mlKitState by viewModel.mlKitState.collectAsState()
    val mlKitError by viewModel.mlKitError.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val lastCandidates by viewModel.lastCandidates.collectAsState()
    val filteredItems by viewModel.filteredItems.collectAsState()
    val activeShortcuts by viewModel.activeShortcuts.collectAsState()

    val listState = rememberLazyListState()
    var showSettings by remember { mutableStateOf(false) }
    var showGuideSheet by remember { mutableStateOf(false) }
    var pendingCallContact by remember { mutableStateOf<SearchItem?>(null) }

    // Scroll session state: stays active during scroll + 1.2s after settling for bidirectional browsing
    var isInScrollSession by remember { mutableStateOf(false) }
    val refs = remember { GestureRuntimeRefs() }

    val paths = remember { mutableStateListOf<Path>() }
    val fadingPaths = remember { mutableStateListOf<Path>() }
    val fadingAlpha = remember { Animatable(0f) }
    val commitProgress = remember { Animatable(0f) }
    val currentPath = remember { mutableStateListOf<Offset>() }

    val isChinese = Locale.getDefault().language == "zh"

    LaunchedEffect(searchQuery) {
        listState.scrollToItem(0)
        isInScrollSession = false
        refs.scrollSessionTimeoutJob?.cancel()
        refs.flingJob?.cancel()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onResumeResetAndRefresh()
                pendingCallContact = null
                isInScrollSession = false
                refs.scrollSessionTimeoutJob?.cancel()
                refs.flingJob?.cancel()
                paths.clear()
                fadingPaths.clear()
                currentPath.clear()
                refs.pendingStrokes.clear()
                refs.activeStrokePoints = null
                refs.recognizeJob?.cancel()
                coroutineScope.launch {
                    commitProgress.snapTo(0f)
                    fadingAlpha.snapTo(0f)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.onContactPermissionResult(granted)
        if (!granted) {
            viewModel.setSearchContacts(false)
        }
    }

    BackHandler(enabled = showSettings) { showSettings = false }

    val currentHapticsEnabled by rememberUpdatedState(prefs.hapticsEnabled)
    val currentHapticStrength by rememberUpdatedState(prefs.hapticStrength)
    val currentWritingDelay by rememberUpdatedState(prefs.writingSpeedDelay)
    val currentFilteredItems by rememberUpdatedState(filteredItems)
    val currentQuery by rememberUpdatedState(searchQuery)
    val currentInScrollSession by rememberUpdatedState(isInScrollSession)
    val hasModalOverlay by rememberUpdatedState(
        pendingCallContact != null || activeShortcuts != null || showGuideSheet
    )

    val scheduleScrollSessionTimeout: () -> Unit = {
        refs.scrollSessionTimeoutJob?.cancel()
        refs.scrollSessionTimeoutJob = coroutineScope.launch {
            delay(1200L)
            if (!refs.isFastScrollerDragging) {
                isInScrollSession = false
            }
        }
    }

    val scheduleRecognition: (Long) -> Unit = { delayMs ->
        refs.recognizeJob?.cancel()
        refs.recognizeJob = coroutineScope.launch {
            commitProgress.snapTo(0f)
            commitProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = delayMs.toInt().coerceAtLeast(120),
                    easing = LinearEasing
                )
            )
            commitProgress.snapTo(0f)

            val strokesToRecognize = refs.pendingStrokes.toList()
            refs.pendingStrokes.clear()

            // Move strokes to fade-out layer so user can start next letter immediately
            val snapshotPaths = paths.toList()
            paths.clear()
            if (snapshotPaths.isNotEmpty()) {
                coroutineScope.launch {
                    fadingPaths.clear()
                    fadingPaths.addAll(snapshotPaths)
                    fadingAlpha.snapTo(1f)
                    fadingAlpha.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(220, easing = FastOutSlowInEasing)
                    )
                    fadingPaths.clear()
                }
            }

            if (strokesToRecognize.isNotEmpty()) {
                viewModel.recognizeInk(strokesToRecognize) {
                    view.triggerHaptic(
                        currentHapticsEnabled,
                        HapticFeedbackConstants.CONFIRM,
                        currentHapticStrength
                    )
                }
            }
        }
    }

    val onItemClick: (SearchItem) -> Unit = { item ->
        view.triggerHaptic(currentHapticsEnabled, HapticFeedbackConstants.CONFIRM, currentHapticStrength)
        if (viewModel.launchItem(context, item)) {
            isInScrollSession = false
        }
    }

    val onRequestDialContact: (SearchItem) -> Unit = { item ->
        val phone = item.phoneNumber ?: item.launchData
        if (phone.isNotBlank()) {
            view.triggerHaptic(currentHapticsEnabled, HapticFeedbackConstants.CLOCK_TICK, currentHapticStrength)
            pendingCallContact = item
        }
    }

    val onDialContact: (SearchItem) -> Unit = { item ->
        view.triggerHaptic(currentHapticsEnabled, HapticFeedbackConstants.CONFIRM, currentHapticStrength)
        if (viewModel.dialContact(context, item)) {
            isInScrollSession = false
        }
    }

    val onSmsContact: (SearchItem) -> Unit = { item ->
        view.triggerHaptic(currentHapticsEnabled, HapticFeedbackConstants.CONFIRM, currentHapticStrength)
        if (viewModel.smsContact(context, item)) {
            isInScrollSession = false
        }
    }

    // M3 Shared Axis X transition between main search screen and settings screen
    AnimatedContent(
        targetState = showSettings,
        transitionSpec = {
            if (targetState) {
                (slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { it / 4 } + fadeIn(tween(240)))
                    .togetherWith(slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it / 6 } + fadeOut(tween(180)))
            } else {
                (slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { -it / 6 } + fadeIn(tween(240)))
                    .togetherWith(slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { it / 4 } + fadeOut(tween(180)))
            }
        },
        label = "screen_transition"
    ) { inSettings ->
        if (inSettings) {
            SettingsScreen(
                isChinese = isChinese,
                hasContactPermission = hasContactPermission,
                searchContactsEnabled = prefs.searchContactsEnabled,
                onSearchContactsChange = viewModel::setSearchContacts,
                onRequestContactPermission = {
                    permissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                },
                searchAppsEnabled = prefs.searchAppsEnabled,
                onSearchAppsChange = viewModel::setSearchApps,
                hasShortcutHostPermission = hasShortcutHostPermission,
                onOpenShortcutHostSettings = {
                    openDigitalAssistantSettings(context)
                },
                searchSettingsEnabled = prefs.searchSettingsEnabled,
                onSearchSettingsChange = viewModel::setSearchSettings,
                searchIconPacksEnabled = prefs.searchIconPacksEnabled,
                onSearchIconPacksChange = viewModel::setSearchIconPacks,
                smartRankingEnabled = prefs.smartRankingEnabled,
                onSmartRankingChange = viewModel::setSmartRanking,
                inkEngineMode = prefs.inkEngineMode,
                onInkEngineModeChange = {
                    viewModel.setInkEngineMode(it)
                    view.triggerHaptic(currentHapticsEnabled, HapticFeedbackConstants.CLOCK_TICK, currentHapticStrength)
                },
                mlKitSupported = viewModel.mlKitSupported,
                mlKitState = mlKitState,
                mlKitError = mlKitError,
                onDownloadMlKitModel = {
                    view.triggerHaptic(currentHapticsEnabled, HapticFeedbackConstants.CONFIRM, currentHapticStrength)
                    viewModel.downloadMlKitModelOnce()
                },
                onDeleteMlKitModel = {
                    view.triggerHaptic(currentHapticsEnabled, HapticFeedbackConstants.CLOCK_TICK, currentHapticStrength)
                    viewModel.deleteMlKitModel()
                },
                writingSpeedDelay = prefs.writingSpeedDelay,
                onWritingSpeedChange = {
                    viewModel.setWritingSpeedDelay(it)
                    view.triggerHaptic(currentHapticsEnabled, HapticFeedbackConstants.CLOCK_TICK, currentHapticStrength)
                },
                themeMode = prefs.themeMode,
                onThemeModeChange = {
                    viewModel.setThemeMode(it)
                    view.triggerHaptic(currentHapticsEnabled, HapticFeedbackConstants.CLOCK_TICK, currentHapticStrength)
                },
                dynamicColorEnabled = prefs.dynamicColorEnabled,
                onDynamicColorChange = viewModel::setDynamicColor,
                hapticsEnabled = prefs.hapticsEnabled,
                onHapticsChange = {
                    viewModel.setHapticsEnabled(it)
                    if (it) HapticEngine.trigger(context, view, true, currentHapticStrength, HapticCue.CONFIRM)
                },
                hapticStrength = prefs.hapticStrength,
                onHapticStrengthChange = viewModel::setHapticStrength,
                onPreviewHapticStrength = { previewStrength ->
                    HapticEngine.trigger(context, view, true, previewStrength, HapticCue.CONFIRM)
                },
                onOpenGuide = { showGuideSheet = true },
                onBack = { showSettings = false },
                onOpenGithub = { uriHandler.openUri("https://github.com/colorbeta/GestureExplode") }
            )
        } else {
            val colorScheme = MaterialTheme.colorScheme
            val density = LocalDensity.current
            val isListScrollable by remember {
                derivedStateOf {
                    searchQuery.isNotEmpty() && (listState.canScrollForward || listState.canScrollBackward)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colorScheme.surface)
            ) {
                // Top Header Bar (tap non-button area to smoothly scroll back to top)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (currentQuery.isNotEmpty() &&
                                (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)
                            ) {
                                refs.flingJob?.cancel()
                                refs.scrollSessionTimeoutJob?.cancel()
                                view.triggerHaptic(currentHapticsEnabled, HapticFeedbackConstants.CLOCK_TICK, currentHapticStrength)
                                refs.flingJob = coroutineScope.launch {
                                    listState.animateScrollToItem(0)
                                }
                            }
                        }
                        .padding(start = 18.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        painter = painterResource(R.drawable.logobeta),
                        contentDescription = null,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(7.dp))
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Gesture Explode",
                        style = MaterialTheme.typography.titleLarge,
                        color = colorScheme.onSurface
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { showGuideSheet = true }) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = if (isChinese) "手势说明" else "Gesture Guide",
                            tint = colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = if (isChinese) "设置" else "Settings",
                            tint = if (isReady) colorScheme.onSurface else colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    val containerWidthPx = with(density) { maxWidth.toPx() }
                    val trackHeightPx = with(density) { maxHeight.toPx() }
                    val cardEndPaddingDp = 18.dp
                    val cardStartPaddingPx = with(density) { 16.dp.toPx() }
                    val cardEndPaddingPx = with(density) { cardEndPaddingDp.toPx() }
                    val navBarBottomPx = WindowInsets.navigationBars.getBottom(density)
                    val bottomExclusionHeightPx = navBarBottomPx + with(density) { 48.dp.toPx() }
                    val currentBottomExclusionY by rememberUpdatedState(trackHeightPx - bottomExclusionHeightPx)
                    val currentContainerWidthPx by rememberUpdatedState(containerWidthPx)
                    val currentCardStartPaddingPx by rememberUpdatedState(cardStartPaddingPx)
                    val currentCardEndPaddingPx by rememberUpdatedState(cardEndPaddingPx)

                    val minSwipeDeletePx = with(density) { 80.dp.toPx() }
                    val upSwipeThresholdPx = with(density) { 15.dp.toPx() }
                    val writingLockDistancePx = with(density) { 24.dp.toPx() }
                    val inkStrokeWidthPx = with(density) { 5.dp.toPx() }
                    val inkGlowWidthPx = with(density) { 12.dp.toPx() }

                    // 1. Search Results Layer (lightweight non-clickable rows; taps/long-press handled by unified overlay)
                    androidx.compose.animation.AnimatedVisibility(
                        visible = searchQuery.isNotEmpty() && filteredItems.isNotEmpty(),
                        enter = fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                            slideInVertically(initialOffsetY = { 44 }, animationSpec = tween(300, easing = FastOutSlowInEasing)),
                        exit = fadeOut(tween(180)) +
                            slideOutVertically(targetOffsetY = { 36 }, animationSpec = tween(200))
                    ) {
                        val cardBgColor = colorScheme.surfaceContainerHigh
                        LazyColumn(
                            state = listState,
                            userScrollEnabled = false,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 6.dp, bottom = 196.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            itemsIndexed(
                                items = filteredItems,
                                key = { _, item -> item.uniqueKey },
                                contentType = { _, item -> item.type }
                            ) { index, item ->
                                val cardShape = groupedCardShape(index, filteredItems.size)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(72.dp)
                                        .padding(start = 16.dp, end = cardEndPaddingDp)
                                        .background(cardBgColor, cardShape)
                                        .padding(start = 16.dp, end = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    when (item.type) {
                                        SearchItemType.CONTACT -> ContactAvatar(
                                            displayName = item.title,
                                            photoUri = item.photoUri,
                                            modifier = Modifier.size(42.dp)
                                        )
                                        SearchItemType.SETTINGS, SearchItemType.SYSTEM_ACTION -> CategoryIconBadge(
                                            icon = Icons.Default.Settings,
                                            containerColor = colorScheme.tertiaryContainer,
                                            contentColor = colorScheme.onTertiaryContainer
                                        )
                                        SearchItemType.APP, SearchItemType.ICON_PACK -> CachedAppIcon(
                                            item = item,
                                            modifier = Modifier.size(42.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(14.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        HighlightedText(item = item, query = searchQuery)
                                        Spacer(Modifier.height(2.dp))
                                        val displaySubtitle = when (item.type) {
                                            SearchItemType.APP -> when {
                                                item.isSecondaryProfile && isChinese -> "应用软件 · 分身/工作"
                                                item.isSecondaryProfile -> "Application · Profile"
                                                isChinese -> "应用软件"
                                                else -> "Application"
                                            }
                                            SearchItemType.ICON_PACK -> if (isChinese) "图标包" else "Icon Pack"
                                            SearchItemType.SETTINGS, SearchItemType.SYSTEM_ACTION ->
                                                if (isChinese) "系统设置" else "System Settings"
                                            SearchItemType.CONTACT -> item.subtitle
                                        }
                                        HighlightedSubtitle(displaySubtitle, searchQuery)
                                    }
                                    if (item.type == SearchItemType.CONTACT) {
                                        Spacer(Modifier.width(12.dp))
                                        // Call badge (20dp icon in 36dp circle; taps routed via unified gesture overlay)
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .background(colorScheme.secondaryContainer, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Phone,
                                                contentDescription = if (isChinese) "拨打电话" else "Call",
                                                tint = colorScheme.onSecondaryContainer,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        // SMS badge (20dp icon in 36dp circle; taps routed via unified gesture overlay)
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .background(colorScheme.tertiaryContainer, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            SmsBubbleIcon(
                                                tint = colorScheme.onTertiaryContainer,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    } else if (item.type == SearchItemType.APP && item.shortcuts.isNotEmpty()) {
                                        Spacer(Modifier.width(12.dp))
                                        // App Shortcuts badge (20dp icon in 36dp circle; taps routed via unified gesture overlay)
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .background(colorScheme.tertiaryContainer, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            ShortcutsSymbol(
                                                tint = colorScheme.onTertiaryContainer,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 2. Empty Search Query Prompt (100% clean, no app icons)
                    androidx.compose.animation.AnimatedVisibility(
                        visible = searchQuery.isEmpty(),
                        enter = fadeIn(tween(360)) + scaleIn(initialScale = 0.96f, animationSpec = tween(360, easing = FastOutSlowInEasing)),
                        exit = fadeOut(tween(200)) + scaleOut(targetScale = 0.96f, animationSpec = tween(200)),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .offset(y = (-56).dp)
                    ) {
                        EmptyGesturePrompt(
                            isChinese = isChinese,
                            isModelReady = isReady
                        )
                    }

                    // 3. No Results State
                    androidx.compose.animation.AnimatedVisibility(
                        visible = searchQuery.isNotEmpty() && filteredItems.isEmpty(),
                        enter = fadeIn(tween(240)),
                        exit = fadeOut(tween(160)),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .offset(y = (-56).dp)
                    ) {
                        NoSearchResultsHint(
                            query = searchQuery,
                            isChinese = isChinese,
                            hasCandidates = lastCandidates.isNotEmpty()
                        )
                    }

                    // 4. Isolated Ink Canvas Layer (zero Path allocation per frame)
                    InkCanvasOverlay(
                        inkColor = colorScheme.primary,
                        inkStrokeWidthPx = inkStrokeWidthPx,
                        inkGlowWidthPx = inkGlowWidthPx,
                        paths = paths,
                        fadingPaths = fadingPaths,
                        currentPath = currentPath,
                        fadingAlpha = fadingAlpha
                    )

                    // 5. Full-Screen Unified Gesture Overlay:
                    //    - Fast strokes (< 220ms) recognize immediately as handwriting (or straight up-swipe scroll)
                    //    - Stationary hold (>= 220ms) enters bidirectional page scrolling (both up & down)
                    //    - Tapping right-side action badges opens Contacts Dial/SMS or App Shortcuts dialog
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                val touchSlop = viewConfiguration.touchSlop
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val downPos = down.position
                                    val downUptime = down.uptimeMillis
                                    val downWallTime = System.currentTimeMillis()

                                    if (hasModalOverlay || downPos.y >= currentBottomExclusionY) {
                                        return@awaitEachGesture
                                    }

                                    // Pause pending timers immediately on touch down
                                    refs.recognizeJob?.cancel()
                                    refs.flingJob?.cancel()
                                    refs.scrollSessionTimeoutJob?.cancel()
                                    if (commitProgress.value > 0f) {
                                        coroutineScope.launch { commitProgress.snapTo(0f) }
                                    }

                                    val velocityTracker = VelocityTracker()
                                    velocityTracker.addPosition(downUptime, downPos)

                                    val hasResultsOnScreen =
                                        paths.isEmpty() &&
                                            currentQuery.isNotEmpty() &&
                                            currentFilteredItems.isNotEmpty()

                                    val canTriggerUpScroll =
                                        hasResultsOnScreen && listState.canScrollForward

                                    fun findHitItem(pos: Offset): SearchItem? {
                                        val cardRightPx = currentContainerWidthPx - currentCardEndPaddingPx
                                        if (pos.x !in currentCardStartPaddingPx..cardRightPx) return null
                                        val tapY = pos.y.toInt() - listState.layoutInfo.beforeContentPadding
                                        val tappedInfo = listState.layoutInfo.visibleItemsInfo.find { itemInfo ->
                                            tapY in itemInfo.offset until (itemInfo.offset + itemInfo.size)
                                        } ?: return null
                                        return currentFilteredItems.getOrNull(tappedInfo.index)
                                    }

                                    var mode = GestureCaptureMode.UNDECIDED
                                    var prevPos = downPos
                                    var maxDist = 0f
                                    var lastUptime = downUptime
                                    var holdActivatedScroll = false
                                    var holdScrollJob: Job? = null
                                    val pendingPoints = mutableListOf(downPos)
                                    var scrollDeltaChannel: Channel<Float>? = null
                                    var flingVelocityDeferred: CompletableDeferred<Float>? = null

                                    if (hasResultsOnScreen) {
                                        holdScrollJob = coroutineScope.launch {
                                            delay(HOLD_SCROLL_MS)
                                            holdActivatedScroll = true
                                            isInScrollSession = true
                                            view.triggerHaptic(
                                                currentHapticsEnabled,
                                                HapticFeedbackConstants.GESTURE_START,
                                                currentHapticStrength
                                            )
                                        }
                                    }

                                    fun enterWritingMode() {
                                        holdScrollJob?.cancel()
                                        holdScrollJob = null
                                        mode = GestureCaptureMode.WRITING
                                        isInScrollSession = false
                                        currentPath.clear()
                                        val strokePts = ArrayList<StrokePoint>(pendingPoints.size + 16)
                                        var replayT = downUptime
                                        for (pt in pendingPoints) {
                                            currentPath.add(pt)
                                            strokePts.add(StrokePoint(pt.x, pt.y, replayT))
                                            replayT += 8L
                                        }
                                        refs.activeStrokePoints = strokePts
                                        view.triggerHaptic(
                                            currentHapticsEnabled,
                                            HapticFeedbackConstants.CLOCK_TICK,
                                            currentHapticStrength
                                        )
                                    }

                                    fun enterScrollMode(initialStepDy: Float, triggerStartHaptic: Boolean) {
                                        holdScrollJob?.cancel()
                                        holdScrollJob = null
                                        mode = GestureCaptureMode.SCROLLING
                                        isInScrollSession = true
                                        currentPath.clear()
                                        refs.activeStrokePoints = null
                                        if (triggerStartHaptic) {
                                            view.triggerHaptic(
                                                currentHapticsEnabled,
                                                HapticFeedbackConstants.GESTURE_START,
                                                currentHapticStrength
                                            )
                                        }

                                        val deltaChannel = Channel<Float>(Channel.UNLIMITED)
                                        val velocityDeferred = CompletableDeferred<Float>()
                                        scrollDeltaChannel = deltaChannel
                                        flingVelocityDeferred = velocityDeferred
                                        if (abs(initialStepDy) > 0.5f) {
                                            deltaChannel.trySend(-initialStepDy)
                                        }

                                        refs.flingJob?.cancel()
                                        refs.flingJob = coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                                            try {
                                                listState.scroll(MutatePriority.UserInput) {
                                                    for (delta in deltaChannel) {
                                                        scrollBy(delta)
                                                    }
                                                    val velocityY = velocityDeferred.await()
                                                    if (abs(velocityY) > 120f) {
                                                        var prevValue = 0f
                                                        AnimationState(
                                                            initialValue = 0f,
                                                            initialVelocity = -velocityY
                                                        ).animateDecay(flingDecay) {
                                                            val delta = value - prevValue
                                                            prevValue = value
                                                            val consumed = scrollBy(delta)
                                                            if (abs(delta - consumed) > 1f) {
                                                                cancelAnimation()
                                                            }
                                                        }
                                                    }
                                                }
                                            } catch (_: CancellationException) {
                                                return@launch
                                            }
                                            scheduleScrollSessionTimeout()
                                        }
                                    }

                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id }
                                                ?: event.changes.firstOrNull()
                                                ?: break

                                            lastUptime = change.uptimeMillis

                                            if (!change.pressed || hasModalOverlay) {
                                                break
                                            }

                                            val pos = change.position
                                            val stepDy = pos.y - prevPos.y
                                            val totalDx = pos.x - downPos.x
                                            val totalDy = pos.y - downPos.y
                                            val totalDist = hypot(totalDx, totalDy)
                                            if (totalDist > maxDist) maxDist = totalDist
                                            if (maxDist > touchSlop * 0.75f) {
                                                holdScrollJob?.cancel()
                                                holdScrollJob = null
                                            }

                                            when (mode) {
                                                GestureCaptureMode.UNDECIDED -> {
                                                    change.historical.forEach { hist ->
                                                        velocityTracker.addPosition(hist.uptimeMillis, hist.position)
                                                        pendingPoints.add(hist.position)
                                                    }
                                                    velocityTracker.addPosition(change.uptimeMillis, pos)
                                                    pendingPoints.add(pos)

                                                    val heldLongEnough = holdActivatedScroll ||
                                                        (change.uptimeMillis - downUptime >= HOLD_SCROLL_MS)

                                                    if ((currentInScrollSession || heldLongEnough) && hasResultsOnScreen) {
                                                        if (totalDist > touchSlop) {
                                                            if (abs(totalDy) >= abs(totalDx) * 0.75f) {
                                                                enterScrollMode(
                                                                    initialStepDy = stepDy,
                                                                    triggerStartHaptic = !holdActivatedScroll
                                                                )
                                                                change.consume()
                                                            } else {
                                                                enterWritingMode()
                                                                change.consume()
                                                            }
                                                        }
                                                    } else if (canTriggerUpScroll) {
                                                        if (totalDist > touchSlop * 0.5f) {
                                                            currentPath.clear()
                                                            for (pt in pendingPoints) currentPath.add(pt)
                                                        }
                                                        if (totalDy < -upSwipeThresholdPx && abs(totalDy) > abs(totalDx) * 2.2f) {
                                                            enterScrollMode(initialStepDy = stepDy, triggerStartHaptic = true)
                                                            change.consume()
                                                        } else if (
                                                            totalDist > writingLockDistancePx ||
                                                            totalDy > touchSlop * 1.15f ||
                                                            abs(totalDx) > touchSlop * 1.15f
                                                        ) {
                                                            enterWritingMode()
                                                            change.consume()
                                                        }
                                                    } else {
                                                        if (totalDist > touchSlop) {
                                                            enterWritingMode()
                                                            change.consume()
                                                        }
                                                    }
                                                }

                                                GestureCaptureMode.SCROLLING -> {
                                                    change.historical.forEach { hist ->
                                                        velocityTracker.addPosition(hist.uptimeMillis, hist.position)
                                                    }
                                                    velocityTracker.addPosition(change.uptimeMillis, pos)
                                                    if (stepDy != 0f) {
                                                        scrollDeltaChannel?.trySend(-stepDy)
                                                    }
                                                    change.consume()
                                                }

                                                GestureCaptureMode.WRITING -> {
                                                    change.historical.forEach { hist ->
                                                        currentPath.add(hist.position)
                                                        refs.activeStrokePoints?.add(
                                                            StrokePoint(hist.position.x, hist.position.y, hist.uptimeMillis)
                                                        )
                                                    }
                                                    currentPath.add(pos)
                                                    refs.activeStrokePoints?.add(StrokePoint(pos.x, pos.y, change.uptimeMillis))
                                                    change.consume()
                                                }
                                            }

                                            prevPos = pos
                                        }
                                    } catch (e: CancellationException) {
                                        holdScrollJob?.cancel()
                                        flingVelocityDeferred?.complete(0f)
                                        scrollDeltaChannel?.close()
                                        throw e
                                    }

                                    holdScrollJob?.cancel()
                                    holdScrollJob = null

                                    when (mode) {
                                        GestureCaptureMode.UNDECIDED -> {
                                            currentPath.clear()
                                            refs.activeStrokePoints = null
                                            val pressDurationMs = maxOf(
                                                lastUptime - downUptime,
                                                System.currentTimeMillis() - downWallTime
                                            )
                                            if (paths.isNotEmpty()) {
                                                // Dot of a multi-stroke letter like 'i' or 'j'
                                                val dotEnd = if (pendingPoints.size > 1) {
                                                    pendingPoints.last()
                                                } else {
                                                    Offset(downPos.x + 1.5f, downPos.y + 1.5f)
                                                }
                                                paths.add(buildSmoothPath(listOf(downPos, dotEnd)))
                                                refs.pendingStrokes.add(
                                                    listOf(
                                                        StrokePoint(downPos.x, downPos.y),
                                                        StrokePoint(dotEnd.x, dotEnd.y)
                                                    )
                                                )
                                                view.triggerHaptic(
                                                    currentHapticsEnabled,
                                                    HapticFeedbackConstants.CLOCK_TICK,
                                                    currentHapticStrength
                                                )
                                                scheduleRecognition(currentWritingDelay)
                                            } else if (currentQuery.isNotEmpty() && maxDist <= touchSlop) {
                                                if (pressDurationMs < MAX_TAP_DURATION_MS && !holdActivatedScroll) {
                                                    val tappedItem = findHitItem(downPos)
                                                    if (tappedItem != null) {
                                                        val cardRightPx = currentContainerWidthPx - currentCardEndPaddingPx
                                                        val rightActionRightPx = cardRightPx - with(density) { 6.dp.toPx() }
                                                        val rightActionLeftPx = cardRightPx - with(density) { 55.dp.toPx() }

                                                        when (tappedItem.type) {
                                                            SearchItemType.CONTACT -> {
                                                                val callRightPx = cardRightPx - with(density) { 57.dp.toPx() }
                                                                val callLeftPx = cardRightPx - with(density) { 104.dp.toPx() }
                                                                when {
                                                                    downPos.x in rightActionLeftPx..rightActionRightPx ->
                                                                        onSmsContact(tappedItem)
                                                                    downPos.x in callLeftPx..callRightPx ->
                                                                        onRequestDialContact(tappedItem)
                                                                    else -> onItemClick(tappedItem)
                                                                }
                                                            }
                                                            SearchItemType.APP -> {
                                                                if (tappedItem.shortcuts.isNotEmpty() &&
                                                                    downPos.x in rightActionLeftPx..rightActionRightPx
                                                                ) {
                                                                    view.triggerHaptic(
                                                                        currentHapticsEnabled,
                                                                        HapticFeedbackConstants.CLOCK_TICK,
                                                                        currentHapticStrength
                                                                    )
                                                                    viewModel.openShortcutsMenu(tappedItem)
                                                                } else {
                                                                    onItemClick(tappedItem)
                                                                }
                                                            }
                                                            else -> onItemClick(tappedItem)
                                                        }
                                                    } else if (currentInScrollSession) {
                                                        isInScrollSession = false
                                                    }
                                                } else if (currentInScrollSession) {
                                                    scheduleScrollSessionTimeout()
                                                }
                                            }
                                        }

                                        GestureCaptureMode.SCROLLING -> {
                                            val velocityY = velocityTracker.calculateVelocity().y
                                            flingVelocityDeferred?.complete(velocityY)
                                            scrollDeltaChannel?.close()
                                        }

                                        GestureCaptureMode.WRITING -> {
                                            val strokePointsSnapshot = currentPath.toList()
                                            val domainPointsSnapshot = refs.activeStrokePoints?.toList().orEmpty()
                                            if (strokePointsSnapshot.isNotEmpty()) {
                                                paths.add(buildSmoothPath(strokePointsSnapshot))
                                                if (domainPointsSnapshot.isNotEmpty()) {
                                                    refs.pendingStrokes.add(domainPointsSnapshot)
                                                }
                                            }

                                            // dp-based single-stroke flat left-swipe delete
                                            if (paths.size == 1 && strokePointsSnapshot.size >= 2) {
                                                val firstPt = strokePointsSnapshot.first()
                                                val lastPt = strokePointsSnapshot.last()
                                                val dx = lastPt.x - firstPt.x
                                                val dy = lastPt.y - firstPt.y
                                                var minY = firstPt.y
                                                var maxY = firstPt.y
                                                for (pt in strokePointsSnapshot) {
                                                    if (pt.y < minY) minY = pt.y
                                                    if (pt.y > maxY) maxY = pt.y
                                                }
                                                val verticalSpan = maxY - minY

                                                if (dx < -minSwipeDeletePx &&
                                                    abs(dx) > abs(dy) * 1.8f &&
                                                    verticalSpan < abs(dx) * 0.45f
                                                ) {
                                                    if (currentQuery.isNotEmpty()) {
                                                        viewModel.backspace()
                                                        view.triggerHaptic(
                                                            currentHapticsEnabled,
                                                            HapticFeedbackConstants.GESTURE_END,
                                                            currentHapticStrength
                                                        )
                                                    }
                                                    paths.clear()
                                                    refs.pendingStrokes.clear()
                                                    currentPath.clear()
                                                    refs.activeStrokePoints = null
                                                    refs.recognizeJob?.cancel()
                                                    coroutineScope.launch { commitProgress.snapTo(0f) }
                                                    return@awaitEachGesture
                                                }
                                            }

                                            currentPath.clear()
                                            refs.activeStrokePoints = null
                                            scheduleRecognition(currentWritingDelay)
                                        }
                                    }
                                }
                            }
                    )

                    // 6. Right-Edge Draggable Fast Scroller Pill
                    DraggableFastScroller(
                        listState = listState,
                        totalItems = filteredItems.size,
                        trackHeightPx = trackHeightPx,
                        visible = isListScrollable,
                        hapticsEnabled = prefs.hapticsEnabled,
                        hapticStrength = prefs.hapticStrength,
                        onDragStateChange = { dragging ->
                            refs.isFastScrollerDragging = dragging
                            if (dragging) {
                                refs.recognizeJob?.cancel()
                                refs.flingJob?.cancel()
                                refs.scrollSessionTimeoutJob?.cancel()
                                isInScrollSession = true
                            } else {
                                scheduleScrollSessionTimeout()
                            }
                        },
                        modifier = Modifier.align(Alignment.TopEnd)
                    )

                    // 6. Floating Bottom Controls
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CommitProgressBar(commitProgress = commitProgress)

                        ScrollSessionBanner(
                            visible = isInScrollSession && searchQuery.isNotEmpty(),
                            isChinese = isChinese,
                            onExitScrollSession = {
                                refs.scrollSessionTimeoutJob?.cancel()
                                refs.flingJob?.cancel()
                                isInScrollSession = false
                                view.triggerHaptic(currentHapticsEnabled, HapticFeedbackConstants.CLOCK_TICK, currentHapticStrength)
                            },
                            modifier = Modifier.padding(bottom = 10.dp)
                        )

                        CandidateCorrectionBar(
                            visible = searchQuery.isNotEmpty() && lastCandidates.isNotEmpty() && !isInScrollSession,
                            candidates = lastCandidates,
                            isChinese = isChinese,
                            onSelectCandidate = { replacement ->
                                viewModel.selectCandidate(replacement)
                                view.triggerHaptic(currentHapticsEnabled, HapticFeedbackConstants.CLOCK_TICK, currentHapticStrength)
                            },
                            modifier = Modifier.padding(bottom = 10.dp)
                        )

                        AnimatedVisibility(
                            visible = searchQuery.isNotEmpty(),
                            enter = slideInVertically(
                                initialOffsetY = { it },
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioLowBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            ) + fadeIn(),
                            exit = slideOutVertically(
                                targetOffsetY = { it },
                                animationSpec = tween(240, easing = FastOutLinearInEasing)
                            ) + fadeOut()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(58.dp),
                                    shape = CircleShape,
                                    color = colorScheme.surfaceContainerHighest,
                                    border = BorderStroke(0.5.dp, colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    tonalElevation = 6.dp,
                                    shadowElevation = 6.dp
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(CircleShape)
                                                .clickable {
                                                    if (searchQuery.isNotEmpty()) {
                                                        viewModel.backspace()
                                                        view.triggerHaptic(
                                                            currentHapticsEnabled,
                                                            HapticFeedbackConstants.SEGMENT_TICK,
                                                            currentHapticStrength
                                                        )
                                                    }
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            BackspaceIcon(
                                                tint = colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }

                                        Text(
                                            text = searchQuery,
                                            fontSize = 23.sp,
                                            letterSpacing = 2.sp,
                                            color = colorScheme.primary,
                                            fontWeight = FontWeight.Bold,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )

                                        Surface(
                                            shape = CircleShape,
                                            color = colorScheme.secondaryContainer.copy(alpha = 0.85f)
                                        ) {
                                            Text(
                                                text = "${filteredItems.size}",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colorScheme.onSecondaryContainer,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }

                                Spacer(Modifier.width(10.dp))

                                Surface(
                                    modifier = Modifier
                                        .size(58.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            viewModel.clearSearch()
                                            isInScrollSession = false
                                            refs.scrollSessionTimeoutJob?.cancel()
                                            refs.flingJob?.cancel()
                                            paths.clear()
                                            refs.pendingStrokes.clear()
                                            currentPath.clear()
                                            refs.activeStrokePoints = null
                                            refs.recognizeJob?.cancel()
                                            coroutineScope.launch { commitProgress.snapTo(0f) }
                                            view.triggerHaptic(currentHapticsEnabled, HapticFeedbackConstants.REJECT, currentHapticStrength)
                                        },
                                    shape = CircleShape,
                                    color = colorScheme.primaryContainer,
                                    tonalElevation = 6.dp,
                                    shadowElevation = 6.dp
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = if (isChinese) "清空" else "Clear",
                                            tint = colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showGuideSheet) {
        GestureGuideBottomSheet(
            isChinese = isChinese,
            onDismiss = { showGuideSheet = false }
        )
    }

    activeShortcuts?.let { (parentItem, shortcuts) ->
        AppShortcutsDialog(
            item = parentItem,
            shortcuts = shortcuts,
            isChinese = isChinese,
            hasShortcutHostPermission = hasShortcutHostPermission,
            onRequestShortcutHostPermission = {
                viewModel.dismissShortcutsMenu()
                openDigitalAssistantSettings(context)
            },
            onLaunchApp = {
                viewModel.dismissShortcutsMenu()
                onItemClick(parentItem)
            },
            onSelectShortcut = { shortcut ->
                viewModel.dismissShortcutsMenu()
                view.triggerHaptic(currentHapticsEnabled, HapticFeedbackConstants.CONFIRM, currentHapticStrength)
                if (viewModel.launchShortcut(context, parentItem, shortcut)) {
                    isInScrollSession = false
                }
            },
            onDismiss = { viewModel.dismissShortcutsMenu() }
        )
    }

    pendingCallContact?.let { contact ->
        val phone = contact.phoneNumber ?: contact.launchData
        AlertDialog(
            onDismissRequest = { pendingCallContact = null },
            icon = {
                ContactAvatar(
                    displayName = contact.title,
                    photoUri = contact.photoUri,
                    modifier = Modifier.size(48.dp)
                )
            },
            title = {
                Text(
                    text = if (isChinese) "确认拨打电话" else "Confirm Call",
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = contact.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = phone,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                }
            },
            confirmButton = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = {
                            pendingCallContact = null
                            onDialContact(contact)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Phone,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (isChinese) "拨打" else "Call")
                    }
                    FilledTonalButton(
                        onClick = { pendingCallContact = null },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    ) {
                        Text(if (isChinese) "取消" else "Cancel")
                    }
                }
            }
        )
    }
}

@Composable
private fun InkCanvasOverlay(
    inkColor: Color,
    inkStrokeWidthPx: Float,
    inkGlowWidthPx: Float,
    paths: List<Path>,
    fadingPaths: List<Path>,
    currentPath: List<Offset>,
    fadingAlpha: Animatable<Float, *>
) {
    val livePath = remember { Path() }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val fade = fadingAlpha.value
        if (fade > 0.01f && fadingPaths.isNotEmpty()) {
            for (path in fadingPaths) {
                drawPath(
                    path = path,
                    color = inkColor.copy(alpha = 0.18f * fade),
                    style = Stroke(inkGlowWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = path,
                    color = inkColor.copy(alpha = fade),
                    style = Stroke(inkStrokeWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }

        for (path in paths) {
            drawPath(
                path = path,
                color = inkColor.copy(alpha = 0.22f),
                style = Stroke(inkGlowWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawPath(
                path = path,
                color = inkColor,
                style = Stroke(inkStrokeWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        if (currentPath.isNotEmpty()) {
            populateSmoothPath(livePath, currentPath)
            drawPath(
                path = livePath,
                color = inkColor.copy(alpha = 0.24f),
                style = Stroke(inkGlowWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawPath(
                path = livePath,
                color = inkColor,
                style = Stroke(inkStrokeWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

@Composable
private fun CommitProgressBar(
    commitProgress: Animatable<Float, *>
) {
    val colorScheme = MaterialTheme.colorScheme
    val progress = commitProgress.value
    AnimatedVisibility(
        visible = progress > 0.01f && progress < 0.99f,
        enter = fadeIn(tween(90)),
        exit = fadeOut(tween(120))
    ) {
        Box(
            modifier = Modifier
                .padding(bottom = 10.dp)
                .width(96.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(colorScheme.surfaceContainerHighest)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = progress
                        transformOrigin = TransformOrigin(0f, 0.5f)
                    }
                    .clip(CircleShape)
                    .background(colorScheme.primary)
            )
        }
    }
}
