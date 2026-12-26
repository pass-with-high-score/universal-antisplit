use std::collections::HashSet;

/// Binary Android XML (AXML) in-place sanitizer.
///
/// Parses the AXML StringPool and StartElement chunks so ONLY exact full-string entries
/// referenced as split attribute names or Play split <meta-data> names are neutralized.
/// Package names, class names, and labels containing "split" (e.g. `org.demo.splitbill`)
/// are never modified.

const RES_XML_TYPE: u16 = 0x0003;
const RES_STRING_POOL_TYPE: u16 = 0x0001;
const RES_XML_START_ELEMENT_TYPE: u16 = 0x0102;
const FLAG_UTF8: u32 = 1 << 8;
const TYPE_STRING: u8 = 0x03;

const ATTR_REPLACEMENTS: &[(&[u8], &[u8])] = &[
    (b"requiredSplitTypes", b"__req_SplitTypes__"),
    (b"isSplitRequired", b"__isSplitReq___"),
    (b"configForSplit", b"__cfgForSplit_"),
    (b"isFeatureSplit", b"__isFeatSplit_"),
    (b"isolatedSplits", b"__isolated_spt"),
    (b"splitTypes", b"__sptTypes"),
    (b"split", b"__spt"),
];

const METADATA_REPLACEMENTS: &[(&[u8], &[u8])] = &[
    (
        b"com.android.vending.splits.required",
        b"com.android.vending.splits.merged__",
    ),
    (b"com.android.vending.splits", b"com.android.vending.merged"),
];

#[inline]
fn read_u16(buf: &[u8], offset: usize) -> u16 {
    u16::from_le_bytes([buf[offset], buf[offset + 1]])
}

#[inline]
fn read_u32(buf: &[u8], offset: usize) -> u32 {
    u32::from_le_bytes([
        buf[offset],
        buf[offset + 1],
        buf[offset + 2],
        buf[offset + 3],
    ])
}

pub fn sanitize_axml(data: &[u8]) -> Vec<u8> {
    let mut buffer = data.to_vec();

    // Minimum AXML header: 2 bytes type (0x0003), 2 bytes header size (0x0008), 4 bytes file size
    if buffer.len() < 8 || read_u16(&buffer, 0) != RES_XML_TYPE {
        return buffer;
    }
    let root_hdr_size = read_u16(&buffer, 2) as usize;
    if root_hdr_size < 8 || root_hdr_size >= buffer.len() {
        return buffer;
    }

    // Locate StringPool and collect attribute-name / string-value indices used in StartElement chunks.
    let mut sp_offset: Option<usize> = None;
    let mut attr_name_indices = HashSet::new();
    let mut attr_str_value_indices = HashSet::new();

    let mut pos = root_hdr_size;
    while pos + 8 <= buffer.len() {
        let chunk_type = read_u16(&buffer, pos);
        let chunk_hdr_size = read_u16(&buffer, pos + 2) as usize;
        let chunk_size = read_u32(&buffer, pos + 4) as usize;
        if chunk_size < 8 || pos + chunk_size > buffer.len() {
            break;
        }

        if chunk_type == RES_STRING_POOL_TYPE && sp_offset.is_none() {
            sp_offset = Some(pos);
        } else if chunk_type == RES_XML_START_ELEMENT_TYPE && chunk_hdr_size + 20 <= chunk_size {
            let ext = pos + chunk_hdr_size;
            let attr_start = read_u16(&buffer, ext + 8) as usize;
            let attr_size = read_u16(&buffer, ext + 10) as usize;
            let attr_count = read_u16(&buffer, ext + 12) as usize;

            if attr_size >= 20 {
                for a in 0..attr_count {
                    let attr_off = ext + attr_start + a * attr_size;
                    if attr_off + 20 > pos + chunk_size {
                        break;
                    }
                    let name_idx = read_u32(&buffer, attr_off + 4);
                    attr_name_indices.insert(name_idx);

                    let raw_val_idx = read_u32(&buffer, attr_off + 8);
                    if raw_val_idx != 0xFFFFFFFF {
                        attr_str_value_indices.insert(raw_val_idx);
                    }
                    let val_type = buffer[attr_off + 15];
                    if val_type == TYPE_STRING {
                        let data_idx = read_u32(&buffer, attr_off + 16);
                        attr_str_value_indices.insert(data_idx);
                    }
                }
            }
        }

        pos += chunk_size;
    }

    let Some(sp_off) = sp_offset else {
        return buffer;
    };

    sanitize_string_pool(&mut buffer, sp_off, &attr_name_indices, &attr_str_value_indices);
    buffer
}

