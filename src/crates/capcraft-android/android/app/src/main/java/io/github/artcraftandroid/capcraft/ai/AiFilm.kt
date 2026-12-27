package io.github.artcraftandroid.capcraft.ai

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Films an animation's script on the phone, free of charge: a WebView nobody sees draws it frame by
 * frame, and each frame goes into an MP4. The page can reach nothing: every address it asks for is
 * answered here, with the film's own files or with nothing.
 */
class AiFilm(private val context: Context) {
    /** Films [code] into [target]; [step] hears the share done, from 0 to 1, on another thread. */
    suspend fun film(brief: AiBrief, code: String, target: File, step: (Float) -> Unit) = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        val whole = pickEncoder(brief.width, brief.height)
        val frames = maxOf(1, Math.round(brief.seconds * MOTION_FPS).toInt())
        val movie = Movie(target, whole, frames, step)
        var good = false
        try {
            withContext(Dispatchers.Main) { page(brief.copy(width = whole.width, height = whole.height), code, movie) }
            good = true
        } finally {
            movie.close()
            if (!good) listOf(target, musicOf(target), linesOf(target)).forEach { it.delete() }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private suspend fun page(brief: AiBrief, code: String, movie: Movie) = coroutineScope {
        val version = runCatching { WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')?.toInt() }.getOrNull()
        if (version != null && version < OLDEST) throw AiHalt(AiHalt.Reason.WEBVIEW, "WebView $version")
        val web = runCatching { WebView(context) }.getOrElse { throw AiHalt(AiHalt.Reason.WEBVIEW) }
        val end = CompletableDeferred<Unit>()
        val phone = Phone(movie, end, movie.target)
        val watch = launch {
            while (true) {
                delay(1000)
                if (SystemClock.elapsedRealtime() - phone.heard > STUCK) {
                    // it may be in a loop that never ends, which only ending its process stops
                    runCatching { web.webViewRenderProcess?.terminate() }
                    end.completeExceptionally(AiHalt(AiHalt.Reason.SCRIPT, "a frame takes too long to draw: draw less"))
                }
            }
        }
        try {
            web.settings.apply {
                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                setGeolocationEnabled(false)
                cacheMode = WebSettings.LOAD_NO_CACHE
            }
            web.addJavascriptInterface(phone, "phone")
            web.webViewClient = Stage(context, brief, code) { why ->
                end.completeExceptionally(AiHalt(AiHalt.Reason.PHONE, why))
            }
            web.loadUrl(HOME)
            end.await()
        } finally {
            watch.cancel()
            phone.stop()
            web.stopLoading()
            web.destroy()
        }
    }

    /** What the page tells the app, on a thread of the WebView's own. */
    private class Phone(private val movie: Movie, private val end: CompletableDeferred<Unit>, private val target: File) {
        @Volatile var heard = SystemClock.elapsedRealtime()
            private set
        @Volatile private var stopped = false

        fun stop() { stopped = true }

        /** Takes a frame, a data: address; false to stop there. */
        @JavascriptInterface
        fun frame(data: String): Boolean {
            if (stopped || !end.isActive) return false
            heard = SystemClock.elapsedRealtime()
            return runCatching { movie.add(Base64.decode(data.substring(data.indexOf(',') + 1), Base64.DEFAULT)) }
                .onFailure { end.completeExceptionally(halt(it)) }.isSuccess
                .also { heard = SystemClock.elapsedRealtime() }
        }

        /** A piece of the sound, a WAV file in base64; one that cannot be kept leaves the film silent. */
        @JavascriptInterface
        fun sound(piece: String, first: Boolean) {
            if (stopped || !end.isActive) return
            heard = SystemClock.elapsedRealtime()
            runCatching { java.io.FileOutputStream(musicOf(target), !first).use { it.write(Base64.decode(piece, Base64.DEFAULT)) } }.onFailure { musicOf(target).delete() }
        }

        @JavascriptInterface
        fun voice(lines: String) {
            if (!stopped && end.isActive) runCatching { linesOf(target).writeText(lines.take(20_000)) }
        }

        @JavascriptInterface
        fun done() {
            if (stopped || !end.isActive) return
            runCatching { movie.finish() }.fold({ end.complete(Unit) }, { end.completeExceptionally(halt(it)) })
        }

        @JavascriptInterface
        fun failed(why: String) {
            end.completeExceptionally(
                if (why.startsWith("PHOTO ")) AiHalt(AiHalt.Reason.PICTURE, why.removePrefix("PHOTO ").trim()) else AiHalt(AiHalt.Reason.SCRIPT, why.take(800)),
            )
        }

        private fun halt(e: Throwable) = e as? AiHalt ?: AiHalt(AiHalt.Reason.PHONE, e.message ?: e.javaClass.simpleName)
    }

    /** Answers everything the page asks for. */
    private class Stage(private val context: Context, brief: AiBrief, private val code: String, private val gone: (String) -> Unit) : WebViewClient() {
        private val photos = brief.pictures
        private val start = startScript(brief)

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val at = request.url.toString().substringBefore('#')
            val asked = if (at.startsWith(HOME)) at.removePrefix(HOME) else null
            val js = "text/javascript"
            return when {
                asked == "" -> answer("text/html", PAGE.toByteArray())
                asked == "kit.js" || asked == "sound.js" || asked == "run.js" -> answer(js, context.assets.open("motion/$asked").use { it.readBytes() })
                asked == "start.js" -> answer(js, start.toByteArray())
                asked == "scene.js" -> answer(js, code.toByteArray())
                asked == "go.js" -> answer(js, "shoot(FILM);".toByteArray())
                asked != null && asked.startsWith("photo/") ->
                    photos.getOrNull(asked.removePrefix("photo/").toIntOrNull() ?: -1)
                        ?.let { p -> runCatching { photo(File(p.path)) }.getOrNull() }
                        ?.let { (kind, bytes) -> answer(kind, bytes) } ?: nothing()
                else -> nothing()
            }
        }

        /** The page stays where it is. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

        /** Out of memory, most often; unanswered, the whole app would close with it. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            gone("WebView")
            return true
        }

        private fun answer(kind: String, bytes: ByteArray) =
            WebResourceResponse(kind, if (kind.startsWith("text/")) "utf-8" else null, 200, "OK", HEADERS, ByteArrayInputStream(bytes))

        private fun nothing() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", HEADERS, ByteArrayInputStream(ByteArray(0)))
    }

    /** The MP4 being made. */
    private class Movie(val target: File, private val whole: Encoding, private val frames: Int, private val step: (Float) -> Unit) {
        private val codec = MediaCodec.createByCodecName(whole.codec)
        private val muxer: MediaMuxer
        private val info = MediaCodec.BufferInfo()
        private val pixels = IntArray(whole.width * whole.height)
        private var held: Bitmap? = null
        private var track = -1
        private var count = 0
        private var closed = false

        init {
            try {
                codec.configure(whole.format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()
                muxer = MediaMuxer(target.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            } catch (e: Exception) {
                codec.release()
                throw AiHalt(AiHalt.Reason.PHONE, e.message.orEmpty())
            }
        }

        @Synchronized
        fun add(jpeg: ByteArray) {
            check(!closed) { "stopped" }
            val options = BitmapFactory.Options().apply { inMutable = true; inBitmap = held }
            val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) ?: error("a frame does not open")
            held = bitmap
            check(bitmap.width == whole.width && bitmap.height == whole.height) { "a frame of another size" }
            bitmap.getPixels(pixels, 0, whole.width, 0, 0, whole.width, whole.height)
            val at = input()
            val image = codec.getInputImage(at) ?: error("no picture to fill")
            val (y, u, v) = image.planes
            toYuv(
                pixels, whole.width, whole.height,
                Plane(y.buffer, y.rowStride, y.pixelStride), Plane(u.buffer, u.rowStride, u.pixelStride), Plane(v.buffer, v.rowStride, v.pixelStride),
            )
            codec.queueInputBuffer(at, 0, whole.width * whole.height * 3 / 2, count * 1_000_000L / MOTION_FPS, 0)
            drain(false)
            count++
            step(count.toFloat() / frames)
        }

        @Synchronized
        fun finish() {
            check(!closed) { "stopped" }
            check(count == frames) { "$count frames of $frames" }
            codec.queueInputBuffer(input(), 0, 0, count * 1_000_000L / MOTION_FPS, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
            check(track >= 0) { "nothing was encoded" }
            muxer.stop()
        }

        @Synchronized
        fun close() {
            if (closed) return
            closed = true
            runCatching { codec.stop() }
            codec.release()
            runCatching { muxer.release() }
            held = null
        }

        /** A buffer to put a frame in, what is encoded taken out until there is one. */
        private fun input(): Int {
            repeat(1000) {
                val at = codec.dequeueInputBuffer(10_000)
                if (at >= 0) return at
                drain(false)
            }
            error("the encoder does not answer")
        }

        /** Writes what is encoded; to the [end], once there is nothing more to come. */
        private fun drain(end: Boolean) {
            var idle = 0
            while (true) {
                val at = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                when {
                    at == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(track < 0) { "the format changed" }
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                    }
                    at >= 0 -> {
                        idle = 0
                        val header = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!header && info.size > 0) {
                            check(track >= 0) { "no format" }
                            muxer.writeSampleData(track, codec.getOutputBuffer(at)!!, info)
                        }
                        codec.releaseOutputBuffer(at, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                    at == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!end) return
                        check(++idle < 1000) { "the encoder does not end" }
                    }
                }
            }
        }
    }

    /** An encoder of the phone, the size it takes and how it is set. */
    private class Encoding(val codec: String, val width: Int, val height: Int, val format: MediaFormat)

    companion object {
        /** The first WebView with everything the kit draws with. */
        private const val OLDEST = 99
        /** How long one frame may take, the first with the photos included. */
        private const val STUCK = 60_000L
        /** An address that exists nowhere: every request to it is answered by [Stage]. */
        private const val HOME = "https://film.invalid/"
        private const val PAGE = "<!doctype html><meta charset=utf-8><title>film</title><script src=kit.js></script><script src=sound.js></script><script src=run.js></script>" +
            "<script src=start.js></script><script src=scene.js></script><script src=go.js></script>"
        private val HEADERS = mapOf(
            "Content-Security-Policy" to "default-src 'none'; script-src 'self'; img-src 'self'; form-action 'none'; base-uri 'none'",
            "Cache-Control" to "no-store",
        )

        /** The first encoder that takes the frame, or a smaller one of the same shape. */
        private fun pickEncoder(width: Int, height: Int): Encoding {
            val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder && MediaFormat.MIMETYPE_VIDEO_AVC in it.supportedTypes }
            for (shorter in listOf(1080, 720, 480)) {
                val (w, h) = motionSize(width, height, shorter)
                for (codec in all) {
                    val can = codec.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    val video = can.videoCapabilities ?: continue
                    if (MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible !in can.colorFormats || !video.isSizeSupported(w, h)) continue
                    // 12 Mbit/s in Full HD: flat colours and sharp letters show what a low rate spoils
                    val rate = video.bitrateRange.clamp((w.toLong() * h * 12_000_000 / (1080 * 1920)).toInt().coerceAtLeast(3_000_000))
                    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                        setInteger(MediaFormat.KEY_BIT_RATE, rate)
                        setInteger(MediaFormat.KEY_FRAME_RATE, MOTION_FPS)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                        setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                        setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                    }
                    return Encoding(codec.name, w, h, format)
                }
            }
            throw AiHalt(AiHalt.Reason.PHONE, "H.264")
        }

        /** The longest side of a photo handed to the page: a zoom on a Full HD frame stays sharp, and memory lasts. */
        private const val PHOTO = 2200

        /** A photo as the page can open it, whatever the phone took it in: upright, and no larger than needed. */
        private fun photo(file: File): Pair<String, ByteArray> {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > PHOTO) {
                    fun side(s: Int) = (s.toLong() * PHOTO / longest).toInt().coerceAtLeast(1)
                    decoder.setTargetSize(side(info.size.width), side(info.size.height))
                }
            }
            val out = ByteArrayOutputStream()
            val clear = bitmap.hasAlpha()
            bitmap.compress(if (clear) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 94, out)
            bitmap.recycle()
            return (if (clear) "image/png" else "image/jpeg") to out.toByteArray()
        }
    }
}

