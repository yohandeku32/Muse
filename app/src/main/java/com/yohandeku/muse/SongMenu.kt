package com.yohandeku.muse

import android.content.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import org.json.JSONArray

private val card:Color @Composable get()=surfaceTone(Color(0xff232323))
private val muted:Color @Composable get()=surfaceTone(Color(0xffb3b3b3),secondaryText)
private fun groupShape(first:Boolean,last:Boolean,outer:Int=20):RoundedCornerShape {
    val top=if(first) outer.dp else 5.dp
    val bottom=if(last) outer.dp else 5.dp
    return RoundedCornerShape(top,top,bottom,bottom)
}

@Composable internal fun TrackRow(track:Song,first:Boolean,last:Boolean,active:Boolean,liked:Boolean,
    play:()->Unit,options:()->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp).background(pageColor).padding(vertical=1.5.dp)
        .clip(groupShape(first,last)).background(card).clickable(onClick=play)
        .padding(start=10.dp,end=3.dp).heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically) {
        Box {
            Art(track,Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
            if(active) Box(Modifier.size(44.dp).background(Color.Black.copy(.44f),RoundedCornerShape(8.dp)),Alignment.Center) {
                Icon(Icons.Rounded.GraphicEq,"Now playing",Modifier.size(22.dp),tint=Color.White)
            }
        }
        Column(Modifier.weight(1f).padding(horizontal=11.dp,vertical=6.dp)) {
            Text(track.title,fontWeight=FontWeight.Normal,fontSize=15.sp,lineHeight=19.sp,letterSpacing=0.sp,
                maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(track.artist,fontSize=12.sp,lineHeight=16.sp,letterSpacing=0.sp,color=muted,
                maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        if(liked) Icon(Icons.Rounded.Star,"Favorite",Modifier.padding(end=5.dp).size(13.dp),tint=muted)
        if(track.duration>0) Text(time(track.duration),color=muted,fontSize=12.sp)
        IconButton(onClick=options) { Icon(Icons.Rounded.MoreHoriz,"Options for "+track.title,tint=muted) }
    }
}

@Composable private fun ActionTile(icon:ImageVector,title:String,mod:Modifier,left:Boolean,click:()->Unit) {
    val edge=30.dp
    val inner=7.dp
    val shape=if(left) RoundedCornerShape(edge,inner,inner,edge) else RoundedCornerShape(inner,edge,edge,inner)
    Row(mod.heightIn(min=56.dp).clip(shape).background(surfaceTone(Color(0xff2d2d2d),Color(0xffe5e5ec))).clickable(onClick=click)
        .padding(horizontal=6.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.Center) {
        Icon(icon,null,Modifier.size(20.dp))
        Spacer(Modifier.width(7.dp))
        Text(title,fontSize=14.sp,lineHeight=18.sp,fontWeight=FontWeight.SemiBold,letterSpacing=0.sp)
    }
}

@Composable private fun MenuRow(icon:ImageVector,title:String,first:Boolean=false,last:Boolean=false,click:()->Unit) {
    Row(Modifier.fillMaxWidth().clip(groupShape(first,last,17)).background(card)
        .clickable(onClick=click).heightIn(min=49.dp).padding(horizontal=17.dp,vertical=9.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Icon(icon,null,Modifier.size(21.dp))
        Text(title,Modifier.padding(start=14.dp),fontSize=16.sp,lineHeight=20.sp,letterSpacing=0.sp)
    }
}

internal data class SongFilter(val title:String,val field:String)
internal fun filterTracks(songs:List<Song>,filter:SongFilter?,lists:SharedPreferences):List<Song> =
    when(filter?.field) {
        "artist" -> songs.filter { it.artist==filter.title }
        "album" -> songs.filter { it.album==filter.title }
        "playlist" -> {
            val map=songs.associateBy { it.uri.toString() }
            val ids=JSONArray(lists.getString(filter.title,"[]"))
            (0 until ids.length()).mapNotNull { map[ids.optString(it)] }
        }
        else -> songs.sortedBy { it.title.lowercase() }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SongMenu(track:Song?,lists:SharedPreferences,liked:Boolean,deleteSong:(Song)->Unit,
    dismiss:()->Unit,star:()->Unit,enqueue:(Boolean)->Unit,browse:(SongFilter)->Unit,
    radio:()->Unit,artwork:()->Unit,initialPanel:String="main") {
    val context=LocalContext.current
    var panel by remember(track) { mutableStateOf(if(track==null) "lists" else initialPanel) }
    var name by remember { mutableStateOf("") }
    fun message(text:String)=android.widget.Toast.makeText(context,text,android.widget.Toast.LENGTH_SHORT).show()
    fun choose(title:String) {
        if(track==null) browse(SongFilter(title,"playlist")) else {
            val ids=JSONArray(lists.getString(title,"[]"))
            val key=track.uri.toString()
            if((0 until ids.length()).any { ids.optString(it)==key }) message("Already in playlist")
            else {
                lists.edit().putString(title,ids.put(key).toString()).apply()
                message("Added to "+title)
                browse(SongFilter(title,"added"))
            }
        }
        dismiss()
    }
    ModalBottomSheet(onDismissRequest=dismiss,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),
        containerColor=Color.Transparent,contentColor=surfaceTone(Color(0xffededed),Color(0xff1b1b21)),dragHandle=null,
        scrimColor=Color.Black.copy(.48f)) {
        Column(Modifier.fillMaxWidth().padding(horizontal=12.dp).padding(bottom=6.dp)
            .clip(RoundedCornerShape(25.dp)).background(surfaceTone(Color(0xff191919),Color(0xfff2f2f6)))
            .verticalScroll(rememberScrollState()).padding(14.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
            if(track!=null) Row(Modifier.fillMaxWidth().padding(start=5.dp,top=4.dp,bottom=13.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Art(track,Modifier.size(50.dp).clip(RoundedCornerShape(9.dp)))
                Column(Modifier.weight(1f).padding(start=11.dp)) {
                    Text(track.title,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=16.sp,fontWeight=FontWeight.Bold)
                    Text(track.artist+" · "+track.album,maxLines=1,overflow=TextOverflow.Ellipsis,color=muted,fontSize=13.sp)
                }
                if(panel=="main") IconButton(onClick={panel="lists"}) { Icon(Icons.Rounded.Add,"Add to Playlist") }
                IconButton(onClick=star) { Icon(if(liked) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    if(liked) "Remove from Favorites" else "Add to Favorites") }
            }
            if(panel=="main" && track!=null) {
                Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    ActionTile(Icons.Rounded.PlaylistPlay,"Play Next",Modifier.weight(1f),true) { enqueue(true);dismiss() }
                    ActionTile(Icons.Rounded.QueueMusic,"Play Later",Modifier.weight(1f),false) { enqueue(false);dismiss() }
                }
                Spacer(Modifier.height(1.dp))
                Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    ActionTile(Icons.Rounded.Album,"Go to Album",Modifier.weight(1f),true) { browse(SongFilter(track.album,"album"));dismiss() }
                    ActionTile(Icons.Rounded.Person,"Go to Artist",Modifier.weight(1f),false) { browse(SongFilter(track.artist,"artist"));dismiss() }
                }
                Spacer(Modifier.height(3.dp))
                MenuRow(Icons.Rounded.PlaylistAdd,"Add to Playlist",first=true) { panel="lists" }
                MenuRow(Icons.Rounded.Radio,"Start Radio") { radio();dismiss() }
                MenuRow(Icons.Rounded.Share,"Share") {
                    val intent=Intent(Intent.ACTION_SEND).apply {
                        type="audio/*"
                        putExtra(Intent.EXTRA_STREAM,track.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try { context.startActivity(Intent.createChooser(intent,"Share")) }
                    catch(_:ActivityNotFoundException) { message("No sharing app available") }
                    dismiss()
                }
                MenuRow(Icons.Rounded.MoreHoriz,"More") { panel="more" }
                CompositionLocalProvider(LocalContentColor provides deleteColor) {
                    MenuRow(Icons.Rounded.Delete,"Delete from device",last=true) { dismiss();deleteSong(track) }
                }
            } else {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    IconButton(onClick={if(track==null || initialPanel!="main") dismiss() else panel="main"}) { Icon(Icons.Rounded.ArrowBack,"Back") }
                    Text(if(panel=="more") "Song Details" else "Playlists",fontWeight=FontWeight.Bold,fontSize=20.sp)
                }
                if(panel=="more" && track!=null) {
                    Text(track.title+"\n"+track.artist+" · "+track.album+"\n"+time(track.duration),
                        Modifier.padding(12.dp),color=muted)
                    MenuRow(Icons.Rounded.Movie,"Choose artwork video",true,true) { artwork();dismiss() }
                } else {
                    val names=remember { lists.all.keys.sorted() }
                    if(track!=null) {
                        OutlinedTextField(name,{name=it.take(60)},Modifier.fillMaxWidth(),singleLine=true,label={Text("Playlist name")})
                        TextButton(enabled=name.isNotBlank(),onClick={choose(name.trim())}) { Text("Save to Playlist") }
                    } else if(names.isEmpty()) Text("Use the three-dot menu on a song to create a playlist.",Modifier.padding(12.dp))
                    names.forEachIndexed { i,title ->
                        MenuRow(Icons.Rounded.QueueMusic,title,i==0,i==names.lastIndex) { choose(title) }
                    }
                }
            }
        }
    }
}
