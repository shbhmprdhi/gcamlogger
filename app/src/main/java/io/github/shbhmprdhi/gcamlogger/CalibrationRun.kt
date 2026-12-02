package io.github.shbhmprdhi.gcamlogger

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Persistent run identity, separate from the lifetime of the foreground service. */
object CalibrationRun {
    private fun prefs(context:Context)=context.getSharedPreferences("calibration_run",Context.MODE_PRIVATE)
    fun id(context:Context):String=prefs(context).getString("id","").orEmpty()
    fun folder(context:Context):File?=id(context).takeIf{it.matches(Regex("run-[A-Za-z0-9-]+"))}?.let{File(context.filesDir,"sessions/$it").apply{mkdirs()}}
    fun progressFile(context:Context):File=(folder(context)?:File(context.filesDir,"sessions/calibration-wizard").apply{mkdirs()}).resolve("progress.json")
    @Synchronized fun begin(context:Context,tasks:List<Calibration.Task>):String{
        check(!RecordingService.active){"Stop the current logging service first"}
        require(tasks.isNotEmpty()){"Camera inventory is not ready"}
        val id="run-"+System.currentTimeMillis()+"-"+UUID.randomUUID().toString().take(8)
        val dir=File(context.filesDir,"sessions/$id").apply{mkdirs()}
        val plan=JSONArray(tasks.map{JSONObject().put("id",it.id).put("title",it.title).put("kind",it.kind).put("camera",it.camera).put("iso",it.iso).put("factor",it.factor).put("instruction",it.instruction)})
        dir.resolve("run.json").writeText(JSONObject().put("runId",id).put("createdEpochMs",System.currentTimeMillis()).put("plan",plan).toString(2))
        check(prefs(context).edit().putString("id",id).putString("state","paused").commit()){"Cannot save run identity"}
        event(context,"created","Fresh checklist; previous runs retained")
        return id
    }
    @Synchronized fun reset(context:Context){
        check(!RecordingService.active&&!RecordingService.nativeTask){"Stop collection before reset"}
        for(dir in listOf(File(context.filesDir,"sessions"),File(context.cacheDir,"exports"))){
            if(dir.exists())check(dir.deleteRecursively()){"Could not delete "+dir.name}
        }
        check(prefs(context).edit().clear().commit()){"Could not reset run identity"}
        val ui=context.getSharedPreferences("usb_ui",Context.MODE_PRIVATE)
        val edit=ui.edit()
        ui.all.keys.filter{it.startsWith("lensReference-")||it=="referenceExposure"}.forEach{edit.remove(it)}
        check(edit.commit()){"Could not reset exposure settings"}
    }
    fun state(context:Context):String=prefs(context).getString("state","none").orEmpty()
    @Synchronized fun setState(context:Context,value:String,detail:String=""){
        if(id(context).isBlank())return
        prefs(context).edit().putString("state",value).commit()
        event(context,value,detail)
    }
    @Synchronized fun event(context:Context,type:String,detail:String=""){
        folder(context)?.resolve("events.jsonl")?.appendText(JSONObject().put("epochMs",System.currentTimeMillis()).put("type",type).put("detail",detail).toString()+"\n")
    }
    fun planned(context:Context):List<Calibration.Task>{
        val rows=runCatching{JSONArray(JSONObject(folder(context)!!.resolve("run.json").readText()).getJSONArray("plan").toString())}.getOrNull()?:return emptyList()
        return (0 until rows.length()).map{val x=rows.getJSONObject(it);Calibration.Task(x.getString("id"),x.getString("title"),x.getString("instruction"),x.getString("kind"),x.optString("camera"),x.optInt("iso"),x.optDouble("factor",1.0))}
    }
    fun terminal(status:String?)=status in setOf("completed","user_confirmed","user_confirmed_with_skips","skipped")
    fun belongs(context:Context,dir:File):Boolean{
        val id=id(context)
        return id.isNotBlank()&&(dir.name==id||runCatching{JSONObject(dir.resolve("run-link.json").readText()).optString("runId")==id}.getOrDefault(false))
    }
    @Synchronized fun summary(context:Context,analysisSession:String=""):JSONObject{
        val dir=folder(context)?:error("No calibration run")
        val latest=runCatching{JSONObject(progressFile(context).readText()).getJSONObject("latest")}.getOrDefault(JSONObject())
        val rows=JSONArray()
        val pending=JSONArray()
        val skipped=JSONArray()
        val warnings=JSONArray()
        val segments=File(context.filesDir,"sessions").listFiles()?.filter{it.name.startsWith("continuous-log-")&&belongs(context,it)}.orEmpty()
        if(segments.isEmpty())warnings.put("No continuous logging segments found")
        for(segment in segments){
            val info=runCatching{JSONObject(segment.resolve("segment-status.json").readText())}.getOrNull()
            if(info==null||!info.optBoolean("finalDrainSucceeded")||info.optString("reason")=="interrupted")warnings.put("Incomplete log segment: "+segment.name)
            if(segment.resolve("collection-warnings.txt").exists())warnings.put("Truncated or unavailable output in "+segment.name)
        }
        for(task in planned(context)){
            val entry=latest.optJSONObject(task.id)
            val state=entry?.optString("status")?:"pending"
            val evidence=entry?.optString("evidenceSession").orEmpty()
            val exists=evidence.isNotBlank()&&File(context.filesDir,"sessions/$evidence").isDirectory
            val row=JSONObject().put("task",task.id).put("status",state).put("evidenceSession",evidence).put("evidenceExists",exists)
            rows.put(row)
            if(!terminal(state))pending.put(task.id)
            if(state=="skipped"||state=="user_confirmed_with_skips")skipped.put(task.id)
            if(state in setOf("completed","user_confirmed","user_confirmed_with_skips")&&!exists)warnings.put("Missing evidence for "+task.id)
        }
        for(key in latest.keys()){
            if(key.startsWith("stock-step-")||key.startsWith("bsg-step-")){
                if(latest.getJSONObject(key).optString("status")=="skipped")skipped.put(key)
            }
        }
        val previousAnalysis=runCatching{JSONObject(dir.resolve("completeness.json").readText()).optString("analysisSession")}.getOrDefault("")
        val obj=JSONObject().put("runId",id(context)).put("checkedEpochMs",System.currentTimeMillis()).put("state",state(context)).put("plannedTasks",rows).put("outstanding",pending).put("skipped",skipped).put("warnings",warnings).put("analysisSession",analysisSession.ifBlank{previousAnalysis}).put("status",if(pending.length()==0&&skipped.length()==0&&warnings.length()==0)"checklist_resolved" else "incomplete_or_skipped").put("limitations","Checklist completion is not proof of valid calibration. Inspect log gaps, RAW clipping, fits and external media manually.")
        dir.resolve("completeness.json").writeText(obj.toString(2))
        return obj
    }
}
