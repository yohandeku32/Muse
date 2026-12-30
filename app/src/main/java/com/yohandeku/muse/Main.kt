package com.yohandeku.muse

import android.content.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.util.Size
import android.graphics.Bitmap
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.*
import kotlinx.coroutines.*

class Playback : MediaSessionService() {
    private lateinit var session: MediaSession
    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
        }
        session = MediaSession.Builder(this, player).build()
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session
    override fun onDestroy() {
        session.player.release()
        session.release()
        super.onDestroy()
    }
}

data class Song(val uri: Uri, val title: String, val artist: String, val album: String) {
    fun item() = MediaItem.Builder().setMediaId(uri.toString()).setUri(uri)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist)
            .setAlbumTitle(album).setArtworkUri(uri).build()).build()
}

fun Context.scan() = buildList {
    val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    contentResolver.query(base, arrayOf("_id","title","artist","album"),
        "is_music != 0 AND duration >= 30000", null, "date_added DESC")?.use {
        while (it.moveToNext()) add(Song(ContentUris.withAppendedId(base,it.getLong(0)),
            it.getString(1) ?: "Untitled",it.getString(2) ?: "Unknown",it.getString(3) ?: ""))
    }
}

class Main : ComponentActivity() {
    private var controller by mutableStateOf<MediaController?>(null)
    private val future by lazy {
        MediaController.Builder(this, SessionToken(this, ComponentName(this, Playback::class.java))).buildAsync()
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        future.addListener({ controller = future.get() }, mainExecutor)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xffffc5b6))) {
                Surface(Modifier.fillMaxSize(),color=Color(0xff111013)) {
                    val perm = if (Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_AUDIO"
                        else "android.permission.READ_EXTERNAL_STORAGE"
                    var allowed by remember { mutableStateOf(checkSelfPermission(perm)==0) }
                    val ask = rememberLauncherForActivityResult(RequestPermission()) { allowed = it }
                    var songs by remember { mutableStateOf<List<Song>?>(null) }
                    var refresh by remember { mutableIntStateOf(0) }
                    LaunchedEffect(allowed,refresh) {
                        if (allowed) songs = withContext(Dispatchers.IO) {
                            try { scan() } catch (_: SecurityException) { null }
                        } ?: run { allowed=false; null }
                    }
                    val list = songs
                    val player = controller
                    if (allowed && player!=null && !list.isNullOrEmpty())
                        Muse(player,list) { refresh++ }
                    else Column(Modifier.safeDrawingPadding().padding(30.dp),
                        Arrangement.Center,Alignment.CenterHorizontally) {
                        Text("Muse",fontSize=44.sp,fontWeight=FontWeight.Bold)
                        Spacer(Modifier.height(24.dp))
                        when {
                            !allowed -> Button({ask.launch(perm)}) { Text("Izinkan akses musik") }
                            list?.isEmpty()==true -> Button({refresh++}) { Text("Musik belum ditemukan · Pindai ulang") }
                            else -> CircularProgressIndicator()
                        }
                    }
                }
            }
        }
    }
    override fun onDestroy() {
        MediaController.releaseFuture(future)
        super.onDestroy()
    }
}

private val cache = object : android.util.LruCache<String,Bitmap>(32000) {
    override fun sizeOf(key:String,value:Bitmap) = value.byteCount/1024
}
@Composable fun cover(song:Song,px:Int=1000): Bitmap? {
    val resolver = LocalContext.current.contentResolver
    val cacheKey = "$px:${song.uri}"
    return key(cacheKey) {
        produceState(cache.get(cacheKey)) {
            if (value==null) value = withContext(Dispatchers.IO) {
                runCatching { resolver.loadThumbnail(song.uri, Size(px,px),null) }
                    .getOrNull()?.also { cache.put(cacheKey,it) }
            }
        }.value
    }
}

