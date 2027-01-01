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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalUriHandler

internal fun artistId(name:String)=name.trim().lowercase(Locale.ROOT)
private data class Artist(val id:String,val songs:List<Song>) {
    val name=songs.first().artist.trim().takeUnless { it.isBlank() || it=="<unknown>" } ?: "Unknown Artist"
    val count=if(songs.size==1) "1 song" else "${songs.size} songs"
    val photoName="artist-"+UUID.nameUUIDFromBytes(id.toByteArray())+".jpg"
}
private val portraits=object:android.util.LruCache<String,Bitmap>(8192) {
    override fun sizeOf(key:String,value:Bitmap)=value.byteCount/1024
}

// Bound concurrent network requests; fast flings skip the lookup entirely.
private val artistRequests=Semaphore(2)
@Composable private fun artistPhoto(artist:Artist,revision:Int=0,detail:Boolean=false):Bitmap? {
    val context=LocalContext.current.applicationContext
    val photo by produceState(portraits.get(artist.id) ?: AppleArtistPortraitLoader.cached(artist.name),
        artist.id,revision,detail) {
        val custom=portraits.get(artist.id) ?: withContext(Dispatchers.IO) {
            val file=File(context.filesDir,artist.photoName)
            if(file.exists()) BitmapFactory.decodeFile(file.path)?.also { portraits.put(artist.id,it) } else null
        }
        if(custom!=null) { value=custom;return@produceState }
        value=AppleArtistPortraitLoader.cached(artist.name)
        if(value==null) {
            if(!detail) delay(160)
            value=artistRequests.withPermit { AppleArtistPortraitLoader.load(context,artist.name) }
        }
    }
    return photo
}