fn sanitize_string_pool(
    buffer: &mut [u8],
    sp_off: usize,
    attr_name_indices: &HashSet<u32>,
    attr_str_value_indices: &HashSet<u32>,
) {
    if sp_off + 28 > buffer.len() {
        return;
    }
    let chunk_size = read_u32(buffer, sp_off + 4) as usize;
    if sp_off + chunk_size > buffer.len() {
        return;
    }
    let string_count = read_u32(buffer, sp_off + 8) as usize;
    let flags = read_u32(buffer, sp_off + 16);
    let strings_start = read_u32(buffer, sp_off + 20) as usize;
    let is_utf8 = (flags & FLAG_UTF8) != 0;

    let strings_base = sp_off + strings_start;
    let sp_end = sp_off + chunk_size;
    if strings_base >= sp_end {
        return;
    }

    for idx in 0..string_count {
        let idx_u32 = idx as u32;
        let is_attr_name = attr_name_indices.contains(&idx_u32);
        let is_attr_val = attr_str_value_indices.contains(&idx_u32);
        if !is_attr_name && !is_attr_val {
            continue;
        }

        let off_pos = sp_off + 28 + idx * 4;
        if off_pos + 4 > sp_end {
            break;
        }
        let str_off = strings_base + read_u32(buffer, off_pos) as usize;
        if str_off >= sp_end {
            continue;
        }

        let replacements = if is_attr_name {
            ATTR_REPLACEMENTS
        } else {
            METADATA_REPLACEMENTS
        };

        if is_utf8 {
            if let Some((data_start, byte_len)) = parse_utf8_entry(buffer, str_off, sp_end) {
                for &(target, replacement) in replacements {
                    debug_assert_eq!(target.len(), replacement.len());
                    if byte_len == target.len() && &buffer[data_start..data_start + byte_len] == target {
                        buffer[data_start..data_start + byte_len].copy_from_slice(replacement);
                        break;
                    }
                }
            }
        } else if let Some((data_start, char_len)) = parse_utf16_entry(buffer, str_off, sp_end) {
            for &(target, replacement) in replacements {
                debug_assert_eq!(target.len(), replacement.len());
                if char_len == target.len() {
                    let utf16_target = to_utf16le(target);
                    let byte_len = utf16_target.len();
                    if data_start + byte_len <= sp_end
                        && &buffer[data_start..data_start + byte_len] == utf16_target.as_slice()
                    {
                        let utf16_replacement = to_utf16le(replacement);
                        buffer[data_start..data_start + byte_len].copy_from_slice(&utf16_replacement);
                        break;
                    }
                }
            }
        }
    }
}

/// Parses an AXML UTF-8 string pool entry: [char_len (1-2 bytes)] [byte_len (1-2 bytes)] [utf8 bytes] [0x00]
fn parse_utf8_entry(buf: &[u8], start: usize, limit: usize) -> Option<(usize, usize)> {
    let mut p = start;
    if p >= limit {
        return None;
    }
    let first = buf[p];
    p += if (first & 0x80) != 0 { 2 } else { 1 };
    if p >= limit {
        return None;
    }
    let byte_len = if (buf[p] & 0x80) != 0 {
        if p + 1 >= limit {
            return None;
        }
        let len = (((buf[p] & 0x7F) as usize) << 8) | (buf[p + 1] as usize);
        p += 2;
        len
    } else {
        let len = buf[p] as usize;
        p += 1;
        len
    };
    if p + byte_len > limit {
        return None;
    }
    Some((p, byte_len))
}

/// Parses an AXML UTF-16LE string pool entry: [char_len (2-4 bytes)] [utf16le bytes] [0x0000]
fn parse_utf16_entry(buf: &[u8], start: usize, limit: usize) -> Option<(usize, usize)> {
    if start + 2 > limit {
        return None;
    }
    let first = read_u16(buf, start);
    let (data_start, char_len) = if (first & 0x8000) != 0 {
        if start + 4 > limit {
            return None;
        }
        let second = read_u16(buf, start + 2);
        let len = (((first & 0x7FFF) as usize) << 16) | (second as usize);
        (start + 4, len)
    } else {
        (start + 2, first as usize)
    };
    if data_start + char_len * 2 > limit {
        return None;
    }
    Some((data_start, char_len))
}

