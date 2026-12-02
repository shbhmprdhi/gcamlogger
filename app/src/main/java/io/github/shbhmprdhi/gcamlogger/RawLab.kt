package io.github.shbhmprdhi.gcamlogger

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Manual, foreground RAW acquisition; no automatic calibration claims. */
object RawLab {
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun capture(context:Context,id:String,iso:Int,exposureMs:Double,frameCount:Int=3,retainDng:Boolean=true,taskId:String="manual"):File {
        require(frameCount in 2..5)
        require(!RecordingService.externalActive && (!RecordingService.active || RecordingService.comprehensive)) {"Stop external camera testing first"}
        require(exposureMs.isFinite() && exposureMs>0)
        val cm=context.getSystemService(CameraManager::class.java)
        val ch=cm.getCameraCharacteristics(id)
        val caps=ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        require(caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)) {"RAW not advertised"}
        require(caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)) {"Manual sensor controls not advertised"}
        val isoRange=ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: error("No sensitivity range")
        val expRange=ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) ?: error("No exposure range")
        val ns=(exposureMs*1_000_000).toLong()
        require(isoRange.contains(iso)) {"ISO range: "+isoRange}
        require(expRange.contains(ns)) {"Exposure range ns: "+expRange}
        val map=ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: error("No stream map")
        val size=map.getOutputSizes(ImageFormat.RAW_SENSOR)?.filter { it.width.toLong()*it.height<=24_000_000L }?.maxByOrNull { it.width.toLong()*it.height } ?: error("No RAW_SENSOR stream within preview memory limit")
        val dir=Diagnostics.session(context,"raw")
        val thread=HandlerThread("raw-capture").apply{start()}
        val handler=Handler(thread.looper)
        val reader=ImageReader.newInstance(size.width,size.height,ImageFormat.RAW_SENSOR,2)
        val devices=ArrayBlockingQueue<Any>(2)
        val sessions=ArrayBlockingQueue<Any>(2)
        val frames=ArrayBlockingQueue<android.media.Image>(2)
        val results=ArrayBlockingQueue<Any>(2)
        var camera:CameraDevice?=null
        var session:CameraCaptureSession?=null
        val closed=java.util.concurrent.atomic.AtomicBoolean(false)
        fun <T> await(q:ArrayBlockingQueue<T>,label:String):T = q.poll(15,TimeUnit.SECONDS) ?: error(label+" timed out")
        try {
            reader.setOnImageAvailableListener({ r -> r.acquireNextImage()?.let { if(!frames.offer(it)) it.close() } },handler)
            cm.openCamera(id,object:CameraDevice.StateCallback(){
                override fun onOpened(c:CameraDevice){ if(closed.get() || !devices.offer(c)) c.close() }
                override fun onDisconnected(c:CameraDevice){ c.close(); devices.offer("Camera disconnected") }
                override fun onError(c:CameraDevice,error:Int){ c.close(); devices.offer("Camera error "+error) }
            },handler)
            val d=await(devices,"Camera open")
            camera=d as? CameraDevice ?: error(d.toString())
            val dev=camera ?: error("Camera unavailable")
            dev.createCaptureSession(listOf(reader.surface),object:CameraCaptureSession.StateCallback(){
                override fun onConfigured(s:CameraCaptureSession){ if(closed.get() || !sessions.offer(s)) s.close() }
                override fun onConfigureFailed(s:CameraCaptureSession){ s.close(); sessions.offer("RAW session unsupported") }
            },handler)
            val config=await(sessions,"Session")
            session=config as? CameraCaptureSession ?: error(config.toString())
            val captureSession=session ?: error("Session unavailable")
            val request=dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply{
                addTarget(reader.surface)
                set(CaptureRequest.CONTROL_AE_MODE,CaptureRequest.CONTROL_AE_MODE_OFF)
                set(CaptureRequest.SENSOR_SENSITIVITY,iso)
                set(CaptureRequest.SENSOR_EXPOSURE_TIME,ns)
                set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_OFF)
            }.build()
            var previous:RawStatistics.Sample?=null
            for(i in 0 until frameCount){
                captureSession.capture(request,object:CameraCaptureSession.CaptureCallback(){
                    override fun onCaptureCompleted(s:CameraCaptureSession,r:CaptureRequest,result:TotalCaptureResult){results.offer(result)}
                    override fun onCaptureFailed(s:CameraCaptureSession,r:CaptureRequest,f:CaptureFailure){results.offer("Capture failed: "+f.reason)}
                },handler)
                val result=await(results,"Capture result")
                val metadata=result as? TotalCaptureResult ?: error(result.toString())
                val image=await(frames,"RAW frame")
                image.use {
                    require(metadata.get(CaptureResult.SENSOR_TIMESTAMP)==image.timestamp) {"RAW/result timestamp mismatch"}
                    val prefix="frame-"+i
                    if(retainDng) DngCreator(ch,metadata).use { creator -> dir.resolve(prefix+".dng").outputStream().use { out -> creator.writeImage(out,image) } }
                    val sample=RawStatistics.sample(image,ch,metadata)
                    val stats=RawStatistics.summarize(sample,previous)
                    previous=sample
                    val obj=JSONObject().put("cameraId",id).put("requestedIso",iso).put("requestedExposureNs",ns).put("taskId",taskId).put("rawStatistics",stats).put("dngRetained",retainDng)
                    metadata.keys.forEach { key ->
                        val v=runCatching { metadata.get(key) }.getOrNull()
                        if(!key.name.contains("gps",true)) obj.put(key.name,MetadataJson.value(v))
                    }
                    dir.resolve(prefix+".json").writeText(obj.toString(2))
                }
            }
            dir.resolve("START_HERE.md").writeText("# Manual RAW sample set\nRequested identical exposures, actual capture metadata included. Use uniform lighting, dark frames and several exposure/ISO settings for calibration. Statistics are sampled and are not a validated noise model.")
            return dir
        } catch(e:Exception){dir.resolve("error.txt").writeText(e.toString());throw e}
        finally{
            closed.set(true)
            session?.close();camera?.close()
            frames.forEach{it.close()};reader.close()
            devices.forEach{if(it is CameraDevice)it.close()};sessions.forEach{if(it is CameraCaptureSession)it.close()}
            thread.quitSafely()
        }
    }
}
