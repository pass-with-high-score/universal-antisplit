package app.pwhs.universalantisplit.engine.aab

import com.reandroid.arsc.value.ResConfig

/**
 * Decodes Android `aapt.pb.Configuration` protobuf messages into ARSCLib [ResConfig].
 * Field numbers follow AOSP `frameworks/base/tools/aapt2/Configuration.proto`.
 */
internal object AabConfigParser {

    fun parse(reader: ProtoWireReader): ResConfig {
        val config = ResConfig()
        var layoutDir = 0
        var screenSize = 0
        var screenLong = 0
        var screenRound = 0
        var wideColor = 0
        var hdr = 0
        var uiModeType = 0
        var uiModeNight = 0
        var keysHidden = 0
        var navHidden = 0

        while (reader.hasRemaining) {
            val tag = reader.readTag()
            val field = ProtoWireReader.fieldNumber(tag)
            val wire = ProtoWireReader.wireType(tag)
            when (field) {
                1 -> config.mcc = reader.readVarint32()
                2 -> config.mnc = reader.readVarint32()
                3 -> applyLocale(config, reader.readString())
                4 -> layoutDir = reader.readVarint32()
                5 -> config.screenWidth = reader.readVarint32()
                6 -> config.screenHeight = reader.readVarint32()
                7 -> config.screenWidthDp = reader.readVarint32()
                8 -> config.screenHeightDp = reader.readVarint32()
                9 -> config.smallestScreenWidthDp = reader.readVarint32()
                10 -> screenSize = reader.readVarint32()
                11 -> screenLong = reader.readVarint32()
                12 -> screenRound = reader.readVarint32()
                13 -> wideColor = reader.readVarint32()
                14 -> hdr = reader.readVarint32()
                15 -> config.setOrientation(reader.readVarint32())
                16 -> uiModeType = reader.readVarint32()
                17 -> uiModeNight = reader.readVarint32()
                18 -> config.setDensity(reader.readVarint32())
                19 -> config.setTouchscreen(reader.readVarint32())
                20 -> keysHidden = reader.readVarint32()
                21 -> config.setKeyboard(reader.readVarint32())
                22 -> navHidden = reader.readVarint32()
                23 -> config.setNavigation(reader.readVarint32())
                24 -> config.sdkVersion = reader.readVarint32()
                25 -> reader.skipField(wire) // product string (not part of binary ResConfig)
                26 -> config.setGenderValue(reader.readVarint32())
                else -> reader.skipField(wire)
            }
        }

        // Pack bitfields into ResConfig
        val screenLayout = (screenSize and 0x0F) or
            ((screenLong and 0x03) shl 4) or
            ((layoutDir and 0x03) shl 6)
        if (screenLayout != 0) {
            config.screenLayout = screenLayout
        }

        if (screenRound != 0) {
            config.screenLayout2 = screenRound and 0x03
        }

        val colorMode = (wideColor and 0x03) or ((hdr and 0x03) shl 2)
        if (colorMode != 0) {
            config.colorMode = colorMode
        }

        val uiMode = (uiModeType and 0x0F) or ((uiModeNight and 0x03) shl 4)
        if (uiMode != 0) {
            config.uiMode = uiMode
        }

        val inputFlags = (keysHidden and 0x03) or ((navHidden and 0x03) shl 2)
        if (inputFlags != 0) {
            config.setInputFlags(inputFlags)
        }

        return config
    }

    private fun applyLocale(config: ResConfig, bcp47: String) {
        if (bcp47.isBlank()) return
        // BCP-47 tags from aapt2 look like "en", "en-US", "zh-Hans-CN", "es-419", "sr-Latn"
        val parts = bcp47.split("-")
        if (parts.isEmpty()) return

        config.setLanguage(parts[0])
        for (i in 1 until parts.size) {
            val part = parts[i]
            when {
                part.length == 4 && part[0].isUpperCase() -> config.setLocaleScript(part)
                part.length == 2 && part.all { it.isLetter() } -> config.setRegion(part.uppercase())
                part.length == 3 && part.all { it.isDigit() } -> config.setRegion(part)
                part.length in 5..8 -> config.setLocaleVariant(part)
            }
        }
    }
}
