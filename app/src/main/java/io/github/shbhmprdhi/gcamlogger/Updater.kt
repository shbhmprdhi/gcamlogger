package io.github.shbhmprdhi.gcamlogger

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONArray
import java.io.File
import java.net.URL
import java.net.HttpURLConnection
import java.security.MessageDigest

object Updater {
    data class Release(val tag:String,val notes:String,val url:String,val bytes:Long,val digest:String)
    private fun number(tag:String):List<Int> = tag.removePrefix("v").substringBefore("-").split(".").mapNotNull { it.toIntOrNull() }
    private fun newer(tag:String):Boolean {
        val a=number(tag); val b=number(BuildConfig.VERSION_NAME)
        for(i in 0..2){ val x=a.getOrElse(i){0}; val y=b.getOrElse(i){0}; if(x!=y) return x>y }
        return false
    }
    private fun connection(url:String):HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout=15000; readTimeout=30000; setRequestProperty("User-Agent","GCamLogger/"+BuildConfig.VERSION_NAME)
    }
    fun check(channel:String):Release? {
        val conn=connection("https://api.github.com/repos/shbhmprdhi/gcamlogger/releases?per_page=30")
        val rows=try { JSONArray(conn.inputStream.bufferedReader().use { it.readText() }) } finally {conn.disconnect()}
        for(i in 0 until rows.length()){
            val r=rows.getJSONObject(i)
            val tag=r.getString("tag_name")
            if(r.optBoolean("draft") || !newer(tag)) continue
            val pre=r.optBoolean("prerelease")
            if(channel=="Stable" && pre || channel=="Beta" && (!pre || tag.contains("nightly",true)) || channel=="Nightly" && !tag.contains("nightly",true)) continue
            val assets=r.getJSONArray("assets")
            for(j in 0 until assets.length()){
                val a=assets.getJSONObject(j)
                if(a.getString("name")!="GCamLogger.apk") continue
                val digest=a.optString("digest")
                if(!digest.matches(Regex("sha256:[a-fA-F0-9]{64}"))) continue
                return Release(tag,r.optString("body"),a.getString("browser_download_url"),a.getLong("size"),digest.substringAfter(":"))
            }
        }
        return null
    }
    @Suppress("DEPRECATION")
    fun download(context:Context,r:Release):File {
        require(r.url.startsWith("https://github.com/shbhmprdhi/gcamlogger/releases/download/"))
        require(r.bytes in 1..150_000_000)
        val dir=File(context.cacheDir,"updates").apply{mkdirs()}
        val file=File(dir,"GCamLogger.apk")
        val digest=MessageDigest.getInstance("SHA-256")
        val conn=connection(r.url)
        try {
            conn.inputStream.use { input -> file.outputStream().use { out ->
                val buf=ByteArray(65536); var total=0L
                while(true){ val n=input.read(buf); if(n<0) break; total+=n; require(total<=r.bytes); digest.update(buf,0,n); out.write(buf,0,n) }
                require(total==r.bytes)
            } }
            require(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }.equals(r.digest,true)) {"SHA-256 mismatch"}
            val pm=context.packageManager
            val flags=PackageManager.GET_SIGNING_CERTIFICATES
            val current=pm.getPackageInfo(context.packageName,flags)
            val candidate=pm.getPackageArchiveInfo(file.absolutePath,flags) ?: error("Invalid APK")
            require(candidate.packageName==context.packageName && candidate.longVersionCode>current.longVersionCode) {"Package or version mismatch"}
            val a=current.signingInfo!!.apkContentsSigners.map{it.toCharsString()}.toSet()
            val b=candidate.signingInfo!!.apkContentsSigners.map{it.toCharsString()}.toSet()
            require(a==b) {"Signing certificate mismatch"}
            return file
        } catch(e:Exception) { file.delete(); throw e } finally {conn.disconnect()}
    }
}
