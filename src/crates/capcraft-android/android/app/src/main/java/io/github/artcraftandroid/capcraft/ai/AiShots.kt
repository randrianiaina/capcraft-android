package io.github.artcraftandroid.capcraft.ai

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** The most photos one animation asks for. */
const val MOST_SHOTS = 8

/** A photo to have made: what it shows, and the words for the image generator. */
data class AiShot(val name: String, val prompt: String)

/** The photos to make, the user's own to join to the words, and the animation they are for. */
data class AiWanted(val shots: List<AiShot>, val reference: String?, val motion: AiMotion)

/**
 * Photos being made in another app, and those that came: each is the first missing one's. The user
 * sends the words and saves the pictures; nothing here drives the other app, whose terms do not
 * allow it.
 */
data class AiGathering(
    val wanted: AiWanted,
    val got: List<AiPicture?> = wanted.shots.map { null },
    /** Pictures saved on the phone before this, in seconds, are not theirs. */
    val since: Long,
    /** The phone's pictures looked at already, by id. */
    val taken: Set<Long> = emptySet(),
) {
    /** The photo to make now. */
    val now: Int? get() = got.indexOfFirst { it == null }.takeIf { it >= 0 }
    val there: Int get() = got.count { it != null }

    /** Puts a picture that came where it goes. */
    fun with(path: String, width: Int, height: Int): AiGathering {
        val at = now ?: return this
        val picture = AiPicture("${at + 1}. ${wanted.shots[at].name}", path, width, height)
        return copy(got = got.mapIndexed { i, p -> if (i == at) picture else p })
    }

    fun without(at: Int) = copy(got = got.mapIndexed { i, p -> if (i == at) null else p })

    /** The picture to join to the words of the photo to make now: the one before it, or the user's own. */
    val joined: String? get() = now?.let { at -> got.take(at).lastOrNull { it != null }?.path } ?: wanted.reference

    /** The animation of the photos there are. */
    fun motion(): AiMotion {
        val there = got.filterNotNull()
        val said = there.mapIndexed { i, p -> "\n- photo $i: ${p.name.substringAfter(". ")}" }.joinToString("")
        val brief = wanted.motion.brief
        return wanted.motion.copy(
            brief = brief.copy(words = brief.words + "\n\nThe photos are the successive moments of one scene, in order:" + said, pictures = there),
        )
    }

    /** Kept with the project: the phone may close the app while the other one is in use. */
    fun toJson(): String {
        val m = wanted.motion
        fun picture(p: AiPicture?) = p?.let { JSONObject().put("name", it.name).put("path", it.path).put("width", it.width).put("height", it.height) } ?: JSONObject.NULL
        return JSONObject()
            .put("shots", JSONArray(wanted.shots.map { JSONObject().put("name", it.name).put("prompt", it.prompt) }))
            .put("reference", wanted.reference ?: JSONObject.NULL)
            .put("brief", m.brief.words).put("width", m.brief.width).put("height", m.brief.height).put("seconds", m.brief.seconds)
            .put("replaces", JSONArray(m.replaces))
            .put("got", JSONArray(got.map(::picture)))
            .put("since", since).put("taken", JSONArray(taken.toList()))
            .toString()
    }

    companion object {
        fun of(json: String): AiGathering? = runCatching {
            val o = JSONObject(json)
            fun <T> list(key: String, read: (JSONArray, Int) -> T) = o.getJSONArray(key).let { a -> (0 until a.length()).map { read(a, it) } }
            val brief = AiBrief(o.getString("brief"), o.getInt("width"), o.getInt("height"), o.getDouble("seconds"))
            AiGathering(
                AiWanted(
                    list("shots") { a, i -> a.getJSONObject(i).let { AiShot(it.getString("name"), it.getString("prompt")) } },
                    if (o.isNull("reference")) null else o.getString("reference"),
                    AiMotion(brief, list("replaces") { a, i -> a.getString(i) }),
                ),
                list("got") { a, i -> a.optJSONObject(i)?.let { AiPicture(it.getString("name"), it.getString("path"), it.getInt("width"), it.getInt("height")) } },
                o.getLong("since"),
                list("taken") { a, i -> a.getLong(i) }.toSet(),
            )
        }.getOrNull()
    }
}

