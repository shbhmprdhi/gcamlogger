package io.github.shbhmprdhi.gcamlogger

import android.media.MediaExtractor
import android.media.MediaFormat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object VideoEvidence {
    fun analyze(file:File):JSONObject{
        val out=JSONObject().put("file",file.name).put("bytes",file.length())
        val extractor=MediaExtractor()
        try{
            extractor.setDataSource(file.absolutePath)
            val track=(0 until extractor.trackCount).firstOrNull{extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/")==true}?:return out.put("status","not_video")
            val format=extractor.getTrackFormat(track)
            out.put("codec",format.getString(MediaFormat.KEY_MIME))
            for(k in listOf(MediaFormat.KEY_WIDTH,MediaFormat.KEY_HEIGHT,MediaFormat.KEY_FRAME_RATE,MediaFormat.KEY_BIT_RATE,MediaFormat.KEY_COLOR_STANDARD,MediaFormat.KEY_COLOR_TRANSFER,MediaFormat.KEY_COLOR_RANGE)){
                if(format.containsKey(k))runCatching{out.put(k,format.getInteger(k))}
            }
            if(format.containsKey(MediaFormat.KEY_DURATION))out.put("declaredDurationUs",format.getLong(MediaFormat.KEY_DURATION))
            extractor.selectTrack(track)
            val pts=ArrayList<Long>();var bytes=0L
            while(extractor.sampleTime>=0&&pts.size<250000){
                pts.add(extractor.sampleTime);bytes+=extractor.sampleSize.coerceAtLeast(0);if(!extractor.advance())break
            }
            pts.sort()
            val deltas=pts.zipWithNext{a,b->b-a}
            val positive=deltas.filter{it>0}.sorted()
            val duration=if(pts.size>1)pts.last()-pts.first() else 0L
            out.put("sampleCount",pts.size).put("timestampLimit",250000).put("sampleBytes",bytes).put("repeatedPts",deltas.count{it==0L})
            if(duration>0){out.put("observedSampleFps",(pts.size-1)*1e6/duration);out.put("estimatedVideoPayloadBitrate",bytes*8e6/duration)}
            if(positive.isNotEmpty()){
                val median=positive[positive.size/2]
                out.put("medianFrameIntervalUs",median).put("maxFrameIntervalUs",positive.last()).put("gapsAbove1_5xMedian",positive.count{it>median*1.5})
            }
            out.put("presentationTimestampsUs",JSONArray(pts)).put("status",if(pts.size>=250000)"partial_limit" else "completed")
            out.put("limitations","PTS gaps and repeated timestamps are indicators, not proof of dropped or visually duplicated frames. EIS effectiveness requires controlled motion comparison.")
        }catch(e:Exception){out.put("status","failed").put("error",e.toString())}
        finally{extractor.release()}
        return out
    }
}
