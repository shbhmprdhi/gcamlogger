package io.github.shbhmprdhi.gcamlogger

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/**
 * One-shot provisioning through the authenticated USB ADB shell.
 * Both manifest permission and explicit Binder UID checks are intentional.
 * Never accept credentials via the exported launcher activity.
 */
class UsbProvisionProvider : ContentProvider() {
    override fun onCreate():Boolean = true

    override fun call(method:String,arg:String?,extras:Bundle?):Bundle {
        val caller=Binder.getCallingUid()
        if(caller!=2000 && caller!=0) throw SecurityException("Only the authorized ADB shell can provision USB")
        require(method=="provision"){"Unsupported method"}
        if(RecordingService.active||RecordingService.nativeTask) return Bundle().apply{putString("status","recording_active")}
        if(arg==null||!arg.matches(Regex("[A-Za-z0-9_-]{32,80}"))) return Bundle().apply{putString("status","invalid_credential")}
        val identity=Binder.clearCallingIdentity()
        return try {
            UsbBridge.connect(arg)
            Bundle().apply{putString("status","connected")}
        }catch(e:Exception){
            UsbBridge.disconnect()
            Bundle().apply{putString("status","verification_failed");putString("reason",UsbBridge.lastError.ifBlank{e.javaClass.simpleName})}
        }finally{
            Binder.restoreCallingIdentity(identity)
        }
    }

    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor? = throw UnsupportedOperationException()
    override fun getType(uri:Uri):String? = null
    override fun insert(uri:Uri,values:ContentValues?):Uri? = throw UnsupportedOperationException()
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int = throw UnsupportedOperationException()
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int = throw UnsupportedOperationException()
}
