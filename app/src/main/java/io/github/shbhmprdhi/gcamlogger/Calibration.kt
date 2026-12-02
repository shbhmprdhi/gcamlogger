package io.github.shbhmprdhi.gcamlogger

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object Calibration {
    data class Task(val id:String,val title:String,val instruction:String,val kind:String,val camera:String="",val iso:Int=0,val factor:Double=1.0)
    fun tasks(context:Context):List<Task>{
        val cm=context.getSystemService(CameraManager::class.java)
        val list=mutableListOf(Task("validation","1 · USB validation","Connect USB, keep other camera apps closed. Scan hardware and probe every public Camera2 ID while collecting shell logs.","validation"))
        val raw=runCatching{cm.cameraIdList.mapNotNull{id->runCatching{
            val c=cm.getCameraCharacteristics(id)
            val caps=(c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf())
            val range=c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            if(range==null||!caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)||!caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR))null
            else Triple(id,range.lower,range.upper)
        }.getOrNull()}}.getOrDefault(emptyList())
        // Include logical IDs too: do not silently assume aliases equal physical sensors.
        for((id,lo,hi) in raw){
            val ladder=(listOf(lo,50,100,200,400,800,1600,3200,hi).filter{it in lo..hi}).distinct().sorted()
            for(iso in ladder)for((label,factor) in listOf("low" to 0.25,"mid" to 0.5,"high" to 1.0)){
                list.add(Task("flat-$id-$iso-$label","Camera $id · flat · ISO $iso · $label","Fill the frame with a uniformly lit matte target. Keep lighting fixed and avoid clipping. Set reference exposure so high is below saturation.","raw",id,iso,factor))
            }
            for(iso in ladder)for((label,factor) in listOf("low" to 0.25,"mid" to 0.5,"high" to 1.0)){
                list.add(Task("dark-$id-$iso-$label","Camera $id · dark · ISO $iso · $label","Cover this lens completely with an opaque material. Keep it covered. Use the same reference exposure as flat-field.","raw",id,iso,factor))
            }
            for(light in listOf("daylight","warm","cool")){
                list.add(Task("gray-$id-$light","Camera $id · gray card · $light","Fill the frame with a neutral gray card under $light illumination. Avoid mixed light and reflections; adjust reference exposure to avoid clipping.","raw",id,lo,1.0))
            }
        }
        list.add(Task("stock","Stock camera comparison","Run notification-guided Mi Camera tests; unsupported modes must be skipped.","external"))
        list.add(Task("bsg","BSG GCam comparison","Run notification-guided BSG tests. Include 1080p60 session 32772 if supported.","external"))
        for(app in listOf("stock","bsg")){
            for(mode in listOf("1080p30","1080p60","4K30","slow-motion","EIS-off","EIS-on","matching-photos")){
                list.add(Task("media-$app-$mode","Import $app · $mode","Select original files from the matching guided test, not screenshots or transcoded copies. Skip explicitly if unavailable.","media"))
            }
        }
        list.add(Task("media-bsg-xml","Import BSG XML","Export the exact BSG configuration and select the XML file.","media"))
        return list
    }
    private fun folder(context:Context)=CalibrationRun.progressFile(context).parentFile!!
    @Synchronized fun record(context:Context,id:String,status:String,evidence:String="",detail:String=""){
        val f=folder(context).resolve("progress.json")
        val obj=runCatching{JSONObject(f.readText())}.getOrDefault(JSONObject())
        val history=obj.optJSONArray("history")?:JSONArray()
        CalibrationRun.event(context,"task-"+status,id+" "+evidence)
        val row=JSONObject().put("task",id).put("status",status).put("evidenceSession",evidence).put("detail",detail).put("epochMs",System.currentTimeMillis())
        history.put(row);obj.put("history",history)
        val latest=obj.optJSONObject("latest")?:JSONObject();latest.put(id,row);obj.put("latest",latest)
        val tmp=f.resolveSibling("progress.tmp");tmp.writeText(obj.toString());check(tmp.renameTo(f)){"Cannot save calibration progress"}
    }
    @Synchronized fun statuses(context:Context):Map<String,String>{
        val latest=runCatching{JSONObject(folder(context).resolve("progress.json").readText()).getJSONObject("latest")}.getOrDefault(JSONObject())
        return latest.keys().asSequence().associateWith{latest.getJSONObject(it).optString("status")}
    }
    fun exposure(context:Context,task:Task,referenceMs:Double):Double{
        require(referenceMs.isFinite()&&referenceMs>0){"Enter a positive reference exposure"}
        val range=context.getSystemService(CameraManager::class.java).getCameraCharacteristics(task.camera).get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?:error("No exposure range")
        // Keep a common reference exposure for dark and flat at each lens/ISO.
        return (referenceMs*task.factor*(100.0/task.iso)).coerceIn(range.lower/1e6,range.upper/1e6)
    }
    fun validation(context:Context,progress:(String)->Unit):File{
        val dir=Diagnostics.session(context,"validation")
        val result=JSONObject().put("startedEpochMs",System.currentTimeMillis())
        val probes=JSONArray()
        val usb=UsbBridge.verified
        val ownsLogs=usb&&!RecordingService.comprehensive
        result.put("usbAtStart",usb)
        try{
            if(ownsLogs){UsbBridge.shell("bridge log start");runCatching{dir.resolve("watch-start.txt").writeText(Diagnostics.redact(UsbBridge.shell("cmd media.camera watch start -m 3a")))}}
            progress("Collecting hardware and HAL baseline")
            val scan=Diagnostics.scan(context);result.put("hardwareSession",scan.name)
            for(id in LiveProbe.ids(context)){
                if(RecordingService.pauseRequested||!UsbBridge.verified)break
                progress("Validating camera $id")
                val f=LiveProbe.capture(context,id)
                val r=runCatching{JSONObject(f.resolve("feed.json").readText()).optString("status")}.getOrDefault("unknown")
                probes.put(JSONObject().put("cameraId",id).put("session",f.name).put("status",r))
                if(ownsLogs&&UsbBridge.verified){
                    runCatching{dir.resolve("logcat.txt").appendText("\n--- camera $id ---\n"+Diagnostics.redact(UsbBridge.shell("logcat -d -t 700 -v epoch -s CameraService Camera3-Device CamX CHI QCamera MiuiCamera MediaCodec CCodec AndroidRuntime",500000)))}
                    runCatching{dir.resolve("camera-snapshots.txt").appendText("\n--- camera $id ---\n"+Diagnostics.redact(UsbBridge.shell("dumpsys media.camera",1000000)))}
                }
            }
            result.put("status",if(usb&&UsbBridge.verified&&probes.length()==LiveProbe.ids(context).size&&probes.length()>0&&(0 until probes.length()).all{probes.getJSONObject(it).optString("status")=="completed"})"completed" else "partial")
        }catch(e:Exception){result.put("status","failed").put("error",e.toString())}
        finally{
            if(ownsLogs&&UsbBridge.verified){
                runCatching{dir.resolve("logcat.txt").appendText("\n"+Diagnostics.redact(UsbBridge.shell("bridge log stop",500000,5)))}
                runCatching{UsbBridge.shell("cmd media.camera watch stop",10000,5)}
            }
            result.put("probes",probes).put("endedEpochMs",System.currentTimeMillis())
            dir.resolve("validation.json").writeText(result.toString(2))
        }
        return dir
    }
}