@Composable fun Art(song:Song,m:Modifier,large:Boolean=false) {
    val bitmap = cover(song,if(large) 1000 else 160)
    Box(m.background(Brush.linearGradient(listOf(Color(0xff7b505a),Color(0xff282339)))),Alignment.Center) {
        if (bitmap!=null) Image(bitmap.asImageBitmap(),song.album,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        else Icon(Icons.Rounded.MusicNote,null,Modifier.fillMaxSize(.32f))
    }
}

@Composable fun Glow(song:Song,opacity:Float) {
    val b = cover(song)
    val colors = remember(b) {
        val tiny = b?.let { Bitmap.createScaledBitmap(it,5,5,true) }
        listOf(0 to 1,4 to 0,3 to 3,1 to 4).map { (x,y) ->
            tiny?.let { Color(it.getPixel(x,y)) } ?: Color(0xff764659)
        }
    }
    Box(Modifier.fillMaxSize().alpha(opacity).background(colors[2])) {
        Canvas(Modifier.fillMaxSize()) {
            colors.forEachIndexed { i,c ->
                drawRect(Brush.radialGradient(listOf(c,c.copy(alpha=0f)),
                    androidx.compose.ui.geometry.Offset(size.width*(i%2),size.height*(i/2)*.7f),size.width*.97f))
            }
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(.22f),Color.Black.copy(.42f),Color.Black.copy(.84f))))
        }
    }
}

@Composable fun Action(icon:ImageVector,label:String,click:()->Unit) {
    IconButton(click) { Icon(icon,label) }
}
@Composable fun Info(song:Song,mod:Modifier,small:Boolean=false) {
    Column(mod) {
        Text(song.title,Modifier.basicMarquee(),fontSize=if(small) 15.sp else 25.sp,
            fontWeight=FontWeight.Bold,maxLines=1)
        Text(song.artist,color=Color.White.copy(.72f),maxLines=1,overflow=TextOverflow.Ellipsis,
            fontSize=if(small) 13.sp else 19.sp)
    }
}
fun time(ms:Long) = "%d:%02d".format(ms/60000,ms/1000%60)

