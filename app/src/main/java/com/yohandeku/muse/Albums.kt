package com.yohandeku.muse

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.util.Locale

internal enum class AlbumOrder(val label:String) { AZ("A–Z"), ZA("Z–A"), RECENT("Recently added") }

internal data class AlbumCollection(val key:String,val title:String,val artist:String,val tracks:List<Song>) {
    val cover:Song get() = tracks.first()
    val countLabel:String get() = if(tracks.size==1) "1 song" else "${tracks.size} songs"
}

// MediaStore's album ID distinguishes releases with identical names and keeps compilations together.
// Missing album metadata is kept separate rather than presenting a single enormous unknown album.
internal fun albumIdentity(track:Song):String = when {
    track.album.isBlank() || track.album.equals("<unknown>",true) -> "track:${track.uri}"
    track.albumId>0 -> "album:${track.albumId}"
    else -> "name:${track.album.lowercase(Locale.ROOT)}\u0000${track.artist.lowercase(Locale.ROOT)}"
}

internal fun collectAlbums(library:List<Song>,order:AlbumOrder):List<AlbumCollection> {
    // The media scan already orders by date_added DESC.
    val groups=library.groupBy(::albumIdentity).map { (id,tracks) ->
        val first=tracks.first()
        val title=first.album.takeUnless { it.isBlank() || it.equals("<unknown>",true) } ?: first.title
        val artists=tracks.map { it.artist }.distinct()
        AlbumCollection(id,title,artists.singleOrNull() ?: "Various Artists",
            tracks.sortedBy { if(it.trackNumber>0) it.trackNumber else Int.MAX_VALUE })
    }
    val alphabetical=compareBy<AlbumCollection>({it.title.lowercase(Locale.ROOT)},{it.artist.lowercase(Locale.ROOT)},{it.key})
    return when(order) {
        AlbumOrder.AZ -> groups.sortedWith(alphabetical)
        AlbumOrder.ZA -> groups.sortedWith(alphabetical.reversed())
        AlbumOrder.RECENT -> groups
    }
}

private val mutedAlbum=Color(0xffbcbcc0)

@Composable private fun AlbumArtwork(album:AlbumCollection,modifier:Modifier,px:Int) {
    // Reuse the player/library's bounded thumbnail cache and decode dispatcher.
    val bitmap=cover(album.cover,px)
    Box(modifier.background(Color(0xff242427)),Alignment.Center) {
        if(bitmap!=null) Image(bitmap.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        else Icon(Icons.Rounded.Album,null,Modifier.fillMaxSize(.34f),tint=Color.Gray)
    }
}

@Composable private fun AlbumCard(album:AlbumCollection,featured:Boolean,onClick:()->Unit) {
    Box(Modifier.fillMaxWidth().aspectRatio(if(featured) 2.12f else 1.18f)
        .clip(RoundedCornerShape(14.dp)).clickable(onClick=onClick)) {
        AlbumArtwork(album,Modifier.matchParentSize(),if(featured) 768 else 420)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            listOf(Color.Transparent,Color.Black.copy(.08f),Color.Black.copy(.83f)))))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(if(featured) 17.dp else 11.dp)) {
            Text(album.title,color=Color.White,fontSize=if(featured) 25.sp else 15.sp,
                lineHeight=if(featured) 28.sp else 18.sp,fontWeight=FontWeight.Bold,
                maxLines=if(featured) 2 else 1,overflow=TextOverflow.Ellipsis)
            Text(album.artist,color=Color.White.copy(.86f),fontSize=if(featured) 14.sp else 12.sp,
                maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
}

@Composable private fun AlbumToolbar(count:Int,order:AlbumOrder,sort:(AlbumOrder)->Unit,grid:Boolean,layout:(Boolean)->Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(if(count==1) "1 Album" else "$count Albums",Modifier.weight(1f),fontSize=14.sp,color=mutedAlbum)
        Box {
            TextButton(onClick={menu=true},contentPadding=PaddingValues(horizontal=8.dp)) {
                Text(order.label,color=Color.White,fontSize=13.sp)
                Icon(Icons.Rounded.ExpandMore,"Sort albums",Modifier.size(18.dp),tint=mutedAlbum)
            }
            DropdownMenu(expanded=menu,onDismissRequest={menu=false}) {
                AlbumOrder.entries.forEach { choice ->
                    DropdownMenuItem(text={Text(choice.label)},onClick={menu=false;sort(choice)},
                        trailingIcon={if(order==choice) Icon(Icons.Rounded.Check,null)})
                }
            }
        }
        IconButton(onClick={layout(true)},modifier=Modifier.size(44.dp)) {
            Icon(Icons.Rounded.GridView,"Grid view",tint=if(grid) Color.White else mutedAlbum.copy(.55f))
        }
        IconButton(onClick={layout(false)},modifier=Modifier.size(44.dp)) {
            Icon(Icons.Rounded.ViewList,"List view",tint=if(!grid) Color.White else mutedAlbum.copy(.55f))
        }
    }
}

