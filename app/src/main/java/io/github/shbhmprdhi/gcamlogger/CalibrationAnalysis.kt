package io.github.shbhmprdhi.gcamlogger

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Preliminary per-ISO fits only; coefficients are not BSG preference values. */
object CalibrationAnalysis {
    private data class Point(val x:Double,val y:Double,val task:String,val exposure:Long)
    fun run(context:Context):File{
        val root=File(context.filesDir,"sessions")
        val latest=runCatching{JSONObject(root.resolve("calibration-wizard/progress.json").readText()).getJSONObject("latest")}.getOrDefault(JSONObject())
        val points=linkedMapOf<String,MutableList<Point>>()
        val gray=JSONArray()
        for(task in latest.keys()){
            val entry=latest.getJSONObject(task)
            if(entry.optString("status")!="completed"||!(task.startsWith("dark-")||task.startsWith("flat-")||task.startsWith("gray-")))continue
            val folder=root.resolve(entry.optString("evidenceSession"))
            folder.listFiles()?.filter{it.name.startsWith("frame-")&&it.extension=="json"}?.sortedBy{it.name}?.forEach frame@{f->
                val frame=runCatching{JSONObject(f.readText())}.getOrNull()?:return@frame
                val stats=frame.optJSONObject("rawStatistics")?:return@frame
                val iso=stats.optInt("actualIso",-1);val exposure=stats.optLong("actualExposureNs",-1)
                if(iso<=0||exposure<=0)return@frame
                val channels=stats.optJSONArray("channels")?:return@frame
                if(channels.length()!=4)return@frame
                val camera=frame.optString("cameraId")
                if(task.startsWith("gray-")){
                    val means=(0..3).map{channels.getJSONObject(it).optDouble("normalizedMean",Double.NaN)}
                    if(means.all{it.isFinite()&&it>0.02&&it<0.85}&&(0..3).all{channels.getJSONObject(it).optDouble("clippedFraction",1.0)<0.001}){
                        val cfa=stats.optInt("cfa",-1)
                        // CFA indices: RGGB, GRBG, GBRG, BGGR.
                        val green=when(cfa){0,3->listOf(1,2);1,2->listOf(0,3);else->emptyList()}
                        if(green.isNotEmpty()){
                            val target=green.map{means[it]}.average()
                            gray.put(JSONObject().put("task",task).put("cameraId",camera).put("actualIso",iso).put("actualExposureNs",exposure).put("cfa",cfa).put("meansByBayerPosition",JSONArray(means)).put("candidateNeutralGainsByBayerPosition",JSONArray(means.map{target/it})))
                        }
                    }
                }else for(i in 0..3){
                    val c=channels.getJSONObject(i)
                    val x=c.optDouble("normalizedMean",Double.NaN)
                    val y=c.optDouble("pairTemporalVarianceNormalized",Double.NaN)
                    val delta=c.optDouble("pairMeanDeltaNormalized",Double.NaN)
                    if(x.isFinite()&&y.isFinite()&&y>=0&&x in -0.02..0.85&&delta.isFinite()&&kotlin.math.abs(delta)<0.01&&c.optDouble("clippedFraction",1.0)<0.001&&c.optDouble("pairPreviousClippedFraction",1.0)<0.001&&c.optInt("sampleCount")>=100){
                        points.getOrPut("$camera|$iso|$i"){mutableListOf()}.add(Point(x.coerceAtLeast(0.0),y,task,exposure))
                    }
                }
            }
        }
        val fits=JSONArray()
        for((key,all) in points){
            val parts=key.split("|")
            val matched=all.filter{pt->all.any{other->other.exposure==pt.exposure&&other.task.startsWith(if(pt.task.startsWith("dark-"))"flat-" else "dark-")}}
            val groups=matched.groupBy{it.task}.values.map{group->Point(group.map{it.x}.average(),group.map{it.y}.average(),group.first().task,group.first().exposure)}
            val row=JSONObject().put("cameraId",parts[0]).put("actualIso",parts[1].toInt()).put("bayerPosition",parts[2].toInt()).put("points",JSONArray(groups.map{JSONObject().put("mean",it.x).put("variance",it.y).put("task",it.task).put("exposureNs",it.exposure)}))
            val flat=groups.filter{it.task.startsWith("flat-")}
            val dark=groups.filter{it.task.startsWith("dark-")}
            if(flat.size>=3&&dark.isNotEmpty()&&flat.maxOf{it.x}-flat.minOf{it.x}>=0.08){
                val mx=groups.map{it.x}.average();val my=groups.map{it.y}.average()
                val denom=groups.sumOf{(it.x-mx)*(it.x-mx)}
                val slope=groups.sumOf{(it.x-mx)*(it.y-my)}/denom
                val offset=my-slope*mx
                val residual=groups.sumOf{val d=it.y-(slope*it.x+offset);d*d}
                val total=groups.sumOf{(it.y-my)*(it.y-my)}
                row.put("slope",slope).put("offset",offset).put("status",if(slope>=0&&offset>=0)"candidate" else "nonphysical_fit")
                if(total>0)row.put("rSquared",1-residual/total)
            }else row.put("status","insufficient_matched_unsaturated_exposures")
            fits.put(row)
        }
        val dir=Diagnostics.session(context,"calibration-analysis")
        dir.resolve("analysis.json").writeText(JSONObject().put("noiseFits",fits).put("grayCardCandidates",gray).put("limitations","Unvalidated sampled RAW fits, per actual ISO and CFA position. Requires stable uniform illumination, correct dark/flat pairing and independent validation. Gray-card neutral gains are not a color matrix or BSG XML values.").toString(2))
        return dir
    }
}
