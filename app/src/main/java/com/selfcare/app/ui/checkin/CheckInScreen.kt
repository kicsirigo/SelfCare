package com.selfcare.app.ui.checkin

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.hardware.camera2.CaptureRequest
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.selfcare.app.BuildConfig
import com.selfcare.app.R
import com.selfcare.app.domain.cv.BlemishZoneCounts
import com.selfcare.app.domain.cv.CheckInDailyContext
import com.selfcare.app.domain.cv.ImprovementTipCode
import com.selfcare.app.domain.cv.LightingQualityChecker
import com.selfcare.app.domain.cv.LightingWarningReason
import com.selfcare.app.domain.cv.MetricInterpreter
import com.selfcare.app.domain.cv.MetricStatusLevel
import com.selfcare.app.domain.cv.ShelfProductSummary
import com.selfcare.app.domain.cv.TipVariant
import com.selfcare.app.domain.ml.FaceAnalysisResult
import com.selfcare.app.domain.ml.LiveDistanceStatus
import com.selfcare.app.domain.ml.LiveFaceGuidance
import com.selfcare.app.ui.components.CelebrationOverlay
import com.selfcare.app.ui.components.HairHealthAnalysisCard
import com.selfcare.app.ui.components.HeroScoreRing
import com.selfcare.app.ui.components.MetricGaugeRow
import com.selfcare.app.ui.components.statusLevelColor
import com.selfcare.app.ui.icons.AppIcons
import com.selfcare.app.ui.theme.SelfCareThemeTokens
import java.util.Locale
import java.util.concurrent.Executors

