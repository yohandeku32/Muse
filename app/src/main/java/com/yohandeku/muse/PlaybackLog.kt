package com.yohandeku.muse

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.*
import androidx.media3.common.Player
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlinx.coroutines.asCoroutineDispatcher

// Only structured events from Muse. Never persist file names, URIs or raw exception messages.
internal object PlaybackLog {
    private val io=Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope=CoroutineScope(SupervisorJob()+io)
    @Volatile private var dir:File?=null
    private fun stamp()=java.time.LocalDateTime.now().toString().take(23)
    private fun header()="Muse ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL}"
    private fun trace(t:Throwable)=generateSequence(t) { it.cause }.take(4).joinToString(" <- ") {
        it.javaClass.name+" "+it.stackTrace.take(4).joinToString(" ") { f -> "${f.className}.${f.methodName}:${f.lineNumber}" }
    }.take(2400)

    @Synchronized fun install(context:Context) {
        if(dir!=null) return
        val root=context.applicationContext.noBackupFilesDir
        dir=root
        val previous=Thread.getDefaultUncaughtExceptionHandler()
        if(previous!=null) Thread.setDefaultUncaughtExceptionHandler { thread,error ->
            try {
                File(root,"last-crash.txt").writeText("${stamp()} ${header()} CRASH "+trace(error))
            } catch(_:Throwable) {
                // Always forward to Android's crash handler.
            } finally { previous.uncaughtException(thread,error) }
        }
        record("START "+header())
        if(Build.VERSION.SDK_INT>=30) scope.launch {
            runCatching {
                val manager=context.applicationContext.getSystemService(android.app.ActivityManager::class.java)
                val exit=manager?.getHistoricalProcessExitReasons(null,0,1)?.firstOrNull()
                if(exit!=null) record("PREVIOUS_EXIT timeMs=${exit.timestamp} reason=${exit.reason} status=${exit.status}")
            }
        }
    }

    fun record(event:String,p:Player?=null,error:Throwable?=null) {
        val root=dir ?: return
        val state=if(p==null) "" else {
            val status=when(p.playbackState) {
                Player.STATE_READY -> "READY"
                Player.STATE_BUFFERING -> "BUFFERING"
                Player.STATE_ENDED -> "ENDED"
                else -> "IDLE"
            }
            " $status index=${p.currentMediaItemIndex} ms=${p.currentPosition} requested=${p.playWhenReady} playing=${p.isPlaying} suppression=${p.playbackSuppressionReason}"
        }
        val line="${stamp()} $event$state"
        scope.launch {
            runCatching {
                val file=File(root,"playback.log")
                if(file.length()>32768) file.renameTo(File(root,"previous.log"))
                if(error!=null) File(root,"last-error.txt").writeText(line+" "+trace(error))
                file.appendText(line+"\n")
            }
        }
    }

    suspend fun report(clear:Boolean=false)=withContext(io) {
        val root=checkNotNull(dir)
        val files=listOf("last-crash.txt","last-error.txt","previous.log","playback.log").map { File(root,it) }
        runCatching {
            if(clear) files.forEach { if(it.exists()) check(it.delete()) }
            val lines=files.filter { it.exists() }.map { it.readText() }
            header()+"\n"+lines.joinToString("\n").ifBlank { "No events" }
        }.getOrDefault("Unable to access playback log")
    }
}

@Composable internal fun PlaybackLogDialog(close:()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var report by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { report=PlaybackLog.report() }
    AlertDialog(onDismissRequest=close,title={ Text("Playback log") },text={
        Column {
            Text("Stored on this device. Copy to share manually.",fontSize=13.sp)
            Spacer(Modifier.height(10.dp))
            Text(report,Modifier.fillMaxWidth().heightIn(max=330.dp).verticalScroll(rememberScrollState()),
                fontFamily=FontFamily.Monospace,fontSize=11.sp,lineHeight=15.sp)
            Row {
                TextButton(onClick={ confirm=true }) { Text("Clear") }
                TextButton(onClick={ scope.launch { report=PlaybackLog.report();copied=false } }) { Text("Refresh") }
            }
        }
    },confirmButton={
        TextButton(enabled=report.isNotEmpty(),onClick={
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Muse",report))
            copied=true
        }) { Text(if(copied) "Copied" else "Copy log") }
    },dismissButton={ TextButton(onClick=close) { Text("Close") } })
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("Clear playback log?")},
        confirmButton={TextButton(onClick={
            confirm=false
            scope.launch { report=PlaybackLog.report(true);copied=false }
        }) { Text("Clear log") }},
        dismissButton={TextButton(onClick={confirm=false}) { Text("Cancel") }})
}
