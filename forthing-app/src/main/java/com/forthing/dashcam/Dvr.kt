package com.forthing.dashcam

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.Closeable
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL

data class DvrFile(val name: String, val url: String, val size: Long)
data class DvrScan(val files: List<DvrFile>, val formatSupported: Boolean, val source: String, val note: String)

/** Factory DVR on the car Wi-Fi (FORTHING-A501680, 192.168.42.1). */
object Dvr {
    const val IP = "192.168.42.1"
    const val SSID = "FORTHING-A501680"
    const val HW = "SX5G-3602050_A_V00"
    const val SW = "SX5G-3602050_A_P00"

    @Volatile
    var network: Network? = null
        private set
    private var callback: ConnectivityManager.NetworkCallback? = null
    private val main = Handler(Looper.getMainLooper())

    /** Routes the app's traffic through the DVR Wi-Fi (it has no internet, so Android would otherwise use mobile data). */
    fun bindWifi(ctx: Context, done: (Boolean) -> Unit) {
        val cm = ctx.applicationContext.getSystemService(ConnectivityManager::class.java)
        val n = network
        if (n != null) {
            try { cm.bindProcessToNetwork(n) } catch (e: Exception) { }
            done(true)
            return
        }
        callback?.let { try { cm.unregisterNetworkCallback(it) } catch (e: Exception) { } }
        var finished = false
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(net: Network) {
                network = net
                try { cm.bindProcessToNetwork(net) } catch (e: Exception) { }
                main.post {
                    if (!finished) {
                        finished = true
                        done(true)
                    }
                }
            }

            override fun onLost(net: Network) {
                if (network == net) {
                    network = null
                    try { cm.bindProcessToNetwork(null) } catch (e: Exception) { }
                }
            }
        }
        callback = cb
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        try {
            cm.requestNetwork(req, cb)
        } catch (e: Exception) {
            done(false)
            return
        }
        main.postDelayed({
            if (!finished) {
                finished = true
                done(false)
            }
        }, 6000)
    }

    fun unbind(ctx: Context) {
        val cm = ctx.applicationContext.getSystemService(ConnectivityManager::class.java)
        try { cm.bindProcessToNetwork(null) } catch (e: Exception) { }
        callback?.let { try { cm.unregisterNetworkCallback(it) } catch (e: Exception) { } }
        callback = null
        network = null
    }

    fun rtsp(method: String, path: String): String {
        return Socket().use { s ->
            s.connect(InetSocketAddress(IP, 554), 3000)
            s.soTimeout = 2500
            val url = "rtsp://$IP:554$path"
            val accept = if (method == "DESCRIBE") "Accept: application/sdp\r\n" else ""
            val req = "$method $url RTSP/1.0\r\nCSeq: 1\r\n${accept}User-Agent: ForthingDashCam\r\n\r\n"
            s.getOutputStream().write(req.toByteArray())
            s.getOutputStream().flush()
            val sb = StringBuilder()
            val buf = ByteArray(4096)
            val inp = s.getInputStream()
            try {
                while (sb.length < 32000) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    sb.append(String(buf, 0, n))
                    val head = sb.indexOf("\r\n\r\n")
                    if (head >= 0) {
                        val m = Regex("Content-Length:\\s*(\\d+)", RegexOption.IGNORE_CASE).find(sb.substring(0, head))
                        val cl = m?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        if (sb.length - head - 4 >= cl) break
                    }
                }
            } catch (e: SocketTimeoutException) {
            }
            sb.toString()
        }
    }

    fun httpGet(url: String): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 3000
        conn.readTimeout = 5000
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { s -> String(s.readBytes().take(512_000).toByteArray()) } ?: ""
            code to body
        } finally {
            conn.disconnect()
        }
    }

    fun diagnose(): List<String> {
        val out = mutableListOf<String>()
        try {
            val r = rtsp("OPTIONS", "/live")
            out.add("RTSP OPTIONS: " + (r.lineSequence().firstOrNull() ?: "no reply"))
        } catch (e: Exception) {
            out.add("RTSP port 554 failed: ${e.message}")
        }
        try {
            val r = rtsp("DESCRIBE", "/live")
            out.add("RTSP DESCRIBE /live: " + (r.lineSequence().firstOrNull() ?: "no reply"))
            out.add(
                if (r.contains("sprop-parameter-sets")) "SDP contains SPS/PPS decoder data ✓"
                else "SDP has NO SPS/PPS – this is why the standard Android player fails; VLC engine is used"
            )
            r.lines().filter { it.startsWith("m=") || it.startsWith("a=") }.take(10).forEach { out.add("   $it") }
        } catch (e: Exception) {
            out.add("RTSP DESCRIBE failed: ${e.message}")
        }
        try {
            AmbaSession().use { s ->
                val r = s.open()
                out.add("Port 7878 session: " + (r?.toString() ?: "no reply"))
            }
        } catch (e: Exception) {
            out.add("Port 7878: ${e.message}")
        }
        try {
            val (code, _) = httpGet("http://$IP/")
            out.add("HTTP port 80 '/': $code")
        } catch (e: Exception) {
            out.add("HTTP port 80: ${e.message}")
        }
        return out
    }

    private val HTTP_DIRS = listOf(
        "/DCIM/", "/DCIM/Movie/", "/DCIM/100MEDIA/", "/SD/", "/sdcard/", "/mnt/sdcard/",
        "/Normal/", "/Record/", "/video/", "/files/", "/tmp/SD0/DCIM/", "/?custom=1&cmd=3015"
    )

    private fun isVideo(n: String): Boolean {
        val l = n.lowercase()
        return l.endsWith(".mp4") || l.endsWith(".mov") || l.endsWith(".ts") || l.endsWith(".avi") || l.endsWith(".mkv")
    }

    fun httpUrlFor(path: String): String {
        var p = path
        for (prefix in listOf("/tmp/SD0", "/tmp/fuse_d", "/mnt/sdcard", "/sdcard")) {
            if (p.startsWith(prefix)) {
                p = p.removePrefix(prefix)
                break
            }
        }
        if (!p.startsWith("/")) p = "/$p"
        return "http://$IP$p"
    }

    private fun parseLinks(base: String, html: String): List<DvrFile> {
        val out = mutableListOf<DvrFile>()
        val seen = mutableSetOf<String>()
        val rx = Regex("(?:href=\"|<FPATH>|<NAME>)([^\"<>]+)")
        for (m in rx.findAll(html)) {
            val ref = m.groupValues[1].trim()
            if (!isVideo(ref) || !seen.add(ref)) continue
            val url = when {
                ref.startsWith("http") -> ref
                ref.startsWith("/") -> "http://$IP$ref"
                ref.contains(":\\") -> "http://$IP/" + ref.substringAfter(":\\").replace('\\', '/')
                else -> "http://$IP" + base.substringBefore('?') + ref
            }
            out.add(DvrFile(ref.substringAfterLast('/').substringAfterLast('\\'), url, 0L))
        }
        return out
    }

    /** Looks for recordings on the DVR SD card (read-only). */
    fun scan(log: (String) -> Unit): DvrScan {
        val files = mutableListOf<DvrFile>()
        var formatOk = false
        var source = ""
        try {
            AmbaSession().use { s ->
                val r = s.open()
                log("7878 session -> " + (r?.toString() ?: "no reply"))
                if (r != null && r.optInt("rval", -1) == 0) {
                    formatOk = true
                    for (dir in listOf("/tmp/SD0/DCIM", "/tmp/fuse_d/DCIM", "/tmp/SD0", "/tmp/fuse_d")) {
                        val found = s.listRecursive(dir, 2, log)
                        if (found.isNotEmpty()) {
                            files.addAll(found)
                            source = "port 7878 $dir"
                            break
                        }
                    }
                }
            }
        } catch (e: Exception) {
            log("7878: ${e.message}")
        }
        if (files.isEmpty()) {
            for (p in HTTP_DIRS) {
                try {
                    val (code, body) = httpGet("http://$IP$p")
                    log("HTTP $p -> $code")
                    if (code == 200) {
                        val found = parseLinks(p, body)
                        if (found.isNotEmpty()) {
                            files.addAll(found)
                            source = "HTTP $p"
                            break
                        }
                    }
                } catch (e: Exception) {
                    log("HTTP $p: ${e.message}")
                    break
                }
            }
        }
        val note = if (files.isEmpty())
            "This DVR did not share its file list over Wi-Fi (web server answers 404 and port 7878 is silent). Tap 'Share log' and send it so the exact protocol can be added."
        else ""
        return DvrScan(files, formatOk, source, note)
    }

    fun download(f: DvrFile, dest: File, progress: (Int) -> Unit): Boolean {
        val conn = URL(f.url).openConnection() as HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 20000
        return try {
            if (conn.responseCode !in 200..299) return false
            val total = conn.contentLengthLong
            var done = 0L
            var last = -1
            conn.inputStream.use { i ->
                dest.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = i.read(buf)
                        if (n <= 0) break
                        o.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != last) {
                                last = pct
                                progress(pct)
                            }
                        }
                    }
                }
            }
            true
        } catch (e: Exception) {
            dest.delete()
            false
        } finally {
            conn.disconnect()
        }
    }

    /** Erases the DVR SD card. Only called after two confirmations in the UI. */
    fun format(): String {
        return try {
            AmbaSession().use { s ->
                val r = s.open()
                if (r == null || r.optInt("rval", -1) != 0) return "DVR did not accept the command – nothing was erased"
                val f = s.cmd(4, "C:")
                if (f != null && f.optInt("rval", -1) == 0) "SD card formatted ✓" else "Format refused by DVR: ${f ?: "no reply"}"
            }
        } catch (e: Exception) {
            "Format failed: ${e.message}"
        }
    }
}