/** The script that ties the page to the app: `film` for motion/run.js. */
internal fun startScript(brief: AiBrief): String {
    val photos = JSONArray(brief.pictures.mapIndexed { i, p -> JSONObject().put("src", "photo/$i").put("name", p.name) })
    val job = JSONObject().put("width", brief.width).put("height", brief.height).put("fps", MOTION_FPS).put("seconds", brief.seconds)
        .put("clear", false).put("pictures", photos)
    return """'use strict';
for (const way of ['RTCPeerConnection', 'webkitRTCPeerConnection', 'WebTransport']) delete window[way];
const FILM = {
  job: $job,
  async frame(n, canvas) {
    // a breath between two frames, for the page to be stopped in
    await new Promise(on => { const c = new MessageChannel(); c.port1.onmessage = on; c.port2.postMessage(0); });
    if (!phone.frame(canvas.toDataURL('image/jpeg', 0.95))) throw new Error('stopped');
  },
  async sound(wav) {
    const size = 393216; // a multiple of three, for each piece to stand by itself
    for (let at = 0; at < wav.length; at += size) {
      const piece = wav.subarray(at, at + size);
      let text = '';
      for (let i = 0; i < piece.length; i += 8192) text += String.fromCharCode.apply(null, piece.subarray(i, i + 8192));
      phone.sound(btoa(text), at === 0);
      await new Promise(on => setTimeout(on, 0));
    }
  },
  async voice(lines) { phone.voice(lines); },
  done() { phone.done(); },
  failed(why) { phone.failed(why); },
};
// a script that does not even parse is told here, before anything runs
addEventListener('error', e => { if (e.message) FILM.failed(e.message + ' (line ' + e.lineno + ')'); });
"""
}

