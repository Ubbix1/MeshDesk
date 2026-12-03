package com.example.ui.screens

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.network.ClientConnectionState
import com.example.network.RemoteInputAction
import com.example.network.RemoteInputEvent
import com.example.network.RemoteScreenFrame
import com.example.network.SessionTelemetry
import com.example.network.StreamQualityPreset
import com.example.ui.components.StatusPillBadge
import com.example.ui.theme.MeshDeskThemeTokens
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private enum class RemoteInputMode {
    DIRECT_TOUCH,
    TRACKPAD,
}

@Composable
fun RemoteViewportScreen(
    connectionState: ClientConnectionState,
    remoteFrame: RemoteScreenFrame?,
    h264Dimensions: Pair<Int, Int>?,
    telemetry: SessionTelemetry,
    onAttachVideoSurface: (Surface) -> Unit,
    onDetachVideoSurface: (Surface) -> Unit,
    onSendInput: (RemoteInputEvent) -> Unit,
    onPushClipboard: () -> Unit,
    onChangeQuality: (StreamQualityPreset) -> Unit,
    onDisconnect: () -> Unit,
) {
    val hostName = when (connectionState) {
        is ClientConnectionState.Connected -> connectionState.hostName
        is ClientConnectionState.Reconnecting -> connectionState.hostName
        else -> "Remote Host"
    }
    val targetHost = when (connectionState) {
        is ClientConnectionState.Connected -> connectionState.targetHost
        is ClientConnectionState.Reconnecting -> connectionState.targetHost
        else -> ""
    }
    val allowTouch = when (connectionState) {
        is ClientConnectionState.Connected -> connectionState.allowTouch
        is ClientConnectionState.Reconnecting -> connectionState.allowTouch
        else -> false
    }
    val allowClipboard = when (connectionState) {
        is ClientConnectionState.Connected -> connectionState.allowClipboard
        is ClientConnectionState.Reconnecting -> connectionState.allowClipboard
        else -> false
    }
    val e2eEncrypted = when (connectionState) {
        is ClientConnectionState.Connected -> connectionState.e2eEncrypted
        is ClientConnectionState.Reconnecting -> connectionState.e2eEncrypted
        else -> false
    }
    val reconnectingState = connectionState as? ClientConnectionState.Reconnecting

    val ext = MeshDeskThemeTokens.extended
    var inputMode by remember { mutableStateOf(RemoteInputMode.DIRECT_TOUCH) }
    var pieMenuExpanded by remember { mutableStateOf(false) }
    var showTextDialog by remember { mutableStateOf(false) }
    var showQualityMenu by remember { mutableStateOf(false) }
    var showDisconnectConfirm by remember { mutableStateOf(false) }

    // Draggable offset for the AnyDesk floating red pie button
    var fabOffsetX by remember { mutableFloatStateOf(0f) }
    var fabOffsetY by remember { mutableFloatStateOf(0f) }

    // Trackpad virtual cursor in normalized [0..1]
    var cursorNormX by remember { mutableFloatStateOf(0.5f) }
    var cursorNormY by remember { mutableFloatStateOf(0.5f) }

    // Visual tap ripple feedback in normalized [0..1]
    var lastTapNorm by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    val rippleAnim = remember { Animatable(0f) }

    LaunchedEffect(lastTapNorm) {
        if (lastTapNorm != null) {
            rippleAnim.snapTo(0f)
            rippleAnim.animateTo(1f, animationSpec = tween(durationMillis = 360))
            lastTapNorm = null
        }
    }

    BackHandler {
        if (pieMenuExpanded) {
            pieMenuExpanded = false
        } else {
            showDisconnectConfirm = true
        }
    }

    if (showDisconnectConfirm) {
        AlertDialog(
            onDismissRequest = { showDisconnectConfirm = false },
            title = { Text("End Remote Session?") },
            text = { Text("Disconnect from $hostName ($targetHost)?") },
            confirmButton = {
                Button(
                    onClick = {
                        showDisconnectConfirm = false
                        onDisconnect()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Disconnect")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisconnectConfirm = false }) {
                    Text("Stay Connected")
                }
            },
        )
    }

    if (showTextDialog) {
        var textToSend by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            title = { Text("Send Text to Remote Input") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = textToSend,
                        onValueChange = { textToSend = it },
                        label = { Text("Text for focused remote field") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("remote_text_injector_input"),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onSendInput(RemoteInputEvent(action = RemoteInputAction.KEY_BACKSPACE)) },
                            modifier = Modifier.testTag("remote_backspace_button"),
                        ) {
                            Text("Backspace")
                        }
                        OutlinedButton(
                            onClick = { onSendInput(RemoteInputEvent(action = RemoteInputAction.KEY_ENTER)) },
                            modifier = Modifier.testTag("remote_enter_button"),
                        ) {
                            Text("Enter")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (textToSend.isNotEmpty()) {
                            onSendInput(
                                RemoteInputEvent(
                                    action = RemoteInputAction.KEY_TEXT,
                                    text = textToSend,
                                )
                            )
                        }
                        showTextDialog = false
                    },
                    modifier = Modifier.testTag("send_remote_text_button"),
                ) {
                    Text("Send")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTextDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("remote_viewport_root"),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val containerW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val containerH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

            val frameW = (h264Dimensions?.first ?: remoteFrame?.width ?: 1080).toFloat().coerceAtLeast(1f)
            val frameH = (h264Dimensions?.second ?: remoteFrame?.height ?: 1920).toFloat().coerceAtLeast(1f)
            val scale = min(containerW / frameW, containerH / frameH)
            val drawnW = frameW * scale
            val drawnH = frameH * scale
            val offsetX = (containerW - drawnW) / 2f
            val offsetY = (containerH - drawnH) / 2f

            fun Offset.toNormalized(): Pair<Float, Float>? {
                if (x < offsetX || x > offsetX + drawnW || y < offsetY || y > offsetY + drawnH) {
                    return null
                }
                return ((x - offsetX) / drawnW).coerceIn(0f, 1f) to
                    ((y - offsetY) / drawnH).coerceIn(0f, 1f)
            }

            val hasVideo = h264Dimensions != null || remoteFrame != null
            if (!hasVideo) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "Receiving first frame from $hostName…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                if (h264Dimensions != null) {
                    val videoWidthDp = with(density) { drawnW.toDp() }
                    val videoHeightDp = with(density) { drawnH.toDp() }
                    var mountedSurface by remember { mutableStateOf<Surface?>(null) }

                    DisposableEffect(Unit) {
                        onDispose {
                            mountedSurface?.let {
                                onDetachVideoSurface(it)
                                it.release()
                                mountedSurface = null
                            }
                        }
                    }

                    AndroidView(
                        factory = { ctx ->
                            TextureView(ctx).apply {
                                isOpaque = true
                                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(
                                        st: SurfaceTexture,
                                        width: Int,
                                        height: Int,
                                    ) {
                                        val surface = Surface(st)
                                        mountedSurface = surface
                                        onAttachVideoSurface(surface)
                                    }

                                    override fun onSurfaceTextureSizeChanged(
                                        st: SurfaceTexture,
                                        width: Int,
                                        height: Int,
                                    ) = Unit

                                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                        mountedSurface?.let {
                                            onDetachVideoSurface(it)
                                            it.release()
                                        }
                                        mountedSurface = null
                                        return true
                                    }

                                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                                }
                            }
                        },
                        modifier = Modifier
                            .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                            .size(videoWidthDp, videoHeightDp)
                            .testTag("remote_h264_texture_view"),
                    )
                }

                val imageBitmap = remember(remoteFrame?.frameSequence) {
                    remoteFrame?.bitmap?.asImageBitmap()
                }
                var dragStartNorm by remember { mutableStateOf<Pair<Float, Float>?>(null) }
                var dragCurrentNorm by remember { mutableStateOf<Pair<Float, Float>?>(null) }

                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(allowTouch, drawnW, drawnH, offsetX, offsetY) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                var twoFingerActive = false
                                var startSpan = 0f
                                var latestSpan = 0f
                                var startCentroid = Offset.Zero
                                var latestCentroid = Offset.Zero

                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.size >= 2) {
                                        val p1 = pressed[0].position
                                        val p2 = pressed[1].position
                                        val centroid = Offset((p1.x + p2.x) / 2f, (p1.y + p2.y) / 2f)
                                        val span = (p1 - p2).getDistance()
                                        if (!twoFingerActive) {
                                            twoFingerActive = true
                                            startCentroid = centroid
                                            latestCentroid = centroid
                                            startSpan = span
                                            latestSpan = span
                                        } else {
                                            latestCentroid = centroid
                                            latestSpan = span
                                        }
                                        event.changes.forEach { it.consume() }
                                    } else if (twoFingerActive && pressed.isNotEmpty()) {
                                        event.changes.forEach { it.consume() }
                                    } else {
                                        if (twoFingerActive) {
                                            event.changes.forEach { it.consume() }
                                            break
                                        }
                                        if (pressed.isEmpty()) break
                                    }
                                }

                                if (twoFingerActive && allowTouch) {
                                    val spanRatio = if (startSpan > 24f) latestSpan / startSpan else 1f
                                    val centroidMove = (latestCentroid - startCentroid).getDistance()
                                    if (abs(spanRatio - 1f) >= 0.14f) {
                                        val centerNorm = startCentroid.toNormalized() ?: (0.5f to 0.5f)
                                        val zoomIn = spanRatio > 1f
                                        val safeNormX = centerNorm.first.coerceIn(0.05f, 0.95f)
                                        val endNormX = if (zoomIn) {
                                            (safeNormX + 0.25f).coerceAtMost(1f)
                                        } else {
                                            (safeNormX - 0.25f).coerceAtLeast(0f)
                                        }
                                        lastTapNorm = centerNorm
                                        onSendInput(
                                            RemoteInputEvent(
                                                action = RemoteInputAction.PINCH,
                                                normX = safeNormX,
                                                normY = centerNorm.second,
                                                endNormX = endNormX,
                                                durationMs = 280L,
                                            )
                                        )
                                    } else if (centroidMove > 24f) {
                                        val s = startCentroid.toNormalized()
                                        val e = latestCentroid.toNormalized()
                                        if (s != null && e != null) {
                                            onSendInput(
                                                RemoteInputEvent(
                                                    action = RemoteInputAction.SCROLL,
                                                    normX = s.first,
                                                    normY = s.second,
                                                    endNormX = e.first,
                                                    endNormY = e.second,
                                                    durationMs = 220L,
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        .pointerInput(inputMode, allowTouch, drawnW, drawnH) {
                            detectTapGestures(
                                onTap = { offset ->
                                    if (inputMode == RemoteInputMode.TRACKPAD) {
                                        lastTapNorm = cursorNormX to cursorNormY
                                        onSendInput(
                                            RemoteInputEvent(
                                                action = if (allowTouch) RemoteInputAction.TAP
                                                else RemoteInputAction.LASER_POINTER,
                                                normX = cursorNormX,
                                                normY = cursorNormY,
                                            )
                                        )
                                    } else {
                                        val norm = offset.toNormalized() ?: return@detectTapGestures
                                        lastTapNorm = norm
                                        onSendInput(
                                            RemoteInputEvent(
                                                action = if (allowTouch) RemoteInputAction.TAP
                                                else RemoteInputAction.LASER_POINTER,
                                                normX = norm.first,
                                                normY = norm.second,
                                            )
                                        )
                                    }
                                },
                                onDoubleTap = { offset ->
                                    val norm = if (inputMode == RemoteInputMode.TRACKPAD) {
                                        cursorNormX to cursorNormY
                                    } else {
                                        offset.toNormalized() ?: return@detectTapGestures
                                    }
                                    lastTapNorm = norm
                                    if (allowTouch) {
                                        onSendInput(
                                            RemoteInputEvent(
                                                action = RemoteInputAction.DOUBLE_TAP,
                                                normX = norm.first,
                                                normY = norm.second,
                                            )
                                        )
                                    }
                                },
                                onLongPress = { offset ->
                                    val norm = if (inputMode == RemoteInputMode.TRACKPAD) {
                                        cursorNormX to cursorNormY
                                    } else {
                                        offset.toNormalized() ?: return@detectTapGestures
                                    }
                                    lastTapNorm = norm
                                    if (allowTouch) {
                                        onSendInput(
                                            RemoteInputEvent(
                                                action = RemoteInputAction.LONG_PRESS,
                                                normX = norm.first,
                                                normY = norm.second,
                                            )
                                        )
                                    }
                                }
                            )
                        }
                        .pointerInput(inputMode, allowTouch, drawnW, drawnH) {
                            detectDragGestures(
                                onDragStart = { start ->
                                    if (inputMode == RemoteInputMode.DIRECT_TOUCH) {
                                        dragStartNorm = start.toNormalized()
                                        dragCurrentNorm = dragStartNorm
                                    }
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    if (inputMode == RemoteInputMode.TRACKPAD) {
                                        cursorNormX = (cursorNormX + dragAmount.x / drawnW).coerceIn(0f, 1f)
                                        cursorNormY = (cursorNormY + dragAmount.y / drawnH).coerceIn(0f, 1f)
                                    } else {
                                        dragCurrentNorm = change.position.toNormalized() ?: dragCurrentNorm
                                    }
                                },
                                onDragEnd = {
                                    if (inputMode == RemoteInputMode.DIRECT_TOUCH && allowTouch) {
                                        val s = dragStartNorm
                                        val e = dragCurrentNorm
                                        if (s != null && e != null) {
                                            onSendInput(
                                                RemoteInputEvent(
                                                    action = RemoteInputAction.SWIPE,
                                                    normX = s.first,
                                                    normY = s.second,
                                                    endNormX = e.first,
                                                    endNormY = e.second,
                                                    durationMs = 260L,
                                                )
                                            )
                                        }
                                    }
                                    dragStartNorm = null
                                    dragCurrentNorm = null
                                }
                            )
                        }
                ) {
                    if (h264Dimensions == null && imageBitmap != null) {
                        drawImage(
                            image = imageBitmap,
                            dstOffset = IntOffset(offsetX.roundToInt(), offsetY.roundToInt()),
                            dstSize = IntSize(drawnW.roundToInt(), drawnH.roundToInt()),
                        )
                    }

                    lastTapNorm?.let { (nx, ny) ->
                        val cx = offsetX + nx * drawnW
                        val cy = offsetY + ny * drawnH
                        val radius = 14.dp.toPx() + (rippleAnim.value * 26.dp.toPx())
                        drawCircle(
                            color = Color(0xFFEF443B).copy(alpha = 1f - rippleAnim.value),
                            radius = radius,
                            center = Offset(cx, cy),
                            style = Stroke(width = 3.dp.toPx()),
                        )
                    }

                    if (inputMode == RemoteInputMode.TRACKPAD) {
                        val cx = offsetX + cursorNormX * drawnW
                        val cy = offsetY + cursorNormY * drawnH
                        drawCircle(
                            color = Color(0xFF38BDF8).copy(alpha = 0.25f),
                            radius = 18.dp.toPx(),
                            center = Offset(cx, cy),
                        )
                        drawCircle(
                            color = Color(0xFFEF443B),
                            radius = 7.dp.toPx(),
                            center = Offset(cx, cy),
                        )
                        drawCircle(
                            color = Color.White,
                            radius = 7.dp.toPx(),
                            center = Offset(cx, cy),
                            style = Stroke(width = 2.dp.toPx()),
                        )
                    }
                }
            }
        }

        if (reconnectingState != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "Reconnecting over Tailscale…",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Attempt ${reconnectingState.attempt} of ${reconnectingState.maxAttempts} • $targetHost",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = onDisconnect) {
                        Text("End Session")
                    }
                }
            }
        }

        // Top Telemetry Pill
        Surface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 8.dp, start = 12.dp, end = 12.dp),
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.background.copy(alpha = 0.85f),
            border = BorderStroke(1.dp, ext.hairlineBorder),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StatusPillBadge(
                    label = when {
                        reconnectingState != null -> "Reconnecting"
                        allowTouch -> "Control"
                        else -> "View-Only"
                    },
                    dotColor = when {
                        reconnectingState != null -> MaterialTheme.colorScheme.primary
                        allowTouch -> ext.emerald
                        else -> ext.amber
                    },
                    containerColor = when {
                        reconnectingState != null -> MaterialTheme.colorScheme.primaryContainer
                        allowTouch -> ext.emeraldContainer
                        else -> ext.amberContainer
                    },
                    contentColor = when {
                        reconnectingState != null -> MaterialTheme.colorScheme.onPrimaryContainer
                        allowTouch -> ext.onEmeraldContainer
                        else -> ext.onAmberContainer
                    },
                )
                val encBadge = if (e2eEncrypted) "E2E • " else ""
                Text(
                    text = "$encBadge${telemetry.codecLabel} • $hostName • ${telemetry.rttMs}ms • ${telemetry.fps}fps • ${telemetry.kbps}kbps",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        // Trackpad Scroll Strip on right edge when Trackpad mode is active (hidden while Pie Menu is open)
        if (inputMode == RemoteInputMode.TRACKPAD && allowTouch && !pieMenuExpanded) {
            Surface(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 10.dp)
                    .width(42.dp)
                    .height(170.dp),
                shape = RoundedCornerShape(21.dp),
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.78f),
                border = BorderStroke(1.dp, ext.hairlineBorder),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            var accumY = 0f
                            detectDragGestures(
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    accumY += dragAmount.y
                                },
                                onDragEnd = {
                                    if (kotlin.math.abs(accumY) > 12f) {
                                        val deltaNorm = (accumY / 450f).coerceIn(-0.4f, 0.4f)
                                        onSendInput(
                                            RemoteInputEvent(
                                                action = RemoteInputAction.SCROLL,
                                                normX = cursorNormX,
                                                normY = cursorNormY,
                                                endNormX = cursorNormX,
                                                endNormY = (cursorNormY + deltaNorm).coerceIn(0.05f, 0.95f),
                                                durationMs = 220L,
                                            )
                                        )
                                    }
                                    accumY = 0f
                                }
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "SCROLL",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }

        // Iconic AnyDesk Draggable Red Pie Action Menu
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(16.dp)
                .offset { IntOffset(fabOffsetX.roundToInt(), fabOffsetY.roundToInt()) },
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedVisibility(
                visible = pieMenuExpanded,
                enter = fadeIn() + scaleIn(initialScale = 0.85f),
                exit = fadeOut() + scaleOut(targetScale = 0.85f),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                    tonalElevation = 8.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.End,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = {
                                    inputMode = if (inputMode == RemoteInputMode.DIRECT_TOUCH) {
                                        RemoteInputMode.TRACKPAD
                                    } else {
                                        RemoteInputMode.DIRECT_TOUCH
                                    }
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("toggle_input_mode_button"),
                            ) {
                                Icon(
                                    imageVector = if (inputMode == RemoteInputMode.DIRECT_TOUCH) {
                                        Icons.Rounded.TouchApp
                                    } else {
                                        Icons.Rounded.Mouse
                                    },
                                    contentDescription = "Toggle Direct Touch / Trackpad",
                                    tint = MaterialTheme.colorScheme.secondary,
                                )
                            }
                            if (allowTouch) {
                                IconButton(
                                    onClick = { onSendInput(RemoteInputEvent(RemoteInputAction.GLOBAL_BACK)) },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Remote Back")
                                }
                                IconButton(
                                    onClick = { onSendInput(RemoteInputEvent(RemoteInputAction.GLOBAL_HOME)) },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(Icons.Rounded.Home, contentDescription = "Remote Home")
                                }
                                IconButton(
                                    onClick = { onSendInput(RemoteInputEvent(RemoteInputAction.GLOBAL_RECENTS)) },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(Icons.Rounded.Apps, contentDescription = "Remote Recents")
                                }
                                IconButton(
                                    onClick = { showTextDialog = true },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("open_remote_keyboard_button"),
                                ) {
                                    Icon(Icons.Rounded.Keyboard, contentDescription = "Remote Keyboard")
                                }
                            }
                            if (allowClipboard) {
                                IconButton(
                                    onClick = onPushClipboard,
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(Icons.Rounded.ContentPaste, contentDescription = "Sync Clipboard")
                                }
                            }
                            Box {
                                IconButton(
                                    onClick = { showQualityMenu = true },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(Icons.Rounded.Tune, contentDescription = "Stream Quality")
                                }
                                DropdownMenu(
                                    expanded = showQualityMenu,
                                    onDismissRequest = { showQualityMenu = false },
                                ) {
                                    StreamQualityPreset.entries.forEach { preset ->
                                        DropdownMenuItem(
                                            text = {
                                                val marker = if (telemetry.qualityPreset == preset) "✓ " else ""
                                                Text("$marker${preset.label}")
                                            },
                                            onClick = {
                                                onChangeQuality(preset)
                                                showQualityMenu = false
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        if (allowTouch) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconButton(
                                    onClick = { onSendInput(RemoteInputEvent(RemoteInputAction.GLOBAL_NOTIFICATIONS)) },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(Icons.Rounded.Notifications, contentDescription = "Remote Notifications")
                                }
                                IconButton(
                                    onClick = { onSendInput(RemoteInputEvent(RemoteInputAction.GLOBAL_QUICK_SETTINGS)) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("remote_quick_settings_button"),
                                ) {
                                    Icon(Icons.Rounded.Settings, contentDescription = "Remote Quick Settings")
                                }
                                IconButton(
                                    onClick = {
                                        onSendInput(
                                            RemoteInputEvent(
                                                action = RemoteInputAction.PINCH,
                                                normX = 0.5f,
                                                normY = 0.5f,
                                                endNormX = 0.8f,
                                            )
                                        )
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(Icons.Rounded.ZoomIn, contentDescription = "Pinch Zoom In")
                                }
                                IconButton(
                                    onClick = {
                                        onSendInput(
                                            RemoteInputEvent(
                                                action = RemoteInputAction.PINCH,
                                                normX = 0.5f,
                                                normY = 0.5f,
                                                endNormX = 0.2f,
                                            )
                                        )
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(Icons.Rounded.ZoomOut, contentDescription = "Pinch Zoom Out")
                                }
                                IconButton(
                                    onClick = { onSendInput(RemoteInputEvent(RemoteInputAction.GLOBAL_LOCK_SCREEN)) },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(Icons.Rounded.Lock, contentDescription = "Lock Remote Screen")
                                }
                            }
                        }

                        if (inputMode == RemoteInputMode.TRACKPAD && allowTouch) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        lastTapNorm = cursorNormX to cursorNormY
                                        onSendInput(
                                            RemoteInputEvent(
                                                action = RemoteInputAction.TAP,
                                                normX = cursorNormX,
                                                normY = cursorNormY,
                                            )
                                        )
                                    },
                                ) {
                                    Text("Left Click", style = MaterialTheme.typography.labelSmall)
                                }
                                OutlinedButton(
                                    onClick = {
                                        lastTapNorm = cursorNormX to cursorNormY
                                        onSendInput(
                                            RemoteInputEvent(
                                                action = RemoteInputAction.LONG_PRESS,
                                                normX = cursorNormX,
                                                normY = cursorNormY,
                                            )
                                        )
                                    },
                                ) {
                                    Text("Long Press", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

                        Button(
                            onClick = { showDisconnectConfirm = true },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("viewport_disconnect_button"),
                        ) {
                            Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Close Session")
                        }
                    }
                }
            }

            FloatingActionButton(
                onClick = { pieMenuExpanded = !pieMenuExpanded },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = Color.White,
                modifier = Modifier
                    .size(56.dp)
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            fabOffsetX += dragAmount.x
                            fabOffsetY += dragAmount.y
                        }
                    }
                    .testTag("anydesk_pie_menu_fab"),
            ) {
                Icon(
                    imageVector = if (pieMenuExpanded) Icons.Rounded.Close else Icons.Rounded.Menu,
                    contentDescription = "Toggle AnyDesk session control menu",
                )
            }
        }
    }
}