fn to_utf16le(bytes: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(b);
        out.push(0x00);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn build_utf16_axml(strings: &[&str], attr_names: &[u32], attr_vals: &[u32]) -> Vec<u8> {
        // Build StringPool
        let mut str_bytes = Vec::new();
        let mut offsets = Vec::new();
        for s in strings {
            offsets.push(str_bytes.len() as u32);
            let len = s.len() as u16;
            str_bytes.extend_from_slice(&len.to_le_bytes());
            str_bytes.extend_from_slice(&to_utf16le(s.as_bytes()));
            str_bytes.extend_from_slice(&0u16.to_le_bytes());
        }
        while str_bytes.len() % 4 != 0 {
            str_bytes.push(0);
        }
        let strings_start = 28 + strings.len() * 4;
        let sp_size = strings_start + str_bytes.len();

        let mut sp = Vec::new();
        sp.extend_from_slice(&RES_STRING_POOL_TYPE.to_le_bytes());
        sp.extend_from_slice(&28u16.to_le_bytes());
        sp.extend_from_slice(&(sp_size as u32).to_le_bytes());
        sp.extend_from_slice(&(strings.len() as u32).to_le_bytes());
        sp.extend_from_slice(&0u32.to_le_bytes()); // styleCount
        sp.extend_from_slice(&0u32.to_le_bytes()); // flags = UTF-16
        sp.extend_from_slice(&(strings_start as u32).to_le_bytes());
        sp.extend_from_slice(&0u32.to_le_bytes()); // stylesStart
        for off in offsets {
            sp.extend_from_slice(&off.to_le_bytes());
        }
        sp.extend_from_slice(&str_bytes);

        // Build StartElement chunk with attributes
        let attr_count = attr_names.len();
        let start_el_size = 16 + 20 + attr_count * 20;
        let mut el = Vec::new();
        el.extend_from_slice(&RES_XML_START_ELEMENT_TYPE.to_le_bytes());
        el.extend_from_slice(&16u16.to_le_bytes());
        el.extend_from_slice(&(start_el_size as u32).to_le_bytes());
        el.extend_from_slice(&1u32.to_le_bytes()); // lineNumber
        el.extend_from_slice(&0xFFFFFFFFu32.to_le_bytes()); // comment
        // StartElementExt (20 bytes)
        el.extend_from_slice(&0xFFFFFFFFu32.to_le_bytes()); // ns
        el.extend_from_slice(&0u32.to_le_bytes()); // name
        el.extend_from_slice(&20u16.to_le_bytes()); // attrStart
        el.extend_from_slice(&20u16.to_le_bytes()); // attrSize
        el.extend_from_slice(&(attr_count as u16).to_le_bytes());
        el.extend_from_slice(&0u16.to_le_bytes()); // idIndex
        el.extend_from_slice(&0u16.to_le_bytes()); // classIndex
        el.extend_from_slice(&0u16.to_le_bytes()); // styleIndex
        for i in 0..attr_count {
            el.extend_from_slice(&0xFFFFFFFFu32.to_le_bytes()); // ns
            el.extend_from_slice(&attr_names[i].to_le_bytes()); // name
            el.extend_from_slice(&attr_vals[i].to_le_bytes()); // rawValue
            el.extend_from_slice(&8u16.to_le_bytes()); // value.size
            el.push(0); // res0
            el.push(TYPE_STRING); // value.dataType
            el.extend_from_slice(&attr_vals[i].to_le_bytes()); // value.data
        }

        let total = 8 + sp.len() + el.len();
        let mut axml = Vec::new();
        axml.extend_from_slice(&RES_XML_TYPE.to_le_bytes());
        axml.extend_from_slice(&8u16.to_le_bytes());
        axml.extend_from_slice(&(total as u32).to_le_bytes());
        axml.extend_from_slice(&sp);
        axml.extend_from_slice(&el);
        axml
    }

    #[test]
    fn test_preserves_package_name_with_split_and_neutralizes_attrs() {
        let strings = [
            "manifest",
            "package",
            "org.demo.splitbill",
            "split",
            "isSplitRequired",
            "com.android.vending.splits.required",
            "name",
        ];
        // Attributes: package="org.demo.splitbill", split="...", isSplitRequired="...", name="com.android.vending.splits.required"
        let axml = build_utf16_axml(&strings, &[1, 3, 4, 6], &[2, 2, 2, 5]);
        let sanitized = sanitize_axml(&axml);

        // Package name must remain untouched
        assert!(sanitized.windows(to_utf16le(b"org.demo.splitbill").len()).any(|w| w == to_utf16le(b"org.demo.splitbill").as_slice()));
        // Attribute names and vending metadata must be neutralized
        assert!(sanitized.windows(to_utf16le(b"__spt").len()).any(|w| w == to_utf16le(b"__spt").as_slice()));
        assert!(sanitized.windows(to_utf16le(b"__isSplitReq___").len()).any(|w| w == to_utf16le(b"__isSplitReq___").as_slice()));
        assert!(sanitized.windows(to_utf16le(b"com.android.vending.splits.merged__").len()).any(|w| w == to_utf16le(b"com.android.vending.splits.merged__").as_slice()));
    }
}
