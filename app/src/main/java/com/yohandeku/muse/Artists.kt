package com.yohandeku.muse

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.GetContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.*

internal fun artistId(name:String)=name.trim().lowercase(Locale.ROOT)
private data class Artist(val id:String,val songs:List<Song>) {
    val name=songs.first().artist.trim().takeUnless { it.isBlank() || it=="<unknown>" } ?: "Unknown Artist"
    val count=if(songs.size==1) "1 song" else "${songs.size} songs"
    val photoName="artist-"+UUID.nameUUIDFromBytes(id.toByteArray())+".jpg"
}
private val portraits=object:android.util.LruCache<String,Bitmap>(8192) {
    override fun sizeOf(key:String,value:Bitmap)=value.byteCount/1024
}

@Composable private fun Banner(artist:Artist,modifier:Modifier,revision:Int=0) {
    val context=LocalContext.current
    val file=remember(artist.id) { File(context.filesDir,artist.photoName) }
    val portrait by produceState(portraits.get(artist.id),artist.id,revision) {
        if(value==null || revision>0) value=withContext(Dispatchers.IO) {
            if(!file.exists()) null else BitmapFactory.decodeFile(file.path)?.also { portraits.put(artist.id,it) }
        }
    }
    val image=portrait ?: cover(artist.songs.first(),420)
    val color by produceState(Color(0xff343640),image) {
        if(image!=null) value=withContext(Dispatchers.Default) {
            lerp(analyzeCover(image,cache=false).accent,Color.Black,.55f)
        }
    }
    Box(modifier.background(color),contentAlignment=Alignment.CenterEnd) {
        if(image!=null) Image(image.asImageBitmap(),null,Modifier.fillMaxHeight().fillMaxWidth(.64f),
            contentScale=ContentScale.Crop)
        else Icon(Icons.Rounded.Person,null,Modifier.padding(end=20.dp).size(78.dp),tint=Color.White.copy(.16f))
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to color,.37f to color,.65f to color.copy(.46f),1f to Color.Transparent)))
        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(.72f).padding(start=17.dp,end=6.dp)) {
            Text(artist.name,fontWeight=FontWeight.Bold,fontSize=if(artist.name.length>15) 21.sp else 27.sp,
                lineHeight=28.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(artist.count,color=Color.White.copy(.86f),fontSize=14.sp)
        }
    }
}

@Composable private fun ArtistHeader(artist:Artist) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    val file=remember(artist.id) { File(context.filesDir,artist.photoName) }
    fun save(uri:android.net.Uri?) {
        if(saving) return
        saving=true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if(uri==null) {
                        if(file.exists()) check(file.delete())
                        portraits.remove(artist.id)
                    } else {
                        val bitmap=ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver,uri)) { decoder,info,_ ->
                            val size=info.size
                            val factor=minOf(1f,900f/maxOf(size.width,size.height))
                            decoder.setTargetSize(maxOf(1,(size.width*factor).toInt()),maxOf(1,(size.height*factor).toInt()))
                            decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                        }
                        val temp=File.createTempFile("portrait",".tmp",context.filesDir)
                        try {
                            temp.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG,91,it)) }
                            check(temp.renameTo(file))
                            portraits.put(artist.id,bitmap)
                        } finally { temp.delete() }
                    }
                }
                revision++
            } catch(e:CancellationException) { throw e }
              catch(_:Exception) { android.widget.Toast.makeText(context,"Couldn’t update artist photo",0).show() }
            finally { saving=false }
        }
    }
    val picker=rememberLauncherForActivityResult(GetContent()) { if(it!=null) save(it) }
    Banner(artist,Modifier.padding(horizontal=14.dp).fillMaxWidth().height(154.dp).clip(RoundedCornerShape(18.dp)),revision)
    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
        TextButton(enabled=!saving,onClick={picker.launch("image/*")}) { Text("Choose photo") }
        TextButton(enabled=!saving,onClick={save(null)}) { Text("Use album art") }
    }
}

@Composable internal fun ArtistIndex(library:List<Song>,selected:String?,scroll:LazyListState,bottom:Dp,
    current:Song,playing:Boolean,revision:Int,liked:(Song)->Boolean,open:(String)->Unit,
    play:(Int,List<Song>)->Unit,options:(Song)->Unit) {
    val artists by produceState<List<Artist>>(emptyList(),library) {
        value=withContext(Dispatchers.Default) {
            library.groupBy { artistId(it.artist) }.map { Artist(it.key,it.value) }.sortedBy { it.id }
        }
    }
    if(artists.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(24.dp),Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val detail=remember(artists,selected) { if(selected==null) null else artists.firstOrNull { it.id==selected } }
    if(detail==null) LazyColumn(Modifier.fillMaxSize(),state=scroll,
        contentPadding=PaddingValues(start=14.dp,end=14.dp,top=4.dp,bottom=bottom),
        verticalArrangement=Arrangement.spacedBy(10.dp)) {
        items(artists,key={it.id},contentType={"artist"}) { artist ->
            Banner(artist,Modifier.fillMaxWidth().heightIn(min=112.dp,max=178.dp).aspectRatio(3.05f)
                .clip(RoundedCornerShape(18.dp)).clickable { open(artist.id) })
        }
    } else key(detail.id) {
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=bottom)) {
            item { ArtistHeader(detail) }
            itemsIndexed(detail.songs,key={_,s->s.uri.toString()}) { i,s ->
                val favorite=remember(s.uri,revision) { liked(s) }
                TrackRow(s,i==0,i==detail.songs.lastIndex,current==s && playing,favorite,
                    play={play(i,detail.songs)},options={options(s)})
            }
        }
    }
}