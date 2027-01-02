package com.yohandeku.muse

import android.content.*
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.interaction.MutableInteractionSource
import kotlinx.coroutines.flow.collectLatest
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
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import kotlin.math.roundToInt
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
import kotlinx.coroutines.flow.first

// Called on the Media3 loader thread. An open failure can be wrapped by ContentDataSource.
internal fun openLocalAudio(open:()->Long, retry:()->Long?):Long {
    try { return open() }
    catch(failure:java.io.IOException) {
        val causes=generateSequence<Throwable>(failure) { it.cause }.take(8).toList()
        if(causes.none { it is java.io.FileNotFoundException } ||
            causes.any { it is SecurityException } || Thread.currentThread().isInterrupted) throw failure
        return retry() ?: throw failure
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class LocalAudioSource(
    private val resolver:ContentResolver,
    private val source:androidx.media3.datasource.DataSource
):androidx.media3.datasource.DataSource by source {
    override fun open(spec:androidx.media3.datasource.DataSpec):Long {
        val uri=spec.uri
        val id=uri.lastPathSegment?.toLongOrNull() ?: return source.open(spec)
        if(uri!=ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,id))
            return source.open(spec)
        return openLocalAudio({ source.open(spec) }) {
            source.close()
            val volume=try {
                resolver.query(uri,arrayOf(MediaStore.MediaColumns.VOLUME_NAME),null,null,null)?.use {
                    if(it.moveToFirst()) it.getString(0) else null
                }
            } catch(_:SecurityException) { throw androidx.media3.datasource.DataSourceException(
                PlaybackException.ERROR_CODE_IO_NO_PERMISSION) }
              catch(_:RuntimeException) { null }
            if(volume.isNullOrBlank() || volume==MediaStore.VOLUME_EXTERNAL ||
                Thread.currentThread().isInterrupted) {
                PlaybackLog.record("OPEN missing or unavailable MediaStore row")
                return@openLocalAudio null
            }
            val alternate=ContentUris.withAppendedId(MediaStore.Audio.Media.getContentUri(volume),id)
            PlaybackLog.record("OPEN 2005 retry on original volume")
            source.open(spec.withUri(alternate)).also { PlaybackLog.record("OPEN volume retry succeeded") }
        }
    }
}

// Shared by the service and UI in the same process. Never persist this across launches.
private var staticArtworkFor by mutableStateOf<String?>(null)

class Playback : MediaSessionService() {
    private val serviceScope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var artworkJob:Job?=null
    private var lastCover:MediaItem?=null
    private lateinit var session: MediaSession
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        PlaybackLog.install(this)
        val defaults=androidx.media3.datasource.DefaultDataSource.Factory(this)
        val audioSources=androidx.media3.datasource.DataSource.Factory {
            LocalAudioSource(contentResolver,defaults.createDataSource())
        }
        val reclaimedCodec=java.util.concurrent.atomic.AtomicReference<String?>(null)
        // Keep the standard renderer first for every other format.
        val softwareAlac=androidx.media3.decoder.ffmpeg.FfmpegLibrary.supportsFormat(MimeTypes.AUDIO_ALAC)
        PlaybackLog.record("ALAC softwareAvailable=$softwareAlac")
        val renderers=androidx.media3.exoplayer.DefaultRenderersFactory(this)
            .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector { mime,secure,tunneling ->
                val available=androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT
                    .getDecoderInfos(mime,secure,tunneling)
                val failed=reclaimedCodec.get()
                if(softwareAlac && mime==MimeTypes.AUDIO_ALAC && !secure && !tunneling &&
                    available.any { it.name.equals("c2.mtk.alac.decoder",ignoreCase=true) }) {
                    PlaybackLog.record("ALAC bypass c2.mtk.alac.decoder")
                    emptyList()
                } else if(failed==null || !mime.startsWith("audio/")) available
                else available.sortedBy { when {
                    it.name==failed -> 2
                    it.softwareOnly -> 0
                    else -> 1
                } }
            }
        val player = ExoPlayer.Builder(this,renderers)
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(audioSources))
            .build().apply {
            trackSelectionParameters=trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO,true).build()
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
        }
        var audioDecoder:String?=null
        player.addAnalyticsListener(object:androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioDecoderInitialized(
                eventTime:androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                decoderName:String,initializedTimestampMs:Long,initializationDurationMs:Long
            ) {
                audioDecoder=decoderName
                PlaybackLog.record("AUDIO decoder=$decoderName initMs=$initializationDurationMs")
            }
        })
        player.addListener(object:Player.Listener {
            private var progressCheck:Job?=null
            private var retried=false
            private var outputRetry:Job?=null
            override fun onPlaybackStateChanged(state:Int) { PlaybackLog.record("STATE",player) }
            override fun onPlaybackSuppressionReasonChanged(reason:Int) { PlaybackLog.record("SUPPRESSION",player) }

            override fun onPlayerError(error:PlaybackException) {
                progressCheck?.cancel()
                outputRetry?.cancel()
                val index=player.currentMediaItemIndex
                val id=player.currentMediaItem?.mediaId ?: return
                PlaybackLog.record("ERROR ${error.errorCode} ${error.errorCodeName}",player,error)
                android.util.Log.e("MusePlayback",
                    "error=${error.errorCodeName} code=${error.errorCode} cause=${error.cause?.javaClass?.simpleName} position=${player.currentPosition}")
                val reclaimed=error.errorCode==PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
                if(reclaimed) {
                    staticArtworkFor=id
                    reclaimedCodec.set(audioDecoder.orEmpty())
                    PlaybackLog.record("RECLAIMED audio=$audioDecoder staticArtwork=true",player)
                }
                if(reclaimed && !player.playWhenReady) {
                    PlaybackLog.record("DEFER reclaimed while paused",player)
                    return
                }
                if(!retryOutput(error.errorCode,player.playWhenReady,retried)) return
                // The failed renderer is torn down after this callback. Don't
                // replace the queue or request play while the sink is closing.
                retried=true
                outputRetry=serviceScope.launch {
                    delay(if(reclaimed) 450L else 300L)
                    if(player.currentMediaItemIndex==index && player.currentMediaItem?.mediaId==id &&
                        player.playWhenReady && player.playbackState==Player.STATE_IDLE &&
                        player.playerError===error &&
                        player.playbackSuppressionReason==Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                        PlaybackLog.record("RETRY",player)
                        player.prepare()
                    }
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady:Boolean,reason:Int) {
                PlaybackLog.record("REQUEST reason=$reason",player)
                if(!playWhenReady) {
                    outputRetry?.cancel()
                    retried=false
                }
            }

            override fun onIsPlayingChanged(isPlaying:Boolean) {
                PlaybackLog.record("PLAYING",player)
                progressCheck?.cancel()
                if(!isPlaying) return
                // Check the engine clock, not the controller's estimated position.
                // A pause, buffering or audio focus suppression cancels this check.
                progressCheck=serviceScope.launch {
                    val index=player.currentMediaItemIndex
                    val id=player.currentMediaItem?.mediaId ?: return@launch
                    val start=player.currentPosition
                    fun sameTrack()=player.isPlaying && player.currentMediaItemIndex==index &&
                        player.currentMediaItem?.mediaId==id
                    repeat(4) {
                        delay(500)
                        if(!sameTrack()) return@launch
                        if(player.currentPosition!=start) {
                            retried=false
                            return@launch
                        }
                    }
                    PlaybackLog.record("STALL",player)
                    if(!player.isCurrentMediaItemSeekable || retried) {
                        player.pause()
                        return@launch
                    }
                    // Flush a stalled local audio sink once, without rebuilding the queue.
                    retried=true
                    android.util.Log.w("MusePlayback","Clock stalled after resume, refreshing audio at current position")
                    // stop() retains the playlist and position. Preparing again
                    // recreates the audio output even if a same-position seek is ignored.
                    player.stop()
                    if(player.playWhenReady) player.prepare()
                }
            }

            override fun onMediaItemTransition(item:MediaItem?,reason:Int) {
                outputRetry?.cancel()
                retried=false
                if(item?.mediaId!=staticArtworkFor) staticArtworkFor=null
                artworkJob?.cancel()
                val previous=lastCover
                if(item==null || item.mediaMetadata.artworkData!=null) return
                artworkJob=serviceScope.launch {
                    val bytes=withContext(artIO) {
                        try {
                            val cover=contentResolver.loadThumbnail(Uri.parse(item.mediaId),Size(384,384),null)
                            java.io.ByteArrayOutputStream().use { out ->
                                if(cover.compress(Bitmap.CompressFormat.JPEG,84,out)) out.toByteArray() else null
                            }
                        } catch(e:CancellationException) { throw e }
                        catch(_:Exception) { null }
                    } ?: return@launch
                    if(player.currentMediaItem!=item) return@launch
                    // Keep the bitmap payload on the current timeline entry only.
                    if(previous!=null) {
                        val old=(0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it)==previous }
                        if(old!=null && old!=player.currentMediaItemIndex) {
                            val clean=previous.mediaMetadata.buildUpon().setArtworkData(null,null).build()
                            player.replaceMediaItem(old,previous.buildUpon().setMediaMetadata(clean).build())
                        }
                    }
                    val metadata=item.mediaMetadata.buildUpon()
                        .setArtworkData(bytes,MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
                    val decorated=item.buildUpon().setMediaMetadata(metadata).build()
                    lastCover=decorated
                    player.replaceMediaItem(player.currentMediaItemIndex,decorated)
                }
            }
        })
        session = MediaSession.Builder(this, player).build()
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session
    override fun onDestroy() {
        staticArtworkFor=null
        serviceScope.cancel()
        session.player.release()
        session.release()
        super.onDestroy()
    }
}

private enum class SongOrder(val label:String) {
    NEW("Newest added"), OLD("Oldest added"), AZ("Title A–Z"), ZA("Title Z–A"),
    ARTIST("Artist A–Z"), ALBUM("Album A–Z"), LONG("Longest first"), SHORT("Shortest first");

    fun applyTo(tracks:List<Song>):List<Song> = when(this) {
        NEW -> tracks // MediaStore already returns DATE_ADDED descending.
        OLD -> tracks.reversed()
        AZ -> tracks.sortedBy { it.title.lowercase() }
        ZA -> tracks.sortedByDescending { it.title.lowercase() }
        ARTIST -> tracks.sortedWith(compareBy<Song> { it.artist.lowercase() }.thenBy { it.title.lowercase() })
        ALBUM -> tracks.sortedWith(compareBy<Song> { it.album.lowercase() }.thenBy { it.trackNumber }.thenBy { it.title.lowercase() })
        LONG -> tracks.sortedByDescending { it.duration }
        SHORT -> tracks.sortedBy { it.duration }
    }
}

@Composable private fun SongSortButton(order:SongOrder,choose:(SongOrder)->Unit) {
    var visible by remember { mutableStateOf(false) }
    Box {
        IconButton({visible=true},Modifier.background(surfaceTone(Color(0xff262626)),CircleShape)) {
            Icon(Icons.Rounded.Sort,"Sort songs")
        }
        DropdownMenu(expanded=visible,onDismissRequest={visible=false},shape=RoundedCornerShape(20.dp),
            containerColor=surfaceTone(Color(0xff262626))) {
            SongOrder.entries.forEach { item ->
                DropdownMenuItem(text={Text(item.label,color=textColor)},
                    trailingIcon={if(order==item) Icon(Icons.Rounded.Check,"Selected",tint=textColor)},
                    onClick={visible=false;choose(item)})
            }
        }
    }
}

data class Song(val uri: Uri, val title: String, val artist: String, val album: String, val duration:Long=0L, val albumId:Long=0L, val trackNumber:Int=0,val revisionKey:String="",val genre:String="") {
    fun item() = MediaItem.Builder().setMediaId(uri.toString()).setUri(uri)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist)
            .setAlbumTitle(album).build()).build()
}

private suspend fun Context.rescanMusicFolders():Boolean {
    // Ask MediaProvider to reconcile directories, including files missing from its index.
    val roots=linkedSetOf<java.io.File>()
    if(Build.VERSION.SDK_INT>=30) {
        getSystemService(android.os.storage.StorageManager::class.java)?.storageVolumes?.forEach {
            if(it.state==Environment.MEDIA_MOUNTED || it.state==Environment.MEDIA_MOUNTED_READ_ONLY)
                it.directory?.let(roots::add)
        }
    }
    roots.add(Environment.getExternalStorageDirectory())
    val folders=linkedSetOf<String>()
    for(root in roots) {
        for(name in listOf("Music","Download","Podcasts","Audiobooks","Recordings"))
            java.io.File(root,name).takeIf { it.isDirectory }?.let { folders.add(it.path) }
        root.listFiles()?.filter { it.isDirectory && !it.isHidden && it.name!="Android" &&
            !java.io.File(it,".nomedia").exists() && it.canonicalFile==it }?.forEach { folders.add(it.path) }
    }
    // Scoped storage can hide the directory listing even for known audio files.
    contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,arrayOf("_data"),"is_music != 0",null,null)?.use { rows ->
        while(rows.moveToNext()) {
            val path=rows.getString(0) ?: continue
            val root=roots.firstOrNull { path.startsWith(it.path+"/") } ?: continue
            val relative=path.removePrefix(root.path+"/")
            val top=relative.substringBefore('/')
            if(top=="Android" || top.startsWith(".")) continue
            folders.add(if('/' in relative) java.io.File(root,top).path else path)
        }
    }
    if(folders.isEmpty()) return true
    PlaybackLog.record("SCAN folders=${folders.size}")
    return withTimeoutOrNull(90000L) {
        val remaining=java.util.concurrent.atomic.AtomicInteger(folders.size)
        val done=CompletableDeferred<Unit>()
        android.media.MediaScannerConnection.scanFile(applicationContext,folders.toTypedArray(),null) { _,_ ->
            if(remaining.decrementAndGet()==0) done.complete(Unit)
        }
        done.await()
        true
    } ?: false
}

fun Context.scan() = buildList {
    val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val fields=arrayOf("_id","title","artist","album","duration","album_id","track","date_modified","_size","relative_path","_display_name")
    val projection=if(Build.VERSION.SDK_INT>=30) fields+"generation_modified" else fields
    fun read(columns:Array<String>)=contentResolver.query(base,columns,
        "is_music != 0 AND duration >= 30000", null, "date_added DESC, _id DESC") ?: error("MediaStore unavailable")
    val result=if(Build.VERSION.SDK_INT>=30) try { read(projection+"genre") } catch(_:IllegalArgumentException) { read(projection) } else read(projection)
    result.use {
        val genreColumn=it.getColumnIndex("genre")
        while (it.moveToNext()) add(Song(ContentUris.withAppendedId(base,it.getLong(0)),
            it.getString(1) ?: "Untitled",it.getString(2) ?: "Unknown",it.getString(3) ?: "",it.getLong(4),it.getLong(5),it.getInt(6),
            (7 until projection.size).joinToString("|") { col -> it.getString(col).orEmpty() },if(genreColumn>=0) it.getString(genreColumn).orEmpty() else ""))
    }
}

