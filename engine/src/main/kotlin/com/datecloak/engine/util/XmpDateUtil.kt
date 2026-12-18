package com.datecloak.engine.util

import com.datecloak.engine.model.TargetMoment
import org.w3c.dom.Attr
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.io.StringWriter
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

class XmpDateException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Updates XMP date properties inside an xpacket, preserving the xpacket header,
 * trailer and any namespace prefixes. Optionally produces exactly [targetLength]
 * bytes by adjusting the trailing whitespace padding inside the xpacket.
 */
object XmpDateUtil {
    private const val NS_XMP = "http://ns.adobe.com/xap/1.0/"
    private const val NS_XMP_MM = "http://ns.adobe.com/xap/1.0/mm/"
    private const val NS_ST_EVT = "http://ns.adobe.com/xap/1.0/sType/ResourceEvent#"
    private const val NS_PHOTOSHOP = "http://ns.adobe.com/photoshop/1.0/"
    private const val NS_EXIF = "http://ns.adobe.com/exif/1.0/"
    private const val NS_TIFF = "http://ns.adobe.com/tiff/1.0/"
    private const val NS_PDF = "http://ns.adobe.com/pdf/1.3/"
    private const val NS_DC = "http://purl.org/dc/elements/1.1/"

    enum class Kind { LOCAL_ISO, DATE_ONLY }

    fun containsXmp(bytes: ByteArray): Boolean {
        val s = String(bytes, Charsets.ISO_8859_1)
        return s.contains("<?xpacket") || s.contains("<x:xmpmeta")
    }

    fun update(packet: String, target: TargetMoment, targetLength: Int? = null): String {
        val start = packet.indexOf("<x:xmpmeta")
        if (start < 0) throw XmpDateException("XMP packet has no x:xmpmeta element")
        val close = "</x:xmpmeta>"
        var end = packet.indexOf(close, start)
        if (end < 0) throw XmpDateException("XMP packet has no closing x:xmpmeta element")
        end += close.length
        val prefix = packet.substring(0, start)
        val suffix = packet.substring(end)
        val trailerIdx = suffix.indexOf("<?xpacket end")
        val trailer = if (trailerIdx >= 0) suffix.substring(trailerIdx) else suffix
        val originalPadding = if (trailerIdx >= 0) suffix.substring(0, trailerIdx) else ""

        val fragmentXml = packet.substring(start, end)
        val doc = parse(fragmentXml)
        val localIso = target.localIsoOffset()
        val dateOnly = target.dateOnly()
        var changed = 0

        fun newValue(kind: Kind): String = when (kind) {
            Kind.LOCAL_ISO -> localIso
            Kind.DATE_ONLY -> dateOnly
        }

        fun visit(node: Node) {
            if (node !is Element) return
            val attrs = node.attributes
            val snapshot = ArrayList<Attr>(attrs.length)
            for (i in 0 until attrs.length) (attrs.item(i) as? Attr)?.let { snapshot += it }
            for (attr in snapshot) {
                val kind = match(attr.namespaceURI, attr.localName ?: attr.name.substringAfter(':'))
                if (kind != null) {
                    val v = newValue(kind)
                    if (attr.value != v) { attr.value = v; changed++ }
                }
            }
            val kind = match(node.namespaceURI, node.localName ?: node.nodeName.substringAfter(':'))
            if (kind != null) {
                if (setElementDate(node, newValue(kind))) changed++
            }
            val children = node.childNodes
            for (i in 0 until children.length) visit(children.item(i))
        }
        doc.documentElement?.let { visit(it) }
        val serialized = serializeFragment(doc)
        val result = if (targetLength != null) {
            val coreBytes = (prefix + serialized + trailer).toByteArray(Charsets.UTF_8).size
            val desiredPadding = targetLength - coreBytes
            if (desiredPadding < 0) {
                throw XmpDateException(
                    "Updated XMP packet ($coreBytes bytes) does not fit existing slot of $targetLength bytes",
                )
            }
            prefix + serialized + " ".repeat(desiredPadding) + trailer
        } else {
            // Keep a newline before the end PI if the original had padding.
            val pad = if (originalPadding.isNotEmpty()) "\n" else ""
            prefix + serialized + pad + trailer
        }
        if (changed == 0 && targetLength == null) return packet
        return result
    }

    /** Returns the current XMP date values found in [packet]. */
    fun read(packet: String): Map<String, String> {
        val start = packet.indexOf("<x:xmpmeta")
        val close = "</x:xmpmeta>"
        val end = if (start >= 0) packet.indexOf(close, start).let { if (it >= 0) it + close.length else -1 } else -1
        if (start < 0 || end < 0) throw XmpDateException("XMP packet has no x:xmpmeta element")
        val doc = parse(packet.substring(start, end))
        val out = LinkedHashMap<String, String>()
        fun visit(node: Node) {
            if (node !is Element) return
            val attrs = node.attributes
            for (i in 0 until attrs.length) {
                val a = attrs.item(i) as? Attr ?: continue
                val local = a.localName ?: a.name.substringAfter(':')
                if (match(a.namespaceURI, local) != null) out[(a.name)] = a.value
            }
            val local = node.localName ?: node.nodeName.substringAfter(':')
            if (match(node.namespaceURI, local) != null) {
                val key = node.namespaceURI?.let { "{$it}$local" } ?: local
                out[key] = findLeafTexts(node).joinToString(" | ")
            }
            val children = node.childNodes
            for (i in 0 until children.length) visit(children.item(i))
        }
        doc.documentElement?.let { visit(it) }
        return out
    }

