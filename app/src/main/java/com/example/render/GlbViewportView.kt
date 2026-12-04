package com.example.render

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.glb.GlbDocument
import com.example.math.Vec3
import kotlin.math.abs
import kotlin.math.hypot

@SuppressLint("ClickableViewAccessibility")
@Composable
fun GlbViewportView(
    document: GlbDocument?,
    selectedNodeIndex: Int,
    selectedNodeIndices: Set<Int> = emptySet(),
    viewportConfig: ViewportConfig,
    isPaintMode: Boolean,
    brushRadiusWorld: Float,
    revision: Long,
    cameraResetSignal: Int,
    onJointTapped: (Int) -> Unit,
    onDirectJointDragStart: () -> Unit,
    onDirectJointDragDelta: (Vec3, Float, Float) -> Unit,
    onDirectJointDragEnd: () -> Unit,
    onPaintStart: () -> Unit,
    onPaintAtWorld: (Vec3) -> Unit,
    onPaintEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val tapThresholdPx = with(density) { 10.dp.toPx() }
    val jointPickRadiusPx = with(density) { 36.dp.toPx() }

    val renderer = remember { GlbRenderer() }
    val glView = remember {
        InteractiveGlSurfaceView(context, renderer, tapThresholdPx, jointPickRadiusPx).apply {
            setEGLContextClientVersion(2)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        }
    }

    glView.onJointTapped = onJointTapped
    glView.onDirectDragStart = onDirectJointDragStart
    glView.onDirectDragDelta = onDirectJointDragDelta
    glView.onDirectDragEnd = onDirectJointDragEnd
    glView.onPaintStart = onPaintStart
    glView.onPaintAtWorld = onPaintAtWorld
    glView.onPaintEnd = onPaintEnd

    LaunchedEffect(document) {
        renderer.setDocument(document, resetCam = true)
        glView.requestRender()
    }

    LaunchedEffect(selectedNodeIndex, selectedNodeIndices) {
        renderer.setSelectedNodes(selectedNodeIndex, selectedNodeIndices)
        glView.requestRender()
    }

    LaunchedEffect(viewportConfig) {
        renderer.setViewportConfig(viewportConfig)
        glView.requestRender()
    }

    LaunchedEffect(isPaintMode, brushRadiusWorld) {
        renderer.isPaintMode = isPaintMode
        renderer.brushRadiusWorld = brushRadiusWorld
        if (!isPaintMode) renderer.brushHoverPoint = null
        glView.requestRender()
    }

    LaunchedEffect(revision) {
        renderer.markDirty()
        glView.requestRender()
    }

    LaunchedEffect(cameraResetSignal) {
        if (cameraResetSignal > 0) {
            renderer.resetCamera()
            glView.requestRender()
        }
    }

    DisposableEffect(glView) {
        onDispose { glView.onPause() }
    }

    AndroidView(
        factory = { glView },
        modifier = modifier
    )
}