class Main : ComponentActivity() {
    private var controller by mutableStateOf<MediaController?>(null)
    private val future by lazy {
        MediaController.Builder(this, SessionToken(this, ComponentName(this, Playback::class.java))).buildAsync()
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Request a supported rate without forcing a resolution or overriding system policy.
        @Suppress("DEPRECATION")
        val screen=windowManager.defaultDisplay
        val current=screen.mode
        screen.supportedModes.filter {
            it.physicalWidth==current.physicalWidth && it.physicalHeight==current.physicalHeight &&
                it.refreshRate in 119f..121f
        }.firstOrNull()?.let { mode ->
            window.attributes=window.attributes.apply { preferredRefreshRate=mode.refreshRate }
        }
        PlaybackLog.install(this)
        enableEdgeToEdge(statusBarStyle=SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle=SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        future.addListener({ if(!isDestroyed && !future.isCancelled) controller = runCatching { future.get() }.getOrNull() }, mainExecutor)
        setContent {
            val preferences=remember { getSharedPreferences("muse",0) }
            var light by remember { mutableStateOf(preferences.getBoolean("lightTheme",false)) }
            SideEffect {
                androidx.core.view.WindowCompat.getInsetsController(window,window.decorView).apply {
                    isAppearanceLightStatusBars=light
                    isAppearanceLightNavigationBars=light
                }
            }
            val scheme=if(light) lightColorScheme(primary=Color(0xff913f33),surface=Color.White,background=Color(0xfff3f3f7))
                else darkColorScheme(primary = Color(0xffffc5b6))
            CompositionLocalProvider(LocalLight provides light) {
            MaterialTheme(colorScheme=scheme) {
                Surface(contentColor=textColor,modifier=Modifier.fillMaxSize(),color=surfaceTone(Color(0xff030713),Color(0xfff3f3f7))) {
                    val perm = if (Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_AUDIO"
                        else "android.permission.READ_EXTERNAL_STORAGE"
                    var allowed by remember { mutableStateOf(checkSelfPermission(perm)==0) }
                    val ask = rememberLauncherForActivityResult(RequestPermission()) { allowed = it }
                    var songs by remember { mutableStateOf<List<Song>?>(null) }
                    var refresh by remember { mutableIntStateOf(0) }
                    var scanning by remember { mutableStateOf(false) }
                    var scanFailed by remember { mutableStateOf(false) }
                    val changes=remember { kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED) }
                    DisposableEffect(allowed) {
                        val observer=object:android.database.ContentObserver(Handler(Looper.getMainLooper())) {
                            override fun onChange(selfChange:Boolean) { changes.trySend(Unit) }
                        }
                        if(allowed) contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,true,observer)
                        onDispose { contentResolver.unregisterContentObserver(observer) }
                    }
                    LaunchedEffect(allowed,refresh) {
                        if(!allowed) return@LaunchedEffect
                        suspend fun load(manual:Boolean) {
                            try {
                                scanFailed=false
                                if(manual) scanning=true
                                val (complete,updated)=withContext(Dispatchers.IO) {
                                    val done=!manual || rescanMusicFolders()
                                    done to scan()
                                }
                                if(updated.isEmpty() && songs?.isNotEmpty()==true) {
                                    controller?.pause()
                                    controller?.clearMediaItems()
                                }
                                songs=updated
                                if(manual) {
                                    val result=if(complete) "Scan finished" else "Scan still running"
                                    PlaybackLog.record("SCAN complete=$complete songs=${updated.size}")
                                    android.widget.Toast.makeText(this@Main,"$result · ${updated.size} songs",0).show()
                                }
                            } catch(e:CancellationException) { throw e }
                            catch(e:Exception) {
                                PlaybackLog.record("SCAN failed ${e.javaClass.simpleName}")
                                scanFailed=true
                                if(checkSelfPermission(perm)!=0) allowed=false
                                android.widget.Toast.makeText(this@Main,"Scan failed. Please retry.",0).show()
                            } finally { scanning=false }
                        }
                        load(refresh>0)
                        for(change in changes) {
                            delay(750)
                            changes.tryReceive()
                            load(false)
                        }
                    }
                    val deleteSong=rememberDeleteSong { changes.trySend(Unit) }
                    val list = songs
                    val player = controller
                    if (allowed && player!=null && !list.isNullOrEmpty())
                        Muse(player,list,this@Main.window,scanning,deleteSong,onLight={ value ->
                            light=value
                            preferences.edit().putBoolean("lightTheme",value).apply()
                        }) { if(!scanning) refresh++ }
                    else Column(Modifier.safeDrawingPadding().padding(30.dp),
                        Arrangement.Center,Alignment.CenterHorizontally) {
                        Text("Muse",fontSize=44.sp,fontWeight=FontWeight.Bold)
                        Spacer(Modifier.height(24.dp))
                        when {
                            !allowed -> Button({ask.launch(perm)}) { Text("Allow music access") }
                            scanning -> Text("Scanning folders…")
                            scanFailed || list?.isEmpty()==true -> Button({refresh++}) { Text("No music found · Scan again") }
                            else -> CircularProgressIndicator()
                        }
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

private val cache = object : android.util.LruCache<String,Bitmap>((Runtime.getRuntime().maxMemory()/8192L).coerceIn(12000L,32000L).toInt()) {
    override fun sizeOf(key:String,value:Bitmap) = value.byteCount/1024
}
// Shared per-key reads prevent the pager, palette and prefetch from decoding in parallel.
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private val artIO=Dispatchers.IO.limitedParallelism(2)
private val locks=Array(32) { kotlinx.coroutines.sync.Mutex() }
private suspend fun readArt(resolver:ContentResolver,song:Song,px:Int):Bitmap? {
    val key="$px:${song.uri}:${song.revisionKey}"
    cache.get(key)?.let { return it }
    val lock=locks[key.hashCode() and 31]
    lock.lock()
    try {
        cache.get(key)?.let { return it }
        return withContext(artIO) {
            val bitmap=try { resolver.loadThumbnail(song.uri, Size(px,px),null) }
                catch (_:java.io.IOException) { null }
                catch (_:SecurityException) { null }
                catch (e:CancellationException) { throw e }
                catch (_:RuntimeException) { null }
            bitmap?.also { it.prepareToDraw(); cache.put(key,it) }
        }
    } finally { lock.unlock() }
}

@Composable fun cover(song:Song,px:Int=1000): Bitmap? {
    val resolver=LocalContext.current.contentResolver
    val cacheKey="$px:${song.uri}:${song.revisionKey}"
    return key(cacheKey) {
        produceState(cache.get(cacheKey)) {
            if(value==null) value=readArt(resolver,song,px)
        }.value
    }
}

@Composable fun Art(song:Song,m:Modifier,large:Boolean=false) {
    val bitmap = cover(song,if(large) 1000 else 160) ?: if(large) cover(song,160) else null
    Box(m.background(Brush.linearGradient(listOf(Color(0xff7b505a),Color(0xff282339)))),Alignment.Center) {
        if (bitmap!=null) Image(bitmap.asImageBitmap(),song.album,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        else Icon(Icons.Rounded.MusicNote,null,Modifier.fillMaxSize(.32f),tint=Color.White)
    }
}

internal data class CoverTone(val accent:Color, val texture:Bitmap, val light:Boolean, val solid:Color?=null)
private val tones = android.util.LruCache<Bitmap,CoverTone>(24)

internal fun analyzeCover(source:Bitmap,cache:Boolean=true):CoverTone {
    if(cache) tones.get(source)?.let { return it }
    val n=40
    val readable=if(source.config==Bitmap.Config.HARDWARE)
        source.copy(Bitmap.Config.ARGB_8888,false) ?: source else source
    val src=Bitmap.createScaledBitmap(readable,n,n,true)
    var pixels=IntArray(n*n)
    src.getPixels(pixels,0,n,0,0,n,n)

    // Pool neighbouring hues across the red wraparound. Ignore tiny highlights.
    val nearWhite=isLightCover(pixels)
    val solid=if(cache) solidLightBackdrop(pixels,n)?.let { Color(it) } else null
    val light=solid!=null || nearWhite
    val votes=FloatArray(24)
    val bins=IntArray(pixels.size) { -1 }
    val hsv=FloatArray(3)
    var colorful=0
    for(i in pixels.indices) {
        val c=pixels[i]
        if((c ushr 24)<128) { pixels[i]=0xff202020.toInt(); continue }
        android.graphics.Color.colorToHSV(c,hsv)
        val chroma=hsv[1]*hsv[2]
        if(chroma<.075f) continue
        val bin=(hsv[0]/15f).toInt()%24
        bins[i]=bin
        votes[bin]+=1f+chroma*.45f
        colorful++
    }
    val best=votes.indices.maxBy { votes[it]+.65f*(votes[(it+23)%24]+votes[(it+1)%24]) }
    val neutral=colorful < pixels.size/(if(light) 60 else 12)
    var red=0; var green=0; var blue=0; var count=0
    for(i in pixels.indices) {
        val distance=kotlin.math.abs(bins[i]-best)
        if(!neutral && (bins[i]<0 || distance in 2..22)) continue
        val c=pixels[i]
        red+=c shr 16 and 255
        green+=c shr 8 and 255
        blue+=c and 255
        count++
    }
    count=count.coerceAtLeast(1)
    val accent=if(nearWhite) {
        val bright=pixels.filter { c ->
            val r=c shr 16 and 255
            val g=c shr 8 and 255
            val b=c and 255
            c ushr 24>=128 && 2126*r+7152*g+722*b>=2040000 && maxOf(r,g,b)-minOf(r,g,b)<=52
        }
        fun mean(shift:Int)=bright.sumOf { it shr shift and 255 }/bright.size
        Color(mean(16),mean(8),mean(0))
    } else Color(red/count,green/count,blue/count)
    if(!cache) return CoverTone(accent,src,light)
    repeat(6) { pass ->
        pixels=IntArray(n*n) { pos ->
            var r=0; var g=0; var b=0
            for (d in -3..3) {
                val x=(pos%n+if(pass%2==0) d else 0).coerceIn(0,n-1)
                val y=(pos/n+if(pass%2==1) d else 0).coerceIn(0,n-1)
                val c=pixels[y*n+x]
                r+=c shr 16 and 255;g+=c shr 8 and 255;b+=c and 255
            }
            android.graphics.Color.rgb(r/7,g/7,b/7)
        }
    }
    // Retain local shades, soften competing hues and compress bright regions.
    for(i in pixels.indices) {
        val local=Color(pixels[i])
        val blend=if(neutral) .14f else .24f
        val r=local.red*(1f-blend)+accent.red*blend
        val g=local.green*(1f-blend)+accent.green*blend
        val b=local.blue*(1f-blend)+accent.blue*blend
        val peak=maxOf(r,g,b)
        val gain=minOf(1.12f,.70f/maxOf(.01f,peak),.54f/maxOf(.01f,.213f*r+.715f*g+.072f*b))
        pixels[i]=android.graphics.Color.rgb((255*r*gain).toInt(),(255*g*gain).toInt(),(255*b*gain).toInt())
    }
    return CoverTone(accent,Bitmap.createBitmap(pixels,n,n,Bitmap.Config.ARGB_8888),light,solid)
        .also { if(cache) tones.put(source,it) }
}

@Composable private fun coverTone(song:Song):CoverTone? {
    val bitmap=cover(song,160) ?: return null
    return key(bitmap) {
        produceState(tones.get(bitmap)) {
            if(value==null) value=withContext(Dispatchers.Default) { try { analyzeCover(bitmap) } catch(_:RuntimeException) { null } }
        }.value
    }
}

private const val PaletteDuration=720
private data class PlayerColors(val accent:Color,val ink:Color,val shade:Color,val shadow:Float,
    val highlight:Color,val playFill:Color,val playInk:Color,val sideFill:Color,val sideInk:Color) {
    fun blend(to:PlayerColors,t:Float)=PlayerColors(lerp(accent,to.accent,t),lerp(ink,to.ink,t),
        lerp(shade,to.shade,t),shadow+(to.shadow-shadow)*t,lerp(highlight,to.highlight,t),
        lerp(playFill,to.playFill,t),lerp(playInk,to.playInk,t),lerp(sideFill,to.sideFill,t),lerp(sideInk,to.sideInk,t))
}
private fun playerColors(tone:CoverTone?):PlayerColors {
    val accent=tone?.accent ?: Color(0xff666666)
    val light=tone?.light==true
    val tint=lerp(accent,Color.White,.74f)
    val ink=if(light) Color(0xff101215) else Color.White
    return PlayerColors(accent,ink,tone?.solid ?: if(light) accent else Color.Black,if(light) 0f else .46f,
        if(light) lerp(accent,Color.Black,if(accent.luminance()>.42f) .64f else .25f) else tint,
        if(light) Color.Black else tint,if(light) Color.White else lerp(accent,Color.Black,.76f),
        Color.White.copy(if(light) .72f else .15f),if(light) ink else tint)
}
private data class Backdrop(val tone:CoverTone?,val live:State<IntArray?>)

@Composable private fun Glow(sourceTone:CoverTone?,live:State<IntArray?>?,opacity:()->Float) {
    val base=sourceTone?.texture
    val hue=sourceTone?.accent ?: Color.Gray
    val light=sourceTone?.light ?: false
    val texture=base
    val motion=rememberInfiniteTransition(label="Drift")
    val phase=motion.animateFloat(0f,6.283185f,infiniteRepeatable(tween(16500,easing=LinearEasing)),label="Blur")
    Box(Modifier.fillMaxSize().graphicsLayer { alpha=opacity() }.background(Color(0xff191919))) {
        val solid=sourceTone?.solid
        if(solid!=null) {
            val lower=solid
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                0f to solid, .56f to solid, 1f to lerp(lower,hue,.045f))))
        } else if(light) {
            val paper=sourceTone?.accent ?: hue
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(paper,lerp(paper,Color.White,.10f)))))
        } else {
        if(texture!=null) Image(texture.asImageBitmap(),null,Modifier.fillMaxSize().graphicsLayer {
            val angle=phase.value
            scaleX=1.48f;scaleY=1.46f
            translationX=size.width*.15f*kotlin.math.sin(angle)
            translationY=size.height*.16f*kotlin.math.cos(angle)
            rotationZ=5f*kotlin.math.sin(angle)
        },contentScale=ContentScale.FillBounds)
        Box(Modifier.fillMaxSize().background(hue.copy(.29f)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to Color.Black.copy(.40f),.26f to Color.Black.copy(.12f),
            .43f to Color.Black.copy(.50f),1f to Color.Black.copy(.75f))))
        }
        if(live!=null) AmbientLight(live,light)
    }
}

@Composable
private fun Modifier.playbackBounce(source: MutableInteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(
        targetValue=if(pressed) .945f else 1f,
        animationSpec=if(pressed) tween(75) else spring(dampingRatio=.62f,stiffness=520f),
        label="Playback press"
    )
    return graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

@Composable fun Action(icon:ImageVector,label:String,click:()->Unit) {
    IconButton(click) { Icon(icon,label) }
}
@Composable private fun Modifier.songScroll():Modifier {
    var width by remember { mutableIntStateOf(0) }
    var available by remember { mutableIntStateOf(0) }
    return onSizeChanged { available=it.width }
        .graphicsLayer { compositingStrategy=CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            if(width>available && size.width>0f) {
                val edge=(12.dp.toPx()/size.width).coerceAtMost(.25f)
                drawRect(Brush.horizontalGradient(0f to Color.Transparent,edge to Color.Black,
                    1f-edge to Color.Black,1f to Color.Transparent),blendMode=BlendMode.DstIn)
            }
        }.basicMarquee(iterations=Int.MAX_VALUE,velocity=24.dp)
        .onSizeChanged { width=it.width }
}

@Composable fun Info(song:Song,mod:Modifier,small:Boolean=false,collapse:Float=0f) {
    Column(mod) {
        val title=song.title.substringBefore(" (")
        Text(if(small) song.title else title,Modifier.songScroll(),fontSize=if(small) 15.sp else (28f-9f*collapse).sp,
            overflow=TextOverflow.Ellipsis,color=LocalContentColor.current,lineHeight=if(small) 19.sp else 30.sp,
            fontWeight=FontWeight.Bold,maxLines=1)
        if(!small && title!=song.title && collapse<1f) Text(song.title.substringAfter(" (").removeSuffix(")"),
            modifier=Modifier.height(22.dp*(1f-collapse)).alpha(1f-collapse).songScroll(),fontSize=19.sp,lineHeight=22.sp,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Bold)
        Text(song.artist,Modifier.songScroll(),color=LocalContentColor.current.copy(.81f),maxLines=1,overflow=TextOverflow.Ellipsis,
            fontSize=if(small) 13.sp else (16f-2f*collapse).sp,letterSpacing=(1.4f*collapse).sp)
    }
}
fun time(ms:Long) = "%d:%02d".format(ms/60000,ms/1000%60)

@Composable fun Timeline(p:Player,song:Song,playing:Boolean,tint:Color) {
    var dragging by remember(song) { mutableStateOf(false) }
    val amplitude=animateFloatAsState(if(playing && !dragging) 1f else 0f,tween(310),label="Squiggle")
    val phase=rememberInfiniteTransition(label="Progress").animateFloat(
        0f,6.283185f,infiniteRepeatable(tween(1350,easing=LinearEasing)),label="Wave")
    val wave=remember { Path() }
    var position by remember(song) { mutableLongStateOf(0) }
    var length by remember(song) { mutableLongStateOf(1) }
    LaunchedEffect(song) {
        while(true) {
            length=p.duration.coerceAtLeast(1)
            if(!dragging) position=p.currentPosition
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
                    dragging=true
                    try {
                        seek(first.position.x)
                        drag(first.id) { seek(it.position.x);it.consume() }
                        p.seekTo(position)
                    } finally { dragging=false }
                }
            }) {
                val x=3.dp.toPx()+fraction*(size.width-6.dp.toPx())
                val a=androidx.compose.ui.geometry.Offset(0f,center.y)
                val gap=7.dp.toPx()
                val end=x-gap
                val stroke=3.dp.toPx()
                if(x+gap<size.width) drawLine(tint.copy(.38f),a.copy(x=x+gap),
                    a.copy(x=size.width),stroke,StrokeCap.Round)
                if(end>0f) {
                    val period=24.dp.toPx()
                    val height=3.4f.dp.toPx()*amplitude.value
                    val shift=if(height>0f) phase.value else 0f
                    wave.reset()
                    wave.moveTo(0f,center.y)
                    var u=0f
                    while(u<end) {
                        u=minOf(end,u+1.dp.toPx())
                        val taper=(minOf(u,end-u)/gap).coerceIn(0f,1f)
                        wave.lineTo(u,center.y+height*taper*kotlin.math.sin(6.283185f*u/period-shift))
                    }
                    drawPath(wave,tint,style=androidx.compose.ui.graphics.drawscope.Stroke(
                        width=stroke,cap=StrokeCap.Round,join=StrokeJoin.Round))
                }
                drawLine(tint,a.copy(x=x,y=7.dp.toPx()),a.copy(x=x,y=size.height-7.dp.toPx()),3.dp.toPx(),StrokeCap.Round)
            }
        }
        Box(Modifier.fillMaxWidth().height(21.dp),contentAlignment=Alignment.Center) {
            Text(time(position),Modifier.align(Alignment.CenterStart),fontSize=12.sp)
            Text("-"+time((length-position).coerceAtLeast(0)),Modifier.align(Alignment.CenterEnd),fontSize=12.sp)
        }
    }
}

