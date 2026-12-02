package io.github.shbhmprdhi.gcamlogger

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Fixed Bayer-position sampling, never demosaiced. Pair variance removes fixed scene structure. */
object RawStatistics {
    data class Sample(val pixels:Array<IntArray>,val black:DoubleArray,val white:Double,val iso:Int?,val exposure:Long?,val cfa:Int?)
    fun sample(image:Image,ch:CameraCharacteristics,result:TotalCaptureResult):Sample {
        val plane=image.planes[0]
        val buffer=plane.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val pattern=ch.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)
        val dynamic=result.get(CaptureResult.SENSOR_DYNAMIC_BLACK_LEVEL)
        val black=DoubleArray(4){i->dynamic?.getOrNull(i)?.toDouble()?:pattern?.getOffsetForIndex(i%2,i/2)?.toDouble()?:0.0}
        val white=(result.get(CaptureResult.SENSOR_DYNAMIC_WHITE_LEVEL)?:ch.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL)?:65535).toDouble()
        require(plane.pixelStride>=2){"Unsupported RAW_SENSOR plane layout"}
        val pixels=Array(4){pos->
            val list=ArrayList<Int>()
            // Even-aligned coordinates, central half avoids edge shading in noise estimates.
            val left=(image.width/4) and -2;val top=(image.height/4) and -2
            for(y in top+pos/2 until image.height-top step 16)for(x in left+pos%2 until image.width-left step 16){
                val offset=y*plane.rowStride+x*plane.pixelStride
                if(offset>=0&&offset+1<buffer.limit())list.add(buffer.getShort(offset).toInt() and 65535)
            }
            list.toIntArray()
        }
        return Sample(pixels,black,white,result.get(CaptureResult.SENSOR_SENSITIVITY),result.get(CaptureResult.SENSOR_EXPOSURE_TIME),ch.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT))
    }
    fun summarize(s:Sample,previous:Sample?):JSONObject {
        val rows=JSONArray()
        for(i in 0..3){
            val a=s.pixels[i];val n=a.size
            val mean=if(n>0)a.average() else 0.0
            val variance=if(n>1)a.sumOf{(it-mean)*(it-mean)}/(n-1) else 0.0
            val range=s.white-s.black[i]
            val clipped=a.count{it>=s.white-1}
            val row=JSONObject().put("bayerPosition",i).put("sampleCount",n).put("black",s.black[i]).put("white",s.white).put("meanDn",mean).put("spatialVarianceDn2",variance).put("clippedFraction",if(n>0)clipped.toDouble()/n else 1.0)
            if(range>0)row.put("normalizedMean",(mean-s.black[i])/range)
            if(previous!=null&&previous.iso==s.iso&&previous.exposure==s.exposure&&previous.pixels[i].size==n&&n>1&&range>0&&previous.white>previous.black[i]){
                val old=previous.pixels[i];val oldRange=previous.white-previous.black[i]
                var sum=0.0;var sq=0.0
                for(j in a.indices){val d=(a[j]-s.black[i])/range-(old[j]-previous.black[i])/oldRange;sum+=d;sq+=d*d}
                val delta=sum/n
                val temporal=((sq-sum*sum/n)/(n-1)/2).coerceAtLeast(0.0)
                row.put("pairTemporalVarianceNormalized",temporal).put("pairMeanDeltaNormalized",delta).put("pairPreviousClippedFraction",old.count{it>=previous.white-1}.toDouble()/n)
            }
            rows.put(row)
        }
        return JSONObject().put("method","central half, fixed 16-pixel stride, four CFA positions; variance of normalized frame differences / 2").put("cfa",s.cfa?:JSONObject.NULL).put("actualIso",s.iso?:JSONObject.NULL).put("actualExposureNs",s.exposure?:JSONObject.NULL).put("channels",rows)
    }
}
