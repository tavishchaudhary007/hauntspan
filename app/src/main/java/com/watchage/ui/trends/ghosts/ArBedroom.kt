package com.watchage.ui.trends.ghosts

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.opengl.Matrix
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import androidx.compose.runtime.DisposableEffect
import com.watchage.BuildConfig
import com.watchage.R
import com.watchage.ghosts.ArLog
import com.watchage.ghosts.Ghost
import com.watchage.ghosts.GhostConstants
import com.watchage.ghosts.GhostMotion
import com.watchage.ghosts.GhostProjection
import com.watchage.ghosts.GhostScene
import com.watchage.ghosts.GhostText
import com.watchage.ui.theme.LabNotes
import io.github.sceneview.ar.ARScene
import io.github.sceneview.ar.arcore.createAnchorOrNull
import io.github.sceneview.ar.arcore.isValid
import io.github.sceneview.ar.node.AnchorNode
import io.github.sceneview.ar.rememberARCameraNode
import io.github.sceneview.math.Position
import io.github.sceneview.math.Scale
import io.github.sceneview.math.Size
import io.github.sceneview.node.ImageNode
import io.github.sceneview.rememberCollisionSystem
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberMaterialLoader
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.rememberNodes
import io.github.sceneview.rememberOnGestureListener
import io.github.sceneview.rememberView
import kotlinx.coroutines.delay
import kotlin.math.sin

private const val ASPECT = 413f / 768f

/** The phone's thermal state by name, for the debug [ar] log ("n/a" before Android 10). */
private fun thermalName(context: android.content.Context): String {
    if (android.os.Build.VERSION.SDK_INT < 29) return "n/a"
    val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager ?: return "n/a"
    return when (pm.currentThermalStatus) {
        android.os.PowerManager.THERMAL_STATUS_NONE -> "NONE"
        android.os.PowerManager.THERMAL_STATUS_LIGHT -> "LIGHT"
        android.os.PowerManager.THERMAL_STATUS_MODERATE -> "MODERATE"
        android.os.PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
        android.os.PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
        android.os.PowerManager.THERMAL_STATUS_EMERGENCY -> "EMERGENCY"
        android.os.PowerManager.THERMAL_STATUS_SHUTDOWN -> "SHUTDOWN"
        else -> "n/a"
    }
}

private fun trackableKind(t: com.google.ar.core.Trackable?): String = when (t) {
    null -> "none"
    is Plane -> "plane"
    is com.google.ar.core.DepthPoint -> "depth"
    is com.google.ar.core.Point -> "point"
    is com.google.ar.core.InstantPlacementPoint -> "instant"
    else -> t.javaClass.simpleName
}

/** The coach line shown over the camera (spec bedroom-ghosts BG-3.2, BG-5). */
private enum class Hint(val text: String?) {
    MOVE(GhostText.COACH_MOVE), TAP(GhostText.COACH_TAP), TOO_DARK(GhostText.TOO_DARK),
    NO_SURFACE(GhostText.NO_SURFACE), TRACKING_LOST(GhostText.TRACKING_LOST), PLACED(null)
}

/** The ghost sprite as one bitmap per ghost: faint cyan when mild, tinted red when severe, about 75% opaque. */
private fun sprite(context: android.content.Context, g: Ghost?): Bitmap {
    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
    val src = BitmapFactory.decodeResource(context.resources, R.drawable.ghost_spike, opts)
    val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.alpha = ((g?.alpha ?: GhostConstants.OPACITY) * 255f).toInt().coerceIn(0, 255)
    if (g != null && g.redness > 0f) {
        paint.colorFilter = PorterDuffColorFilter(AColor.argb((150 * g.redness).toInt(), 255, 59, 59), PorterDuff.Mode.SRC_ATOP)
    }
    Canvas(out).drawBitmap(src, 0f, 0f, paint)
    src.recycle()
    return out
}

/**
 * The AR scene (spec bedroom-ghosts BG-3). Back camera, horizontal planes, light estimation. Tap the
 * bed to anchor; the ghosts (camera-facing images) rise out of it along a 1 m line. Frames are never
 * stored or sent. The session pauses with the screen and the engine is destroyed when this leaves
 * the composition.
 */
