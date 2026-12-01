package io.github.shbhmprdhi.gcamlogger

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import java.io.File

class MainActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    private val media = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if(uris.isNotEmpty()) {
            val dir = Diagnostics.session(this,"selected-media")
            Thread {
                uris.forEachIndexed { i, uri ->
                    runCatching {
                        val mime = contentResolver.getType(uri) ?: "application/octet-stream"
                        val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
                        contentResolver.openInputStream(uri)?.use { input -> dir.resolve("media-"+i+"."+ext).outputStream().use { input.copyTo(it) } }
                    }.onFailure { dir.resolve("errors.txt").appendText(it.toString()+"\n") }
                }
            }.start()
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme=darkColorScheme()) { Surface(Modifier.fillMaxSize()) { Screen() } } }
    }
    private fun requestPermissions() {
        val list = mutableListOf(Manifest.permission.CAMERA)
        if(Build.VERSION.SDK_INT>=33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        permissions.launch(list.toTypedArray())
    }
    private fun share(file:File) {
        val uri = FileProvider.getUriForFile(this,packageName+".files",file)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Share diagnostic report"))
    }
    @Composable private fun Screen() {
        var pairPort by remember { mutableStateOf("") }
        var code by remember { mutableStateOf("") }
        var connectPort by remember { mutableStateOf("") }
        var status by remember { mutableStateOf("Pair with your own device to begin") }
        var busy by remember { mutableStateOf(false) }
        var active by remember { mutableStateOf(RecordingService.active) }
        var recordingState by remember { mutableStateOf(RecordingService.state) }
        var connected by remember { mutableStateOf(Adb.verified) }
        var release by remember { mutableStateOf<Updater.Release?>(null) }
        var channel by remember { mutableStateOf("Stable") }
        val scope=rememberCoroutineScope()
        LaunchedEffect(Unit) { while(true) { active=RecordingService.active; recordingState=RecordingService.state; connected=Adb.verified; delay(750) } }
        fun work(task:suspend ()->Unit) {
            if(busy) return
            busy=true
            scope.launch {
                try { task() } catch(e:Exception) { status=e.message ?: e.toString() } finally { busy=false }
            }
        }
        fun startRecording(guided:Boolean) {
            if(!Adb.verified) { status="Verify ADB before recording"; return }
            if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) { status="Allow notifications for recording controls"; requestPermissions(); return }
            startForegroundService(Intent(this,RecordingService::class.java).putExtra("guided",guided))
            active=true
        }
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("GCamLogger",style=MaterialTheme.typography.headlineLarge)
            Text(Build.MODEL+" • "+Build.DEVICE+" • v"+BuildConfig.VERSION_NAME)
            Text(if(connected) "ADB shell verified" else "ADB not verified",color=MaterialTheme.colorScheme.primary)
            Text(status)
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text("1 • Setup",style=MaterialTheme.typography.titleLarge)
                    Text("Allow notifications and camera access. Enable developer options and Wireless debugging. Use split screen to keep the pairing dialog open; enter its pairing port and six-digit code. Then enter the separate Wireless debugging connection port. Only localhost is used.")
                    OutlinedButton(onClick={requestPermissions()}) { Text("Permissions") }
                    OutlinedButton(onClick={runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }.onFailure { status="Open Developer options manually" }}) { Text("Developer options") }
                    OutlinedButton(onClick={ startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) { Text("Battery restrictions") }
                    OutlinedTextField(pairPort,{pairPort=it},label={Text("Pairing port")},singleLine=true)
                    OutlinedTextField(code,{code=it},label={Text("Six-digit pairing code")},singleLine=true)
                    Button(enabled=!busy&&!active,onClick={work {
                        val ok=withContext(Dispatchers.IO){Adb.pair(this@MainActivity,pairPort.toInt(),code)}
                        code=""; status=if(ok) "Paired. Enter the connection port." else "Pairing failed"
                    }}) { Text("Pair") }
                    OutlinedTextField(connectPort,{connectPort=it},label={Text("Connection port")},singleLine=true)
                    Button(enabled=!busy&&!active,onClick={work {
                        status=withContext(Dispatchers.IO){Adb.connect(this@MainActivity,connectPort.toInt())}
                        connected=Adb.verified
                    }}) { Text("Connect and verify") }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text("2 • Diagnostics",style=MaterialTheme.typography.titleLarge)
                    Button(onClick={work {
                        val dir=withContext(Dispatchers.IO){Diagnostics.scan(this@MainActivity)}
                        status="Scan saved: "+dir.name
                    }},enabled=!busy&&!active,modifier=Modifier.fillMaxWidth()) { Text("Full hardware scan") }
                    Button(onClick={startRecording(false)},enabled=!busy&&!active,modifier=Modifier.fillMaxWidth()) { Text("Live camera logging") }
                    Button(onClick={startRecording(true)},enabled=!busy&&!active,modifier=Modifier.fillMaxWidth()) { Text("Guided camera tests") }
                    Text(recordingState)
                    if(active) OutlinedButton(onClick={startService(Intent(this@MainActivity,RecordingService::class.java).setAction("stop"))}) { Text("Stop recording") }
                    OutlinedButton(onClick={
                        val launch=packageManager.getLaunchIntentForPackage("com.android.camera")
                        if(launch!=null) startActivity(launch) else status="Open your camera manually"
                    }) { Text("Open Mi Camera") }
                    Text("Use the ongoing notification to mark completed tests. Automatic capture detection is not implemented in this build.")
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text("3 • Evidence and reports",style=MaterialTheme.typography.titleLarge)
                    OutlinedButton(onClick={media.launch(arrayOf("image/*","video/*","application/octet-stream"))},enabled=!active&&!busy) { Text("Import selected photos / videos") }
                    Button(onClick={work { val zip=withContext(Dispatchers.IO){Diagnostics.zip(this@MainActivity)}; share(zip) }},enabled=!busy&&!active) { Text("Share diagnostic ZIP") }
                    Text("Review the archive before sharing. Imported media can contain private details and location metadata. No automatic upload.")
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text("4 • Updates",style=MaterialTheme.typography.titleLarge)
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        listOf("Stable","Beta","Nightly").forEach { c -> FilterChip(selected=channel==c,onClick={channel=c},label={Text(c)}) }
                    }
                    Button(onClick={work {
                        release=withContext(Dispatchers.IO){Updater.check(channel)}
                        if(release==null) status="No newer release found in "+channel
                    }},enabled=!busy&&!active) { Text("Check for updates") }
                }
            }
            Text("Preview build: hardware data and passive logs are available; active RAW calibration and XML mapping are planned.",style=MaterialTheme.typography.bodySmall)
        }
        release?.let { r ->
            AlertDialog(onDismissRequest={release=null},title={Text("Update available • "+r.tag)},text={
                Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())) {
                    Text(r.bytes.toString()+" bytes • "+channel)
                    Text("Download uses internet data.")
                    Text(r.notes)
                }
            },confirmButton={TextButton(onClick={
                release=null
                work {
                    if(!packageManager.canRequestPackageInstalls()) {
                        startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,android.net.Uri.parse("package:"+packageName)))
                        status="Allow installs, then check for updates again."
                    } else {
                        val apk=withContext(Dispatchers.IO){Updater.download(this@MainActivity,r)}
                        val uri=FileProvider.getUriForFile(this@MainActivity,packageName+".files",apk)
                        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }
                }
            }) { Text("Update") }},dismissButton={TextButton(onClick={release=null}) { Text("Later") }})
        }
    }
}
