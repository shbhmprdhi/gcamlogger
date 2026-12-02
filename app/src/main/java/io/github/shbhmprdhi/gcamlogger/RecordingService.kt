package io.github.shbhmprdhi.gcamlogger

import android.app.*
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import java.io.File

object TestPlan {
    val stock = listOf(
        "Main 1x daylight: capture three detailed photos",
        "Main HDR: capture three high-contrast scenes",
        "Ultrawide: capture the same scene three times",
        "Telemacro: photograph fine detail at several distances",
        "Front: capture a well-lit portrait",
        "64 MP: capture three detailed photos with steady phone",
        "Night: photograph a static low-light scene",
        "Pro RAW: capture DNG at several ISO values if offered",
        "1080p 30: record ten seconds, pan slowly",
        "1080p 60: repeat if offered",
        "4K 30: record ten seconds, pan slowly",
        "Slow motion: record moving subject at each available FPS",
        "Stabilization: record a short walk with available modes",
        "Time lapse: record a short scene if offered",
        "EIS off: record controlled motion if selectable",
        "EIS on: repeat the same motion and framing"
    )
    val bsg = listOf("Main 1x: matching daylight photos", "HDR+ Enhanced: matching high contrast photos", "Ultrawide: matching photos", "Telemacro: matching fine detail", "Front: matching portrait", "Night Sight: matching low light", "RAW: capture if available", "1080p30: ten-second clip", "1080p60: try session 32772 only if supported; record clip", "4K30: ten-second clip", "Slow motion: each supported FPS", "EIS off: controlled motion clip", "EIS on: repeat the same motion and framing", "Export BSG XML and retain original media")
}
class RecordingService : Service() {
    companion object {
        @Volatile var active=false
            private set
        @Volatile var comprehensive=false
            private set
        @Volatile var externalActive=false
            private set
        @Volatile var ready=false
            private set
        @Volatile var stopping=false
            private set
        @Volatile var state="Idle"
        @Volatile var guideText=""
        @Volatile var nativeTask=false
        @Volatile var pauseRequested=false
    }
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var job:Job?=null
    private var folder:File?=null
    private var step=0
    private var guided=false
    private var plan=TestPlan.stock
    private var wizardTask=""
    private var skipped=0
    private var confirmed=0
    private var endReason="paused"
    private fun mark(value:String){
        folder?.resolve("timeline.tsv")?.appendText(System.currentTimeMillis().toString()+"\t"+wizardTask+"\t"+step+"\t"+value+"\n")
    }
    private fun stepKey(index:Int)=wizardTask+"-step-"+index
    private fun advanceResolved(){
        if(wizardTask.isNotBlank()) {
            val states=Calibration.statuses(this)
            while(step<plan.size&&CalibrationRun.terminal(states[stepKey(step)]))step++
        }
    }
    private fun finishGuide(){
        if(!externalActive)return
        if(wizardTask.isNotBlank()){
            val states=Calibration.statuses(this)
            val done=(plan.indices).count{states[stepKey(it)]=="user_confirmed"}
            val skip=(plan.indices).count{states[stepKey(it)]=="skipped"}
            val outcome=if(done+skip<plan.size)"partial" else if(skip>0)"user_confirmed_with_skips" else "user_confirmed"
            Calibration.record(this,wizardTask,outcome,folder?.name.orEmpty(),"Confirmed $done; skipped $skip; planned "+plan.size)
        }
        mark("guide ended")
        externalActive=false;guided=false;wizardTask="";guideText=""
    }
    private fun startGuide(intent:Intent){
        if(externalActive||stopping||nativeTask||!ready)return
        wizardTask=intent.getStringExtra("wizardTask").orEmpty()
        plan=if(intent.getStringExtra("cameraApp")=="bsg")TestPlan.bsg else TestPlan.stock
        guided=intent.getBooleanExtra("guided",false)
        skipped=0;confirmed=0;step=0;externalActive=true
        if(wizardTask.isNotBlank()){
            val states=Calibration.statuses(this)
            // Resume unresolved substeps. If all resolved, retry skipped steps or explicitly repeat all.
            if(plan.indices.all{CalibrationRun.terminal(states[stepKey(it)])}){
                val retry=plan.indices.filter{states[stepKey(it)]=="skipped"}
                (if(retry.isEmpty())plan.indices.toList() else retry).forEach{Calibration.record(this,stepKey(it),"pending",detail="Retry requested")}
            }
            Calibration.record(this,wizardTask,"in_progress",folder?.name.orEmpty())
            advanceResolved()
        }
        mark("guide started: "+plan.getOrNull(step).orEmpty())
        refresh()
        GuideCue.announce(this,if(plan==TestPlan.bsg)"Open BSG GCam. "+plan.getOrNull(step).orEmpty() else "Open Mi Camera. "+plan.getOrNull(step).orEmpty())
    }
    private fun notification():Notification{
        val open=PendingIntent.getActivity(this,1,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("openWizard",comprehensive),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun action(s:String,n:Int)=PendingIntent.getService(this,n,Intent(this,RecordingService::class.java).setAction(s),PendingIntent.FLAG_IMMUTABLE)
        val guide=when{
            stopping->"Saving the last log segment"
            externalActive&&guided->plan.getOrNull(step)?.let{"${if(plan==TestPlan.bsg)"BSG" else "Mi Camera"} · ${step+1}/${plan.size} · $it"}?:"Checklist complete"
            externalActive->"Use your camera; mark mode changes"
            nativeTask->"Native camera acquisition · return to GCamLogger"
            else->"Calibration logging active · return to Wizard for next test"
        }
        guideText=guide
        val builder=NotificationCompat.Builder(this,"capture").setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(if(comprehensive)"GCamLogger · calibration" else "GCamLogger · camera tests")
            .setContentText(guide).setStyle(NotificationCompat.BigTextStyle().bigText(guide)).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
        if(!stopping&&externalActive){
            builder.addAction(0,if(guided)"Done / next" else "Mark",action("mark",2))
            if(guided)builder.addAction(0,"Skip",action("skip",3))
            builder.addAction(0,if(comprehensive)"End test" else "Stop",action(if(comprehensive)"end-guide" else "stop",4))
        }else if(!stopping){
            builder.addAction(0,if(comprehensive)"Pause" else "Stop",action("stop",4))
        }
        return builder.build()
    }
    private fun refresh(){getSystemService(NotificationManager::class.java).notify(10,notification())}
    override fun onCreate(){
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("capture","Camera logging",NotificationManager.IMPORTANCE_LOW))
    }
    private fun requestStop(reason:String){
        if(!active||stopping)return
        pauseRequested=true
        endReason=reason
        if(nativeTask){state="Pause requested · finishing native test";refresh();return}
        stopNow()
    }
    private fun stopNow(){
        if(stopping)return
        finishGuide()
        stopping=true;ready=false;state="Saving logs";mark("stop: "+endReason);refresh()
        // The worker observes stopping at the next boundary; it always reaches its final drain.
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        when(intent?.action){
            "stop"->{requestStop("paused");return START_NOT_STICKY}
            "finish"->{requestStop("finished");return START_NOT_STICKY}
            "native-ended"->{if(active&&pauseRequested)stopNow() else if(active)refresh();return START_NOT_STICKY}
            "end-guide"->{finishGuide();refresh();return START_NOT_STICKY}
            "guide"->{if(active&&comprehensive&&intent!=null)startGuide(intent);return START_NOT_STICKY}
            "mark","skip"->{
                if(active&&externalActive&&!stopping&&(!guided||step<plan.size)){
                    val skip=intent.action=="skip"
                    mark(if(skip)"skipped" else "user confirmed")
                    if(guided){
                        if(skip)skipped++ else confirmed++
                        if(wizardTask.isNotBlank())Calibration.record(this,stepKey(step),if(skip)"skipped" else "user_confirmed",folder?.name.orEmpty(),plan[step])
                        step++;advanceResolved()
                        if(step>=plan.size){GuideCue.announce(this,"Camera tests complete. Return to GCamLogger.");finishGuide();if(!comprehensive){requestStop("paused");return START_NOT_STICKY}}
                        else {mark(plan[step]);GuideCue.announce(this,plan[step])}
                    }
                    refresh()
                }
                return START_NOT_STICKY
            }
        }
        if(active)return START_NOT_STICKY
        comprehensive=intent?.getBooleanExtra("comprehensive",false)==true
        if(!UsbBridge.verified||(comprehensive&&CalibrationRun.id(this).isBlank())){stopSelf();return START_NOT_STICKY}
        pauseRequested=false;stopping=false;ready=false;nativeTask=false;endReason="paused"
        folder=Diagnostics.session(this,if(comprehensive)"continuous-log" else "live")
        active=true;state="Recording";externalActive=false;guided=false;wizardTask=""
        startForeground(10,notification())
        if(comprehensive)CalibrationRun.setState(this,"running",folder!!.name)
        val initialGuide=if(comprehensive)null else intent
        val dir=folder!!
        mark("started")
        job=scope.launch {
            var failed=false
            var chunk=0
            try{
                UsbBridge.shell("bridge log start")
                dir.resolve("watch-start.txt").writeText(Diagnostics.redact(UsbBridge.shell("cmd media.camera watch start -m 3a")))
                withContext(Dispatchers.Main){if(!stopping){ready=true;initialGuide?.let{startGuide(it)};refresh()}}
                while(isActive&&!stopping){
                    val stamp=System.currentTimeMillis()
                    val logs=UsbBridge.shell("logcat -d -t 700 -v epoch -s CameraService Camera3-Device CamX CHI QCamera MiuiCamera MediaCodec CCodec AndroidRuntime",2_000_000)
                    val snapshot=UsbBridge.shell("dumpsys media.camera",1_000_000)
                    val watch=UsbBridge.shell("cmd media.camera watch dump",500_000)
                    val base=String.format(java.util.Locale.ROOT,"%06d-%d",chunk++,stamp)
                    dir.resolve(base+"-logcat.txt").writeText(Diagnostics.redact(logs))
                    dir.resolve(base+"-camera.txt").writeText(Diagnostics.redact(snapshot))
                    dir.resolve(base+"-watch.txt").writeText(Diagnostics.redact(watch))
                    if(listOf(logs,snapshot,watch).any{it.contains("[OUTPUT LIMIT]")||it.contains("[DROPPED LOG LINES")||it.contains("[LOGCAT NOT RUNNING]")||it.contains("[TIMEOUT: PARTIAL OUTPUT]")})dir.resolve("collection-warnings.txt").appendText("$stamp · truncated or unavailable diagnostic output\n")
                    if(dir.walkTopDown().filter{it.isFile}.sumOf{it.length()}>200_000_000L||dir.usableSpace<100_000_000L)error("Log segment storage limit reached; pause and resume after checking storage")
                    repeat(8){if(!stopping)delay(1000)}
                }
            }catch(e:Exception){
                if(e !is CancellationException){failed=true;dir.resolve("error.txt").writeText(e.toString())}
            }finally{
                withContext(NonCancellable){
                    val finalOk=runCatching{val logs=UsbBridge.shell("bridge log stop",2_000_000,5);dir.resolve("final-logcat.txt").writeText(Diagnostics.redact(logs));!logs.contains("[OUTPUT LIMIT]")&&!logs.contains("[DROPPED LOG LINES")&&!logs.contains("[LOGCAT NOT RUNNING]")}.getOrDefault(false)
                    runCatching{UsbBridge.shell("cmd media.camera watch stop",10000,5)}
                    runCatching{dir.resolve("segment-status.json").writeText(org.json.JSONObject().put("endedEpochMs",System.currentTimeMillis()).put("finalDrainSucceeded",finalOk).put("reason",if(failed)"interrupted" else endReason).toString())}
                    withContext(Dispatchers.Main){
                        runCatching{finishGuide()}
                        if(comprehensive)CalibrationRun.setState(this@RecordingService,if(failed||!finalOk)"interrupted" else endReason,dir.name)
                        active=false;comprehensive=false;externalActive=false;stopping=false;ready=false;pauseRequested=false;guideText=""
                        state=if(failed||!finalOk)"Interrupted — reconnect and resume" else "Stopped"
                        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }
    override fun onTimeout(startId:Int,fgsType:Int){
        if(comprehensive)CalibrationRun.setState(this,"interrupted","Android foreground-service time limit")
        mark("system foreground-service timeout; partial data retained")
        endReason="interrupted";job?.cancel();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()
    }
    override fun onDestroy(){
        if(active){
            if(comprehensive)CalibrationRun.setState(this,"interrupted","Service destroyed before clean stop")
            runCatching{finishGuide()};job?.cancel()
            active=false;comprehensive=false;externalActive=false;stopping=false;ready=false;pauseRequested=true
        }
        guideText="";super.onDestroy()
    }
    override fun onBind(intent:Intent?):IBinder?=null
}
