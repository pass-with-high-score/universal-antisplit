package app.pwhs.universalantisplit.engine.aab

import com.reandroid.arsc.chunk.xml.ResXmlDocument
import com.reandroid.arsc.chunk.xml.ResXmlElement
import com.reandroid.arsc.value.ValueType

/**
 * Shared decoder for `aapt.pb.Item` (used in both `XmlAttribute.compiled_item` and `resources.pb`).
 * Field numbers follow AOSP `frameworks/base/tools/aapt2/Resources.proto`.
 */
internal sealed interface ProtoItemValue {
    data class Raw(val valueType: ValueType, val data: Int) : ProtoItemValue
    data class Str(val value: String) : ProtoItemValue
    data class StyledStr(val value: String, val spans: List<Span>) : ProtoItemValue
    data class FileRef(val path: String, val isProtoXml: Boolean) : ProtoItemValue

    data class Span(val tag: String, val firstChar: Int, val lastChar: Int)
}

internal object AabProtoItemParser {
    // aapt.pb.Reference.Type
    private const val REF_TYPE_REFERENCE = 0
    private const val REF_TYPE_ATTRIBUTE = 1

    // aapt.pb.FileReference.Type
    private const val FILE_TYPE_PROTO_XML = 2

    fun parseItem(reader: ProtoWireReader): ProtoItemValue? {
        var result: ProtoItemValue? = null
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> result = parseReference(reader.readMessage())
                2 -> result = ProtoItemValue.Str(parseSingleStringMessage(reader.readMessage()))
                3 -> result = ProtoItemValue.Str(parseSingleStringMessage(reader.readMessage()))
                4 -> result = parseStyledString(reader.readMessage())
                5 -> result = parseFileReference(reader.readMessage())
                6 -> {
                    reader.skipField(wire) // Id {}
                    result = ProtoItemValue.Raw(ValueType.BOOLEAN, 0)
                }
                7 -> result = parsePrimitive(reader.readMessage())
                else -> reader.skipField(wire)
            }
        }
        return result
    }

    fun parseReference(reader: ProtoWireReader): ProtoItemValue.Raw {
        var refType = REF_TYPE_REFERENCE
        var id = 0
        var isDynamic = false
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> refType = reader.readVarint32()
                2 -> id = reader.readVarint32()
                4 -> isDynamic = reader.readBool()
                else -> reader.skipField(wire)
            }
        }
        val valueType = when {
            refType == REF_TYPE_ATTRIBUTE && isDynamic -> ValueType.DYNAMIC_ATTRIBUTE
            refType == REF_TYPE_ATTRIBUTE -> ValueType.ATTRIBUTE
            isDynamic -> ValueType.DYNAMIC_REFERENCE
            else -> ValueType.REFERENCE
        }
        return ProtoItemValue.Raw(valueType, id)
    }

    private fun parseSingleStringMessage(reader: ProtoWireReader): String {
        var value = ""
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> value = reader.readString()
                else -> reader.skipField(wire)
            }
        }
        return value
    }

    private fun parseStyledString(reader: ProtoWireReader): ProtoItemValue.StyledStr {
        var value = ""
        val spans = mutableListOf<ProtoItemValue.Span>()
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> value = reader.readString()
                2 -> spans.add(parseSpan(reader.readMessage()))
                else -> reader.skipField(wire)
            }
        }
        return ProtoItemValue.StyledStr(value, spans)
    }

    private fun parseSpan(reader: ProtoWireReader): ProtoItemValue.Span {
        var tagName = ""
        var first = 0
        var last = 0
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> tagName = reader.readString()
                2 -> first = reader.readVarint32()
                3 -> last = reader.readVarint32()
                else -> reader.skipField(wire)
            }
        }
        return ProtoItemValue.Span(tagName, first, last)
    }

    private fun parseFileReference(reader: ProtoWireReader): ProtoItemValue.FileRef {
        var path = ""
        var fileType = 0
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> path = reader.readString()
                2 -> fileType = reader.readVarint32()
                else -> reader.skipField(wire)
            }
        }
        return ProtoItemValue.FileRef(path, fileType == FILE_TYPE_PROTO_XML)
    }

    private fun parsePrimitive(reader: ProtoWireReader): ProtoItemValue.Raw {
        var result = ProtoItemValue.Raw(ValueType.NULL, 0)
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> {
                    reader.skipField(wire) // NullType
                    result = ProtoItemValue.Raw(ValueType.NULL, 0)
                }
                2 -> {
                    reader.skipField(wire) // EmptyType
                    result = ProtoItemValue.Raw(ValueType.NULL, 1) // DATA_NULL_EMPTY
                }
                3 -> result = ProtoItemValue.Raw(ValueType.FLOAT, reader.readFixed32())
                4 -> result = ProtoItemValue.Raw(ValueType.DIMENSION, if (wire == ProtoWireReader.WIRE_FIXED32) reader.readFixed32() else reader.readVarint32())
                5 -> result = ProtoItemValue.Raw(ValueType.FRACTION, if (wire == ProtoWireReader.WIRE_FIXED32) reader.readFixed32() else reader.readVarint32())
                6 -> result = ProtoItemValue.Raw(ValueType.DEC, reader.readVarint32())
                7 -> result = ProtoItemValue.Raw(ValueType.HEX, reader.readVarint32())
                8 -> result = ProtoItemValue.Raw(ValueType.BOOLEAN, if (reader.readBool()) -1 else 0)
                9 -> result = ProtoItemValue.Raw(ValueType.COLOR_ARGB8, reader.readVarint32())
                10 -> result = ProtoItemValue.Raw(ValueType.COLOR_RGB8, reader.readVarint32())
                11 -> result = ProtoItemValue.Raw(ValueType.COLOR_ARGB4, reader.readVarint32())
                12 -> result = ProtoItemValue.Raw(ValueType.COLOR_RGB4, reader.readVarint32())
                13 -> result = ProtoItemValue.Raw(ValueType.DIMENSION, reader.readVarint32())
                14 -> result = ProtoItemValue.Raw(ValueType.FRACTION, reader.readVarint32())
                else -> reader.skipField(wire)
            }
        }
        return result
    }
}