@Composable internal fun AlbumLibrary(albums:List<AlbumCollection>,order:AlbumOrder,sort:(AlbumOrder)->Unit,
    grid:Boolean,layout:(Boolean)->Unit,gridState:LazyGridState,listState:LazyListState,bottom:Dp,
    open:(AlbumCollection)->Unit) {
    // The first item follows the selected order, so sort works consistently in both views.
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp)) {
        AlbumToolbar(albums.size,order,sort,grid,layout)
        if(albums.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(24.dp),Alignment.Center) { CircularProgressIndicator() }
        } else if(grid) {
            val remaining=remember(albums) { albums.drop(1) }
            LazyVerticalGrid(columns=GridCells.Fixed(2),state=gridState,
                contentPadding=PaddingValues(top=8.dp,bottom=bottom),
                verticalArrangement=Arrangement.spacedBy(10.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                item(key=albums.first().key,span={GridItemSpan(maxLineSpan)},contentType="hero") {
                    AlbumCard(albums.first(),true) { open(albums.first()) }
                }
                gridItems(remaining,key={it.key},contentType={"album"}) { album ->
                    AlbumCard(album,false) { open(album) }
                }
            }
        } else LazyColumn(state=listState,contentPadding=PaddingValues(top=8.dp,bottom=bottom),
            verticalArrangement=Arrangement.spacedBy(3.dp)) {
            items(albums,key={it.key},contentType={"album-row"}) { album ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xff202022))
                    .clickable { open(album) }.padding(10.dp),verticalAlignment=Alignment.CenterVertically) {
                    AlbumArtwork(album,Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)),160)
                    Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
                        Text(album.title,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text("${album.artist} · ${album.countLabel}",color=mutedAlbum,fontSize=12.sp,
                            maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Rounded.ChevronRight,null,tint=mutedAlbum)
                }
            }
        }
    }
}

@Composable internal fun AlbumDetail(album:AlbumCollection,bottom:Dp,current:Song,playing:Boolean,
    favorite:(Song)->Boolean,revision:Int,play:(Int)->Unit,options:(Song)->Unit) {
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=bottom)) {
        item(key="album-header",contentType="header") {
            Column(Modifier.fillMaxWidth().padding(horizontal=16.dp).padding(bottom=18.dp),
                horizontalAlignment=Alignment.CenterHorizontally) {
                AlbumArtwork(album,Modifier.fillMaxWidth(.64f).widthIn(max=320.dp).aspectRatio(1f)
                    .clip(RoundedCornerShape(16.dp)),768)
                Text(album.title,Modifier.padding(top=16.dp),fontSize=24.sp,fontWeight=FontWeight.Bold,
                    maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(album.artist,color=mutedAlbum,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(album.countLabel,Modifier.padding(top=3.dp),color=mutedAlbum,fontSize=12.sp)
                FilledTonalButton(onClick={play(0)},modifier=Modifier.padding(top=14.dp)) {
                    Icon(Icons.Rounded.PlayArrow,null,Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Play album")
                }
            }
        }
        itemsIndexed(album.tracks,key={_,track->track.uri.toString()},contentType={_,_->"track"}) { i,track ->
            val liked=remember(track.uri,revision) { favorite(track) }
            TrackRow(track,i==0,i==album.tracks.lastIndex,current==track && playing,liked,
                play={play(i)},options={options(track)})
        }
    }
}
