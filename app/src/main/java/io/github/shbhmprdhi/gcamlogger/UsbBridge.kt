package io.github.shbhmprdhi.gcamlogger

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Authenticated USB reverse tunnel to the laptop. No wireless listener or arbitrary remote commands. */
object UsbBridge {
    @Volatile private var token=""
    @Volatile var lastError=""
        private set
    @Volatile var verified=false
        private set
    @Volatile var identity=""
        private set

    fun connect(value:String):String {
        require(value.matches(Regex("[A-Za-z0-9_-]{20,80}"))){"Invalid USB session credential"}
        token=value;verified=false;lastError=""
        try {
            val id=call("id",4096,5)
            check(id.contains("uid=2000(shell)")||id.contains("uid=0(root)")){"USB shell identity not verified"}
            identity=id.trim();verified=true;lastError=""
            return identity
        }catch(e:Exception){disconnect();throw e}
    }
    fun disconnect(){verified=false;token="";identity=""}
    fun shell(command:String,maxBytes:Int=2_000_000,seconds:Long=20):String {
        check(verified){"Run the laptop USB launcher first"}
        return call(command,maxBytes,seconds)
    }
    private fun call(command:String,maxBytes:Int,seconds:Long):String {
        val c=URL("http://127.0.0.1:38491/v1/collect").openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection
        try {
            c.requestMethod="POST";c.connectTimeout=4000;c.readTimeout=((seconds.coerceIn(1,45)+5)*1000).toInt()
            c.instanceFollowRedirects=false;c.doOutput=true
            c.setRequestProperty("Authorization","Bearer "+token)
            c.setRequestProperty("Content-Type","application/json")
            val data=JSONObject().put("command",command).put("maxBytes",maxBytes).put("seconds",seconds).toString().toByteArray()
            c.setFixedLengthStreamingMode(data.size)
            c.outputStream.use{it.write(data)}
            check(c.responseCode==200){"USB bridge rejected request (HTTP "+c.responseCode+")"}
            val response=JSONObject(c.inputStream.bufferedReader().use{it.readText()})
            return response.getString("output")
        }catch(e:Exception){verified=false;lastError=(e.javaClass.simpleName+": "+(e.message?:"Unknown error")).take(300);throw IllegalStateException("USB bridge unavailable: "+lastError,e)}
        finally{c.disconnect()}
    }
}
