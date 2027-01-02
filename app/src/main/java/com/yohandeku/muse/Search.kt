package com.yohandeku.muse

import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import org.json.JSONArray
import java.util.Locale

private const val HISTORY="search.history.v1"
private val filters=listOf("All","Songs","Artists","Albums")
private val colors=listOf(0xffdf2851,0xff008d73,0xff7950c4,0xffce5919,0xff246bc4,0xffa03780)
private data class Hit(val type:Int,val key:String,val label:String,val detail:String,val song:Song,val words:String)
private data class Category(val id:String,val label:String,val tracks:List<Song>)
private class Catalog(val rows:List<Hit>,val byKey:Map<String,Hit>,val categories:List<Category>)
private class Matches(val rows:List<Hit>,val tracks:List<Song>,val positions:Map<String,Int>)
private fun normalize(value:String)=value.trim().lowercase(Locale.ROOT)
private fun catalog(songs:List<Song>,prefs:SharedPreferences):Catalog {
    val rows=ArrayList<Hit>()
    val categories=mutableListOf<Category>()
    val genres=linkedMapOf<String,MutableList<Song>>()
    val names=mutableMapOf<String,String>()
    val saved=prefs.all
    for(s in songs) {
        rows+=Hit(1,"s:"+s.uri,s.title,"Song · "+s.artist,s,normalize(s.title+" "+s.artist+" "+s.album))
        for(tag in s.genre.split(';','|').map { it.trim() }.distinctBy(::normalize)) {
            val id=normalize(tag)
            if(id.isBlank() || id=="<unknown>" || id=="unknown") continue
            names.putIfAbsent(id,tag)
            genres.getOrPut(id){ mutableListOf() }.add(s)
        }
    }
    songs.distinctBy { artistId(it.artist) }.forEach {
        val name=artistId(it.artist)
        if(name.isNotBlank() && name!="<unknown>") rows+=Hit(2,"a:"+name,it.artist,"Artist",it,name)
    }
    collectAlbums(songs,AlbumOrder.AZ).forEach {
        if(it.cover.album.isNotBlank() && it.cover.album!="<unknown>")
            rows+=Hit(3,"l:"+it.key,it.title,"Album · "+it.artist,it.cover,normalize(it.title+" "+it.artist))
    }
    genres.entries.sortedByDescending { it.value.size }.forEach {
        categories+=Category("g:"+it.key,names.getValue(it.key),it.value)
    }
    fun add(id:String,label:String,list:List<Song>) { if(list.isNotEmpty()) categories+=Category(id,label,list) }
    add("new","Recently Added",songs)
    add("fav","Favorites",songs.filter { saved[it.uri.toString()]==true })
    fun plays(s:Song)=saved["plays:"+s.uri] as? Int ?: 0
    add("plays","Most Played",songs.filter { plays(it)>0 }.sortedByDescending(::plays))
    add("az","All Songs",songs.sortedBy { normalize(it.title) })
    return Catalog(rows,rows.associateBy { it.key },categories)
}

private fun find(c:Catalog,query:String,filter:Int,category:Category?):Matches {
    val terms=normalize(query).split(Regex("\\s+"))
    val rows=if(category!=null) category.tracks.mapNotNull { c.byKey["s:"+it.uri] }
        else if(query.isBlank()) emptyList() else {
            val hits=c.rows.filter { (filter==0 || filter==it.type) && terms.all { word->it.words.contains(word) } }
            val exact=normalize(query)
            val rank=compareBy<Hit> {
                val name=normalize(it.label)
                when { name==exact->0;name.startsWith(terms.first())->1;name.contains(terms.first())->2;else->3 }
            }
            hits.sortedWith(rank)
        }
    val tracks=rows.filter { it.type==1 }.map { it.song }
    return Matches(rows,tracks,tracks.mapIndexed { i,s -> s.uri.toString() to i }.toMap())
}

@Composable private fun Thumbnail(song:Song,portrait:Boolean,modifier:Modifier) {
    val photo=if(portrait) searchPortrait(song) else null
    if(photo!=null) Image(photo.asImageBitmap(),null,modifier,contentScale=ContentScale.Crop)
    else Art(song,modifier)
}

