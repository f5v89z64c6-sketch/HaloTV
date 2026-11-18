package com.ambilight.tv.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// Ambiance « Nuit et halo » : fond nuit presque noir, halo dégradé cyan → violet → ambre.
val NightBackground = Color(0xFF0B0F1A)
val NightCard = Color(0xFF151B2B)
val NightCardFocused = Color(0xFF1C2438)
val NightOutline = Color(0xFF2A3247)
val NightText = Color(0xFFE8ECF4)
val NightTextSecondary = Color(0xFFA8B0C2)
val NightTextDisabled = Color(0xFF59627A)

val HaloCyan = Color(0xFF22D3EE)
val HaloViolet = Color(0xFF8B5CF6)
val HaloAmber = Color(0xFFF59E0B)

val HaloColors = listOf(HaloCyan, HaloViolet, HaloAmber)

/** Dégradé du halo, utilisé pour la bordure des éléments sélectionnés. */
val HaloBrush = Brush.horizontalGradient(HaloColors)
