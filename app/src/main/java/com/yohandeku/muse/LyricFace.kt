package com.yohandeku.muse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.yohandeku32.nusamusic.data.*
import com.yohandeku32.nusamusic.ui.SyncedLyricsView
import com.yohandeku32.nusamusic.ui.rememberLyricsFramePlayback
import kotlinx.coroutines.*

// Keep Muse's flip and playback session. Nusa owns the lyric clock, layout and painting.
@Composable
internal fun LyricFace(song: Song, player: Player, modifier: Modifier) {
    val context = LocalContext.current.applicationContext
    val data by produceState<SongLyrics?>(null,song.uri,song.revisionKey) {
        value = withContext(Dispatchers.IO) {
            try { loadEmbedded(context,song) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { SongLyrics(StoredLyrics("", "embedded"), null) }
        }
    }
    val fontSize = 32f
    // Both lyric layouts already inset text by 16 dp. Keep the backdrop edge to edge.
    Box(modifier.background(Color.Black.copy(alpha=.47f)).padding(horizontal=8.dp),
        contentAlignment=Alignment.Center) {
        val entry = data
        val synced = entry?.synced
        when {
            entry == null -> CircularProgressIndicator(Modifier.size(24.dp),color=Color.White,strokeWidth=2.dp)
            synced != null -> key(song.uri, synced) {
                var playing by remember(player) { mutableStateOf(player.isPlaying) }
                var epoch by remember(player) { mutableIntStateOf(0) }
                val position = remember(player) { mutableLongStateOf(player.currentPosition) }
                DisposableEffect(player) {
                    val listener = object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            position.longValue=player.currentPosition
                            playing=isPlaying
                        }
                        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo,
                            newPosition: Player.PositionInfo, reason: Int) {
                            position.longValue=newPosition.positionMs
                            epoch++
                        }
                    }
                    player.addListener(listener)
                    onDispose { player.removeListener(listener) }
                }
                val playback = rememberLyricsFramePlayback(song.uri.toString(),position,
                    { player.currentPosition }, { epoch }, playing, epoch)
                SyncedLyricsView(synced,playback.position,true,rememberLazyListState(),playback.motion,
                    onSeek={ player.seekTo(it.start.toLong().coerceAtLeast(0L)) },
                    fontSize=fontSize,modifier=Modifier.fillMaxSize(),
                    inferredEnds=entry.inferredEnds,duetRightLines=entry.duetRightLines,
                    pronunciations=entry.pronunciations)
            }
            entry.stored.plain -> {
                val lines = remember(entry) { entry.stored.content.lines() }
                LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=16.dp,vertical=20.dp)) {
                    items(lines) { line ->
                        Text(line,color=Color.White.copy(alpha=.85f),fontSize=fontSize.sp,
                            lineHeight=(fontSize*1.25f).sp,fontWeight=FontWeight.Bold)
                    }
                }
            }
            else -> Text("No embedded lyrics",color=Color.White)
        }
    }
}
