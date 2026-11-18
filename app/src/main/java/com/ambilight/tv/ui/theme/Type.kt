package com.ambilight.tv.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ambilight.tv.R

/** Montserrat (police variable, licence OFL : voir licenses/Montserrat-OFL.txt). */
val Montserrat = FontFamily(
    Font(R.font.montserrat_variable, FontWeight.Light),
    Font(R.font.montserrat_variable, FontWeight.Normal),
    Font(R.font.montserrat_variable, FontWeight.Medium),
    Font(R.font.montserrat_variable, FontWeight.SemiBold)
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
    bodyMedium = base.bodyMedium.copy(fontFamily = Montserrat),
    bodySmall = base.bodySmall.copy(fontFamily = Montserrat, fontSize = 13.sp),
    labelLarge = base.labelLarge.copy(
        fontFamily = Montserrat,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        letterSpacing = 0.5.sp
    ),
    labelMedium = TextStyle(
        fontFamily = Montserrat,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        letterSpacing = 2.sp
    )
)
