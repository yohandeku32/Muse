package com.yohandeku.muse

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.*

internal fun artistCandidates(names:Sequence<String>)=names.map { it.trim() }
    .filter { ArtistNameUtils.cacheKey(it) !in setOf("", "unknown", "<unknown>", "unknown artist") }
    .distinctBy { ArtistNameUtils.cacheKey(it) }
    .take(APPLE_ARTIST_PREFETCH_LIMIT).toList()

@Composable internal fun PrefetchArtists(library:List<Song>,enabled:Boolean) {
    if(!enabled) return
    val context=LocalContext.current.applicationContext
    var visible by remember { mutableStateOf(false) }
    LifecycleStartEffect(Unit) {
        visible=true
        onStopOrDispose { visible=false }
    }
    LaunchedEffect(library,visible) {
        if(!visible) return@LaunchedEffect
        delay(2200)
        withContext(Dispatchers.IO) {
            val names=artistCandidates(library.asSequence().map { it.artist })
            for(name in names) {
                ensureActive()
                try {
                    if(!AppleArtistPortraitLoader.ready(context,name)) {
                        AppleArtistPortraitLoader.load(context,name)
                        delay(500)
                    }
                    ensureActive()
                    if(!ArtistLogoLoader.ready(context,name)) {
                        ArtistLogoLoader.load(context,name)
                        delay(700)
                    }
                } catch(e:CancellationException) { throw e }
                catch(_:Exception) { delay(1500) }
            }
        }
    }
}
