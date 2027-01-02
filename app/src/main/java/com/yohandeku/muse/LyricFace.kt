package com.yohandeku.muse

import android.os.Build
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.media3.common.Player
import kotlinx.coroutines.*

@Composable
internal fun LyricFace(song: Song, player: Player, modifier: Modifier) {
    val context = LocalContext.current.applicationContext
    val data by produceState<List<Verse>?>(null,song.uri,song.revisionKey) {
        value = withContext(Dispatchers.IO) {
            try { readVerses(context,song) } catch (e: Exception) {
                if (e is CancellationException) throw e
                emptyList()
            }
        }
    }
    BoxWithConstraints(modifier.background(Color.Black.copy(alpha=.47f)),contentAlignment=Alignment.Center) {
        val rows = data
        if (rows.isNullOrEmpty()) {
            Text(if (rows == null) "Loading lyrics…" else "No embedded lyrics",color=Color.White)
        } else {
            val synced = rows.first().ms >= 0
            var active by remember(rows) { mutableIntStateOf(if (synced) rows.activeAt(player.currentPosition) else -1) }
            val list = rememberLazyListState(active.coerceAtLeast(0))
            if (synced) {
                LaunchedEffect(rows,player) {
                    while (isActive) {
                        val now = player.currentPosition
                        active = rows.activeAt(now)
                        val next = rows.getOrNull(active+1)?.ms
                        delay(if (player.isPlaying && next != null) (next-now).coerceIn(16L,150L) else 200L)
                    }
                }
                LaunchedEffect(active) {
                    if (active >= 0) {
                        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == active }
                        if (item == null) list.scrollToItem(active)
                        else list.animateScrollBy(item.offset.toFloat(),tween(480,easing=FastOutSlowInEasing))
                    }
                }
            }
            val fade = remember { Brush.verticalGradient(0f to Color.Transparent,.17f to Color.White,
                .79f to Color.White,1f to Color.Transparent) }
            val blur = remember { if (Build.VERSION.SDK_INT >= 31)
                BlurEffect(1.9f,1.9f,TileMode.Decal) else null }
            LazyColumn(state=list,userScrollEnabled=!synced,
                contentPadding=PaddingValues(horizontal=22.dp,vertical=maxHeight*(if(synced) .42f else .18f)),
                modifier=Modifier.fillMaxSize().graphicsLayer { compositingStrategy=CompositingStrategy.Offscreen }
                    .drawWithContent { drawContent(); drawRect(fade,blendMode=BlendMode.DstIn) }) {
                itemsIndexed(rows) { index,row ->
                    val focus = animateFloatAsState(if (!synced || active==index) 1f else 0f,tween(350),label="Lyric focus")
                    Text(row.text,Modifier.fillMaxWidth().graphicsLayer {
                        alpha=.4f+.6f*focus.value
                        renderEffect=if (focus.value<.08f) blur else null
                    }.padding(vertical=13.dp),color=Color.White,fontSize=30.sp,lineHeight=36.sp,fontWeight=FontWeight.Bold)
                }
                if (synced) item { Spacer(Modifier.height(80.dp)) }
            }
        }
    }
}
