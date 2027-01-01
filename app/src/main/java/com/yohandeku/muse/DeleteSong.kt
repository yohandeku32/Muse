package com.yohandeku.muse

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import org.json.JSONArray

private fun Context.forgetTrack(id:String) {
    val prefs=getSharedPreferences("muse",0)
    val recent=prefs.getString("recent","").orEmpty().split('|').filterNot { it==id }
    prefs.edit().remove(id).remove("clip$id").putString("recent",recent.joinToString("|")).apply()
    val lists=getSharedPreferences("songPlaylists",0)
    val edit=lists.edit()
    for((name,value) in lists.all) {
        val entries=runCatching { JSONArray(value as String) }.getOrNull() ?: continue
        val count=entries.length()
        for(i in count-1 downTo 0) if(entries.optString(i)==id) entries.remove(i)
        if(entries.length()!=count) edit.putString(name,entries.toString())
    }
    edit.apply()
}

// Keep the request outside the player: a MediaStore observer can remove the last
// song and dispose the entire player before Android returns the confirmation.
@Composable internal fun rememberDeleteSong(refresh:()->Unit):(Song)->Unit {
    val context=LocalContext.current
    val resolver=context.contentResolver
    val scope=rememberCoroutineScope()
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<Song?>(null) }
    fun finish(ok:Boolean) {
        val id=pending ?: return
        pending=null
        if(ok) context.forgetTrack(id)
        refresh()
        Toast.makeText(context,if(ok) "Song deleted" else "Could not delete this song",Toast.LENGTH_SHORT).show()
    }
    suspend fun deleteQ(uri:Uri)=withContext(Dispatchers.IO) { resolver.delete(uri,null,null)>0 }
    val approval=rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val uri=pending?.let(Uri::parse) ?: return@rememberLauncherForActivityResult
        if(result.resultCode!=Activity.RESULT_OK) pending=null
        else if(Build.VERSION.SDK_INT>=30) finish(true)
        else scope.launch {
            try { finish(deleteQ(uri)) }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) { finish(false) }
        }
    }
    fun request(song:Song) {
        if(pending!=null) return
        pending=song.uri.toString()
        scope.launch {
            try {
                if(Build.VERSION.SDK_INT>=30) {
                    val intent=withContext(Dispatchers.IO) {
                        val volume=resolver.query(song.uri,arrayOf("volume_name"),null,null,null)?.use {
                            if(it.moveToFirst()) it.getString(0) else null
                        } ?: error("Song unavailable")
                        val uri=ContentUris.withAppendedId(MediaStore.Audio.Media.getContentUri(volume),ContentUris.parseId(song.uri))
                        MediaStore.createDeleteRequest(resolver,listOf(uri))
                    }
                    approval.launch(IntentSenderRequest.Builder(intent).build())
                } else {
                    try { finish(deleteQ(song.uri)) }
                    catch(e:RecoverableSecurityException) {
                        approval.launch(IntentSenderRequest.Builder(e.userAction.actionIntent).build())
                    }
                }
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { finish(false) }
        }
    }
    prompt?.let { song ->
        AlertDialog(onDismissRequest={prompt=null},title={Text("Delete from device?")},
            text={Text("Permanently delete “${song.title}” by ${song.artist} from storage?")},
            confirmButton={TextButton(onClick={prompt=null;request(song)}) { Text("Delete") }},
            dismissButton={TextButton(onClick={prompt=null}) { Text("Cancel") }})
    }
    return { song -> if(Build.VERSION.SDK_INT>=30) request(song) else prompt=song }
}
