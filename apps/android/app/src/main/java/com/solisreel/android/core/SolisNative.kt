package com.solisreel.android.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

object SolisNative {
    init {
        System.loadLibrary("solis_android_jni")
    }

    @Volatile
    private var catPawBridgeReady: CompletableDeferred<Boolean> = CompletableDeferred()

    @Volatile
    private var catPawBridgeRegistered: Boolean = false

    fun beginCatPawBridgeInit() {
        if (!catPawBridgeRegistered && catPawBridgeReady.isCompleted) {
            catPawBridgeReady = CompletableDeferred()
        }
    }

    fun finishCatPawBridgeInit(registered: Boolean) {
        if (registered) {
            catPawBridgeRegistered = true
        }
        catPawBridgeReady.complete(registered)
    }

    external fun nativeInit(storePath: String): String

    external fun nativeCall(method: String, payloadJson: String): String

    external fun nativeStartNodeBridge(scriptPath: String, port: Int, dataDir: String): Boolean

    suspend fun initCore(storePath: String) = withContext(Dispatchers.IO) {
        val raw = nativeInit(storePath)
        val json = JSONObject(raw)
        if (!json.optBoolean("ok", false)) {
            val error = json.optString("error", "Failed to initialize Solis core")
            throw IllegalStateException(error)
        }
    }

    suspend fun call(method: String, payload: JSONObject = JSONObject()): Any? =
        withContext(Dispatchers.IO) {
            val payloadStr = payload.toString()
            var raw = nativeCall(method, payloadStr)
            var json = JSONObject(raw)
            if (!json.optBoolean("ok", false)) {
                val firstError = json.optString("error", "Native call failed: $method")
                if (method != "register_bridge" &&
                    firstError.contains("no bridge registered for runtime kind 'catpaw'", ignoreCase = true)
                ) {
                    val ready = withTimeoutOrNull(12_000L) { catPawBridgeReady.await() } == true
                    if (ready) {
                        raw = nativeCall(method, payloadStr)
                        json = JSONObject(raw)
                    }
                }
            }
            if (!json.optBoolean("ok", false)) {
                val error = json.optString("error", "Native call failed: $method")
                throw IllegalStateException(error)
            }
            if (json.has("data") && !json.isNull("data")) {
                json.get("data")
            } else {
                null
            }
        }
}