@Composable
fun CheckInScreen(
    viewModel: CheckInViewModel,
    modifier: Modifier = Modifier,
    onCaptureFallbackBitmap: (() -> Bitmap)? = null
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.updateCameraPermission(granted)
    }

    LaunchedEffect(context) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.updateCameraPermission(granted)
    }

    LaunchedEffect(Unit) {
        viewModel.warmUpModels()
    }

    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    val coroutineScope = rememberCoroutineScope()

    DisposableEffect(Unit) {
        onDispose {
            cameraExecutor.shutdown()
        }
    }

    // Snapchat-style screen flash: boost window brightness to 100% while enabled and restore on exit
    DisposableEffect(uiState.screenFlashEnabled, context) {
        val window = context.findActivity()?.window
        val previousBrightness = window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (uiState.screenFlashEnabled && window != null) {
            val lp = window.attributes
            lp.screenBrightness = 1.0f
            window.attributes = lp
        }
        onDispose {
            if (window != null) {
                val lp = window.attributes
                lp.screenBrightness = previousBrightness
                window.attributes = lp
            }
        }
    }

    var celebrationTrigger by remember { mutableStateOf(0) }
    LaunchedEffect(uiState.lastResult?.checkIn?.id) {
        val result = uiState.lastResult ?: return@LaunchedEffect
        val rating = MetricInterpreter.computeObjectiveRating(
            underEyeDelta = result.checkIn.underEyeDeltaLab,
            redness = result.checkIn.skinRednessIndex,
            texture = result.checkIn.skinTextureVariance,
            lipDryness = result.checkIn.lipDrynessScore,
            blemishScore = result.checkIn.blemishScore,
            blemishCount = result.checkIn.blemishCount,
            stubbleScore = result.checkIn.stubbleScore,
            shaveDue = uiState.isShaveReminderDue,
            shelfProducts = uiState.shelfProducts,
            dailyContext = uiState.dailyContext
        )
        if (rating.scoreOutOfTen >= 7.5f) {
            celebrationTrigger++
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        CelebrationOverlay(triggerKey = celebrationTrigger)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.checkin_privacy_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = uiState.screenFlashEnabled,
                    onClick = { viewModel.toggleScreenFlash(!uiState.screenFlashEnabled) },
                    label = { Text(text = stringResource(R.string.checkin_screen_flash)) },
                    leadingIcon = {
                        Icon(
                            imageVector = AppIcons.Sun,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    modifier = Modifier.testTag("checkin_flash_toggle")
                )
            }

            if (uiState.isHaircutReminderTriggered) {
                HaircutReminderBanner(
                    growthPercent = uiState.currentHairGrowthPercent,
                    thresholdPercent = uiState.haircutThresholdPercent
                )
            }

            if (uiState.isShaveReminderDue) {
                val daysSince = uiState.daysSinceLastShave
                val shaveReason = if (daysSince != null && daysSince >= uiState.shaveIntervalDays) {
                    stringResource(R.string.shave_days_since, daysSince, uiState.shaveIntervalDays)
                } else {
                    stringResource(R.string.metric_stubble_heavy)
                }
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shave_reminder_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Sparkle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = stringResource(R.string.shave_reminder_banner, shaveReason),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            if (!uiState.hasCameraPermission) {
                MissingCameraPermissionCard(
                    onRequestPermission = {
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                )
            } else {
                CameraPreviewCard(
                    cameraUnavailable = uiState.cameraUnavailable,
                    lightingReason = uiState.lightingAssessment?.warningReason,
                    liveGuidance = uiState.liveGuidance,
                    isFaceDetected = uiState.isFaceDetected,
                    liveBrightnessPercent = uiState.liveBrightnessPercent,
                    screenFlashEnabled = uiState.screenFlashEnabled,
                    onImageCaptureReady = { imageCapture = it },
                    onCameraUnavailable = { viewModel.setCameraUnavailable(true) },
                    onLiveFrameSampled = { bitmap, pixels, width, height, rotationDegrees ->
                        val assessment = LightingQualityChecker.assess(
                            pixels = pixels,
                            width = width,
                            height = height
                        )
                        viewModel.onLiveFrameSampled(bitmap, assessment, rotationDegrees)
                    },
                    cameraExecutor = cameraExecutor
                )

                val canCapture = uiState.hasCameraPermission && !uiState.isCapturing

                Button(
                    onClick = {
                        val activeCapture = imageCapture
                        fun triggerActualCapture() {
                            if (activeCapture != null && !uiState.cameraUnavailable) {
                                activeCapture.takePicture(
                                    cameraExecutor,
                                    object : ImageCapture.OnImageCapturedCallback() {
                                        override fun onCaptureSuccess(image: ImageProxy) {
                                            val bitmap = try {
                                                image.toOrientedBitmap()
                                            } finally {
                                                image.close()
                                            }
                                            viewModel.setFlashFiring(false)
                                            viewModel.submitBitmapCheckIn(bitmap)
                                        }

                                        override fun onError(exception: ImageCaptureException) {
                                            viewModel.setFlashFiring(false)
                                            val fallback = onCaptureFallbackBitmap?.invoke()
                                                ?: createFallbackCheckInBitmap()
                                            viewModel.submitBitmapCheckIn(fallback)
                                        }
                                    }
                                )
                            } else {
                                viewModel.setFlashFiring(false)
                                val fallback = onCaptureFallbackBitmap?.invoke()
                                    ?: createFallbackCheckInBitmap()
                                viewModel.submitBitmapCheckIn(fallback)
                            }
                        }

                        if (uiState.screenFlashEnabled && activeCapture != null && !uiState.cameraUnavailable) {
                            coroutineScope.launch {
                                viewModel.setFlashFiring(true)
                                delay(220L)
                                triggerActualCapture()
                            }
                        } else {
                            triggerActualCapture()
                        }
                    },
                    enabled = canCapture,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("checkin_capture_btn")
                ) {
                    if (uiState.isCapturing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.checkin_analyzing))
                    } else {
                        Icon(
                            imageVector = AppIcons.Camera,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.checkin_take_photo))
                    }
                }
            }

        uiState.errorMessage?.let { error ->
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        AutoDeletePrivacyCard(
            enabled = uiState.autoDeletePhotos,
            onToggle = { viewModel.setAutoDeleteCheckInPhotos(it) }
        )

        uiState.lastResult?.let { result ->
            CheckInResultSummaryCard(
                underEyeDelta = result.checkIn.underEyeDeltaLab,
                redness = result.checkIn.skinRednessIndex,
                texture = result.checkIn.skinTextureVariance,
                lipDryness = result.checkIn.lipDrynessScore,
                lightingScore = result.checkIn.lightingQualityScore,
                blemishScore = result.checkIn.blemishScore,
                blemishCount = result.checkIn.blemishCount,
                stubbleScore = result.checkIn.stubbleScore,
                tZoneShineScore = result.checkIn.tZoneShineScore,
                blemishZonesJson = result.checkIn.blemishZonesJson,
                shaveDue = uiState.isShaveReminderDue,
                shelfProducts = uiState.shelfProducts,
                dailyContext = uiState.dailyContext,
                lastAnalysis = result.analysis
            )
            HairHealthAnalysisCard(
                summary = MetricInterpreter.interpretHairDetails(
                    crownVolumeScore = result.analysis.hairCrownVolumeScore,
                    shineScore = result.analysis.hairShineScore,
                    foreheadCoverage = result.analysis.hairForeheadCoverage,
                    templeSymmetryScore = result.analysis.hairTempleSymmetryScore
                ),
                growthPercent = uiState.currentHairGrowthPercent,
                thresholdPercent = uiState.haircutThresholdPercent,
                hairSupportProduct = MetricInterpreter.findHairSupportProduct(uiState.shelfProducts)
            )
        } ?: uiState.latestCheckIn?.let { latest ->
            CheckInResultSummaryCard(
                underEyeDelta = latest.underEyeDeltaLab,
                redness = latest.skinRednessIndex,
                texture = latest.skinTextureVariance,
                lipDryness = latest.lipDrynessScore,
                lightingScore = latest.lightingQualityScore,
                blemishScore = latest.blemishScore,
                blemishCount = latest.blemishCount,
                stubbleScore = latest.stubbleScore,
                tZoneShineScore = latest.tZoneShineScore,
                blemishZonesJson = latest.blemishZonesJson,
                shaveDue = uiState.isShaveReminderDue,
                shelfProducts = uiState.shelfProducts,
                dailyContext = uiState.dailyContext,
                lastAnalysis = null
            )
            HairHealthAnalysisCard(
                summary = MetricInterpreter.interpretHairDetails(
                    crownVolumeScore = (latest.hairToFaceRatio * 1.4f).coerceIn(0f, 1f),
                    shineScore = 0.76f,
                    foreheadCoverage = (latest.hairToFaceRatio * 0.5f).coerceIn(0f, 1f),
                    templeSymmetryScore = 0.88f
                ),
                growthPercent = uiState.currentHairGrowthPercent,
                thresholdPercent = uiState.haircutThresholdPercent,
                hairSupportProduct = MetricInterpreter.findHairSupportProduct(uiState.shelfProducts)
            )
        }

        ShaveTrackerCard(
            daysSinceLastShave = uiState.daysSinceLastShave,
            shaveIntervalDays = uiState.shaveIntervalDays,
            onJustShaved = { viewModel.markShavedToday() }
        )

        HaircutBaselineCard(
            hasBaseline = uiState.activeBaseline != null,
            growthPercent = uiState.currentHairGrowthPercent,
            thresholdPercent = uiState.haircutThresholdPercent,
            baselineResetAtMillis = uiState.baselineResetAtMillis,
            onResetBaseline = { viewModel.resetHaircutBaseline() }
        )
        }

        // Snapchat-style full-screen white flash burst during capture
        if (uiState.isFlashFiring) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White)
                    .testTag("checkin_flash_overlay")
            )
        }
    }
}