@Composable private fun Banner(artist:Artist,modifier:Modifier) {
    val image=artistPhoto(artist)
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

@Composable private fun ArtistHeader(artist:Artist,back:()->Unit,play:()->Unit,shuffle:()->Unit) {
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
    val image=artistPhoto(artist,revision,true)
    val logo by produceState(ArtistLogoLoader.cached(artist.name),artist.name) {
        value=try { artistRequests.withPermit { ArtistLogoLoader.load(context.applicationContext,artist.name) } }
        catch(e:CancellationException) { throw e }
        catch(_:Exception) { null }
    }
    val shade by produceState(Color(0xff242730),image) {
        value=if(image==null) Color(0xff242730) else withContext(Dispatchers.Default) {
            lerp(analyzeCover(image,cache=false).accent,Color.Black,.64f)
        }
    }
    var menu by remember { mutableStateOf(false) }
    val browser=LocalUriHandler.current
    Box(Modifier.fillMaxWidth().heightIn(min=360.dp,max=530.dp).aspectRatio(.91f).background(shade)) {
        if(image!=null) Image(image.asImageBitmap(),null,Modifier.fillMaxSize(),alignment=Alignment.TopCenter,
            contentScale=ContentScale.Crop)
        else Icon(Icons.Rounded.Person,null,Modifier.align(Alignment.TopCenter).padding(top=68.dp).size(128.dp),
            tint=Color.White.copy(.16f))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color.Black.copy(.26f),.25f to Color.Transparent,.46f to Color.Transparent,
            .77f to shade.copy(.95f),1f to shade)))
        Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=10.dp),Arrangement.SpaceBetween) {
            Box(Modifier.background(Color.Black.copy(.42f),CircleShape)) { Action(Icons.Rounded.ArrowBack,"Back",back) }
            Box(Modifier.background(Color.Black.copy(.42f),CircleShape)) {
                Action(Icons.Rounded.MoreHoriz,"Artist options") { menu=true }
                DropdownMenu(menu,{menu=false}) {
                    DropdownMenuItem(text={Text("Choose photo")},enabled=!saving,onClick={
                        menu=false;picker.launch("image/*")
                    })
                    DropdownMenuItem(text={Text("Use Apple Music photo")},enabled=!saving,onClick={menu=false;save(null)})
                    logo?.let { mark ->
                        DropdownMenuItem(text={Text("View on Apple Music")},onClick={
                            menu=false;runCatching { browser.openUri(mark.sourceUrl) }
                        })
                    }
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal=20.dp,vertical=18.dp),
            horizontalAlignment=Alignment.CenterHorizontally) {
            val mark=logo
            Box(Modifier.height(82.dp).fillMaxWidth(),Alignment.Center) {
                if(mark!=null) Image(mark.bitmap.asImageBitmap(),artist.name,Modifier.fillMaxWidth(.85f).fillMaxHeight(),
                    colorFilter=ColorFilter.tint(Color.White),contentScale=ContentScale.Fit)
                else Text(artist.name,fontWeight=FontWeight.Bold,fontSize=32.sp,lineHeight=36.sp,
                    maxLines=2,overflow=TextOverflow.Ellipsis,textAlign=TextAlign.Center)
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Button(onClick=play,colors=ButtonDefaults.buttonColors(containerColor=Color.White,contentColor=Color.Black),
                    modifier=Modifier.height(52.dp)) {
                    Icon(Icons.Rounded.PlayArrow,null)
                    Text("Play",Modifier.padding(horizontal=6.dp),fontWeight=FontWeight.Bold)
                }
                IconButton(onClick=shuffle,modifier=Modifier.size(52.dp).background(Color.White.copy(.16f),CircleShape)) {
                    Icon(Icons.Rounded.Shuffle,"Shuffle artist")
                }
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(24.dp).background(Brush.verticalGradient(listOf(shade,Color.Transparent))))
}

@Composable internal fun ArtistIndex(library:List<Song>,selected:String?,scroll:LazyListState,bottom:Dp,
    current:Song,playing:Boolean,revision:Int,liked:(Song)->Boolean,open:(String)->Unit,back:()->Unit,openAlbum:(Song)->Unit,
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
    if(detail==null && selected!=null) {
        TextButton(onClick=back) { Text("Back to artists") }
        return
    }
    if(detail==null) LazyColumn(Modifier.fillMaxSize(),state=scroll,
        contentPadding=PaddingValues(start=14.dp,end=14.dp,top=4.dp,bottom=bottom),
        verticalArrangement=Arrangement.spacedBy(10.dp)) {
        items(artists,key={it.id},contentType={"artist"}) { artist ->
            Banner(artist,Modifier.fillMaxWidth().heightIn(min=112.dp,max=178.dp).aspectRatio(3.05f)
                .clip(RoundedCornerShape(18.dp)).clickable { open(artist.id) })
        }
    } else key(detail.id) {
        val rememberedAlbums by produceState<List<AlbumCollection>>(emptyList(),detail) {
            value=withContext(Dispatchers.Default) { collectAlbums(detail.songs,AlbumOrder.RECENT) }
        }
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=bottom)) {
            item {
                ArtistHeader(detail,back,{play(0,detail.songs)},{play(0,detail.songs.shuffled())})
            }
            val albums=rememberedAlbums
            if(albums.size>1) item {
                Text("Albums",Modifier.padding(horizontal=16.dp),fontWeight=FontWeight.Bold,fontSize=21.sp)
                LazyRow(contentPadding=PaddingValues(horizontal=16.dp,vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    items(albums,key={it.key}) { album ->
                        Column(Modifier.width(112.dp).clickable { openAlbum(album.cover) }) {
                            Art(album.cover,Modifier.size(112.dp).clip(RoundedCornerShape(12.dp)))
                            Text(album.title,Modifier.padding(top=6.dp),fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("Songs",Modifier.weight(1f),fontSize=21.sp,fontWeight=FontWeight.Bold)
                    Text(detail.count,color=Color.LightGray,fontSize=13.sp)
                }
            }
            itemsIndexed(detail.songs,key={_,s->s.uri.toString()}) { i,s ->
                val favorite=remember(s.uri,revision) { liked(s) }
                TrackRow(s,i==0,i==detail.songs.lastIndex,current==s && playing,favorite,
                    play={play(i,detail.songs)},options={options(s)})
            }
        }
    }
}
