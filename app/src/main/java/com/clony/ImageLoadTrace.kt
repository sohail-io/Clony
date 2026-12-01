package com.clony

import android.util.JsonReader
import android.util.JsonToken
import java.io.InputStream

/** Stream the trace; keep only request correlation IDs and numeric outcomes in memory. */
internal class ImageLoadTrace {
    private data class Request(var image: Boolean = false, var status: Int = 0,
                               var finished: Boolean = false, var failed: Boolean = false)
    private class Event {
        var category = ""
        var name = ""
        var pid = -1
        var id = ""
        var image = false
        var status = 0
        var failed = false
        var netError = 0
    }
    private val requests = mutableMapOf<Pair<Int, String>, Request>()
    private val netErrors = sortedMapOf<Int, Int>()
    private val statuses = sortedMapOf<Int, Int>()
    private val names = setOf("ResourceSendRequest", "ResourceReceiveResponse", "ResourceFinish")
    private var netEvents = 0
    private var timeline = 0
    private var resources = 0
    private var withId = 0

    fun read(input: InputStream): String {
        JsonReader(input.bufferedReader()).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.nextName() != "traceEvents") { reader.skipValue(); continue }
                reader.beginArray()
                while (reader.hasNext()) {
                    val event = Event()
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "cat" -> event.category = reader.scalar()
                            "name" -> event.name = reader.scalar()
                            "pid" -> event.pid = reader.scalar().toIntOrNull() ?: -1
                            "args" -> fields(reader, event, 0)
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                    record(event)
                }
                reader.endArray()
            }
            reader.endObject()
        }
        val images = requests.values.filter { it.image }
        return buildString {
            appendLine("network_events=$netEvents net_errors=$netErrors http_status_events=$statuses")
            appendLine("timeline_events=$timeline resource_events=$resources events_with_id=$withId identified_images=${images.size}")
            images.take(40).forEachIndexed { index, r ->
                appendLine("image=${index+1} http=${r.status.takeIf { it > 0 } ?: "unavailable"} finished=${r.finished} failed=${r.failed}")
            }
        }.trimEnd()
    }

    private fun JsonReader.scalar(): String = when (peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> nextString()
        JsonToken.BOOLEAN -> nextBoolean().toString()
        else -> { skipValue(); "" }
    }

    private fun fields(reader: JsonReader, e: Event, depth: Int) {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) { reader.skipValue(); return }
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "params", "data" -> if (depth < 2) fields(reader, e, depth + 1) else reader.skipValue()
                "requestId" -> e.id = reader.scalar()
                "resourceType" -> if (reader.scalar().equals("Image", true)) e.image = true
                "mimeType" -> if (reader.scalar().startsWith("image/", true)) e.image = true
                "statusCode", "status_code" -> e.status = reader.scalar().toIntOrNull() ?: 0
                "net_error" -> e.netError = reader.scalar().toIntOrNull() ?: 0
                "didFail" -> e.failed = reader.scalar() == "true"
                else -> reader.skipValue()
            }
        }
        reader.endObject()
    }

    private fun record(e: Event) {
        if ("netlog" in e.category.split(',')) {
            netEvents++
            if (e.netError < 0) netErrors[e.netError] = (netErrors[e.netError] ?: 0) + 1
            if (e.status in 100..599) statuses[e.status] = (statuses[e.status] ?: 0) + 1
        }
        if ("devtools.timeline" !in e.category.split(',')) return
        timeline++
        if (e.name !in names) return
        resources++
        if (e.id.isEmpty()) return
        withId++
        val key = e.pid to e.id
        val r = requests[key] ?: run {
            if (requests.size >= 4096) return
            Request().also { requests[key] = it }
        }
        if (e.image) r.image = true
        if (e.status in 100..599) r.status = e.status
        if (e.name == "ResourceFinish") { r.finished = true; r.failed = e.failed }
    }
}
