package com.yohandeku.muse

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color

internal val LocalLight = staticCompositionLocalOf { false }
internal val pageColor:Color @Composable get() = if(LocalLight.current) Color(0xfff3f3f7) else Color(0xff0c0c0e)
internal val textColor:Color @Composable get() = if(LocalLight.current) Color(0xff1b1b21) else Color.White
internal val secondaryText:Color @Composable get() = if(LocalLight.current) Color(0xff595963) else Color.LightGray
internal val deleteColor:Color @Composable get() = if(LocalLight.current) Color(0xffb11b27) else Color(0xffff918b)
@Composable internal fun surfaceTone(dark:Color,light:Color=Color.White) = if(LocalLight.current) light else dark