private suspend fun profilePhoto(context:Context, uri:Uri):Bitmap? = withContext(Dispatchers.IO) {
    try {
        val source=android.graphics.ImageDecoder.createSource(context.contentResolver,uri)
        android.graphics.ImageDecoder.decodeBitmap(source) { decoder,info,_ ->
            val edge=maxOf(info.size.width,info.size.height)
            decoder.setTargetSampleSize((edge/256).coerceAtLeast(1))
            decoder.allocator=android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } catch(e:CancellationException) { throw e }
      catch(_:Exception) { null }
}

@Composable private fun HomeProfile(prefs:android.content.SharedPreferences) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val file=remember { java.io.File(context.filesDir,"avatar.jpg") }
    var name by remember { mutableStateOf(prefs.getString("homeName","").orEmpty()) }
    var edit by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(file) {
        val cached=withContext(Dispatchers.IO) { if(file.exists()) android.graphics.BitmapFactory.decodeFile(file.path) else null }
        if(!busy && photo==null) photo=cached
    }
    val picker=rememberLauncherForActivityResult(GetContent()) { uri ->
        if(uri!=null) scope.launch {
            busy=true
            val image=profilePhoto(context,uri)
            val saved=image!=null && withContext(Dispatchers.IO) {
                val tmp=java.io.File(context.filesDir,"avatar.tmp")
                try {
                    tmp.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG,90,it) } && tmp.renameTo(file)
                } catch(_:java.io.IOException) { false }
                finally { tmp.delete() }
            }
            if(saved) photo=image
            failed=!saved
            busy=false
        }
    }
    Row(Modifier.clickable { edit=true },verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(46.dp).clip(CircleShape).background(surfaceTone(Color(0xff353740),Color(0xffdedee7))),Alignment.Center) {
            val avatar=photo
            if(avatar!=null) Image(avatar.asImageBitmap(),"Edit profile",Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
            else if(name.isBlank()) Icon(Icons.Rounded.Person,"Set up profile")
            else Text(name.take(1).uppercase(),fontWeight=FontWeight.Bold)
        }
        Column(Modifier.padding(start=12.dp)) {
            val hour=java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val greeting=when(hour) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" }
            Text(greeting+if(name.isBlank()) "" else ",",fontSize=19.sp,lineHeight=23.sp,fontWeight=FontWeight.Bold)
            if(name.isNotBlank()) Text(name,fontSize=19.sp,lineHeight=23.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
    if(edit) {
        var input by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(name) }
        AlertDialog(onDismissRequest={if(!busy) edit=false},title={Text("Profile")},
            text={Column {
                OutlinedTextField(input,{input=it.take(30)},label={Text("Display name")},singleLine=true)
                TextButton(enabled=!busy,onClick={picker.launch("image/*")}) {
                    Text(if(busy) "Loading…" else if(photo==null) "Choose photo" else "Change photo")
                }
                if(photo!=null) TextButton(enabled=!busy,onClick={
                    scope.launch {
                        busy=true
                        failed=!withContext(Dispatchers.IO) { file.delete() || !file.exists() }
                        if(!failed) photo=null
                        busy=false
                    }
                }) { Text("Remove photo") }
                if(failed) Text("Couldn’t update your photo. Try again.")
                else Text("Photo changes are saved immediately on this device.",fontSize=12.sp)
            }},
            confirmButton={TextButton(enabled=!busy,onClick={
                name=input.trim()
                prefs.edit().putString("homeName",name).apply()
                edit=false
            }) { Text("Save") }})
    }
}


@Composable private fun HomeHeading(label:String,all:()->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp).padding(top=16.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f,fill=false),fontSize=18.sp,lineHeight=22.sp,fontWeight=FontWeight.SemiBold)
        IconButton(onClick=all) { Icon(Icons.Rounded.ChevronRight,"See All",tint=secondaryText) }
    }
}