@Composable private fun CategoryCard(item:Category,index:Int,modifier:Modifier,open:()->Unit) {
    val color=Color(colors[index%colors.size])
    Box(modifier.height(98.dp).clip(RoundedCornerShape(15.dp)).background(color).clickable(onClick=open)) {
        Thumbnail(item.tracks.first(),true,Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.72f))
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to color,.32f to color,.76f to color.copy(alpha=.38f),1f to color.copy(alpha=.08f))))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(.42f)))))
        Text(item.label,Modifier.align(Alignment.BottomStart).padding(13.dp),color=Color.White,
            fontSize=18.sp,lineHeight=21.sp,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
    }
}

@Composable private fun HitRow(hit:Hit,open:()->Unit,remove:(()->Unit)?,options:(Song)->Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick=open).padding(start=12.dp,end=4.dp).heightIn(min=66.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Thumbnail(hit.song,hit.type==2,Modifier.size(46.dp).clip(if(hit.type==2) CircleShape else RoundedCornerShape(7.dp)))
        Column(Modifier.weight(1f).padding(horizontal=12.dp,vertical=8.dp)) {
            Text(hit.label,fontSize=16.sp,fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(hit.detail,fontSize=13.sp,color=secondaryText,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        if(remove!=null) IconButton(remove) { Icon(Icons.Rounded.Close,"Remove "+hit.label,Modifier.size(19.dp),tint=secondaryText) }
        else if(hit.type==1) IconButton({options(hit.song)}) { Icon(Icons.Rounded.MoreHoriz,"Song options",tint=secondaryText) }
    }
}

@Composable internal fun SearchLibrary(library:List<Song>,prefs:SharedPreferences,revision:Int,
    query:String,change:(String)->Unit,state:LazyListState,edges:Modifier,bottom:Dp,
    play:(Int,List<Song>)->Unit,artist:(Song)->Unit,album:(Song)->Unit,options:(Song)->Unit) {
    val focus=LocalFocusManager.current
    val surface=surfaceTone(Color(0xff222225),Color(0xffe7e7ed))
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var categoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var history by remember { mutableStateOf(runCatching {
        val a=JSONArray(prefs.getString(HISTORY,"[]"))
        List(minOf(a.length(),6)) { a.getString(it) }
    }.getOrDefault(emptyList())) }
    fun save(keys:List<String>) {
        history=keys.take(6)
        prefs.edit().putString(HISTORY,JSONArray(history).toString()).apply()
    }
    val data by produceState<Catalog?>(null,library,revision) {
        value=withContext(Dispatchers.Default){ catalog(library,prefs) }
    }
    val category=remember(data,categoryId){data?.categories?.firstOrNull { it.id==categoryId }}
    val searching=query.isNotBlank()
    val recent=remember(data,history){history.mapNotNull { data?.byKey?.get(it) }}
    val matches by produceState<Matches?>(null,data,query,filter,category) {
        val source=data ?: return@produceState
        value=null
        if(searching) delay(85)
        value=withContext(Dispatchers.Default){find(source,query,filter,category)}
    }
    fun reset() { change("");categoryId=null;filter=0;focus.clearFocus();state.requestScrollToItem(0) }
    BackHandler(searching || category!=null) { reset() }
    fun choose(hit:Hit) {
        focus.clearFocus()
        save(listOf(hit.key)+history.filterNot { it==hit.key })
        when(hit.type) {
            2->artist(hit.song)
            3->album(hit.song)
            else->{
                val result=matches
                val i=result?.positions?.get(hit.song.uri.toString())
                if(i!=null) play(i,result.tracks) else play(library.indexOf(hit.song),library)
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        val raised by remember(state) { derivedStateOf { state.canScrollBackward } }
        val shift=animateFloatAsState(if(raised) -4f else 0f,spring(stiffness=520f),label="Search bar")
        Row(Modifier.padding(horizontal=16.dp,vertical=10.dp).graphicsLayer { translationY=shift.value.dp.toPx() }
            .fillMaxWidth().heightIn(min=54.dp).clip(CircleShape).background(surface).padding(start=16.dp,end=6.dp),
            verticalAlignment=Alignment.CenterVertically) {
            if(category!=null) IconButton({reset()}) { Icon(Icons.Rounded.ArrowBack,"Back to search") }
            else Icon(Icons.Rounded.Search,null,Modifier.size(23.dp),tint=secondaryText)
            BasicTextField(query,{categoryId=null;change(it);if(it.isBlank()) filter=0;state.requestScrollToItem(0)},
                Modifier.weight(1f).padding(horizontal=10.dp).heightIn(min=48.dp),singleLine=true,
                textStyle=TextStyle(color=LocalContentColor.current,fontSize=16.sp),cursorBrush=SolidColor(LocalContentColor.current),
                keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),keyboardActions=KeyboardActions(onSearch={focus.clearFocus()}),
                decorationBox={ inner-> Box(contentAlignment=Alignment.CenterStart) {
                    if(query.isEmpty()) Text(category?.label ?: "Artists, Songs, Albums, and More",color=secondaryText,
                        fontSize=15.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    inner()
                } })
            if(query.isNotEmpty()) IconButton({reset()}) { Icon(Icons.Rounded.Close,"Clear search") }
        }
        AnimatedVisibility(visible=searching,enter=fadeIn(tween(140))+expandVertically(tween(190)),
            exit=fadeOut(tween(100))+shrinkVertically(tween(160))) {
            LazyRow(contentPadding=PaddingValues(start=16.dp,end=16.dp,bottom=10.dp),
                horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                itemsIndexed(filters) { i,label ->
                    val bg by animateColorAsState(if(i==filter) surfaceTone(Color.White,Color.Black) else surface,tween(160),label="Filter")
                    Text(label,Modifier.clip(CircleShape).background(bg).clickable {
                        filter=i;state.requestScrollToItem(0)
                    }.padding(horizontal=16.dp,vertical=10.dp),fontWeight=FontWeight.Medium,fontSize=14.sp,
                        color=if(i==filter) surfaceTone(Color.Black,Color.White) else secondaryText)
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize().imePadding().then(edges),state=state,
            contentPadding=PaddingValues(start=16.dp,end=16.dp,top=4.dp,bottom=bottom)) {
            val result=matches
            if(data==null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else if(!searching && category==null) {
                if(recent.isNotEmpty()) item("history") {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(surface).animateContentSize()) {
                        recent.forEachIndexed { i,hit -> key(hit.key) {
                            if(i>0) HorizontalDivider(Modifier.padding(start=70.dp),color=secondaryText.copy(.17f))
                            HitRow(hit,{choose(hit)},{save(history-hit.key)},options)
                        } }
                    }
                }
                item("categories") {
                    Text("Browse Categories",Modifier.padding(top=if(recent.isEmpty()) 8.dp else 22.dp,bottom=14.dp),
                        fontWeight=FontWeight.Bold,fontSize=22.sp)
                }
                val cards=data?.categories.orEmpty()
                items((cards.size+1)/2,key={ "pair:"+cards[it*2].id }) { row ->
                    Row(Modifier.fillMaxWidth().padding(bottom=10.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        for(i in row*2..row*2+1) {
                            val card=cards.getOrNull(i)
                            if(card==null) Spacer(Modifier.weight(1f))
                            else CategoryCard(card,i,Modifier.weight(1f)) {
                                focus.clearFocus();categoryId=card.id;state.requestScrollToItem(0)
                            }
                        }
                    }
                }
            } else if(result!=null) {
                if(result.rows.isEmpty()) item { Text("No results found",Modifier.padding(vertical=24.dp),color=secondaryText) }
                itemsIndexed(result.rows,key={_,h->h.key},contentType={_,_->"hit"}) { i,hit ->
                    if(i>0) HorizontalDivider(Modifier.padding(start=70.dp),color=secondaryText.copy(.16f))
                    HitRow(hit,{choose(hit)},null,options)
                }
            }
        }
    }
}
