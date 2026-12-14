package com.example.engine

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Cloudflare 1.1.1.1 / 1.0.0.1 DNS-over-HTTPS (DoH) resolver with TTL caching.
 * Uses direct IP endpoints (1.1.1.1 and 1.0.0.1) so DNS resolution never depends
 * on system DNS and works even when system/ISP DNS blocks or fails to resolve a host.
 */
class CloudflareDnsResolver(
  private val isEnabled: () -> Boolean
) : Dns {

  private data class CachedEntry(
    val addresses: List<InetAddress>,
    val expiresAtMs: Long
  )

  private val cache = ConcurrentHashMap<String, CachedEntry>()

  private val dohClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .proxy(Proxy.NO_PROXY)
      .connectTimeout(2500, TimeUnit.MILLISECONDS)
      .readTimeout(2500, TimeUnit.MILLISECONDS)
      .writeTimeout(2500, TimeUnit.MILLISECONDS)
      .callTimeout(3000, TimeUnit.MILLISECONDS)
      .build()
  }

  override fun lookup(hostname: String): List<InetAddress> {
    val host = hostname.trim()
    if (host.isEmpty()) throw UnknownHostException("Empty hostname")
    if (!isEnabled() || isLocalOrNumericHost(host)) {
      return Dns.SYSTEM.lookup(host)
    }
    return resolveViaCloudflareOrFallback(host)
  }

  fun resolveViaCloudflareOrFallback(hostname: String): List<InetAddress> {
    val host = hostname.trim().lowercase(Locale.US)
    if (isLocalOrNumericHost(host)) {
      return Dns.SYSTEM.lookup(host)
    }
    val now = System.currentTimeMillis()
    val cached = cache[host]
    if (cached != null && cached.expiresAtMs > now && cached.addresses.isNotEmpty()) {
      return cached.addresses
    }

    val resolved = resolveFromEndpoints(host)
    if (resolved != null && resolved.first.isNotEmpty()) {
      val ttlMs = (resolved.second.coerceIn(30L, 300L)) * 1000L
      cache[host] = CachedEntry(resolved.first, now + ttlMs)
      return resolved.first
    }

    return Dns.SYSTEM.lookup(host)
  }

  fun clearCache() {
    cache.clear()
  }

  private fun resolveFromEndpoints(host: String): Pair<List<InetAddress>, Long>? {
    val endpoints = listOf(PRIMARY_DOH_IP, SECONDARY_DOH_IP)
    for (endpoint in endpoints) {
      val ipv4 = queryJsonDoh(endpoint, host, "A")
      if (ipv4 != null && ipv4.first.isNotEmpty()) {
        return ipv4
      }
    }
    for (endpoint in endpoints) {
      val ipv6 = queryJsonDoh(endpoint, host, "AAAA")
      if (ipv6 != null && ipv6.first.isNotEmpty()) {
        return ipv6
      }
    }
    return null
  }

  private fun queryJsonDoh(endpointIp: String, host: String, recordType: String): Pair<List<InetAddress>, Long>? {
    return runCatching {
      val encoded = URLEncoder.encode(host, "UTF-8")
      val url = "https://$endpointIp/dns-query?name=$encoded&type=$recordType"
      val req =
        Request.Builder()
          .url(url)
          .header("Accept", "application/dns-json")
          .get()
          .build()
      dohClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return null
        val body = resp.body?.string().orEmpty()
        if (body.isBlank()) return null
        parseDohJsonResponse(body)
      }
    }.getOrNull()
  }

  companion object {
    const val PRIMARY_DOH_IP = "1.1.1.1"
    const val SECONDARY_DOH_IP = "1.0.0.1"

    private val IPV4_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    internal fun isLocalOrNumericHost(host: String): Boolean {
      val lower = host.lowercase(Locale.US)
      if (lower == "localhost" || lower.endsWith(".localhost") || lower.endsWith(".local")) return true
      if (IPV4_REGEX.matches(lower)) return true
      if (lower.contains(':')) return true
      return false
    }

    internal fun parseDohJsonResponse(jsonBody: String): Pair<List<InetAddress>, Long>? {
      return runCatching {
        val obj = JSONObject(jsonBody)
        if (obj.optInt("Status", 0) != 0) return null
        val answers = obj.optJSONArray("Answer") ?: return null
        val addrs = mutableListOf<InetAddress>()
        var minTtl = 300L
        for (i in 0 until answers.length()) {
          val item = answers.optJSONObject(i) ?: continue
          val type = item.optInt("type", -1)
          if (type != 1 && type != 28) continue
          val data = item.optString("data", "").trim()
          if (data.isBlank() || (!IPV4_REGEX.matches(data) && !data.contains(':'))) continue
          val parsed = runCatching { InetAddress.getByName(data) }.getOrNull() ?: continue
          addrs.add(parsed)
          val ttl = item.optLong("TTL", 300L)
          if (ttl in 1L until minTtl) minTtl = ttl
        }
        if (addrs.isEmpty()) null
        else {
          // Prefer IPv4 addresses first for reliable mobile/Wi-Fi socket connections
          val sorted = addrs.sortedByDescending { it is Inet4Address }
          sorted to minTtl
        }
      }.getOrNull()
    }
  }
}

