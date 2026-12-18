package com.datecloak.engine

import com.datecloak.engine.audio.Id3Engine
import com.datecloak.engine.audio.VorbisEngine
import com.datecloak.engine.audio.WavEngine
import com.datecloak.engine.docs.ArchiveFsOnlyEngine
import com.datecloak.engine.docs.EpubEngine
import com.datecloak.engine.docs.FsOnlyEngine
import com.datecloak.engine.docs.OdfEngine
import com.datecloak.engine.docs.OoxmlEngine
import com.datecloak.engine.docs.PdfEngine
import com.datecloak.engine.docs.RtfEngine
import com.datecloak.engine.docs.TxtEngine
import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.image.GifEngine
import com.datecloak.engine.image.HeifAvifEngine
import com.datecloak.engine.image.JpegEngine
import com.datecloak.engine.image.PngEngine
import com.datecloak.engine.image.RawEngine
import com.datecloak.engine.image.SvgEngine
import com.datecloak.engine.image.TiffEngine
import com.datecloak.engine.image.WebpEngine
import com.datecloak.engine.video.AsfEngine
import com.datecloak.engine.video.AviEngine
import com.datecloak.engine.video.FlvEngine
import com.datecloak.engine.video.MatroskaEngine
import com.datecloak.engine.video.QuickTimeEngine

/** Resolves engine ids from FormatRegistry to their implementations. */
object Engines {
    private val implementations: Map<String, FormatEngine> by lazy {
        listOf(
            JpegEngine(), PngEngine(), GifEngine(), WebpEngine(), TiffEngine(), RawEngine(),
            HeifAvifEngine(), SvgEngine(), QuickTimeEngine(), MatroskaEngine(), AviEngine(),
            AsfEngine(), FlvEngine(), Id3Engine(), VorbisEngine(), WavEngine(), PdfEngine(),
            OoxmlEngine(), OdfEngine(), EpubEngine(), RtfEngine(), TxtEngine(), FsOnlyEngine(),
            ArchiveFsOnlyEngine(),
        ).associateBy { it.id }
    }

    fun availableIds(): Set<String> = implementations.keys

    fun of(id: String): FormatEngine =
        implementations[id] ?: error("No engine implementation registered for id '$id'")

    fun forFormat(format: String): FormatEngine =
        of(FormatRegistry.Default.support(format).engineId)
}
