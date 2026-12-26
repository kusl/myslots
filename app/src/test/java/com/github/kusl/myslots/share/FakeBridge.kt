package com.github.kusl.myslots.share

import com.github.kusl.myslots.core.AnswerTooLargeException
import com.github.kusl.myslots.core.BridgeProtocol
import com.github.kusl.myslots.core.BridgeRequest
import com.github.kusl.myslots.core.BridgeResponse
import com.github.kusl.myslots.core.BridgeTransport
import com.github.kusl.myslots.core.ExportCodec
import com.github.kusl.myslots.core.SpinId
import com.github.kusl.myslots.core.SpinTable
import java.net.URLDecoder
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class FakeBridge(var maxRecordBytes: Int = 131_072) : BridgeTransport {
    class Stored(val seq: Long, val id: String, val data: ByteArray)

    var epoch: String = UUID.randomUUID().toString()
    var lastSeq = 0L
    var open = true
    var maxPushRecords = 500
    var maxPullRecords = 500
    var maxRequestBytes = 16 * 1024 * 1024
    var maxPullBytes = 8 * 1024 * 1024
    val records = ArrayList<Stored>()
    val removed = HashSet<String>()
    val requests = ArrayList<String>()
    var before: (BridgeRequest) -> BridgeResponse? = { null }

    fun add(data: ByteArray, id: String = BridgeProtocol.idOf(data)) {
        records += Stored(++lastSeq, id, data)
    }

    fun add(table: SpinTable) = add(ExportCodec.pack(table))

    fun restart() {
        epoch = UUID.randomUUID().toString()
        records.clear()
        lastSeq = 0
    }

    fun count(prefix: String) = requests.count { it.startsWith(prefix) }

    fun spins(): List<SpinId> = records.map { ExportCodec.unpack(it.data) }.flatMap { table -> List(table.size, table::id) }

    override fun send(request: BridgeRequest): BridgeResponse {
        requests += "${request.method} ${request.url.rawPath}${request.url.rawQuery?.let { "?$it" }.orEmpty()}"
        val answer = before(request) ?: answer(request)
        if (answer.body.size > request.maxBytes) throw AnswerTooLargeException(request.maxBytes)
        return answer
    }

    private fun cursor(seq: Long = lastSeq) = epoch.replace("-", "") + "." + seq

    private fun answer(request: BridgeRequest): BridgeResponse = when {
        request.url.path == "/bridge/v1" -> json(200, info())
        request.url.path != "/bridge/v1/myslots/spins/records" || !open -> error(404, "unknown_channel")
        request.method == "POST" -> push(request.body!!)
        else -> pull(query(request.url.rawQuery.orEmpty()))
    }

    private fun info(): String {
        val spins = """{"app":"myslots","channel":"spins","description":"d","epoch":"$epoch","cursor":"${cursor()}","records":${records.size},
            "usedBytes":0,"capacityBytes":268435456,"maxRecordBytes":$maxRecordBytes}"""
        val notes = """{"app":"mesh-notes","channel":"records","description":"d","epoch":"n","cursor":"n.1","records":1,"usedBytes":0,"capacityBytes":1,"maxRecordBytes":1}"""
        return """{"protocol":"opaque-record-bridge","version":1,"server":"fake","source":"x","guide":"/bridge/client.md","openApi":"/bridge/openapi.json",
            "limits":{"maxRequestBytes":$maxRequestBytes,"maxPushRecords":$maxPushRecords,"maxPullRecords":$maxPullRecords,"defaultPullRecords":200,
            "maxPullBytes":$maxPullBytes,"uploadBytesPerClient":1,"uploadBytesPerClientPerHour":1},"channels":[${if (open) "$notes,$spins" else notes}]}"""
    }

    private fun pull(query: Map<String, String>): BridgeResponse {
        val after = query["after"]
        val seq = after?.takeIf { it.substringBefore('.') == epoch.replace("-", "") }?.substringAfter('.')?.toLongOrNull()?.takeIf { it <= lastSeq }
        val page = ArrayList<Stored>()
        var bytes = 0
        for (record in records.filter { it.seq > (seq ?: 0) }.take(minOf(query.getValue("limit").toInt(), maxPullRecords))) {
            bytes += record.data.size
            if (page.isNotEmpty() && bytes > maxPullBytes) break
            page += record
        }
        val end = page.lastOrNull()?.seq ?: lastSeq
        val items = page.joinToString(",") { """{"id":"${it.id}","data":"${BridgeProtocol.encodeData(it.data)}"}""" }
        return json(200, """{"epoch":"$epoch","reset":${after != null && seq == null},"records":[$items],"cursor":"${cursor(end)}","more":${end < lastSeq}}""")
    }

    private fun push(body: ByteArray): BridgeResponse {
        if (body.size > maxRequestBytes) return error(413, "request_too_large")
        val batch = Json.parseToJsonElement(body.decodeToString()).jsonObject.getValue("records").jsonArray.map { BridgeProtocol.decodeData(it.jsonPrimitive.content)!! }
        if (batch.size > maxPushRecords) return error(413, "too_many_records")
        val results = batch.joinToString(",") { data ->
            val id = BridgeProtocol.idOf(data)
            val status = when {
                data.isEmpty() -> "empty"
                data.size > maxRecordBytes -> "too_large"
                id in removed -> "removed"
                records.any { it.id == id } -> "known"
                else -> "stored".also { add(data) }
            }
            """{"id":"$id","status":"$status"}"""
        }
        return json(200, """{"epoch":"$epoch","results":[$results]}""")
    }

    private fun query(raw: String): Map<String, String> =
        raw.split('&').filter { it.isNotEmpty() }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

    companion object {
        fun json(status: Int, text: String, headers: Map<String, String> = emptyMap()) =
            BridgeResponse(status, mapOf("content-type" to "application/json; charset=utf-8") + headers, text.encodeToByteArray())

        fun error(status: Int, code: String) = json(status, """{"error":"$code","message":"m"}""")

        fun html(status: Int, headers: Map<String, String> = emptyMap()) =
            BridgeResponse(status, mapOf("content-type" to "text/html") + headers, "<!DOCTYPE html><html><body>Hello</body></html>".encodeToByteArray())
    }
}
