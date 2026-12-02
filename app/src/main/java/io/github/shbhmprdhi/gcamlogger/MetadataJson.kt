package io.github.shbhmprdhi.gcamlogger

import android.hardware.camera2.params.BlackLevelPattern
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.LensShadingMap
import android.hardware.camera2.params.TonemapCurve
import android.hardware.camera2.params.Face
import android.graphics.Rect
import android.util.Rational
import android.util.Range
import android.util.Size
import android.util.SizeF
import android.util.Pair
import org.json.JSONArray
import org.json.JSONObject

object MetadataJson {
    fun value(v:Any?):Any = when(v){
        null->JSONObject.NULL
        is Rational->JSONObject().put("numerator",v.numerator).put("denominator",v.denominator).put("text",v.toString())
        is Float->if(v.isFinite())v else v.toString()
        is Double->if(v.isFinite())v else v.toString()
        is Number,is Boolean,is String->v
        is Range<*>->JSONObject().put("lower",value(v.lower)).put("upper",value(v.upper))
        is Pair<*,*>->JSONObject().put("first",value(v.first)).put("second",value(v.second))
        is Size->JSONObject().put("width",v.width).put("height",v.height)
        is SizeF->JSONObject().put("width",value(v.width)).put("height",value(v.height))
        is Rect->JSONObject().put("left",v.left).put("top",v.top).put("right",v.right).put("bottom",v.bottom)
        is BlackLevelPattern->JSONArray().apply{for(y in 0..1){put(JSONArray().apply{for(x in 0..1)put(v.getOffsetForIndex(x,y))})}}
        is ColorSpaceTransform->JSONArray().apply{for(y in 0..2){put(JSONArray().apply{for(x in 0..2)put(value(v.getElement(x,y)))})}}
        is RggbChannelVector->JSONArray().put(value(v.red)).put(value(v.greenEven)).put(value(v.greenOdd)).put(value(v.blue))
        is LensShadingMap->JSONObject().put("rows",v.rowCount).put("columns",v.columnCount).put("gains",JSONArray().apply{for(y in 0 until v.rowCount)for(x in 0 until v.columnCount)for(c in 0..3)put(value(v.getGainFactor(c,x,y)))})
        is TonemapCurve->JSONArray().apply{for(c in 0..2){put(JSONArray().apply{for(i in 0 until v.getPointCount(c)){val point=v.getPoint(c,i);put(JSONArray().put(value(point.x)).put(value(point.y)))}})}}
        is Face->JSONObject().put("score",v.score).put("bounds",value(v.bounds))
        else->if(v.javaClass.isArray)JSONArray().apply{for(i in 0 until java.lang.reflect.Array.getLength(v))put(value(java.lang.reflect.Array.get(v,i)))} else v.toString()
    }
}