data class AabManifestInfo(
    val packageName: String?,
    val versionName: String?,
    val versionCode: Long?,
    val label: String?,
)

/**
 * Converts protobuf `aapt.pb.XmlNode` (used for `AndroidManifest.xml` and compiled XML resources
 * inside `.aab`) to standard Android binary AXML (`0x0003`) using ARSCLib.
 */
object AabXmlConverter {

    private data class ProtoNs(val prefix: String, val uri: String)
    private data class ProtoAttr(
        val namespaceUri: String,
        val name: String,
        val value: String,
        val resourceId: Int,
        val compiledItem: ProtoItemValue?,
    )
    private data class ProtoElement(
        val namespaces: List<ProtoNs>,
        val namespaceUri: String,
        val name: String,
        val attributes: List<ProtoAttr>,
        val children: List<ProtoNode>,
    )
    private sealed interface ProtoNode {
        data class Elem(val element: ProtoElement) : ProtoNode
        data class Text(val text: String) : ProtoNode
    }

    fun isBinaryAxml(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 0x03.toByte() && bytes[1] == 0x00.toByte()

    fun convertProtoXmlToBinary(protoBytes: ByteArray): ByteArray {
        if (isBinaryAxml(protoBytes)) return protoBytes
        val rootNode = parseXmlNode(ProtoWireReader(protoBytes))
        val rootElem = (rootNode as? ProtoNode.Elem)?.element
            ?: error("Proto XML root is not an element")

        val doc = ResXmlDocument()
        val xmlRoot = doc.documentElement
        populateElement(xmlRoot, rootElem, emptyMap())
        doc.refresh()
        return doc.bytes
    }

    fun extractManifestInfo(protoBytes: ByteArray): AabManifestInfo? {
        return runCatching {
            val rootNode = parseXmlNode(ProtoWireReader(protoBytes))
            val rootElem = (rootNode as? ProtoNode.Elem)?.element ?: return null
            var pkg: String? = null
            var verName: String? = null
            var verCode: Long? = null
            var label: String? = null

            for (attr in rootElem.attributes) {
                when (attr.name) {
                    "package" -> pkg = attr.value.takeIf { it.isNotBlank() }
                    "versionName" -> verName = attr.value.takeIf { it.isNotBlank() }
                    "versionCode" -> {
                        verCode = when (val c = attr.compiledItem) {
                            is ProtoItemValue.Raw -> c.data.toLong()
                            else -> attr.value.toLongOrNull()
                        }
                    }
                }
            }
            val appElem = rootElem.children
                .filterIsInstance<ProtoNode.Elem>()
                .map { it.element }
                .firstOrNull { it.name == "application" }
            if (appElem != null) {
                val labelAttr = appElem.attributes.firstOrNull { it.name == "label" }
                if (labelAttr != null && labelAttr.compiledItem is ProtoItemValue.Str) {
                    label = labelAttr.compiledItem.value
                } else if (labelAttr != null && labelAttr.compiledItem == null && labelAttr.value.isNotBlank() && !labelAttr.value.startsWith("@")) {
                    label = labelAttr.value
                }
            }
            AabManifestInfo(pkg, verName, verCode, label)
        }.getOrNull()
    }

    private fun populateElement(
        target: ResXmlElement,
        source: ProtoElement,
        inheritedUriToPrefix: Map<String, String>,
    ) {
        val uriToPrefix = inheritedUriToPrefix.toMutableMap()
        for (ns in source.namespaces) {
            target.getOrCreateNamespace(ns.uri, ns.prefix)
            uriToPrefix[ns.uri] = ns.prefix
        }

        target.name = source.name
        if (source.namespaceUri.isNotEmpty()) {
            val prefix = uriToPrefix[source.namespaceUri] ?: ""
            target.setNamespace(source.namespaceUri, prefix)
        }

        for (attr in source.attributes) {
            val resAttr = target.newAttribute()
            resAttr.setName(attr.name, attr.resourceId)
            if (attr.namespaceUri.isNotEmpty()) {
                val prefix = uriToPrefix[attr.namespaceUri] ?: ""
                resAttr.setNamespace(attr.namespaceUri, prefix)
            }
            when (val compiled = attr.compiledItem) {
                is ProtoItemValue.Raw -> {
                    resAttr.valueType = compiled.valueType
                    resAttr.data = compiled.data
                }
                is ProtoItemValue.Str -> resAttr.setValueAsString(compiled.value)
                is ProtoItemValue.StyledStr -> resAttr.setValueAsString(compiled.value)
                is ProtoItemValue.FileRef -> resAttr.setValueAsString(compiled.path)
                null -> resAttr.setValueAsString(attr.value)
            }
        }

        for (child in source.children) {
            when (child) {
                is ProtoNode.Elem -> {
                    val childEl = target.newElement()
                    populateElement(childEl, child.element, uriToPrefix)
                }
                is ProtoNode.Text -> {
                    if (child.text.isNotEmpty()) {
                        target.newText().text = child.text
                    }
                }
            }
        }
    }

    private fun parseXmlNode(reader: ProtoWireReader): ProtoNode? {
        var elem: ProtoElement? = null
        var text: String? = null
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> elem = parseXmlElement(reader.readMessage())
                2 -> text = reader.readString()
                else -> reader.skipField(wire)
            }
        }
        return when {
            elem != null -> ProtoNode.Elem(elem)
            text != null -> ProtoNode.Text(text)
            else -> null
        }
    }

    private fun parseXmlElement(reader: ProtoWireReader): ProtoElement {
        val namespaces = mutableListOf<ProtoNs>()
        var nsUri = ""
        var name = ""
        val attributes = mutableListOf<ProtoAttr>()
        val children = mutableListOf<ProtoNode>()

        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> namespaces.add(parseXmlNamespace(reader.readMessage()))
                2 -> nsUri = reader.readString()
                3 -> name = reader.readString()
                4 -> attributes.add(parseXmlAttribute(reader.readMessage()))
                5 -> parseXmlNode(reader.readMessage())?.let { children.add(it) }
                else -> reader.skipField(wire)
            }
        }
        return ProtoElement(namespaces, nsUri, name, attributes, children)
    }

    private fun parseXmlNamespace(reader: ProtoWireReader): ProtoNs {
        var prefix = ""
        var uri = ""
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> prefix = reader.readString()
                2 -> uri = reader.readString()
                else -> reader.skipField(wire)
            }
        }
        return ProtoNs(prefix, uri)
    }

    private fun parseXmlAttribute(reader: ProtoWireReader): ProtoAttr {
        var nsUri = ""
        var name = ""
        var value = ""
        var resId = 0
        var compiledItem: ProtoItemValue? = null

        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> nsUri = reader.readString()
                2 -> name = reader.readString()
                3 -> value = reader.readString()
                5 -> resId = reader.readVarint32()
                6 -> compiledItem = AabProtoItemParser.parseItem(reader.readMessage())
                else -> reader.skipField(wire)
            }
        }
        return ProtoAttr(nsUri, name, value, resId, compiledItem)
    }
}
