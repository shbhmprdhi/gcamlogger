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
    companion object { @Volatile var active = false; @Volatile var state = "Idle"; @Volatile var guideText = "" }
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var job: Job? = null
    private var folder: File? = null
    private var step = 0
    private var guided = false
    private var plan = TestPlan.stock
    private var wizardTask = ""
    private var skipped = 0
    private var confirmed = 0
    private fun finishWizard(){
        if(wizardTask.isNotBlank()) Calibration.record(this,wizardTask,if(step>=plan.size && skipped==0)"user_confirmed" else "partial",folder?.name.orEmpty(),"Confirmed $confirmed; skipped $skipped; planned "+plan.size)
    }
    private fun mark(value:String) {
        folder?.resolve("timeline.tsv")?.appendText(System.currentTimeMillis().toString()+"\t"+step+"\t"+value+"\n")
    }
    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this,1,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        fun action(s:String,n:Int) = PendingIntent.getService(this,n,Intent(this,RecordingService::class.java).setAction(s),PendingIntent.FLAG_IMMUTABLE)
        val guide = if(guided) plan.getOrNull(step)?.let{"${step+1}/${plan.size} · $it"} ?: "Checklist complete — stop recording" else "Use Mi Camera or GCam; mark each mode change"
        guideText=guide
        return NotificationCompat.Builder(this,"capture").setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("GCamLogger • "+if(plan==TestPlan.bsg)"BSG tests" else "camera tests").setContentText(guide)
            .setStyle(NotificationCompat.BigTextStyle().bigText(guide)).setContentIntent(open).setOngoing(true)
            .addAction(0,if(guided) "Done / next" else "Mark",action("mark",2))
            .addAction(0,"Skip",action("skip",3)).addAction(0,"Stop",action("stop",4)).build()
    }
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("capture","Camera logging",NotificationManager.IMPORTANCE_LOW))
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        when(intent?.action) {
            "stop" -> { mark("stopped"); finishWizard(); stopSelf(); return START_NOT_STICKY }
            "mark","skip" -> {
                if(active && (!guided || step<plan.size)) {
                    if(guided){if(intent.action=="skip")skipped++ else confirmed++}
                    mark(if(intent.action=="skip") "skipped" else "user confirmed")
                    if(guided && step<plan.size) step++
                    if(guided) mark(plan.getOrNull(step) ?: "complete")
                    if(guided&&step>=plan.size)finishWizard()
                    getSystemService(NotificationManager::class.java).notify(10,notification())
                }
                return START_NOT_STICKY
            }
        }
        if(active) return START_NOT_STICKY
        guided = intent?.getBooleanExtra("guided",false) ?: false
        wizardTask=intent?.getStringExtra("wizardTask").orEmpty()
        plan=if(intent?.getStringExtra("cameraApp")=="bsg")TestPlan.bsg else TestPlan.stock
        skipped=0;confirmed=0;step=0
        folder=Diagnostics.session(this,"live")
        active=true; state="Recording"
        if(wizardTask.isNotBlank())Calibration.record(this,wizardTask,"in_progress",folder!!.name)
        startForeground(10,notification())
        mark("started"); if(guided) mark(plan.first())
        val dir=folder!!
        job=scope.launch {
            try {
                if(!UsbBridge.verified) error("ADB not verified")
                UsbBridge.shell("bridge log start")
                dir.resolve("watch-start.txt").writeText(Diagnostics.redact(UsbBridge.shell("cmd media.camera watch start -m 3a")))
                while(isActive) {
                    val stamp=System.currentTimeMillis()
                    val logs=UsbBridge.shell("logcat -d -t 700 -v epoch -s CameraService Camera3-Device CamX CHI QCamera MiuiCamera MediaCodec CCodec AndroidRuntime",500_000)
                    dir.resolve("logcat.txt").appendText("\n--- "+stamp+" ---\n"+Diagnostics.redact(logs))
                    dir.resolve("camera-snapshots.txt").appendText("\n--- "+stamp+" ---\n"+Diagnostics.redact(UsbBridge.shell("dumpsys media.camera",1_000_000)))
                    dir.resolve("tag-monitor.txt").appendText("\n--- "+stamp+" ---\n"+Diagnostics.redact(UsbBridge.shell("cmd media.camera watch dump",500_000)))
                    if(dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } > 100_000_000L) error("100 MB session limit reached")
                    delay(4000)
                }
            } catch(e:Exception) { if(e !is CancellationException) { state="Stopped: "+e.message; dir.resolve("error.txt").writeText(e.toString()); stopSelf() } }
            finally { withContext(NonCancellable) { runCatching { dir.resolve("logcat.txt").appendText("\n"+Diagnostics.redact(UsbBridge.shell("bridge log stop",500000,5))) }; runCatching { UsbBridge.shell("cmd media.camera watch stop",10000,5) } } }
        }
        return START_NOT_STICKY
    }
    override fun onTimeout(startId:Int, fgsType:Int) {
        state="Stopped: Android foreground service time limit"
        runCatching { mark("system foreground-service timeout; partial data retained") }
        job?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy() { if(active)runCatching{finishWizard()}; active=false; guideText=""; if(state=="Recording") state="Stopped"; job?.cancel(); stopForeground(STOP_FOREGROUND_REMOVE); super.onDestroy() }
    override fun onBind(intent:Intent?):IBinder? = null
}