@Composable fun Timeline(p:Player,song:Song) {
    var position by remember(song) { mutableLongStateOf(0) }
    var length by remember(song) { mutableLongStateOf(1) }
    LaunchedEffect(song) {
        while(true) {
            length=p.duration.coerceAtLeast(1)
            position=p.currentPosition
            delay(250)
        }
    }
    Column {
        BoxWithConstraints(Modifier.fillMaxWidth().height(39.dp)) {
            val fraction=(position.toFloat()/length).coerceIn(0f,1f)
            Canvas(Modifier.fillMaxSize().pointerInput(length) {
                awaitEachGesture {
                    val first=awaitFirstDown()
                    fun seek(x:Float) {
                        position=(length*(x/size.width).coerceIn(0f,1f)).toLong()
                    }
                    seek(first.position.x)
                    drag(first.id) { seek(it.position.x);it.consume() }
                    p.seekTo(position)
                }
            }) {
                val x=3.dp.toPx()+fraction*(size.width-6.dp.toPx())
                val a=androidx.compose.ui.geometry.Offset(0f,center.y)
                drawLine(Color.White.copy(.25f),a,a.copy(x=size.width),3.dp.toPx(),StrokeCap.Round)
                drawLine(Color.White,a,a.copy(x=x),3.dp.toPx())
                drawLine(Color.White,a.copy(x=x,y=3f),a.copy(x=x,y=size.height-3f),3.dp.toPx(),StrokeCap.Round)
            }
        }
        Row(Modifier.fillMaxWidth(),Arrangement.SpaceBetween) {
            Text(time(position),fontSize=12.sp)
            Text("-"+time((length-position).coerceAtLeast(0)),fontSize=12.sp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun Muse(p:MediaController,library:List<Song>,scan:()->Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("muse",0) }
    var queue by remember { mutableStateOf(library) }
    var index by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(p.isPlaying) }
    var page by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var options by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var up by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(prefs.getBoolean("full",false)) }
    var revision by remember { mutableIntStateOf(0) }
    var repeat by remember { mutableIntStateOf(p.repeatMode) }
    val pager = rememberPagerState { queue.size }
    val scope = rememberCoroutineScope()
    val song = queue[index.coerceIn(queue.indices)]
    val id = song.uri.toString()
    val favorite = remember(id,revision) { prefs.getBoolean(id,false) }
    val video = remember(id,revision) { prefs.getString("clip$id",null) }
    var target by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if(uri!=null) runCatching {
            context.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
            prefs.edit().putString("clip$target",uri.toString()).apply()
            revision++
        }.onFailure { android.widget.Toast.makeText(context,"Video tidak bisa dibuka",0).show() }
    }
    fun star() { prefs.edit().putBoolean(id,!favorite).apply(); revision++ }
    fun toggle() { if (p.isPlaying) p.pause() else { p.prepare(); p.play() } }
    fun select(i:Int) {
        if(i in queue.indices) {
            p.seekToDefaultPosition(i)
            p.prepare()
            p.play()
        }
    }
    fun move(step:Int) {
        val dest = index+step
        if(dest in queue.indices) scope.launch { pager.animateScrollToPage(dest,animationSpec=tween(350)) }
        else if(step<0) p.seekTo(0)
        else if(repeat==Player.REPEAT_MODE_ALL) select(0)
    }
    DisposableEffect(p) {
        val map = library.associateBy { it.uri.toString() }
        val existing = (0 until p.mediaItemCount).mapNotNull { map[p.getMediaItemAt(it).mediaId] }
        if(existing.isNotEmpty() && existing.size==p.mediaItemCount) queue=existing
        else p.setMediaItems(queue.map { it.item() })
        val listener = object:Player.Listener {
            override fun onIsPlayingChanged(isPlaying:Boolean) { playing=isPlaying }
            override fun onMediaItemTransition(item:MediaItem?,reason:Int) {
                index=p.currentMediaItemIndex.coerceIn(queue.indices)
            }
            override fun onPlayerError(error:PlaybackException) {
                android.widget.Toast.makeText(context,"Lagu tidak dapat diputar",0).show()
            }
        }
        index=p.currentMediaItemIndex.coerceIn(queue.indices)
        p.addListener(listener)
        onDispose { p.removeListener(listener) }
    }
    LaunchedEffect(index,expanded) {
        if(pager.settledPage!=index && !pager.isScrollInProgress) pager.scrollToPage(index)
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { i ->
            if(pager.currentPage==i && i!=index && expanded && pager.isScrollInProgress.not()) select(i)
        }
    }
    BackHandler(options || up || expanded || query.isNotEmpty()) {
        when { options->options=false;up->up=false;expanded->expanded=false;else->query="" }
    }
    val playIcon = if(playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow
    val art = cover(song)
    val tint by animateColorAsState(remember(art) {
        val sample=art?.let { Bitmap.createScaledBitmap(it,1,1,true) }
        lerp(sample?.let { Color(it.getPixel(0,0)) } ?: Color(0xfff09281),Color.White,.72f)
    }, tween(500))
    val dark = lerp(tint,Color.Black,.81f)
    val open = remember { Animatable(0f) }
    val sheet = remember { Animatable(0f) }
    fun settle() {
        scope.launch { open.animateTo(if(expanded) 1f else 0f,tween(330)) }
        scope.launch { sheet.animateTo(if(up) 1f else 0f,tween(330)) }
    }
    LaunchedEffect(expanded,up) { settle() }
    val tabs=listOf("Home","Baru","Album","Koleksi","Cari")
    val icons=listOf(Icons.Rounded.Home,Icons.Rounded.GridView,Icons.Rounded.Album,
        Icons.Rounded.LibraryMusic,Icons.Rounded.Search)
    val shown = remember(page,query,library,revision) {
        when(page) {
            0 -> library.sortedByDescending { prefs.getBoolean(it.uri.toString(),false) }
            1 -> library.take(50)
            2 -> library.sortedBy { it.album }
            3 -> library.sortedBy { it.title.lowercase() }
            else -> library.filter { (it.title+" "+it.artist+" "+it.album).contains(query,true) }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height=maxHeight
        val width=maxWidth
        val h=constraints.maxHeight.toFloat()
        val top=WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
        val bottom=WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
        val f=open.value
        val q=sheet.value
        val navHeight=80.dp+bottom
        val miniY=height-navHeight-68.dp
        if(f<1f) Column(Modifier.safeDrawingPadding().padding(horizontal=16.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(if(page==0) "Muse" else tabs[page],Modifier.weight(1f).padding(vertical=18.dp),
                    fontSize=34.sp,fontWeight=FontWeight.Bold)
                Action(Icons.Rounded.Refresh,"Pindai ulang",scan)
            }
            if(page==4) OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),
                placeholder={Text("Lagu, album, artis")},singleLine=true,shape=CircleShape)
            LazyColumn(Modifier.weight(1f)) {
                itemsIndexed(shown,key={_,s->s.uri.toString()}) { i,s ->
                    if(page==2 && shown.getOrNull(i-1)?.album!=s.album)
                        Text(s.album,Modifier.padding(vertical=16.dp),color=tint,fontWeight=FontWeight.Bold)
                    Row(Modifier.fillMaxWidth().clickable {
                        if(queue!=shown) {
                            queue=shown
                            index=i
                            p.setMediaItems(shown.map { it.item() },i,0L)
                            p.prepare();p.play()
                        } else select(i)
                        expanded=true
                    }.padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically) {
                        Art(s,Modifier.size(54.dp).clip(RoundedCornerShape(9.dp)))
                        Info(s,Modifier.weight(1f).padding(horizontal=12.dp),true)
                        if(prefs.getBoolean(s.uri.toString(),false)) Icon(Icons.Rounded.Star,null,tint=tint)
                        if(song==s) Icon(Icons.Rounded.GraphicEq,null,tint=tint)
                    }
                }
            }
            Spacer(Modifier.height(78.dp))
            Row(Modifier.fillMaxWidth().height(60.dp).clip(CircleShape).background(Color(0xff252528)),
                Arrangement.SpaceEvenly,Alignment.CenterVertically) {
                icons.forEachIndexed { i,icon ->
                    Row(Modifier.clip(CircleShape).background(if(page==i) Color.White.copy(.15f) else Color.Transparent)
                        .clickable { page=i;query="" }.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
                        Icon(icon,tabs[i],Modifier.size(21.dp))
                        if(page==i) Text(" "+tabs[i],fontSize=13.sp)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        val slide = Modifier.draggable(rememberDraggableState { delta ->
            scope.launch { open.snapTo((open.value-delta/h).coerceIn(0f,1f)) }
        }, Orientation.Vertical,enabled=!up,onDragStopped={ v ->
            expanded=if(kotlin.math.abs(v)>450) v<0 else open.value>.5f
            settle()
        })
        if(f<1f) Row(Modifier.offset(14.dp,miniY).width(width-28.dp).height(65.dp)
            .alpha(1-f).clip(RoundedCornerShape(22.dp)).background(dark).then(slide)
            .clickable { expanded=true }.padding(start=70.dp,end=8.dp),verticalAlignment=Alignment.CenterVertically) {
            Info(song,Modifier.weight(1f),true)
            FilledIconButton(::toggle,colors=IconButtonDefaults.filledIconButtonColors(containerColor=tint)) {
                Icon(playIcon,"Play / Pause",tint=dark)
            }
            Action(Icons.Rounded.SkipNext,"Next") { move(1) }
        }
        if(f>0f) Box(Modifier.fillMaxSize().alpha(f).background(Color.Black).then(slide)) {
            val current=pager.currentPage.coerceIn(queue.indices)
            val offset=pager.currentPageOffsetFraction
            val other=(current+if(offset>0) 1 else -1).coerceIn(queue.indices)
            val low=minOf(current,other)
            Glow(queue[low],1f)
            if(other!=current) Glow(queue[maxOf(current,other)],(current+offset-low).coerceIn(0f,1f))
            Box(Modifier.align(Alignment.TopCenter).padding(top=top+10.dp).size(35.dp,5.dp)
                .clip(CircleShape).background(tint.copy(.55f)))
        }
        val panelH=height*.57f
        val bar=86.dp+bottom
        val controlsY=(height-bar-242.dp)*(1-q)+(height-panelH-120.dp)*q
        val artSize=if(full) width else minOf(width*.775f,(controlsY-top-45.dp).coerceAtLeast(90.dp))
        val size=48.dp+(artSize-48.dp)*f+(width-artSize)*q
        val y=miniY+8.dp+((if(full) 0.dp else (controlsY+top-artSize)/2)-miniY-8.dp)*f*(1-q) -
            (miniY+8.dp)*q
        val x=22.dp*(1-f)+(width-size)/2*f
        HorizontalPager(pager,Modifier.offset(y=y).fillMaxWidth().height(size).then(slide),
            contentPadding=PaddingValues(start=x,end=(width-x-size).coerceAtLeast(0.dp)),
            pageSpacing=if(f<1f) width else maxOf(22.dp,x+2.dp),
            userScrollEnabled=expanded && !up,beyondViewportPageCount=1) { i ->
            val s=queue.getOrNull(i) ?: return@HorizontalPager
            Box(Modifier.fillMaxSize().then(if(full && q==0f) Modifier
                .graphicsLayer { compositingStrategy=CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(0f to Color.Black,.70f to Color.Black,1f to Color.Transparent),blendMode=BlendMode.DstIn)
                } else Modifier).clip(RoundedCornerShape(if(full) 10.dp*(1-f) else (10.dp+9.dp*f)*(1-q)))
                .clickable { if(!expanded) expanded=true else if(up) up=false }) {
                Art(s,Modifier.fillMaxSize(),true)
                if(s==song && video!=null && f==1f) key(video) {
                    MotionCover(video,playing)
                }
                if(q>0) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    listOf(Color.Transparent,Color.Transparent,Color.Black.copy(.8f*q),if(q>0) Color.Black.copy(.92f) else Color.Transparent))))
            }
        }

        if(f>0f) {
            Box(Modifier.offset(y=controlsY+(1-f)*200.dp).fillMaxWidth().padding(horizontal=22.dp).alpha(f)) {
                Row(Modifier.fillMaxWidth().padding(end=if(q>.5f) width*.51f else 0.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Crossfade(song,Modifier.weight(1f)) { Info(it,Modifier.fillMaxWidth(),q>.5f) }
                    if(q<.5f) {
                        Action(if(favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,"Favorite",::star)
                        Action(Icons.Rounded.MoreHoriz,"Options") { options=true }
                    }
                }
                Box(Modifier.offset(y=64.dp-16.dp*q)) { Timeline(p,song) }
                Row(Modifier.align(Alignment.TopEnd).offset(y=145.dp*(1-q))
                    .fillMaxWidth(1f-.45f*q).height(80.dp-40.dp*q),
                    horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf(Icons.Rounded.SkipPrevious,playIcon,Icons.Rounded.SkipNext).forEachIndexed { i,icon ->
                        val end=12.dp
                        val edge=48.dp
                        val shape=when(i) {
                            0 -> RoundedCornerShape(edge,end,end,edge)
                            2 -> RoundedCornerShape(end,edge,edge,end)
                            else -> CircleShape
                        }
                        Box(Modifier.weight(if(i==1) 2.3f else 1f).fillMaxHeight().clip(shape)
                            .background(if(i==1) tint else Color.White.copy(.15f))
                            .clickable { if(i==1) toggle() else move(i-1) },Alignment.Center) {
                            Icon(icon,listOf("Previous","Play / Pause","Next")[i],
                                Modifier.size(if(i==1) 33.dp else 26.dp),tint=if(i==1) dark else tint)
                        }
                    }
                }
            }
            val dragQueue=Modifier.draggable(rememberDraggableState { delta ->
                scope.launch { sheet.snapTo((sheet.value-delta/(h*.46f)).coerceIn(0f,1f)) }
            },Orientation.Vertical,onDragStopped={ v ->
                up=if(kotlin.math.abs(v)>450) v<0 else sheet.value>.45f
                settle()
            })
            Column(Modifier.offset(y=height-(bar+(panelH-bar)*q)*f).fillMaxWidth().height(panelH)
                .clip(RoundedCornerShape(topStart=28.dp,topEnd=28.dp)).background(dark)
                .padding(horizontal=19.dp).navigationBarsPadding()) {
                Column(Modifier.fillMaxWidth().then(dragQueue).clickable { up=!up }) {
                    Box(Modifier.align(Alignment.CenterHorizontally).padding(vertical=10.dp)
                        .size(34.dp,5.dp).clip(CircleShape).background(tint.copy(.5f)))
                    val next=queue.getOrNull(index+1)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        if(next!=null && q<.5f) Art(next,Modifier.size(39.dp).clip(RoundedCornerShape(8.dp)))
                        Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                            Text("Up Next",fontSize=13.sp,color=tint)
                            Text(if(q>.5f) "${queue.size-index-1} lagu" else next?.title ?: "Akhir antrean",
                                maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Bold)
                        }
                        Action(Icons.Rounded.Add,"Pilih lagu") { up=false;expanded=false;page=3 }
                        Action(Icons.Rounded.QueueMusic,"Antrean") { up=!up }
                    }
                }
                if(q>0f) LazyColumn(Modifier.padding(top=14.dp)) {
                    itemsIndexed(queue.drop(index+1)) { j,s ->
                        Row(Modifier.fillMaxWidth().clickable { select(index+1+j) }.padding(vertical=5.dp),
                            verticalAlignment=Alignment.CenterVertically) {
                            Art(s,Modifier.size(47.dp).clip(RoundedCornerShape(8.dp)))
                            Info(s,Modifier.weight(1f).padding(horizontal=10.dp),true)
                            if(j>0) Action(Icons.Rounded.ArrowUpward,"Naik") {
                                val k=index+1+j
                                queue=queue.toMutableList().apply { add(k-1,removeAt(k)) }
                                p.moveMediaItem(k,k-1)
                            }
                        }
                    }
                }
            }
        }
    }
    if(options) ModalBottomSheet({options=false},containerColor=dark,
        sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.padding(horizontal=24.dp).padding(bottom=24.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Art(song,Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
                Info(song,Modifier.weight(1f).padding(horizontal=12.dp),true)
                Action(if(favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,"Favorite",::star)
            }
            Row(Modifier.fillMaxWidth().padding(vertical=12.dp),Arrangement.SpaceEvenly) {
                Action(Icons.Rounded.Shuffle,"Acak antrean") {
                    val rest=queue.drop(index+1).shuffled()
                    queue=queue.take(index+1)+rest
                    p.replaceMediaItems(index+1,p.mediaItemCount,rest.map { it.item() })
                }
                TextButton({ repeat=(repeat+1)%3;p.repeatMode=repeat }) {
                    Text(listOf("Repeat off","Repeat one","Repeat all")[repeat])
                }
            }
            fun closeTo(search:String) { query=search;page=4;expanded=false;options=false }
            listOf("Lihat album" to { closeTo(song.album) },
                "Lihat artis" to { closeTo(song.artist) },
                (if(full) "Gunakan sampul persegi" else "Gunakan sampul penuh") to {
                    full=!full;prefs.edit().putBoolean("full",full).apply();options=false
                },
                "Pilih video artwork" to { target=id;pick.launch(arrayOf("video/*"));options=false },
                "Bagikan" to {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type="audio/*";putExtra(Intent.EXTRA_STREAM,song.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },"Bagikan"));options=false
                }
            ).forEach { (label,action) ->
                Text(label,Modifier.fillMaxWidth().clickable { action() }.padding(vertical=14.dp))
            }
            if(video!=null) TextButton({prefs.edit().remove("clip$id").apply();revision++}) { Text("Lepas video artwork") }
        }
    }
}

