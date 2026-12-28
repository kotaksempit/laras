package com.kotaksempit.laras.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.File
import java.io.IOException
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Where the watch is in its picture. */
data class Cut(val left: Int, val top: Int, val width: Int, val height: Int)

private const val VISIBLE = 16 // alpha from which a pixel belongs to the watch
private const val LEAST_CLEAR = 0.05 // of the pixels, or the background is not transparent

/** The watch without the empty edges; null if nothing is around it, or nothing there. [pixels] row by row, as ARGB. */
fun watchCut(pixels: IntArray, width: Int): Cut? {
    var left = width
    var right = -1
    var top = -1
    var bottom = -1
    var clear = 0
    pixels.forEachIndexed { i, p ->
        if (p ushr 24 < VISIBLE) {
            clear++
        } else {
            val x = i % width
            if (x < left) left = x
            if (x > right) right = x
            if (top < 0) top = i / width
            bottom = i / width
        }
    }
    if (right < 0 || clear < pixels.size * LEAST_CLEAR) return null
    return Cut(left, top, right - left + 1, bottom - top + 1)
}

/** Whether a file that starts with [head] is a PNG, WebP or AVIF; casio.com sends the last one under the name of the first. */
fun isCutOutType(head: ByteArray): Boolean {
    val text = start(head)
    return text.startsWith("\u0089PNG\r\n\u001a\n") || text.startsWith("RIFF") && text.startsWith("WEBP", 8) || isAvif(head)
}

fun isAvif(head: ByteArray): Boolean = start(head).let { it.startsWith("ftyp", 4) && "avif" in it }

private fun start(head: ByteArray) = String(head, 0, minOf(head.size, 64), Charsets.ISO_8859_1)

/** [FlatAvif]: Android 15 drops the transparency of an AVIF and 17 keeps it, so the picture itself may be fine. */
enum class PictureResult { Getting, Saved, WrongType, NotTransparent, FlatAvif, Unreadable, NotThere, NoConnection }

/** Chosen: the owner's own picture, or none if there is none. */
const val OWN = "own"

/** Where [chosen] is among [pictures], after which the own one comes. */
fun placeOf(chosen: String?, pictures: List<CasioPicture>): Int =
    if (chosen == OWN) pictures.size else pictures.indexOfFirst { it.name == chosen }.coerceAtLeast(0)

private const val SMALL = "small"

/**
 * For each watch the owner's own picture and the chosen one from casio.com, in [dir], and which of them is used.
 * What has been fetched is kept in [cache]: small ones to look through and large ones of those chosen once.
 */
class WatchPictures(private val dir: File, private val cache: File, private val get: (address: String, File) -> PictureResult = ::getPicture) {
    private val _changes = MutableStateFlow(0)

    /** Goes up when another picture is used. */
    val changes: StateFlow<Int> = _changes

    private fun choice(id: WatchId) = File(dir, "${id.key}.choice")
    private fun ownFile(id: WatchId) = File(dir, "${id.key}.webp")
    private fun casioFile(id: WatchId) = File(dir, "${id.key}.casio.webp")

    fun own(id: WatchId): File? = ownFile(id).takeIf { it.exists() }

    /** The name and, while the large one is not there yet, [SMALL]. */
    private fun choiceLines(id: WatchId) = choice(id).takeIf { it.exists() }?.readLines().orEmpty()

    /** The name of a [CasioPicture] or [OWN]; null before the first choice. */
    fun chosen(id: WatchId): String? = choiceLines(id).firstOrNull() ?: own(id)?.let { OWN }

    /** What the main page shows. */
    fun shown(id: WatchId): File? = when (chosen(id)) {
        null -> null
        OWN -> own(id)
        else -> casioFile(id).takeIf { it.exists() }
    }

    /** Uses the own picture, a new one if there is something to [write]. */
    fun useOwn(id: WatchId, write: ((File) -> Unit)? = null) = use(id, OWN, ownFile(id), write)

    fun useCasio(id: WatchId, name: String, small: Boolean = false, write: (File) -> Unit) =
        use(id, if (small) "$name\n$SMALL" else name, casioFile(id), write)

    @Synchronized
    private fun use(id: WatchId, line: String, file: File, write: ((File) -> Unit)?) {
        dir.mkdirs()
        if (write != null) {
            val new = File(dir, "new")
            write(new)
            check(new.renameTo(file))
        }
        choice(id).writeText(line)
        _changes.value++
    }

    /** Takes away the own picture, so that there is none until another is chosen. */
    fun remove(id: WatchId) {
        ownFile(id).delete()
        useOwn(id)
    }

    /** Keeps a copy of what is at [uri] as the own picture, cut to the watch. What was there stays if this does not work out. */
    fun take(context: Context, uri: Uri, id: WatchId): PictureResult = runCatching {
        context.contentResolver.openInputStream(uri)?.use { it.readNBytes(MOST_BYTES + 1) }?.let { bytes ->
            saved(bytes) { picture -> useOwn(id) { save(picture, it) } }
        }
    }.getOrNull() ?: PictureResult.Unreadable

