package io.github.mohamed0hussein.ytm

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** The Rust core (ytm-rs's API, stream and lyrics code). One call: method + JSON args → JSON. */
object Core {
    /** Screenshot tests answer calls here in place of the native core. */
    var answer: ((method: String, args: String) -> String)? = null
    private val native by lazy { System.loadLibrary("ytm_core") }

    @JvmStatic private external fun call(method: String, args: String): String

    private fun call(method: String, args: JSONObject): String =
        answer?.invoke(method, args.toString()) ?: run { native; call(method, args.toString()) }

    fun init(ctx: Context) {
        callBlocking("init", JSONObject().put("dataDir", ctx.filesDir.absolutePath))
    }

    private fun callBlocking(method: String, args: JSONObject): Any {
        val out = call(method, args)
        val v: Any = if (out.startsWith("[")) JSONArray(out) else if (out.startsWith("{")) JSONObject(out) else org.json.JSONTokener(out).nextValue()
        if (v is JSONObject && v.has("error")) throw CoreError(v.getString("error"))
        return v
    }

    suspend fun obj(method: String, vararg args: Pair<String, Any?>): JSONObject = withContext(Dispatchers.IO) {
        callBlocking(method, JSONObject(args.toMap())) as JSONObject
    }

    suspend fun arr(method: String, vararg args: Pair<String, Any?>): JSONArray = withContext(Dispatchers.IO) {
        callBlocking(method, JSONObject(args.toMap())) as JSONArray
    }

    suspend fun any(method: String, vararg args: Pair<String, Any?>): Any = withContext(Dispatchers.IO) {
        callBlocking(method, JSONObject(args.toMap()))
    }
}

class CoreError(msg: String) : Exception(msg)