@Composable
fun ArBedroom(
    scene: GhostScene,
    still: Boolean,
    onTap: (Ghost) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    // Spec ar-solid task 1: debug-only measurement lines ("[ar] ..."), one summary per visit. Silent in release builds.
    val arLog = remember { ArLog(BuildConfig.DEBUG, SystemClock::elapsedRealtime, { android.util.Log.i("HauntspanAR", it) }, { thermalName(context) }) }
    val anchorRef = remember { arrayOfNulls<com.google.ar.core.Anchor>(1) }
    val logPlanes = remember { intArrayOf(0, 0) }          // [last plane count, frame counter]
    DisposableEffect(Unit) { arLog.open(); onDispose { arLog.summary("left") } }
    val minTouch = with(LocalDensity.current) { 48.dp.toPx() }
    val engine = rememberEngine()
    val modelLoader = rememberModelLoader(engine)
    val materialLoader = rememberMaterialLoader(engine)
    val cameraNode = rememberARCameraNode(engine)
    val childNodes = rememberNodes()
    val view = rememberView(engine)
    val collisionSystem = rememberCollisionSystem(view)

    val ghosts: List<Ghost?> = (scene as? GhostScene.Haunted)?.ghosts ?: listOf(null)   // null = the friendly ghost
    val nodes = remember(scene) { ArrayList<ImageNode>() }
    val frameRef = remember { arrayOfNulls<Frame>(1) }
    val viewSize = remember { floatArrayOf(1f, 1f) }
    val vp = remember { FloatArray(16) }
    val tmpV = remember { FloatArray(16) }
    val tmpP = remember { FloatArray(16) }
    val s0 = remember { FloatArray(2) }
    val s1 = remember { FloatArray(2) }
    var planeFound by remember { mutableStateOf(false) }
    var placedAt by remember { mutableStateOf(0L) }
    var failure by remember { mutableStateOf<TrackingFailureReason?>(null) }
    var dark by remember { mutableStateOf(false) }
    var noSurface by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        delay(GhostConstants.NO_SURFACE_MS)
        if (!planeFound && placedAt == 0L) noSurface = true
    }

    val hint = when {
        placedAt != 0L -> if (failure != null && failure != TrackingFailureReason.NONE) Hint.TRACKING_LOST else Hint.PLACED
        failure == TrackingFailureReason.INSUFFICIENT_LIGHT || dark -> Hint.TOO_DARK
        failure != null && failure != TrackingFailureReason.NONE && failure != TrackingFailureReason.INSUFFICIENT_FEATURES -> Hint.TRACKING_LOST
        noSurface && !planeFound -> Hint.NO_SURFACE
        planeFound -> Hint.TAP
        else -> Hint.MOVE
    }

    fun place(anchor: com.google.ar.core.Anchor) {
        val anchorNode = AnchorNode(engine = engine, anchor = anchor)
        ghosts.forEach { g ->
            val h = g?.sizeM ?: 0.18f
            val node = ImageNode(materialLoader = materialLoader, bitmap = sprite(context, g), size = Size(h * ASPECT, h))
            node.scale = Scale(0.01f)
            anchorNode.addChildNode(node)
            nodes += node
        }
        childNodes += anchorNode
        placedAt = SystemClock.elapsedRealtime()
    }

    /**
     * User update 3 Dec: a tap (or "Place ghosts here", at the centre) puts the ghosts down on whatever is there: a found surface
     * first, then a depth or feature point, then ARCore's instant placement about 1 m away, which needs no surface at all.
     */
    fun placeAt(frame: Frame, x: Float, y: Float, via: String): Boolean {
        val real = frame.hitTest(x, y).firstOrNull { it.isValid(depthPoint = true, point = true) }
        val hit = real ?: frame.hitTestInstantPlacement(x, y, GhostConstants.INSTANT_DISTANCE_M).firstOrNull()
        if (hit == null) { arLog.hit("any", false); return false }
        arLog.hit(if (real != null) trackableKind(hit.trackable) else "instant", true, hit.trackable.trackingState.name, hit.distance)
        val anchor = hit.createAnchorOrNull()
        if (anchor == null) { arLog.hit("anchor", false); return false }
        anchorRef[0] = anchor
        place(anchor)
        arLog.placed(via)
        return true
    }

    Box(modifier.onSizeChanged { viewSize[0] = it.width.toFloat(); viewSize[1] = it.height.toFloat() }) {
        ARScene(
            modifier = Modifier.fillMaxSize(),
            childNodes = childNodes,
            engine = engine,
            view = view,
            modelLoader = modelLoader,
            collisionSystem = collisionSystem,
            sessionConfiguration = { session, config ->
                // User update 3 Dec: beds are soft and plain, so ARCore often finds no plane on them. Any surface counts, depth is used
                // when the phone has it, and instant placement lets a tap (or the button) put the ghosts down at once.
                config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                config.lightEstimationMode = Config.LightEstimationMode.AMBIENT_INTENSITY
                config.instantPlacementMode = Config.InstantPlacementMode.LOCAL_Y_UP
                if (session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) config.depthMode = Config.DepthMode.AUTOMATIC
            },
            cameraNode = cameraNode,
            planeRenderer = placedAt == 0L,
            onTrackingFailureChanged = { failure = it },
            onSessionCreated = { arLog.sessionCreated() },
            onSessionResumed = { arLog.sessionResumed() },
            onSessionPaused = { arLog.sessionPaused() },
            onSessionFailed = { arLog.sessionFailed(it) },
            onSessionUpdated = { session, frame ->
                frameRef[0] = frame
                if (BuildConfig.DEBUG) {
                    // Debug only: the plane count is scanned every 10th frame (the scan is not free), the rest every frame.
                    if (logPlanes[1]++ % 10 == 0) logPlanes[0] = session.getAllTrackables(Plane::class.java).count { it.trackingState == TrackingState.TRACKING }
                    arLog.frame(frame.camera.trackingState.name, frame.camera.trackingFailureReason.name, logPlanes[0], anchorRef[0]?.trackingState?.name)
                }
                if (placedAt == 0L) {
                    val found = session.getAllTrackables(Plane::class.java)
                        .any { it.trackingState == TrackingState.TRACKING && it.type == Plane.Type.HORIZONTAL_UPWARD_FACING }
                    if (found != planeFound) planeFound = found
                }
                val est = frame.lightEstimate
                val isDark = est.state == com.google.ar.core.LightEstimate.State.VALID && est.pixelIntensity * 255f < GhostConstants.TOO_DARK_LUMA
                if (isDark != dark) dark = isDark
                if (placedAt != 0L) {
                    val t = SystemClock.elapsedRealtime() - placedAt
                    val cam = cameraNode.worldPosition
                    nodes.forEachIndexed { i, node ->
                        val g = ghosts[i]
                        val h = g?.sizeM ?: 0.18f
                        val rise = if (g == null) 1f else GhostMotion.rise(t, g, still)
                        val bob = if (g == null) 0f else GhostMotion.bob(t, g, still)
                        val drift = if (g == null) 0f else GhostMotion.drift(t, g, still)
                        node.position = Position((g?.offsetM ?: 0f) + drift, (h / 2f + 0.03f) * rise + bob, 0f)
                        node.scale = Scale(maxOf(rise, 0.01f))
                        // Face the camera: the plane's front is +Z, so look at the point opposite the camera.
                        val w = node.worldPosition
                        val roll = if (g == null && !still) 0.25f * sin(t / 350.0).toFloat() else 0f
                        node.lookAt(
                            targetWorldPosition = Position(2 * w.x - cam.x, 2 * w.y - cam.y, 2 * w.z - cam.z),
                            upDirection = io.github.sceneview.math.Direction(roll, 1f, 0f),
                            smooth = false
                        )
                    }
                }
            },
            onGestureListener = rememberOnGestureListener(
                onSingleTapConfirmed = { e, _ ->
                    val frame = frameRef[0] ?: return@rememberOnGestureListener
                    if (placedAt == 0L) {
                        placeAt(frame, e.x, e.y, "tap")
                    } else if (ghosts.firstOrNull() != null) {
                        // Tap on a ghost: project each one to the screen and pick the front-most hit.
                        val cam = frame.camera
                        cam.getViewMatrix(tmpV, 0); cam.getProjectionMatrix(tmpP, 0, 0.05f, 50f)
                        Matrix.multiplyMM(vp, 0, tmpP, 0, tmpV, 0)
                        for (i in nodes.indices) {
                            val g = ghosts[i] ?: continue
                            val node = nodes[i]
                            val foot = node.worldPosition
                            val head = Position(foot.x, foot.y + g.sizeM, foot.z)
                            val foot0 = Position(foot.x, foot.y - g.sizeM / 2f, foot.z)       // node centre is mid-height
                            val top = Position(foot.x, foot.y + g.sizeM / 2f, foot.z)
                            if (GhostProjection.toScreen(vp, foot0.x, foot0.y, foot0.z, viewSize[0], viewSize[1], s0) &&
                                GhostProjection.toScreen(vp, top.x, top.y, top.z, viewSize[0], viewSize[1], s1) &&
                                GhostProjection.hits(e.x, e.y, s0[0], s0[1], s1[0], s1[1], ASPECT, minTouch)
                            ) { onTap(g); break }
                            if (head.y < -100f) break
                        }
                    }
                }
            )
        )
        val line = hint.text
        // User update 3 Dec: one big button that always works, so the user never has to find a surface (instant placement).
        if (placedAt == 0L) {
            androidx.compose.material3.Button(
                onClick = { frameRef[0]?.let { placeAt(it, viewSize[0] / 2f, viewSize[1] * 0.6f, "button") } },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp).heightIn(min = 56.dp)
                    .semantics { contentDescription = "Place ghosts here, in front of the camera" },
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color(0xE6FFB04A), contentColor = Color(0xFF1A1020)),
                shape = RoundedCornerShape(28.dp)
            ) { Text("Place ghosts here", fontFamily = LabNotes, fontSize = 18.sp) }
        }
        if (line != null) {
            Text(
                line,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(16.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xB3000000))
                    .padding(12.dp),
                textAlign = TextAlign.Center,
                fontFamily = LabNotes,
                color = Color.White
            )
        }
    }
}
