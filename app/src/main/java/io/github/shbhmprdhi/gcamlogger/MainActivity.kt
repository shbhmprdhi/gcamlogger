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
    private var foreground by mutableStateOf(false)
    override fun onResume(){super.onResume();foreground=true}
    override fun onPause(){foreground=false;super.onPause()}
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
        var tab by rememberSaveable{mutableStateOf("Wizard")}
        var menuOpen by remember{mutableStateOf(false)}
        var resetConfirm by remember{mutableStateOf(false)}
        var advanced by rememberSaveable{mutableStateOf(false)}
        var previewStatus by remember{mutableStateOf("")}
        var previewExposure by remember{mutableStateOf<Double?>(null)}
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
            if(guided){
                val packages=if(app=="stock")listOf("com.android.camera") else listOf("org.codeaurora.snapcam","com.android.mgc","com.google.android.GoogleCamera","com.google.android.GoogleCameraEng","com.samsung.android.ruler","com.samsung.android.scan3d")
                val launches=packages.mapNotNull{packageManager.getLaunchIntentForPackage(it)}
                GuideCue.announce(this,if(app=="stock")"Open Mi Camera and follow the notification" else "Open BSG GCam and follow the notification")
                if(launches.size==1)scope.launch{delay(700);if(RecordingService.externalActive)runCatching{startActivity(launches.single())}}
                else status=if(app=="stock")"Open Mi Camera manually" else "Open your BSG GCam manually; follow the notification"
            }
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
                Column(horizontalAlignment=Alignment.End){Text("v"+BuildConfig.VERSION_NAME,style=MaterialTheme.typography.labelSmall);Box{TextButton(onClick={menuOpen=true}){Text("Menu ⋮")};DropdownMenu(expanded=menuOpen,onDismissRequest={menuOpen=false}){listOf("Wizard","Setup","Scan","Live","RAW","Report").forEach{item->DropdownMenuItem(text={Text(if(item=="Wizard")"Guided collection" else item)},onClick={tab=item;menuOpen=false})};DropdownMenuItem(text={Text("Reset all collected data")},enabled=!working&&!external&&!stopping,onClick={menuOpen=false;resetConfirm=true})}}}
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
                        val done=tasks.count{terminal(progress[it.id])}
                        val skipped=tasks.count{progress[it.id] in setOf("skipped","user_confirmed_with_skips")}
                        val current=tasks.firstOrNull{it.id==taskId}?:tasks.firstOrNull{!terminal(progress[it.id])}
                        Text("Guided collection",style=MaterialTheme.typography.headlineMedium)
                        LinearProgressIndicator(progress={if(tasks.isEmpty())0f else done.toFloat()/tasks.size},modifier=Modifier.fillMaxWidth())
                        Text("$done / ${tasks.size} measurements resolved · $skipped with skips",style=MaterialTheme.typography.labelMedium)
                        if(working||stopping||pauseRequested&&logging||logging&&!loggerReady){
                            Panel("Collecting…",if(status.isNotBlank())status else state){
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                                Text("Hold the phone steady and keep this screen open. The next instruction appears automatically.")
                                if(logging)Secondary("Pause after current measurement",!stopping&&!pauseRequested){startService(Intent(this@MainActivity,RecordingService::class.java).setAction("stop"))}
                            }
                        }else if(!connected||!camera||!notify){
                            Panel("Get ready","Connect your laptop using the matching Python launcher. Allow camera and notification permissions."){
                                if(!camera||!notify)Action("Allow permissions"){requestMissing()}
                                if(!connected){Text(if(usbError.isBlank())"Waiting for USB activation" else usbError);Secondary("USB connection help"){tab="Setup"}}
                            }
                        }else if(!logging){
                            Panel(if(runId.isBlank())"Ready to start" else "Collection paused","Keep USB connected. Close other camera apps and aim at a well-lit scene. The wizard will tell you when to change the target or lens."){
                                Action(if(runId.isBlank())"Start / Next" else "Resume / Next",!working&&tasks.isNotEmpty()){beginRun(runId.isBlank())}
                                if(runId.isNotBlank())Secondary("Review or save report",!working){tab="Report"}
                            }
                        }else if(external){
                            Panel("Follow camera notification",guide){Action("Open current guide"){tab="Live"}}
                        }else if(current!=null){
                            val phase=current.id.substringBefore('-')
                            val batch=if(current.kind=="raw"&&(phase=="dark"||phase=="flat"))tasks.filter{it.kind=="raw"&&it.camera==current.camera&&it.id.startsWith("$phase-")&&!terminal(progress[it.id])} else listOf(current)
                            val lens=if(current.camera.isBlank())"" else remember(current.camera){
                                runCatching{
                                    val ch=getSystemService(android.hardware.camera2.CameraManager::class.java).getCameraCharacteristics(current.camera)
                                    val face=when(ch.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING)){android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT->"Front";android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK->"Rear";else->"External"}
                                    val focal=ch.get(android.hardware.camera2.CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString("/")
                                    "$face camera ${current.camera}"+(focal?.let{" · $it mm"}?:"")
                                }.getOrDefault("Camera "+current.camera)
                            }
                            val title=when(phase){"dark"->"Cover the lens";"flat"->"Aim at a uniform matte target";"gray"->"Aim at the neutral gray card";else->current.title}
                            LaunchedEffect(current.id){previewStatus="Opening viewfinder…";previewExposure=null;advanced=false;GuideCue.announce(this@MainActivity,title)}
                            Panel(title,if(lens.isNotBlank())lens+" · "+current.instruction else current.instruction){
                                when(current.kind){
                                    "validation"->Action("Next · retry validation",canCollect&&!working){work{validateRun()}}
                                    "raw"->{
                                        if(foreground&&camera&&canCollect){
                                            key(current.camera){LensViewfinder(current.camera,Modifier.fillMaxWidth().height(240.dp),{previewStatus=it},{previewExposure=it})}
                                            Text(previewStatus,style=MaterialTheme.typography.bodySmall)
                                            Text("Framing preview uses auto exposure. RAW capture uses separate manual exposure.",style=MaterialTheme.typography.bodySmall)
                                        }
                                        if(phase=="dark")Text("Use an opaque cover; a dim viewfinder alone does not prove the sensor is dark.")
                                        if(phase=="flat")Text("Fill the viewfinder with a uniformly lit matte surface; keep lighting unchanged for this batch.")
                                        if(phase=="gray")Text("Use only the specified lighting, with the gray card filling the frame.")
                                        if(batch.size>1)Text("Next captures all ${batch.size} remaining ISO/exposure points for this lens. Five RAW frames per point.")
                                        val savedRef=prefs.getString("lensReference-"+runId+"-"+current.camera,null)?.toDoubleOrNull()
                                        val matchedRef=savedRef?:reference.toDoubleOrNull()?.takeIf{it.isFinite()&&it>0}?:10.0
                                        val suggested=if(phase=="flat"&&savedRef==null)previewExposure?:matchedRef else if(phase=="gray")previewExposure?:matchedRef else matchedRef
                                        val ref=if(advanced)reference.toDoubleOrNull()?.takeIf{it.isFinite()&&it>0}?:suggested else suggested
                                        Action("Next · capture",canCollect&&!working){nativeWork{
                                            delay(500)
                                            if(phase=="flat"||phase=="dark")prefs.edit().putString("lensReference-"+runId+"-"+current.camera,ref.toString()).apply()
                                            val pending=batch
                                            for((index,t) in pending.withIndex()){
                                                if(RecordingService.pauseRequested||!RecordingService.active||!UsbBridge.verified){status="Paused; completed measurements retained";break}
                                                status="$lens · $phase ${index+1}/${pending.size} · ISO ${t.iso}"
                                                try{
                                                    val f=withContext(Dispatchers.IO){RawLab.capture(this@MainActivity,t.camera,t.iso,Calibration.exposure(this@MainActivity,t,ref),5,keepDng,t.id)}
                                                    Calibration.record(this@MainActivity,t.id,"completed",f.name)
                                                }catch(e:CancellationException){throw e}catch(e:Exception){Calibration.record(this@MainActivity,t.id,"failed",detail=e.toString());status="Capture failed: "+e.message;break}
                                                progress=Calibration.statuses(this@MainActivity)
                                            }
                                            taskId="";progress=Calibration.statuses(this@MainActivity)
                                        }}
                                        TextButton(onClick={advanced=!advanced}){Text(if(advanced)"Hide capture options" else "Capture options")}
                                        if(advanced){
                                            OutlinedTextField(reference,{reference=it},label={Text("Manual ISO 100 reference ms")},singleLine=true,modifier=Modifier.fillMaxWidth())
                                            Row(verticalAlignment=Alignment.CenterVertically){Checkbox(checked=keepDng,onCheckedChange={keepDng=it});Text("Retain original DNGs")}
                                            Text("Keep the same exposure reference for matched dark and flat sets. Changing it may invalidate noise fitting.")
                                        }
                                    }
                                    "external"->Action(if(current.id=="bsg")"Next · open BSG GCam" else "Next · open Mi Camera",canCollect&&!working){recording(true,if(current.id=="bsg")"bsg" else "stock",current.id)}
                                    "media"->{
                                        Action("Next · select original files",canCollect&&!working){importLabel=current.id;wizardImport=current.id;media.launch(arrayOf("image/*","video/*","application/xml","text/xml","application/octet-stream"))}
                                        Text("Select originals for this test. A canceled picker leaves this step pending.")
                                    }
                                }
                                TextButton(onClick={batch.forEach{Calibration.record(this@MainActivity,it.id,"skipped",detail="User explicitly skipped guided batch")};progress=Calibration.statuses(this@MainActivity);taskId=""},enabled=canCollect&&!working){Text(if(batch.size>1)"Skip this lens/target batch" else "Skip this step")}
                            }
                            TextButton(onClick={startService(Intent(this@MainActivity,RecordingService::class.java).setAction("stop"))},enabled=!working){Text("Pause collection")}
                        }else{
                            Panel("Collection complete","Review skipped and failed tests, calculate candidate calibration and save a single JSON."){
                                Action("Next · finish and analyze",!working&&!active){finishConfirm=true}
                            }
                        }
                        TextButton(onClick={showAll=!showAll}){Text(if(showAll)"Hide detailed checklist" else "Review detailed checklist")}
                        if(showAll){
                            tasks.forEach{t->TextButton(enabled=!working&&!external&&!stopping,onClick={taskId=t.id}){Text(t.title+" · "+(progress[t.id]?:"pending"))}}
                            if(runId.isNotBlank())Secondary("Finish incomplete run",!working&&!active&&!stopping){finishConfirm=true}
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
                                Text("Open the camera app named in the guide. Expand the ongoing notification to see the next instruction and Done / next action.")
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
            if(tab!="Wizard"&&tab!="Live")TextButton(onClick={tab="Wizard"},modifier=Modifier.fillMaxWidth()){Text("Return to guided collection")}
        }
        if(resetConfirm)AlertDialog(onDismissRequest={resetConfirm=false},title={Text("Delete all collected data?")},text={Text("All GCamLogger sessions, imported copies, RAW samples, logs, analysis and cached reports will be permanently deleted. Original gallery photos, saved exports outside the app and USB authorization are not removed.")},confirmButton={TextButton(onClick={resetConfirm=false;work{
            if(RecordingService.active){startService(Intent(this@MainActivity,RecordingService::class.java).setAction("stop"));check(withTimeoutOrNull(100_000){while(RecordingService.active)delay(250);true}==true){"Logger still saving; retry reset when stopped"}}
            withContext(Dispatchers.IO){CalibrationRun.reset(this@MainActivity)}
            runId="";runState="none";taskId="";progress=emptyMap();tasks=Calibration.tasks(this@MainActivity);reference="10";keepDng=false;tab="Wizard";status="All local collection data cleared. Start a fresh run."
        }}){Text("Delete and restart")}},dismissButton={TextButton(onClick={resetConfirm=false}){Text("Cancel")}})
        if(finishConfirm)AlertDialog(onDismissRequest={finishConfirm=false},title={Text("Finish this run?")},text={Text("The app will stop logging, calculate preliminary calibration and list missing, failed or skipped steps. Partial runs can be resumed later.")},confirmButton={TextButton(onClick={finishConfirm=false;finishRun()}){Text("Finish & analyze")}},dismissButton={TextButton(onClick={finishConfirm=false}){Text("Continue collecting")}})
        release?.let{r->AlertDialog(onDismissRequest={release=null},title={Text("Update "+r.tag)},text={Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState())){Text(r.notes)}},confirmButton={TextButton(onClick={release=null;work{
            if(!packageManager.canRequestPackageInstalls()){startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+packageName)));status="Allow installs and check again"}
            else{val apk=withContext(Dispatchers.IO){Updater.download(this@MainActivity,r)};val uri=FileProvider.getUriForFile(this@MainActivity,packageName+".files",apk);startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}
        }}){Text("Install")}},dismissButton={TextButton(onClick={release=null}){Text("Later")}})}
    }
}