/** JSON command channel used by many Wi-Fi dash cams on port 7878. */
class AmbaSession : Closeable {
    private val sock = Socket()
    private var token = 0
    private val pending = StringBuilder()

    fun open(): JSONObject? {
        sock.connect(InetSocketAddress(Dvr.IP, 7878), 3000)
        sock.soTimeout = 3000
        val r = send(JSONObject().put("msg_id", 257).put("token", 0))
        if (r != null && r.optInt("rval", -1) == 0) token = r.optInt("param", 0)
        return r
    }

    fun cmd(id: Int, param: Any? = null): JSONObject? {
        val j = JSONObject().put("msg_id", id).put("token", token)
        if (param != null) j.put("param", param)
        return send(j)
    }

    private fun send(req: JSONObject): JSONObject? {
        val id = req.getInt("msg_id")
        val out = sock.getOutputStream()
        out.write(req.toString().toByteArray())
        out.flush()
        val deadline = System.currentTimeMillis() + 6000
        while (System.currentTimeMillis() < deadline) {
            val obj = nextObject() ?: return null
            if (obj.optInt("msg_id", -1) == id) return obj
        }
        return null
    }

    private fun nextObject(): JSONObject? {
        val inp = sock.getInputStream()
        val buf = ByteArray(8192)
        while (true) {
            val ready = extract()
            if (ready != null) return ready
            val n = try { inp.read(buf) } catch (e: SocketTimeoutException) { return null }
            if (n <= 0) return null
            pending.append(String(buf, 0, n))
        }
    }

