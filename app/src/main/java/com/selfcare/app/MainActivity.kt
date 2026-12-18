package com.selfcare.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.FabPosition
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import com.selfcare.app.ui.components.BreathingNeonHalo
import com.selfcare.app.ui.components.ExpressiveMotion
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.selfcare.app.data.local.UserSettings
import com.selfcare.app.di.AppContainer
import com.selfcare.app.ui.checkin.CheckInScreen
import com.selfcare.app.ui.checkin.CheckInViewModel
import com.selfcare.app.ui.coach.AiCoachChatSheet
import com.selfcare.app.ui.coach.AiCoachViewModel
import com.selfcare.app.ui.icons.AppIcons
import com.selfcare.app.ui.localization.LocaleHelper
import com.selfcare.app.ui.nutrition.NutritionScreen
import com.selfcare.app.ui.nutrition.NutritionViewModel
import com.selfcare.app.ui.onboarding.OnboardingDialog
import com.selfcare.app.ui.routine.RoutineScreen
import com.selfcare.app.ui.routine.RoutineViewModel
import com.selfcare.app.ui.settings.PatchNotesDialog
import com.selfcare.app.ui.settings.SettingsScreen
import com.selfcare.app.ui.settings.SettingsViewModel
import kotlinx.coroutines.launch
import com.selfcare.app.ui.shelf.ShelfScreen
import com.selfcare.app.ui.shelf.ShelfViewModel
import com.selfcare.app.ui.theme.SelfCareTheme
import com.selfcare.app.ui.trends.TrendsScreen
import com.selfcare.app.ui.trends.TrendsViewModel

enum class AppDestination(
    val testTag: String,
    val labelRes: Int,
    val icon: ImageVector
) {
    ROUTINE("nav_routine", R.string.nav_routine, AppIcons.Sun),
    NUTRITION("nav_nutrition", R.string.nav_nutrition, AppIcons.Habit),
    SHELF("nav_shelf", R.string.nav_shelf, AppIcons.Bottle),
    CHECKIN("nav_checkin", R.string.nav_checkin, AppIcons.Face),
    TRENDS("nav_trends", R.string.nav_trends, AppIcons.Chart),
    SETTINGS("nav_settings", R.string.nav_settings, AppIcons.Settings)
}

