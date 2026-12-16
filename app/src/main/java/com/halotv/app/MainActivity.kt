package com.halotv.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.halotv.app.ui.theme.HaloAmber
import com.halotv.app.ui.theme.HaloBrush
import com.halotv.app.ui.theme.HaloCyan
import com.halotv.app.ui.theme.HaloViolet
import com.halotv.app.ui.theme.NightBackground
import com.halotv.app.ui.theme.NightCard
import com.halotv.app.ui.theme.NightCardFocused
import com.halotv.app.ui.theme.NightOutline
import com.halotv.app.ui.theme.NightText
import com.halotv.app.ui.theme.NightTextDisabled
import com.halotv.app.ui.theme.NightTextSecondary
import com.halotv.app.ui.theme.HaloTVTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Bouton « Nuit et halo » : carte sombre, et bordure au dégradé du halo quand la
 * télécommande est dessus.
 */
@Composable
private fun FocusVisibleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Button(
        onClick = onClick,
        modifier = modifier
            .widthIn(min = 360.dp)
            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
            .border(
                if (isFocused) BorderStroke(2.dp, HaloBrush) else BorderStroke(1.dp, NightOutline),
                shape
            ),
        enabled = enabled,
        shape = shape,
        contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (isFocused) NightCardFocused else NightCard,
            contentColor = NightText,
            disabledContainerColor = NightCard.copy(alpha = 0.5f),
            disabledContentColor = NightTextDisabled
        ),
        content = content
    )
}

/** Carte de section (fond légèrement plus clair que la page). */
@Composable
private fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .widthIn(max = 960.dp)
            .fillMaxWidth()
            .background(NightCard.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
            .border(1.dp, NightOutline, RoundedCornerShape(18.dp))
            .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = NightTextSecondary,
            modifier = Modifier.align(Alignment.Start)
        )
        content()
    }
}

/** Fine ligne au dégradé du halo, sous le titre. */
@Composable
private fun HaloLine(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .width(180.dp)
            .height(2.dp)
            .background(HaloBrush, RoundedCornerShape(1.dp))
    )
}

@Composable
private fun ManualCalibrationColorScreen(
    sample: ShellyCalibrationSample,
    totalSamples: Int,
    onAdvance: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusRequester = remember { FocusRequester() }
    val sampleColor = Color(
        sample.red / 255f,
        sample.green / 255f,
        sample.blue / 255f
    )
    val textColor = if (
        sample.red * 299 + sample.green * 587 + sample.blue * 114 > 150_000
    ) {
        Color.Black
    } else {
        Color.White
    }

    LaunchedEffect(focusRequester) {
        focusRequester.requestFocus()
    }

    Box(
        modifier = modifier
            .background(sampleColor)
            .clickable(onClick = onAdvance)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter)
                ) {
                    onAdvance()
                    true
                } else {
                    false
                }
            }
            .focusRequester(focusRequester)
            .focusable()
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(24.dp)
                .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(12.dp))
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "${sample.number} / $totalSamples · ${sample.name}",
                color = Color.White,
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                text = "Couleur écran : RGB ${sample.red}, ${sample.green}, ${sample.blue}",
                color = Color.White,
                style = MaterialTheme.typography.bodyLarge
            )
        }
        Text(
            text = "OK / clic : suivante · Retour : quitter",
            color = textColor,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(24.dp)
                .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(8.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp)
        )
    }
}

/**
 * Curseur horizontal utilisable à la télécommande : bordure jaune quand il a le
 * focus, flèches gauche/droite pour changer la valeur d'un cran.
 */
