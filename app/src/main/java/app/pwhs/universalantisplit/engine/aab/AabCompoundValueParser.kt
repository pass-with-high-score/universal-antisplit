package app.pwhs.universalantisplit.engine.aab

import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.value.Entry
import com.reandroid.arsc.value.ResValueMap
import com.reandroid.arsc.value.ValueType

/**
 * Decodes `aapt.pb.CompoundValue` messages (Attribute, Style, Array, Plural)
 * into ARSCLib [Entry] map values.
 */
internal object AabCompoundValueParser {

    private const val ATTR_TYPE_ID = 0x01000000
    private const val ATTR_MIN_ID = 0x01000001
    private const val ATTR_MAX_ID = 0x01000002

    private const val PLURAL_OTHER_ID = 0x01000004
    private const val PLURAL_ZERO_ID = 0x01000005
    private const val PLURAL_ONE_ID = 0x01000006
    private const val PLURAL_TWO_ID = 0x01000007
    private const val PLURAL_FEW_ID = 0x01000008
    private const val PLURAL_MANY_ID = 0x01000009

    fun parse(
        reader: ProtoWireReader,
        entry: Entry,
        tableBlock: TableBlock,
        protoXmlPaths: MutableSet<String>,
    ) {
        entry.ensureComplex(true)
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> parseAttribute(reader.readMessage(), entry)
                2 -> parseStyle(reader.readMessage(), entry, tableBlock, protoXmlPaths)
                4 -> parseArray(reader.readMessage(), entry, tableBlock, protoXmlPaths)
                5 -> parsePlural(reader.readMessage(), entry, tableBlock, protoXmlPaths)
                else -> reader.skipField(wire)
            }
        }
    }

    private fun applyItemToMapValue(
        mapItem: ResValueMap,
        item: ProtoItemValue,
        tableBlock: TableBlock,
        protoXmlPaths: MutableSet<String>,
    ) {
        when (item) {
            is ProtoItemValue.Raw -> {
                mapItem.valueType = item.valueType
                mapItem.data = item.data
            }
            is ProtoItemValue.Str -> mapItem.setValueAsString(item.value)
            is ProtoItemValue.StyledStr -> {
                val ts = tableBlock.stringPool.getOrCreate(item.value)
                if (item.spans.isNotEmpty()) {
                    val style = ts.getOrCreateStyle()
                    for (span in item.spans) {
                        style.add(span.tag, span.firstChar, span.lastChar)
                    }
                }
                mapItem.valueType = ValueType.STRING
                mapItem.data = ts.index
            }
            is ProtoItemValue.FileRef -> {
                if (item.isProtoXml) {
                    protoXmlPaths.add(item.path)
                }
                mapItem.setValueAsString(item.path)
            }
        }
    }

    private fun parseAttribute(reader: ProtoWireReader, entry: Entry) {
        var formatFlags = 0
        var minInt = Int.MIN_VALUE
        var maxInt = Int.MAX_VALUE
        val symbols = mutableListOf<Triple<Int, Int, Int>>()

        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> formatFlags = reader.readVarint32()
                2 -> minInt = reader.readVarint32()
                3 -> maxInt = reader.readVarint32()
                4 -> symbols.add(parseAttrSymbol(reader.readMessage()))
                else -> reader.skipField(wire)
            }
        }

        val values = entry.resTableMapEntry.value
        val typeItem = values.createNext()
        typeItem.nameId = ATTR_TYPE_ID
        typeItem.valueType = ValueType.DEC
        typeItem.data = formatFlags

        if (minInt != Int.MIN_VALUE) {
            val minItem = values.createNext()
            minItem.nameId = ATTR_MIN_ID
            minItem.valueType = ValueType.DEC
            minItem.data = minInt
        }
        if (maxInt != Int.MAX_VALUE) {
            val maxItem = values.createNext()
            maxItem.nameId = ATTR_MAX_ID
            maxItem.valueType = ValueType.DEC
            maxItem.data = maxInt
        }
        for ((symId, symVal, symType) in symbols) {
            val item = values.createNext()
            item.nameId = symId
            item.valueType = if (symType == 0x11) ValueType.HEX else ValueType.DEC
            item.data = symVal
        }
    }

    private fun parseAttrSymbol(reader: ProtoWireReader): Triple<Int, Int, Int> {
        var symId = 0
        var symVal = 0
        var symType = 0x10
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                3 -> symId = AabProtoItemParser.parseReference(reader.readMessage()).data
                4 -> symVal = reader.readVarint32()
                5 -> symType = reader.readVarint32()
                else -> reader.skipField(wire)
            }
        }
        return Triple(symId, symVal, symType)
    }

    private fun parseStyle(
        reader: ProtoWireReader,
        entry: Entry,
        tableBlock: TableBlock,
        protoXmlPaths: MutableSet<String>,
    ) {
        val mapEntry = entry.resTableMapEntry
        val values = mapEntry.value

        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> mapEntry.parentId = AabProtoItemParser.parseReference(reader.readMessage()).data
                3 -> {
                    val se = reader.readMessage()
                    var keyId = 0
                    var itemVal: ProtoItemValue? = null
                    while (se.hasRemaining) {
                        val st = se.readTag()
                        val sf = ProtoWireReader.fieldNumber(st)
                        val sw = ProtoWireReader.wireType(st)
                        when (sf) {
                            3 -> keyId = AabProtoItemParser.parseReference(se.readMessage()).data
                            4 -> itemVal = AabProtoItemParser.parseItem(se.readMessage())
                            else -> se.skipField(sw)
                        }
                    }
                    if (itemVal != null) {
                        val mapItem = values.createNext()
                        mapItem.nameId = keyId
                        applyItemToMapValue(mapItem, itemVal, tableBlock, protoXmlPaths)
                    }
                }
                else -> reader.skipField(wire)
            }
        }
    }

    private fun parseArray(
        reader: ProtoWireReader,
        entry: Entry,
        tableBlock: TableBlock,
        protoXmlPaths: MutableSet<String>,
    ) {
        val values = entry.resTableMapEntry.value
        var index = 1
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> {
                    val elemReader = reader.readMessage()
                    var itemVal: ProtoItemValue? = null
                    while (elemReader.hasRemaining) {
                        val et = elemReader.readTag()
                        val ef = ProtoWireReader.fieldNumber(et)
                        val ew = ProtoWireReader.wireType(et)
                        when (ef) {
                            3 -> itemVal = AabProtoItemParser.parseItem(elemReader.readMessage())
                            else -> elemReader.skipField(ew)
                        }
                    }
                    if (itemVal != null) {
                        val mapItem = values.createNext()
                        mapItem.setArrayIndex(index++)
                        applyItemToMapValue(mapItem, itemVal, tableBlock, protoXmlPaths)
                    }
                }
                else -> reader.skipField(wire)
            }
        }
    }

    private fun parsePlural(
        reader: ProtoWireReader,
        entry: Entry,
        tableBlock: TableBlock,
        protoXmlPaths: MutableSet<String>,
    ) {
        val values = entry.resTableMapEntry.value
        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> {
                    val pr = reader.readMessage()
                    var arity = 5
                    var itemVal: ProtoItemValue? = null
                    while (pr.hasRemaining) {
                        val pt = pr.readTag()
                        val pf = ProtoWireReader.fieldNumber(pt)
                        val pw = ProtoWireReader.wireType(pt)
                        when (pf) {
                            3 -> arity = pr.readVarint32()
                            4 -> itemVal = AabProtoItemParser.parseItem(pr.readMessage())
                            else -> pr.skipField(pw)
                        }
                    }
                    if (itemVal != null) {
                        val mapItem = values.createNext()
                        mapItem.nameId = when (arity) {
                            0 -> PLURAL_ZERO_ID
                            1 -> PLURAL_ONE_ID
                            2 -> PLURAL_TWO_ID
                            3 -> PLURAL_FEW_ID
                            4 -> PLURAL_MANY_ID
                            else -> PLURAL_OTHER_ID
                        }
                        applyItemToMapValue(mapItem, itemVal, tableBlock, protoXmlPaths)
                    }
                }
                else -> reader.skipField(wire)
            }
        }
    }
}
