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
// A high-contrast ink marks the primary action. Muted silver marks secondary controls.
// Artwork and video keep the dark overlay palette in both appearances.
internal val NightColors=darkColorScheme(
    primary=Color(0xfff7f7f7),onPrimary=Color(0xff111111),primaryContainer=Color(0xff393939),onPrimaryContainer=Color.White,
    secondary=Color(0xffd3d3d3),onSecondary=Color(0xff1e1e1e),secondaryContainer=Color(0xff323232),onSecondaryContainer=Color(0xfff3f3f3),
    tertiary=Color(0xfff7f7f7),onTertiary=Color(0xff111111),
    tertiaryContainer=Color(0xff323232),onTertiaryContainer=Color.White,
    inverseSurface=Color(0xffededed),inverseOnSurface=Color(0xff151515),inversePrimary=Color(0xff151515),
    error=Color.White,onError=Color(0xff111111),errorContainer=Color(0xff393939),onErrorContainer=Color.White,
    background=Color(0xff090909),onBackground=Color(0xfff5f5f5),surface=Color(0xff101010),onSurface=Color(0xfff5f5f5),
    surfaceVariant=Color(0xff303030),onSurfaceVariant=Color(0xffbcbcbc),surfaceTint=Color.Transparent,
    surfaceContainerLowest=Color(0xff050505),surfaceContainerLow=Color(0xff1b1b1b),surfaceContainer=Color(0xff242424),
    surfaceContainerHigh=Color(0xff2e2e2e),surfaceContainerHighest=Color(0xff393939),surfaceDim=Color(0xff090909),surfaceBright=Color(0xff414141),
    outline=Color(0xffa6a6a6),outlineVariant=Color(0xff484848))
internal val DayColors=lightColorScheme(
    primary=Color(0xff151515),onPrimary=Color.White,primaryContainer=Color(0xffdedede),onPrimaryContainer=Color(0xff0c0c0c),
    secondary=Color(0xff515151),onSecondary=Color.White,secondaryContainer=Color(0xffe5e5e5),onSecondaryContainer=Color(0xff252525),
    tertiary=Color(0xff151515),onTertiary=Color.White,
    tertiaryContainer=Color(0xffe5e5e5),onTertiaryContainer=Color(0xff151515),
    inverseSurface=Color(0xff272727),inverseOnSurface=Color.White,inversePrimary=Color(0xfff7f7f7),
    error=Color(0xff0c0c0c),onError=Color.White,errorContainer=Color(0xffdedede),onErrorContainer=Color(0xff111111),
    background=Color(0xfff4f4f4),onBackground=Color(0xff161616),surface=Color.White,onSurface=Color(0xff161616),
    surfaceVariant=Color(0xffececec),onSurfaceVariant=Color(0xff595959),surfaceTint=Color.Transparent,
    surfaceContainerLowest=Color.White,surfaceContainerLow=Color.White,surfaceContainer=Color(0xffeeeeee),
    surfaceContainerHigh=Color(0xffe7e7e7),surfaceContainerHighest=Color(0xffdfdfdf),surfaceDim=Color(0xfff0f0f0),surfaceBright=Color.White,
    outline=Color(0xff747474),outlineVariant=Color(0xffcccccc))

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
