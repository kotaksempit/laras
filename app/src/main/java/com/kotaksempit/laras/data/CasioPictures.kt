package com.kotaksempit.laras.data

import com.kotaksempit.laras.protocol.WatchModel
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Where casio.com has the picture of a watch: [name] is on its tag, [look] says which color that is. The app has no pictures itself. */
class CasioPicture(val name: String, val look: String, val address: String)

fun casioPictures(model: WatchModel): List<CasioPicture> = when (model) {
    WatchModel.GBX_100 -> listOf(
        gbx("GBX-100NS-1", "black, dark gray steel", older = true),
        gbx("GBX-100-1", "black, silver steel", older = true),
        gbx("GBX-100-8", "light gray, silver steel"),
        gbx("GBX-100-2A", "light blue, silver steel"),
        gbx("GBX-100S-1", "clear, black band"),
        gbx("GBX-100S-2", "clear, violet band"),
        gbx("GBX-100-7", "black, white band", "my/en", older = true),
        gbx("GBX-100-2", "teal, silver steel", "my/en", older = true),
        gbx("GBX-100NS-4", "black, rose gold steel", "my/en", older = true),
        gbx("GBX-100KI-1", "black, silver pattern", "my/en"),
        gbx("GBX-100TT-8", "dark gray, light gray band", "my/en"),
        gbx("GBX-100TT-2", "navy and green, sand band", "my/en"),
        gbx("GBX-100SFJ-1", "black, white ring", "jp/ja"),
    )
    WatchModel.MTG_B4000 -> listOf(
        mtg("MTG-B4000B-1A", "dark gray, black band, red hand"),
        mtg("MTG-B4000B-1A2", "blue gray, black band"),
        mtg("MTG-B4000-1A", "silver, black band, blue hand"),
        mtg("MTG-B4000D-1A", "silver, metal band"),
        mtg("MTG-B4000BD-1A", "dark gray, metal band"),
    )
}

/** [older] watches have their files under other names. */
private fun gbx(name: String, look: String, site: String = "intl/en", older: Boolean = false) =
    CasioPicture(name, look, watches(site) + if (older) "G/GB/GBX/$name/assets/${name}_Seq1.png" else "G/GB/GBX/${name.lowercase()}/assets/$name.png")

private fun mtg(name: String, look: String) = CasioPicture(name, look, watches("intl/en") + "M/MT/MTG/${name.lowercase()}/assets/$name.png")

private fun watches(site: String) = "https://www.casio.com/content/dam/casio/product-info/locales/$site/timepiece/product/watch/"

/** The site has each picture in several sizes; whichever [address] is of, this is 1200 wide. */
fun largePicture(address: String): String = sized(address, "main-visual-sp")

/** The same 408 wide, to look through them. */
fun smallPicture(address: String): String = sized(address, "main-visual-pc")

private fun sized(address: String, size: String) = address.substringBefore(".transform/") + ".transform/$size/image.png"

private const val WAIT_MS = 15_000

/** What is at [url], or null if it is not there or has more than [most] bytes. */
@Throws(IOException::class)
fun download(url: URL, most: Int): ByteArray? {
    val connection = url.openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = WAIT_MS
        connection.readTimeout = WAIT_MS
        connection.setRequestProperty("Accept", "image/png")
        connection.setRequestProperty("User-Agent", "Android") // or it would name the phone
        if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
        return connection.inputStream.use { it.readNBytes(most + 1) }.takeIf { it.size <= most }
    } finally {
        connection.disconnect()
    }
}
