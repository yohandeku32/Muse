package com.yohandeku.muse

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.*

internal fun artistCandidates(names:Sequence<String>)=names.map { it.trim() }
    .filter { ArtistNameUtils.cacheKey(it) !in setOf("", "unknown", "<unknown>", "unknown artist","artis tidak dikenal") }
    .distinctBy { ArtistNameUtils.cacheKey(it) }.toList()

internal data class ArtistAssets(val photo:Boolean,val logo:Boolean) {
    val available get()=photo || logo
}
internal data class ArtistProgress(
    val total:Int=0,val saved:Int=0,val photos:Int=0,val logos:Int=0,
    val checked:Int=0,val current:String?=null,val counting:Boolean=true
) {
    fun update(old:ArtistAssets,new:ArtistAssets):ArtistProgress {
        fun delta(a:Boolean,b:Boolean)=(if(b) 1 else 0)-(if(a) 1 else 0)
        return copy(saved=saved+delta(old.available,new.available),
            photos=photos+delta(old.photo,new.photo),logos=logos+delta(old.logo,new.logo))
    }
}

@Composable internal fun PrefetchArtists(library:List<Song>,enabled:Boolean):State<ArtistProgress> {
    val context=LocalContext.current.applicationContext
    var visible by remember { mutableStateOf(false) }
    LifecycleStartEffect(Unit) {
        visible=true
        onStopOrDispose { visible=false }
    }
    val status=remember(library) { mutableStateOf(ArtistProgress()) }
    LaunchedEffect(library,visible,enabled) {
        if(!visible) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val names=artistCandidates(library.asSequence().map { it.artist })
            fun assets(name:String)=ArtistAssets(AppleArtistPortraitLoader.saved(context,name),
                ArtistLogoLoader.saved(context,name))
            val empty=ArtistAssets(false,false)
            do {
                var progress=ArtistProgress(total=names.size,counting=false)
                val known=names.map { name ->
                    ensureActive()
                    assets(name).also { progress=progress.update(empty,it) }
                }
                status.value=progress
                if(!enabled || names.isEmpty()) break
                delay(1800)
                for((i,name) in names.withIndex()) {
                    ensureActive()
                    var changed=false
                    suspend fun fetch(ready:Boolean,load:suspend ()->Unit) {
                        if(ready) return
                        changed=true
                        status.value=progress.copy(current=name)
                        try { load() }
                        catch(e:CancellationException) { throw e }
                        catch(_:Exception) { delay(1000) }
                        ensureActive()
                        delay(550)
                    }
                    fetch(AppleArtistPortraitLoader.ready(context,name)) {
                        AppleArtistPortraitLoader.load(context,name)
                    }
                    fetch(ArtistLogoLoader.ready(context,name)) {
                        ArtistLogoLoader.load(context,name)
                    }
                    if(changed) progress=progress.update(known[i],assets(name))
                    progress=progress.copy(checked=i+1)
                    if(changed || i%50==49 || i==names.lastIndex) status.value=progress
                }
                // Recheck expired failures without restarting on every UI update.
                delay(5*60_000L)
            } while(isActive)
        }
    }
    return status
}
