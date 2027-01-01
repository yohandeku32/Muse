package com.yohandeku.muse

import androidx.compose.foundation.*
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SettingsSheet(accent:Color,progress:ArtistProgress,enabled:Boolean,
    online:Boolean,full:Boolean,scanning:Boolean,onLight:(Boolean)->Unit,dismiss:()->Unit,toggleCache:()->Unit,
    toggleArt:()->Unit,toggleMode:()->Unit,scan:()->Unit,log:()->Unit) {
    val highlight=lerp(accent,textColor,.67f)
    val muted=textColor.copy(.73f)
    val tile=textColor.copy(.075f)
    ModalBottomSheet(onDismissRequest=dismiss,containerColor=Color.Transparent,
        contentColor=textColor,dragHandle=null,shape=RectangleShape,
        sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),scrimColor=Color.Black.copy(.48f)) {
        Column(Modifier.padding(horizontal=14.dp).padding(bottom=8.dp).fillMaxWidth()
            .clip(RoundedCornerShape(32.dp)).background(lerp(surfaceTone(Color(0xff212124)),accent,.13f))
            .verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("Settings",Modifier.weight(1f).padding(start=6.dp),fontWeight=FontWeight.Bold,fontSize=25.sp)
                IconButton(onClick=dismiss,modifier=Modifier.background(tile,CircleShape)) {
                    Icon(Icons.Rounded.Close,"Close settings")
                }
            }
            val light=LocalLight.current
            Row(Modifier.fillMaxWidth().padding(top=10.dp,bottom=12.dp).clip(CircleShape)
                .background(tile).padding(4.dp).selectableGroup()) {
                for(day in listOf(true,false)) {
                    val chosen=light==day
                    Row(Modifier.weight(1f).heightIn(min=46.dp).clip(CircleShape)
                        .background(if(chosen) highlight else Color.Transparent)
                        .selectable(selected=chosen,role=androidx.compose.ui.semantics.Role.RadioButton,
                            onClick={ onLight(day) }),horizontalArrangement=Arrangement.Center,
                        verticalAlignment=Alignment.CenterVertically) {
                        val labelColor=if(chosen) surfaceTone(Color.Black,Color.White) else textColor
                        Icon(if(day) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,null,
                            modifier=Modifier.size(19.dp),tint=labelColor)
                        Text(if(day) "Light" else "Dark",Modifier.padding(start=8.dp),
                            fontWeight=FontWeight.SemiBold,color=labelColor)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(
                Brush.linearGradient(listOf(highlight.copy(.18f),tile))).padding(16.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CloudDownload,null,tint=highlight)
                    Text("Apple Music",Modifier.padding(start=9.dp).weight(1f),fontWeight=FontWeight.Bold)
                    Text(if(progress.counting) "…" else "${progress.saved} / ${progress.total}",
                        color=highlight,fontSize=19.sp,fontWeight=FontWeight.Bold)
                }
                Text("Artists with a photo or logo",color=muted,fontSize=13.sp)
                Spacer(Modifier.height(13.dp))
                val fraction=progress.saved.toFloat()/progress.total.coerceAtLeast(1)
                Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(textColor.copy(.15f))) {
                    Box(Modifier.fillMaxWidth(fraction.coerceIn(0f,1f)).fillMaxHeight().clip(CircleShape).background(highlight))
                }
                Row(Modifier.fillMaxWidth().padding(vertical=10.dp),horizontalArrangement=Arrangement.SpaceBetween) {
                    Text("Photos  ${progress.photos}",fontSize=14.sp)
                    Text("Logos  ${progress.logos}",fontSize=14.sp)
                }
                Text(when {
                    progress.counting -> "Checking saved artwork…"
                    !enabled -> "Auto-download off"
                    progress.total==0 -> "No artists found"
                    progress.current!=null -> "Downloading · ${progress.current}"
                    progress.checked<progress.total -> "Checking · ${progress.checked} / ${progress.total}"
                    else -> "Checked all artists · ${progress.total-progress.saved} without artwork"
                },maxLines=1,overflow=TextOverflow.Ellipsis,color=muted,fontSize=13.sp)
            }
            @Composable fun item(icon:ImageVector,label:String,first:Boolean,last:Boolean,
                note:String?=null,checked:Boolean?=null,action:()->Unit) {
                val t=if(first) 20.dp else 5.dp
                val b=if(last) 20.dp else 5.dp
                Row(Modifier.fillMaxWidth().padding(top=if(first) 12.dp else 3.dp)
                    .clip(RoundedCornerShape(t,t,b,b)).background(tile).clickable(onClick=action)
                    .heightIn(min=52.dp).padding(horizontal=14.dp,vertical=8.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Icon(icon,null,tint=highlight,modifier=Modifier.size(21.dp))
                    Column(Modifier.weight(1f).padding(horizontal=11.dp)) {
                        Text(label,fontWeight=FontWeight.Medium,fontSize=15.sp)
                        if(note!=null) Text(note,color=muted,fontSize=12.sp,lineHeight=16.sp)
                    }
                    if(checked!=null) Switch(checked,null,colors=SwitchDefaults.colors(checkedTrackColor=highlight,checkedThumbColor=surfaceTone(Color.Black,Color.White)))
                    else Icon(Icons.Rounded.ChevronRight,null,tint=muted)
                }
            }
            item(Icons.Rounded.Person,"Apple artist cache",true,false,
                "Shares artist names with Apple for photos and logos while Muse is open.",enabled,toggleCache)
            item(Icons.Rounded.Movie,"Animated artwork",false,false,
                if(online) "Shares song, artist and album names with artwork.m8tec.top and Apple." else null,online,toggleArt)
            item(Icons.Rounded.Layers,"Immersive",false,true,checked=full,action=toggleMode)
            item(Icons.Rounded.Refresh,if(scanning) "Scanning…" else "Scan again",true,false) { if(!scanning) scan() }
            item(Icons.Rounded.ReceiptLong,"Playback log",false,true,action=log)
            Text("Muse v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                Modifier.align(Alignment.CenterHorizontally).padding(top=12.dp),color=muted,fontSize=12.sp)
        }
    }
}
