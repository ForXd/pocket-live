// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.core.content.edit

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

enum class ThemeMode(val title: String, val label: String, val icon: Int) {
    SYSTEM("跟随系统", "自动", R.drawable.ic_appearance),
    LIGHT("日间模式", "日间", R.drawable.ic_brightness),
    DARK("夜间模式", "夜间", R.drawable.ic_moon)
}

object ThemePreference {
    private const val KEY = "theme_mode"
    private const val ACCENT = "theme_accent"
    private const val CUSTOM = "custom_color"

    fun preferences(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    fun read(context: Context) = runCatching {
        ThemeMode.valueOf(preferences(context).getString(KEY, ThemeMode.DARK.name)!!)
    }.getOrDefault(ThemeMode.SYSTEM)

    fun write(context: Context, mode: ThemeMode) {
        preferences(context).edit { putString(KEY, mode.name) }
    }

    internal fun readAccent(context: Context): AccentChoice {
        val stored = preferences(context).all
        val custom = (stored[CUSTOM] as? Int)?.or(0xff000000.toInt())
        val key = stored[ACCENT]
        val preset = if (key == CUSTOM && custom != null) null
            else AccentPreset.entries.firstOrNull { it.name == key } ?: AccentPreset.BLUE
        return AccentChoice(preset, custom)
    }

    internal fun writeAccent(context: Context, choice: AccentChoice) {
        preferences(context).edit {
            putString(ACCENT, choice.preset?.name ?: CUSTOM)
            if (choice.custom != null) putInt(CUSTOM, choice.custom) else remove(CUSTOM)
        }
    }
}

val LocalPocketDark = staticCompositionLocalOf { true }
internal val LocalThemeMode = staticCompositionLocalOf { ThemeMode.DARK }
internal val LocalAccent = staticCompositionLocalOf { AccentChoice() }

private data class Appearance(val mode: ThemeMode, val accent: AccentChoice)

@Composable private fun rememberAppearance(): Appearance {
    val context = LocalContext.current.applicationContext
    fun current() = Appearance(ThemePreference.read(context), ThemePreference.readAccent(context))
    var value by remember(context) { mutableStateOf(current()) }
    DisposableEffect(context) {
        val prefs = ThemePreference.preferences(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> value = current() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return value
}

// Use the actual surface, since a full-screen player can be dark in a light activity.
internal val accentIcon: Color
    @Composable get() = with(LocalAccent.current.pair) {
        if (MaterialTheme.colorScheme.surface.luminance() < .5f) night else day
    }

@Composable
internal fun accentButtonColors() = IconButtonDefaults.iconButtonColors(contentColor = accentIcon)

@Composable
internal fun accentActionColors() = ButtonDefaults.buttonColors(
    containerColor = MaterialTheme.colorScheme.tertiary, contentColor = MaterialTheme.colorScheme.onTertiary
)

internal fun AccentPair.scheme(dark: Boolean): ColorScheme {
    val base = if (dark) NightColors else DayColors
    val accent = if (dark) night else dayAction
    return base.copy(
        tertiary = accent,
        onTertiary = if (dark) NightColors.onPrimary else Color.White,
        tertiaryContainer = lerp(base.surface, accent, if (dark) .22f else .12f),
        onTertiaryContainer = base.onSurface
    )
}

// A verified stream is a status, independent of the user-selected action colour.
// Fullscreen panels can have dark surfaces in a light activity.
internal val playbackSuccess: Color
    @Composable get() = if (MaterialTheme.colorScheme.surface.luminance() < .5f) Color(0xff6be3ad) else Color(0xff076741)

internal val RatingGold = Color(0xFFFFC53D)
internal val NightColors=darkColorScheme(
    primary=Color(0xfff7faff),onPrimary=Color(0xff121317),primaryContainer=Color(0xff32353d),onPrimaryContainer=Color.White,
    secondary=Color(0xffcfd1d9),onSecondary=Color(0xff191b20),secondaryContainer=Color(0xff30333b),onSecondaryContainer=Color(0xfff7faff),
    inverseSurface=Color(0xffe8eaf0),inverseOnSurface=Color(0xff17191f),inversePrimary=Color(0xff16171c),
    error=Color(0xffffb5b9),onError=Color(0xff500e18),errorContainer=Color(0xff5e2933),onErrorContainer=Color(0xffffdbde),
    background=Color(0xff10141c),onBackground=Color(0xfff7faff),surface=Color(0xff151b26),onSurface=Color(0xfff7faff),
    surfaceVariant=Color(0xff33353c),onSurfaceVariant=Color(0xffb2bccf),surfaceTint=Color.Transparent,
    surfaceContainerLowest=Color(0xff0a0b0e),surfaceContainerLow=Color(0xff1b2230),surfaceContainer=Color(0xff212a39),
    surfaceContainerHigh=Color(0xff252d3a),surfaceContainerHighest=Color(0xff363942),surfaceDim=Color(0xff10141c),surfaceBright=Color(0xff42454d),
    outline=Color(0xff9499a6),outlineVariant=Color(0xff39465c))
internal val DayColors=lightColorScheme(
    primary=Color(0xff10151e),onPrimary=Color.White,primaryContainer=Color(0xffe1e4ec),onPrimaryContainer=Color(0xff13151b),
    secondary=Color(0xff494e5a),onSecondary=Color.White,secondaryContainer=Color(0xffe4e7ed),onSecondaryContainer=Color(0xff252731),
    inverseSurface=Color(0xff292c35),inverseOnSurface=Color.White,inversePrimary=Color(0xffd5dbe8),
    error=Color(0xffb0243a),onError=Color.White,errorContainer=Color(0xffffdadd),onErrorContainer=Color(0xff630f1c),
    background=Color(0xffeff4fc),onBackground=Color(0xff10151e),surface=Color.White,onSurface=Color(0xff10151e),
    surfaceVariant=Color(0xffe0e3ea),onSurfaceVariant=Color(0xff576379),surfaceTint=Color.Transparent,
    surfaceContainerLowest=Color.White,surfaceContainerLow=Color.White,surfaceContainer=Color(0xffedeff4),
    surfaceContainerHigh=Color(0xffe4ebf6),surfaceContainerHighest=Color(0xffe0e3ea),surfaceDim=Color(0xffeff0f4),surfaceBright=Color.White,
    outline=Color(0xff747987),outlineVariant=Color(0xffcbd6e8))

@Composable fun PocketTheme(mode:ThemeMode?=null,content:@Composable ()->Unit) {
    val appearance = rememberAppearance()
    val selected = mode ?: appearance.mode
    val dark=when(selected) { ThemeMode.SYSTEM->isSystemInDarkTheme();ThemeMode.LIGHT->false;ThemeMode.DARK->true }
    val activity=androidx.activity.compose.LocalActivity.current as? androidx.activity.ComponentActivity
    SideEffect { activity?.let {
        WindowCompat.getInsetsController(it.window,it.window.decorView).apply { isAppearanceLightStatusBars=!dark;isAppearanceLightNavigationBars=!dark }
    } }
    val scheme = remember(appearance.accent, dark) { appearance.accent.pair.scheme(dark) }
    CompositionLocalProvider(LocalPocketDark provides dark, LocalThemeMode provides selected, LocalAccent provides appearance.accent) {
        MaterialTheme(colorScheme=scheme,
            shapes=Shapes(extraSmall=RoundedCornerShape(4.dp),small=RoundedCornerShape(8.dp),medium=RoundedCornerShape(12.dp),large=RoundedCornerShape(16.dp),extraLarge=RoundedCornerShape(20.dp)),
            typography=Typography(
                headlineLarge=TextStyle(fontFamily=androidx.compose.ui.text.font.FontFamily.SansSerif,fontWeight=FontWeight.Bold,fontSize=32.sp,lineHeight=40.sp,letterSpacing=(-0.4).sp),
                headlineMedium=TextStyle(fontWeight=FontWeight.Bold,fontSize=26.sp,lineHeight=34.sp),
                headlineSmall=TextStyle(fontWeight=FontWeight.Medium,fontSize=20.sp,lineHeight=28.sp),
                titleLarge=TextStyle(fontWeight=FontWeight.Bold,fontSize=19.sp,lineHeight=28.sp),
                titleMedium=TextStyle(fontWeight=FontWeight.SemiBold,fontSize=16.sp,lineHeight=24.sp),
                titleSmall=TextStyle(fontWeight=FontWeight.Medium,fontSize=14.sp,lineHeight=20.sp),
                bodyLarge=TextStyle(fontSize=16.sp,lineHeight=24.sp),
                bodyMedium=TextStyle(fontSize=14.sp,lineHeight=22.sp),
                bodySmall=TextStyle(fontSize=12.sp,lineHeight=18.sp),
                labelLarge=TextStyle(fontWeight=FontWeight.Medium,fontSize=14.sp,lineHeight=20.sp),
                labelMedium=TextStyle(fontWeight=FontWeight.Medium,fontSize=12.sp,lineHeight=16.sp),
                labelSmall=TextStyle(fontSize=11.sp,lineHeight=16.sp)),content=content)
    }
}