@Composable fun MotionCover(uri:String,playing:Boolean) {
    val active by rememberUpdatedState(playing)
    val mp=remember(uri) { android.media.MediaPlayer() }
    var ready by remember { mutableStateOf(false) }
    DisposableEffect(mp) { onDispose { mp.release() } }
    LaunchedEffect(ready,playing) {
        if(ready) { if(playing) mp.start() else mp.pause() }
    }
    AndroidView(modifier=Modifier.fillMaxSize(),factory={ context ->
        android.view.TextureView(context).apply {
            isOpaque=false
            surfaceTextureListener=object:android.view.TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(s:android.graphics.SurfaceTexture,w:Int,h:Int) {
                    runCatching {
                        mp.reset()
                        val surface=android.view.Surface(s)
                        mp.setSurface(surface)
                        surface.release()
                        mp.setVolume(0f,0f)
                        mp.setDataSource(context,Uri.parse(uri))
                        mp.setOnErrorListener { _,_,_-> ready=false;alpha=0f;true }
                        mp.setOnPreparedListener {
                            it.isLooping=true
                            ready=true
                            if(active) it.start() else it.seekTo(1)
                        }
                        mp.prepareAsync()
                    }.onFailure { alpha=0f }
                }
                override fun onSurfaceTextureDestroyed(s:android.graphics.SurfaceTexture):Boolean {
                    ready=false
                    runCatching { mp.reset() }
                    return true
                }
                override fun onSurfaceTextureSizeChanged(s:android.graphics.SurfaceTexture,w:Int,h:Int) {}
                override fun onSurfaceTextureUpdated(s:android.graphics.SurfaceTexture) {}
            }
        }
    })
}
