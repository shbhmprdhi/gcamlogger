package io.github.shbhmprdhi.gcamlogger

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import java.io.File

class MainActivity:ComponentActivity(){
    private val prefs by lazy{getSharedPreferences("usb_ui",MODE_PRIVATE)}
    private val io=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var externalBusy by mutableStateOf(false)
    private var externalStatus by mutableStateOf("")
    private var pending:File?=null
    private var openWizard by mutableStateOf(false)
    private var importLabel="unlabeled"
    private var wizardImport=""
    private val permissions=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){}
    private val save=registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        val source=pending;pending=null
        if(uri!=null&&source!=null){externalBusy=true;io.launch{
            val msg=runCatching{contentResolver.openOutputStream(uri)?.use{out->source.inputStream().use{it.copyTo(out)}}?:error("Cannot open destination");"JSON saved"}.getOrElse{"Save failed: "+it.message}
            withContext(Dispatchers.Main){externalStatus=msg;externalBusy=false}
        }}
    }
    private val media=registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){uris->
        if(uris.isNotEmpty()){externalBusy=true;io.launch{
            val msg=runCatching{
                val folder=Diagnostics.session(this@MainActivity,"imported-media")
                val label=importLabel
                folder.resolve("import.json").writeText(org.json.JSONObject().put("testLabel",label).put("importedEpochMs",System.currentTimeMillis()).toString())
                var count=0
                uris.forEachIndexed{i,uri->runCatching{
                    val ext=android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(contentResolver.getType(uri)?:"")?:"bin"
                    val input=contentResolver.openInputStream(uri)?:error("Cannot read file")
                    val dest=folder.resolve("media-"+i+"."+ext)
                    input.use{source->dest.outputStream().use{source.copyTo(it)}};count++
                    val video=VideoEvidence.analyze(dest)
                    if(video.optString("status")!="not_video")folder.resolve("media-"+i+"-analysis.json").writeText(video.toString())
                }.onFailure{folder.resolve("errors.txt").appendText(it.toString()+"\n")}}
                if(wizardImport.isNotBlank())Calibration.record(this@MainActivity,wizardImport,if(count==uris.size)"user_confirmed" else "partial",folder.name,"Imported $count files; correct mode and completeness user-confirmed, not automatically verified")
                wizardImport=""
                "Imported "+count+" of "+uris.size+" files"
            }.getOrElse{"Import failed: "+it.message}
            withContext(Dispatchers.Main){externalStatus=msg;externalBusy=false}
        }}
    }
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);openWizard=intent.getBooleanExtra("openWizard",false);setContent{
        MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xFFC6D5FF),secondary=Color(0xFFB0C9C5),background=Color(0xFF101319),surface=Color(0xFF181D26),surfaceVariant=Color(0xFF232B38))){Surface(Modifier.fillMaxSize()){Screen()}}
    }}
    override fun onNewIntent(intent:Intent){super.onNewIntent(intent);setIntent(intent);if(intent.getBooleanExtra("openWizard",false))openWizard=true}
    override fun onDestroy(){io.cancel();super.onDestroy()}
    private fun granted(p:String)=checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED
    private fun notifyGranted()=Build.VERSION.SDK_INT<33||granted(Manifest.permission.POST_NOTIFICATIONS)
    private fun requestMissing(){
        val missing=mutableListOf<String>()
        if(!granted(Manifest.permission.CAMERA))missing.add(Manifest.permission.CAMERA)
        if(!notifyGranted())missing.add(Manifest.permission.POST_NOTIFICATIONS)
        if(missing.isNotEmpty())permissions.launch(missing.toTypedArray())
    }
    private fun share(file:File){
        val uri=FileProvider.getUriForFile(this,packageName+".files",file)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Share calibration JSON"))
    }
    @Composable private fun Panel(title:String,subtitle:String="",content:@Composable ColumnScope.()->Unit){
        Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant)){
            Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text(title,style=MaterialTheme.typography.titleLarge)
                if(subtitle.isNotBlank())Text(subtitle,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                content()
            }
        }
    }
    @Composable private fun Action(label:String,enabled:Boolean=true,onClick:()->Unit){Button(onClick=onClick,enabled=enabled,modifier=Modifier.fillMaxWidth()){Text(label)}}
    @Composable private fun Secondary(label:String,enabled:Boolean=true,onClick:()->Unit){OutlinedButton(onClick=onClick,enabled=enabled,modifier=Modifier.fillMaxWidth()){Text(label)}}
    @Composable private fun Screen(){
        var tab by rememberSaveable{mutableStateOf("Setup")}
        var taskId by rememberSaveable{mutableStateOf("")}
        var reference by rememberSaveable{mutableStateOf(prefs.getString("referenceExposure","10")?:"10")}
        var keepDng by rememberSaveable{mutableStateOf(false)}
        var mediaLabel by rememberSaveable{mutableStateOf("")}
        var showAll by rememberSaveable{mutableStateOf(false)}
        var tasks by remember{mutableStateOf(emptyList<Calibration.Task>())}
        var progress by remember{mutableStateOf(Calibration.statuses(this))}
        var camera by remember{mutableStateOf(granted(Manifest.permission.CAMERA))}
        var notify by remember{mutableStateOf(notifyGranted())}
        var connected by remember{mutableStateOf(UsbBridge.verified)}
        var usbError by remember{mutableStateOf(UsbBridge.lastError)}
        var logging by remember{mutableStateOf(RecordingService.active)}
        var comprehensive by remember{mutableStateOf(RecordingService.comprehensive)}
        var external by remember{mutableStateOf(RecordingService.externalActive)}
        var stopping by remember{mutableStateOf(RecordingService.stopping)}
        var loggerReady by remember{mutableStateOf(RecordingService.ready)}
        var pauseRequested by remember{mutableStateOf(RecordingService.pauseRequested)}
        var runId by remember{mutableStateOf(CalibrationRun.id(this))}
        var runState by remember{mutableStateOf(CalibrationRun.state(this))}
        var finishConfirm by remember{mutableStateOf(false)}
        var guide by remember{mutableStateOf(RecordingService.guideText)}
        var state by remember{mutableStateOf(RecordingService.state)}
        var busy by remember{mutableStateOf(false)}
        var status by remember{mutableStateOf("")}
        var selected by rememberSaveable{mutableStateOf("0")}
        var ids by remember{mutableStateOf(emptyList<String>())}
        var iso by rememberSaveable{mutableStateOf("100")}
        var exposure by rememberSaveable{mutableStateOf("10")}
        var channel by remember{mutableStateOf(prefs.getString("channel","Beta")?:"Beta")}
        var release by remember{mutableStateOf<Updater.Release?>(null)}
        val scope=rememberCoroutineScope()
        val working=busy||externalBusy
        val active=logging&&(!comprehensive||external||stopping||pauseRequested)
        val canCollect=logging&&loggerReady&&comprehensive&&!external&&!stopping&&!pauseRequested&&connected
        DisposableEffect(working){if(working)window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);onDispose{window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)}}
        LaunchedEffect(Unit){
            while(true){
                camera=granted(Manifest.permission.CAMERA);notify=notifyGranted()
                connected=UsbBridge.verified;usbError=UsbBridge.lastError;logging=RecordingService.active;comprehensive=RecordingService.comprehensive;external=RecordingService.externalActive;stopping=RecordingService.stopping;loggerReady=RecordingService.ready;pauseRequested=RecordingService.pauseRequested;guide=RecordingService.guideText;state=RecordingService.state
                runId=CalibrationRun.id(this@MainActivity);runState=CalibrationRun.state(this@MainActivity)
                if(camera&&ids.isEmpty())ids=runCatching{LiveProbe.ids(this@MainActivity)}.getOrDefault(emptyList())
                if(camera&&tasks.isEmpty())tasks=CalibrationRun.planned(this@MainActivity).ifEmpty{Calibration.tasks(this@MainActivity)}
                progress=Calibration.statuses(this@MainActivity)
                delay(700)
            }
        }
        LaunchedEffect(openWizard){if(openWizard){tab="Wizard";openWizard=false}}
        LaunchedEffect(logging,external,comprehensive){if(!external&&comprehensive&&tab=="Live")tab="Wizard"}
        LaunchedEffect(externalStatus){if(externalStatus.isNotBlank())status=externalStatus}
        LaunchedEffect(connected){if(connected&&tab=="Setup"){status="USB shell verified automatically";tab="Wizard"}}
        fun work(task:suspend ()->Unit){if(working)return;busy=true;scope.launch{try{task()}catch(e:CancellationException){throw e}catch(e:Exception){status=e.message?:e.toString()}finally{busy=false}}}
        fun nativeWork(task:suspend ()->Unit){
            work {
                RecordingService.nativeTask=true
                try{task()}finally{
                    RecordingService.nativeTask=false
                    if(RecordingService.active)startService(Intent(this@MainActivity,RecordingService::class.java).setAction("native-ended"))
                }
            }
        }
        suspend fun validateRun(){
            RecordingService.nativeTask=true
            try{
                val f=withContext(Dispatchers.IO){Calibration.validation(this@MainActivity){msg->scope.launch{status=msg}}}
                val v=withContext(Dispatchers.IO){org.json.JSONObject(f.resolve("validation.json").readText()).optString("status")}
                Calibration.record(this@MainActivity,"validation",v,f.name)
                progress=Calibration.statuses(this@MainActivity);taskId="";status="Validation "+v
            }finally{
                RecordingService.nativeTask=false
                if(RecordingService.active)startService(Intent(this@MainActivity,RecordingService::class.java).setAction("native-ended"))
            }
        }
        fun beginRun(fresh:Boolean){
            work{
                if(fresh){
                    val planned=withContext(Dispatchers.IO){Calibration.tasks(this@MainActivity)}
                    runId=withContext(Dispatchers.IO){CalibrationRun.begin(this@MainActivity,planned)}
                    tasks=planned;progress=emptyMap();taskId=""
                }
                startForegroundService(Intent(this@MainActivity,RecordingService::class.java).putExtra("comprehensive",true))
                status="Starting continuous USB logging"
                val started=withTimeoutOrNull(60_000){while(!RecordingService.ready){delay(250);if(!UsbBridge.verified)error("USB connection interrupted")};true}?:false
                if(!started){status="Logger did not become ready; check USB and resume";return@work}
                if(!CalibrationRun.terminal(Calibration.statuses(this@MainActivity)["validation"]))validateRun()
            }
        }
        fun settings(action:String){runCatching{startActivity(Intent(action))}.onFailure{status="Open this setting manually"}}
        fun recording(guided:Boolean,app:String="stock",wizard:String=""){
            if(!connected||!notify){status="Verify USB access and grant notifications first";tab="Setup";return}
            val request=Intent(this,RecordingService::class.java).putExtra("guided",guided).putExtra("cameraApp",app).putExtra("wizardTask",wizard)
            if(RecordingService.comprehensive&&RecordingService.active){startService(request.setAction("guide"))}
            else startForegroundService(request)
            tab="Live"
        }
        fun terminal(v:String?)=CalibrationRun.terminal(v)
        fun export(saveFile:Boolean,allSessions:Boolean=false){work{
            check(!RecordingService.active){"Pause or finish logging before exporting"}
            val f=withContext(Dispatchers.IO){if(runId.isNotBlank())CalibrationRun.summary(this@MainActivity);UnifiedReport.export(this@MainActivity,allSessions)}
            status="Unified JSON ready: "+android.text.format.Formatter.formatFileSize(this@MainActivity,f.length())
            if(saveFile){pending=f;save.launch(f.name)}else share(f)
        }}
        fun finishRun(){work{
            if(RecordingService.active){
                startService(Intent(this@MainActivity,RecordingService::class.java).setAction("finish"))
                check(withTimeoutOrNull(100_000){while(RecordingService.active)delay(250);true}==true){"Logger still saving; retry Finish when stopped"}
            }
            val result=withContext(Dispatchers.IO){
                val analysis=CalibrationAnalysis.run(this@MainActivity)
                val prior=CalibrationRun.state(this@MainActivity)
                if(prior!="interrupted")CalibrationRun.setState(this@MainActivity,"finished","User finalized; see completeness")
                CalibrationRun.summary(this@MainActivity,analysis.name)
            }
            runState=CalibrationRun.state(this@MainActivity)
            status="Completeness: "+result.optJSONArray("outstanding")?.length()+" outstanding; "+result.optJSONArray("skipped")?.length()+" skipped. Analysis saved."
            tab="Report"
        }}
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)){
            Row(Modifier.fillMaxWidth().padding(16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Image(painterResource(R.drawable.ic_gcamlogger),contentDescription="Logo",modifier=Modifier.size(46.dp))
                Column(Modifier.weight(1f)){Text("GCamLogger",style=MaterialTheme.typography.headlineSmall);Text(if(connected)"USB shell connected" else "Standard / USB not verified",style=MaterialTheme.typography.labelMedium)}
                Text("v"+BuildConfig.VERSION_NAME,style=MaterialTheme.typography.labelSmall)
            }
            if(working)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(status.isNotBlank())Surface(color=MaterialTheme.colorScheme.surfaceVariant,modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp),shape=MaterialTheme.shapes.medium){
                Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically){Text(status,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall);TextButton(onClick={status=""}){Text("×")}}
            }
            key(tab){Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                when(tab){
                    "Setup"->{
                        Text("USB setup",style=MaterialTheme.typography.headlineMedium)
                        Panel("1. Permissions","Camera for native captures; notifications for background guided logging."){
                            Text("Camera: "+if(camera)"Granted" else "Missing")
                            Text("Notifications: "+if(notify)"Granted" else "Missing")
                            if(!camera||!notify)Action("Grant missing permissions"){requestMissing()}
                        }
                        if(!connected)Panel("2. Connect your laptop","Enable USB debugging under Developer options. Use a data cable, unlock the phone and approve the computer's RSA prompt."){
                            Secondary("Open Developer options"){settings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)}
                            Text("Install Python 3 and Android Platform Tools on your laptop. Extract the matching USB bridge ZIP and double-click Activate-GCamLogger.bat (or run python usb_bridge.py in the extracted folder).")
                            Text("The launcher starts the bridge, provisions its private session credential and verifies shell access automatically. No token entry.")
                            LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
                            Text(if(usbError.isBlank())"Waiting for laptop activation… Keep this phone unlocked and USB connected. Check the laptop console for the activation stage." else "USB verification failed: "+usbError,style=MaterialTheme.typography.bodySmall)
                            Secondary("Continue with standard access"){tab="Scan"}
                        }else Panel("2. USB shell verified",UsbBridge.identity){
                            Text("Keep the laptop connected throughout privileged diagnostics. Disconnecting removes shell access.")
                            Secondary("Disconnect",!logging&&!working){UsbBridge.disconnect();connected=false}
                            Action("Open calibration wizard"){tab="Wizard"}
                        }
                    }
                    "Wizard"->{
                        Text("Calibration wizard",style=MaterialTheme.typography.headlineMedium)
                        val done=tasks.count{terminal(progress[it.id])}
                        val skipped=tasks.count{progress[it.id] in setOf("skipped","user_confirmed_with_skips")}
                        val outstanding=tasks.count{!terminal(progress[it.id])}
                        val current=tasks.firstOrNull{it.id==taskId}?:tasks.firstOrNull{!terminal(progress[it.id])}
                        Panel("Comprehensive session",if(runId.isBlank())"Close other camera apps and aim at a well-lit scene. Start creates a fresh checklist and automatically runs hardware validation." else "$runId · "+if(logging&&comprehensive)state else if(runState=="running")"Interrupted — resume" else runState){
                            if(!logging){
                                if(runId.isBlank()||runState=="finished")Action(if(runId.isBlank())"Start comprehensive calibration" else "Start a new calibration run",camera&&notify&&connected&&!working&&tasks.isNotEmpty()){beginRun(true)}
                                if(runId.isNotBlank())Secondary("Resume existing run",camera&&notify&&connected&&!working){beginRun(false)}
                                if(!connected)Secondary("Connect USB first"){tab="Setup"}
                                if(!camera||!notify)Secondary("Grant required permissions"){requestMissing()}
                            }else if(comprehensive){
                                Text(if(stopping||pauseRequested)"Saving current segment…" else if(loggerReady)"Continuous HAL / logcat recording active. Keep USB connected." else "Starting USB logging…")
                                Secondary("Pause session",!stopping&&!pauseRequested){startService(Intent(this@MainActivity,RecordingService::class.java).setAction("stop"))}
                            }else Text("Stop standalone Live recording before starting a comprehensive session.")
                            if(runId.isNotBlank())Action("Finish, analyze & review report",!working&&!active&&!stopping){finishConfirm=true}
                        }
                        Panel("Progress","$done / ${tasks.size} steps resolved · $skipped with skips. Failed and partial steps remain outstanding."){

                            LinearProgressIndicator(progress={if(tasks.isEmpty())0f else done.toFloat()/tasks.size},modifier=Modifier.fillMaxWidth())
                            if(!camera)Action("Grant camera permission"){requestMissing()}
                            Text("Start with USB validation. RAW tests run in the foreground; keep the phone steady and the app visible. Notification guidance is available during external camera tests.",style=MaterialTheme.typography.bodySmall)
                        }
                        if(current!=null)Panel(current.title,current.instruction){
                            Text("Status: "+(progress[current.id]?:"pending"))
                            when(current.kind){
                                "validation"->Action("Retry validation",camera&&canCollect&&!working){work{validateRun()}}
                                "raw"->{
                                    OutlinedTextField(reference,{reference=it;prefs.edit().putString("referenceExposure",it).apply()},label={Text("Reference exposure at ISO 100 (ms)")},singleLine=true,modifier=Modifier.fillMaxWidth())
                                    Text("Three exposure levels per ISO: ¼, ½ and full reference, scaled by 100 / ISO and clamped to sensor range. Use the same reference and lighting for matched dark / flat sets; inspect clipping.")
                                    Row(verticalAlignment=Alignment.CenterVertically){Checkbox(checked=keepDng,onCheckedChange={keepDng=it});Text("Retain original DNGs (large)")}
                                    val ref=reference.toDoubleOrNull()
                                    val valid=ref!=null&&ref.isFinite()&&ref>0
                                    Action("Capture 5 RAW frames",camera&&valid&&canCollect&&!working){nativeWork{
                                        try{
                                            val f=withContext(Dispatchers.IO){RawLab.capture(this@MainActivity,current.camera,current.iso,Calibration.exposure(this@MainActivity,current,ref!!),5,keepDng,current.id)}
                                            Calibration.record(this@MainActivity,current.id,"completed",f.name)
                                        }catch(e:Exception){Calibration.record(this@MainActivity,current.id,"failed",detail=e.toString());throw e}
                                        finally{progress=Calibration.statuses(this@MainActivity)}
                                        taskId="";status="RAW sample saved"
                                    }}
                                    val phase=current.id.substringBefore('-')
                                    if(phase=="dark"||phase=="flat")Secondary("Run remaining $phase ladder for camera "+current.camera,camera&&valid&&!working&&!active){work{
                                        val batch=tasks.filter{it.kind=="raw"&&it.camera==current.camera&&it.id.startsWith("$phase-")&&!terminal(progress[it.id])}
                                        for((index,t) in batch.withIndex()){
                                            if(RecordingService.pauseRequested||!RecordingService.active||!UsbBridge.verified){status="Ladder paused; completed points retained";break}
                                            status="Camera ${t.camera} · $phase ${index+1}/${batch.size} · ISO ${t.iso}"
                                            try{
                                                val f=withContext(Dispatchers.IO){RawLab.capture(this@MainActivity,t.camera,t.iso,Calibration.exposure(this@MainActivity,t,ref!!),5,keepDng,t.id)}
                                                Calibration.record(this@MainActivity,t.id,"completed",f.name)
                                            }catch(e:CancellationException){throw e}catch(e:Exception){Calibration.record(this@MainActivity,t.id,"failed",detail=e.toString())}
                                            progress=Calibration.statuses(this@MainActivity)
                                        }
                                        taskId="";status=if(RecordingService.pauseRequested||!RecordingService.active)"Ladder paused; resume remaining points" else "Ladder attempted. Check incomplete or failed steps."
                                    }}
                                }
                                "external"->Action("Start notification-guided test",canCollect&&notify&&!working){recording(true,if(current.id=="bsg")"bsg" else "stock",current.id)}
                                "media"->{
                                    OutlinedTextField(mediaLabel,{mediaLabel=it},label={Text("Lens / mode details")},modifier=Modifier.fillMaxWidth())
                                    Action("Import labeled original files",mediaLabel.isNotBlank()&&canCollect&&!working){importLabel=current.id+" · "+mediaLabel;wizardImport=current.id;media.launch(arrayOf("image/*","video/*","application/xml","text/xml","application/octet-stream"))}
                                    Text("Import the originals for this specific checklist item. MP4 timing and payload bitrate are measured automatically. A successful import records user confirmation, not automatic mode verification.")
                                }
                            }
                            Secondary("Skip this step",canCollect&&!working){Calibration.record(this@MainActivity,current.id,"skipped",detail="User explicitly skipped");progress=Calibration.statuses(this@MainActivity);taskId=""}
                        }else if(tasks.isNotEmpty())Panel("Checklist resolved","Review skipped steps and run analysis. User-confirmed external steps are not independently verified."){
                            Action("Finish and review report",runId.isNotBlank()&&!working&&!active){finishConfirm=true}
                        }
                        Panel("Analysis","Candidate noise fits from matched dark/flat exposures and gray-card neutral gains. Not validated GCam coefficients."){
                            Action("Calculate preliminary calibration",!working&&!logging){work{val f=withContext(Dispatchers.IO){CalibrationAnalysis.run(this@MainActivity)};status="Analysis saved: "+f.name}}
                        }
                        Panel("Review checklist"){
                            Secondary(if(showAll)"Hide full checklist" else "Show every step"){showAll=!showAll}
                            if(showAll)tasks.forEach{t->TextButton(enabled=!working&&!external&&!stopping,onClick={taskId=t.id}){Text(t.title+" · "+(progress[t.id]?:"pending"))}}
                        }
                    }
                    "Scan"->{
                        Text("Hardware & runtime",style=MaterialTheme.typography.headlineMedium)
                        Panel(if(connected)"Full USB hardware scan" else "Standard hardware scan","Camera IDs, matrices, vendor tags, stream maps and accessible sensor characteristics. USB adds HAL and vendor dumps."){
                            Action("Collect hardware evidence",camera&&!working&&!logging){work{
                                val f=withContext(Dispatchers.IO){Diagnostics.scan(this@MainActivity)}
                                status="Scan saved: "+f.name
                            }}
                            if(!connected)Secondary("Connect USB for HAL evidence"){tab="Setup"}
                        }
                        Panel("Per-lens live feed probe","Runs an eight-second native YUV stream per camera, records actual frame timing, luma histograms and capture-result keys including exposure, gains, noise and physical IDs. Point the lens at a well-lit scene."){
                            if(ids.isEmpty())Text("Grant camera access to enumerate public camera IDs.")
                            ids.forEach{id->Secondary("Probe camera "+id,camera&&!working&&!logging){work{
                                val f=withContext(Dispatchers.IO){LiveProbe.capture(this@MainActivity,id)}
                                status="Probe saved: "+f.name+" — check result status in JSON"
                            }}}
                            Action("Probe all accessible cameras",camera&&ids.isNotEmpty()&&!working&&!logging){work{
                                val list=ids
                                for(id in list){status="Testing camera "+id;withContext(Dispatchers.IO){LiveProbe.capture(this@MainActivity,id)}}
                                status="All "+list.size+" camera probes attempted; individual outcomes in JSON"
                            }}
                        }
                    }
                    "Live"->{
                        Text("Stock & GCam live logs",style=MaterialTheme.typography.headlineMedium)
                        Panel(if(external)"● Recording external tests" else if(logging)"● Continuous calibration logging" else "Record external camera apps",state){
                            if(external){
                                Text(guide,style=MaterialTheme.typography.titleMedium)
                                Secondary("Open Mi Camera"){val launch=packageManager.getLaunchIntentForPackage("com.android.camera");if(launch!=null)startActivity(launch)else status="Open your camera manually"}
                                Secondary("Mark / next"){startService(Intent(this@MainActivity,RecordingService::class.java).setAction("mark"))}
                                Secondary("Skip"){startService(Intent(this@MainActivity,RecordingService::class.java).setAction("skip"))}
                                Action(if(comprehensive)"End test / return to Wizard" else "Stop logging"){startService(Intent(this@MainActivity,RecordingService::class.java).setAction(if(comprehensive)"end-guide" else "stop"));if(comprehensive)tab="Wizard"}
                            }else{
                                Action("Guided Mi Camera tests",connected&&notify&&!working&&!logging){recording(true,"stock")}
                                Secondary("Guided BSG tests",connected&&notify&&!working&&!logging){recording(true,"bsg")}
                                Secondary("Return to calibration wizard"){tab="Wizard"}
                                Secondary("Start free recording",connected&&notify&&!working&&!logging){recording(false)}
                                if(!connected)Secondary("Connect USB"){tab="Setup"}
                            }
                            Text("Use the notification while Mi Camera or GCam is open. USB streams filtered logcat and camera dumps; private per-frame metadata from another app is not guaranteed.",style=MaterialTheme.typography.bodySmall)
                        }
                    }
                    "RAW"->Panel("RAW calibration","Close other camera apps. Choose a lens and supported ISO/exposure, cover lens for dark frames or use a uniform matte target for flat fields. Three DNGs and exact result metadata are saved."){
                        if(ids.isNotEmpty())ids.forEach{id->FilterChip(selected=selected==id,onClick={selected=id},label={Text("Camera "+id)})}
                        OutlinedTextField(selected,{selected=it},label={Text("Camera ID")},singleLine=true,modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(iso,{iso=it},label={Text("ISO")},singleLine=true,modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(exposure,{exposure=it},label={Text("Exposure ms")},singleLine=true,modifier=Modifier.fillMaxWidth())
                        Action("Capture 3 RAW frames",camera&&!working&&!logging&&(iso.toIntOrNull()?:0)>0&&(exposure.toDoubleOrNull()?:0.0)>0){work{
                            val f=withContext(Dispatchers.IO){RawLab.capture(this@MainActivity,selected,iso.toInt(),exposure.toDouble())}
                            status="RAW set saved: "+f.name
                        }}
                    }
                    "Report"->{
                        Text("Unified calibration report",style=MaterialTheme.typography.headlineMedium)
                        Panel("One JSON file","Includes all local sessions, structured Camera2 values, runtime feed results, RAW metadata, shell logs and original media encoded as base64. Can be large. Review before sharing: media and system logs may contain private information."){
                            Action("Save current run JSON",!working&&!logging){export(true)}
                            Secondary("Share current run JSON",!working&&!logging){export(false)}
                            Secondary("Save all historical sessions JSON",!working&&!logging){export(true,true)}
                            if(logging)Text("Finish or pause the comprehensive run before exporting.")
                            Secondary("Import original photos / videos / XML",!working&&!active){wizardImport="";importLabel="manual import";media.launch(arrayOf("image/*","video/*","application/xml","text/xml","application/octet-stream"))}
                            Text("Saved sessions: "+(File(filesDir,"sessions").listFiles()?.count{it.isDirectory}?:0))
                        }
                        Panel("App updates"){
                            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){listOf("Stable","Beta","Nightly").forEach{c->FilterChip(selected=channel==c,onClick={channel=c;prefs.edit().putString("channel",c).apply()},label={Text(c)})}}
                            Action("Check for updates",!working&&!logging){work{release=withContext(Dispatchers.IO){Updater.check(channel)};if(release==null)status="No newer release found"}}
                        }
                    }
                }
            }}
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal=4.dp,vertical=4.dp),horizontalArrangement=Arrangement.SpaceEvenly){
                listOf("Setup","Wizard","Scan","Live","RAW","Report").forEach{item->TextButton(onClick={tab=item},contentPadding=PaddingValues(horizontal=3.dp,vertical=6.dp)){Text(item,style=MaterialTheme.typography.labelSmall,color=if(tab==item)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)}}
            }
        }
        if(finishConfirm)AlertDialog(onDismissRequest={finishConfirm=false},title={Text("Finish this run?")},text={Text("The app will stop logging, calculate preliminary calibration and list missing, failed or skipped steps. Partial runs can be resumed later.")},confirmButton={TextButton(onClick={finishConfirm=false;finishRun()}){Text("Finish & analyze")}},dismissButton={TextButton(onClick={finishConfirm=false}){Text("Continue collecting")}})
        release?.let{r->AlertDialog(onDismissRequest={release=null},title={Text("Update "+r.tag)},text={Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState())){Text(r.notes)}},confirmButton={TextButton(onClick={release=null;work{
            if(!packageManager.canRequestPackageInstalls()){startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+packageName)));status="Allow installs and check again"}
            else{val apk=withContext(Dispatchers.IO){Updater.download(this@MainActivity,r)};val uri=FileProvider.getUriForFile(this@MainActivity,packageName+".files",apk);startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}
        }}){Text("Install")}},dismissButton={TextButton(onClick={release=null}){Text("Later")}})}
    }
}