/** An app that makes pictures for nothing. */
enum class AiGenerator(val label: String, val pkg: String, val page: String) {
    GEMINI("Gemini", "com.google.android.apps.bard", "https://gemini.google.com/app"),
    CHATGPT("ChatGPT", "com.openai.chatgpt", "https://chatgpt.com/"),
}

/** Puts [words] on the clipboard. */
fun copyWords(context: Context, words: String) =
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("CapCraft", words))

/** Opens [generator] with the picture to start from and the words, which are on the clipboard too: some apps leave them out. */
fun openGenerator(context: Context, generator: AiGenerator, words: String, joined: File?) {
    copyWords(context, words)
    val share = joined?.let {
        // handed over as a copy, so that nothing else of the project is ever within reach
        val dir = File(context.cacheDir, "exports/assistant").apply { deleteRecursively(); mkdirs() }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", it.copyTo(File(dir, "photo." + it.extension.ifEmpty { "jpg" })))
        Intent(Intent.ACTION_SEND).setType("image/*").setPackage(generator.pkg)
            .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, words)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri("", uri) }
    }
    // on many phones it is the Google app that takes what is shared with Gemini
    val other = share?.takeIf { generator == AiGenerator.GEMINI }?.let { asked ->
        val any = Intent(asked).setPackage("com.google.android.googlequicksearchbox")
        val to = context.packageManager.queryIntentActivities(any, 0).firstOrNull { "gemini" in it.loadLabel(context.packageManager).toString().lowercase() }
        to?.let { Intent(any).setClassName(it.activityInfo.packageName, it.activityInfo.name) }
    }
    val ways = listOfNotNull(
        share,
        other,
        context.packageManager.getLaunchIntentForPackage(generator.pkg),
        Intent(Intent.ACTION_VIEW, Uri.parse(generator.page)),
    )
    for (way in ways) if (runCatching { context.startActivity(way.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
}

/** What to ask to see the pictures other apps save. */
fun picturesPermission(): String = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

fun seesPictures(context: Context) = ContextCompat.checkSelfPermission(context, picturesPermission()) == PackageManager.PERMISSION_GRANTED

/** Whether a picture saved in [folder] can be one that was downloaded: not from the camera, nor of the screen. */
internal fun mayBeMade(folder: String) = !folder.startsWith("DCIM/", ignoreCase = true) && !folder.contains("screenshot", ignoreCase = true)

/** The pictures other apps saved on the phone since [since] seconds, oldest first, those of [taken] aside. */
fun newPictures(context: Context, since: Long, taken: Set<Long>): List<Pair<Long, Uri>> = runCatching {
    val all = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val columns = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.RELATIVE_PATH)
    // one still being written is pending, and not listed until it is whole
    context.contentResolver.query(
        all, columns, "${MediaStore.Images.Media.DATE_ADDED} >= ? AND ${MediaStore.Images.Media.IS_PENDING} = 0", arrayOf(since.toString()),
        "${MediaStore.Images.Media.DATE_ADDED}, ${MediaStore.Images.Media._ID}",
    )?.use { c ->
        buildList {
            while (c.moveToNext()) {
                val id = c.getLong(0)
                if (id !in taken && mayBeMade(c.getString(1).orEmpty())) add(id to ContentUris.withAppendedId(all, id))
            }
        }
    }.orEmpty()
}.getOrDefault(emptyList())

/** Whether two files hold the same bytes. */
fun sameFile(a: File, b: File): Boolean = a.length() == b.length() && runCatching { a.readBytes().contentEquals(b.readBytes()) }.getOrDefault(false)

/** The size of the picture in [file], or null when it does not open. */
fun pictureSize(file: File): Pair<Int, Int>? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, o)
    return if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
}
