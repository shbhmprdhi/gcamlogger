package io.github.shbhmprdhi.gcamlogger
import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.widget.Toast
object GuideCue {
    fun announce(context:Context,message:String){
        Handler(Looper.getMainLooper()).post{
            runCatching{Toast.makeText(context.applicationContext,message,Toast.LENGTH_LONG).show()}
            runCatching{
                val tone=ToneGenerator(AudioManager.STREAM_NOTIFICATION,65)
                tone.startTone(ToneGenerator.TONE_PROP_ACK,180)
                Handler(Looper.getMainLooper()).postDelayed({tone.release()},300)
            }
        }
    }
}