    private fun extract(): JSONObject? {
        var depth = 0
        var start = -1
        var inStr = false
        var esc = false
        for (i in pending.indices) {
            val ch = pending[i]
            if (inStr) {
                if (esc) esc = false
                else if (ch == '\\') esc = true
                else if (ch == '"') inStr = false
                continue
            }
            if (ch == '"') {
                inStr = true
            } else if (ch == '{') {
                if (depth == 0) start = i
                depth++
            } else if (ch == '}') {
                depth--
                if (depth == 0 && start >= 0) {
                    val s = pending.substring(start, i + 1)
                    pending.delete(0, i + 1)
                    return try { JSONObject(s) } catch (e: Exception) { JSONObject().put("raw", s) }
                }
            }
        }
        return null
    }

    fun listRecursive(dir: String, depth: Int, log: (String) -> Unit): List<DvrFile> {
        cmd(1283, dir)
        val resp = cmd(1282, " -D -S") ?: return emptyList()
        log("ls $dir -> rval ${resp.optInt("rval", -99)}")
        val arr = resp.optJSONArray("listing") ?: return emptyList()
        val out = mutableListOf<DvrFile>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val keys = o.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                val info = o.optString(name)
                if (name.endsWith("/")) {
                    if (depth > 0) out.addAll(listRecursive(dir + "/" + name.trimEnd('/'), depth - 1, log))
                } else {
                    val l = name.lowercase()
                    if (l.endsWith(".mp4") || l.endsWith(".mov") || l.endsWith(".ts")) {
                        val size = info.substringBefore(" ").toLongOrNull() ?: 0L
                        out.add(DvrFile(name, Dvr.httpUrlFor("$dir/$name"), size))
                    }
                }
            }
        }
        return out
    }

    override fun close() {
        try { sock.close() } catch (e: Exception) { }
    }
}

/** Live view through LibVLC – plays the DVR's H.264 RTSP stream that the default Android player rejects. */
class DvrPlayer(ctx: Context, private val layout: VLCVideoLayout) {
    private val app = ctx.applicationContext
    private var lib: LibVLC? = null
    private var mp: MediaPlayer? = null

    fun play(url: String, tcp: Boolean, onVideo: () -> Unit, onError: (String) -> Unit) {
        release()
        val opts = arrayListOf("--network-caching=350", "--no-audio", "--drop-late-frames", "--skip-frames")
        if (tcp) opts.add("--rtsp-tcp")
        val l = LibVLC(app, opts)
        lib = l
        val p = MediaPlayer(l)
        mp = p
        p.attachViews(layout, null, false, false)
        val m = Media(l, Uri.parse(url))
        m.setHWDecoderEnabled(true, false)
        m.addOption(":network-caching=350")
        if (tcp) m.addOption(":rtsp-tcp")
        p.setMedia(m)
        m.release()
        p.setEventListener(object : MediaPlayer.EventListener {
            override fun onEvent(event: MediaPlayer.Event) {
                when (event.type) {
                    MediaPlayer.Event.Vout -> if (event.voutCount > 0) onVideo()
                    MediaPlayer.Event.EncounteredError -> onError("player error")
                    MediaPlayer.Event.EndReached -> onError("stream ended")
                }
            }
        })
        p.play()
    }

    fun release() {
        val p = mp
        if (p != null) {
            try {
                p.setEventListener(null)
                p.stop()
                p.detachViews()
                p.release()
            } catch (e: Exception) {
            }
        }
        mp = null
        try { lib?.release() } catch (e: Exception) { }
        lib = null
    }
}
