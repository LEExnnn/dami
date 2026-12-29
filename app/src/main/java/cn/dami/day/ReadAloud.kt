package cn.dami.day

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import java.util.Locale

/** This is a user-operated accessibility control. Only read fixed instructions or a structured summary, never family notes. */
class Reader(private val context: Context) {
    private var engine: TextToSpeech?=null
    private val main=Handler(Looper.getMainLooper())
    private var request=""
    var reading by mutableStateOf(false)
        private set

    fun stop() {
        request=""
        reading=false
        engine?.run { stop(); shutdown() }
        engine=null
        main.removeCallbacksAndMessages(null)
    }
    private fun result(id: String,failed: Boolean) {
        main.post {
            if(id==request) {
                stop()
                if(failed) Toast.makeText(context,"请在手机的文字转语音设置中安装离线普通话语音。",Toast.LENGTH_LONG).show()
            }
        }
    }
    fun toggle(text: String) {
        if(reading) return stop()
        reading=true
        val id=uid()
        request=id
        fun begin(ok: Int) {
            if(request!=id) return
            val t=engine
            if(ok!=TextToSpeech.SUCCESS || t==null) return result(id,true)
            val voice=runCatching{ t.voices?.filter { v ->
                v.locale.language==Locale.CHINA.language && v.locale.country in listOf("CN","") &&
                    !v.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in v.features.orEmpty()
            }?.maxByOrNull { it.quality } }.getOrNull()
            if(voice==null || t.setVoice(voice)!=TextToSpeech.SUCCESS) return result(id,true)
            t.setSpeechRate(.92f)
            t.setOnUtteranceProgressListener(object: UtteranceProgressListener(){
                override fun onStart(utteranceId: String) {}
                override fun onDone(utteranceId: String) = result(utteranceId,false)
                @Deprecated("API 21")
                override fun onError(utteranceId: String) = result(utteranceId,true)
            })
            val words=text
            if(t.speak(words,TextToSpeech.QUEUE_FLUSH,null,id)==TextToSpeech.ERROR) result(id,true)
        }
        try {
            engine=TextToSpeech(context){ status -> main.post { begin(status) } }
            main.postDelayed({if(request==id) stop()},120_000)
        } catch(_:Exception) { result(id,true) }
    }
}

@Composable fun Listen(ui: Ui,text: String,label:String="听一听") {
    val reader=ui.activity.reader
    Row(Modifier.heightIn(min=48.dp).clip(Rounded).clickable { reader.toggle(text) }.padding(horizontal=5.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Pic(if(reader.reading) Icons.Rounded.StopCircle else Icons.AutoMirrored.Rounded.VolumeUp,Pine,22)
        GapW(5)
        Words(if(reader.reading) "停止" else label,17,Pine,true)
    }
}
