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
import kotlinx.coroutines.CancellationException

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun MotionArt(song: Song, local: String?) {
    val context = LocalContext.current.applicationContext
    var foreground by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        foreground=true
        onPauseOrDispose { foreground=false }
    }
    if (!foreground) return
    if(local!=null) {
        ArtworkLoop(local,false)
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
    url?.let { ArtworkLoop(it,true) }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun ArtworkLoop(stream:String, remote:Boolean) { 
    val context=LocalContext.current.applicationContext
    val player=remember(stream) {
        val builder=ExoPlayer.Builder(context)
        if(remote) AppleTallVideoCache.mediaSourceFactory(context)?.let { builder.setMediaSourceFactory(it) }
        builder.setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
        builder.build().apply {
            volume=0f
            trackSelectionParameters=trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,true).build()
            repeatMode=Player.REPEAT_MODE_ONE
        }
    }
    var ratio by remember { mutableFloatStateOf(0f) }
    var ready by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        player.addListener(object:Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if(videoSize.height>0) ratio=videoSize.width*videoSize.pixelWidthHeightRatio/videoSize.height
            }
            override fun onRenderedFirstFrame() { ready=true }
            override fun onPlayerError(error:PlaybackException) {
                ready=false
                if(remote) AppleMusicAnimatedArtworkLoader.nextPlaybackUrl(stream)
            }
        })
        val item=MediaItem.Builder().setUri(stream)
        if(stream.substringBefore('?').endsWith(".m3u8",true)) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        player.setMediaItem(item.build())
        player.playWhenReady=true
        player.prepare()
        onDispose { player.release() }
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
            player.setVideoTextureView(this)
        }
    },modifier=Modifier.fillMaxSize(),update={ view ->
        if(view.tag!=ratio) {
            view.tag=ratio
            crop(view,ratio)
        }
        if(ready && view.alpha==0f) view.animate().alpha(1f).setDuration(240).start()
        if(!ready) { view.animate().cancel();view.alpha=0f }
    })
}