    /**
     * Uses [picture] from casio.com while it is [wanted]: the small one until the large one is here.
     * Only [say]s something if there was neither.
     */
    fun pick(picture: CasioPicture, id: WatchId, wanted: () -> Boolean, say: (PictureResult?) -> Unit) {
        val lines = choiceLines(id)
        val before = lines.firstOrNull() == picture.name
        if (before && SMALL !in lines) return
        val large = cached(picture, large = true)
        if (!before && !large.exists()) {
            val small = cached(picture, large = false)
            val first = !small.exists()
            if (first) say(PictureResult.Getting)
            val result = fetch(picture, large = false)
            if (!wanted()) return
            if (result != PictureResult.Saved) return say(result)
            useCasio(id, picture.name, small = true) { small.copyTo(it, overwrite = true) }
            if (first) say(null)
        }
        if (fetch(picture, large = true) == PictureResult.Saved && wanted()) useCasio(id, picture.name) { large.copyTo(it, overwrite = true) }
    }

    private val loading = ConcurrentHashMap<File, Any>()

    private fun cached(picture: CasioPicture, large: Boolean) = File(cache, picture.name + if (large) ".large.webp" else ".webp")

    /** Puts [picture] in the cache if it is not there. Who asks for one that is on its way waits for it. */
    private fun fetch(picture: CasioPicture, large: Boolean): PictureResult {
        val file = cached(picture, large)
        return synchronized(loading.getOrPut(file) { Any() }) {
            if (file.exists()) return PictureResult.Saved
            cache.mkdirs()
            val new = File(cache, file.name + ".new")
            val result = get(if (large) largePicture(picture.address) else smallPicture(picture.address), new)
            if (result == PictureResult.Saved && !new.renameTo(file)) PictureResult.Unreadable else result
        }
    }

    /** A small one of [picture], from casio.com the first time. */
    fun preview(picture: CasioPicture): File? = cached(picture, large = false).takeIf { fetch(picture, large = false) == PictureResult.Saved }

    /** The shape of the watch in the small one of [picture]. */
    fun outline(picture: CasioPicture): Outline? = preview(picture)?.let(::read)?.run {
        val pixels = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
        Outline(smoothed(edge(pixels, width), 4).map { (x, y) -> x / width to y / height }, width / height.toFloat())
    }

    fun read(file: File): Bitmap? = BitmapFactory.decodeFile(file.path)
}

/** Chooses pictures, one at a time for each watch. Goes on when the page is left. */
class PictureFetches(private val scope: CoroutineScope, private val pictures: WatchPictures) {
    private val fetching = mutableMapOf<WatchId, Pair<String, Job>>()
    private val _news = MutableStateFlow<Map<WatchId, PictureResult>>(emptyMap())

    /** How it goes with the picture chosen last; nothing when there is nothing to say. */
    val news: StateFlow<Map<WatchId, PictureResult>> = _news

    /** [said] has been shown long enough. */
    fun seen(id: WatchId, said: PictureResult) = _news.update { if (it[id] == said) it - id else it }

    private fun say(id: WatchId, result: PictureResult?) = _news.update { if (result == null) it - id else it + (id to result) }

    /** A watch for which nothing was chosen yet gets the first picture. */
    @Synchronized
    fun chooseFirst(id: WatchId) {
        if (pictures.chosen(id) == null && fetching[id]?.second?.isActive != true) choose(id, casioPictures(id.model).first())
    }

    /** The main page shows [picture] of casio.com from now on, or the owner's own. */
    @Synchronized
    fun choose(id: WatchId, picture: CasioPicture?) {
        val name = picture?.name ?: OWN
        if (fetching[id]?.let { (what, job) -> what == name && job.isActive } == true) return
        fetching.remove(id)?.second?.cancel()
        say(id, null)
        if (picture == null) {
            if (pictures.chosen(id) != OWN) pictures.useOwn(id)
            return
        }
        fetching[id] = name to scope.launch { pictures.pick(picture, id, { isActive }) { if (isActive) say(id, it) } }
    }
}

private const val MOST_BYTES = 30_000_000
private const val MOST_SIDE = 2000

/** The watch in the picture at [address], in [file]. */
private fun getPicture(address: String, file: File): PictureResult = try {
    download(URL(address), MOST_BYTES)?.let { bytes -> saved(bytes) { save(it, file) } } ?: PictureResult.NotThere
} catch (_: IOException) {
    PictureResult.NoConnection
}

private fun save(picture: Bitmap, file: File) = file.outputStream().use { check(picture.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, it)) }

/** Hands the watch in the picture to [keep]. */
private fun saved(bytes: ByteArray, keep: (Bitmap) -> Unit): PictureResult = runCatching {
    if (!isCutOutType(bytes)) return PictureResult.WrongType
    if (bytes.size > MOST_BYTES) return PictureResult.Unreadable
    val whole = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE // so that its pixels can be read
        decoder.setTargetSampleSize((maxOf(info.size.width, info.size.height) + MOST_SIDE - 1) / MOST_SIDE)
    }
    val pixels = IntArray(whole.width * whole.height)
    whole.getPixels(pixels, 0, whole.width, 0, 0, whole.width, whole.height)
    val cut = watchCut(pixels, whole.width) ?: return if (isAvif(bytes) && !whole.hasAlpha()) PictureResult.FlatAvif else PictureResult.NotTransparent
    keep(Bitmap.createBitmap(whole, cut.left, cut.top, cut.width, cut.height))
    PictureResult.Saved
}.getOrDefault(PictureResult.Unreadable)
