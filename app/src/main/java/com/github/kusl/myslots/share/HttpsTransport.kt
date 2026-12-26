package com.github.kusl.myslots.share

import com.github.kusl.myslots.core.AnswerTooLargeException
import com.github.kusl.myslots.core.BridgeRequest
import com.github.kusl.myslots.core.BridgeResponse
import com.github.kusl.myslots.core.BridgeTransport
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory

class HttpsTransport(
    private val publicOnly: Boolean,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 60_000,
    private val answerTimeoutMs: Long = 180_000,
    private val connect: ((URI) -> HttpURLConnection)? = null,
) : BridgeTransport {
    private val guarded by lazy { PublicOnlySockets(HttpsURLConnection.getDefaultSSLSocketFactory()) }

    override fun send(request: BridgeRequest): BridgeResponse {
        val connection = (connect ?: ::open)(request.url)
        var finished = false
        try {
            connection.instanceFollowRedirects = false
            connection.requestMethod = request.method
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.useCaches = false
            connection.setRequestProperty("Accept", request.accept)
            connection.setRequestProperty("User-Agent", USER_AGENT)
            for ((name, value) in request.headers) connection.setRequestProperty(name, value)
            request.body?.let { body ->
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val headers = connection.headerFields.orEmpty().entries
                .mapNotNull { (name, values) -> name?.let { it to values?.lastOrNull().orEmpty() } }.toMap()
            val stream: InputStream? = if (status < 400) connection.inputStream else connection.errorStream
            val body = stream?.use { if (status in 200..299) read(it, request.maxBytes, reject = true) else read(it, MAX_ERROR_BYTES, reject = false) }
            finished = true
            return BridgeResponse(status, headers, body ?: ByteArray(0))
        } catch (e: RuntimeException) {
            throw IOException("The connection failed: ${e.message ?: e.javaClass.simpleName}", e)
        } finally {
            if (!finished) connection.disconnect()
        }
    }

    private fun open(url: URI): HttpURLConnection {
        val connection = (if (publicOnly) url.toURL().openConnection(Proxy.NO_PROXY) else url.toURL().openConnection()) as? HttpsURLConnection
            ?: throw IOException("Only https:// is used")
        if (publicOnly) connection.sslSocketFactory = guarded
        return connection
    }

    private fun read(input: InputStream, maxBytes: Int, reject: Boolean): ByteArray {
        val deadline = System.nanoTime() + answerTimeoutMs * 1_000_000
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            out.write(buffer, 0, n)
            if (out.size() > maxBytes) {
                if (reject) throw AnswerTooLargeException(maxBytes)
                return out.toByteArray().copyOf(maxBytes)
            }
            if (System.nanoTime() > deadline) throw SocketTimeoutException("The answer took too long")
        }
    }

    private companion object {
        const val USER_AGENT = "MySlots (+https://github.com/kusl/myslots)"
        const val MAX_ERROR_BYTES = 16 * 1024
    }
}

object PublicAddresses {
    fun allows(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress) {
            return false
        }
        val bytes = address.address
        val first = bytes[0].toInt() and 0xFF
        val second = bytes[1].toInt() and 0xFF
        return if (bytes.size == 4) {
            first != 0 && first < 240 && !(first == 100 && second in 64..127)
        } else {
            first and 0xFE != 0xFC
        }
    }
}

class PublicOnlySockets(private val delegate: SSLSocketFactory) : SSLSocketFactory() {
    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites

    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

    override fun createSocket(socket: Socket, host: String?, port: Int, autoClose: Boolean): Socket {
        check(socket.inetAddress, socket)
        return delegate.createSocket(socket, host, port, autoClose)
    }

    override fun createSocket(host: String?, port: Int): Socket = delegate.createSocket(host, port).also { check(it.inetAddress, it) }

    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        delegate.createSocket(host, port, localHost, localPort).also { check(it.inetAddress, it) }

    override fun createSocket(address: InetAddress, port: Int): Socket {
        check(address, null)
        return delegate.createSocket(address, port)
    }

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress?, localPort: Int): Socket {
        check(address, null)
        return delegate.createSocket(address, port, localAddress, localPort)
    }

    private fun check(address: InetAddress?, socket: Socket?) {
        if (address != null && PublicAddresses.allows(address)) return
        socket?.close()
        throw IOException("Refused to talk to a private address (${address?.hostAddress})")
    }
}