/**
 * Loopback-only (127.0.0.1) HTTP & HTTPS CONNECT tunnel used by Android WebView ProxyController
 * so all browser page navigations and subresources resolve through Cloudflare 1.1.1.1 DoH
 * while preserving end-to-end TLS certificates and HTTP/2/POST compatibility.
 */
class CloudflareDnsProxyServer(
  private val resolver: CloudflareDnsResolver
) {
  @Volatile private var serverSocket: ServerSocket? = null
  @Volatile private var running = false
  private var executor: ExecutorService? = null

  val port: Int
    get() = serverSocket?.localPort ?: -1

  fun isRunning(): Boolean = running && (serverSocket?.isClosed == false)

  @Synchronized
  fun start(): Int {
    if (isRunning()) return port
    stop()
    val ss = ServerSocket(0, 64, InetAddress.getLoopbackAddress())
    serverSocket = ss
    running = true
    val pool = Executors.newCachedThreadPool { r ->
      Thread(r, "udm-cf-dns-proxy").apply { isDaemon = true }
    }
    executor = pool
    pool.execute {
      while (running && !ss.isClosed) {
        try {
          val client = ss.accept()
          pool.execute { handleClient(client) }
        } catch (_: Throwable) {
          if (!running) break
        }
      }
    }
    return ss.localPort
  }

  @Synchronized
  fun stop() {
    running = false
    runCatching { serverSocket?.close() }
    serverSocket = null
    runCatching { executor?.shutdownNow() }
    executor = null
  }

  private fun handleClient(client: Socket) {
    client.use { clientSock ->
      runCatching {
        clientSock.soTimeout = 30_000
        clientSock.tcpNoDelay = true
        val input = BufferedInputStream(clientSock.getInputStream(), 64 * 1024)
        val output = clientSock.getOutputStream()

        val headerLines = readHeaderLines(input) ?: return
        if (headerLines.isEmpty()) return
        val requestLine = headerLines.first()
        val parts = requestLine.split(' ')
        if (parts.size < 3) return
        val method = parts[0].uppercase(Locale.US)
        val target = parts[1]
        val version = parts[2]

        if (method == "CONNECT") {
          val (host, targetPort) = parseHostPort(target, 443) ?: return
          val upstream = openResolvedSocket(host, targetPort)
          if (upstream == null) {
            output.write("HTTP/1.1 502 Bad Gateway\r\n\r\n".toByteArray())
            output.flush()
            return
          }
          upstream.use { remoteSock ->
            output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
            output.flush()
            clientSock.soTimeout = 0
            remoteSock.soTimeout = 0
            val remoteIn = remoteSock.getInputStream()
            val remoteOut = remoteSock.getOutputStream()
            val t1 = Thread {
              runCatching { pipeStream(input, remoteOut) }
              runCatching { remoteSock.shutdownOutput() }
            }.apply { isDaemon = true; start() }
            runCatching { pipeStream(remoteIn, output) }
            runCatching { clientSock.shutdownOutput() }
            runCatching { t1.join(3_000) }
          }
        } else {
          val uri = runCatching { URI(target) }.getOrNull() ?: return
          val host = uri.host ?: extractHostHeader(headerLines) ?: return
          val targetPort = if (uri.port > 0) uri.port else if (uri.scheme.equals("https", true)) 443 else 80
          val rawPath =
            buildString {
              append(uri.rawPath.takeUnless { it.isNullOrBlank() } ?: "/")
              if (!uri.rawQuery.isNullOrBlank()) {
                append('?').append(uri.rawQuery)
              }
            }
          val upstream = openResolvedSocket(host, targetPort)
          if (upstream == null) {
            output.write("HTTP/1.1 502 Bad Gateway\r\n\r\n".toByteArray())
            output.flush()
            return
          }
          upstream.use { remoteSock ->
            remoteSock.soTimeout = 30_000
            val remoteOut = remoteSock.getOutputStream()
            val rewritten = StringBuilder()
            rewritten.append("$method $rawPath $version\r\n")
            var hasHost = false
            var contentLength = 0L
            for (i in 1 until headerLines.size) {
              val line = headerLines[i]
              val lower = line.lowercase(Locale.US)
              if (lower.startsWith("proxy-connection:") || lower.startsWith("connection:")) continue
              if (lower.startsWith("host:")) hasHost = true
              if (lower.startsWith("content-length:")) {
                contentLength = line.substringAfter(':').trim().toLongOrNull() ?: 0L
              }
              rewritten.append(line).append("\r\n")
            }
            if (!hasHost) {
              val hostHeader = if (targetPort != 80) "$host:$targetPort" else host
              rewritten.append("Host: $hostHeader\r\n")
            }
            rewritten.append("Connection: close\r\n\r\n")
            remoteOut.write(rewritten.toString().toByteArray(Charsets.ISO_8859_1))
            if (contentLength > 0L) {
              copyExactBytes(input, remoteOut, contentLength)
            }
            remoteOut.flush()
            pipeStream(remoteSock.getInputStream(), output)
          }
        }
      }
    }
  }

  private fun openResolvedSocket(host: String, port: Int): Socket? {
    val addrs = runCatching { resolver.resolveViaCloudflareOrFallback(host) }.getOrNull() ?: return null
    for (addr in addrs) {
      val sock = Socket()
      val connected =
        runCatching {
          sock.tcpNoDelay = true
          sock.connect(InetSocketAddress(addr, port), 12_000)
          true
        }.getOrDefault(false)
      if (connected) return sock
      runCatching { sock.close() }
    }
    return null
  }

  private fun readHeaderLines(input: InputStream): List<String>? {
    val lines = mutableListOf<String>()
    while (lines.size < 128) {
      val line = readLineCrLf(input) ?: return null
      if (line.isEmpty()) break
      lines.add(line)
    }
    return lines
  }

  private fun readLineCrLf(input: InputStream): String? {
    val buf = ByteArrayOutputStream(128)
    var prev = -1
    var count = 0
    while (count < 16_384) {
      val b = input.read()
      if (b == -1) {
        return if (buf.size() == 0) null else buf.toString("ISO-8859-1")
      }
      if (b == '\n'.code) {
        val bytes = buf.toByteArray()
        val end = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
        return String(bytes, 0, end, Charsets.ISO_8859_1)
      }
      buf.write(b)
      prev = b
      count++
    }
    return null
  }

  private fun parseHostPort(target: String, defaultPort: Int): Pair<String, Int>? {
    val trimmed = target.trim()
    if (trimmed.startsWith("[")) {
      val closeBracket = trimmed.indexOf(']')
      if (closeBracket <= 1) return null
      val host = trimmed.substring(1, closeBracket)
      val port = trimmed.substring(closeBracket + 1).removePrefix(":").toIntOrNull() ?: defaultPort
      return host to port
    }
    val colon = trimmed.lastIndexOf(':')
    return if (colon > 0) {
      val host = trimmed.substring(0, colon)
      val port = trimmed.substring(colon + 1).toIntOrNull() ?: defaultPort
      host to port
    } else {
      trimmed to defaultPort
    }
  }

  private fun extractHostHeader(lines: List<String>): String? {
    val line = lines.firstOrNull { it.lowercase(Locale.US).startsWith("host:") } ?: return null
    val raw = line.substringAfter(':').trim()
    return parseHostPort(raw, 80)?.first
  }

  private fun copyExactBytes(input: InputStream, output: OutputStream, totalBytes: Long) {
    val buf = ByteArray(64 * 1024)
    var remaining = totalBytes
    while (remaining > 0L) {
      val toRead = minOf(remaining, buf.size.toLong()).toInt()
      val read = input.read(buf, 0, toRead)
      if (read <= 0) break
      output.write(buf, 0, read)
      remaining -= read
    }
  }

  private fun pipeStream(input: InputStream, output: OutputStream) {
    val buf = ByteArray(64 * 1024)
    try {
      while (true) {
        val read = input.read(buf)
        if (read <= 0) break
        output.write(buf, 0, read)
        if (input.available() == 0) {
          output.flush()
        }
      }
    } finally {
      runCatching { output.flush() }
    }
  }
}