@Composable private fun HomeHero(track:Song,hasHistory:Boolean,motion:@Composable ()->Unit,resume:()->Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal=16.dp)) {
        Text(if(hasHistory) "Recently Played" else "From Your Library",Modifier.padding(vertical=10.dp),
            fontSize=19.sp,fontWeight=FontWeight.SemiBold)
        Box(Modifier.fillMaxWidth().heightIn(min=152.dp,max=260.dp).aspectRatio(1.65f)
            .clip(RoundedCornerShape(16.dp)).clickable(onClick=resume)) {
            Art(track,Modifier.matchParentSize(),true)
            Box(Modifier.matchParentSize(),contentAlignment=Alignment.Center) { motion() }
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(.88f)))))
            Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(14.dp),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end=8.dp)) {
                    Text(track.artist,fontSize=13.sp,color=Color.LightGray,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(track.title,fontWeight=FontWeight.Bold,fontSize=18.sp,lineHeight=22.sp,color=Color.White,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                Row(Modifier.background(Color.White,CircleShape).padding(horizontal=11.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically) {
                    Icon(Icons.Rounded.PlayArrow,null,Modifier.size(17.dp),tint=Color.Black)
                    Text(if(hasHistory) "Resume" else "Play",fontSize=12.sp,color=Color.Black,fontWeight=FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable private fun HomeGrid(tracks:List<Song>,play:(Song)->Unit) {
    val cards=remember(tracks) { tracks.take(20) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val side=(maxWidth*.405f).coerceIn(132.dp,210.dp)
        LazyRow(contentPadding=PaddingValues(horizontal=16.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            items(cards,key={it.uri.toString()}) { track ->
                Box(Modifier.size(side).clip(RoundedCornerShape(14.dp)).clickable { play(track) }) {
                    val bitmap=cover(track,420)
                    if(bitmap!=null) Image(bitmap.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                    else Box(Modifier.fillMaxSize().background(Color(0xff242429)),Alignment.Center) {
                        Icon(Icons.Rounded.MusicNote,null,tint=Color.Gray)
                    }
                    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent,
                        Color.Transparent,Color.Black.copy(.88f)))).padding(11.dp),Arrangement.Bottom) {
                        Text(track.title,fontWeight=FontWeight.SemiBold,fontSize=14.sp,lineHeight=19.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=Color.White)
                        Text(track.artist,fontSize=12.sp,lineHeight=16.sp,color=Color.LightGray,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalAnimationApi::class)
@Composable fun Muse(p:MediaController,library:List<Song>,window:android.view.Window,scanning:Boolean,deleteSong:(Song)->Unit,onLight:(Boolean)->Unit,scan:()->Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("muse",0) }
    var prefetch by remember { mutableStateOf(prefs.getBoolean("artistPrefetch",true)) }
    val artistProgress=PrefetchArtists(library,prefetch)
    var queue by remember { mutableStateOf(library) }
    var index by remember { mutableIntStateOf(0) }
    var playing by remember(p) { mutableStateOf(p.isPlaying) }
    var showPause by remember(p) { mutableStateOf(p.wantsPlayback()) }
    val taps=remember(p) { PlaybackTaps() }
    var pendingTap by remember(p) { mutableStateOf<Job?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    val searchState=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var searchDetail by remember { mutableIntStateOf(0) }
    var showLog by remember { mutableStateOf(false) }
    if(showLog) PlaybackLogDialog { showLog=false }
    val lyricSettings = remember(prefs) { LyricSettings(prefs) }
    var editingLyrics by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val view = LocalView.current
    // Reapply on focus return from dialogs, the picker or the launcher.
    // Keep refresh-rate changes independent of transient focus changes.
    val focused=androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(window,view,expanded,focused) {
        if(focused) {
            val controller=androidx.core.view.WindowCompat.getInsetsController(window,view)
            val status=androidx.core.view.WindowInsetsCompat.Type.statusBars()
            if(expanded) controller.hide(status) else controller.show(status)
        }
    }
    DisposableEffect(window,view,expanded) {
        val bars = androidx.core.view.WindowCompat.getInsetsController(window,view)
        val status = androidx.core.view.WindowInsetsCompat.Type.statusBars()
        val previous = bars.systemBarsBehavior
        val originalRate=window.attributes.preferredRefreshRate
        val display=view.display
        val rate=display?.supportedModes?.filter {
            it.physicalWidth==display.mode.physicalWidth && it.physicalHeight==display.mode.physicalHeight &&
                it.refreshRate in 119f..121f
        }?.maxOfOrNull { it.refreshRate }
        if (expanded) {
            if(rate!=null) window.attributes=window.attributes.apply { preferredRefreshRate=rate }
            bars.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        onDispose {
            if (expanded) {
                if(rate!=null) window.attributes=window.attributes.apply { preferredRefreshRate=originalRate }
                bars.show(status)
                bars.systemBarsBehavior = previous
            }
        }
    }
    var up by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(prefs.getBoolean("full",true)) }
    var revision by remember { mutableIntStateOf(0) }
    var repeat by remember { mutableIntStateOf(p.repeatMode) }
    val pager = rememberPagerState { queue.size }
    val scope = rememberCoroutineScope()
    val song = queue[index.coerceIn(queue.indices)]
    val id = song.uri.toString()
    var lyricsVisible by remember { mutableStateOf(false) }
    LaunchedEffect(expanded,up) { if (!expanded || up) { lyricsVisible=false; editingLyrics=false } }
    val favorite = remember(id,revision) { prefs.getBoolean(id,false) }
    val video = remember(id,revision) { prefs.getString("clip$id",null) }
    var online by remember { mutableStateOf(prefs.getBoolean("onlineArt",true)) }
    var consent by remember { mutableStateOf(false) }
    if(consent) AlertDialog(onDismissRequest={consent=false},
        title={Text("Online animated artwork")},
        text={Text("When you open Immersive, Muse sends the artist, album and song title to artwork.m8tec.top and Apple to find animated artwork. Videos use internet data. Your audio files stay on this device.")},
        confirmButton={TextButton({
            online=true
            prefs.edit().putBoolean("onlineArt",true).apply()
            consent=false
        }) { Text("Enable") }},
        dismissButton={TextButton({consent=false}) { Text("Cancel") }})
    var target by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if(uri!=null) runCatching {
            context.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
            prefs.edit().putString("clip$target",uri.toString()).apply()
            revision++
        }.onFailure { android.widget.Toast.makeText(context,"Couldn’t open video",0).show() }
    }
    fun star() { prefs.edit().putBoolean(id,!favorite).apply(); revision++ }
    var skipJob by remember(p) { mutableStateOf<Job?>(null) }
    var skipIndex by remember(p) { mutableIntStateOf(-1) }
    var lastSkip by remember(p) { mutableLongStateOf(-500L) }
    fun cancelSkip() {
        skipJob?.cancel()
        skipIndex=-1
    }
    fun toggle() {
        cancelSkip()
        if(!p.isConnected || p.mediaItemCount==0) return
        // Toggle the current controller request, never the last rendered icon.
        val wait=taps.tap(SystemClock.uptimeMillis(),p.wantsPlayback() && p.playbackSuppressionReason==Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        PlaybackLog.record("TAP play=${taps.target}",p)
        showPause=taps.target
        if(pendingTap?.isActive==true) return
        pendingTap=scope.launch(start=CoroutineStart.UNDISPATCHED) {
            if(wait>0L) delay(wait)
            if(!taps.pending || !p.isConnected || p.mediaItemCount==0) {
                taps.reset()
                showPause=p.isConnected && p.wantsPlayback()
                return@launch
            }
            val target=taps.consume(SystemClock.uptimeMillis())
            // A queued tap can race the acknowledgement of the previous command.
            // Deliver the final request even when the controller still reports it.
            when(playbackAction(p.playbackState,p.playWhenReady,target)) {
                PlaybackAction.PREPARE -> { p.prepare(); p.play() }
                PlaybackAction.RESTART -> { p.seekToDefaultPosition(); p.play() }
                PlaybackAction.PLAY -> p.play()
                PlaybackAction.PAUSE -> p.pause()
                PlaybackAction.NONE -> if(target) p.play() else p.pause()
            }
            showPause=p.wantsPlayback() && p.playbackSuppressionReason==Player.PLAYBACK_SUPPRESSION_REASON_NONE
        }
    }
    fun select(i:Int) {
        if(i in queue.indices && i<p.mediaItemCount && p.isConnected) {
            cancelSkip()
            pendingTap?.cancel()
            taps.reset()
            p.seekToDefaultPosition(i)
            if(p.playbackState==Player.STATE_IDLE || p.playbackState==Player.STATE_ENDED) p.prepare()
            p.play()
        }
    }
    fun move(step:Int) {
        PlaybackLog.record("SKIP step=$step",p)
        val dest=skipTarget(if(skipIndex>=0) skipIndex else p.currentMediaItemIndex,
            step,queue.size,repeat==Player.REPEAT_MODE_ALL)
        if(!p.isConnected || dest>=p.mediaItemCount) return
        if(dest<0 && (step>=0 || skipIndex>=0)) return
        val targetIndex=dest.coerceAtLeast(0)
        pendingTap?.cancel()
        taps.reset()
        skipJob?.cancel()
        val now=SystemClock.uptimeMillis()
        val fast=now-lastSkip<140L
        lastSkip=now
        if(!fast) {
            if(dest<0) p.seekTo(0) else select(targetIndex)
        } else {
            skipIndex=targetIndex
            skipJob=scope.launch {
                delay(105)
                skipIndex=-1
                skipJob=null
                if(dest<0) { if(p.isConnected) p.seekTo(0) } else select(targetIndex)
            }
        }
    }
    DisposableEffect(p) {
        val map = library.associateBy { it.uri.toString() }
        val existing = (0 until p.mediaItemCount).mapNotNull { map[p.getMediaItemAt(it).mediaId] }
        if(existing.isNotEmpty() && existing.size==p.mediaItemCount) queue=existing
        else p.setMediaItems(queue.map { it.item() },0,0L)
        var errorNotice:Job?=null
        val listener = object:Player.Listener {
            override fun onEvents(player:Player,events:Player.Events) {
                if(!taps.pending && (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) ||
                    events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
                    events.contains(Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED))) {
                    showPause=p.wantsPlayback() && p.playbackSuppressionReason==Player.PLAYBACK_SUPPRESSION_REASON_NONE
                }
            }
            override fun onIsPlayingChanged(isPlaying:Boolean) { playing=isPlaying }
            override fun onPlaybackStateChanged(state:Int) {
                if(state==Player.STATE_ENDED && p.playWhenReady && p.hasNextMediaItem() &&
                    p.repeatMode==Player.REPEAT_MODE_OFF) {
                    p.seekToNextMediaItem()
                    p.prepare()
                    p.play()
                }
            }
            override fun onMediaItemTransition(item:MediaItem?,reason:Int) {
                // Explicit track changes already cancel taps. Preserve the user's
                // intent across automatic transitions and repeat callbacks.
                if(reason==Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                    pendingTap?.cancel()
                    taps.reset()
                }
                index=p.currentMediaItemIndex.coerceIn(queue.indices)
            }
            override fun onPlayerError(error:PlaybackException) {
                val pausing=taps.pending && !taps.target
                pendingTap?.cancel()
                taps.reset()
                showPause=false
                errorNotice?.cancel()
                if(error.errorCode==PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED &&
                    !p.playWhenReady && !pausing) return
                if(error.errorCode==PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND && !p.playWhenReady && !pausing)
                    return
                if(pausing) {
                    p.pause()
                    return
                }
                val failedIndex=p.currentMediaItemIndex
                val failedId=p.currentMediaItem?.mediaId
                errorNotice=scope.launch {
                    if(retryOutput(error.errorCode,true,false)) delay(850)
                    if(!p.isConnected || p.currentMediaItemIndex!=failedIndex ||
                        p.currentMediaItem?.mediaId!=failedId || p.playerError==null) return@launch
                    if(error.errorCode==PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED &&
                        !p.playWhenReady) return@launch
                    val name=error.errorCodeName.removePrefix("ERROR_CODE_").replace('_',' ')
                    val notice=if(error.errorCode==PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
                        "Song unavailable (2005). Check storage or use Scan again."
                        else "Playback error ${error.errorCode} · $name"
                    android.widget.Toast.makeText(context,notice,
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
        index=p.currentMediaItemIndex.coerceIn(queue.indices)
        p.addListener(listener)
        onDispose { errorNotice?.cancel(); cancelSkip(); pendingTap?.cancel(); p.removeListener(listener) }
    }
    var previousLibrary by remember(p) { mutableStateOf(library) }
    LaunchedEffect(p,library) {
        if(previousLibrary==library || !p.isConnected) return@LaunchedEffect
        val before=previousLibrary
        previousLibrary=library
        val fresh=library.associateBy { it.uri }
        val old=queue
        val current=p.currentMediaItemIndex.coerceIn(old.indices)
        val active=old[current]
        val order=SongOrder.entries.firstOrNull { it.name==prefs.getString("songOrder","AZ") } ?: SongOrder.AZ
        val updated=when {
            old==before -> library
            old.size==before.size && old==order.applyTo(before) -> order.applyTo(library)
            else -> old.mapNotNull { fresh[it.uri] }.ifEmpty { library }
        }
        if(updated==old) return@LaunchedEffect
        cancelSkip()
        val occurrence=old.take(current).count { it.uri==active.uri }
        val next=updated.indices.filter { updated[it].uri==active.uri }.getOrNull(occurrence)
        val dest=next ?: current.coerceIn(updated.indices)
        val keep=next!=null && updated[dest]==active && p.currentMediaItem?.mediaId==active.uri.toString()
        if(next==null) {
            pendingTap?.cancel()
            taps.reset()
            p.pause()
        }
        queue=updated
        index=dest
        if(keep) {
            // Retain the playing item and its decoder while changing neighbouring tracks.
            p.replaceMediaItems(current+1,p.mediaItemCount,updated.drop(dest+1).map { it.item() })
            p.replaceMediaItems(0,current,updated.take(dest).map { it.item() })
        } else {
            val position=if(next==null) 0L else p.currentPosition.coerceIn(0L,(updated[dest].duration-1).coerceAtLeast(0))
            val prepared=p.playbackState!=Player.STATE_IDLE
            p.setMediaItems(updated.map { it.item() },dest,position)
            if(prepared && next!=null) p.prepare()
        }
    }
    // Playback drives button skips immediately. Only an actual drag can seek from the pager.
    var userPaging by remember { mutableStateOf(false) }
    LaunchedEffect(pager) {
        pager.interactionSource.interactions.collect { event ->
            if(event is androidx.compose.foundation.interaction.DragInteraction.Start) userPaging=true
        }
    }
    LaunchedEffect(userPaging) {
        if(userPaging) {
            snapshotFlow { pager.isScrollInProgress }.first { !it }
            val dest=pager.settledPage
            userPaging=false
            if(expanded && dest!=index) select(dest)
        }
    }
    LaunchedEffect(index,expanded,userPaging) {
        if(!userPaging) {
            if(expanded && kotlin.math.abs(pager.currentPage-index)==1)
                pager.animateScrollToPage(index,animationSpec=tween(160))
            else pager.scrollToPage(index)
        }
    }
    LaunchedEffect(index,queue) {
        for(offset in listOf(0,-1,1,2,3,4)) {
            val track=queue.getOrNull(index+offset) ?: continue
            readArt(context.contentResolver,track,160)
            if(offset<=1) readArt(context.contentResolver,track,1000)
        }
    }

    BackHandler(options || up || expanded || (page==4 && query.isNotEmpty())) {
        when { options->options=false;editingLyrics->editingLyrics=false;up->up=false;lyricsVisible->lyricsVisible=false;expanded->expanded=false;else->query="" }
    }
    val playIcon = if(showPause) Icons.Rounded.Pause else Icons.Rounded.PlayArrow
    val movingTone=remember(id,video,online,full) { mutableStateOf<IntArray?>(null) }
    // Keep the complete outgoing palette until the next cover has actually resolved.
    val backdrop by produceState(Backdrop(null,movingTone),id,song.revisionKey,movingTone) {
        val bitmap=readArt(context.contentResolver,song,160)
        val next=bitmap?.let { image ->
            tones.get(image) ?: withContext(Dispatchers.Default) {
                try { analyzeCover(image) } catch(_:RuntimeException) { null }
            }
        }
        value=Backdrop(next,movingTone)
    }
    val staticTone=backdrop.tone
    val paletteTarget=remember(staticTone) { playerColors(staticTone) }
    var colors by remember { mutableStateOf(paletteTarget) }
    var currentFrame by remember { mutableStateOf(backdrop) }
    var outgoing by remember { mutableStateOf<Backdrop?>(null) }
    var mix by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(backdrop) {
        val start=colors
        val scale=coroutineContext[androidx.compose.ui.MotionDurationScale]?.scaleFactor ?: 1f
        val previous=if(mix<.5f) outgoing ?: currentFrame else currentFrame
        currentFrame=backdrop
        if(scale<=0f || !expanded || previous.tone==staticTone && start==paletteTarget) {
            colors=paletteTarget
            outgoing=null
            mix=1f
            return@LaunchedEffect
        }
        outgoing=previous
        mix=0f
        var elapsed=0f
        var last=withFrameNanos { it }
        // Decoder startup can consume a large part of a wall-clock tween.
        // Advance both layers and controls on the same bounded frame clock.
        while(elapsed<PaletteDuration) {
            val now=withFrameNanos { it }
            elapsed+=((now-last)/1_000_000f/scale).coerceIn(0f,48f)
            last=now
            mix=FastOutSlowInEasing.transform((elapsed/PaletteDuration).coerceAtMost(1f))
            colors=start.blend(paletteTarget,mix)
        }
        colors=paletteTarget
        outgoing=null
    }
    val (accent,ink,shade,topShade,highlight,playFill,playInk,sideFill,sideInk)=colors
    val tint=lerp(accent,Color.White,.74f)
    val dark=lerp(accent,Color.Black,.76f)
    var homeFilter by remember(page) { mutableIntStateOf(0) }
    var counted by remember { mutableStateOf(prefs.getString("lastCounted","").orEmpty()) }
    var history by remember { mutableStateOf(prefs.getString("recent","").orEmpty().split("|")) }
    LaunchedEffect(id,playing) {
        if(playing) {
            delay(400)
            if(counted!=id) {
                counted=id
                prefs.edit().putString("lastCounted",id).putInt("plays:$id",prefs.getInt("plays:$id",0)+1).apply()
            }
            history=(listOf(id)+history.filter { it!=id && it.isNotEmpty() }).take(14)
            prefs.edit().putString("recent",history.joinToString("|")).apply()
        }
    }
    LaunchedEffect(library) {
        val valid=library.mapTo(hashSetOf()) { it.uri.toString() }
        history=history.filter { it in valid }
    }
    val recent=remember(library,history) {
        val songs=library.associateBy { it.uri.toString() }
        history.mapNotNull { songs[it] }
    }
    val open=rememberPanel(expanded)
    val sheet=rememberPanel(up && expanded)
    // Only repair a stranded page after the existing swipe/skip animation has stopped.
    LaunchedEffect(pager,index,expanded) {
        if(!expanded) return@LaunchedEffect
        fun stranded() = open.value==1f && !userPaging && !pager.isScrollInProgress &&
            index in queue.indices && (pager.currentPage!=index || kotlin.math.abs(pager.currentPageOffsetFraction)>.001f)
        snapshotFlow { stranded() }.collectLatest { needsRepair ->
            if(needsRepair) {
                withFrameNanos { }
                withFrameNanos { }
                if(stranded()) pager.requestScrollToPage(index,0f)
            }
        }
    }
    val tabs=remember { listOf("Home","Songs","Albums","Artists","Search") }
    val icons=remember { listOf(Icons.Rounded.Home,Icons.Rounded.MusicNote,Icons.Rounded.Album,
        Icons.Rounded.Person,Icons.Rounded.Search) }
    val lists=remember { context.getSharedPreferences("songPlaylists",0) }
    var artistKey by remember { mutableStateOf<String?>(null) }
    val artistScroll=rememberLazyListState()

    var albumKey by remember { mutableStateOf<String?>(null) }
    var albumOrder by remember { mutableStateOf(AlbumOrder.AZ) }
    var albumGrid by remember { mutableStateOf(true) }
    val albumScroll=androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val albumListScroll=rememberLazyListState()
    val albums by produceState<List<AlbumCollection>>(emptyList(),library,albumOrder,page==2) {
        if(page==2) value=withContext(Dispatchers.Default) { collectAlbums(library,albumOrder) }
    }
    val openAlbum=remember(albums,albumKey) { albums.firstOrNull { it.key==albumKey } }
    fun showAlbum(track:Song) {
        albumKey=albumIdentity(track)
        query=""
        page=2
    }
    fun exitDetail(tab:Int) {
        if(tab==2) albumKey=null else artistKey=null
        if(searchDetail==tab) { searchDetail=0; page=4 }
    }
    BackHandler(((page==2 && albumKey!=null) || (page==3 && artistKey!=null)) && !expanded && !options) { exitDetail(page) }
    var selected by remember { mutableStateOf<Song?>(null) }
    var showLists by remember { mutableStateOf(false) }
    var filter by remember(page) { mutableStateOf<SongFilter?>(null) }
    fun leaveSongs() { if(filter!=null) filter=null else page=0 }
    BackHandler(page==1 && !expanded && !options) { leaveSongs() }
    var collection by remember(page) { mutableIntStateOf(0) }
    BackHandler(page==0 && collection!=0 && !expanded && !options) { collection=0 }
    var songOrder by remember {
        mutableStateOf(SongOrder.entries.firstOrNull { it.name==prefs.getString("songOrder","AZ") } ?: SongOrder.AZ)
    }
    val results by produceState<List<Song>>(library,page,library,revision,collection,recent,filter,songOrder,homeFilter) {
        val order=songOrder
        val currentFilter=filter
        val tab=page
        val selection=homeFilter
        val section=collection
        value=withContext(Dispatchers.Default) {
            when(tab) {
                0 -> if(section==1) library
                else if(section==0 && selection==1) library.filter { prefs.getBoolean(it.uri.toString(),false) }
                else if(section==0 && selection==2) recent
                else if(section==0 && selection==3) library.mapNotNull {
                    val plays=prefs.getInt("plays:${it.uri}",0)
                    if(plays>0) it to plays else null
                }.sortedByDescending { it.second }.map { it.first }
                else {
                    val artists=recent.mapTo(hashSetOf()) { it.artist }
                    val favorites=ArrayList<Song>()
                    val similar=ArrayList<Song>()
                    val rest=ArrayList<Song>()
                    library.forEach {
                        when {
                            prefs.getBoolean(it.uri.toString(),false) -> favorites.add(it)
                            it.artist in artists -> similar.add(it)
                            else -> rest.add(it)
                        }
                    }
                    favorites.addAll(similar)
                    favorites.addAll(rest)
                    favorites
                }
                1 -> if(currentFilter==null) order.applyTo(library) else filterTracks(library,currentFilter,lists)
                2 -> emptyList()
                3 -> emptyList()
                else -> emptyList()
            }
        }
    }
    val shown=results
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height=maxHeight
        val width=maxWidth
        val h=constraints.maxHeight.toFloat()
        val top=WindowInsets.statusBarsIgnoringVisibility.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding()
        val bottom=WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
        val closed by remember { derivedStateOf { open.value<=0f } }
        val opened by remember { derivedStateOf { open.value>=1f } }
        val navVisible by remember { derivedStateOf { open.value<.24f } }
        val q by remember { derivedStateOf { sheet.value*open.value } }
        // Keep a single pager/decoder alive during a reversed drag, but free it
        // once the player has actually stayed minimized.
        var warm by remember(id) { mutableStateOf(false) }
        LaunchedEffect(closed,opened,id) {
            if(opened) warm=true else if(closed) { delay(950); warm=false }
        }
        val navBottom=bottom+12.dp
        val navHeight=60.dp
        val playerGap=4.dp
        val miniY=height-navBottom-navHeight-playerGap-64.dp
        // Both the moving cover and its touch target finish on the tab row center.
        val dockTravel=32.dp+playerGap+navHeight/2
        val listBottom=height-miniY+16.dp
        fun startTrack(i:Int,tracks:List<Song> = shown) {
            if(i !in tracks.indices || !p.isConnected) return
            pendingTap?.cancel()
            taps.reset()
            cancelSkip()
            if(queue!=tracks || p.mediaItemCount!=tracks.size || p.getMediaItemAt(i).mediaId!=tracks[i].uri.toString() || p.playbackState==Player.STATE_IDLE) {
                queue=tracks
                index=i
                p.setMediaItems(tracks.map { it.item() },i,0L)
                p.prepare()
                p.play()
            } else select(i)
            expanded=true
        }
        val threshold=with(LocalDensity.current){ 14.dp.toPx() }
        val compact=remember(page,collection,filter,albumKey,artistKey,songOrder,homeFilter,albumGrid,threshold) { mutableStateOf(false) }
        val observer=remember(compact) {
            object:NestedScrollConnection {
                var distance=0f
                override fun onPostScroll(consumed:Offset,available:Offset,source:NestedScrollSource):Offset {
                    val dy=consumed.y
                    if(distance*dy<0f) distance=0f
                    distance=(distance+dy).coerceIn(-threshold,threshold)
                    if(distance<=-threshold) compact.value=true
                    if(distance>=threshold || available.y>0f) compact.value=false
                    return Offset.Zero
                }
            }
        }
        LaunchedEffect(expanded) { if(expanded) compact.value=false }
        val motion=spring<Float>(dampingRatio=1f,stiffness=450f,visibilityThreshold=.001f)
        val fold=animateFloatAsState(if(compact.value) 1f else 0f,motion,label="Dock")
        val songsState=remember(compact) { androidx.compose.foundation.lazy.LazyListState() }
        val scrolled by remember(songsState) { derivedStateOf {
            songsState.firstVisibleItemIndex>0 || songsState.firstVisibleItemScrollOffset>threshold*4
        } }
        val floatingTab=page!=1 && page!=4 && !(page==2 && albumKey!=null) && !(page==3 && artistKey!=null)
        val heading=animateFloatAsState(if((page==1 && scrolled) || (floatingTab && compact.value)) 1f else 0f,motion,label="Floating heading")
        val dockWidth=(width*.82f).coerceIn(minOf(width,300.dp),460.dp)
        // Five 48 dp targets, 12 dp inner padding and 68 dp for the artwork slot.
        val compactWidth=(width*.845f).coerceIn(minOf(width,320.dp),400.dp)
        val coverX=(width+compactWidth)/2-54.dp
        @Composable fun Header(albumPage:Boolean) {
            val controls=surfaceTone(Color(0xff262626))
            if(page!=3 || artistKey==null) Row(Modifier.graphicsLayer { translationY=-10.dp.toPx()*heading.value }.padding(horizontal=16.dp,vertical=if(albumPage) 3.dp else 16.dp),verticalAlignment=Alignment.CenterVertically) {
                val floatingButton=Modifier.size(48.dp).drawBehind {
                    drawCircle(controls,radius=size.minDimension/2f,alpha=heading.value)
                }
                if(page==1) {
                    val chip=surfaceTone(Color(0xff262626))
                    Row(Modifier.clip(CircleShape).background(chip),verticalAlignment=Alignment.CenterVertically) {
                    IconButton(onClick={leaveSongs()},modifier=Modifier.size(44.dp).background(surfaceTone(Color(0xff262626)),CircleShape)) {
                        Icon(Icons.Rounded.ArrowBack,"Back")
                    }
                    Text("Songs",Modifier.clipToBounds().layout { m,c ->
                        val label=m.measure(c)
                        layout((label.width*heading.value).toInt(),label.height) { label.placeRelative(0,0) }
                    }.padding(end=14.dp),maxLines=1,fontSize=15.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    Row(Modifier.drawBehind {
                        drawRoundRect(controls,cornerRadius=androidx.compose.ui.geometry.CornerRadius(size.height/2f),alpha=heading.value)
                    }) {
                    if(filter==null) SongSortButton(songOrder) { next ->
                        if(next!=songOrder) {
                            songOrder=next
                            prefs.edit().putString("songOrder",next.name).apply()
                        }
                    }
                    Action(Icons.Rounded.QueueMusic,"Playlists") { showLists=true }
                    }
                } else if(page==0) {
                    if(collection==0) Box(Modifier.weight(1f)) {
                        Box(Modifier.floatingChip(controls,heading)) { HomeProfile(prefs) }
                    }
                    else {
                        Row(Modifier.floatingChip(controls,heading),verticalAlignment=Alignment.CenterVertically) {
                        Action(Icons.Rounded.ArrowBack,"Back") { collection=0 }
                        Text(if(collection==1) "Recently Added" else "Recommendations",Modifier.padding(end=12.dp),fontWeight=FontWeight.Bold,maxLines=1)
                        }
                        Spacer(Modifier.weight(1f))
                    }
                    Box(floatingButton) { Action(Icons.Rounded.Search,"Search") { query="";page=4 } }
                } else if(page==2 && albumKey!=null) {
                    Box(Modifier.background(surfaceTone(Color(0xff262626)),CircleShape)) {
                        Action(Icons.Rounded.ArrowBack,"Back") { exitDetail(2) }
                    }
                    Spacer(Modifier.weight(1f))
                } else Box(Modifier.weight(1f)) {
                    Column(Modifier.graphicsLayer { alpha=1f-heading.value }) {
                    Text("MUSE",color=secondaryText,fontWeight=FontWeight.Bold,letterSpacing=2.sp,fontSize=12.sp)
                    Text(tabs[page],fontSize=34.sp,lineHeight=40.sp,fontWeight=FontWeight.Bold)
                    }
                    Text(tabs[page],Modifier.align(Alignment.CenterStart)
                        .clearAndSetSemantics { }.graphicsLayer { alpha=heading.value }.background(controls,CircleShape)
                        .padding(horizontal=16.dp,vertical=12.dp),fontSize=15.sp,fontWeight=FontWeight.Bold)
                }
                if(scanning) CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)
                var menu by remember { mutableStateOf(false) }
                Row(if(albumPage) Modifier.background(surfaceTone(Color(0xff262626)),CircleShape) else Modifier) {
                    if(albumPage && openAlbum!=null) Action(Icons.Rounded.Share,"Share album") {
                        val message=openAlbum.title+" — "+openAlbum.artist+"\n"+openAlbum.tracks.joinToString("\n") { it.title }
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type="text/plain";putExtra(Intent.EXTRA_TEXT,message.take(16000))
                        },"Share album"))
                    }
                    if(albumPage) Action(Icons.Rounded.MoreHoriz,"Album options") { menu=true }
                    else Box(floatingButton) { Action(Icons.Rounded.Settings,"Settings") { menu=true } }
                    if(menu) SettingsSheet(accent,artistProgress.value,prefetch,online,full,scanning,onLight,
                        dismiss={menu=false},
                        toggleCache={
                            prefetch=!prefetch
                            prefs.edit().putBoolean("artistPrefetch",prefetch).apply()
                        },
                        toggleArt={
                            if(online) {
                                online=false
                                prefs.edit().putBoolean("onlineArt",false).apply()
                            } else { menu=false;consent=true }
                        },
                        toggleMode={full=!full;prefs.edit().putBoolean("full",full).apply()},
                        scan={menu=false;scan()},log={menu=false;showLog=true})
                }
            }
        }
        val homeVisible=page==0 && collection==0 && homeFilter==0 && closed && !warm && recent.firstOrNull()==song
        var keepDecoder by remember { mutableStateOf(false) }
        LaunchedEffect(video,opened,closed,homeVisible) {
            if(video!=null && (opened || homeVisible)) keepDecoder=true
            else if(closed || video==null) { delay(8000); keepDecoder=false }
        }
        val allowMotion=staticArtworkFor!=id
        val localDecoder=if(keepDecoder && allowMotion) rememberVideoDecoder(context.applicationContext,false) else null
        DisposableEffect(localDecoder) { onDispose { localDecoder?.release() } }
        val motionReady=remember(id,video,online,full) { mutableStateOf(false) }

        if(!opened) LibraryViewport(heading,(page==2 && albumKey==null) || (page==3 && artistKey==null),Modifier.fillMaxSize().nestedScroll(observer).background(pageColor).drawBehind {
            if(page==0 && collection==0) drawRect(Brush.radialGradient(
                listOf(accent.copy(alpha=.46f*(1f-heading.value)),Color.Transparent),Offset(48.dp.toPx(),42.dp.toPx()),260.dp.toPx()))
        }.padding(top=if(page==1 || (page==3 && artistKey!=null)) 0.dp else top)) {
            val albumPage=page==2 && albumKey!=null
            Column {
            if(page!=1 && page!=4) {
            Header(albumPage)
            Column(Modifier.graphicsLayer { alpha=1f-heading.value }.layout { m,c ->
                val child=m.measure(c)
                layout(child.width,child.height) { if(heading.value<.98f) child.place(0,0) }
            }) {
            if(page==0 && collection==0) {
                LazyRow(contentPadding=PaddingValues(horizontal=16.dp,vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(listOf("All","Favorites","Recent","Most Played")) { n,label ->
                        val active=n==homeFilter
                        val bg by animateColorAsState(if(active) surfaceTone(Color.White,Color.Black) else surfaceTone(Color(0xff222227),Color(0xffe6e6ec)),tween(180),label="Home filter")
                        Text(label,Modifier.clip(CircleShape).background(bg).clickable { homeFilter=n }.padding(horizontal=18.dp,vertical=11.dp),
                            color=if(active) surfaceTone(Color.Black,Color.White) else secondaryText,fontSize=14.sp,fontWeight=FontWeight.Medium)
                    }
                }
            }
            }
            }
            }
            val listState=key(page,collection,filter,songOrder,homeFilter) {
                if(page==1) songsState else rememberLazyListState()
            }
            val fadeDistance=with(LocalDensity.current) { 44.dp.toPx() }
            val edges=Modifier.scrollEdges(pageColor,if(page==1) top else 0.dp,bottom+72.dp,depth={
                val state:androidx.compose.foundation.gestures.ScrollableState=when(page) {
                    2 -> if(albumGrid) albumScroll else albumListScroll
                    3 -> artistScroll
                    else -> listState
                }
                when {
                    (page==2 && albumKey!=null) || (page==3 && artistKey!=null) -> 0f
                    !state.canScrollBackward -> 0f
                    state is androidx.compose.foundation.lazy.LazyListState && state.firstVisibleItemIndex==0 ->
                        (state.firstVisibleItemScrollOffset/fadeDistance).coerceIn(0f,1f)
                    state===albumScroll && albumScroll.firstVisibleItemIndex==0 ->
                        (albumScroll.firstVisibleItemScrollOffset/fadeDistance).coerceIn(0f,1f)
                    else -> 1f
                }
            }) {
                if(page==2 || page==3) 0f else heading.value
            }
            Box(Modifier.fillMaxSize().then(if(page==4 || (page==2 && albumKey==null)) Modifier else edges)) {
            if(page==4) searchState.SaveableStateProvider("search") {
                SearchLibrary(library,prefs,revision,query,{query=it},listState,edges,listBottom,
                    play={i,tracks->startTrack(i,tracks)},
                    artist={artistKey=artistId(it.artist);searchDetail=3;page=3},
                    album={albumKey=albumIdentity(it);searchDetail=2;page=2},
                    options={selected=it})
            } else if(page==3) {
                ArtistIndex(library,artistKey,artistScroll,listBottom,song,playing,revision,
                    liked={prefs.getBoolean(it.uri.toString(),false)},open={artistKey=it},back={exitDetail(3)},openAlbum={showAlbum(it)},
                    play={i,tracks->startTrack(i,tracks)},options={selected=it})
            } else if(page==2) {
                if(albumKey==null) AlbumLibrary(albums,albumOrder,{
                    if(albumOrder!=it) { albumOrder=it;albumScroll.requestScrollToItem(0);albumListScroll.requestScrollToItem(0) }
                },albumGrid,{albumGrid=it},
                    albumScroll,albumListScroll,listBottom,edges) { albumKey=it.key }
                else if(openAlbum!=null) key(openAlbum.key) {
                    AlbumDetail(openAlbum,listBottom,song,playing,
                        favorite={prefs.getBoolean(it.uri.toString(),false)},revision=revision,
                        shuffle={startTrack(0,openAlbum.tracks.shuffled())},
                        add={
                            if(p.isConnected && p.mediaItemCount==queue.size) {
                                cancelSkip()
                                val tracks=openAlbum.tracks
                                p.addMediaItems(tracks.map { it.item() })
                                queue=queue+tracks
                                android.widget.Toast.makeText(context,"Album added to queue",0).show()
                            } else android.widget.Toast.makeText(context,"Queue isn’t ready yet",0).show()
                        },
                        play={startTrack(it,openAlbum.tracks)},options={selected=it})
                } else Box(Modifier.fillMaxWidth().padding(24.dp),Alignment.Center) {
                    if(albums.isEmpty()) CircularProgressIndicator()
                    else Text("Album not available",color=secondaryText)
                }
            } else key(page,collection,filter,songOrder,homeFilter) {
                LazyColumn(Modifier.fillMaxSize(),state=listState,contentPadding=PaddingValues(top=if(page==1) top+80.dp else 0.dp,bottom=listBottom)) {
                    if(page==1) item(key="song-heading") {
                        Text(filter?.title ?: "Songs",Modifier.padding(start=20.dp,end=20.dp,bottom=20.dp),
                            fontSize=33.sp,lineHeight=39.sp,letterSpacing=(-.7).sp,fontWeight=FontWeight.Bold,
                            maxLines=2,overflow=TextOverflow.Ellipsis)
                        if(shown.isEmpty()) Text("No songs available",Modifier.padding(20.dp),color=Color.Gray)
                    }
                    if(page==0 && collection==0 && homeFilter!=0 && shown.isEmpty()) item {
                        Text(if(homeFilter==1) "Add a song to Favorites to see it here." else "Play a song to see it here.",Modifier.padding(24.dp))
                    }
                    if(page==0 && collection==0 && homeFilter==0) {
                        item {
                            val track=recent.firstOrNull() ?: library.first()
                            HomeHero(track,recent.isNotEmpty(),motion={
                                if(homeVisible && allowMotion && (video!=null || (full && online))) {
                                    val ready=remember(id,video) { mutableStateOf(false) }
                                    key(id,video) { MotionArt(localDecoder,song,video,ready) { } }
                                }
                            }) {
                                if(track==song && p.currentMediaItem?.mediaId==track.uri.toString() && p.mediaItemCount>0) {
                                    if(!showPause) toggle()
                                    expanded=true
                                } else startTrack(shown.indexOf(track))
                            }
                        }
                        item {
                            HomeHeading("Recently Added") { collection=1 }
                            HomeGrid(library) { startTrack(shown.indexOf(it)) }
                        }
                        item {
                            val picks by produceState<List<Song>>(emptyList(),recent,shown,revision) {
                                value=withContext(Dispatchers.Default) {
                                (shown.asSequence().filter { prefs.getBoolean(it.uri.toString(),false) } + recent.asSequence())
                                    .distinctBy { artistId(it.artist) }.take(12).toList() }
                            }
                            if(picks.isNotEmpty()) {
                                HomeHeading("Favorite Artists") { artistKey=null;page=3 }
                                LazyRow(contentPadding=PaddingValues(horizontal=16.dp),horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                                    items(picks) { pick ->
                                        Column(Modifier.width(84.dp).clickable { artistKey=artistId(pick.artist);page=3 },horizontalAlignment=Alignment.CenterHorizontally) {
                                            HomePortrait(pick,Modifier.size(80.dp).clip(CircleShape))
                                            Text(pick.artist,Modifier.padding(top=6.dp),fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                            HomeHeading("Recommendations") { collection=2 }
                        }
                    }
                    itemsIndexed(if(page==0 && collection==0 && homeFilter==0) shown.take(5) else shown,key={_,s->s.uri.toString()}) { i,s ->
                        if(page==1) {
                            val liked=remember(s.uri,revision) { prefs.getBoolean(s.uri.toString(),false) }
                            TrackRow(s,i==0,i==shown.lastIndex,song==s && playing,liked,
                                play={startTrack(i)},options={selected=s})
                            return@itemsIndexed
                        }
                        if(page==0) {
                            val uri=s.uri.toString()
                            val liked=remember(uri,revision) { prefs.getBoolean(uri,false) }
                            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=2.dp)
                                .clip(RoundedCornerShape(12.dp)).background(surfaceTone(Color(0xff19191b)))
                                .clickable { startTrack(i) }.padding(start=8.dp,top=6.dp,bottom=6.dp),
                                verticalAlignment=Alignment.CenterVertically) {
                                Art(s,Modifier.size(46.dp).clip(RoundedCornerShape(8.dp)))
                                Info(s,Modifier.weight(1f).padding(horizontal=10.dp),true)
                                if(song==s && playing) Icon(Icons.Rounded.GraphicEq,null,Modifier.size(16.dp),tint=secondaryText)
                                if(s.duration>0) Text(time(s.duration),fontSize=13.sp,color=secondaryText)
                                IconButton(onClick={prefs.edit().putBoolean(uri,!liked).apply();revision++}) {
                                    Icon(if(liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                        if(liked) "Remove from Favorites" else "Add to Favorites",Modifier.size(20.dp),tint=if(liked) surfaceTone(tint,Color(0xffad2446)) else secondaryText)
                                }
                            }
                            return@itemsIndexed
                        }
                        Row(Modifier.fillMaxWidth().clickable { startTrack(i) }.padding(horizontal=18.dp,vertical=6.dp),
                            verticalAlignment=Alignment.CenterVertically) {
                            Art(s,Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
                            Info(s,Modifier.weight(1f).padding(horizontal=12.dp),true)
                            if(prefs.getBoolean(s.uri.toString(),false)) Icon(Icons.Rounded.Star,null,tint=tint)
                            if(song==s) Icon(Icons.Rounded.GraphicEq,null,tint=tint)
                            if(s.duration>0) Text(time(s.duration),Modifier.padding(start=6.dp),fontSize=13.sp,color=secondaryText)
                        }
                    }
                }
            }
        }
        }
        if(!opened && (page==1 || floatingTab)) {
            // Scroll beneath the system icons without a hard clipping edge.
            val base=pageColor
            Box(Modifier.fillMaxWidth().height(top+24.dp).graphicsLayer { alpha=if(page==1) 1f else heading.value }.background(
                Brush.verticalGradient(0f to base, .36f to base.copy(alpha=.96f), 1f to base.copy(alpha=0f))
            ))
            if(page==1) Box(Modifier.padding(top=top)) { Header(false) }
        }
        if(navVisible) MuseTabs(page,tabs,icons,fold,Modifier.align(Alignment.BottomCenter)
            .layout { m,c ->
                val t=fold.value
                val w=(dockWidth+(compactWidth-68.dp-dockWidth)*t).roundToPx()
                val child=m.measure(c.copy(minWidth=w,maxWidth=w))
                layout(w,child.height) { child.placeRelative((-34).dp.times(t).roundToPx(),0) }
            }
            .offset(y=-navBottom).graphicsLayer { translationY=(navBottom+navHeight+12.dp).toPx()*(open.value/.24f).coerceIn(0f,1f) }.height(navHeight)
            .clip(CircleShape).background(surfaceTone(Color(0xff212122),Color(0xffe2e2e9))).padding(6.dp)) { i ->
            if(i==3) artistKey=null
            if(i==2) albumKey=null
            searchDetail=0
            searchState.removeState("search")
            page=i
            query=""
        }

        val density=LocalDensity.current.density
        // Keep gesture input outside animated layers so the moving artwork never rescales drag deltas.
        val slide = if(up || sheet.value!=0f) Modifier else Modifier.panelSwipe(open,h*.80f) { expanded=it }
        if(!closed) Box(Modifier.fillMaxSize().then(slide).drawWithCache {
            // Reveal the opaque artwork blur from the mini pill. Read progress at
            // draw time so reversing the gesture never starts a second animation.
            val outline=Path()
            onDrawWithContent {
                val progress=open.value.coerceIn(0f,1f)
                if(progress>=1f) {
                    drawContent()
                } else {
                    val compact=1f-(progress/.24f).coerceIn(0f,1f)
                    val inset=14.dp.toPx()*compact
                    val radius=32.dp.toPx()*(1f-progress)
                    outline.reset()
                    outline.addRoundRect(androidx.compose.ui.geometry.RoundRect(
                        inset,miniY.toPx()*(1f-progress),size.width-inset,
                        size.height-(size.height-(miniY+64.dp).toPx())*compact,
                        androidx.compose.ui.geometry.CornerRadius(radius,radius)
                    ))
                    clipPath(outline) { this@onDrawWithContent.drawContent() }
                }
            }
        }.background(Color.Black)) {
            if(userPaging) {
            // Read the continuous pager fraction only in the layer, not in the
            // composition containing the entire library and playback controls.
            val pair by remember(pager,queue.size) {
                derivedStateOf {
                    val current=pager.currentPage.coerceIn(queue.indices)
                    val other=(current+pager.currentPageOffsetFraction.compareTo(0f)).coerceIn(queue.indices)
                    minOf(current,other) to maxOf(current,other)
                }
            }
            val (low,high)=pair
            Glow(coverTone(queue[low]) ?: staticTone,if(low==index) movingTone else null) { 1f }
            if(high!=low) Glow(coverTone(queue[high]) ?: staticTone,if(high==index) movingTone else null) {
                (pager.currentPage-low+pager.currentPageOffsetFraction).coerceIn(0f,1f)
            }
            } else {
                outgoing?.let { old -> Glow(old.tone,old.live) { 1f } }
                Glow(currentFrame.tone,currentFrame.live) { mix }
            }
        }
        val trackProgress=produceState(0f,song,p,playing) {
            do {
                value=(p.currentPosition.toFloat()/p.duration.coerceAtLeast(1L)).coerceIn(0f,1f)
                delay(400)
            } while(playing)
        }
        val bubble by remember(fold) { derivedStateOf { fold.value>.97f } }
        val showRow by remember(fold) { derivedStateOf { fold.value<.61f } }
        if(!opened && showRow) Row(Modifier.offset(14.dp,miniY).width(width-28.dp).height(64.dp)
            .graphicsLayer {
                val t=fold.value
                translationY=dockTravel.toPx()*t-76.dp.toPx()*open.value
                translationX=(coverX+70.dp-width).toPx()*t
                // Slide and fade the text at its natural aspect ratio.
                translationX+=(size.width-size.height)*t*.18f
                alpha=(1f-open.value/.24f).coerceIn(0f,1f)*(1f-t*1.65f).coerceIn(0f,1f)
            }.then(slide).clip(CircleShape)
            .background(surfaceTone(Color(0xff29292b),Color(0xffe2e2e9)))
            .clickable(interactionSource=remember { MutableInteractionSource() },indication=null) { expanded=true }.padding(start=72.dp,end=8.dp),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end=10.dp)) {
                Text(song.title,Modifier.songScroll(),fontSize=15.sp,lineHeight=19.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(song.artist,Modifier.songScroll(),fontSize=13.sp,lineHeight=17.sp,color=surfaceTone(tint,Color(0xff4a4951)),maxLines=1,overflow=TextOverflow.Ellipsis)
                Spacer(Modifier.height(5.dp))
                val miniInk=surfaceTone(tint,dark)
                Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                    val radius=size.height/2
                    val end=radius+(size.width-size.height).coerceAtLeast(0f)*trackProgress.value
                    val start=androidx.compose.ui.geometry.Offset(radius,radius)
                    drawLine(miniInk.copy(.23f),start,androidx.compose.ui.geometry.Offset(size.width-radius,radius),size.height,StrokeCap.Round)
                    drawLine(miniInk,start,androidx.compose.ui.geometry.Offset(end,radius),size.height,StrokeCap.Round)
                    drawCircle(miniInk,radius,androidx.compose.ui.geometry.Offset(end,radius))
                }
            }
            val playPress = remember { MutableInteractionSource() }
            val nextPress = remember { MutableInteractionSource() }
            FilledIconButton(::toggle, Modifier.playbackBounce(playPress), interactionSource = playPress,
                colors=IconButtonDefaults.filledIconButtonColors(containerColor=surfaceTone(tint,dark))) {
                Icon(playIcon,"Play / Pause",tint=surfaceTone(dark,Color.White))
            }
            IconButton({ move(1) }, Modifier.playbackBounce(nextPress), interactionSource = nextPress) {
                Icon(Icons.Rounded.SkipNext,"Next")
            }
        }
        val panelH=height*.57f
        val bar=96.dp+bottom
        val controlsY=(height-bar-250.dp)*(1-q)+(height-panelH-120.dp)*q
        val mode by animateFloatAsState(if(full) 1f else 0f,tween(460),label="Immersive")
        val square=minOf(width*.775f,(controlsY-top-23.dp).coerceAtLeast(90.dp))
        val artSize=square+(width-square)*mode
        // Measure artwork once at full size. The shared layer moves from the
        // miniature bounds to its destination without resizing TextureView.
        val surfaceHeight=(width+(height-bar-234.dp-width)*mode).coerceAtLeast(48.dp)
        val displayWidth=artSize+(width-artSize)*q
        val targetY=(controlsY+top-square)/2*(1-mode)*(1-q)
        val fadeHeight=(displayWidth+(controlsY+16.dp-width)*mode*(1f-q))*(width/displayWidth)
        // Crossfade both static and moving covers into the same square mini artwork.
        fun miniBlend():Float {
            val t=((.30f-open.value)/.23f).coerceIn(0f,1f)
            return t*t*(3f-2f*t)
        }
        if(!opened) {
            Art(song,Modifier.offset(26.dp,miniY+8.dp).size(48.dp).graphicsLayer {
                val progress=open.value
                alpha=((.34f-progress)/.04f).coerceIn(0f,1f)
                transformOrigin=TransformOrigin(0f,0f)
                val w=48.dp+(displayWidth-48.dp)*progress
                scaleX=w/48.dp
                scaleY=scaleX
                val shift=fold.value*(1f-progress)
                translationX=((coverX-26.dp)*shift+(-26).dp*progress+(width-w)/2*progress).toPx()
                translationY=(dockTravel*shift+(targetY-miniY-8.dp)*progress).toPx()
                clip=true
                shape=RoundedCornerShape((12.dp+12.dp*shift)/scaleX)
            })
            if(bubble && closed) {
                val ink=surfaceTone(tint,dark)
                Canvas(Modifier.offset(coverX-4.dp,miniY+dockTravel+4.dp).size(56.dp).then(slide)
                    .clip(CircleShape).clickable(onClickLabel="Open player") { expanded=true }) {
                    drawArc(ink,-90f,360f*trackProgress.value,false,style=androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
                }
            }
        }
        if(!closed || warm) HorizontalPager(pager,Modifier.fillMaxWidth().height(surfaceHeight)
            .then(if(closed || lyricsVisible) Modifier else slide)
            .graphicsLayer {
                val progress=open.value
                transformOrigin=TransformOrigin(0f,0f)
                val w=48.dp+(displayWidth-48.dp)*progress
                scaleX=w/width
                scaleY=scaleX
                translationX=(26.dp*(1-progress)+(width-w)/2*progress).toPx()
                translationY=if(progress==0f) height.toPx() else
                    ((miniY+8.dp)*(1-progress)+targetY*progress).toPx()
                alpha=if(progress==0f) 0f else 1f-miniBlend()
                clip=true
                val corner=(16.dp+3.dp*progress)*(1-q)*(1-mode*progress)
                shape=RoundedCornerShape(corner/scaleX)
            },
            pageSpacing=22.dp,
            userScrollEnabled=expanded && !up && opened && q==0f,beyondViewportPageCount=1) { i ->
            val s=queue.getOrNull(i) ?: return@HorizontalPager
            val showLyrics=lyricsVisible && i==index && expanded && !up
            val flip=animateFloatAsState(if(showLyrics) 180f else 0f,tween(490),label="Cover flip")
            val hasBack by remember { derivedStateOf { flip.value>0f } }
            Box(Modifier.fillMaxSize().graphicsLayer {
                rotationY=flip.value
                cameraDistance=14f*density
            }.then(if(mode>0 || q>0) Modifier
                .graphicsLayer { compositingStrategy=CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    // Reveal the existing full-screen blurred cover behind the artwork.
                    val topAlpha=1f-.62f*q
                    val edgeAlpha=(1f-mode*open.value)*(1f-q)
                    drawRect(Brush.verticalGradient(
                        0f to Color.Black.copy(alpha=topAlpha),
                        .63f to Color.Black.copy(alpha=topAlpha),
                        1f to Color.Black.copy(alpha=edgeAlpha),
                        endY=fadeHeight.toPx().coerceAtLeast(1f)
                    ),blendMode=BlendMode.DstIn)
                } else Modifier)
                .clickable(interactionSource=remember { MutableInteractionSource() },indication=null) { if(!expanded) expanded=true else if(up) up=false else {
                    if (editingLyrics) editingLyrics=false else lyricsVisible=!lyricsVisible
                } }) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha=if(flip.value<90f) 1f else 0f }) {
                Art(s,Modifier.fillMaxSize(),true)
                if(allowMotion && i==index && s==song && (opened || warm) && (video!=null || (full && online))) {
                    key(id,video) { MotionArt(localDecoder,song,video,motionReady) { movingTone.value=it } }
                }
                }
                if(hasBack || showLyrics) key(s.uri,s.revisionKey) {
                    LyricFace(s,p,lyricSettings,editingLyrics,Modifier.fillMaxSize().graphicsLayer {
                        rotationY=180f
                        alpha=if(flip.value>=90f) 1f else 0f
                    })
                }
                if(mode>0f && topShade>0f) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    0f to Color.Black.copy(topShade*mode),.18f to Color.Transparent)))
                Box(Modifier.fillMaxSize().graphicsLayer { alpha=sheet.value }.background(Brush.verticalGradient(
                    listOf(Color.Transparent,Color.Transparent,shade.copy(.28f),shade.copy(.94f)))))
            }
        }

        if(!closed) CompositionLocalProvider(LocalContentColor provides ink) {
            // Offset children do not contribute their offsets to Box measurement.
            // Reserve the full seek and transport bounds before translating the group.
            val travel=height-controlsY+32.dp
            Box(Modifier.fillMaxWidth().height(250.dp-130.dp*q).padding(horizontal=22.dp)
                .graphicsLayer {
                    val progress=open.value.coerceIn(0f,1f)
                    translationY=(controlsY+(1-progress)*travel-12.dp*(1-q)).toPx()
                }) {
                // One row follows the drag all the way into the compact header.
                val t = q*q*(3f-2f*q)
                val reserve = (t / .72f).coerceIn(0f,1f)
                val actionsAlpha = (1f - t * 3f).coerceIn(0f,1f)
                Box(Modifier.fillMaxWidth()) {
                    val inset = 96.dp*actionsAlpha + (width-44.dp)*.53f*reserve
                    Crossfade(song,Modifier.fillMaxWidth().padding(end=inset)) {
                        Info(it,Modifier.fillMaxWidth(),collapse=reserve)
                    }
                    if(actionsAlpha > 0f) Row(Modifier.align(Alignment.CenterEnd).alpha(actionsAlpha)) {
                        Action(if(favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,"Favorite",::star)
                        Action(Icons.Rounded.MoreHoriz,"Options") { options=true }
                    }
                }
                // Fade the seek bar as the controls cross its position.
                val seekAlpha = maxOf(1f-t/.16f,(t-.87f)/.13f).coerceIn(0f,1f)
                Box(Modifier.offset(y=78.dp-30.dp*t).alpha(seekAlpha)) { Timeline(p,song,playing,highlight) }
                Row(Modifier.align(Alignment.TopEnd).offset(y=163.dp*(1f-t))
                    .fillMaxWidth(1f-.50f*reserve).height(80.dp-40.dp*t),
                    horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                    listOf(Icons.Rounded.SkipPrevious,playIcon,Icons.Rounded.SkipNext).forEachIndexed { i,icon ->
                        val end=10.dp+28.dp*t
                        val edge=38.dp
                        val shape=when(i) {
                            0 -> RoundedCornerShape(edge,end,end,edge)
                            2 -> RoundedCornerShape(end,edge,edge,end)
                            else -> CircleShape
                        }
                        val press = remember { MutableInteractionSource() }
                        val keyColor=if(i==1) playFill else sideFill
                        val symbol=if(i==1) playInk else sideInk
                        Box(Modifier.weight(if(i==1) 2.3f else 1f).fillMaxHeight().playbackBounce(press).clip(shape)
                            .background(keyColor)
                            .clickable(interactionSource = press, indication = LocalIndication.current) { if(i==1) toggle() else move(i-1) },Alignment.Center) {
                            val glyphSize=if(i==1) 33.dp-7.dp*t else 26.dp-5.dp*t
                            // A fixed underlay preserves the play glyph when light and dark colors cross.
                            if(i==1) Icon(icon,null,Modifier.size(glyphSize+3.dp),tint=Color.Black.copy(.42f))
                            Icon(icon,listOf("Previous","Play / Pause","Next")[i],Modifier.size(glyphSize),tint=symbol)
                        }
                    }
                }
            }
            // Move the queue with the buttons so it cannot cover them mid-drag.
            val peek=bar-14.dp
            val sheetTint=ink.copy(alpha=.09f*(1f-q))
            val queueTravel=with(LocalDensity.current) { (panelH-peek).toPx().coerceAtLeast(1f) }
            val dragQueue=Modifier.draggable(rememberDraggableState { delta ->
                sheet.drag(delta,queueTravel)
            },Orientation.Vertical,onDragStopped={ v ->
                up=sheet.release(v/density,queueTravel/density)
            })
            Column(Modifier.offset { IntOffset(0,(height-peek-(panelH-peek)*q+(1-open.value)*travel).roundToPx()) }.fillMaxWidth()
                .height(maxOf(panelH,peek))
                .graphicsLayer { alpha=open.value.coerceIn(0f,1f) }
                .clip(RoundedCornerShape(topStart=28.dp,topEnd=28.dp))
                .background(sheetTint)
                .padding(start=22.dp,end=22.dp,bottom=bottom)) {
                Column(Modifier.fillMaxWidth().then(dragQueue).clickable(interactionSource=remember { MutableInteractionSource() },indication=null) { up=!up }) {
                    Box(Modifier.align(Alignment.CenterHorizontally).padding(vertical=10.dp)
                        .size(34.dp,5.dp).clip(CircleShape).background(ink.copy(.42f)))
                    if(q>0f) key(song.uri) {
                        val extent=minOf(68.dp*LocalDensity.current.fontScale,(panelH-bar-56.dp).coerceAtLeast(0.dp))
                        QueueDetails(song,ink,q,extent)
                    }
                    val next=queue.getOrNull(index+1)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        val remaining=(queue.size-index-1).coerceAtLeast(0)
                        Box(Modifier.weight(1f).heightIn(min=48.dp).padding(end=6.dp),contentAlignment=Alignment.CenterStart) {
                            if(q<.50f) Column(Modifier.graphicsLayer { alpha=(1f-q/.50f).coerceIn(0f,1f) }) {
                                Text("Up Next",fontSize=13.sp,color=highlight)
                                Text(next?.title ?: "End of queue",maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Bold)
                            }
                            if(q>=.50f) Row(Modifier.graphicsLayer {
                                alpha=((q-.50f)/.50f).coerceIn(0f,1f)
                            },verticalAlignment=Alignment.CenterVertically) {
                                Text("Up Next",Modifier.weight(1f,fill=false),fontSize=24.sp,letterSpacing=(-.8).sp,
                                    fontWeight=FontWeight.ExtraBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Text(if(remaining==1) "1 song" else "$remaining songs",Modifier.padding(start=12.dp),
                                    fontSize=13.sp,color=ink.copy(.78f),maxLines=1)
                            }
                        }
                        Action(Icons.Rounded.Add,"Choose song") { up=false;expanded=false;page=1 }
                        Action(Icons.Rounded.QueueMusic,"Queue") { up=!up }
                    }
                }
                if(q>.22f) LazyColumn(Modifier.weight(1f).clipToBounds().graphicsLayer { alpha=queueVisibility(q) }.padding(top=4.dp)) {
                    items((queue.size-index-1).coerceAtLeast(0)) { j ->
                        val s=queue.getOrNull(index+1+j) ?: return@items
                        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable { select(index+1+j) },
                            verticalAlignment=Alignment.CenterVertically) {
                            Text(s.title,Modifier.weight(1f).padding(end=12.dp),fontSize=16.sp,
                                maxLines=1,overflow=TextOverflow.Ellipsis)
                            if(j==0) Spacer(Modifier.width(48.dp))
                            if(j>0) Action(Icons.Rounded.ArrowUpward,"Move up") {
                                val k=index+1+j
                                if(k<=index+1 || k !in 1 until p.mediaItemCount) return@Action
                                queue=queue.toMutableList().apply { add(k-1,removeAt(k)) }
                                p.moveMediaItem(k,k-1)
                            }
                        }
                        if(j<queue.size-index-2) HorizontalDivider(thickness=.6.dp,color=ink.copy(.25f))
                    }
                }
            }
        }
        if (expanded && !up) {
            androidx.compose.animation.AnimatedVisibility(
                visible=editingLyrics,
                modifier=Modifier.align(Alignment.BottomCenter),
                enter=fadeIn(tween(180))+slideInVertically(tween(260)) { it/4 },
                exit=fadeOut(tween(140))+slideOutVertically(tween(180)) { it/5 }
            ) {
                LyricEditor(lyricSettings,bottom,Modifier.fillMaxWidth()
                    .height((height-controlsY+12.dp).coerceAtMost(height*.68f))) {
                    lyricSettings.save()
                    editingLyrics=false
                }
            }
        }
    }
    fun startRadio(chosen:Song) {
                scope.launch {
                    val mix=withContext(Dispatchers.Default) {
                        listOf(chosen)+library.filterNot { it.uri==chosen.uri }.shuffled()
                            .sortedByDescending { it.artist==chosen.artist || it.album==chosen.album }.take(49)
                    }
                    if(p.isConnected) {
                        cancelSkip()
                        pendingTap?.cancel()
                        taps.reset()
                        index=0
                        queue=mix
                        p.setMediaItems(mix.map { it.item() },0,0L)
                        p.prepare()
                        p.play()
                        expanded=true
                    }
                }

    }
    var initialPanel by remember { mutableStateOf("main") }
    if(selected!=null || showLists) {
        val chosen=selected
        val uri=chosen?.uri?.toString().orEmpty()
        val liked=remember(uri,revision) { prefs.getBoolean(uri,false) }
        SongMenu(chosen,lists,liked,deleteSong,dismiss={selected=null;showLists=false;initialPanel="main"},
            star={prefs.edit().putBoolean(uri,!liked).apply();revision++},
            enqueue={next ->
                if(chosen!=null && p.isConnected && p.mediaItemCount==queue.size) {
                    cancelSkip()
                    val ended=p.playbackState==Player.STATE_ENDED
                    val pos=if(next) p.currentMediaItemIndex+1 else queue.size
                    val updated=queue.toMutableList()
                    updated.add(pos,chosen)
                    p.addMediaItem(pos,chosen.item())
                    queue=updated
                    if(ended) {
                        p.pause()
                        p.seekToDefaultPosition(pos)
                        p.prepare()
                        showPause=false
                    }
                    android.widget.Toast.makeText(context,if(next) "Playing next" else "Added to end of queue",0).show()
                } else android.widget.Toast.makeText(context,"Queue isn’t ready yet",0).show()
            },
            browse={if(initialPanel!="main") { up=false;expanded=false };when {
                it.field=="added" -> revision++
                it.field=="album" && chosen!=null -> showAlbum(chosen)
                it.field=="artist" -> { artistKey=artistId(it.title);query="";page=3 }
                else -> filter=it
            }},
            radio={chosen?.let { startRadio(it) }},
            initialPanel=initialPanel,
            artwork={target=uri;pick.launch(arrayOf("video/*"))})
    }
    if(options) ModalBottomSheet({options=false},contentColor=textColor,containerColor=Color.Transparent,
        dragHandle=null,shape=RectangleShape,scrimColor=Color.Black.copy(.38f),
        sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        fun panel(name:String) { initialPanel=name;selected=song;options=false }
        val base=lerp(surfaceTone(Color(0xff343333)),accent,.17f)
        val tile=textColor.copy(.065f)
        Column(Modifier.padding(horizontal=16.dp).padding(bottom=8.dp).fillMaxWidth()
            .clip(RoundedCornerShape(32.dp)).background(base)
            .verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically) {
                Art(song,Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)))
                Info(song,Modifier.weight(1f).padding(start=12.dp),true)
                Action(Icons.Rounded.Add,"Add to playlist shortcut") { panel("lists") }
                Action(if(favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,"Favorite",::star)
            }
            Row(Modifier.fillMaxWidth().padding(vertical=8.dp),Arrangement.spacedBy(3.dp)) {
                @Composable fun shortcut(icon:ImageVector,label:String,first:Boolean=false,last:Boolean=false,active:Boolean=false,click:()->Unit) {
                    val l=if(first) 26.dp else 7.dp
                    val r=if(last) 26.dp else 7.dp
                    Box(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(l,r,r,l))
                        .background(if(active) tint else tile).clickable(onClick=click),Alignment.Center) {
                        Icon(icon,label,tint=if(active) dark else textColor.copy(.76f),modifier=Modifier.size(21.dp))
                    }
                }
                shortcut(if(repeat==1) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    listOf("Repeat off","Repeat one","Repeat all")[repeat],first=true,active=repeat!=0) {
                    repeat=(repeat+1)%3
                    p.repeatMode=repeat
                }
                shortcut(Icons.Rounded.Shuffle,"Shuffle queue") {
                    if(p.isConnected && p.mediaItemCount==queue.size && index==p.currentMediaItemIndex) {
                        val rest=queue.drop(index+1).shuffled()
                        queue=queue.take(index+1)+rest
                        p.replaceMediaItems(index+1,p.mediaItemCount,rest.map { it.item() })
                        options=false
                    }
                }
                shortcut(Icons.Rounded.QueueMusic,"Up Next") { options=false;up=true }
                shortcut(Icons.Rounded.GraphicEq,if(full) "Ambient" else "Immersive") {
                    full=!full;prefs.edit().putBoolean("full",full).apply();options=false
                }
                shortcut(Icons.Rounded.Movie,"Choose artwork video",last=true) {
                    target=id;pick.launch(arrayOf("video/*"));options=false
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min=56.dp).clip(CircleShape).background(textColor.copy(.12f))
                .clickable { showAlbum(song);up=false;expanded=false;options=false },
                horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                Icon(Icons.Rounded.Album,null,Modifier.size(20.dp))
                Text("Go to Album",Modifier.padding(start=9.dp),fontWeight=FontWeight.Bold)
            }
            Spacer(Modifier.height(6.dp))
            @Composable fun entry(icon:ImageVector,label:String,first:Boolean=false,last:Boolean=false,action:()->Unit) {
                val t=if(first) 20.dp else 5.dp
                val b=if(last) 20.dp else 5.dp
                Row(Modifier.padding(top=2.dp).fillMaxWidth().heightIn(min=48.dp)
                    .clip(RoundedCornerShape(t,t,b,b)).background(tile).clickable(onClick=action)
                    .padding(horizontal=17.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                    Icon(icon,null,Modifier.size(20.dp))
                    Text(label,Modifier.padding(start=14.dp),fontSize=16.sp)
                }
            }
            entry(Icons.Rounded.PlaylistAdd,"Add to Playlist",first=true) { panel("lists") }
            entry(Icons.Rounded.TextFields,"Lyrics settings") {
                options=false
                up=false
                lyricsVisible=true
                editingLyrics=true
            }
            entry(Icons.Rounded.Radio,"Start Radio") { options=false;startRadio(song) }
            entry(Icons.Rounded.Share,"Share") {
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type="audio/*";putExtra(Intent.EXTRA_STREAM,song.uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },"Share"));options=false
            }
            entry(Icons.Rounded.Person,"Go to Artist") {
                artistKey=artistId(song.artist);query="";page=3;up=false;expanded=false;options=false
            }
            if(video!=null) entry(Icons.Rounded.Movie,"Remove artwork video") {
                prefs.edit().remove("clip$id").apply();revision++;options=false
            }
            entry(Icons.Rounded.Info,"Song Details") { panel("more") }
            CompositionLocalProvider(LocalContentColor provides deleteColor) {
                entry(Icons.Rounded.Delete,"Delete from device",last=true) { options=false;deleteSong(song) }
            }
        }
    }
}


// Use the displacement from DOWN, including the final UP sample. On busy
// devices several MOVE events can be batched into the last input frame.
@Composable private fun Modifier.panelSwipe(panel:PanelPosition, travelPx:Float, settle:(Boolean)->Unit):Modifier {
    val finish by rememberUpdatedState(settle)
    return pointerInput(panel,travelPx) {
        val travel=travelPx.coerceAtLeast(1f)
        val slop=viewConfiguration.touchSlop
        awaitEachGesture {
            val pass=androidx.compose.ui.input.pointer.PointerEventPass.Initial
            val down=awaitFirstDown(requireUnconsumed=false,pass=pass)
            val tracker=androidx.compose.ui.input.pointer.util.VelocityTracker()
            tracker.addPosition(down.uptimeMillis,down.position)
            var owned=false
            var last=down.position.y
            try {
                while(true) {
                    val event=awaitPointerEvent(pass)
                    val change=event.changes.firstOrNull { it.id==down.id } ?: break
                    if(event.changes.size>1 || change.isConsumed) break
                    val delta=change.position-down.position
                    tracker.addPosition(change.uptimeMillis,change.position)
                    if(!owned) {
                        if(kotlin.math.abs(delta.x)>slop && kotlin.math.abs(delta.x)>=kotlin.math.abs(delta.y)) break
                        if(kotlin.math.abs(delta.y)>slop) owned=true
                    }
                    if(owned) {
                        change.consume()
                        panel.drag(change.position.y-last,travel)
                        last=change.position.y
                    }
                    if(!change.pressed) break
                }
            } finally {
                if(owned) {
                    val speed=tracker.calculateVelocity().y/density
                    finish(panel.release(speed,travel/density))
                }
            }
        }
    }
}

private class PanelPosition {
    var value by mutableFloatStateOf(0f)
    var dragging by mutableStateOf(false)
    var revision by mutableIntStateOf(0)
    fun drag(delta:Float,travel:Float) {
        dragging=true
        // Keep the gesture owner mounted until pointer release.
        if((value==1f && delta<0f) || (value==0f && delta>0f)) return
        value=(value-delta/travel).coerceIn(.0001f,.9999f)
    }
    var velocity=0f
    fun release(speed:Float,travel:Float):Boolean {
        dragging=false
        revision++
        val target=settleOpen(value,speed)
        val initial=panelVelocity(speed,travel)
        velocity=if(target) initial.coerceAtLeast(0f) else initial.coerceAtMost(0f)
        return target
    }
}

@Composable private fun rememberPanel(target:Boolean):PanelPosition {
    val panel=remember { PanelPosition() }
    val generation=panel.revision
    LaunchedEffect(target,generation,panel.dragging) {
        if(!panel.dragging) {
            val end=if(target) 1f else 0f
            val initial=panel.velocity
            panel.velocity=0f
            if(panel.value!=end) animate(panel.value,end,initialVelocity=initial,animationSpec=spring<Float>(
                dampingRatio=1f,stiffness=440f,visibilityThreshold=.0005f)) { position,_ ->
                if(!panel.dragging && panel.revision==generation) panel.value=position.coerceIn(0f,1f)
            }
        }
    }
    return panel
}


@Composable
private fun MuseTabs(page:Int,tabs:List<String>,icons:List<ImageVector>,fold:androidx.compose.runtime.State<Float>,modifier:Modifier,onTab:(Int)->Unit) {
    val extra=1f-fold.value
    val motion=spring<Float>(dampingRatio=1f,stiffness=540f,visibilityThreshold=.001f)
    val position=animateFloatAsState(page.toFloat(),motion,label="Selected tab")
    val selection=surfaceTone(Color.White.copy(.17f),Color.White)
    Row(modifier.drawBehind {
        val unit=size.width/(tabs.size+extra)
        val index=position.value.coerceIn(0f,tabs.lastIndex.toFloat())
        val left=if(layoutDirection==LayoutDirection.Rtl) tabs.lastIndex-index else index
        val cell=(1+extra)*unit
        val diameter=minOf(unit,size.height)
        val markerWidth=diameter+(cell-diameter)*extra
        val markerHeight=diameter+(size.height-diameter)*extra
        drawRoundRect(selection,Offset(left*unit+(cell-markerWidth)/2,(size.height-markerHeight)/2),
            androidx.compose.ui.geometry.Size(markerWidth,markerHeight),androidx.compose.ui.geometry.CornerRadius(markerHeight/2))
    },verticalAlignment=Alignment.CenterVertically) {
        icons.forEachIndexed { i,icon ->
            val active=i==page
            val emphasis=animateFloatAsState(if(active) 1f else 0f,motion,label="Tab emphasis")
            val source=remember { MutableInteractionSource() }
            val pressed by source.collectIsPressedAsState()
            val scale=animateFloatAsState(if(pressed) .90f else 1f,
                spring(dampingRatio=.78f,stiffness=950f),label="Tab press")
            Row(Modifier.weight(1f+extra*emphasis.value.coerceIn(0f,1f)).fillMaxHeight()
                .semantics { selected=active }
                .clickable(interactionSource=source,indication=null,role=androidx.compose.ui.semantics.Role.Tab) { onTab(i) },
                horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                Icon(icon,tabs[i],Modifier.size(22.dp).graphicsLayer {
                    scaleX=scale.value
                    scaleY=scale.value
                },tint=lerp(secondaryText,textColor,emphasis.value))
                if(emphasis.value>.001f) {
                    Text(" "+tabs[i],Modifier.clearAndSetSemantics {}.graphicsLayer {
                        alpha=((emphasis.value-.25f)/.75f).coerceIn(0f,1f)
                    }.clipToBounds().layout { measurable,constraints ->
                        val label=measurable.measure(constraints.copy(maxWidth=Constraints.Infinity))
                        layout((label.width*extra*emphasis.value).toInt().coerceIn(0,minOf(label.width,constraints.maxWidth)),label.height) {
                            label.placeRelative(0,0)
                        }
                    },fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private fun Modifier.floatingChip(color:Color,progress:androidx.compose.runtime.State<Float>)=drawBehind {
    val t=progress.value
    if(t>0f) {
        val pad=10.dp.toPx()*t
        drawRoundRect(color,Offset(0f,-2.dp.toPx()),
            androidx.compose.ui.geometry.Size(size.width+pad,size.height+4.dp.toPx()),
            androidx.compose.ui.geometry.CornerRadius(size.height),alpha=t)
    }
}

@Composable private fun Modifier.scrollEdges(tone:Color,topInset:Dp,dock:Dp,depth:()->Float,overlap:()->Float):Modifier {
    val source=rememberGraphicsLayer()
    val upper=rememberGraphicsLayer()
    val lower=rememberGraphicsLayer()
    val effect=remember { BlurEffect(4f,4f,TileMode.Clamp) }
    return drawWithContent {
        val w=size.width
        val h=size.height
        if(w<2f || h<4f) {
            drawContent()
            return@drawWithContent
        }
        val modern=android.os.Build.VERSION.SDK_INT>=31
        val amount=depth()
        val upperHeight=minOf(h*.48f,topInset.toPx()+52.dp.toPx()+32.dp.toPx()*overlap()).toInt().toFloat()
        if(modern) {
            source.record { this@drawWithContent.drawContent() }
            drawLayer(source)
        } else drawContent()
        // Only rasterize the two narrow strips at reduced resolution.
        fun band(layer:GraphicsLayer,top:Boolean) {
            val length=minOf(h*.48f,if(top) upperHeight else dock.toPx()+58.dp.toPx())
            val y=if(top) 0f else h-length
            val a=if(top) 0f else length
            val b=length-a
            if(modern) {
                val pixels=IntSize((w/3).roundToInt().coerceAtLeast(1),(length/3).roundToInt().coerceAtLeast(1))
                val sx=pixels.width/w
                val sy=pixels.height/length
                layer.renderEffect=effect
                layer.compositingStrategy=androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen
                layer.record(Density(density,fontScale),layoutDirection,pixels) {
                    scale(sx,sy,Offset.Zero) { translate(top=-y) { drawLayer(source) } }
                    drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha=if(top) amount else 1f),Color.Transparent),a*sy,b*sy),
                        blendMode=BlendMode.DstIn)
                }
                // RenderEffect expands outside its input bounds. Keep the halo out of the header.
                clipRect(top=y,bottom=y+length) {
                    translate(top=y) { scale(1f/sx,1f/sy,Offset.Zero) { drawLayer(layer) } }
                }
            }
            if(!top) drawRect(Brush.verticalGradient(listOf(tone.copy(alpha=if(modern) .32f else .82f),
                tone.copy(alpha=0f)),y+a,y+b),Offset(0f,y),androidx.compose.ui.geometry.Size(w,length))
        }
        band(upper,true)
        if(amount>0f && upperHeight>=1f) {
            drawRect(Brush.verticalGradient(
                0f to tone.copy(alpha=amount),.24f to tone.copy(alpha=.82f*amount),
                .72f to tone.copy(alpha=.12f*amount),1f to tone.copy(alpha=0f),
                endY=upperHeight),size=androidx.compose.ui.geometry.Size(w,upperHeight))
        }
        band(lower,false)
    }
}

// Keep the header's full hit bounds even when content moves beneath it.
@Composable private fun LibraryViewport(progress:androidx.compose.runtime.State<Float>,reserveToolbar:Boolean,
    modifier:Modifier,content:@Composable ()->Unit) {
    androidx.compose.ui.layout.Layout(content=content,modifier=modifier) { children,c ->
        val header=children[0].measure(c.copy(minHeight=0))
        val reserved=if(reserveToolbar) minOf(header.height,maxOf(68.dp.roundToPx(),header.height-20.dp.roundToPx())) else 0
        val inset=(header.height-(header.height-reserved)*progress.value).roundToInt().coerceIn(0,c.maxHeight)
        val body=children[1].measure(Constraints.fixed(c.maxWidth,c.maxHeight-inset))
        layout(c.maxWidth,c.maxHeight) {
            body.place(0,inset)
            header.place(0,0,zIndex=1f)
        }
    }
}
