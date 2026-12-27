package app.pwhs.universalantisplit.engine.aab

import com.reandroid.arsc.chunk.PackageBlock
import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.container.SpecTypePair
import com.reandroid.arsc.value.Entry
import com.reandroid.arsc.value.ResConfig
import com.reandroid.arsc.value.ValueType

data class ConvertedResourceTable(
    val arscBytes: ByteArray,
    val protoXmlPaths: Set<String>,
    val tableBlock: TableBlock,
)

/**
 * Converts protobuf `aapt.pb.ResourceTable` (`resources.pb` inside `.aab`)
 * into standard binary `resources.arsc` using ARSCLib's [TableBlock].
 */
object AabResourceTableConverter {

    fun convert(resourcesPbList: List<ByteArray>): ConvertedResourceTable {
        val tableBlock = TableBlock()
        val protoXmlPaths = mutableSetOf<String>()

        for (pbBytes in resourcesPbList) {
            parseResourceTable(ProtoWireReader(pbBytes), tableBlock, protoXmlPaths)
        }

        tableBlock.refresh()
        return ConvertedResourceTable(
            arscBytes = tableBlock.bytes,
            protoXmlPaths = protoXmlPaths,
            tableBlock = tableBlock,
        )
    }

    private fun parseResourceTable(
        reader: ProtoWireReader,
        tableBlock: TableBlock,
        protoXmlPaths: MutableSet<String>,
    ) {
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                2 -> parsePackage(reader.readMessage(), tableBlock, protoXmlPaths)
                else -> reader.skipField(wire)
            }
        }
    }

    private fun parsePackage(
        reader: ProtoWireReader,
        tableBlock: TableBlock,
        protoXmlPaths: MutableSet<String>,
    ) {
        var pkgId = 0x7F
        var pkgName = ""
        val typeReaders = mutableListOf<ProtoWireReader>()

        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> pkgId = parseSimpleId(reader.readMessage(), defaultId = 0x7F)
                2 -> pkgName = reader.readString()
                3 -> typeReaders.add(reader.readMessage())
                else -> reader.skipField(wire)
            }
        }

        val pkgBlock = tableBlock.getOrCreatePackage(pkgId, pkgName)
        for (typeReader in typeReaders) {
            parseType(typeReader, pkgBlock, tableBlock, protoXmlPaths)
        }
    }

    private fun parseType(
        reader: ProtoWireReader,
        pkgBlock: PackageBlock,
        tableBlock: TableBlock,
        protoXmlPaths: MutableSet<String>,
    ) {
        var typeId = 1
        var typeName = ""
        val entryReaders = mutableListOf<ProtoWireReader>()

        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> typeId = parseSimpleId(reader.readMessage())
                2 -> typeName = reader.readString()
                3 -> entryReaders.add(reader.readMessage())
                else -> reader.skipField(wire)
            }
        }

        // Binary resources.arsc does not include styleable or macro types
        if (typeName == "styleable" || typeName == "macro") {
            return
        }

        val specTypePair = pkgBlock.getOrCreateSpecTypePair(typeId, typeName)
        for (entryReader in entryReaders) {
            parseEntry(entryReader, specTypePair, tableBlock, protoXmlPaths)
        }
    }

    private fun parseSimpleId(reader: ProtoWireReader, defaultId: Int = 0): Int {
        var id = defaultId
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> id = reader.readVarint32()
                else -> reader.skipField(wire)
            }
        }
        return id
    }

    private fun parseEntry(
        reader: ProtoWireReader,
        specTypePair: SpecTypePair,
        tableBlock: TableBlock,
        protoXmlPaths: MutableSet<String>,
    ) {
        var entryId = 0
        var entryName = ""
        var isPublic = false
        val configValueReaders = mutableListOf<ProtoWireReader>()

        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> entryId = parseSimpleId(reader.readMessage())
                2 -> entryName = reader.readString()
                3 -> isPublic = parseVisibilityIsPublic(reader.readMessage())
                6 -> configValueReaders.add(reader.readMessage())
                else -> reader.skipField(wire)
            }
        }

        for (cvReader in configValueReaders) {
            parseConfigValue(cvReader, specTypePair, entryId, entryName, isPublic, tableBlock, protoXmlPaths)
        }
    }

    private fun parseVisibilityIsPublic(reader: ProtoWireReader): Boolean {
        var level = 0
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> level = reader.readVarint32() // 2 == PUBLIC
                else -> reader.skipField(wire)
            }
        }
        return level == 2
    }

    private fun parseConfigValue(
        reader: ProtoWireReader,
        specTypePair: SpecTypePair,
        entryId: Int,
        entryName: String,
        isPublic: Boolean,
        tableBlock: TableBlock,
        protoXmlPaths: MutableSet<String>,
    ) {
        var config = ResConfig()
        var valueReader: ProtoWireReader? = null

        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> config = AabConfigParser.parse(reader.readMessage())
                2 -> valueReader = reader.readMessage()
                else -> reader.skipField(wire)
            }
        }

        val vr = valueReader ?: return
        val typeBlock = specTypePair.getOrCreateTypeBlock(config)
        val entry = typeBlock.getOrCreateEntry(entryId)
        parseValue(vr, entry, entryName, isPublic, tableBlock, protoXmlPaths)
    }

    private fun parseValue(
        reader: ProtoWireReader,
        entry: Entry,
        entryName: String,
        isPublic: Boolean,
        tableBlock: TableBlock,
        protoXmlPaths: MutableSet<String>,
    ) {
        var isWeak = false
        var item: ProtoItemValue? = null
        var compoundReader: ProtoWireReader? = null

        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                3 -> isWeak = reader.readBool()
                4 -> item = AabProtoItemParser.parseItem(reader.readMessage())
                5 -> compoundReader = reader.readMessage()
                else -> reader.skipField(wire)
            }
        }

        if (item != null) {
            applyItemToEntry(entry, item, tableBlock, protoXmlPaths)
        } else if (compoundReader != null) {
            AabCompoundValueParser.parse(compoundReader, entry, tableBlock, protoXmlPaths)
        } else {
            return
        }

        entry.setName(entryName, true)
        entry.header?.let { hdr ->
            if (isPublic) hdr.setPublic(true)
            if (isWeak) hdr.setWeak(true)
        }
    }

    private fun applyItemToEntry(
        entry: Entry,
        item: ProtoItemValue,
        tableBlock: TableBlock,
        protoXmlPaths: MutableSet<String>,
    ) {
        when (item) {
            is ProtoItemValue.Raw -> entry.setValueAsRaw(item.valueType, item.data)
            is ProtoItemValue.Str -> entry.setValueAsString(item.value)
            is ProtoItemValue.StyledStr -> {
                val ts = tableBlock.stringPool.getOrCreate(item.value)
                if (item.spans.isNotEmpty()) {
                    val style = ts.getOrCreateStyle()
                    for (span in item.spans) {
                        style.add(span.tag, span.firstChar, span.lastChar)
                    }
                }
                entry.setValueAsRaw(ValueType.STRING, ts.index)
            }
            is ProtoItemValue.FileRef -> {
                if (item.isProtoXml) {
                    protoXmlPaths.add(item.path)
                }
                entry.setValueAsString(item.path)
            }
        }
    }
}
