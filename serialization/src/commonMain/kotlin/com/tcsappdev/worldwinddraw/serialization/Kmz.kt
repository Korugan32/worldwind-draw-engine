package com.tcsappdev.worldwinddraw.serialization

/**
 * KMZ: a zip file with a KML document in it (and often the pictures it uses). Only reading, of the zip files KMZ files are: entries
 * stored as they are or compressed with deflate. The pictures are not read.
 *
 * It needs no platform zip library, so it works the same on every target.
 */
public object Kmz {
    /** Whether [bytes] are a zip file (start with `PK`), so a KMZ rather than a KML text. */
    public fun isKmz(bytes: ByteArray): Boolean = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

    /**
     * The KML text in the KMZ [bytes]: the first `.kml` file at the top of the zip (Google Earth's rule), or else the first one in a folder.
     * Null if there is none, or the zip is broken or uses another compression.
     */
    public fun kml(bytes: ByteArray): String? = try {
        val files = zipEntries(bytes).filter { it.name.lowercase().endsWith(".kml") }
        (files.firstOrNull { '/' !in it.name } ?: files.firstOrNull())?.let { unpack(bytes, it).decodeToString() }
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IndexOutOfBoundsException) {
        null
    }

    /**
     * The shapes in the KMZ [bytes] (see [Kml.decode]).
     *
     * @throws DrawFormatException if there is no KML in it that can be read, or the KML is not well-formed.
     */
    public fun decode(bytes: ByteArray): ImportResult = Kml.decode(kml(bytes) ?: throw DrawFormatException("not a KMZ: no KML file could be read in it"))
}

private class ZipEntry(val name: String, val method: Int, val packedSize: Int, val size: Int, val headerAt: Int)

// The list of files is at the end of the zip.
private fun zipEntries(zip: ByteArray): List<ZipEntry> {
    val end = (zip.size - 22 downTo maxOf(0, zip.size - 22 - 0xFFFF)).firstOrNull { zip.int(it) == 0x06054b50 }
    requireNotNull(end) { "no end of zip" }
    var at = zip.int(end + 16)
    return List(zip.short(end + 10)) {
        require(zip.int(at) == 0x02014b50) { "broken file list" }
        val nameLength = zip.short(at + 28)
        val entry = ZipEntry(
            zip.decodeToString(at + 46, at + 46 + nameLength), zip.short(at + 10), zip.int(at + 20), zip.int(at + 24), zip.int(at + 42),
        )
        at += 46 + nameLength + zip.short(at + 30) + zip.short(at + 32)
        entry
    }
}

private fun unpack(zip: ByteArray, entry: ZipEntry): ByteArray {
    val start = entry.headerAt + 30 + zip.short(entry.headerAt + 26) + zip.short(entry.headerAt + 28)
    require(entry.size in 0..MAX_SIZE && entry.packedSize >= 0) { "too large" }
    return when (entry.method) {
        0 -> zip.copyOfRange(start, start + entry.size)
        8 -> Inflater(zip, start, entry.size).run()
        else -> throw IllegalArgumentException("unknown compression")
    }
}

private fun ByteArray.short(at: Int) = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)
private fun ByteArray.int(at: Int) = short(at) or (short(at + 2) shl 16)

// Deflate (RFC 1951). size: the unpacked size, as the zip gives it.
private class Inflater(private val input: ByteArray, private var at: Int, size: Int) {
    private val out = ByteArray(size)
    private var written = 0
    private var buffer = 0
    private var available = 0

    fun run(): ByteArray {
        do {
            val last = bits(1) == 1
            when (bits(2)) {
                0 -> stored()
                1 -> block(FIXED_LITERALS, FIXED_DISTANCES)
                2 -> dynamic()
                else -> throw IllegalArgumentException("broken block")
            }
        } while (!last)
        require(written == out.size) { "short" }
        return out
    }

    private fun bits(count: Int): Int {
        while (available < count) {
            buffer = buffer or ((input[at++].toInt() and 0xFF) shl available)
            available += 8
        }
        val value = buffer and ((1 shl count) - 1)
        buffer = buffer ushr count
        available -= count
        return value
    }

    private fun stored() {
        buffer = 0
        available = 0
        val length = input.short(at)
        at += 4
        input.copyInto(out, written, at, at + length)
        at += length
        written += length
    }

    private fun dynamic() {
        val literalCount = bits(5) + 257
        val distanceCount = bits(5) + 1
        val orderCount = bits(4) + 4
        val orderLengths = IntArray(19)
        repeat(orderCount) { orderLengths[ORDER[it]] = bits(3) }
        val codes = Codes(orderLengths)
        val lengths = IntArray(literalCount + distanceCount)
        var i = 0
        while (i < lengths.size) {
            val symbol = symbol(codes)
            if (symbol < 16) {
                lengths[i++] = symbol
                continue
            }
            val value = if (symbol == 16) lengths[i - 1] else 0
            repeat(if (symbol == 16) 3 + bits(2) else if (symbol == 17) 3 + bits(3) else 11 + bits(7)) { lengths[i++] = value }
        }
        block(Codes(lengths.copyOfRange(0, literalCount)), Codes(lengths.copyOfRange(literalCount, lengths.size)))
    }

    private fun block(literals: Codes, distances: Codes) {
        while (true) {
            val symbol = symbol(literals)
            if (symbol == 256) return
            if (symbol < 256) {
                out[written++] = symbol.toByte()
                continue
            }
            val length = LENGTH_BASE[symbol - 257] + bits(LENGTH_EXTRA[symbol - 257])
            val far = symbol(distances)
            val distance = DISTANCE_BASE[far] + bits(DISTANCE_EXTRA[far])
            repeat(length) {
                out[written] = out[written - distance]
                written++
            }
        }
    }

    private fun symbol(codes: Codes): Int {
        var code = 0
        var first = 0
        var index = 0
        for (length in 1..15) {
            code = code or bits(1)
            val count = codes.counts[length]
            if (code - count < first) return codes.symbols[index + (code - first)]
            index += count
            first = (first + count) shl 1
            code = code shl 1
        }
        throw IllegalArgumentException("broken code")
    }
}

// Huffman codes: how many codes of each length, and the symbols in the order of their codes.
private class Codes(lengths: IntArray) {
    val counts = IntArray(16)
    val symbols: IntArray = lengths.indices.filter { lengths[it] > 0 }.sortedBy { lengths[it] }.toIntArray()

    init {
        lengths.forEach { if (it > 0) counts[it]++ }
    }
}

private const val MAX_SIZE = 200_000_000
private val ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
private val LENGTH_BASE = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
private val LENGTH_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
private val DISTANCE_BASE = intArrayOf(
    1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
)
private val DISTANCE_EXTRA = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
private val FIXED_LITERALS = Codes(IntArray(288) { if (it < 144) 8 else if (it < 256) 9 else if (it < 280) 7 else 8 })
private val FIXED_DISTANCES = Codes(IntArray(30) { 5 })
