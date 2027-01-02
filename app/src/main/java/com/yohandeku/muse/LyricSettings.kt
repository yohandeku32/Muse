package com.yohandeku.muse

import android.content.SharedPreferences
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt

@Stable
internal class LyricSettings(private val prefs: SharedPreferences) {
    var size by mutableIntStateOf(prefs.getInt("lyrics.size",32).coerceIn(18,48))
    var weight by mutableIntStateOf(prefs.getInt("lyrics.weight",800).coerceIn(400,900))
    var gap by mutableIntStateOf(prefs.getInt("lyrics.gap",16).coerceIn(0,40))
    fun save() {
        prefs.edit().putInt("lyrics.size",size).putInt("lyrics.weight",weight)
            .putInt("lyrics.gap",gap).apply()
    }
    fun reset() {
        size=32
        weight=800
        gap=16
        save()
    }
}

@Composable
internal fun LyricEditor(settings: LyricSettings, bottom: Dp, modifier: Modifier, close: () -> Unit) {
    val ink=textColor
    val shape=RoundedCornerShape(topStart=30.dp,topEnd=30.dp)
    Surface(modifier,shape=shape,color=surfaceTone(Color(0xff242427)),contentColor=ink) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal=22.dp).padding(top=10.dp,bottom=bottom+10.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("Lyrics",Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=21.sp)
                TextButton(onClick=settings::reset) { Text("Reset",color=secondaryText) }
                Button(onClick=close,colors=ButtonDefaults.buttonColors(containerColor=ink,contentColor=pageColor)) {
                    Text("Done")
                }
            }
            Spacer(Modifier.height(12.dp))
            @Composable fun control(label:String, value:Int, unit:String, min:Int, max:Int, step:Int,
                                    update:(Int)->Unit) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text(label,Modifier.weight(1f),fontSize=15.sp,fontWeight=FontWeight.Medium)
                    Text("$value$unit",fontSize=14.sp,color=secondaryText)
                }
                Slider(value.toFloat(),onValueChange={ update((it/step).roundToInt()*step) },
                    modifier=Modifier.fillMaxWidth().semantics { contentDescription=label },
                    valueRange=min.toFloat()..max.toFloat(),steps=(max-min)/step-1,
                    onValueChangeFinished=settings::save,
                    colors=SliderDefaults.colors(thumbColor=ink,activeTrackColor=ink,
                        inactiveTrackColor=ink.copy(.16f),activeTickColor=Color.Transparent,
                        inactiveTickColor=Color.Transparent))
                Spacer(Modifier.height(8.dp))
            }
            control("Font size",settings.size," sp",18,48,1) { settings.size=it }
            control("Font weight",settings.weight,"",400,900,100) { settings.weight=it }
            control("Paragraph spacing",settings.gap," dp",0,40,2) { settings.gap=it }
        }
    }
}
