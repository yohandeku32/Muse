package com.yohandeku.muse

import android.os.Build
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.graphics.drawscope.clipPath
import kotlin.math.abs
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
            val position = remember { mutableLongStateOf(player.currentPosition) }
            val phase = remember { Animatable(1f) }
            var distance by remember { mutableFloatStateOf(0f) }
            if (synced) {
                LaunchedEffect(rows,player) {
                    while (isActive) {
                        val now = player.currentPosition
                        position.longValue = now
                        active = rows.activeAt(now)
                        val units = rows.getOrNull(active)?.units
                        val next = rows.getOrNull(active+1)?.ms
                        when {
                            !player.isPlaying -> delay(80)
                            !units.isNullOrEmpty() && now < units.last().end -> withFrameNanos { }
                            else -> delay(((next ?: (now+120))-now).coerceIn(12L,120L))
                        }
                    }
                }
                LaunchedEffect(active) {
                    val target = active.coerceAtLeast(0)
                    val offset = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index==target }?.offset
                    if (offset==null || abs(offset)>list.layoutInfo.viewportSize.height*.65f || active<0) {
                        distance=0f
                        list.scrollToItem(target)
                    } else if (offset!=0) {
                        distance=offset.toFloat()
                        phase.snapTo(0f)
                        var moved=0f
                        try {
                            list.scroll scrollScope@ {
                                phase.animateTo(1f,tween(660,easing=LinearEasing)) {
                                    moved += this@scrollScope.scrollBy(distance*flow(value)-moved)
                                }
                            }
                        } finally { distance=0f }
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
                    val selected = !synced || active==index
                    val focus = animateFloatAsState(if (selected) 1f else 0f,
                        spring(dampingRatio=1f,stiffness=100f),label="Lyric focus")
                    val lag = ((index-active).coerceIn(-2,3)+2)*.037f
                    val effect = Modifier.fillMaxWidth().graphicsLayer {
                        val t=phase.value
                        translationY=distance*(flow(t)-flow(((t-lag)/(1f-lag)).coerceIn(0f,1f)))
                        transformOrigin=TransformOrigin(0f,.5f)
                        scaleX=.959f+.041f*focus.value
                        scaleY=scaleX
                        alpha=.38f+.62f*focus.value
                        renderEffect=if (focus.value<.08f) blur else null
                    }.padding(vertical=13.dp)
                    VerseText(row,selected,position,effect)
                }
                if (synced) item { Spacer(Modifier.height(80.dp)) }
            }
        }
    }
}

// Smooth acceleration and deceleration with zero endpoint velocity.
private fun flow(t:Float) = t*t*t*(10f+t*(-15f+6f*t))

@Composable
private fun VerseText(row: Verse, selected: Boolean, position: LongState, modifier: Modifier) {
    var layout by remember(row) { mutableStateOf<TextLayoutResult?>(null) }
    val timed = selected && row.units.isNotEmpty()
    val mask = if (!timed) Modifier else {
        val cache = remember(row,layout) { SyllableMask() }
        Modifier.graphicsLayer { compositingStrategy=CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            val result = layout ?: return@drawWithContent
            val now = position.longValue
            val unit = cache.at(row.units,now,result) ?: return@drawWithContent
            val dim = Color.Black.copy(alpha=.46f)
            cache.future?.let { drawPath(it,dim,blendMode=BlendMode.DstIn) }
            val bounds = cache.bounds
            val fraction = unit.progress(now)
            val edge = bounds.left+bounds.width*(if (cache.rtl) 1f-fraction else fraction)
            clipPath(cache.current) {
                val left = if (cache.rtl) bounds.left else edge
                val right = if (cache.rtl) edge else bounds.right
                drawRect(dim,androidx.compose.ui.geometry.Offset(left,bounds.top),
                    androidx.compose.ui.geometry.Size((right-left).coerceAtLeast(0f),bounds.height),
                    blendMode=BlendMode.DstIn)
            }
        }
    }
    Text(row.text,modifier.then(mask),color=Color.White,fontSize=30.sp,lineHeight=36.sp,
        fontWeight=FontWeight.Bold,onTextLayout={ layout=it })
}

// Keep the original shaping and ligatures. Only rebuild paths at syllable boundaries.
private class SyllableMask {
    var current = Path()
    var future: Path? = null
    var bounds = androidx.compose.ui.geometry.Rect.Zero
    var rtl = false
    private var index = -1
    fun at(units: List<Syllable>, now: Long, layout: TextLayoutResult): Syllable? {
        if (index<0 || now>=units[index].end || (index>0 && now<units[index-1].end)) {
            index=units.indexOfFirst { now<it.end }
            if (index<0) return null
            val unit=units[index]
            current=layout.getPathForRange(unit.from,unit.until)
            bounds=current.getBounds()
            rtl=layout.getBidiRunDirection(unit.from)==ResolvedTextDirection.Rtl
            val length=layout.layoutInput.text.length
            future=if (unit.until<length) layout.getPathForRange(unit.until,length) else null
        }
        return units[index]
    }
}
