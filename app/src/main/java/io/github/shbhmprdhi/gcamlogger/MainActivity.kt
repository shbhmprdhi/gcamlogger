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
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
                var count=0
                uris.forEachIndexed{i,uri->runCatching{
                    val ext=android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(contentResolver.getType(uri)?:"")?:"bin"
                    val input=contentResolver.openInputStream(uri)?:error("Cannot read file")
                    input.use{source->folder.resolve("media-"+i+"."+ext).outputStream().use{source.copyTo(it)}};count++
                }.onFailure{folder.resolve("errors.txt").appendText(it.toString()+"\n")}}
                "Imported "+count+" of "+uris.size+" files"
            }.getOrElse{"Import failed: "+it.message}
            withContext(Dispatchers.Main){externalStatus=msg;externalBusy=false}
        }}
    }
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{
        MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xFFC6D5FF),secondary=Color(0xFFB0C9C5),background=Color(0xFF101319),surface=Color(0xFF181D26),surfaceVariant=Color(0xFF232B38))){Surface(Modifier.fillMaxSize()){Screen()}}
    }}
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
        var camera by remember{mutableStateOf(granted(Manifest.permission.CAMERA))}
        var notify by remember{mutableStateOf(notifyGranted())}
        var connected by remember{mutableStateOf(UsbBridge.verified)}
        var token by remember{mutableStateOf("")}
        var active by remember{mutableStateOf(RecordingService.active)}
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
        LaunchedEffect(Unit){
            while(true){
                camera=granted(Manifest.permission.CAMERA);notify=notifyGranted()
                connected=UsbBridge.verified;active=RecordingService.active;guide=RecordingService.guideText;state=RecordingService.state
                if(camera&&ids.isEmpty())ids=runCatching{LiveProbe.ids(this@MainActivity)}.getOrDefault(emptyList())
                delay(700)
            }
        }
        LaunchedEffect(externalStatus){if(externalStatus.isNotBlank())status=externalStatus}
        fun work(task:suspend ()->Unit){if(working)return;busy=true;scope.launch{try{task()}catch(e:CancellationException){throw e}catch(e:Exception){status=e.message?:e.toString()}finally{busy=false}}}
        fun settings(action:String){runCatching{startActivity(Intent(action))}.onFailure{status="Open this setting manually"}}
        fun recording(guided:Boolean){
            if(!connected||!notify){status="Verify USB access and grant notifications first";tab="Setup";return}
            startForegroundService(Intent(this,RecordingService::class.java).putExtra("guided",guided));tab="Live"
        }
        fun export(saveFile:Boolean){work{
            val f=withContext(Dispatchers.IO){UnifiedReport.export(this@MainActivity)}
            status="Unified JSON ready: "+android.text.format.Formatter.formatFileSize(this@MainActivity,f.length())
            if(saveFile){pending=f;save.launch(f.name)}else share(f)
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
                            Text("On the laptop, install Python 3 and official Android Platform Tools. Run desktop/Activate-GCamLogger.bat (Windows) or python3 desktop/usb_bridge.py. Keep the cable and laptop window open.")
                            OutlinedTextField(token,{token=it.trim()},label={Text("Session token from laptop")},singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
                            Action("Verify USB shell",!working&&!active&&token.length>=20){work{
                                val id=withContext(Dispatchers.IO){UsbBridge.connect(token)}
                                token="";connected=true;status="Verified: "+id;tab="Scan"
                            }}
                            Secondary("Continue with standard access"){tab="Scan"}
                        }else Panel("2. USB shell verified",UsbBridge.identity){
                            Text("Keep the laptop connected throughout privileged diagnostics. Disconnecting removes shell access.")
                            Secondary("Disconnect",!active&&!working){UsbBridge.disconnect();connected=false}
                            Action("Open diagnostics"){tab="Scan"}
                        }
                    }
                    "Scan"->{
                        Text("Hardware & runtime",style=MaterialTheme.typography.headlineMedium)
                        Panel(if(connected)"Full USB hardware scan" else "Standard hardware scan","Camera IDs, matrices, vendor tags, stream maps and accessible sensor characteristics. USB adds HAL and vendor dumps."){
                            Action("Collect hardware evidence",camera&&!working&&!active){work{
                                val f=withContext(Dispatchers.IO){Diagnostics.scan(this@MainActivity)}
                                status="Scan saved: "+f.name
                            }}
                            if(!connected)Secondary("Connect USB for HAL evidence"){tab="Setup"}
                        }
                        Panel("Per-lens live feed probe","Runs an eight-second native YUV stream per camera, records actual frame timing, luma histograms and capture-result keys including exposure, gains, noise and physical IDs. Point the lens at a well-lit scene."){
                            if(ids.isEmpty())Text("Grant camera access to enumerate public camera IDs.")
                            ids.forEach{id->Secondary("Probe camera "+id,camera&&!working&&!active){work{
                                val f=withContext(Dispatchers.IO){LiveProbe.capture(this@MainActivity,id)}
                                status="Probe saved: "+f.name+" — check result status in JSON"
                            }}}
                            Action("Probe all accessible cameras",camera&&ids.isNotEmpty()&&!working&&!active){work{
                                val list=ids
                                for(id in list){status="Testing camera "+id;withContext(Dispatchers.IO){LiveProbe.capture(this@MainActivity,id)}}
                                status="All "+list.size+" camera probes attempted; individual outcomes in JSON"
                            }}
                        }
                    }
                    "Live"->{
                        Text("Stock & GCam live logs",style=MaterialTheme.typography.headlineMedium)
                        Panel(if(active)"● Recording" else "Record external camera apps",state){
                            if(active){
                                Text(guide,style=MaterialTheme.typography.titleMedium)
                                Secondary("Open Mi Camera"){val launch=packageManager.getLaunchIntentForPackage("com.android.camera");if(launch!=null)startActivity(launch)else status="Open your camera manually"}
                                Secondary("Mark / next"){startService(Intent(this@MainActivity,RecordingService::class.java).setAction("mark"))}
                                Secondary("Skip"){startService(Intent(this@MainActivity,RecordingService::class.java).setAction("skip"))}
                                Action("Stop logging"){startService(Intent(this@MainActivity,RecordingService::class.java).setAction("stop"))}
                            }else{
                                Action("Guided lens and mode tests",connected&&notify&&!working){recording(true)}
                                Secondary("Start free recording",connected&&notify&&!working){recording(false)}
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
                        Action("Capture 3 RAW frames",camera&&!working&&!active&&(iso.toIntOrNull()?:0)>0&&(exposure.toDoubleOrNull()?:0.0)>0){work{
                            val f=withContext(Dispatchers.IO){RawLab.capture(this@MainActivity,selected,iso.toInt(),exposure.toDouble())}
                            status="RAW set saved: "+f.name
                        }}
                    }
                    "Report"->{
                        Text("Unified calibration report",style=MaterialTheme.typography.headlineMedium)
                        Panel("One JSON file","Includes all local sessions, structured Camera2 values, runtime feed results, RAW metadata, shell logs and original media encoded as base64. Can be large. Review before sharing: media and system logs may contain private information."){
                            Action("Save single JSON",!working&&!active){export(true)}
                            Secondary("Share single JSON",!working&&!active){export(false)}
                            Secondary("Import original photos / videos / XML",!working&&!active){media.launch(arrayOf("image/*","video/*","application/xml","text/xml","application/octet-stream"))}
                            Text("Saved sessions: "+(File(filesDir,"sessions").listFiles()?.count{it.isDirectory}?:0))
                        }
                        Panel("App updates"){
                            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){listOf("Stable","Beta","Nightly").forEach{c->FilterChip(selected=channel==c,onClick={channel=c;prefs.edit().putString("channel",c).apply()},label={Text(c)})}}
                            Action("Check for updates",!working&&!active){work{release=withContext(Dispatchers.IO){Updater.check(channel)};if(release==null)status="No newer release found"}}
                        }
                    }
                }
            }}
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal=4.dp,vertical=4.dp),horizontalArrangement=Arrangement.SpaceEvenly){
                listOf("Setup","Scan","Live","RAW","Report").forEach{item->TextButton(onClick={tab=item},contentPadding=PaddingValues(horizontal=7.dp,vertical=6.dp)){Text(item,color=if(tab==item)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)}}
            }
        }
        release?.let{r->AlertDialog(onDismissRequest={release=null},title={Text("Update "+r.tag)},text={Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState())){Text(r.notes)}},confirmButton={TextButton(onClick={release=null;work{
            if(!packageManager.canRequestPackageInstalls()){startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+packageName)));status="Allow installs and check again"}
            else{val apk=withContext(Dispatchers.IO){Updater.download(this@MainActivity,r)};val uri=FileProvider.getUriForFile(this@MainActivity,packageName+".files",apk);startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}
        }}){Text("Install")}},dismissButton={TextButton(onClick={release=null}){Text("Later")}})}
    }
}
