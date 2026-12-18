package com.datecloak.engine.util

import com.datecloak.engine.model.TargetMoment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.xml.sax.InputSource
import java.io.File
import java.io.StringReader
import java.time.LocalDateTime
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

class XmlDateUtilTest {
    private val corpusRoot: File by lazy {
        File(javaClass.getResource("/fixtures/corpus")!!.toURI())
    }
    private val target = TargetMoment.fromLocal(LocalDateTime.parse("2026-12-17T20:34:59"), "Asia/Kolkata")

    private val nsDc = "http://purl.org/dc/elements/1.1/"
    private val nsDcterms = "http://purl.org/dc/terms/"
    private val nsCp = "http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
    private val nsMeta = "urn:oasis:names:tc:opendocument:xmlns:meta:1.0"
    private val nsXmp = "http://ns.adobe.com/xap/1.0/"
    private val nsPhotoshop = "http://ns.adobe.com/photoshop/1.0/"

    private fun parse(xml: String): Document {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = true
        return f.newDocumentBuilder().parse(InputSource(StringReader(xml)))
    }

    private fun text(doc: Document, ns: String, local: String): String {
        val nodes = doc.getElementsByTagNameNS(ns, local)
        assertTrue("element {$ns}$local not found", nodes.length > 0)
        return nodes.item(0).textContent
    }

    private fun attr(doc: Document, ns: String, local: String): String {
        val nodes = doc.getElementsByTagNameNS(ns, local)
        if (nodes.length > 0) {
            val e = nodes.item(0) as org.w3c.dom.Element
            val a = e.getAttributeNodeNS(ns, local)
            if (a != null) return a.value
        }
        // XMP attributes live on rdf:Description; search every element.
        val all = doc.getElementsByTagName("*")
        for (i in 0 until all.length) {
            val e = all.item(i) as? org.w3c.dom.Element ?: continue
            val a = e.getAttributeNodeNS(ns, local)
            if (a != null) return a.value
        }
        throw AssertionError("attribute {$ns}$local not found")
    }

    private fun zipEntry(file: File, entry: String): String {
        ZipFile(file).use { zf ->
            return zf.getInputStream(zf.getEntry(entry)).use { it.readBytes() }.toString(Charsets.UTF_8)
        }
    }

    @Test
    fun ooxmlCoreDatesBecomeUtcIso() {
        val input = zipEntry(File(corpusRoot, "docs/docx.docx"), "docProps/core.xml")
        val result = XmlDateUtil.update(input, target, XmlDateMode.OOXML_CORE)
        assertEquals(3, result.replacements)
        assertEquals("2026-12-17T15:04:59Z", target.utcIso())
        val doc = parse(result.xml)
        assertEquals(target.utcIso(), text(doc, nsDcterms, "created"))
        assertEquals(target.utcIso(), text(doc, nsDcterms, "modified"))
        assertEquals(target.utcIso(), text(doc, nsCp, "lastPrinted"))
        assertEquals("Timestamp Proof", text(doc, nsDc, "title"))
        assertEquals("Proof", text(doc, nsDc, "creator"))
        assertFalse(result.xml.contains("2001-02-03"))
        assertFalse(result.xml.contains("2002-03-04"))
        assertFalse(result.xml.contains("2003-04-05"))
    }

    @Test
    fun xlsxInlineNamespacesAreHandled() {
        val input = zipEntry(File(corpusRoot, "docs/xlsx.xlsx"), "docProps/core.xml")
        val result = XmlDateUtil.update(input, target, XmlDateMode.OOXML_CORE)
        assertEquals(3, result.replacements)
        val doc = parse(result.xml)
        assertEquals(target.utcIso(), text(doc, nsDcterms, "created"))
        assertEquals(target.utcIso(), text(doc, nsDcterms, "modified"))
        assertEquals(target.utcIso(), text(doc, nsCp, "lastPrinted"))
        assertTrue(result.xml.contains("xsi:type=\"dcterms:W3CDTF\""))
    }

    @Test
    fun odfMetaDatesBecomeUtcIso() {
        val input = zipEntry(File(corpusRoot, "docs/odt.odt"), "meta.xml")
        val docIn = parse(input)
        val oldCreation = text(docIn, nsMeta, "creation-date")
        assertTrue(oldCreation.startsWith("2001-02-03"))
        val result = XmlDateUtil.update(input, target, XmlDateMode.ODF_META)
        assertEquals(2, result.replacements)
        val doc = parse(result.xml)
        assertEquals(target.utcIso(), text(doc, nsMeta, "creation-date"))
        assertEquals(target.utcIso(), text(doc, nsDc, "date"))
        assertEquals("ODFPY/1.4.1", text(doc, nsMeta, "generator"))
        assertFalse(result.xml.contains("2001-02-03"))
        assertFalse(result.xml.contains("2002-03-04"))
    }

