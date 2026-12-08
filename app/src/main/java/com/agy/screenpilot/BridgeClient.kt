package com.agy.screenpilot

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class UiNodeInfo(
    val id: Int,
    val text: String,
    val desc: String,
    val clickable: Boolean,
    val editable: Boolean,
    val cx: Int,
    val cy: Int
)

data class StepHistoryItem(
    val step: Int,
    val action: String,
    val x: Int,
    val y: Int,
    val reason: String,
    val ok: Boolean
)

data class PilotDecision(
    val action: String,
    val x: Int,
    val y: Int,
    val x2: Int,
    val y2: Int,
    val durationMs: Int,
    val text: String,
    val packageName: String,
    val reason: String
)

data class HealthResult(
    val ok: Boolean,
    val detail: String
)

class BridgeClient {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(110, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    fun checkHealth(bridgeUrl: String): HealthResult {
        val url = "${bridgeUrl.trimEnd('/')}/health"
        return try {
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return HealthResult(false, "HTTP ${res.code}")
                }
                val json = JSONObject(raw)
                val ok = json.optBoolean("ok", false)
                val model = json.optString("defaultModel", "")
                val ver = json.optString("agyVersion", "")
                HealthResult(ok, if (ok) "Connected ($model${if (ver.isNotEmpty()) ", $ver" else ""})" else "agy unavailable")
            }
        } catch (e: Exception) {
            HealthResult(false, e.message ?: "Connection failed")
        }
    }

    fun requestNextStep(
        bridgeUrl: String,
        model: String,
        task: String,
        step: Int,
        screenWidth: Int,
        screenHeight: Int,
        currentPackage: String,
        screenshotBase64: String,
        uiNodes: List<UiNodeInfo>,
        history: List<StepHistoryItem>
    ): PilotDecision {
        val nodesArr = JSONArray()
        for (n in uiNodes) {
            nodesArr.put(
                JSONObject()
                    .put("id", n.id)
                    .put("text", n.text)
                    .put("desc", n.desc)
                    .put("clickable", n.clickable)
                    .put("editable", n.editable)
                    .put("cx", n.cx)
                    .put("cy", n.cy)
            )
        }
        val histArr = JSONArray()
        for (h in history) {
            histArr.put(
                JSONObject()
                    .put("step", h.step)
                    .put("action", h.action)
                    .put("x", h.x)
                    .put("y", h.y)
                    .put("reason", h.reason)
                    .put("ok", h.ok)
            )
        }
        val bodyJson = JSONObject()
            .put("task", task)
            .put("step", step)
            .put("model", model)
            .put("screenWidth", screenWidth)
            .put("screenHeight", screenHeight)
            .put("currentPackage", currentPackage)
            .put("screenshotBase64", screenshotBase64)
            .put("uiNodes", nodesArr)
            .put("history", histArr)

        val req = Request.Builder()
            .url("${bridgeUrl.trimEnd('/')}/api/step")
            .post(bodyJson.toString().toRequestBody(jsonMedia))
            .build()

        client.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                val err = try { JSONObject(raw).optString("error", raw) } catch (_: Exception) { raw }
                throw IllegalStateException("Bridge HTTP ${res.code}: $err")
            }
            val obj = JSONObject(raw)
            return PilotDecision(
                action = obj.optString("action", "ask_user"),
                x = obj.optInt("x", 500),
                y = obj.optInt("y", 500),
                x2 = obj.optInt("x2", 500),
                y2 = obj.optInt("y2", 500),
                durationMs = obj.optInt("durationMs", 300),
                text = obj.optString("text", ""),
                packageName = obj.optString("packageName", ""),
                reason = obj.optString("reason", "")
            )
        }
    }
}
