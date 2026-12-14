// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.core.content.edit

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

enum class ThemeMode(val title:String,val description:String) {
    SYSTEM("跟随系统","随手机的日间与夜间设置切换"),LIGHT("日间模式","明亮底色，清晰柔和"),DARK("夜间模式","深色底色，适合暗光观看")
}
object ThemePreference {
    private const val KEY="theme_mode"
    fun preferences(context:Context)=context.applicationContext.getSharedPreferences("appearance",Context.MODE_PRIVATE)
    fun read(context:Context)=runCatching { ThemeMode.valueOf(preferences(context).getString(KEY,ThemeMode.DARK.name)!!) }.getOrDefault(ThemeMode.SYSTEM)
    fun write(context:Context,mode:ThemeMode) { preferences(context).edit { putString(KEY,mode.name) } }
}
val LocalPocketDark=staticCompositionLocalOf { true }
@Composable fun rememberThemeMode():ThemeMode {
    val context=LocalContext.current.applicationContext
    var mode by remember { mutableStateOf(ThemePreference.read(context)) }
    DisposableEffect(context) {
        val prefs=ThemePreference.preferences(context)
        val listener=SharedPreferences.OnSharedPreferenceChangeListener { _,_ -> mode=ThemePreference.read(context) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return mode
}
// The dock surface and video controls stay neutral. Saturated gold is reserved for ratings.
@Immutable
internal class CinemaColors(dark: Boolean) {
    val ice = if (dark) Color(0xffa1d6ff) else Color(0xff145986)
    val apricot = if (dark) Color(0xffffc487) else Color(0xff914112)
    val refreshFace = Color.White.copy(alpha = if (dark) .105f else .48f)
    val searchFace = Color.White.copy(alpha = if (dark) .19f else .73f)
    val tabIndicator = if (dark) listOf(Color(0xff71bcff), Color(0xffbee3ff), Color(0xffffbd79))
        else listOf(Color(0xff146397), Color(0xff435c72), Color(0xffa74d14))
    val resume = if (dark) listOf(Color(0xff192028), Color(0xff21252c), Color(0xff322a25))
        else listOf(Color.White, Color(0xfff5f8fb), Color(0xfff6e9d9))
    val play = if (dark) Color(0xfffffcf7) else Color(0xff1d2531)
    val progress = if (dark) Color(0xffffc488) else Color(0xff99531d)
    val resumeMuted = if (dark) Color(0xffbbc5d1) else Color(0xff505966)
}
internal val NightCinema = CinemaColors(true)
private val DayCinema = CinemaColors(false)
internal val cinemaColors: CinemaColors
    @Composable get() = if (LocalPocketDark.current) NightCinema else DayCinema

@Composable
internal fun refreshButtonColors(container: Color = MaterialTheme.colorScheme.surfaceContainerLow) =
    IconButtonDefaults.filledTonalIconButtonColors(containerColor = container, contentColor = cinemaColors.ice)

internal val RatingGold = Color(0xFFFFC53D)
internal val NightColors=darkColorScheme(
    primary=Color(0xfff5f7fb),onPrimary=Color(0xff111111),primaryContainer=Color(0xff29333e),onPrimaryContainer=Color.White,
    secondary=Color(0xffd3d3d3),onSecondary=Color(0xff1e1e1e),secondaryContainer=Color(0xff29333e),onSecondaryContainer=Color(0xfff3f3f3),
    tertiary=Color(0xffffb393),onTertiary=Color(0xff411f0e),
    tertiaryContainer=Color(0xff573329),onTertiaryContainer=Color(0xffffe3d9),
    inverseSurface=Color(0xffe8e9f3),inverseOnSurface=Color(0xff151624),inversePrimary=Color(0xff151515),
    error=Color(0xffffb5b9),onError=Color(0xff500e18),errorContainer=Color(0xff5e2933),onErrorContainer=Color(0xffffdbde),
    background=Color(0xff090b0e),onBackground=Color(0xfff5f7fb),surface=Color(0xff101419),onSurface=Color(0xfff5f7fb),
    surfaceVariant=Color(0xff29333e),onSurfaceVariant=Color(0xffc2ccd6),surfaceTint=Color.Transparent,
    surfaceContainerLowest=Color(0xff070708),surfaceContainerLow=Color(0xff161a20),surfaceContainer=Color(0xff1d232b),
    surfaceContainerHigh=Color(0xff252d37),surfaceContainerHighest=Color(0xff303a46),surfaceDim=Color(0xff090b0e),surfaceBright=Color(0xff41414a),
    outline=Color(0xffa2a2ab),outlineVariant=Color(0xff46464f))
internal val DayColors=lightColorScheme(
    primary=Color(0xff10151c),onPrimary=Color.White,primaryContainer=Color(0xffdce2e9),onPrimaryContainer=Color(0xff0c0c0c),
    secondary=Color(0xff515151),onSecondary=Color.White,secondaryContainer=Color(0xffdce2e9),onSecondaryContainer=Color(0xff252525),
    tertiary=Color(0xff984524),onTertiary=Color.White,
    tertiaryContainer=Color(0xffffe3d7),onTertiaryContainer=Color(0xff733018),
    inverseSurface=Color(0xff292c40),inverseOnSurface=Color.White,inversePrimary=Color(0xffc8c3ff),
    error=Color(0xffb0243a),onError=Color.White,errorContainer=Color(0xffffdadd),onErrorContainer=Color(0xff630f1c),
    background=Color(0xfff1f3f6),onBackground=Color(0xff10151c),surface=Color.White,onSurface=Color(0xff10151c),
    surfaceVariant=Color(0xffdce2e9),onSurfaceVariant=Color(0xff485361),surfaceTint=Color.Transparent,
    surfaceContainerLowest=Color.White,surfaceContainerLow=Color.White,surfaceContainer=Color(0xffebeff3),
    surfaceContainerHigh=Color(0xffe5eaf0),surfaceContainerHighest=Color(0xffdce2e9),surfaceDim=Color(0xfff0f0f4),surfaceBright=Color.White,
    outline=Color(0xff72727e),outlineVariant=Color(0xffc9c9d3))

@Composable fun PocketTheme(mode:ThemeMode?=null,content:@Composable ()->Unit) {
    val stored=rememberThemeMode()
    val dark=when(mode ?: stored) { ThemeMode.SYSTEM->isSystemInDarkTheme();ThemeMode.LIGHT->false;ThemeMode.DARK->true }
    val activity=androidx.activity.compose.LocalActivity.current as? androidx.activity.ComponentActivity
    SideEffect { activity?.let {
        WindowCompat.getInsetsController(it.window,it.window.decorView).apply { isAppearanceLightStatusBars=!dark;isAppearanceLightNavigationBars=!dark }
    } }
    CompositionLocalProvider(LocalPocketDark provides dark) {
        MaterialTheme(colorScheme=if(dark) NightColors else DayColors,
            shapes=Shapes(extraSmall=RoundedCornerShape(4.dp),small=RoundedCornerShape(8.dp),medium=RoundedCornerShape(12.dp),large=RoundedCornerShape(16.dp),extraLarge=RoundedCornerShape(20.dp)),
            typography=Typography(
                headlineLarge=TextStyle(fontFamily=androidx.compose.ui.text.font.FontFamily.SansSerif,fontWeight=FontWeight.Bold,fontSize=32.sp,lineHeight=40.sp,letterSpacing=(-0.4).sp),
                headlineMedium=TextStyle(fontWeight=FontWeight.SemiBold,fontSize=26.sp,lineHeight=34.sp),
                headlineSmall=TextStyle(fontWeight=FontWeight.Medium,fontSize=20.sp,lineHeight=28.sp),
                titleLarge=TextStyle(fontWeight=FontWeight.Medium,fontSize=20.sp,lineHeight=28.sp),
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
@Composable fun AppearanceDialog(close:()->Unit) {
    val context=LocalContext.current
    val mode=rememberThemeMode()
    GlassAlertDialog(onDismissRequest=close,title={Text("外观")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("选择适合你的观看环境",color=MaterialTheme.colorScheme.onSurfaceVariant)
        ThemeMode.entries.forEach { choice ->
            Surface(shape=MaterialTheme.shapes.medium,color=glassFill(mode==choice),border=null) {
                Row(Modifier.fillMaxWidth().selectable(mode==choice,role=Role.RadioButton,onClick={ThemePreference.write(context,choice)}).padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    RadioButton(selected=mode==choice,onClick=null)
                    Column { Text(choice.title,style=MaterialTheme.typography.titleSmall);Text(choice.description,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }},confirmButton={GlassTextButton(onClick=close) { Text("完成") }})
}