@Composable
private fun SettingSlider(
    title: String,
    valueText: String,
    description: String,
    value: Int,
    range: IntRange,
    stepSize: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    fun change(newValue: Int) {
        val snapped = range.first +
            ((newValue - range.first).toFloat() / stepSize).roundToInt() * stepSize
        onValueChange(snapped.coerceIn(range))
    }
    Column(modifier = modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text(
            text = "$title : $valueText",
            style = MaterialTheme.typography.titleMedium
        )
        Slider(
            value = value.toFloat(),
            onValueChange = { change(it.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = ((range.last - range.first) / stepSize - 1).coerceAtLeast(0),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused || it.hasFocus }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) {
                        return@onPreviewKeyEvent false
                    }
                    when (event.key) {
                        Key.DirectionLeft -> {
                            change(value - stepSize)
                            true
                        }
                        Key.DirectionRight -> {
                            change(value + stepSize)
                            true
                        }
                        else -> false
                    }
                }
                .focusable()
                .then(
                    if (focused) {
                        Modifier.border(BorderStroke(2.dp, HaloBrush), RoundedCornerShape(10.dp))
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 8.dp),
            colors = SliderDefaults.colors(
                thumbColor = if (focused) HaloAmber else HaloCyan,
                activeTrackColor = if (focused) HaloViolet else HaloCyan.copy(alpha = 0.7f),
                inactiveTrackColor = NightOutline,
                activeTickColor = NightBackground.copy(alpha = 0.5f),
                inactiveTickColor = NightTextDisabled
            )
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = NightTextSecondary
        )
    }
}

private fun formatTenths(tenths: Int): String =
    "${tenths / 10},${tenths % 10}"

/**
 * Page des réglages de rendu. Chaque changement est enregistré aussitôt et pris en
 * compte en direct par la capture en cours.
 */