/** One plane of a picture, as the encoder lays it out. */
class Plane(val bytes: ByteBuffer, val row: Int, val pixel: Int)

/** Writes ARGB [pixels] into [y], [u] and [v]: BT.709, video range, one colour for each square of four pixels. */
fun toYuv(pixels: IntArray, width: Int, height: Int, y: Plane, u: Plane, v: Plane) {
    for (row in 0 until height) {
        var at = row * width
        var to = row * y.row
        for (column in 0 until width) {
            val p = pixels[at++]
            val r = p shr 16 and 255
            val g = p shr 8 and 255
            val b = p and 255
            y.bytes.put(to, (16 + (11966 * r + 40254 * g + 4064 * b + 32768 shr 16)).toByte())
            to += y.pixel
        }
    }
    for (row in 0 until height / 2) {
        var at = row * 2 * width
        var toU = row * u.row
        var toV = row * v.row
        for (column in 0 until width / 2) {
            val a = pixels[at]
            val b = pixels[at + 1]
            val c = pixels[at + width]
            val d = pixels[at + width + 1]
            at += 2
            val red = (a shr 16 and 255) + (b shr 16 and 255) + (c shr 16 and 255) + (d shr 16 and 255)
            val green = (a shr 8 and 255) + (b shr 8 and 255) + (c shr 8 and 255) + (d shr 8 and 255)
            val blue = (a and 255) + (b and 255) + (c and 255) + (d and 255)
            u.bytes.put(toU, (128 + (-6596 * red - 22189 * green + 28784 * blue + 131072 shr 18)).toByte())
            v.bytes.put(toV, (128 + (28784 * red - 26145 * green - 2639 * blue + 131072 shr 18)).toByte())
            toU += u.pixel
            toV += v.pixel
        }
    }
}
