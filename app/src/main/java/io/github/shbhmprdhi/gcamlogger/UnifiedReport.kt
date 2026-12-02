package io.github.shbhmprdhi.gcamlogger

import android.content.Context
import android.util.Base64
import android.util.Base64OutputStream
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.security.MessageDigest

/** One valid JSON document, including original media as streamed base64. */
object UnifiedReport {
    fun export(context:Context,allSessions:Boolean=false):File {
        val root=File(context.filesDir,"sessions")
        val selected=root.listFiles()?.filter{it.isDirectory&&(allSessions||CalibrationRun.id(context).isBlank()||CalibrationRun.belongs(context,it))}.orEmpty()
        val files=selected.flatMap{it.walkTopDown().filter{f->f.isFile}.toList()}.sortedBy{it.relativeTo(root).invariantSeparatorsPath}.toList()
        val total=files.sumOf{it.length()}
        val dir=File(context.cacheDir,"exports").apply{mkdirs()}
        val dest=dir.resolve("GCamLogger-"+System.currentTimeMillis()+".json")
        require(dir.usableSpace>total*2+20_000_000L){"Not enough free space for the unified report"}
        val tmp=dir.resolve(dest.name+".partial")
        try{
            tmp.outputStream().buffered().use{out->
                fun write(s:String){out.write(s.toByteArray(Charsets.UTF_8))}
                fun quote(s:String)=JSONObject.quote(s)
                write("{\"schema_version\":\"2.0\",\"purpose\":\"GCam calibration evidence, not an importable XML\",\"app_version\":"+quote(BuildConfig.VERSION_NAME)+",\"created_epoch_ms\":"+System.currentTimeMillis()+",\"capture_evidence\":\"Advertised capabilities, native runtime captures and external app shell logs are distinct; external app internal frame metadata may be inaccessible.\",\"sessions\":[")
                val groups=files.groupBy{it.relativeTo(root).invariantSeparatorsPath.substringBefore('/')}
                groups.entries.forEachIndexed{si,(session,items)->
                    if(si>0)write(",")
                    write("{\"id\":"+quote(session)+",\"files\":[")
                    items.forEachIndexed{index,file->
                        if(index>0)write(",")
                        val digest=MessageDigest.getInstance("SHA-256")
                        file.inputStream().use{input->val buf=ByteArray(65536);while(true){val n=input.read(buf);if(n<0)break;digest.update(buf,0,n)}}
                        val hash=digest.digest().joinToString(""){ "%02x".format(it.toInt() and 255) }
                        write("{\"name\":"+quote(file.relativeTo(root.resolve(session)).invariantSeparatorsPath)+",\"bytes\":"+file.length()+",\"sha256_original\":"+quote(hash))
                        when{
                            file.extension.lowercase()=="json"&&file.length()<=16_000_000L->{
                                val raw=file.readText()
                                val parsed=runCatching{val tok=JSONTokener(raw);val value=tok.nextValue();require(tok.nextClean()=='\u0000');value}.getOrNull()
                                // Re-serialize using Android JSON; legacy invalid files are kept as text.
                                if(parsed is JSONObject || parsed is org.json.JSONArray)write(",\"encoding\":\"json\",\"data\":"+parsed.toString())
                                else write(",\"encoding\":\"text\",\"parse_error\":true,\"data\":"+quote(raw))
                            }
                            file.extension.lowercase() in setOf("txt","tsv","md","log","jsonl")&&file.length()<=16_000_000L->write(",\"encoding\":\"text\",\"data\":"+quote(file.readText()))
                            else->{
                                write(",\"encoding\":\"base64\",\"data\":\"")
                                Base64OutputStream(out,Base64.NO_WRAP or Base64.NO_CLOSE).use{b64->file.inputStream().use{it.copyTo(b64)}}
                                write("\"")
                            }
                        }
                        write("}")
                    }
                    write("]}")
                }
                write("]}")
            }
            check(tmp.renameTo(dest)){"Could not finalize report"}
            return dest
        }catch(e:Exception){tmp.delete();throw e}
    }
}
