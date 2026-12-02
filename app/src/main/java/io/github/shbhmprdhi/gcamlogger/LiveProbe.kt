package io.github.shbhmprdhi.gcamlogger

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Bounded foreground YUV stream probe. Actual frame metadata, timestamps and sampled Y-plane statistics. */
object LiveProbe {
    fun ids(context:Context):List<String> = context.getSystemService(CameraManager::class.java).cameraIdList.toList()
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun capture(context:Context,id:String,seconds:Int=8):File {
        require(seconds in 3..15)
        val dir=Diagnostics.session(context,"feed-"+id.replace(Regex("[^A-Za-z0-9_-]"),"_"))
        val result=JSONObject().put("cameraId",id).put("startedEpochMs",System.currentTimeMillis()).put("startedElapsedRealtimeNs",SystemClock.elapsedRealtimeNanos()).put("requestedSeconds",seconds).put("source","GCamLogger native Camera2 preview template, YUV_420_888")
        val metadata=JSONArray()
        val frames=JSONArray()
        val cm=context.getSystemService(CameraManager::class.java)
        val thread=HandlerThread("feed-probe").apply{start()}
        val handler=Handler(thread.looper)
        var reader:ImageReader?=null
        var camera:CameraDevice?=null
        var session:CameraCaptureSession?=null
        val stopped=AtomicBoolean(false)
        val devices=ArrayBlockingQueue<Any>(2)
        val configs=ArrayBlockingQueue<Any>(2)
        val guard=Any()
        var errors=0
        try{
            val ch=cm.getCameraCharacteristics(id)
            val sizes=ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
            val size=sizes.filter{it.width<=1920&&it.height<=1080}.maxByOrNull{it.width.toLong()*it.height}?:error("No bounded YUV stream advertised")
            result.put("stream",MetadataJson.value(size)).put("physicalIds",JSONArray(ch.physicalCameraIds.toList()))
            val r=ImageReader.newInstance(size.width,size.height,ImageFormat.YUV_420_888,3);reader=r
            r.setOnImageAvailableListener({source->
                source.acquireNextImage()?.use{image->
                    if(stopped.get())return@use
                    synchronized(guard){
                        if(frames.length()<600){
                            val plane=image.planes[0]
                            val buf=plane.buffer
                            val histogram=IntArray(16)
                            var count=0;var sum=0.0;var squares=0.0
                            for(y in 0 until image.height step 16)for(x in 0 until image.width step 16){
                                val offset=y*plane.rowStride+x*plane.pixelStride
                                if(offset<buf.limit()){val v=buf.get(offset).toInt() and 255;count++;sum+=v;squares+=v*v;histogram[v/16]++}
                            }
                            val mean=if(count>0)sum/count else 0.0
                            frames.put(JSONObject().put("sensorTimestampNs",image.timestamp).put("receivedElapsedRealtimeNs",SystemClock.elapsedRealtimeNanos()).put("width",image.width).put("height",image.height).put("sampleCount",count).put("lumaMean",mean).put("lumaVariance",if(count>0)(squares/count-mean*mean).coerceAtLeast(0.0) else 0.0).put("lumaHistogram16",MetadataJson.value(histogram)))
                        }
                    }
                }
            },handler)
            cm.openCamera(id,object:CameraDevice.StateCallback(){
                override fun onOpened(d:CameraDevice){if(stopped.get()||!devices.offer(d))d.close()}
                override fun onDisconnected(d:CameraDevice){d.close();devices.offer("Disconnected");stopped.set(true)}
                override fun onError(d:CameraDevice,e:Int){d.close();devices.offer("Camera error "+e);stopped.set(true)}
            },handler)
            val opened=devices.poll(15,TimeUnit.SECONDS)?:error("Camera open timeout")
            val d=opened as? CameraDevice?:error(opened.toString());camera=d
            d.createCaptureSession(listOf(r.surface),object:CameraCaptureSession.StateCallback(){
                override fun onConfigured(s:CameraCaptureSession){if(stopped.get()||!configs.offer(s))s.close()}
                override fun onConfigureFailed(s:CameraCaptureSession){s.close();configs.offer("YUV session failed")}
            },handler)
            val configured=configs.poll(15,TimeUnit.SECONDS)?:error("Session timeout")
            val s=configured as? CameraCaptureSession?:error(configured.toString());session=s
            val request=d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply{addTarget(r.surface)}.build()
            val requested=JSONObject()
            request.keys.forEach{k->if(!k.name.contains("gps",true))requested.put(k.name,runCatching{MetadataJson.value(request.get(k))}.getOrElse{it.toString()})}
            result.put("request",requested)
            s.setRepeatingRequest(request,object:CameraCaptureSession.CaptureCallback(){
                override fun onCaptureCompleted(session:CameraCaptureSession,request:CaptureRequest,capture:TotalCaptureResult){
                    if(stopped.get())return
                    synchronized(guard){
                        if(metadata.length()<600){
                            val obj=JSONObject().put("frameNumber",capture.frameNumber).put("receivedElapsedRealtimeNs",SystemClock.elapsedRealtimeNanos())
                            capture.keys.forEach{k->if(!k.name.contains("gps",true))obj.put(k.name,runCatching{MetadataJson.value(capture.get(k))}.getOrElse{it.toString()})}
                            val physical=JSONObject()
                            capture.physicalCameraResults.forEach{(pid,pr)->
                                val values=JSONObject()
                                pr.keys.forEach{k->if(!k.name.contains("gps",true))values.put(k.name,runCatching{MetadataJson.value(pr.get(k))}.getOrElse{it.toString()})}
                                physical.put(pid,values)
                            }
                            obj.put("physicalResults",physical);metadata.put(obj)
                        }
                    }
                }
                override fun onCaptureFailed(session:CameraCaptureSession,request:CaptureRequest,failure:CaptureFailure){synchronized(guard){errors++}}
            },handler)
            val end=SystemClock.elapsedRealtime()+seconds*1000L
            while(!stopped.get()&&SystemClock.elapsedRealtime()<end)Thread.sleep(100)
            result.put("status",if(stopped.get())"interrupted" else "completed")
        }catch(e:Exception){result.put("status","failed").put("error",e.toString())}
        finally{
            stopped.set(true)
            runCatching{session?.stopRepeating()};session?.close();camera?.close();reader?.close()
            devices.forEach{if(it is CameraDevice)it.close()};configs.forEach{if(it is CameraCaptureSession)it.close()}
            thread.quitSafely();thread.join(2000)
            synchronized(guard){
                result.put("captureResults",metadata).put("imageFrames",frames).put("captureFailures",errors).put("endedEpochMs",System.currentTimeMillis()).put("frameLimit",600)
                val times=(0 until frames.length()).map{frames.getJSONObject(it).getLong("sensorTimestampNs")}
                if(times.size>1&&times.last()>times.first())result.put("observedDeliveredFps",(times.size-1)*1e9/(times.last()-times.first()))
                dir.resolve("feed.json").writeText(result.toString())
            }
        }
        return dir
    }
}
