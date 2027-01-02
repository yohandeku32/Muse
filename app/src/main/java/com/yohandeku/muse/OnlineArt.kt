package com.yohandeku.muse

import android.view.TextureView
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import android.view.PixelCopy
import android.graphics.Bitmap
import kotlin.coroutines.resume

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun rememberVideoDecoder(context:android.content.Context,remote:Boolean):ExoPlayer? {
    return remember(context,remote) {
        try {
        val builder=ExoPlayer.Builder(context)
        if(remote) AppleTallVideoCache.mediaSourceFactory(context)?.let { builder.setMediaSourceFactory(it) }
        builder.setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
        builder.build().apply {
            volume=0f
            trackSelectionParameters=trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,true).build()
            repeatMode=Player.REPEAT_MODE_ONE
        }
        } catch(_:RuntimeException) { null }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun MotionArt(localPlayer:ExoPlayer?,song: Song, local: String?, motionReady:MutableState<Boolean>, onTone:(IntArray?)->Unit) {
    val context = LocalContext.current.applicationContext
    var foreground by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        foreground=true
        onPauseOrDispose { foreground=false }
    }
    if (!foreground) return
    if(local!=null) {
        if(localPlayer!=null) ArtworkLoop(local,false,motionReady,onTone,localPlayer)
        return
    }
    val url by produceState<String?>(null,song) {
        try {
            val found = AppleMusicAnimatedArtworkLoader.loadAnimatedArtworkUrl(context,song)
            if(found!=null) AppleTallVideoCache.prepare(context)
            value=found
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) { value=null }
    }
    url?.let { ArtworkLoop(it,true,motionReady,onTone) }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun ArtworkLoop(stream:String, remote:Boolean, motionReady:MutableState<Boolean>, onTone:(IntArray?)->Unit,shared:ExoPlayer?=null) {
    val context=LocalContext.current.applicationContext
    val player=shared ?: rememberVideoDecoder(context,remote) ?: return
    var ratio by remember { mutableFloatStateOf(0f) }
    var ready by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener=object:Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if(videoSize.height>0) ratio=videoSize.width*videoSize.pixelWidthHeightRatio/videoSize.height
            }
            override fun onRenderedFirstFrame() { ready=true }
            override fun onPlayerError(error:PlaybackException) {
                ready=false
                if(remote) AppleMusicAnimatedArtworkLoader.nextPlaybackUrl(stream)
            }
        }
        player.addListener(listener)
        val item=MediaItem.Builder().setUri(stream)
        if(stream.substringBefore('?').endsWith(".m3u8",true)) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        try {
        player.setMediaItem(item.build())
        player.playWhenReady=true
        player.prepare()
        } catch(_:RuntimeException) { ready=false }
        onDispose {
            player.removeListener(listener)
            player.clearVideoSurface()
            if(shared==null) player.release() else player.stop()
        }
    }
    var texture by remember { mutableStateOf<TextureView?>(null) }
    val publish by rememberUpdatedState(onTone)
    DisposableEffect(player,ready,motionReady) {
        motionReady.value=ready
        onDispose { motionReady.value=false; publish(null) }
    }
    LaunchedEffect(ready,texture) {
        val view=texture ?: return@LaunchedEffect
        if(!ready) return@LaunchedEffect
        val frame=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888)
        val pixels=IntArray(1024)
        val handler=android.os.Handler(android.os.Looper.getMainLooper())
        var last:IntArray?=null
        while(isActive) {
            val start=android.os.SystemClock.elapsedRealtime()
            try {
                if(view.isShown && view.sampleArtwork(frame,handler)!=null) {
                    val aspect=if(ratio>0 && view.width>0) ratio*view.height/view.width else 1f
                    val next=withContext(Dispatchers.Default) {
                        frame.getPixels(pixels,0,32,0,0,32,32)
                        artworkSample(pixels,maxOf(1f,aspect),maxOf(1f,1f/aspect))
                    }
                    if(!next.contentEquals(last)) { last=next; publish(next) }
                }
            } catch(e:CancellationException) { throw e }
            catch(_:RuntimeException) { /* Surface was replaced during a copy. */ }
            // One outstanding copy at most. Back off if the GPU is busy.
            val cost=android.os.SystemClock.elapsedRealtime()-start
            delay(if(cost>32) 100L else 64L-cost)
        }
    }
    val matrix=remember { android.graphics.Matrix() }
    fun crop(view:TextureView, aspect:Float) {
        if(view.width<=0 || view.height<=0 || aspect<=0f) return
        val scale=aspect*view.height/view.width
        view.setTransform(matrix.apply {
            setScale(maxOf(1f,scale),maxOf(1f,1f/scale),view.width/2f,view.height/2f)
        })
    }
    AndroidView(factory={ ctx ->
        TextureView(ctx).apply {
            addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> crop(this,ratio) }
            alpha=0f
            texture=this
            try { player.setVideoTextureView(this) } catch(_:IllegalStateException) { ready=false }
        }
    },modifier=Modifier.fillMaxSize(),update={ view ->
        if(view.tag!=ratio) {
            view.tag=ratio
            crop(view,ratio)
        }
        if(ready && view.alpha==0f) view.animate().alpha(1f).setDuration(140).start()
        if(!ready) { view.animate().cancel();view.alpha=0f }
    })
}

// Copy asynchronously from the decoder surface; never read a full-size bitmap on the UI thread.
private suspend fun TextureView.sampleArtwork(bitmap:Bitmap,handler:android.os.Handler):Bitmap? {
    if(!isAvailable || !isAttachedToWindow) return null
    val input=surfaceTexture ?: return null
    val surface=android.view.Surface(input)
    if(!surface.isValid) { surface.release();return null }

    return suspendCancellableCoroutine { continuation ->
        try {
            PixelCopy.request(surface,bitmap,{ result ->
                surface.release()
                if(continuation.isActive) continuation.resume(if(result==PixelCopy.SUCCESS) bitmap else null)
            },handler)
        } catch(_:RuntimeException) {
            surface.release()
            continuation.resume(null)
        }
    }
}
