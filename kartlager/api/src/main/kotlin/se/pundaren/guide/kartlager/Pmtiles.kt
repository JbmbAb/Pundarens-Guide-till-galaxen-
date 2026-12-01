package se.pundaren.guide.kartlager

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * PMTiles version 3 (https://github.com/protomaps/PMTiles/blob/main/spec/v3/spec.md), så mycket
 * som behövs för rasterrutor: skrivare för nedladdade områden och en läsare för kontroll och tester.
 * Kataloger komprimeras med gzip, rutorna lagras som de kom (PNG eller JPEG). Lika rutor (t.ex. tomma
 * genomskinliga överlägg) lagras en gång.
 */
object Pmtiles {
    const val HEADER = 127
    const val ROTMAX = 16384

    /** Rutans id längs Hilbertkurvan, enligt specifikationen. */
    fun tileId(z: Int, x: Int, y: Int): Long {
        require(z in 0..26) { "zoom $z" }
        val n = 1L shl z
        require(x in 0 until n && y in 0 until n) { "ruta $z/$x/$y" }
        var acc = ((1L shl (2 * z)) - 1) / 3
        var tx = x.toLong(); var ty = y.toLong()
        var s = n / 2
        while (s > 0) {
            val rx = if (tx and s > 0) 1L else 0L
            val ry = if (ty and s > 0) 1L else 0L
            acc += s * s * ((3 * rx) xor ry)
            if (ry == 0L) {
                if (rx == 1L) { tx = n - 1 - tx; ty = n - 1 - ty }
                val t = tx; tx = ty; ty = t
            }
            s /= 2
        }
        return acc
    }

    data class Post(val tileId: Long, val offset: Long, val length: Int, val runLength: Int)

    internal fun skrivVarint(out: ByteArrayOutputStream, v0: Long) {
        var v = v0
        while (v >= 0x80) { out.write(((v and 0x7f) or 0x80).toInt()); v = v ushr 7 }
        out.write(v.toInt())
    }

    internal fun kodaKatalog(poster: List<Post>): ByteArray {
        val raw = ByteArrayOutputStream()
        skrivVarint(raw, poster.size.toLong())
        var sist = 0L
        for (p in poster) { skrivVarint(raw, p.tileId - sist); sist = p.tileId }
        for (p in poster) skrivVarint(raw, p.runLength.toLong())
        for (p in poster) skrivVarint(raw, p.length.toLong())
        for ((i, p) in poster.withIndex()) {
            if (i > 0 && p.offset == poster[i - 1].offset + poster[i - 1].length) skrivVarint(raw, 0) else skrivVarint(raw, p.offset + 1)
        }
        return gzip(raw.toByteArray())
    }

    internal fun avkodaKatalog(data: ByteArray): List<Post> {
        val b = ByteArrayInputStream(gunzip(data))
        fun las(): Long {
            var v = 0L; var shift = 0
            while (true) {
                val c = b.read(); require(c >= 0) { "katalogen tar slut" }
                v = v or ((c and 0x7f).toLong() shl shift)
                if (c and 0x80 == 0) return v
                shift += 7
            }
        }
        val n = las().toInt()
        val ids = LongArray(n); var sist = 0L
        for (i in 0 until n) { sist += las(); ids[i] = sist }
        val run = IntArray(n) { las().toInt() }
        val len = IntArray(n) { las().toInt() }
        val off = LongArray(n)
        for (i in 0 until n) {
            val v = las()
            off[i] = if (v == 0L && i > 0) off[i - 1] + len[i - 1] else v - 1
        }
        return (0 until n).map { Post(ids[it], off[it], len[it], run[it]) }
    }

    fun gzip(b: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()
    fun gunzip(b: ByteArray): ByteArray = GZIPInputStream(ByteArrayInputStream(b)).use { it.readBytes() }
}

/**
 * Skriver en PMTiles-fil. Rutorna kan komma i vilken ordning som helst; de läggs först i en
 * tillfällig fil och sorteras efter id när [avsluta] bygger katalogen.
 */
class PmtilesSkrivare(private val ut: File, private val bildtyp: Bildtyp) : AutoCloseable {
    // Egna temporärfiler per skrivare: två nedladdningar till samma mål skriver aldrig i samma fil.
    private val tmp = File.createTempFile(ut.name + ".", ".rutor.tmp", ut.parentFile)
    private val data = try {
        RandomAccessFile(tmp, "rw").apply { setLength(0) }
    } catch (e: Exception) {
        tmp.delete(); throw e
    }
    private var delvis: File? = null
    private val poster = HashMap<Long, Pair<Long, Int>>()
    private val sedda = HashMap<String, Pair<Long, Int>>()
    private var langd = 0L
    private var minZ = Int.MAX_VALUE
    private var maxZ = Int.MIN_VALUE
    var antalRutor = 0; private set

    fun lagg(ruta: Ruta, bild: ByteArray) {
        val id = Pmtiles.tileId(ruta.z, ruta.x, ruta.y)
        val hash = MessageDigest.getInstance("SHA-256").digest(bild).joinToString("") { "%02x".format(it) }
        val plats = sedda[hash] ?: run {
            data.seek(langd); data.write(bild)
            val p = langd to bild.size
            langd += bild.size
            sedda[hash] = p
            p
        }
        if (poster.put(id, plats) == null) antalRutor++
        minZ = minOf(minZ, ruta.z); maxZ = maxOf(maxZ, ruta.z)
    }

    /** Skriver den färdiga filen. [metadata] är JSON (namn, upphov, licens …). */
    fun avsluta(omrade: Omrade, metadata: String) {
        require(poster.isNotEmpty()) { "inga rutor att skriva" }
        val sorterade = poster.entries.sortedBy { it.key }
        val slagna = ArrayList<Pmtiles.Post>()
        for ((id, plats) in sorterade) {
            val sist = slagna.lastOrNull()
            if (sist != null && sist.tileId + sist.runLength == id && sist.offset == plats.first && sist.length == plats.second) {
                slagna[slagna.size - 1] = sist.copy(runLength = sist.runLength + 1)
            } else slagna += Pmtiles.Post(id, plats.first, plats.second, 1)
        }
        var rot = Pmtiles.kodaKatalog(slagna)
        var blad = ByteArray(0)
        var bladStorlek = 4096
        while (Pmtiles.HEADER + rot.size > Pmtiles.ROTMAX) {
            val bladOut = ByteArrayOutputStream()
            val rotPoster = ArrayList<Pmtiles.Post>()
            for (del in slagna.chunked(bladStorlek)) {
                val k = Pmtiles.kodaKatalog(del)
                rotPoster += Pmtiles.Post(del.first().tileId, bladOut.size().toLong(), k.size, 0)
                bladOut.write(k)
            }
            rot = Pmtiles.kodaKatalog(rotPoster)
            blad = bladOut.toByteArray()
            bladStorlek *= 2
        }
        val meta = Pmtiles.gzip(metadata.encodeToByteArray())
        val rotOff = Pmtiles.HEADER.toLong()
        val metaOff = rotOff + rot.size
        val bladOff = metaOff + meta.size
        val dataOff = bladOff + blad.size
        val h = ByteBuffer.allocate(Pmtiles.HEADER).order(ByteOrder.LITTLE_ENDIAN)
        h.put("PMTiles".encodeToByteArray()); h.put(3)
        h.putLong(rotOff); h.putLong(rot.size.toLong())
        h.putLong(metaOff); h.putLong(meta.size.toLong())
        h.putLong(bladOff); h.putLong(blad.size.toLong())
        h.putLong(dataOff); h.putLong(langd)
        h.putLong(antalRutor.toLong()); h.putLong(slagna.size.toLong()); h.putLong(sedda.size.toLong())
        h.put(0) // inte klustrad: lika rutor pekar bakåt
        h.put(2) // kataloger: gzip
        h.put(1) // rutor: okomprimerade (PNG/JPEG)
        h.put(bildtyp.pmtilesTyp.toByte())
        h.put(minZ.toByte()); h.put(maxZ.toByte())
        h.putInt(e7(omrade.vast)); h.putInt(e7(omrade.syd)); h.putInt(e7(omrade.ost)); h.putInt(e7(omrade.nord))
        h.put(minZ.toByte()); h.putInt(e7((omrade.vast + omrade.ost) / 2)); h.putInt(e7((omrade.syd + omrade.nord) / 2))
        val delvis = File.createTempFile(ut.name + ".", ".delvis", ut.parentFile).also { this.delvis = it }
        RandomAccessFile(delvis, "rw").use { f ->
            f.setLength(0)
            f.write(h.array()); f.write(rot); f.write(meta); f.write(blad)
            val buf = ByteArray(1 shl 16)
            data.seek(0)
            var kvar = langd
            while (kvar > 0) {
                val n = data.read(buf, 0, minOf(buf.size.toLong(), kvar).toInt())
                require(n > 0) { "rutfilen tog slut" }
                f.write(buf, 0, n); kvar -= n
            }
        }
        check(delvis.renameTo(ut) || (ut.delete() && delvis.renameTo(ut))) { "kunde inte byta namn på ${delvis.name}" }
        this.delvis = null
    }

    override fun close() {
        try {
            data.close()
        } finally {
            tmp.delete()
            delvis?.delete()
        }
    }

    private fun e7(v: Double): Int = Math.round(v * 10_000_000).toInt()
}

/** Läser rutor ur en PMTiles-fil (för kontroll efter nedladdning, och i tester). */
class PmtilesLasare(private val fil: File) {
    data class Huvud(val minZoom: Int, val maxZoom: Int, val tileType: Int, val adresserade: Long, val innehall: Long, val metadata: String)

    private fun las(f: RandomAccessFile, off: Long, len: Long): ByteArray {
        val b = ByteArray(len.toInt()); f.seek(off); f.readFully(b); return b
    }

    fun huvud(): Huvud = RandomAccessFile(fil, "r").use { f ->
        val h = ByteBuffer.wrap(las(f, 0, Pmtiles.HEADER.toLong())).order(ByteOrder.LITTLE_ENDIAN)
        val magi = ByteArray(7).also { h.get(it) }.decodeToString()
        require(magi == "PMTiles" && h.get().toInt() == 3) { "inte PMTiles v3" }
        val metaOff = h.getLong(24); val metaLen = h.getLong(32)
        Huvud(
            minZoom = h.get(100).toInt() and 0xff, maxZoom = h.get(101).toInt() and 0xff, tileType = h.get(99).toInt(),
            adresserade = h.getLong(72), innehall = h.getLong(88),
            metadata = Pmtiles.gunzip(las(f, metaOff, metaLen)).decodeToString(),
        )
    }

    fun ruta(z: Int, x: Int, y: Int): ByteArray? = RandomAccessFile(fil, "r").use { f ->
        val h = ByteBuffer.wrap(las(f, 0, Pmtiles.HEADER.toLong())).order(ByteOrder.LITTLE_ENDIAN)
        val id = Pmtiles.tileId(z, x, y)
        var katalog = Pmtiles.avkodaKatalog(las(f, h.getLong(8), h.getLong(16)))
        val bladOff = h.getLong(40); val dataOff = h.getLong(56)
        repeat(4) {
            val i = katalog.indexOfLast { it.tileId <= id }
            if (i < 0) return null
            val p = katalog[i]
            if (p.runLength == 0) {
                katalog = Pmtiles.avkodaKatalog(las(f, bladOff + p.offset, p.length.toLong()))
            } else {
                return if (id < p.tileId + p.runLength) las(f, dataOff + p.offset, p.length.toLong()) else null
            }
        }
        null
    }
}
