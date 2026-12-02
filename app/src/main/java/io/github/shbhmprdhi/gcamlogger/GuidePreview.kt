package io.github.shbhmprdhi.gcamlogger

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/** Framing-only preview; closed before native capture. */
class GuidePreview(context:Context,private val id:String,private val report:(String)->Unit,private val exposure:(Double)->Unit):TextureView(context),TextureView.SurfaceTextureListener{
    private val handler=Handler(Looper.getMainLooper())
    private val manager=context.getSystemService(CameraManager::class.java)
    private var device:CameraDevice?=null
    private var session:CameraCaptureSession?=null
    private var target:Surface?=null
    private var released=false
    private var generation=0
    init{surfaceTextureListener=this}
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    override fun onSurfaceTextureAvailable(texture:SurfaceTexture,w:Int,h:Int){
        if(released)return
        val ticket=++generation
        try{
            val ch=manager.getCameraCharacteristics(id)
            val map=ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?:error("Preview map unavailable")
            val size=map.getOutputSizes(SurfaceTexture::class.java).orEmpty().filter{it.width<=1920&&it.height<=1080}.minByOrNull{kotlin.math.abs(it.width.toLong()*it.height-1280L*720)}?:error("Preview unavailable")
            texture.setDefaultBufferSize(size.width,size.height)
            val rotation=ch.get(CameraCharacteristics.SENSOR_ORIENTATION)?:0
            val degrees=when(display?.rotation){Surface.ROTATION_90->90;Surface.ROTATION_180->180;Surface.ROTATION_270->270;else->0}
            val angle=(rotation-degrees+360)%360
            if(w>0&&h>0){
                val matrix=android.graphics.Matrix()
                val swap=angle==90||angle==270
                val rw=if(swap)size.height.toFloat() else size.width.toFloat()
                val rh=if(swap)size.width.toFloat() else size.height.toFloat()
                val scale=minOf(w/rw,h/rh)
                matrix.setTranslate(-w/2f,-h/2f)
                matrix.postScale(size.width.toFloat()/w,size.height.toFloat()/h)
                matrix.postRotate(angle.toFloat());matrix.postScale(scale,scale);matrix.postTranslate(w/2f,h/2f)
                setTransform(matrix)
            }
            val surface=Surface(texture);target=surface
            manager.openCamera(id,object:CameraDevice.StateCallback(){
                override fun onOpened(c:CameraDevice){
                    if(released||ticket!=generation){c.close();return}
                    device=c
                    try{
                        c.createCaptureSession(listOf(surface),object:CameraCaptureSession.StateCallback(){
                            override fun onConfigured(s:CameraCaptureSession){
                                if(released||ticket!=generation){s.close();return}
                                session=s
                                try{
                                    val request=c.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply{addTarget(surface)}.build()
                                    s.setRepeatingRequest(request,object:CameraCaptureSession.CaptureCallback(){
                                        override fun onCaptureCompleted(s:CameraCaptureSession,r:CaptureRequest,result:TotalCaptureResult){
                                            if(released||ticket!=generation)return
                                            val iso=result.get(CaptureResult.SENSOR_SENSITIVITY)
                                            val ns=result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                                            if(iso!=null&&ns!=null&&result.get(CaptureResult.CONTROL_AE_STATE)==CaptureResult.CONTROL_AE_STATE_CONVERGED)exposure((ns/1e6*iso/100.0*0.5).coerceIn(0.05,1000.0))
                                        }
                                    },handler)
                                    report("Viewfinder ready · camera "+id)
                                }catch(e:Exception){report("Preview failed: "+e.javaClass.simpleName);closeCamera()}
                            }
                            override fun onConfigureFailed(s:CameraCaptureSession){s.close();report("Preview unavailable");closeCamera()}
                        },handler)
                    }catch(e:Exception){report("Preview failed: "+e.javaClass.simpleName);closeCamera()}
                }
                override fun onDisconnected(c:CameraDevice){c.close();if(ticket==generation){report("Preview disconnected");closeCamera()}}
                override fun onError(c:CameraDevice,error:Int){c.close();if(ticket==generation){report("Preview unavailable (camera error $error)");closeCamera()}}
            },handler)
        }catch(e:Exception){report("Preview unavailable: "+e.javaClass.simpleName);closeCamera()}
    }
    fun closeCamera(){generation++;runCatching{session?.stopRepeating()};session?.close();session=null;device?.close();device=null;target?.release();target=null}
    fun release(){released=true;closeCamera();surfaceTextureListener=null}
    override fun onSurfaceTextureDestroyed(texture:SurfaceTexture):Boolean{closeCamera();return true}
    override fun onSurfaceTextureSizeChanged(texture:SurfaceTexture,w:Int,h:Int){}
    override fun onSurfaceTextureUpdated(texture:SurfaceTexture){}
}
@Composable fun LensViewfinder(cameraId:String,modifier:Modifier=Modifier,onStatus:(String)->Unit,onExposure:(Double)->Unit){
    var view by remember(cameraId){mutableStateOf<GuidePreview?>(null)}
    val status by rememberUpdatedState(onStatus)
    val exposure by rememberUpdatedState(onExposure)
    DisposableEffect(cameraId){onDispose{view?.release()}}
    AndroidView(factory={context->GuidePreview(context,cameraId,{status(it)},{exposure(it)}).also{view=it}},modifier=modifier)
}
