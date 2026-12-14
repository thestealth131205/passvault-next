package de.letheapp.passvaultnext.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val PassVaultBlue = Color(0xFF1B2A4A)
private val PassVaultGold = Color(0xFFF2C94C)

private val LightColors = lightColorScheme(
    primary = PassVaultBlue,
    secondary = PassVaultGold,
)

private val DarkColors = darkColorScheme(
    primary = PassVaultGold,
    secondary = PassVaultBlue,
)

@Composable
fun PassVaultNextTheme(content: @Composable () -> Unit) {
    val colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors
    MaterialTheme(colorScheme = colorScheme, content = content)
}