    private fun findLeafTexts(element: Element): List<String> {
        val out = mutableListOf<String>()
        val children = element.childNodes
        var hasElementChild = false
        for (i in 0 until children.length) {
            val c = children.item(i)
            if (c.nodeType == Node.ELEMENT_NODE) { hasElementChild = true; break }
        }
        if (!hasElementChild) return listOf(element.textContent)
        for (i in 0 until children.length) {
            val c = children.item(i)
            if (c is Element) out += findLeafTexts(c)
        }
        return out
    }

    private fun setElementDate(element: Element, value: String): Boolean {
        val leaves = mutableListOf<Element>()
        fun collectLeaves(e: Element) {
            var hasElementChild = false
            val children = e.childNodes
            for (i in 0 until children.length) {
                if (children.item(i).nodeType == Node.ELEMENT_NODE) { hasElementChild = true; break }
            }
            if (!hasElementChild) leaves += e
            else {
                for (i in 0 until children.length) {
                    val c = children.item(i)
                    if (c is Element) collectLeaves(c)
                }
            }
        }
        collectLeaves(element)
        var changed = false
        for (leaf in leaves) {
            if (leaf.textContent != value) {
                leaf.textContent = value
                changed = true
            }
        }
        return changed
    }

    private fun match(ns: String?, local: String): Kind? = when (ns) {
        NS_XMP -> if (local in setOf("CreateDate", "ModifyDate", "MetadataDate")) Kind.LOCAL_ISO else null
        NS_XMP_MM -> if (local in setOf("CreateDate", "ModifyDate")) Kind.LOCAL_ISO else null
        NS_ST_EVT -> if (local == "when") Kind.LOCAL_ISO else null
        NS_PHOTOSHOP -> if (local == "DateCreated") Kind.LOCAL_ISO else null
        NS_EXIF -> if (local in setOf("DateTimeOriginal", "DateTimeDigitized")) Kind.LOCAL_ISO else null
        NS_TIFF -> if (local == "DateTime") Kind.LOCAL_ISO else null
        NS_PDF -> if (local in setOf("CreationDate", "ModDate")) Kind.LOCAL_ISO else null
        NS_DC -> if (local == "date") Kind.DATE_ONLY else null
        else -> null
    }

    private fun parse(xml: String): Document {
        if (DOCTYPE_PATTERN.containsMatchIn(xml)) {
            throw XmpDateException("DOCTYPE/ENTITY is not allowed in XMP XML")
        }
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        setSafeBool { factory.isXIncludeAware = false }
        setSafeBool { factory.isExpandEntityReferences = false }
        applySecureFeatures(factory)
        try {
            factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "")
            factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "")
        } catch (_: Exception) {
        }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        return try {
            builder.parse(InputSource(StringReader(xml)))
        } catch (e: Exception) {
            throw XmpDateException("Invalid XMP XML: ${e.message}", e)
        }
    }

    private fun setSafeBool(block: () -> Unit) {
        try { block() } catch (_: Exception) {}
    }

    private fun applySecureFeatures(factory: DocumentBuilderFactory) {
        val features = listOf(
            XMLConstants.FEATURE_SECURE_PROCESSING to true,
            "http://apache.org/xml/features/disallow-doctype-decl" to true,
            "http://xml.org/sax/features/external-general-entities" to false,
            "http://xml.org/sax/features/external-parameter-entities" to false,
            "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
        )
        for ((name, value) in features) {
            try { factory.setFeature(name, value) } catch (_: Exception) {}
        }
    }

    private val DOCTYPE_PATTERN = Regex("(?i)<!\\s*(DOCTYPE|ENTITY)")

    private fun serializeFragment(doc: Document): String {
        val factory = TransformerFactory.newInstance()
        try { factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) } catch (_: Exception) {}
        try {
            factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "")
            factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalStylesheet", "")
        } catch (_: Exception) {}
        val transformer = try { factory.newTransformer() } catch (e: Exception) {
            throw XmpDateException("Cannot serialize XMP: ${e.message}", e)
        }
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes")
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8")
        transformer.setOutputProperty(OutputKeys.INDENT, "no")
        val writer = StringWriter()
        try {
            transformer.transform(DOMSource(doc.documentElement), StreamResult(writer))
        } catch (e: Exception) {
            throw XmpDateException("Failed to serialize XMP: ${e.message}", e)
        }
        return writer.toString()
    }
}
