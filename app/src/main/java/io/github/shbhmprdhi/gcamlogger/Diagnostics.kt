package io.github.shbhmprdhi.gcamlogger

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.StreamConfigurationMap
import android.hardware.SensorManager
import android.os.Build
import android.util.Range
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object Diagnostics {
    private val commands = linkedMapOf(
        "camera-service" to "dumpsys media.camera",
        "camera-provider" to "lshal",
        "services" to "service list",
        "cpu" to "cat /proc/cpuinfo",
        "memory" to "cat /proc/meminfo",
        "thermal" to "dumpsys thermalservice",
        "codecs" to "dumpsys media.codec",
        "sensor-service" to "dumpsys sensorservice",
        "mi-camera-package" to "dumpsys package com.android.camera",
        "vendor-inventory" to "ls -lR /vendor/etc/camera /vendor/lib64/camera /vendor/lib/camera /odm/etc/camera /odm/lib64/camera /vendor/lib64/hw /vendor/etc/vintf",
        "properties" to "getprop ro.product.device; getprop ro.soc.model; getprop ro.board.platform; getprop ro.build.fingerprint; getprop ro.vendor.build.fingerprint; getprop ro.build.version.security_patch",
        "watch-help" to "cmd media.camera help",
        "vendor-properties" to "getprop",
        "media-metrics" to "dumpsys media.metrics",
        "media-extractor" to "dumpsys media.extractor"
    )
    fun session(context: Context, prefix: String): File = File(context.filesDir, "sessions/"+prefix+"-"+System.currentTimeMillis()+"-"+java.util.UUID.randomUUID().toString().take(6)).apply {
        mkdirs()
        val run=CalibrationRun.id(context)
        if(run.isNotBlank())resolve("run-link.json").writeText(JSONObject().put("runId",run).put("createdEpochMs",System.currentTimeMillis()).toString())
    }
    fun redact(s: String): String = s.replace(Regex("(?im)^.*(?:serialno|android_id|imei|imsi|accountName|latitude|longitude).*$"), "[REDACTED]")
    private fun jsonValue(value: Any?): Any = MetadataJson.value(value)
    private fun streams(map: StreamConfigurationMap?): JSONArray = JSONArray().apply {
        map?.outputFormats?.forEach { fmt ->
            val sizes = JSONArray()
            (map.getOutputSizes(fmt).orEmpty().toList()+runCatching { map.getHighResolutionOutputSizes(fmt).orEmpty().toList() }.getOrDefault(emptyList())).distinct().forEach { size ->
                sizes.put(JSONObject().put("width",size.width).put("height",size.height)
                    .put("minFrameDurationNs",runCatching { map.getOutputMinFrameDuration(fmt,size) }.getOrDefault(-1))
                    .put("stallDurationNs",runCatching { map.getOutputStallDuration(fmt,size) }.getOrDefault(-1)))
            }
            put(JSONObject().put("format",fmt).put("sizes",sizes))
        }
    }
    fun scan(context: Context): File {
        val dir = session(context,"scan")
        val status = JSONObject()
        val device = JSONObject().put("model",Build.MODEL).put("device",Build.DEVICE).put("board",Build.BOARD).put("android",Build.VERSION.RELEASE).put("sdk",Build.VERSION.SDK_INT).put("fingerprint",Build.FINGERPRINT).put("buildType",Build.TYPE).put("buildTags",Build.TAGS).put("accessMode",if(UsbBridge.verified) "verified_usb_shell" else "standard_app")
        if (Build.VERSION.SDK_INT >= 31) device.put("soc",Build.SOC_MODEL)
        dir.resolve("device.json").writeText(device.toString(2))
        val sensors = context.getSystemService(SensorManager::class.java).getSensorList(android.hardware.Sensor.TYPE_ALL)
        dir.resolve("sensors.json").writeText(JSONArray().apply { sensors.forEach { put(JSONObject().put("name",it.name).put("vendor",it.vendor).put("type",it.type).put("resolution",it.resolution.toString()).put("minDelay",it.minDelay)) } }.toString(2))
        val cm = context.getSystemService(CameraManager::class.java)
        val cameras = JSONObject()
        runCatching {
            val ids = cm.cameraIdList.toMutableSet()
            ids.toList().forEach { id -> runCatching { ids.addAll(cm.getCameraCharacteristics(id).physicalCameraIds) } }
            ids.forEach { id ->
                cameras.put(id, runCatching {
                    val ch = cm.getCameraCharacteristics(id)
                    val values = JSONObject()
                    ch.keys.forEach { key -> values.put(key.name,runCatching { jsonValue(ch.get(key)) }.getOrElse { "ERROR: "+it.javaClass.simpleName }) }
                    val result = JSONObject().put("characteristics",values).put("physicalIds",JSONArray(ch.physicalCameraIds.toList()))
                        .put("requestKeys",JSONArray(ch.availableCaptureRequestKeys?.map { it.name } ?: emptyList<String>()))
                        .put("resultKeys",JSONArray(ch.availableCaptureResultKeys?.map { it.name } ?: emptyList<String>()))
                    val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    result.put("streams",streams(map))
                    result.put("highSpeed",JSONArray().apply { map?.let { m -> runCatching { m.highSpeedVideoSizes.forEach { size -> put(JSONObject().put("size",size.toString()).put("fps",jsonValue(m.getHighSpeedVideoFpsRangesFor(size)))) } } } })
                    if (Build.VERSION.SDK_INT >= 31) result.put("maximumResolutionStreams",streams(ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)))
                    if (Build.VERSION.SDK_INT >= 36) {
                        val requestKeys = ch.availableCaptureRequestKeys?.map { it.name }.orEmpty()
                        val resultKeys = ch.availableCaptureResultKeys?.map { it.name }.orEmpty()
                        val priority = runCatching { ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_PRIORITY_MODES) }
                        val cct = runCatching { ch.get(CameraCharacteristics.COLOR_CORRECTION_COLOR_TEMPERATURE_RANGE) }
                        val api36 = JSONObject()
                            .put("aePriorityModes",jsonValue(priority.getOrNull()))
                            .put("colorTemperatureRange",jsonValue(cct.getOrNull()))
                            .put("aePriorityRequestKey",requestKeys.contains("android.control.aePriorityMode"))
                            .put("colorTemperatureRequestKey",requestKeys.contains("android.colorCorrection.colorTemperature"))
                            .put("colorTintRequestKey",requestKeys.contains("android.colorCorrection.colorTint"))
                            .put("nightModeIndicatorResultKey",resultKeys.contains("android.extension.nightModeIndicator"))
                            .put("heicUltraHdrSizes",jsonValue(runCatching { map?.getOutputSizes(android.graphics.ImageFormat.HEIC_ULTRAHDR) }.getOrNull()))
                            .put("evidence","Advertised metadata only; null or absent does not prove hardware incapability")
                        priority.exceptionOrNull()?.let { api36.put("priorityQueryError",it.toString()) }
                        cct.exceptionOrNull()?.let { api36.put("colorTemperatureQueryError",it.toString()) }
                        result.put("android16",api36)
                    }
                    result
                }.getOrElse { JSONObject().put("error",it.toString()) })
            }
            status.put("camera2","reported, not actively tested")
        }.onFailure { status.put("camera2",it.toString()) }
        dir.resolve("camera2.json").writeText(cameras.toString(2))
        commands.forEach { (name,command) ->
            if (!UsbBridge.verified) status.put(name,"Skipped: verified ADB shell required") else {
                runCatching { UsbBridge.shell(command) }.onSuccess {
                    dir.resolve(name+".txt").writeText(redact(it))
                    status.put(name,if(it.contains("Permission denied",true) || it.contains("OUTPUT LIMIT") || it.contains("TIMEOUT: PARTIAL OUTPUT")) "partial/restricted; inspect raw output" else "collected; inspect raw output")
                }.onFailure { status.put(name,it.toString()) }
            }
        }
        dir.resolve("collection_status.json").writeText(status.toString(2))
        dir.resolve("START_HERE.md").writeText("# Hardware scan\nCamera2 values are declarations, not proof of working streams. Review collection_status.json and raw files. Calibration requires controlled captures. Review exports for private information before sharing.")
        return dir
    }
    fun zip(context: Context): File {
        val root = File(context.filesDir,"sessions")
        val dest = File(context.cacheDir,"exports").apply { mkdirs() }.resolve("GCamLogger-"+System.currentTimeMillis()+".zip")
        ZipOutputStream(dest.outputStream().buffered()).use { zip ->
            root.walkTopDown().filter { it.isFile }.forEach { f ->
                zip.putNextEntry(ZipEntry(f.relativeTo(root).invariantSeparatorsPath))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return dest
    }
}