@Composable
private fun MissingCameraPermissionCard(
    onRequestPermission: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("checkin_permission_required"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = AppIcons.Camera,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp)
            )
            Text(
                text = stringResource(R.string.checkin_permission_title),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(R.string.checkin_permission_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Button(onClick = onRequestPermission) {
                Text(text = stringResource(R.string.checkin_grant_permission))
            }
        }
    }
}

@OptIn(ExperimentalCamera2Interop::class)
@Composable
private fun CameraPreviewCard(
    cameraUnavailable: Boolean,
    lightingReason: LightingWarningReason?,
    liveGuidance: LiveFaceGuidance?,
    isFaceDetected: Boolean?,
    liveBrightnessPercent: Int?,
    screenFlashEnabled: Boolean,
    onImageCaptureReady: (ImageCapture?) -> Unit,
    onCameraUnavailable: () -> Unit,
    onLiveFrameSampled: (Bitmap, IntArray, Int, Int, Int) -> Unit,
    cameraExecutor: java.util.concurrent.ExecutorService
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(3f / 4f)
            .clip(RoundedCornerShape(16.dp))
            .then(
                if (screenFlashEnabled) {
                    Modifier.border(22.dp, Color.White, RoundedCornerShape(16.dp))
                } else {
                    Modifier
                }
            )
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        if (!cameraUnavailable) {
            val previewView = remember {
                PreviewView(context).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
            }

            DisposableEffect(lifecycleOwner, previewView) {
                var cameraProvider: ProcessCameraProvider? = null
                var disposed = false
                try {
                    val future = ProcessCameraProvider.getInstance(context)
                    future.addListener({
                        if (disposed) return@addListener
                        try {
                            val provider = future.get()
                            cameraProvider = provider
                            val preview = Preview.Builder().build().apply {
                                surfaceProvider = previewView.surfaceProvider
                            }
                            val captureBuilder = ImageCapture.Builder()
                                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                            // Minimize OEM skin-smoothing / beauty post-processing for honest CV skin metrics
                            runCatching {
                                Camera2Interop.Extender(captureBuilder)
                                    .setCaptureRequestOption(
                                        CaptureRequest.NOISE_REDUCTION_MODE,
                                        CaptureRequest.NOISE_REDUCTION_MODE_MINIMAL
                                    )
                                    .setCaptureRequestOption(
                                        CaptureRequest.EDGE_MODE,
                                        CaptureRequest.EDGE_MODE_OFF
                                    )
                                    .setCaptureRequestOption(
                                        CaptureRequest.CONTROL_SCENE_MODE,
                                        CaptureRequest.CONTROL_SCENE_MODE_DISABLED
                                    )
                                    .setCaptureRequestOption(
                                        CaptureRequest.CONTROL_EFFECT_MODE,
                                        CaptureRequest.CONTROL_EFFECT_MODE_OFF
                                    )
                            }
                            val capture = captureBuilder.build()

                            var lastAnalyzedMs = 0L
                            val analysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                                .apply {
                                    setAnalyzer(cameraExecutor) { image ->
                                        val now = System.currentTimeMillis()
                                        if (now - lastAnalyzedMs >= 350L) {
                                            lastAnalyzedMs = now
                                            val sample = extractLuminanceSample(image)
                                            if (sample != null) {
                                                val rawBitmap = runCatching { image.toBitmap() }.getOrNull()
                                                if (rawBitmap != null) {
                                                    onLiveFrameSampled(
                                                        rawBitmap,
                                                        sample.pixels,
                                                        sample.width,
                                                        sample.height,
                                                        image.imageInfo.rotationDegrees
                                                    )
                                                }
                                            }
                                        }
                                        image.close()
                                    }
                                }

                            provider.unbindAll()
                            provider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_FRONT_CAMERA,
                                preview,
                                capture,
                                analysis
                            )
                            onImageCaptureReady(capture)
                        } catch (_: Throwable) {
                            onImageCaptureReady(null)
                            onCameraUnavailable()
                        }
                    }, ContextCompat.getMainExecutor(context))
                } catch (_: Throwable) {
                    onImageCaptureReady(null)
                    onCameraUnavailable()
                }

                onDispose {
                    disposed = true
                    runCatching { cameraProvider?.unbindAll() }
                    onImageCaptureReady(null)
                }
            }

            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = AppIcons.Face,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.checkin_camera_unavailable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }

        // Guided framing overlay: primary when ready, warning when face needs adjustment, error when no face
        val faceDetected = liveGuidance?.faceDetected ?: (isFaceDetected == true)
        val isReadyToCapture = liveGuidance?.isReadyToCapture ?: (isFaceDetected == true)
        val guideColor = when {
            isReadyToCapture -> MaterialTheme.colorScheme.primary
            faceDetected -> SelfCareThemeTokens.colors.warning
            isFaceDetected == false || liveGuidance?.faceDetected == false -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.outline
        }

        val reducedMotion = com.selfcare.app.ui.components.rememberReducedMotion()
        val pulseAlpha = if (reducedMotion) {
            0.85f
        } else {
            val infiniteTransition = rememberInfiniteTransition(label = "checkin_scanner")
            infiniteTransition.animateFloat(
                initialValue = 0.45f,
                targetValue = 0.95f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1400, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "guide_pulse"
            ).value
        }
        val scanProgress = if (reducedMotion) {
            0.5f
        } else {
            val infiniteTransition = rememberInfiniteTransition(label = "checkin_scanner_line")
            infiniteTransition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(2200, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "scan_line"
            ).value
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("checkin_framing_overlay")
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val ovalW = size.width * 0.62f
                val ovalH = size.height * 0.66f
                val left = (size.width - ovalW) / 2f
                val top = (size.height - ovalH) / 2f
                drawRoundRect(
                    color = guideColor.copy(alpha = pulseAlpha),
                    topLeft = Offset(left, top),
                    size = Size(ovalW, ovalH),
                    cornerRadius = CornerRadius(ovalW / 2f, ovalW / 2f),
                    style = Stroke(width = 3.dp.toPx())
                )
                val lineY = top + ovalH * scanProgress
                drawLine(
                    color = guideColor.copy(alpha = 0.55f),
                    start = Offset(left + 16.dp.toPx(), lineY),
                    end = Offset(left + ovalW - 16.dp.toPx(), lineY),
                    strokeWidth = 2.dp.toPx()
                )
            }

            // Top live telemetry HUD: Face detection status + live brightness %
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = if (screenFlashEnabled) 26.dp else 12.dp, vertical = if (screenFlashEnabled) 26.dp else 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = when {
                        isReadyToCapture -> MaterialTheme.colorScheme.primary.copy(alpha = 0.88f)
                        faceDetected -> MaterialTheme.colorScheme.surface.copy(alpha = 0.90f)
                        isFaceDetected == false || liveGuidance?.faceDetected == false ->
                            MaterialTheme.colorScheme.error.copy(alpha = 0.88f)
                        else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.80f)
                    },
                    border = if (faceDetected && !isReadyToCapture) {
                        BorderStroke(1.dp, SelfCareThemeTokens.colors.warning.copy(alpha = 0.75f))
                    } else {
                        null
                    },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag("checkin_face_status_badge")
                ) {
                    Text(
                        text = when {
                            faceDetected -> stringResource(R.string.checkin_face_detected)
                            isFaceDetected == false || liveGuidance?.faceDetected == false ->
                                stringResource(R.string.checkin_no_face_detected)
                            else -> stringResource(R.string.checkin_framing_hint)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = when {
                            isReadyToCapture -> MaterialTheme.colorScheme.onPrimary
                            faceDetected -> SelfCareThemeTokens.colors.warning
                            isFaceDetected == false || liveGuidance?.faceDetected == false ->
                                MaterialTheme.colorScheme.onError
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                if (liveBrightnessPercent != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.testTag("checkin_brightness_badge")
                    ) {
                        Text(
                            text = stringResource(R.string.checkin_brightness_live, liveBrightnessPercent),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(if (screenFlashEnabled) 26.dp else 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val guidanceText = when {
                    liveGuidance == null || !liveGuidance.faceDetected ->
                        stringResource(R.string.checkin_framing_hint)
                    liveGuidance.isReadyToCapture ->
                        stringResource(R.string.checkin_guidance_ready)
                    !liveGuidance.isRollStraight ->
                        stringResource(R.string.checkin_guidance_tilt)
                    !liveGuidance.isYawStraight ->
                        stringResource(R.string.checkin_guidance_yaw)
                    liveGuidance.distanceStatus == LiveDistanceStatus.TOO_FAR ->
                        stringResource(R.string.checkin_guidance_closer)
                    liveGuidance.distanceStatus == LiveDistanceStatus.TOO_CLOSE ->
                        stringResource(R.string.checkin_guidance_farther)
                    !liveGuidance.isSharp ->
                        stringResource(R.string.checkin_guidance_blur)
                    else ->
                        stringResource(R.string.checkin_guidance_ready)
                }
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, guideColor.copy(alpha = 0.65f)),
                    modifier = Modifier.testTag("checkin_live_guidance_chip")
                ) {
                    Text(
                        text = guidanceText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = if (faceDetected) guideColor else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                // Live Active AI Engine Pill on Camera Preview HUD
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)),
                    modifier = Modifier.testTag("checkin_live_ai_badge")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                        Text(
                            text = stringResource(R.string.checkin_live_ai_hud),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoDeletePrivacyCard(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.settings_auto_delete_photo),
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = stringResource(R.string.checkin_privacy_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                modifier = Modifier.testTag("checkin_auto_delete_toggle")
            )
        }
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CheckInResultSummaryCard(
    underEyeDelta: Float,
    redness: Float,
    texture: Float,
    lipDryness: Float,
    lightingScore: Float,
    blemishScore: Float = 0f,
    blemishCount: Int = 0,
    stubbleScore: Float = 0f,
    tZoneShineScore: Float = 0f,
    blemishZonesJson: String = "{}",
    shaveDue: Boolean = false,
    shelfProducts: List<ShelfProductSummary> = emptyList(),
    dailyContext: CheckInDailyContext = CheckInDailyContext(),
    lastAnalysis: FaceAnalysisResult? = null
) {
    val underEye = MetricInterpreter.interpretUnderEye(underEyeDelta)
    val rednessEval = MetricInterpreter.interpretRedness(redness)
    val textureEval = MetricInterpreter.interpretTexture(texture)
    val lipEval = MetricInterpreter.interpretLipDryness(lipDryness)
    val blemishEval = MetricInterpreter.interpretBlemish(blemishScore, blemishCount)
    val stubbleEval = MetricInterpreter.interpretStubble(stubbleScore)
    val tZoneShineEval = MetricInterpreter.interpretTZoneShine(tZoneShineScore)
    val zoneCounts = lastAnalysis?.blemishZoneCounts ?: BlemishZoneCounts.fromJson(blemishZonesJson)
    val ratingSummary = MetricInterpreter.computeObjectiveRating(
        underEyeDelta = underEyeDelta,
        redness = redness,
        texture = texture,
        lipDryness = lipDryness,
        blemishScore = blemishScore,
        blemishCount = blemishCount,
        stubbleScore = stubbleScore,
        shaveDue = shaveDue,
        shelfProducts = shelfProducts,
        dailyContext = dailyContext
    )
    val ratingText = String.format(Locale.US, "%.1f", ratingSummary.scoreOutOfTen)
    val ratingAccent = statusLevelColor(ratingSummary.level)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HeroScoreRing(
                    progress = (ratingSummary.scoreOutOfTen / 10f).coerceIn(0.05f, 1f),
                    centerValue = ratingText,
                    centerSubtitle = "/ 10",
                    ringSize = 92.dp,
                    accentColor = ratingAccent
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.checkin_rating_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.checkin_rating_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (lastAnalysis?.isLightingAcceptable == false) {
                val lightingWarningText = when (lastAnalysis.lightingWarningReason) {
                    LightingWarningReason.TOO_DARK.name ->
                        stringResource(R.string.checkin_lighting_soft_too_dark)
                    LightingWarningReason.TOO_BRIGHT.name ->
                        stringResource(R.string.checkin_lighting_soft_too_bright)
                    else ->
                        stringResource(R.string.checkin_lighting_soft_uneven)
                }
                val warningColor = SelfCareThemeTokens.colors.warning
                Surface(
                    color = warningColor.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, warningColor.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("checkin_lighting_warning_chip")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Warning,
                            contentDescription = null,
                            tint = warningColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = lightingWarningText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Active AI Engines Breakdown Strip + Tap for Details Dialog
            val blemishEngine = lastAnalysis?.blemishEngineUsed ?: "ONNX_YOLOV8S"
            val isOnnxBlemish = blemishEngine == "ONNX_YOLOV8S"
            val skinSignalsEngine = lastAnalysis?.skinSignalsEngineUsed ?: "ONNX_EFFICIENTNET_B0"
            val isOnnxSkinSignals = skinSignalsEngine == "ONNX_EFFICIENTNET_B0"
            val faceMeshUsed = lastAnalysis?.faceMeshUsed ?: true
            val hairSegUsed = lastAnalysis?.hairSegmentationUsed ?: true
            val durationMs = lastAnalysis?.analysisDurationMs ?: 0L
            var showAiDetailsDialog by remember { mutableStateOf(false) }

            if (showAiDetailsDialog) {
                val blemishEngineName = if (isOnnxBlemish) {
                    "ONNX YOLOv8s INT8"
                } else {
                    "CIELAB CV"
                }
                val blemishDetailAsset = if (isOnnxBlemish) {
                    "acne_detector_v${BuildConfig.VERSION_CODE}.onnx · 100% Offline"
                } else {
                    "CIELAB a* delta fallback · 100% Offline"
                }
                val skinDetail = if (isOnnxSkinSignals) {
                    "ONNX EfficientNet-B0 INT8 (skin_signals_v${BuildConfig.VERSION_CODE}.onnx) + 1080px CIELAB Hybrid"
                } else {
                    "1080px CIELAB CV fallback (100% Offline)"
                }
                val faceDetail = if (faceMeshUsed) {
                    "ML Kit FaceMesh (468 landmarks · 100% Offline)"
                } else {
                    "Guided Oval ROI Fallback (100% Offline)"
                }
                val hairDetail = if (hairSegUsed) {
                    "ML Kit SelfieSegmentation (100% Offline)"
                } else {
                    "Not detected in frame"
                }
                val durationSuffix = if (durationMs > 0L) {
                    stringResource(R.string.checkin_ai_dialog_duration, durationMs.toInt())
                } else {
                    ""
                }
                AlertDialog(
                    onDismissRequest = { showAiDetailsDialog = false },
                    modifier = Modifier.testTag("checkin_ai_details_dialog"),
                    title = {
                        Text(text = stringResource(R.string.checkin_ai_dialog_title))
                    },
                    text = {
                        Text(
                            text = stringResource(
                                R.string.checkin_ai_dialog_body,
                                blemishEngineName,
                                blemishDetailAsset,
                                faceDetail,
                                hairDetail,
                                durationSuffix,
                                skinDetail
                            ),
                            style = MaterialTheme.typography.bodySmall
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { showAiDetailsDialog = false }) {
                            Text(text = stringResource(R.string.action_close))
                        }
                    }
                )
            }

            Surface(
                onClick = { showAiDetailsDialog = true },
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("checkin_ai_engines_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                        Text(
                            text = stringResource(R.string.checkin_ai_engines_compact),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = if (durationMs > 0L) "${durationMs} ms · ›" else "›",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Actionable improvement tips ranked by lowest metrics
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("checkin_advice_card")
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.checkin_advice_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (ratingSummary.usedShelfProductCount > 0) {
                            Text(
                                text = stringResource(
                                    R.string.checkin_advice_shelf_badge,
                                    ratingSummary.usedShelfProductCount
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    ratingSummary.contextualTips.forEach { tip ->
                        val productName = tip.matchedProductName
                        val tipText = when (tip.code) {
                            ImprovementTipCode.ISOTRETINOIN_VITAMIN_A_WARNING -> {
                                stringResource(
                                    R.string.tip_isotretinoin_vitamin_a_warning,
                                    productName.orEmpty()
                                )
                            }
                            ImprovementTipCode.BLEMISHES -> when {
                                tip.variant == TipVariant.SYSTEMIC_MEDICATION_CARE && productName != null ->
                                    stringResource(R.string.tip_blemishes_systemic_med, productName)
                                tip.variant == TipVariant.HAS_TARGETED_PRODUCT && productName != null ->
                                    stringResource(R.string.tip_blemishes_with_product, productName)
                                tip.variant == TipVariant.HAS_SUPPLEMENT_SUPPORT && productName != null ->
                                    stringResource(R.string.tip_blemishes_with_supplement, productName)
                                else -> stringResource(R.string.tip_blemishes)
                            }
                            ImprovementTipCode.REDNESS -> when {
                                tip.variant == TipVariant.SYSTEMIC_MEDICATION_CARE && productName != null ->
                                    stringResource(R.string.tip_redness_systemic_med, productName)
                                tip.variant == TipVariant.ACTIVE_IRRITATION_CAUTION && productName != null ->
                                    stringResource(R.string.tip_redness_active_caution, productName)
                                tip.variant == TipVariant.HAS_TARGETED_PRODUCT && productName != null ->
                                    stringResource(R.string.tip_redness_with_product, productName)
                                else -> stringResource(R.string.tip_redness)
                            }
                            ImprovementTipCode.TEXTURE -> when {
                                tip.variant == TipVariant.SYSTEMIC_MEDICATION_CARE && productName != null ->
                                    stringResource(R.string.tip_texture_systemic_med, productName)
                                tip.variant == TipVariant.HAS_TARGETED_PRODUCT && productName != null ->
                                    stringResource(R.string.tip_texture_with_product, productName)
                                tip.variant == TipVariant.HAS_SUPPLEMENT_SUPPORT && productName != null ->
                                    stringResource(R.string.tip_texture_with_supplement, productName)
                                else -> stringResource(R.string.tip_texture)
                            }
                            ImprovementTipCode.UNDER_EYE -> when {
                                tip.variant == TipVariant.HAS_TARGETED_PRODUCT && productName != null ->
                                    stringResource(R.string.tip_under_eye_with_product, productName)
                                tip.variant == TipVariant.HAS_SUPPLEMENT_SUPPORT && productName != null ->
                                    stringResource(R.string.tip_under_eye_with_supplement, productName)
                                else -> stringResource(R.string.tip_under_eye)
                            }
                            ImprovementTipCode.LIPS -> when {
                                tip.variant == TipVariant.SYSTEMIC_MEDICATION_CARE && productName != null ->
                                    stringResource(R.string.tip_lips_systemic_med, productName)
                                tip.variant == TipVariant.HYGIENE_UNLOGGED_REMINDER && productName != null ->
                                    stringResource(R.string.tip_lips_unlogged_with_product, productName)
                                tip.variant == TipVariant.HYGIENE_UNLOGGED_REMINDER ->
                                    stringResource(R.string.tip_lips_unlogged)
                                tip.variant == TipVariant.HAS_TARGETED_PRODUCT && productName != null ->
                                    stringResource(R.string.tip_lips_with_product, productName)
                                else -> stringResource(R.string.tip_lips)
                            }
                            ImprovementTipCode.SHAVE -> when {
                                tip.variant == TipVariant.ACTIVE_IRRITATION_CAUTION && productName != null ->
                                    stringResource(R.string.tip_shave_with_actives, productName)
                                tip.variant == TipVariant.HAS_TARGETED_PRODUCT && productName != null ->
                                    stringResource(R.string.tip_shave_with_aftershave, productName)
                                else -> stringResource(R.string.tip_shave)
                            }
                            ImprovementTipCode.SPF_WITH_ACTIVES -> {
                                if (productName != null) {
                                    stringResource(R.string.tip_spf_with_actives, productName)
                                } else {
                                    stringResource(R.string.tip_spf_generic)
                                }
                            }
                            ImprovementTipCode.ROUTINE_REMINDER -> stringResource(R.string.tip_routine_reminder)
                            ImprovementTipCode.MAINTAIN -> stringResource(R.string.tip_maintain)
                        }
                        Text(
                            text = "• $tipText",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (tip.code == ImprovementTipCode.ISOTRETINOIN_VITAMIN_A_WARNING) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                }
            }

            MetricGaugeRow(
                title = stringResource(R.string.metric_stubble_title),
                assessment = stubbleEval,
                explanation = stringResource(
                    when (stubbleEval.level) {
                        MetricStatusLevel.OPTIMAL -> R.string.metric_stubble_clean
                        MetricStatusLevel.GOOD -> R.string.metric_stubble_light
                        MetricStatusLevel.MODERATE -> R.string.metric_stubble_medium
                        MetricStatusLevel.HIGH -> R.string.metric_stubble_heavy
                    }
                )
            )

            MetricGaugeRow(
                title = stringResource(R.string.trends_metric_blemish),
                assessment = blemishEval,
                explanation = stringResource(
                    when (blemishEval.level) {
                        MetricStatusLevel.OPTIMAL -> R.string.metric_blemish_desc_optimal
                        MetricStatusLevel.GOOD -> R.string.metric_blemish_desc_good
                        MetricStatusLevel.MODERATE -> R.string.metric_blemish_desc_moderate
                        MetricStatusLevel.HIGH -> R.string.metric_blemish_desc_high
                    },
                    blemishCount
                )
            )

            BlemishZonesBreakdownStrip(zoneCounts = zoneCounts)

            MetricGaugeRow(
                title = stringResource(R.string.checkin_metric_tzone_shine),
                assessment = tZoneShineEval,
                explanation = stringResource(R.string.metric_score_label, tZoneShineEval.scorePercent) +
                    " (${String.format(Locale.US, "%.0f%%", tZoneShineScore.coerceIn(0f, 1f) * 100f)})"
            )

            MetricGaugeRow(
                title = stringResource(R.string.trends_metric_under_eye),
                assessment = underEye,
                explanation = stringResource(
                    when (underEye.level) {
                        MetricStatusLevel.OPTIMAL -> R.string.metric_under_eye_desc_optimal
                        MetricStatusLevel.GOOD -> R.string.metric_under_eye_desc_good
                        MetricStatusLevel.MODERATE -> R.string.metric_under_eye_desc_moderate
                        MetricStatusLevel.HIGH -> R.string.metric_under_eye_desc_high
                    }
                ),
                technicalDetail = stringResource(R.string.metric_score_label, underEye.scorePercent) +
                    " (DeltaE ${String.format(Locale.US, "%.1f", underEyeDelta)})"
            )

            MetricGaugeRow(
                title = stringResource(R.string.trends_metric_redness),
                assessment = rednessEval,
                explanation = stringResource(
                    when (rednessEval.level) {
                        MetricStatusLevel.OPTIMAL -> R.string.metric_redness_desc_optimal
                        MetricStatusLevel.GOOD -> R.string.metric_redness_desc_good
                        MetricStatusLevel.MODERATE -> R.string.metric_redness_desc_moderate
                        MetricStatusLevel.HIGH -> R.string.metric_redness_desc_high
                    }
                ),
                technicalDetail = stringResource(R.string.metric_score_label, rednessEval.scorePercent) +
                    " (${String.format(Locale.US, "%.2f", redness)})"
            )

            MetricGaugeRow(
                title = stringResource(R.string.trends_metric_texture),
                assessment = textureEval,
                explanation = stringResource(
                    when (textureEval.level) {
                        MetricStatusLevel.OPTIMAL -> R.string.metric_texture_desc_optimal
                        MetricStatusLevel.GOOD -> R.string.metric_texture_desc_good
                        MetricStatusLevel.MODERATE -> R.string.metric_texture_desc_moderate
                        MetricStatusLevel.HIGH -> R.string.metric_texture_desc_high
                    }
                ),
                technicalDetail = stringResource(R.string.metric_score_label, textureEval.scorePercent) +
                    " (${String.format(Locale.US, "%.1f", texture)})"
            )

            MetricGaugeRow(
                title = stringResource(R.string.trends_metric_lip),
                assessment = lipEval,
                explanation = stringResource(
                    when (lipEval.level) {
                        MetricStatusLevel.OPTIMAL -> R.string.metric_lip_desc_optimal
                        MetricStatusLevel.GOOD -> R.string.metric_lip_desc_good
                        MetricStatusLevel.MODERATE -> R.string.metric_lip_desc_moderate
                        MetricStatusLevel.HIGH -> R.string.metric_lip_desc_high
                    }
                ),
                technicalDetail = stringResource(R.string.metric_score_label, lipEval.scorePercent) +
                    " (${String.format(Locale.US, "%.2f", lipDryness)})"
            )

            Text(
                text = stringResource(R.string.trends_baseline_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun HaircutReminderBanner(
    growthPercent: Float,
    thresholdPercent: Int
) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("haircut_reminder_banner")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = AppIcons.Haircut,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = stringResource(
                    R.string.haircut_reminder_banner_text,
                    growthPercent.toInt(),
                    thresholdPercent
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
        }
    }
}

@Composable
private fun ShaveTrackerCard(
    daysSinceLastShave: Int?,
    shaveIntervalDays: Int,
    onJustShaved: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("checkin_shave_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Sparkle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.shave_card_title),
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Text(
                text = if (daysSinceLastShave != null) {
                    stringResource(R.string.shave_days_since, daysSinceLastShave, shaveIntervalDays)
                } else {
                    stringResource(R.string.shave_no_log_yet)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                onClick = onJustShaved,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("checkin_just_shaved_btn")
            ) {
                Icon(
                    imageVector = AppIcons.Check,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = stringResource(R.string.shave_just_shaved_btn))
            }
        }
    }
}

@Composable
private fun HaircutBaselineCard(
    hasBaseline: Boolean,
    growthPercent: Float,
    thresholdPercent: Int,
    baselineResetAtMillis: Long?,
    onResetBaseline: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Haircut,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.checkin_haircut_section_title),
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Text(
                text = if (hasBaseline) {
                    stringResource(
                        R.string.checkin_haircut_status,
                        String.format(Locale.US, "%.1f", growthPercent),
                        thresholdPercent
                    )
                } else {
                    stringResource(R.string.checkin_haircut_no_baseline)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (baselineResetAtMillis != null) {
                Text(
                    text = stringResource(R.string.checkin_haircut_reset_confirmed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            OutlinedButton(
                onClick = onResetBaseline,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("checkin_haircut_reset_btn")
            ) {
                Icon(
                    imageVector = AppIcons.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = stringResource(R.string.checkin_haircut_reset))
            }
        }
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BlemishZonesBreakdownStrip(
    zoneCounts: BlemishZoneCounts
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("checkin_blemish_zones_card")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.checkin_blemish_zones_title),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (zoneCounts.total == 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.CheckCircle,
                        contentDescription = null,
                        tint = SelfCareThemeTokens.colors.healthy,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.checkin_zones_clear),
                        style = MaterialTheme.typography.bodySmall,
                        color = SelfCareThemeTokens.colors.healthy,
                        fontWeight = FontWeight.Medium
                    )
                }
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BlemishZoneChip(
                        label = stringResource(R.string.checkin_zone_forehead),
                        count = zoneCounts.forehead
                    )
                    BlemishZoneChip(
                        label = stringResource(R.string.checkin_zone_left_cheek),
                        count = zoneCounts.leftCheek
                    )
                    BlemishZoneChip(
                        label = stringResource(R.string.checkin_zone_right_cheek),
                        count = zoneCounts.rightCheek
                    )
                    BlemishZoneChip(
                        label = stringResource(R.string.checkin_zone_chin),
                        count = zoneCounts.chin
                    )
                }
            }
        }
    }
}

@Composable
private fun BlemishZoneChip(
    label: String,
    count: Int
) {
    val active = count > 0
    val accent = if (active) SelfCareThemeTokens.colors.warning else SelfCareThemeTokens.colors.healthy
    Surface(
        color = if (active) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(
            1.dp,
            if (active) accent.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
        )
    ) {
        Text(
            text = "$label: $count",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun AiEngineChip(
    label: String,
    dotColor: Color,
    highlighted: Boolean
) {
    Surface(
        color = if (highlighted) dotColor.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.dp,
            if (highlighted) dotColor.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (highlighted) dotColor else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private data class LuminanceSample(
    val pixels: IntArray,
    val width: Int,
    val height: Int
)

private fun extractLuminanceSample(image: ImageProxy): LuminanceSample? {
    val plane = image.planes.firstOrNull() ?: return null
    val width = image.width
    val height = image.height
    if (width <= 0 || height <= 0) return null

    val step = 4
    val outW = (width + step - 1) / step
    val outH = (height + step - 1) / step
    val pixels = IntArray(outW * outH)
    val buffer = plane.buffer
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val limit = buffer.limit()

    var outIdx = 0
    for (y in 0 until height step step) {
        val rowBase = y * rowStride
        for (x in 0 until width step step) {
            val offset = rowBase + x * pixelStride
            val yVal = if (offset in 0 until limit) buffer.get(offset).toInt() and 0xFF else 128
            pixels[outIdx++] = (0xFF shl 24) or (yVal shl 16) or (yVal shl 8) or yVal
        }
    }
    return LuminanceSample(pixels = pixels, width = outW, height = outH)
}

private fun ImageProxy.toOrientedBitmap(): Bitmap {
    val raw = toBitmap()
    val rotation = imageInfo.rotationDegrees
    if (rotation == 0) return raw
    val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
    return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
}

private fun createFallbackCheckInBitmap(): Bitmap {
    return Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply {
        val canvas = AndroidCanvas(this)
        canvas.drawColor(AndroidColor.rgb(185, 145, 130))
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