@Composable
private fun SettingsScreen(
    configStore: ShellyConfigStore,
    capturing: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var maxBrightness by remember { mutableStateOf(configStore.loadCaptureMaxBrightnessPercent()) }
    var saturationGain by remember { mutableStateOf(configStore.loadSaturationGainTenths()) }
    var brightWeight by remember { mutableStateOf(configStore.loadBrightPixelWeightPower()) }
    var topPriority by remember { mutableStateOf(configStore.loadTopEdgePriority()) }
    var gamma by remember { mutableStateOf(configStore.loadBrightnessGammaTenths()) }
    var capture4kFps by remember { mutableStateOf(configStore.loadCapture4kFps()) }
    var drmBrightness by remember { mutableStateOf(configStore.loadDrmBrightnessPercent()) }
    var drmKelvin by remember { mutableStateOf(configStore.loadDrmWhiteKelvin()) }
    val firstFocus = remember { FocusRequester() }

    LaunchedEffect(firstFocus) {
        firstFocus.requestFocus()
    }

    Scaffold(modifier = modifier) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 48.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Paramètres de rendu", style = MaterialTheme.typography.headlineMedium)
            HaloLine(modifier = Modifier.padding(top = 10.dp))
            Text(
                text = if (capturing) {
                    "Capture en cours : les changements s’appliquent immédiatement."
                } else {
                    "Les changements seront appliqués à la prochaine capture."
                },
                modifier = Modifier.padding(top = 8.dp)
            )
            SettingSlider(
                title = "Luminosité maximale",
                valueText = "$maxBrightness %",
                description = "Plafond de luminosité de l’ampoule pendant la capture (0 % = éteinte).",
                value = maxBrightness,
                range = 0..100,
                stepSize = 10,
                onValueChange = {
                    maxBrightness = it
                    configStore.saveCaptureMaxBrightnessPercent(it)
                },
                modifier = Modifier.focusRequester(firstFocus)
            )
            SettingSlider(
                title = "Intensité des couleurs",
                valueText = "× ${formatTenths(saturationGain)}",
                description = "× 1,0 = fidèle à l’image. Au-dessus, l’ampoule est plus colorée sur les images ternes ; en dessous, plus proche du blanc.",
                value = saturationGain,
                range = ShellyConfigStore.SATURATION_GAIN_TENTHS_RANGE,
                stepSize = 1,
                onValueChange = {
                    saturationGain = it
                    configStore.saveSaturationGainTenths(it)
                }
            )
            SettingSlider(
                title = "Priorité aux couleurs vives",
                valueText = if (brightWeight == 0) "aucune" else "niveau $brightWeight",
                description = "Pour la teinte, poids donné aux couleurs intenses et saturées (le blanc et le gris comptent moins). Aucune = moyenne simple ; 2 = réglage d’origine ; 4 = les couleurs vives dominent.",
                value = brightWeight,
                range = ShellyConfigStore.BRIGHT_PIXEL_WEIGHT_POWER_RANGE,
                stepSize = 1,
                onValueChange = {
                    brightWeight = it
                    configStore.saveBrightPixelWeightPower(it)
                }
            )
            SettingSlider(
                title = "Priorité au haut de l’écran",
                valueText = if (topPriority == 0) "aucune" else "niveau $topPriority",
                description = "Dégradé vertical : les lumières en haut de l’image comptent davantage que celles du centre. Aucune = toute la moitié haute pèse pareil ; 4 = le centre ne compte presque plus.",
                value = topPriority,
                range = ShellyConfigStore.TOP_EDGE_PRIORITY_RANGE,
                stepSize = 1,
                onValueChange = {
                    topPriority = it
                    configStore.saveTopEdgePriority(it)
                }
            )
            SettingSlider(
                title = "Courbe de luminosité (gamma)",
                valueText = formatTenths(gamma),
                description = "2,2 = lumière réelle de l’écran. Plus bas : scènes sombres plus éclairées. Plus haut : scènes sombres plus sombres.",
                value = gamma,
                range = ShellyConfigStore.BRIGHTNESS_GAMMA_TENTHS_RANGE,
                stepSize = 1,
                onValueChange = {
                    gamma = it
                    configStore.saveBrightnessGammaTenths(it)
                }
            )
            SettingSlider(
                title = "Fréquence de capture en 4K",
                valueText = if (capture4kFps == 0) "pause" else "$capture4kFps / s",
                description = "Recopies de l’écran par seconde quand une vidéo 4K est détectée. Sur cette TV, toute recopie fait saccader un film 4K : pause (conseillé) = film fluide, l’ampoule garde sa couleur pendant le film.",
                value = capture4kFps,
                range = ShellyConfigStore.CAPTURE_4K_FPS_RANGE,
                stepSize = 1,
                onValueChange = {
                    capture4kFps = it
                    configStore.saveCapture4kFps(it)
                }
            )
            SettingSlider(
                title = "Lumière pendant les vidéos protégées",
                valueText = if (drmBrightness == 0) "éteinte" else "blanc chaud $drmBrightness %",
                description = "Netflix, Prime Video, Molotov… bloquent la capture d’écran (image noire). Pendant ces vidéos, l’ampoule passe en blanc chaud fixe à cette luminosité.",
                value = drmBrightness,
                range = 0..100,
                stepSize = 5,
                onValueChange = {
                    drmBrightness = it
                    configStore.saveDrmBrightnessPercent(it)
                }
            )
            SettingSlider(
                title = "Teinte du blanc (vidéos protégées)",
                valueText = "$drmKelvin K · " + when {
                    drmKelvin < 3_200 -> "très chaud"
                    drmKelvin < 4_000 -> "chaud"
                    drmKelvin < 5_000 -> "neutre"
                    else -> "froid"
                },
                description = "À faible luminosité, l’ampoule tire vers l’orange : 5000 K y donne un blanc correct. S’applique en direct pendant la vidéo.",
                value = drmKelvin,
                range = ShellyConfigStore.DRM_WHITE_KELVIN_RANGE,
                stepSize = 100,
                onValueChange = {
                    drmKelvin = it
                    configStore.saveDrmWhiteKelvin(it)
                }
            )
            FocusVisibleButton(
                onClick = {
                    configStore.resetRenderingSettings()
                    maxBrightness = configStore.loadCaptureMaxBrightnessPercent()
                    saturationGain = configStore.loadSaturationGainTenths()
                    brightWeight = configStore.loadBrightPixelWeightPower()
                    topPriority = configStore.loadTopEdgePriority()
                    gamma = configStore.loadBrightnessGammaTenths()
                    capture4kFps = configStore.loadCapture4kFps()
                    drmBrightness = configStore.loadDrmBrightnessPercent()
                    drmKelvin = configStore.loadDrmWhiteKelvin()
                },
                modifier = Modifier.padding(top = 24.dp)
            ) {
                Text("Valeurs par défaut")
            }
            FocusVisibleButton(
                onClick = onClose,
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Text("Retour")
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    private var capturing by mutableStateOf(false)

    /** Moment de la dernière autorisation de capture (le service démarre juste après). */
    private var captureRequestedAtMs = 0L

    /**
     * Synchronise l'affichage avec l'état réel du service. Juste après l'autorisation,
     * le service n'a pas encore démarré : on le considère « en cours » quelques secondes.
     */
    private fun refreshCapturing() {
        val starting = captureRequestedAtMs != 0L &&
            SystemClock.elapsedRealtime() - captureRequestedAtMs < CAPTURE_START_GRACE_MS
        capturing = ScreenCaptureService.isRunning || starting
    }

    private val projectionRequest = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            startForegroundService(serviceIntent)
            captureRequestedAtMs = SystemClock.elapsedRealtime()
            capturing = true
        }
    }

    override fun onResume() {
        super.onResume()
        // La capture a pu s'arrêter pendant que l'app était en arrière-plan.
        refreshCapturing()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val projectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val configStore = ShellyConfigStore(this)
        refreshCapturing()

        // Si l'app a été tuée pendant une capture (« Forcer l'arrêt »…), l'ampoule est
        // restée sur une couleur de film : on lui rend d'abord son état d'origine.
        if (!ScreenCaptureService.isRunning) {
            ShellyController.restorePendingLightState(this)
        }

        // Démarrage automatique de la capture à l'ouverture de l'app, si l'ampoule est
        // configurée et qu'aucune capture ne tourne déjà. Android affiche sa demande
        // d'autorisation (cocher « Ne plus afficher » la rend silencieuse ensuite).
        if (savedInstanceState == null && !ScreenCaptureService.isRunning &&
            configStore.loadHost().isNotBlank() && configStore.loadRgbCctComponentId() >= 0
        ) {
            window.decorView.post {
                projectionRequest.launch(projectionManager.createScreenCaptureIntent())
            }
        }

        setContent {
            HaloTVTheme {
                var host by remember { mutableStateOf(configStore.loadHost()) }
                var rgbCctComponentId by remember {
                    mutableStateOf(configStore.loadRgbCctComponentId())
                }
                var showSettings by remember { mutableStateOf(false) }
                val startFocus = remember { FocusRequester() }
                val mainScroll = rememberScrollState()
                val stopFocus = remember { FocusRequester() }

                var connectionMessage by remember { mutableStateOf("Connexion Shelly non testée") }
                var isCheckingConnection by remember { mutableStateOf(false) }
                var isSearching by remember { mutableStateOf(false) }
                var discoveredBulbs by remember { mutableStateOf<List<DiscoveredShelly>>(emptyList()) }
                var manualCalibrationIndex by remember { mutableStateOf<Int?>(null) }
                var calibrationMessage by remember { mutableStateOf("") }
                val coroutineScope = rememberCoroutineScope()
                var editingHost by remember { mutableStateOf(false) }
                var hostFieldWasFocused by remember { mutableStateOf(false) }
                val hostFieldFocus = remember { FocusRequester() }
                val hostButtonFocus = remember { FocusRequester() }
                // Entrée en saisie : focus sur le champ (le clavier s'ouvre). Sortie :
                // retour sur le bouton d'adresse.
                LaunchedEffect(editingHost) {
                    if (editingHost) {
                        hostFieldWasFocused = false
                        runCatching { hostFieldFocus.requestFocus() }
                    } else if (hostFieldWasFocused) {
                        hostFieldWasFocused = false
                        runCatching { hostButtonFocus.requestFocus() }
                    }
                }

                fun chooseBulb(bulb: DiscoveredShelly) {
                    host = bulb.host
                    configStore.saveHost(bulb.host)
                    configStore.saveRgbCctComponentId(bulb.info.rgbCctComponentId)
                    rgbCctComponentId = bulb.info.rgbCctComponentId
                    discoveredBulbs = emptyList()
                    connectionMessage = "Ampoule choisie : ${bulb.label} (${bulb.host})"
                }

                fun searchBulbs() {
                    isSearching = true
                    discoveredBulbs = emptyList()
                    connectionMessage = "Recherche des ampoules Shelly sur le réseau…"
                    coroutineScope.launch {
                        try {
                            val bulbs = ShellyDiscovery.discover(this@MainActivity)
                            when {
                                bulbs.isEmpty() -> connectionMessage =
                                    "Aucune ampoule Shelly couleur trouvée. Vérifie qu’elle est allumée " +
                                    "et sur le même réseau, ou saisis son adresse IP."
                                bulbs.size == 1 -> chooseBulb(bulbs.first())
                                else -> {
                                    discoveredBulbs = bulbs
                                    connectionMessage = "${bulbs.size} ampoules trouvées : choisis la tienne."
                                }
                            }
                        } catch (error: Exception) {
                            connectionMessage = "Recherche impossible : ${error.message ?: "erreur inconnue"}"
                        } finally {
                            isSearching = false
                        }
                    }
                }

                // Première ouverture : aucune adresse enregistrée, on cherche l'ampoule.
                LaunchedEffect(Unit) {
                    if (host.isBlank() && !capturing) searchBulbs()
                }

                // À l'ouverture (et à chaque changement d'état), la sélection se place
                // sur l'action utile : « Arrêter » pendant une capture, sinon « Démarrer »
                // (aussi dès qu'une ampoule vient d'être trouvée ou choisie).
                LaunchedEffect(capturing, showSettings, manualCalibrationIndex, rgbCctComponentId >= 0) {
                    if (!showSettings && manualCalibrationIndex == null) {
                        runCatching {
                            if (capturing) stopFocus.requestFocus() else startFocus.requestFocus()
                        }
                        // Garder le titre visible : la prise de focus fait défiler l'écran.
                        delay(350L)
                        mainScroll.animateScrollTo(0)
                    }
                }
                // Suit l'état réel de la capture (arrêt par le système, démarrage tardif…).
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(1_000L)
                        refreshCapturing()
                    }
                }

                fun advanceManualCalibration() {
                    val currentIndex = manualCalibrationIndex ?: return
                    if (currentIndex == ShellyManualCalibration.samples.lastIndex) {
                        manualCalibrationIndex = null
                        calibrationMessage =
                            "Parcours terminé. Envoie les correspondances sous la forme numéro RGB."
                    } else {
                        manualCalibrationIndex = currentIndex + 1
                    }
                }

                BackHandler(enabled = showSettings) {
                    showSettings = false
                }
                BackHandler(enabled = manualCalibrationIndex != null) {
                    manualCalibrationIndex = null
                    calibrationMessage = "Parcours de calibration interrompu."
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .verticalScroll(mainScroll)
                            .padding(horizontal = 48.dp, vertical = 24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "HaloTV",
                            style = MaterialTheme.typography.displaySmall
                        )
                        HaloLine(modifier = Modifier.padding(top = 12.dp))
                        Text(
                            text = when {
                                capturing -> "CAPTURE EN COURS"
                                rgbCctComponentId < 0 -> "AMPOULE À CONFIGURER"
                                else -> "PRÊT"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (capturing) HaloCyan else NightTextSecondary,
                            modifier = Modifier.padding(top = 14.dp)
                        )
                        FocusVisibleButton(
                            onClick = {
                                projectionRequest.launch(
                                    projectionManager.createScreenCaptureIntent()
                                )
                            },
                            enabled = !capturing && !isCheckingConnection &&
                                manualCalibrationIndex == null &&
                                rgbCctComponentId >= 0,
                            modifier = Modifier
                                .padding(top = 28.dp)
                                .focusRequester(startFocus)
                        ) {
                            Text("Démarrer la capture")
                        }
                        FocusVisibleButton(
                            onClick = {
                                stopService(Intent(this@MainActivity, ScreenCaptureService::class.java))
                                captureRequestedAtMs = 0L
                                capturing = false
                            },
                            enabled = capturing && manualCalibrationIndex == null,
                            modifier = Modifier
                                .padding(top = 10.dp)
                                .focusRequester(stopFocus)
                        ) {
                            Text("Arrêter la capture")
                        }
                        FocusVisibleButton(
                            onClick = { showSettings = true },
                            enabled = !isCheckingConnection && manualCalibrationIndex == null,
                            modifier = Modifier.padding(top = 10.dp)
                        ) {
                            Text("Paramètres de rendu")
                        }
                        SectionCard(
                            title = "Ampoule Shelly",
                            modifier = Modifier.padding(top = 40.dp)
                        ) {
                            // Télécommande : un champ de saisie sélectionné ouvre aussitôt le
                            // clavier, qui capte ensuite les flèches. L'adresse s'affiche donc
                            // comme un bouton ; OK passe en saisie, « OK » du clavier en sort.
                            val hostEditable = !capturing && !isCheckingConnection && !isSearching &&
                                manualCalibrationIndex == null
                            if (editingHost) {
                                OutlinedTextField(
                                    value = host,
                                    onValueChange = {
                                        host = it
                                        configStore.saveHost(it)
                                        rgbCctComponentId = configStore.loadRgbCctComponentId()
                                        connectionMessage = "Adresse modifiée; teste la connexion"
                                    },
                                    label = { Text("Adresse IP de l’ampoule") },
                                    placeholder = { Text("192.168.1.50") },
                                    singleLine = true,
                                    enabled = hostEditable,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Uri,
                                        imeAction = ImeAction.Done
                                    ),
                                    keyboardActions = KeyboardActions(onDone = { editingHost = false }),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = HaloCyan,
                                        unfocusedBorderColor = NightOutline,
                                        focusedLabelColor = HaloCyan
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 16.dp)
                                        .focusRequester(hostFieldFocus)
                                        // Clavier fermé avec Retour : haut/bas quittent la saisie
                                        // (le champ les garderait sinon pour son curseur).
                                        .onPreviewKeyEvent { event ->
                                            val leave = event.type == KeyEventType.KeyDown &&
                                                (event.key == Key.DirectionDown || event.key == Key.DirectionUp)
                                            if (leave) editingHost = false
                                            leave
                                        }
                                        .onFocusChanged { state ->
                                            if (state.isFocused) hostFieldWasFocused = true
                                            else if (hostFieldWasFocused) editingHost = false
                                        }
                                )
                            } else {
                                FocusVisibleButton(
                                    onClick = { editingHost = true },
                                    enabled = hostEditable,
                                    modifier = Modifier
                                        .padding(top = 16.dp)
                                        .focusRequester(hostButtonFocus)
                                ) {
                                    Text(
                                        if (host.isBlank()) "Saisir l’adresse IP de l’ampoule"
                                        else "Adresse IP : $host"
                                    )
                                }
                            }
                            FocusVisibleButton(
                                onClick = { searchBulbs() },
                                enabled = !capturing && !isCheckingConnection && !isSearching &&
                                    manualCalibrationIndex == null,
                                modifier = Modifier.padding(top = 16.dp)
                            ) {
                                Text(if (isSearching) "Recherche en cours…" else "Rechercher l’ampoule")
                            }
                            discoveredBulbs.forEach { bulb ->
                                FocusVisibleButton(
                                    onClick = { chooseBulb(bulb) },
                                    enabled = !capturing,
                                    modifier = Modifier.padding(top = 10.dp)
                                ) {
                                    Text("${bulb.label} · ${bulb.host}")
                                }
                            }
                            FocusVisibleButton(
                                onClick = {
                                    isCheckingConnection = true
                                    rgbCctComponentId = -1
                                    configStore.clearRgbCctComponentId()
                                    connectionMessage = "Interrogation de l’API Shelly…"
                                    coroutineScope.launch {
                                        connectionMessage = try {
                                            val info = withContext(Dispatchers.IO) {
                                                ShellyApi.getDeviceInfo(host)
                                            }
                                            configStore.saveRgbCctComponentId(info.rgbCctComponentId)
                                            rgbCctComponentId = info.rgbCctComponentId
                                            buildString {
                                                append("Shelly joignable : ")
                                                append(info.model ?: info.id)
                                                info.generation?.let { append(" · Gen $it") }
                                                append(" · RGBCCT:${info.rgbCctComponentId}")
                                                if (info.authenticationEnabled == true) {
                                                    append(" · authentification locale activée")
                                                }
                                            }
                                        } catch (error: Exception) {
                                            "Échec de connexion : ${error.message ?: "erreur inconnue"}"
                                        } finally {
                                            isCheckingConnection = false
                                        }
                                    }
                                },
                                enabled = host.isNotBlank() && !capturing && !isSearching &&
                                    !isCheckingConnection && manualCalibrationIndex == null,
                                modifier = Modifier.padding(top = 16.dp)
                            ) {
                                Text(
                                    if (isCheckingConnection) {
                                        "Test en cours…"
                                    } else {
                                        "Tester la connexion"
                                    }
                                )
                            }
                            Text(
                                text = connectionMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 12.dp)
                            )
                            Text(
                                text = "Vérifie l’API locale et détecte le composant RGBCCT, sans changer l’état de l’ampoule.",
                                style = MaterialTheme.typography.bodySmall,
                                color = NightTextSecondary,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        SectionCard(
                            title = "Calibration des couleurs",
                            modifier = Modifier.padding(top = 20.dp)
                        ) {
                            FocusVisibleButton(
                                onClick = {
                                    calibrationMessage = ""
                                    manualCalibrationIndex = 0
                                },
                                enabled = !capturing && !isCheckingConnection &&
                                    manualCalibrationIndex == null,
                                modifier = Modifier.padding(top = 16.dp)
                            ) {
                                Text("Démarrer la calibration manuelle")
                            }
                            Text(
                                text = "12 couleurs saturées, sans niveaux de gris ni blanc. OK : couleur suivante · Retour : quitter.",
                                style = MaterialTheme.typography.bodySmall,
                                color = NightTextSecondary,
                                modifier = Modifier.padding(top = 12.dp)
                            )
                            if (calibrationMessage.isNotEmpty()) {
                                Text(
                                    text = calibrationMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(top = 8.dp)
                                )
                            }
                        }
                    }
                    }
                    if (showSettings) {
                        SettingsScreen(
                            configStore = configStore,
                            capturing = capturing,
                            onClose = { showSettings = false },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    manualCalibrationIndex?.let { index ->
                        ManualCalibrationColorScreen(
                            sample = ShellyManualCalibration.samples[index],
                            totalSamples = ShellyManualCalibration.samples.size,
                            onAdvance = ::advanceManualCalibration,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val CAPTURE_START_GRACE_MS = 5_000L
    }
}