class MainActivity : ComponentActivity() {
    private val sharedProductFlow = MutableStateFlow<Pair<String?, String?>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestHighestRefreshRate()
        handleIncomingShareIntent(intent)
        val container = (application as SelfCareApp).container
        setContent {
            SelfCareRoot(
                container = container,
                sharedProductFlow = sharedProductFlow,
                onConsumeSharedProduct = { sharedProductFlow.value = null }
            )
        }
    }

    private fun requestHighestRefreshRate() {
        runCatching {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return
            val currentMode = activeDisplay.mode ?: return
            val bestMode = activeDisplay.supportedModes
                .filter {
                    it.physicalWidth == currentMode.physicalWidth &&
                        it.physicalHeight == currentMode.physicalHeight
                }
                .maxByOrNull { it.refreshRate }
                ?: activeDisplay.supportedModes.maxByOrNull { it.refreshRate }
                ?: return
            val params = window.attributes
            params.preferredDisplayModeId = bestMode.modeId
            params.preferredRefreshRate = bestMode.refreshRate
            window.attributes = params
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(incoming: Intent?) {
        if (incoming?.action == Intent.ACTION_SEND && incoming.type == "text/plain") {
            val subject = incoming.getStringExtra(Intent.EXTRA_SUBJECT)?.take(MAX_SHARED_TEXT_CHARS)
            val text = incoming.getStringExtra(Intent.EXTRA_TEXT)?.take(MAX_SHARED_TEXT_CHARS)
            if (!subject.isNullOrBlank() || !text.isNullOrBlank()) {
                sharedProductFlow.value = subject to text
            }
        }
    }

    companion object {
        private const val MAX_SHARED_TEXT_CHARS = 4096
    }
}

@Composable
fun SelfCareRoot(
    container: AppContainer,
    sharedProductFlow: StateFlow<Pair<String?, String?>?>? = null,
    onConsumeSharedProduct: () -> Unit = {}
) {
    val loadedSettings by container.settingsRepository.settings
        .collectAsStateWithLifecycle(initialValue = null)
    val settings = loadedSettings ?: UserSettings()
    val baseContext = LocalContext.current

    val localizedContext = remember(baseContext, settings.appLanguage) {
        LocaleHelper.createLocalizedContext(baseContext, settings.appLanguage)
    }

    LaunchedEffect(loadedSettings?.appLanguage) {
        val persistedLanguage = loadedSettings?.appLanguage ?: return@LaunchedEffect
        LocaleHelper.syncPlatformLocale(baseContext, persistedLanguage)
    }

    LaunchedEffect(settings.blockScreenshots) {
        val activity = baseContext as? ComponentActivity ?: return@LaunchedEffect
        if (settings.blockScreenshots) {
            activity.window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE
            )
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    val registryOwner = LocalActivityResultRegistryOwner.current
        ?: (baseContext as? ActivityResultRegistryOwner)

    val providers = buildList {
        add(LocalContext provides localizedContext)
        add(LocalConfiguration provides localizedContext.resources.configuration)
        if (registryOwner != null) {
            add(LocalActivityResultRegistryOwner provides registryOwner)
        }
    }.toTypedArray()

    val scope = rememberCoroutineScope()
    var onboardingDismissedInSession by rememberSaveable { mutableStateOf(false) }
    var patchNotesDismissedInSession by rememberSaveable { mutableStateOf(false) }
    var requestOpenSettingsNonce by rememberSaveable { mutableStateOf(0) }

    val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
    val persistedSettings = loadedSettings
    val showAutoOnboarding = persistedSettings != null &&
        !onboardingDismissedInSession &&
        !isRobolectric &&
        !persistedSettings.hasCompletedOnboarding &&
        persistedSettings.lastSeenVersionCode == 0

    val showAutoPatchNotes = persistedSettings != null &&
        !showAutoOnboarding &&
        !patchNotesDismissedInSession &&
        !isRobolectric &&
        persistedSettings.lastSeenVersionCode < BuildConfig.VERSION_CODE

    CompositionLocalProvider(*providers) {
        SelfCareTheme(themeMode = settings.themeMode) {
            SelfCareScaffold(
                container = container,
                hasGroqKey = settings.geminiApiKey.isNotBlank(),
                openSettingsNonce = requestOpenSettingsNonce,
                sharedProductFlow = sharedProductFlow,
                onConsumeSharedProduct = onConsumeSharedProduct
            )
            if (showAutoOnboarding) {
                OnboardingDialog(
                    onFinish = {
                        onboardingDismissedInSession = true
                        patchNotesDismissedInSession = true
                        scope.launch {
                            container.settingsRepository.setHasCompletedOnboarding(true)
                            container.settingsRepository.setLastSeenVersionCode(BuildConfig.VERSION_CODE)
                        }
                    },
                    onOpenSettings = {
                        requestOpenSettingsNonce += 1
                    }
                )
            } else if (showAutoPatchNotes) {
                PatchNotesDialog(
                    isNewUpdate = true,
                    onDismiss = {
                        patchNotesDismissedInSession = true
                        scope.launch {
                            container.settingsRepository.setLastSeenVersionCode(BuildConfig.VERSION_CODE)
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun SelfCareScaffold(
    container: AppContainer,
    hasGroqKey: Boolean = false,
    openSettingsNonce: Int = 0,
    sharedProductFlow: StateFlow<Pair<String?, String?>?>? = null,
    onConsumeSharedProduct: () -> Unit = {}
) {
    var currentDestination by rememberSaveable { mutableStateOf(AppDestination.ROUTINE) }
    var previousDestination by rememberSaveable { mutableStateOf(AppDestination.ROUTINE) }

    LaunchedEffect(openSettingsNonce) {
        if (openSettingsNonce > 0 && currentDestination != AppDestination.SETTINGS) {
            previousDestination = currentDestination
            currentDestination = AppDestination.SETTINGS
        }
    }

    val bottomDestinations = remember {
        listOf(
            AppDestination.ROUTINE,
            AppDestination.NUTRITION,
            AppDestination.CHECKIN,
            AppDestination.SHELF,
            AppDestination.TRENDS
        )
    }

    val routineViewModel: RoutineViewModel = viewModel(
        factory = RoutineViewModel.factory(
            routineRepository = container.routineRepository,
            nutritionRepository = container.nutritionRepository,
            hygieneRepository = container.hygieneRepository,
            settingsRepository = container.settingsRepository,
            productRepository = container.productRepository
        )
    )
    val nutritionViewModel: NutritionViewModel = viewModel(
        factory = NutritionViewModel.factory(
            nutritionRepository = container.nutritionRepository,
            settingsRepository = container.settingsRepository,
            barcodeScanner = container.barcodeScanner,
            visionClient = container.productVisionClient
        )
    )
    val settingsViewModel: SettingsViewModel = viewModel(
        factory = SettingsViewModel.factory(
            settingsRepository = container.settingsRepository,
            backupRepository = container.backupRepository,
            reminderScheduler = container.reminderScheduler,
            productVisionClient = container.productVisionClient,
            appUpdateManager = container.appUpdateManager
        )
    )
    val shelfViewModel: ShelfViewModel = viewModel(
        factory = ShelfViewModel.factory(
            productRepository = container.productRepository,
            barcodeScanner = container.barcodeScanner,
            ocrScanner = container.ocrScanner,
            settingsRepository = container.settingsRepository,
            productVisionClient = container.productVisionClient
        )
    )
    val checkInViewModel: CheckInViewModel = viewModel(
        factory = CheckInViewModel.factory(
            faceCheckInRepository = container.faceCheckInRepository,
            haircutTracker = container.haircutTracker,
            settingsRepository = container.settingsRepository,
            faceAnalyzer = container.faceAnalyzer,
            productRepository = container.productRepository,
            routineRepository = container.routineRepository,
            hygieneRepository = container.hygieneRepository
        )
    )
    val trendsViewModel: TrendsViewModel = viewModel(
        factory = TrendsViewModel.factory(
            faceCheckInRepository = container.faceCheckInRepository,
            nutritionRepository = container.nutritionRepository,
            settingsRepository = container.settingsRepository
        )
    )
    val aiCoachViewModel: AiCoachViewModel = viewModel(
        factory = AiCoachViewModel.factory(
            nutritionRepository = container.nutritionRepository,
            productRepository = container.productRepository,
            faceCheckInRepository = container.faceCheckInRepository,
            settingsRepository = container.settingsRepository,
            visionClient = container.productVisionClient
        )
    )
    var showAiCoachSheet by rememberSaveable { mutableStateOf(false) }

    val incomingShare = sharedProductFlow?.collectAsStateWithLifecycle(initialValue = null)?.value
    LaunchedEffect(incomingShare) {
        if (incomingShare != null) {
            currentDestination = AppDestination.SHELF
            shelfViewModel.onSharedProductText(incomingShare.first, incomingShare.second)
            onConsumeSharedProduct()
        }
    }

    if (showAiCoachSheet) {
        AiCoachChatSheet(
            viewModel = aiCoachViewModel,
            hasGroqKey = hasGroqKey,
            onOpenSettings = {
                showAiCoachSheet = false
                if (currentDestination != AppDestination.SETTINGS) {
                    previousDestination = currentDestination
                    currentDestination = AppDestination.SETTINGS
                }
            },
            onDismiss = { showAiCoachSheet = false }
        )
    }

    val haptics = LocalHapticFeedback.current

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("app_root"),
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.background,
                tonalElevation = 0.dp
            ) {
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (currentDestination == AppDestination.SETTINGS) {
                                IconButton(
                                    onClick = { currentDestination = previousDestination },
                                    modifier = Modifier.testTag("nav_settings_back")
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Back,
                                        contentDescription = stringResource(R.string.action_back),
                                        tint = MaterialTheme.colorScheme.onBackground,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Text(
                                text = stringResource(currentDestination.labelRes),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (currentDestination != AppDestination.SETTINGS) {
                                Surface(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        showAiCoachSheet = true
                                    },
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                    ),
                                    modifier = Modifier.testTag("ai_coach_fab")
                                ) {
                                    Box(
                                        modifier = Modifier.padding(9.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Sparkle,
                                            contentDescription = stringResource(R.string.ai_coach_fab_desc),
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                            Surface(
                                onClick = {
                                    if (currentDestination == AppDestination.SETTINGS) {
                                        currentDestination = previousDestination
                                    } else {
                                        previousDestination = currentDestination
                                        currentDestination = AppDestination.SETTINGS
                                    }
                                },
                                shape = androidx.compose.foundation.shape.CircleShape,
                                color = if (currentDestination == AppDestination.SETTINGS) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (currentDestination == AppDestination.SETTINGS) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                    } else {
                                        MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
                                    }
                                ),
                                modifier = Modifier.testTag(AppDestination.SETTINGS.testTag)
                            ) {
                                Box(
                                    modifier = Modifier.padding(9.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Settings,
                                        contentDescription = stringResource(R.string.nav_settings),
                                        tint = if (currentDestination == AppDestination.SETTINGS) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
                    ),
                    tonalElevation = 4.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        bottomDestinations.forEach { destination ->
                            val label = stringResource(destination.labelRes)
                            val selected = currentDestination == destination
                            val isCenterCheckIn = destination == AppDestination.CHECKIN
                            val iconScale by animateFloatAsState(
                                targetValue = if (selected) 1.18f else 1.0f,
                                animationSpec = ExpressiveMotion.bouncySpring(),
                                label = "nav_icon_scale_${destination.name}"
                            )
                            val pillColor by animateColorAsState(
                                targetValue = when {
                                    selected -> MaterialTheme.colorScheme.primaryContainer
                                    isCenterCheckIn -> MaterialTheme.colorScheme.surfaceVariant
                                    else -> androidx.compose.ui.graphics.Color.Transparent
                                },
                                animationSpec = ExpressiveMotion.effectsSpring(),
                                label = "nav_pill_color_${destination.name}"
                            )
                            Surface(
                                onClick = {
                                    if (currentDestination != destination) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        currentDestination = destination
                                    }
                                },
                                shape = if (isCenterCheckIn) {
                                    androidx.compose.foundation.shape.CircleShape
                                } else {
                                    com.selfcare.app.ui.components.expressiveMorphShape(
                                        selected = selected,
                                        selectedCorner = 12.dp,
                                        unselectedCorner = 24.dp
                                    )
                                },
                                color = pillColor,
                                border = if (isCenterCheckIn) {
                                    androidx.compose.foundation.BorderStroke(
                                        1.25.dp,
                                        if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                        }
                                    )
                                } else {
                                    null
                                },
                                modifier = Modifier.testTag(destination.testTag)
                            ) {
                                Box(
                                    modifier = Modifier.padding(
                                        horizontal = if (isCenterCheckIn) 16.dp else 14.dp,
                                        vertical = 10.dp
                                    ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = destination.icon,
                                        contentDescription = label,
                                        tint = when {
                                            selected -> MaterialTheme.colorScheme.primary
                                            isCenterCheckIn -> MaterialTheme.colorScheme.onSurface
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier
                                            .size(if (isCenterCheckIn) 24.dp else 22.dp)
                                            .graphicsLayer {
                                                scaleX = iconScale
                                                scaleY = iconScale
                                            }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val reducedMotion = com.selfcare.app.ui.components.rememberReducedMotion()
            AnimatedContent(
                targetState = currentDestination,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(animationSpec = tween(120)) togetherWith fadeOut(animationSpec = tween(90))
                    } else {
                        val initialIdx = bottomDestinations.indexOf(initialState)
                        val targetIdx = bottomDestinations.indexOf(targetState)
                        if (initialIdx >= 0 && targetIdx >= 0 && initialIdx != targetIdx) {
                            val forward = targetIdx > initialIdx
                            (androidx.compose.animation.slideInHorizontally(
                                animationSpec = ExpressiveMotion.spatialSpring(),
                                initialOffsetX = { fullWidth -> if (forward) fullWidth / 8 else -fullWidth / 8 }
                            ) + fadeIn(animationSpec = tween(170))) togetherWith
                                (androidx.compose.animation.slideOutHorizontally(
                                    animationSpec = tween(130),
                                    targetOffsetX = { fullWidth -> if (forward) -fullWidth / 10 else fullWidth / 10 }
                                ) + fadeOut(animationSpec = tween(110)))
                        } else {
                            (fadeIn(animationSpec = tween(170)) +
                                scaleIn(initialScale = 0.97f, animationSpec = ExpressiveMotion.spatialSpring())) togetherWith
                                fadeOut(animationSpec = tween(110))
                        }
                    }
                },
                label = "nav_tab_transition"
            ) { targetDestination ->
                when (targetDestination) {
                    AppDestination.ROUTINE -> RoutineScreen(viewModel = routineViewModel)
                    AppDestination.NUTRITION -> NutritionScreen(viewModel = nutritionViewModel)
                    AppDestination.SHELF -> ShelfScreen(viewModel = shelfViewModel)
                    AppDestination.CHECKIN -> CheckInScreen(viewModel = checkInViewModel)
                    AppDestination.TRENDS -> TrendsScreen(viewModel = trendsViewModel)
                    AppDestination.SETTINGS -> SettingsScreen(viewModel = settingsViewModel)
                }
            }
        }
    }
}
