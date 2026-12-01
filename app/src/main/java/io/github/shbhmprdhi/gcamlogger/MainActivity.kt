package io.github.shbhmprdhi.gcamlogger

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import java.io.File
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("onboarding", MODE_PRIVATE) }
    private var importing by mutableStateOf(false)
    private var importMessage by mutableStateOf("")
    private val ioScope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val permissions=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    private val media=registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if(uris.isNotEmpty()) {
            importing=true
            ioScope.launch {
                val message=runCatching {
                    val dir=Diagnostics.session(this@MainActivity,"selected-media")
                    var count=0
                    uris.forEachIndexed { i,uri ->
                        runCatching {
                            val mime=contentResolver.getType(uri) ?: "application/octet-stream"
                            val ext=android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
                            val input=contentResolver.openInputStream(uri) ?: error("Cannot read selected file")
                            input.use { source -> dir.resolve("media-"+i+"."+ext).outputStream().use { source.copyTo(it) } }
                            count++
                        }.onFailure { dir.resolve("errors.txt").appendText(it.toString()+"\n") }
                    }
                    "Imported $count of ${uris.size} files"
                }.getOrElse { "Import failed: "+it.message }
                withContext(Dispatchers.Main) { importMessage=message; importing=false }
            }
        }
    }
    private var pendingSave:File?=null
    private val saveReport=registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val source=pendingSave
        pendingSave=null
        if(uri!=null && source!=null){
            importing=true
            ioScope.launch {
                val message=runCatching {
                    val out=contentResolver.openOutputStream(uri) ?: error("Cannot open destination")
                    out.use { dest -> source.inputStream().use { it.copyTo(dest) } }
                    "Report saved"
                }.getOrElse { "Save failed: "+it.message }
                withContext(Dispatchers.Main){ importMessage=message; importing=false }
            }
        }
    }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xFFC6D5FF),secondary=Color(0xFFB0C9C5),background=Color(0xFF101319),surface=Color(0xFF181D26),surfaceVariant=Color(0xFF232B38))) {
                Surface(Modifier.fillMaxSize()) { Screen() }
            }
        }
    }
    override fun onDestroy(){ ioScope.cancel(); super.onDestroy() }
    private fun granted(p:String)=checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED
    private fun notifications()=Build.VERSION.SDK_INT<33 || granted(Manifest.permission.POST_NOTIFICATIONS)
    private fun unrestricted()=getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    private fun developerEnabled()=runCatching { Settings.Global.getInt(contentResolver,Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,0)==1 }.getOrDefault(false)
    private fun requestMissing() {
        val missing=mutableListOf<String>()
        if(!granted(Manifest.permission.CAMERA)) missing.add(Manifest.permission.CAMERA)
        if(Build.VERSION.SDK_INT>=33 && !notifications()) missing.add(Manifest.permission.POST_NOTIFICATIONS)
        if(missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
    }
    private fun share(file:File){
        val uri=FileProvider.getUriForFile(this,packageName+".files",file)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Share report"))
    }
    private fun sessions()=File(filesDir,"sessions").listFiles()?.filter{it.isDirectory}?.sortedByDescending{it.lastModified()}.orEmpty()
    private fun exports()=File(cacheDir,"exports").listFiles()?.filter{it.isFile&&it.extension=="zip"}?.sortedByDescending{it.lastModified()}.orEmpty()
    private fun validPort(s:String)=s.toIntOrNull() in 1..65535
    @Composable private fun Panel(title:String,subtitle:String="",content:@Composable ColumnScope.()->Unit){
        Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text(title,style=MaterialTheme.typography.titleLarge)
                if(subtitle.isNotBlank()) Text(subtitle,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                content()
            }
        }
    }
    @Composable private fun Action(label:String,enabled:Boolean=true,onClick:()->Unit){
        Button(onClick=onClick,enabled=enabled,modifier=Modifier.fillMaxWidth()) { Text(label) }
    }
    @Composable private fun Secondary(label:String,enabled:Boolean=true,onClick:()->Unit){
        OutlinedButton(onClick=onClick,enabled=enabled,modifier=Modifier.fillMaxWidth()) { Text(label) }
    }
    @Composable private fun StatusLine(label:String,done:Boolean){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
            Text(label,modifier=Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
            Text(if(done) "✓ Granted / ready" else "Not ready",color=if(done) Color(0xFFA4D8B8) else MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelMedium)
        }
    }
    @Composable private fun Screen(){
        var camera by remember { mutableStateOf(granted(Manifest.permission.CAMERA)) }
        var notify by remember { mutableStateOf(notifications()) }
        var battery by remember { mutableStateOf(unrestricted()) }
        var developer by remember { mutableStateOf(developerEnabled()) }
        var limited by remember { mutableStateOf(prefs.getBoolean("limitedMode",false)) }
        var wifi by remember { mutableStateOf(LocalAdbDiscovery.wifiAssociated(this)) }
        var paired by remember { mutableStateOf(prefs.getBoolean("paired",false)) }
        var wireless by remember { mutableStateOf(prefs.getBoolean("wirelessConfirmed",false)) }
        var batterySkipped by remember { mutableStateOf(prefs.getBoolean("batterySkipped",false)) }
        var welcomed by remember { mutableStateOf(prefs.getBoolean("welcomed",false)) }
        var connected by remember { mutableStateOf(Adb.verified) }
        var active by remember { mutableStateOf(RecordingService.active) }
        var recordingState by remember { mutableStateOf(RecordingService.state) }
        var recordingGuide by remember { mutableStateOf(RecordingService.guideText) }
        var tab by rememberSaveable { mutableStateOf("Home") }
        var setupOpen by rememberSaveable { mutableStateOf(false) }
        var showPair by rememberSaveable { mutableStateOf(false) }
        var help by remember { mutableStateOf<String?>(null) }
        var resetDialog by remember { mutableStateOf(false) }
        var pairPort by rememberSaveable { mutableStateOf(prefs.getString("pairPort","").orEmpty()) }
        var connectPort by rememberSaveable { mutableStateOf(prefs.getString("connectPort","").orEmpty()) }
        var code by remember { mutableStateOf("") }
        var status by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var rawId by rememberSaveable { mutableStateOf("0") }
        var rawIso by rememberSaveable { mutableStateOf("100") }
        var rawExposure by rememberSaveable { mutableStateOf("10") }
        var channel by remember { mutableStateOf(prefs.getString("channel","Beta") ?: "Beta") }
        var release by remember { mutableStateOf<Updater.Release?>(null) }
        var reportFiles by remember { mutableStateOf(sessions()) }
        var archives by remember { mutableStateOf(exports()) }
        val scope=rememberCoroutineScope()
        LaunchedEffect(Unit){
            while(true){
                camera=granted(Manifest.permission.CAMERA); notify=notifications(); battery=unrestricted()
                developer=developerEnabled(); connected=Adb.verified; wifi=LocalAdbDiscovery.wifiAssociated(this@MainActivity)
                active=RecordingService.active; recordingState=RecordingService.state; recordingGuide=RecordingService.guideText
                if(!busy&&!importing){reportFiles=sessions();archives=exports()}
                delay(700)
            }
        }
        LaunchedEffect(importMessage){if(importMessage.isNotBlank())status=importMessage}
        val required=camera&&notify
        val complete=welcomed&&required&&(connected||limited)&&(battery||batterySkipped||limited)
        val working=busy||importing
        val step=when { !welcomed->0; !required->1; limited&&!showPair->7; !developer&&!paired&&!connected->2; !wireless&&!paired&&!connected->3; (!paired&&!connected)||showPair->4; !connected->5; !battery&&!batterySkipped->6; else->7 }
        val labels=listOf("Welcome","Permissions","Developer options","Wireless debugging","Pair device","Verify connection","Battery","Ready")
        fun work(task:suspend ()->Unit){
            if(working)return
            busy=true
            scope.launch{try{task()}catch(e:CancellationException){throw e}catch(e:Exception){status=e.message ?: e.javaClass.simpleName}finally{busy=false}}
        }
        fun settings(action:String,data:Uri?=null){
            runCatching { startActivity(Intent(action).apply{if(data!=null)this.data=data}) }.onFailure{status="Open this page manually in Android Settings."}
        }
        fun connect(){
            if(!validPort(connectPort)){status="Enter a valid connection port (1–65535).";return}
            work {
                withContext(Dispatchers.IO){Adb.connect(this@MainActivity,connectPort.toInt())}
                connected=Adb.verified;paired=true;showPair=false;wireless=true;limited=false
                prefs.edit().putBoolean("paired",true).putBoolean("wirelessConfirmed",true).putBoolean("limitedMode",false).putString("connectPort",connectPort).apply()
                status="ADB shell verified (UID 2000)"
            }
        }
        fun discover(pairing:Boolean){
            work {
                val port=withContext(Dispatchers.IO){LocalAdbDiscovery.discover(this@MainActivity,if(pairing)LocalAdbDiscovery.PAIRING else LocalAdbDiscovery.CONNECT)}
                if(port==null){status="No local ADB advertisement found. Enable Wireless debugging and enter the port manually.";return@work}
                if(pairing){pairPort=port.toString();prefs.edit().putString("pairPort",pairPort).apply()}
                else{connectPort=port.toString();prefs.edit().putString("connectPort",connectPort).apply()}
                status="Found local "+(if(pairing)"pairing" else "connection")+" port: "+port
            }
        }
        fun useStandard(){
            limited=true;showPair=false;setupOpen=false;tab="Home"
            prefs.edit().putBoolean("limitedMode",true).apply()
            status="Standard mode: Camera2 and RAW available. HAL shell dumps and live logs require ADB."
        }
        fun setupAdb(){
            limited=false;setupOpen=true;tab="Home"
            prefs.edit().putBoolean("limitedMode",false).apply()
        }
        fun startRecording(guided:Boolean){
            if(!connected||!notify){status="Complete ADB and notification setup first";setupOpen=true;return}
            runCatching { startForegroundService(Intent(this,RecordingService::class.java).putExtra("guided",guided)); active=true;tab="Session" }.onFailure{status=it.message.orEmpty()}
        }
        fun openMiCamera(){
            val launch=packageManager.getLaunchIntentForPackage("com.android.camera")
            if(launch!=null)startActivity(launch) else status="Open your preferred camera app manually."
        }
        fun newZip(save:Boolean){work {
            val file=withContext(Dispatchers.IO){Diagnostics.zip(this@MainActivity)}
            archives=exports();status="Report prepared"
            if(save){pendingSave=file;saveReport.launch(file.name)}else share(file)
        }}
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)){
            Row(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Image(painterResource(R.drawable.ic_gcamlogger),contentDescription="GCamLogger logo",modifier=Modifier.size(46.dp))
                Column(Modifier.weight(1f)){
                    Text("GCamLogger",style=MaterialTheme.typography.headlineSmall)
                    Text("Camera diagnostics • v"+BuildConfig.VERSION_NAME,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick={setupOpen=!setupOpen;tab="Home"}){Text(if(setupOpen)"Home" else "Setup")}
            }
            if(working) LinearProgressIndicator(Modifier.fillMaxWidth())
            if(status.isNotBlank()){
                Surface(color=MaterialTheme.colorScheme.surfaceVariant,modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp),shape=MaterialTheme.shapes.medium){
                    Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically){
                        Text(status,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                        TextButton(onClick={getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("GCamLogger status",status))}){Text("Copy")}
                        TextButton(onClick={status=""}){Text("×")}
                    }
                }
            }
            val onboarding=tab=="Home" && (!complete||setupOpen||showPair)
            key(tab,onboarding,if(onboarding)step else 0){
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                    if(onboarding){
                        Text("Setup • ${step+1} of 8",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                        LinearProgressIndicator(progress={step/7f},modifier=Modifier.fillMaxWidth())
                        Text(labels[step],style=MaterialTheme.typography.headlineMedium)
                        when(step){
                            0->Panel("Your camera testing companion","Collect camera capabilities, HAL logs and RAW samples for GCam tuning. Everything stays on your phone until you share it."){
                                Image(painterResource(R.drawable.ic_gcamlogger),contentDescription=null,modifier=Modifier.size(88.dp).align(Alignment.CenterHorizontally))
                                Action("Get started"){welcomed=true;prefs.edit().putBoolean("welcomed",true).apply()}
                            }
                            1->Panel("Allow essential access","Only missing permissions are requested. Camera access is used for RAW tests; notifications control background logging."){
                                StatusLine("Camera",camera);StatusLine("Notifications",notify)
                                if(!required) Action("Grant missing permissions"){requestMissing()}
                                Secondary("Open app settings"){settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+packageName))}
                            }
                            2->Panel("Unlock developer options","Open Settings → About phone → Build number. Tap Build number seven times and enter your lock-screen PIN if asked. On MIUI, tap the OS/MIUI version instead."){
                                Action("Open About phone"){settings(Settings.ACTION_DEVICE_INFO_SETTINGS)}
                                Secondary("Open developer options"){settings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)}
                                Text("This step advances when developer options are detected. Menu names vary by ROM.",style=MaterialTheme.typography.bodySmall)
                            }
                            3->Panel("Enable Wireless debugging","GCamLogger connects to this phone only, at 127.0.0.1. Android 16 normally requires an actual Wi-Fi association to start Wireless debugging."){
                                StatusLine("Wi-Fi network connected",wifi)
                                if(!wifi){Text("Wi-Fi being switched on is not enough. If you have only mobile data, use standard mode until Android can start its ADB daemon.",color=MaterialTheme.colorScheme.onSurfaceVariant);Secondary("Open Wi-Fi settings"){settings(Settings.ACTION_WIFI_SETTINGS)}}
                                Action("Open developer options"){settings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)}
                                Secondary("Wireless debugging is enabled"){wireless=true;prefs.edit().putBoolean("wirelessConfirmed",true).apply()}
                            }
                            4->Panel("Pair this phone","Keep the pairing dialog open using split screen: open Recents, choose the app icon or split-screen option, then select Settings."){
                                Text("In Developer options → Wireless debugging, tap Pair device with pairing code. Copy the six-digit code and the number after the colon in IP address & port.",style=MaterialTheme.typography.bodyMedium)
                                PortExample("Pairing dialog","192.168.1.8:37145","37145","Example pairing code: 123456")
                                Secondary("Where do I find this?"){help="pair"}
                                Secondary("Find local pairing port",!working){discover(true)}
                                Secondary("Open developer options"){settings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)}
                                OutlinedTextField(pairPort,{pairPort=it.filter(Char::isDigit).take(5);prefs.edit().putString("pairPort",pairPort).apply()},label={Text("Pairing port")},placeholder={Text("37145")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.fillMaxWidth(),isError=pairPort.isNotEmpty()&&!validPort(pairPort))
                                OutlinedTextField(code,{code=it.filter(Char::isDigit).take(6)},label={Text("Six-digit pairing code")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword),visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth())
                                Action("Pair device",!working&&validPort(pairPort)&&code.length==6){work {
                                    val ok=withContext(Dispatchers.IO){Adb.pair(this@MainActivity,pairPort.toInt(),code)}
                                    code=""
                                    if(ok){paired=true;showPair=false;prefs.edit().putBoolean("paired",true).apply();status="Paired. Use the separate connection port next."}else status="Pairing failed. Open a new pairing dialog and check the port and code."
                                }}
                                Secondary("Already paired? Connect instead"){paired=true;showPair=false;prefs.edit().putBoolean("paired",true).apply()}
                            }
                            5->Panel("Connect and verify","Return to the main Wireless debugging screen (close the pairing dialog). Under IP address & Port, enter only the number after the colon. It is NOT the pairing port."){
                                PortExample("Wireless debugging","192.168.1.8:39011","39011","Use the current port on your phone.")
                                Secondary("Where do I find this?"){help="connect"}
                                Secondary("Find local connection port",!working){discover(false)}
                                Secondary("Open developer options"){settings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)}
                                OutlinedTextField(connectPort,{connectPort=it.filter(Char::isDigit).take(5);prefs.edit().putString("connectPort",connectPort).apply()},label={Text("Connection port")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.fillMaxWidth(),isError=connectPort.isNotEmpty()&&!validPort(connectPort))
                                Action("Connect & verify shell",!working&&validPort(connectPort)){connect()}
                                Secondary("Pair again",!working){showPair=true}
                            }
                            6->Panel("Keep logging in the background","Disable battery optimization for GCamLogger to reduce interruptions during camera tests. Some ROMs also have a separate per-app background setting."){
                                Action("Open battery optimization"){settings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)}
                                Secondary("Open app settings"){settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+packageName))}
                                Secondary("Continue anyway"){batterySkipped=true;prefs.edit().putBoolean("batterySkipped",true).apply();setupOpen=false}
                                Text("You can change this later. Android may still stop long-running tasks.",style=MaterialTheme.typography.bodySmall)
                            }
                            else->Panel("You're ready","Your device is connected. Start with a full hardware scan."){
                                Action("Open dashboard"){setupOpen=false;tab="Home"}
                                if(connected) Secondary("Test connection",!working&&!active){connect()} else Secondary("Set up ADB",!working&&!active){setupAdb()}
                                Secondary("Reset ADB setup",!working&&!active){resetDialog=true}
                            }
                        }
                        if(welcomed&&required&&!connected&&!limited) Secondary("Continue without ADB",!working){useStandard()}
                        Panel("Setup status"){
                            StatusLine("Camera",camera);StatusLine("Notifications",notify);StatusLine("Developer options",developer)
                            StatusLine("Pairing remembered",paired);StatusLine("ADB shell verified",connected)
                            StatusLine("Battery unrestricted",battery)
                            if(!battery&&batterySkipped)Text("Battery optimization skipped",style=MaterialTheme.typography.bodySmall)
                            if(paired&&!active) Secondary("Reset ADB setup",!working){resetDialog=true}
                        }
                        Text("If your ROM uses different menu names, search Settings for Developer options or Wireless debugging.",style=MaterialTheme.typography.bodySmall)
                    }else when(tab){
                        "Home"->{
                            Text("Your camera lab",style=MaterialTheme.typography.headlineMedium)
                            Text(Build.MODEL+" • "+Build.DEVICE+" • Android "+Build.VERSION.RELEASE,style=MaterialTheme.typography.bodyMedium)
                            Panel(if(connected)"● ADB connected" else "Standard mode • No ADB",if(active)recordingState else if(connected)"Ready to collect evidence" else "Camera2 and RAW available; shell diagnostics unavailable"){
                                Secondary(if(connected)"Connection settings" else "Set up Wireless ADB",!active){setupAdb()}
                                if(active)Action("View recording"){tab="Session"}
                            }
                            Panel("Hardware scan",if(connected)"Inventory lenses, sensor metadata, stream maps, vendor and HAL data." else "Inventory lenses, sensor metadata and stream maps. Shell-only data is marked skipped."){
                                Action(if(connected)"Start full scan" else "Start standard scan",complete&&!working&&!active){work {
                                    val dir=withContext(Dispatchers.IO){Diagnostics.scan(this@MainActivity)}
                                    reportFiles=sessions();status="Scan saved: "+dir.name;tab="Reports"
                                }}
                            }
                            Panel("Live camera logging","Record camera service snapshots while using Mi Camera or GCam."){
                                Action("Start recording",connected&&notify&&!working&&!active){startRecording(false)}
                                Secondary("Guided camera tests",connected&&notify&&!working&&!active){startRecording(true)}
                                if(!connected)Text("Requires verified ADB shell access.",style=MaterialTheme.typography.bodySmall)
                            }
                            Panel("RAW sample lab","Collect three DNG frames at a chosen ISO and exposure."){
                                Action("Open RAW lab",complete&&!working&&!active){tab="RAW lab"}
                            }
                            Panel("Reports","Saved sessions and shareable ZIP files."){
                                Secondary("View reports"){tab="Reports"}
                            }
                        }
                        "Session"->Panel(if(active)"● Recording active" else "Recording session",recordingState){
                            if(recordingGuide.isNotBlank())Text(recordingGuide,style=MaterialTheme.typography.titleMedium)
                            if(active){
                                Action("Open Mi Camera"){openMiCamera()}
                                Secondary("Mark done / next"){startService(Intent(this@MainActivity,RecordingService::class.java).setAction("mark"))}
                                Secondary("Skip test"){startService(Intent(this@MainActivity,RecordingService::class.java).setAction("skip"))}
                                Action("Stop recording"){startService(Intent(this@MainActivity,RecordingService::class.java).setAction("stop"))}
                                Text("Use the notification to mark steps while your camera is open. Captures are not automatically detected.",style=MaterialTheme.typography.bodySmall)
                            }else{
                                Action("Start guided test",connected&&notify&&!working){startRecording(true)}
                                Secondary("Start passive logging",connected&&notify&&!working){startRecording(false)}
                                Secondary("View saved sessions"){tab="Reports"}
                            }
                        }
                        "RAW lab"->Panel("Manual RAW samples","Close other camera apps. Use a stable phone and uniform light; cover the lens for dark frames. Check your hardware scan for camera IDs and supported ranges."){
                            OutlinedTextField(rawId,{rawId=it},label={Text("Camera ID")},singleLine=true,modifier=Modifier.fillMaxWidth())
                            OutlinedTextField(rawIso,{rawIso=it},label={Text("ISO")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.fillMaxWidth())
                            OutlinedTextField(rawExposure,{rawExposure=it},label={Text("Exposure (ms)")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),modifier=Modifier.fillMaxWidth())
                            Action("Capture 3 RAW frames",camera&&!active&&!working&&rawId.isNotBlank()&&(rawIso.toIntOrNull()?:0)>0&&(rawExposure.toDoubleOrNull()?:0.0)>0){work {
                                val dir=withContext(Dispatchers.IO){RawLab.capture(this@MainActivity,rawId,rawIso.toInt(),rawExposure.toDouble())}
                                status="RAW samples saved: "+dir.name;reportFiles=sessions();tab="Reports"
                            }}
                            if(!camera)Secondary("Grant camera permission"){requestMissing()}
                            Secondary("Back to dashboard"){tab="Home"}
                        }
                        "Reports"->{
                            Text("Reports & evidence",style=MaterialTheme.typography.headlineMedium)
                            Panel("Export diagnostics","ZIP includes all collected sessions and imported media. Review private information before sharing."){
                                Action("Share diagnostic ZIP",!working&&!active&&reportFiles.isNotEmpty()){newZip(false)}
                                Secondary("Save ZIP to a folder",!working&&!active&&reportFiles.isNotEmpty()){newZip(true)}
                                Secondary("Import photos / videos",!working&&!active){media.launch(arrayOf("image/*","video/*","application/octet-stream"))}
                            }
                            Panel("Saved sessions","${reportFiles.size} local sessions"){
                                if(reportFiles.isEmpty())Text("Nothing collected yet.")
                                reportFiles.take(30).forEach{ f ->
                                    Text(f.name,style=MaterialTheme.typography.titleSmall)
                                    Text(DateFormat.getDateTimeInstance().format(Date(f.lastModified())),style=MaterialTheme.typography.bodySmall)
                                    HorizontalDivider()
                                }
                            }
                            Panel("Recent exports","Cached ZIPs may be removed by Android. Save important reports to a folder."){
                                if(archives.isEmpty())Text("No ZIP exports yet.")
                                archives.take(15).forEach{ f ->
                                    Text(f.name,style=MaterialTheme.typography.titleSmall)
                                    Text(formatBytes(f.length()),style=MaterialTheme.typography.bodySmall)
                                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                        TextButton(enabled=!working,onClick={share(f)}){Text("Share")}
                                        TextButton(enabled=!working,onClick={pendingSave=f;saveReport.launch(f.name)}){Text("Save")}
                                    }
                                    HorizontalDivider()
                                }
                            }
                        }
                        "Updates"->{
                            Text("App updates",style=MaterialTheme.typography.headlineMedium)
                            Panel("Version "+BuildConfig.VERSION_NAME,"Signed GitHub release channel."){
                                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                    listOf("Stable","Beta","Nightly").forEach{ c -> FilterChip(selected=channel==c,onClick={channel=c;prefs.edit().putString("channel",c).apply()},label={Text(c)}) }
                                }
                                Action("Check for updates",!working&&!active){work{
                                    release=withContext(Dispatchers.IO){Updater.check(channel)}
                                    if(release==null)status="No newer $channel release found"
                                }}
                                Secondary("Open GitHub releases"){runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/shbhmprdhi/gcamlogger/releases")))}.onFailure{status="No browser available"}}
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=6.dp),horizontalArrangement=Arrangement.SpaceEvenly){
                listOf("Home","Session","Reports","Updates").forEach{ item ->
                    if(tab==item || item=="Home"&&tab=="RAW lab") FilledTonalButton(onClick={tab=item;setupOpen=false},contentPadding=PaddingValues(horizontal=10.dp,vertical=8.dp)){Text(item)}
                    else TextButton(onClick={tab=item;setupOpen=false},contentPadding=PaddingValues(horizontal=10.dp,vertical=8.dp)){Text(item)}
                }
            }
        }
        help?.let { which ->
            AlertDialog(onDismissRequest={help=null},title={Text(if(which=="pair")"Find the pairing port" else "Find the connection port")},text={
                Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                    Text(if(which=="pair")"1. Settings → Developer options → Wireless debugging.\n2. Tap Pair device with pairing code.\n3. Keep the dialog open in split screen.\n4. Enter the six-digit code and the port after the colon." else "1. Close the pairing dialog.\n2. Stay on the main Wireless debugging screen.\n3. Read IP address & Port.\n4. Enter only the last number, after the colon.")
                    PortExample(if(which=="pair")"Pairing dialog" else "Wireless debugging",if(which=="pair")"192.168.1.8:37145" else "192.168.1.8:39011",if(which=="pair")"37145" else "39011","Example only — use your own port.")
                }
            },confirmButton={TextButton(onClick={help=null}){Text("Got it")}})
        }
        if(resetDialog) AlertDialog(onDismissRequest={resetDialog=false},title={Text("Reset ADB setup?")},text={Text("Disconnect the app and clear saved pairing progress and ports. Existing reports are retained. Android may still remember the paired identity; remove it in Wireless debugging if needed.")},confirmButton={TextButton(onClick={
            resetDialog=false
            work {
                withContext(Dispatchers.IO){Adb.disconnect()}
                connected=false;paired=false;wireless=false;limited=false;pairPort="";connectPort="";code="";showPair=false;setupOpen=true;tab="Home"
                prefs.edit().remove("limitedMode").remove("paired").remove("wirelessConfirmed").remove("pairPort").remove("connectPort").apply()
                status="ADB setup reset"
            }
        }){Text("Reset")}},dismissButton={TextButton(onClick={resetDialog=false}){Text("Cancel")}})
        release?.let{r ->
            AlertDialog(onDismissRequest={release=null},title={Text("Update available • "+r.tag)},text={
                Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text(formatBytes(r.bytes)+" • "+channel)
                    Text("Downloading over mobile data may incur charges.")
                    Text("What's changed",style=MaterialTheme.typography.titleMedium);Text(r.notes)
                }
            },confirmButton={TextButton(onClick={
                release=null
                work {
                    if(!packageManager.canRequestPackageInstalls()){
                        settings(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+packageName));status="Allow installs, then check for updates again."
                    }else{
                        val apk=withContext(Dispatchers.IO){Updater.download(this@MainActivity,r)}
                        val uri=FileProvider.getUriForFile(this@MainActivity,packageName+".files",apk)
                        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }
                }
            }){Text("Update")}},dismissButton={TextButton(onClick={release=null}){Text("Later")}})
        }
    }
    @Composable private fun PortExample(title:String,address:String,port:String,caption:String){
        Surface(color=MaterialTheme.colorScheme.surface,shape=MaterialTheme.shapes.medium,modifier=Modifier.fillMaxWidth()){
            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                Text(title,style=MaterialTheme.typography.labelMedium)
                Text("IP address & port",style=MaterialTheme.typography.bodySmall)
                Text(address,style=MaterialTheme.typography.titleMedium)
                Text("Enter: "+port,color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.titleLarge)
                Text(caption,style=MaterialTheme.typography.bodySmall)
            }
        }
    }
    private fun formatBytes(bytes:Long)=android.text.format.Formatter.formatFileSize(this,bytes)
}
