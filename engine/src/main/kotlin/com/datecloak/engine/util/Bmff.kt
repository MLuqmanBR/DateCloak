package com.datecloak.engine.util

/** ISO Base Media File Format box parser used by MP4/MOV/3GP/M4A/HEIC/AVIF. */
data class BmffBox(
    val type: String,
    val start: Int,
    val size: Long,
    val headerSize: Int,
    val payloadStart: Int,
    val payloadSize: Int,
    val children: List<BmffBox>,
)

object Bmff {
    private val containers = setOf(
        "moov", "trak", "mdia", "minf", "stbl", "edts", "dinf", "udta", "ilst",
        "meta", "moof", "traf", "mvex", "iprp", "ipco", "iinf", "iref", "mfra", "wave",
    )

    fun parse(data: ByteArray, start: Int = 0, end: Int = data.size, depth: Int = 0): List<BmffBox> {
        if (depth > 8) return emptyList()
        val out = mutableListOf<BmffBox>()
        var p = start
        while (p + 8 <= end) {
            var size = Bin.u32(data, p, false)
            val type = String(data, p + 4, 4, Charsets.ISO_8859_1)
            var header = 8
            if (size == 1L) {
                if (p + 16 > end) break
                size = Bin.u64(data, p + 8, false)
                header = 16
            } else if (size == 0L) {
                size = (end - p).toLong()
            }
            if (size < header || p + size > end) break
            val payloadStart = p + header
            val payloadSize = (size - header).toInt()
            val children: List<BmffBox> = if (type in containers) {
                val childStart = payloadStart + if (type == "meta") 4 else 0
                if (childStart <= p + size) parse(data, childStart, (p + size).toInt(), depth + 1) else emptyList()
            } else emptyList()
            out += BmffBox(type, p, size, header, payloadStart, payloadSize, children)
            p += size.toInt()
        }
        return out
    }

    fun descendants(boxes: List<BmffBox>): List<BmffBox> {
        val out = mutableListOf<BmffBox>()
        fun walk(list: List<BmffBox>) {
            for (b in list) {
                out += b
                walk(b.children)
            }
        }
        walk(boxes)
        return out
    }
}
