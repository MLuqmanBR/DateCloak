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

enum class XmlDateMode {
    OOXML_CORE,
    ODF_META,
    SVG_XMP,
    EPUB_OPF,
}

data class XmlDateResult(
    val xml: String,
    val replacements: Int,
    val fieldsChanged: List<String>,
    val matchedFields: List<String>,
)

class XmlDateException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Namespace-aware, secure XML date replacer for OOXML core properties, ODF
 * meta.xml, SVG XMP metadata and EPUB OPF metadata. XXE/DOCTYPE/ENTITY input
 * is rejected outright and the parser is configured without external access.
 */
object XmlDateUtil {
    private const val NS_DC = "http://purl.org/dc/elements/1.1/"
    private const val NS_DCTERMS = "http://purl.org/dc/terms/"
    private const val NS_CP = "http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
    private const val NS_META = "urn:oasis:names:tc:opendocument:xmlns:meta:1.0"
    private const val NS_XMP = "http://ns.adobe.com/xap/1.0/"
    private const val NS_PHOTOSHOP = "http://ns.adobe.com/photoshop/1.0/"
    private const val NS_OPF = "http://www.idpf.org/2007/opf"
    private val forbiddenMarkup = Regex("""(?i)<!\s*(DOCTYPE|ENTITY)\b""")

    private enum class Replacement { LOCAL_ISO, UTC_ISO, DATE_ONLY }

    fun update(xml: String, target: TargetMoment, mode: XmlDateMode): XmlDateResult {
        if (forbiddenMarkup.containsMatchIn(xml)) {
            throw XmlDateException("XML DOCTYPE or ENTITY declarations are not allowed")
        }
        val doc = parse(xml)
        val localIso = target.localIsoOffset()
        val utcIso = target.utcIso()
        val dateOnly = target.dateOnly()
        val changed = mutableListOf<String>()
        val matched = linkedSetOf<String>()

        fun valueFor(kind: Replacement): String = when (kind) {
            Replacement.LOCAL_ISO -> localIso
            Replacement.UTC_ISO -> utcIso
            Replacement.DATE_ONLY -> dateOnly
        }

        fun visit(node: Node) {
            if (node is Element) {
                val attrs = node.attributes
                val snapshot = ArrayList<Attr>(attrs.length)
                for (i in 0 until attrs.length) {
                    (attrs.item(i) as? Attr)?.let { snapshot += it }
                }
                for (attr in snapshot) {
                    val kind = matchAttribute(attr, mode)
                    if (kind != null) {
                        val fieldName = "${attr.name}@${node.localName ?: node.nodeName}"
                        matched += fieldName
                        val newValue = valueFor(kind)
                        if (attr.value != newValue) {
                            attr.value = newValue
                            changed += fieldName
                        }
                    }
                }
                val kind = matchElement(node, mode)
                if (kind != null) {
                    matched += node.localName ?: node.nodeName
                    val newValue = valueFor(kind)
                    if (node.textContent != newValue) {
                        node.textContent = newValue
                        changed += node.localName ?: node.nodeName
                    }
                }
                val children = node.childNodes
                for (i in 0 until children.length) visit(children.item(i))
            }
        }
        doc.documentElement?.let { visit(it) }
        return XmlDateResult(serialize(doc), changed.size, changed, matched.toList())
    }

    fun matchedFields(xml: String, mode: XmlDateMode): List<String> =
        update(xml, TargetMoment(0L, "UTC"), mode).matchedFields

    private fun matchAttribute(attr: Attr, mode: XmlDateMode): Replacement? {
        if (mode != XmlDateMode.SVG_XMP) return null
        val local = attr.localName ?: attr.name.substringAfter(':')
        val ns = attr.namespaceURI
        return when {
            local in setOf("CreateDate", "ModifyDate", "MetadataDate", "DateCreated") &&
                (ns == NS_XMP || ns == NS_PHOTOSHOP) -> Replacement.LOCAL_ISO
            local == "date" && ns == NS_DC -> Replacement.DATE_ONLY
            else -> null
        }
    }

    private fun matchElement(element: Element, mode: XmlDateMode): Replacement? {
        val local = element.localName ?: element.nodeName.substringAfter(':')
        val ns = element.namespaceURI
        return when (mode) {
            XmlDateMode.OOXML_CORE -> when {
                ns == NS_DCTERMS && local in setOf("created", "modified") -> Replacement.UTC_ISO
                ns == NS_CP && local == "lastPrinted" -> Replacement.UTC_ISO
                else -> null
            }
            XmlDateMode.ODF_META -> when {
                ns == NS_META && local in setOf("creation-date", "editing-date", "print-date") ->
                    Replacement.UTC_ISO
                ns == NS_DC && local == "date" -> Replacement.UTC_ISO
                else -> null
            }
            XmlDateMode.EPUB_OPF -> when {
                ns == NS_OPF && local == "meta" && element.getAttribute("property") == "dcterms:modified" ->
                    Replacement.UTC_ISO
                ns == NS_DC && local == "date" -> Replacement.DATE_ONLY
                else -> null
            }
            XmlDateMode.SVG_XMP -> when {
                ns == NS_DC && local == "date" -> Replacement.DATE_ONLY
                (ns == NS_XMP || ns == NS_PHOTOSHOP) &&
                    local in setOf("CreateDate", "ModifyDate", "MetadataDate", "DateCreated") ->
                    Replacement.LOCAL_ISO
                else -> null
            }
        }
    }

    private fun parse(xml: String): Document {
        if (DOCTYPE_PATTERN.containsMatchIn(xml)) {
            throw XmlDateException("DOCTYPE/ENTITY is not allowed in XML")
        }
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        try { factory.isXIncludeAware = false } catch (_: Exception) {}
        try { factory.isExpandEntityReferences = false } catch (_: Exception) {}
        applySecureFeatures(factory)
        try {
            factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "")
            factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "")
        } catch (_: Exception) {
            // Older parser implementations may not expose these attributes; DOCTYPE is already rejected.
        }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        return try {
            builder.parse(InputSource(StringReader(xml)))
        } catch (e: Exception) {
            throw XmlDateException("Invalid XML: ${e.message}", e)
        }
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

    private fun serialize(doc: Document): String {
        val factory = TransformerFactory.newInstance()
        try {
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        } catch (_: Exception) {
        }
        try {
            factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "")
            factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalStylesheet", "")
        } catch (_: Exception) {
        }
        val transformer = try {
            factory.newTransformer()
        } catch (e: Exception) {
            throw XmlDateException("Cannot serialize XML: ${e.message}", e)
        }
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8")
        transformer.setOutputProperty(OutputKeys.INDENT, "no")
        transformer.setOutputProperty(OutputKeys.STANDALONE, "no")
        val writer = StringWriter()
        try {
            transformer.transform(DOMSource(doc), StreamResult(writer))
        } catch (e: Exception) {
            throw XmlDateException("Failed to serialize XML: ${e.message}", e)
        }
        return writer.toString()
    }
}
