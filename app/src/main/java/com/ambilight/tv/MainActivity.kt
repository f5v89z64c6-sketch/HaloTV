package com.ambilight.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ambilight.tv.ui.theme.TVAmbilightTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val FocusHighlight = Color(0xFFFFC107)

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
            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
            .then(
                if (isFocused) {
                    Modifier.border(4.dp, Color.White, shape)
                } else {
                    Modifier
                }
            ),
        enabled = enabled,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (isFocused) FocusHighlight else MaterialTheme.colorScheme.primary,
            contentColor = if (isFocused) Color.Black else MaterialTheme.colorScheme.onPrimary
        ),
        content = content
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
                        Modifier.border(3.dp, FocusHighlight, RoundedCornerShape(8.dp))
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 8.dp),
            colors = SliderDefaults.colors(
                thumbColor = if (focused) FocusHighlight else MaterialTheme.colorScheme.primary,
                activeTrackColor = if (focused) {
                    FocusHighlight
                } else {
                    MaterialTheme.colorScheme.primary
                },
                inactiveTrackColor = MaterialTheme.colorScheme.outline
            )
        )
        Text(text = description, style = MaterialTheme.typography.bodySmall)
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
    var gamma by remember { mutableStateOf(configStore.loadBrightnessGammaTenths()) }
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
                title = "Priorité aux zones claires",
                valueText = if (brightWeight == 0) "aucune" else "niveau $brightWeight",
                description = "Pour la teinte, poids donné aux parties lumineuses de l’image. Aucune = moyenne simple ; 2 = réglage d’origine ; 4 = les zones claires dominent.",
                value = brightWeight,
                range = ShellyConfigStore.BRIGHT_PIXEL_WEIGHT_POWER_RANGE,
                stepSize = 1,
                onValueChange = {
                    brightWeight = it
                    configStore.saveBrightPixelWeightPower(it)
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
            FocusVisibleButton(
                onClick = {
                    configStore.resetRenderingSettings()
                    maxBrightness = configStore.loadCaptureMaxBrightnessPercent()
                    saturationGain = configStore.loadSaturationGainTenths()
                    brightWeight = configStore.loadBrightPixelWeightPower()
                    gamma = configStore.loadBrightnessGammaTenths()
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

    private val projectionRequest = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            startForegroundService(serviceIntent)
            capturing = true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val projectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val configStore = ShellyConfigStore(this)
        capturing = ScreenCaptureService.isRunning

        setContent {
            TVAmbilightTheme {
                var host by remember { mutableStateOf(configStore.loadHost()) }
                var rgbCctComponentId by remember {
                    mutableStateOf(configStore.loadRgbCctComponentId())
                }
                var showSettings by remember { mutableStateOf(false) }
                var connectionMessage by remember { mutableStateOf("Connexion Shelly non testée") }
                var isCheckingConnection by remember { mutableStateOf(false) }
                var manualCalibrationIndex by remember { mutableStateOf<Int?>(null) }
                var calibrationMessage by remember { mutableStateOf("") }
                val coroutineScope = rememberCoroutineScope()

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
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 48.dp, vertical = 24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (capturing) "Capture en cours" else "TV Ambilight",
                            style = MaterialTheme.typography.headlineMedium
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
                            modifier = Modifier.padding(top = 20.dp)
                        ) {
                            Text("Démarrer la capture")
                        }
                        FocusVisibleButton(
                            onClick = {
                                stopService(Intent(this@MainActivity, ScreenCaptureService::class.java))
                                capturing = false
                            },
                            enabled = capturing && manualCalibrationIndex == null,
                            modifier = Modifier.padding(top = 8.dp)
                        ) {
                            Text("Arrêter la capture")
                        }
                        FocusVisibleButton(
                            onClick = { showSettings = true },
                            enabled = !isCheckingConnection && manualCalibrationIndex == null,
                            modifier = Modifier.padding(top = 8.dp)
                        ) {
                            Text("Paramètres de rendu")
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
                            enabled = host.isNotBlank() && !capturing &&
                                !isCheckingConnection && manualCalibrationIndex == null,
                            modifier = Modifier.padding(top = 12.dp)
                        ) {
                            Text(
                                if (isCheckingConnection) {
                                    "Test en cours…"
                                } else {
                                    "Tester la connexion Shelly"
                                }
                            )
                        }
                        Text(
                            text = connectionMessage,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                        Text(
                            text = "Teste la connexion avant la capture : l’application vérifie l’API locale et détecte le composant RGBCCT sans changer l’état de l’ampoule.",
                            modifier = Modifier.padding(top = 8.dp)
                        )
                        OutlinedTextField(
                            value = host,
                            onValueChange = {
                                host = it
                                configStore.saveHost(it)
                                rgbCctComponentId = configStore.loadRgbCctComponentId()
                                connectionMessage = "Adresse modifiée; teste la connexion"
                            },
                            label = { Text("Adresse IP de l’ampoule Shelly") },
                            placeholder = { Text("192.168.1.50") },
                            singleLine = true,
                            enabled = !capturing && !isCheckingConnection &&
                                manualCalibrationIndex == null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.fillMaxWidth().padding(top = 24.dp)
                        )
                        FocusVisibleButton(
                            onClick = {
                                calibrationMessage = ""
                                manualCalibrationIndex = 0
                            },
                            enabled = !capturing && !isCheckingConnection &&
                                manualCalibrationIndex == null,
                            modifier = Modifier.padding(top = 20.dp)
                        ) {
                            Text("Démarrer la calibration manuelle des couleurs")
                        }
                        Text(
                            text = "12 couleurs saturées, sans niveaux de gris ni blanc. Appuie sur OK ou clique pour passer à la suivante; Retour permet de quitter.",
                            modifier = Modifier.padding(top = 8.dp)
                        )
                        Text(
                            text = calibrationMessage,
                            modifier = Modifier.padding(top = 8.dp)
                        )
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
}
