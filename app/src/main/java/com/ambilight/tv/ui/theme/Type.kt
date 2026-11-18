package com.ambilight.tv.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ambilight.tv.R

/**
 * Montserrat en fichiers statiques par graisse (licence OFL : voir
 * licenses/Montserrat-OFL.txt). La version variable retombait sur sa graisse la plus
 * fine sur Android TV 9, ce qui rendait les petits textes flous une fois agrandis en 4K.
 */
val Montserrat = FontFamily(
    Font(R.font.montserrat_light, FontWeight.Light),
    Font(R.font.montserrat_regular, FontWeight.Normal),
    Font(R.font.montserrat_medium, FontWeight.Medium)
)

private val base = Typography()

val Typography = Typography(
    displaySmall = TextStyle(
        fontFamily = Montserrat,
        fontWeight = FontWeight.Light,
        fontSize = 44.sp,
        letterSpacing = 3.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = Montserrat,
        fontWeight = FontWeight.Light,
        fontSize = 30.sp,
        letterSpacing = 2.sp
    ),
    titleMedium = base.titleMedium.copy(fontFamily = Montserrat, fontWeight = FontWeight.Medium),
    bodyLarge = base.bodyLarge.copy(fontFamily = Montserrat),
    bodyMedium = base.bodyMedium.copy(fontFamily = Montserrat, fontSize = 16.sp, lineHeight = 22.sp),
    bodySmall = base.bodySmall.copy(
        fontFamily = Montserrat,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    labelLarge = base.labelLarge.copy(
        fontFamily = Montserrat,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        letterSpacing = 0.5.sp
    ),
    labelMedium = TextStyle(
        fontFamily = Montserrat,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        letterSpacing = 1.5.sp
    )
)
