package com.watchai.app.bridge

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Lightweight localhost HTTP bridge so the Zepp OS Side Service (running inside Zepp App)
 * can trigger start/stop, cycle AI providers, and fetch live subtitles/state from this app.
 */
class LocalBridgeServer(
    private val port: Int,
    private val onStartCall: () -> Unit,
    private val onStopCall: () -> Unit,
    private val onToggleCall: () -> Unit,
    private val onSwitchProvider: (String?) -> Unit,
    private val getStatusJson: () -> JSONObject
) {
    companion object {
        private const val TAG = "LocalBridgeServer"
    }

    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null

    fun start(scope: CoroutineScope) {
        if (serverJob?.isActive == true) return
        serverJob = scope.launch(Dispatchers.IO) {
            try {
                val socket = ServerSocket(port, 16, InetAddress.getByName("127.0.0.1"))
                socket.reuseAddress = true
                serverSocket = socket
                Log.i(TAG, "Local bridge listening on http://127.0.0.1:$port")

                while (isActive && !socket.isClosed) {
                    val client = try {
                        socket.accept()
                    } catch (_: Exception) {
                        break
                    }
                    launch(Dispatchers.IO) { handleClient(client) }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Bridge server error: ${e.message}")
            }
        }
    }

    private fun handleClient(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 5000
            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore("?")

            var contentLength = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.lowercase().startsWith("content-length:")) {
                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }

            val body = if (contentLength > 0 && contentLength < 65536) {
                val chars = CharArray(contentLength)
                var total = 0
                while (total < contentLength) {
                    val read = reader.read(chars, total, contentLength - total)
                    if (read == -1) break
                    total += read
                }
                String(chars, 0, total)
            } else {
                ""
            }

            val responseJson = when {
                method == "OPTIONS" -> JSONObject().put("ok", true)
                path == "/status" || path == "/health" -> getStatusJson()
                path == "/start" -> {
                    onStartCall()
                    getStatusJson().put("action", "started")
                }
                path == "/stop" -> {
                    onStopCall()
                    getStatusJson().put("action", "stopped")
                }
                path == "/toggle" -> {
                    onToggleCall()
                    getStatusJson().put("action", "toggled")
                }
                path == "/provider" -> {
                    val requested = try {
                        if (body.isNotBlank()) JSONObject(body).optString("provider", "") else ""
                    } catch (_: Exception) {
                        ""
                    }
                    onSwitchProvider(requested.takeIf { it.isNotBlank() })
                    getStatusJson().put("action", "provider_switched")
                }
                else -> JSONObject().put("error", "Not found: $path")
            }

            val payload = responseJson.toString().toByteArray(Charsets.UTF_8)
            val headers = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: application/json; charset=utf-8\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
                append("Access-Control-Allow-Headers: Content-Type\r\n")
                append("Content-Length: ${payload.size}\r\n")
                append("Connection: close\r\n\r\n")
            }
            val out = sock.getOutputStream()
            out.write(headers.toByteArray(Charsets.UTF_8))
            out.write(payload)
            out.flush()
        }
    }

    fun stop() {
        serverJob?.cancel()
        try {
            serverSocket?.close()
        } catch (_: Exception) {}
        serverSocket = null
    }
}