    @Test
    fun odsMetaDatesBecomeUtcIsoAndOtherFieldsSurvive() {
        val input = zipEntry(File(corpusRoot, "docs/ods.ods"), "meta.xml")
        val result = XmlDateUtil.update(input, target, XmlDateMode.ODF_META)
        assertTrue(result.replacements >= 2)
        val doc = parse(result.xml)
        assertEquals(target.utcIso(), text(doc, nsMeta, "creation-date"))
        assertEquals(target.utcIso(), text(doc, nsDc, "date"))
        assertEquals("test", text(doc, nsDc, "title"))
        assertEquals("1", text(doc, nsMeta, "editing-cycles"))
    }

    @Test
    fun svgXmpAttributesAndDcDateAreReplaced() {
        val input = File(corpusRoot, "images/svg.svg").readText()
        val result = XmlDateUtil.update(input, target, XmlDateMode.SVG_XMP)
        assertEquals(5, result.replacements)
        val doc = parse(result.xml)
        assertEquals("2026-12-17T20:34:59+05:30", target.localIsoOffset())
        for (local in listOf("CreateDate", "ModifyDate", "MetadataDate")) {
            assertEquals(target.localIsoOffset(), attr(doc, nsXmp, local))
        }
        assertEquals(target.localIsoOffset(), attr(doc, nsPhotoshop, "DateCreated"))
        assertEquals("2026-12-17", attr(doc, nsDc, "date"))
        assertEquals("timestamp proof svg", doc.getElementsByTagName("text").item(0).textContent)
        assertFalse(result.xml.contains("2001-02-03"))
    }

    @Test
    fun epubOpfModifiedAndDcDateAreReplaced() {
        val input = zipEntry(File(corpusRoot, "docs/epub.epub"), "OEBPS/content.opf")
        val result = XmlDateUtil.update(input, target, XmlDateMode.EPUB_OPF)
        assertEquals(2, result.replacements)
        val doc = parse(result.xml)
        assertEquals(target.dateOnly(), text(doc, nsDc, "date"))
        val metas = doc.getElementsByTagNameNS("http://www.idpf.org/2007/opf", "meta")
        var modified: String? = null
        for (i in 0 until metas.length) {
            val e = metas.item(i) as org.w3c.dom.Element
            if (e.getAttribute("property") == "dcterms:modified") modified = e.textContent
        }
        assertEquals(target.utcIso(), modified)
        assertEquals("Timestamp Proof EPUB", text(doc, nsDc, "title"))
        assertFalse(result.xml.contains("2001-02-03"))
    }

    @Test
    fun updateIsIdempotent() {
        val input = zipEntry(File(corpusRoot, "docs/docx.docx"), "docProps/core.xml")
        val first = XmlDateUtil.update(input, target, XmlDateMode.OOXML_CORE)
        val second = XmlDateUtil.update(first.xml, target, XmlDateMode.OOXML_CORE)
        assertEquals(0, second.replacements)
        assertEquals(first.xml, second.xml)
    }

    @Test
    fun doctypeAndExternalEntityAreRejected() {
        val malicious = """
            <?xml version="1.0"?>
            <!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <root><created>&xxe;</created></root>
        """.trimIndent()
        val e = assertThrows(XmlDateException::class.java) {
            XmlDateUtil.update(malicious, target, XmlDateMode.OOXML_CORE)
        }
        assertTrue(e.message!!.contains("DOCTYPE or ENTITY", ignoreCase = true) || e.message!!.contains("DOCTYPE"))
        assertFalse(e.message!!.contains("root:x:"))
    }

    @Test
    fun entityDeclarationAloneIsRejected() {
        val xml = "<!ENTITY xxe SYSTEM \"file:///etc/passwd\"><root>2001-01-01T00:00:00Z</root>"
        assertThrows(XmlDateException::class.java) {
            XmlDateUtil.update(xml, target, XmlDateMode.ODF_META)
        }
    }

    @Test
    fun malformedXmlIsRejectedSafely() {
        assertThrows(XmlDateException::class.java) {
            XmlDateUtil.update("<root><unclosed></root>", target, XmlDateMode.OOXML_CORE)
        }
    }

    @Test
    fun unknownElementsAreUntouched() {
        val xml = "<root xmlns:dc=\"$nsDc\"><dc:title>2001-01-01</dc:title><dc:date>2001-02-03</dc:date></root>"
        val result = XmlDateUtil.update(xml, target, XmlDateMode.EPUB_OPF)
        assertEquals(1, result.replacements)
        val doc = parse(result.xml)
        assertEquals("2001-01-01", text(doc, nsDc, "title"))
        assertEquals(target.dateOnly(), text(doc, nsDc, "date"))
    }

    @Test
    fun svgElementDateAndUnknownModeFieldsBehave() {
        val xml = "<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\" " +
            "xmlns:dc=\"$nsDc\"><rdf:Description dc:date=\"2001-02-03\"/></rdf:RDF>"
        val result = XmlDateUtil.update(xml, target, XmlDateMode.SVG_XMP)
        assertEquals(1, result.replacements)
        assertNotNull(parse(result.xml))
    }
}