@SuppressLint("ViewConstructor")
private class InteractiveGlSurfaceView(
    context: Context,
    private val renderer: GlbRenderer,
    private val tapThresholdPx: Float,
    private val jointPickRadiusPx: Float
) : GLSurfaceView(context) {

    var onJointTapped: (Int) -> Unit = {}
    var onDirectDragStart: () -> Unit = {}
    var onDirectDragDelta: (Vec3, Float, Float) -> Unit = { _, _, _ -> }
    var onDirectDragEnd: () -> Unit = {}
    var onPaintStart: () -> Unit = {}
    var onPaintAtWorld: (Vec3) -> Unit = {}
    var onPaintEnd: () -> Unit = {}

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var movedBeyondTap = false
    private var draggingSelectedJoint = false
    private var paintingStroke = false
    private var pendingPaintJointTap = -1

    private var lastPinchDist = 0f
    private var lastMidX = 0f
    private var lastMidY = 0f
    private var isMultiTouch = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                movedBeyondTap = false
                isMultiTouch = false
                paintingStroke = false
                draggingSelectedJoint = false
                pendingPaintJointTap = -1

                if (renderer.isPaintMode) {
                    val hitJoint = renderer.pickJointAt(event.x, event.y, jointPickRadiusPx * 0.9f)
                    if (hitJoint >= 0) {
                        pendingPaintJointTap = hitJoint
                        return true
                    }
                    val hit = renderer.hitTestMesh(event.x, event.y)
                    if (hit != null) {
                        paintingStroke = true
                        renderer.brushHoverPoint = hit
                        onPaintStart()
                        onPaintAtWorld(hit)
                        requestRender()
                        return true
                    }
                }

                draggingSelectedJoint = renderer.isTouchNearSelectedJoint(event.x, event.y, jointPickRadiusPx * 0.85f)
                if (draggingSelectedJoint) {
                    onDirectDragStart()
                }
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                pendingPaintJointTap = -1
                if (draggingSelectedJoint) {
                    draggingSelectedJoint = false
                    onDirectDragEnd()
                }
                if (paintingStroke) {
                    paintingStroke = false
                    renderer.brushHoverPoint = null
                    onPaintEnd()
                }
                isMultiTouch = true
                if (event.pointerCount >= 2) {
                    lastPinchDist = spacing(event)
                    lastMidX = (event.getX(0) + event.getX(1)) * 0.5f
                    lastMidY = (event.getY(0) + event.getY(1)) * 0.5f
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    isMultiTouch = true
                    val dist = spacing(event)
                    val midX = (event.getX(0) + event.getX(1)) * 0.5f
                    val midY = (event.getY(0) + event.getY(1)) * 0.5f
                    if (lastPinchDist > 10f && dist > 10f) {
                        renderer.zoom(dist / lastPinchDist)
                    }
                    renderer.pan(midX - lastMidX, midY - lastMidY)
                    lastPinchDist = dist
                    lastMidX = midX
                    lastMidY = midY
                    requestRender()
                } else if (!isMultiTouch) {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    if (abs(event.x - downX) > tapThresholdPx || abs(event.y - downY) > tapThresholdPx) {
                        movedBeyondTap = true
                    }
                    if (pendingPaintJointTap >= 0 && movedBeyondTap) {
                        pendingPaintJointTap = -1
                        if (renderer.isPaintMode) {
                            val hit = renderer.hitTestMesh(event.x, event.y)
                            if (hit != null) {
                                paintingStroke = true
                                renderer.brushHoverPoint = hit
                                onPaintStart()
                                onPaintAtWorld(hit)
                                requestRender()
                                lastX = event.x
                                lastY = event.y
                                return true
                            }
                        }
                    }
                    if (paintingStroke) {
                        val hit = renderer.hitTestMesh(event.x, event.y)
                        if (hit != null) {
                            renderer.brushHoverPoint = hit
                            onPaintAtWorld(hit)
                            requestRender()
                        }
                    } else if (movedBeyondTap) {
                        if (draggingSelectedJoint) {
                            val worldDelta = renderer.screenDeltaToWorldDelta(dx, dy)
                            onDirectDragDelta(worldDelta, dx, dy)
                        } else {
                            renderer.orbit(dx, dy)
                        }
                        requestRender()
                    }
                    lastX = event.x
                    lastY = event.y
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (pendingPaintJointTap >= 0 && !movedBeyondTap && !isMultiTouch) {
                    val picked = pendingPaintJointTap
                    pendingPaintJointTap = -1
                    onJointTapped(picked)
                    requestRender()
                    return true
                }
                pendingPaintJointTap = -1
                if (paintingStroke) {
                    paintingStroke = false
                    renderer.brushHoverPoint = null
                    onPaintEnd()
                    requestRender()
                    return true
                }
                if (draggingSelectedJoint) {
                    draggingSelectedJoint = false
                    if (movedBeyondTap) {
                        onDirectDragEnd()
                    }
                }
                if (!movedBeyondTap && !isMultiTouch) {
                    val picked = renderer.pickJointAt(event.x, event.y, jointPickRadiusPx)
                    if (picked >= 0) {
                        onJointTapped(picked)
                    }
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pendingPaintJointTap = -1
                if (paintingStroke) {
                    paintingStroke = false
                    renderer.brushHoverPoint = null
                    onPaintEnd()
                }
                if (draggingSelectedJoint) {
                    draggingSelectedJoint = false
                    onDirectDragEnd()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun spacing(event: MotionEvent): Float {
        val x = event.getX(0) - event.getX(1)
        val y = event.getY(0) - event.getY(1)
        return hypot(x, y)
    }
}
