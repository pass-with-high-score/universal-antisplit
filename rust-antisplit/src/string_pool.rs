use std::collections::HashMap;

const RES_STRING_POOL_TYPE: u16 = 0x0001;
pub const FLAG_UTF8: u32 = 1 << 8;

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

/// Raw representation of an Android StringPool, maintaining raw bytes
/// to prevent panics or corruptions with CESU-8 / surrogate emoji encodings.
#[derive(Clone, Debug, Default)]
pub struct RawStringPool {
    pub flags: u32,
    pub strings: Vec<Vec<u8>>,
    pub styles: Vec<Vec<u8>>,
}

impl RawStringPool {
    pub fn parse(data: &[u8], offset: usize) -> Result<(Self, usize), String> {
        if offset + 28 > data.len() {
            return Err("StringPool offset out of bounds".to_string());
        }
        let chunk_size = read_u32(data, offset + 4) as usize;
        if offset + chunk_size > data.len() {
            return Err("StringPool chunk_size out of bounds".to_string());
        }
        let string_count = read_u32(data, offset + 8) as usize;
        let style_count = read_u32(data, offset + 12) as usize;
        let flags = read_u32(data, offset + 16);
        let strings_start = read_u32(data, offset + 20) as usize;
        let styles_start = read_u32(data, offset + 24) as usize;

        let mut string_offsets = Vec::with_capacity(string_count);
        for i in 0..string_count {
            let pos = offset + 28 + i * 4;
            if pos + 4 > data.len() {
                return Err("StringPool string offset out of bounds".to_string());
            }
            string_offsets.push(read_u32(data, pos) as usize);
        }

        let mut style_offsets = Vec::with_capacity(style_count);
        let style_offset_base = offset + 28 + string_count * 4;
        for i in 0..style_count {
            let pos = style_offset_base + i * 4;
            if pos + 4 > data.len() {
                return Err("StringPool style offset out of bounds".to_string());
            }
            style_offsets.push(read_u32(data, pos) as usize);
        }

        let strings_data_base = offset + strings_start;
        let mut strings = Vec::with_capacity(string_count);
        for i in 0..string_count {
            let start = strings_data_base + string_offsets[i];
            let end = if i + 1 < string_count {
                strings_data_base + string_offsets[i + 1]
            } else if style_count > 0 {
                offset + styles_start
            } else {
                offset + chunk_size
            };
            if start > data.len() || end > data.len() || start > end {
                return Err("StringPool string entry out of bounds".to_string());
            }
            strings.push(data[start..end].to_vec());
        }

        let mut styles = Vec::with_capacity(style_count);
        if style_count > 0 && styles_start > 0 {
            let styles_data_base = offset + styles_start;
            for i in 0..style_count {
                let start = styles_data_base + style_offsets[i];
                let end = if i + 1 < style_count {
                    styles_data_base + style_offsets[i + 1]
                } else {
                    offset + chunk_size
                };
                if start <= data.len() && end <= data.len() && start <= end {
                    styles.push(data[start..end].to_vec());
                }
            }
        }

        Ok((
            Self {
                flags,
                strings,
                styles,
            },
            chunk_size,
        ))
    }

    pub fn serialize(&self) -> Vec<u8> {
        let string_count = self.strings.len();
        let style_count = self.styles.len();
        let header_size = 28;

        let offsets_size = string_count * 4 + style_count * 4;
        let strings_start = header_size + offsets_size;

        let mut strings_buf = Vec::new();
        let mut string_offsets = Vec::with_capacity(string_count);
        for s in &self.strings {
            string_offsets.push(strings_buf.len() as u32);
            strings_buf.extend_from_slice(s);
        }

        while strings_buf.len() % 4 != 0 {
            strings_buf.push(0x00);
        }

        let styles_start = if style_count > 0 {
            strings_start + strings_buf.len()
        } else {
            0
        };

        let mut styles_buf = Vec::new();
        let mut style_offsets = Vec::with_capacity(style_count);
        for s in &self.styles {
            style_offsets.push(styles_buf.len() as u32);
            styles_buf.extend_from_slice(s);
        }
        while styles_buf.len() % 4 != 0 {
            styles_buf.push(0x00);
        }

        let total_size = strings_start + strings_buf.len() + styles_buf.len();

        let mut out = Vec::with_capacity(total_size);
        out.extend_from_slice(&RES_STRING_POOL_TYPE.to_le_bytes());
        out.extend_from_slice(&(header_size as u16).to_le_bytes());
        out.extend_from_slice(&(total_size as u32).to_le_bytes());
        out.extend_from_slice(&(string_count as u32).to_le_bytes());
        out.extend_from_slice(&(style_count as u32).to_le_bytes());
        out.extend_from_slice(&self.flags.to_le_bytes());
        out.extend_from_slice(&(strings_start as u32).to_le_bytes());
        out.extend_from_slice(&(styles_start as u32).to_le_bytes());

        for off in string_offsets {
            out.extend_from_slice(&off.to_le_bytes());
        }
        for off in style_offsets {
            out.extend_from_slice(&off.to_le_bytes());
        }
        out.extend_from_slice(&strings_buf);
        out.extend_from_slice(&styles_buf);

        out
    }

    /// Merges an incoming string pool, returning mapping of incoming_idx -> new_idx.
    pub fn merge(&mut self, incoming: &RawStringPool) -> HashMap<u32, u32> {
        let mut index_map = HashMap::with_capacity(incoming.strings.len());
        let mut existing_map: HashMap<Vec<u8>, u32> = HashMap::with_capacity(self.strings.len());
        for (i, s) in self.strings.iter().enumerate() {
            existing_map.entry(s.clone()).or_insert(i as u32);
        }

        for (incoming_idx, s) in incoming.strings.iter().enumerate() {
            if let Some(&exist_idx) = existing_map.get(s) {
                index_map.insert(incoming_idx as u32, exist_idx);
            } else {
                let new_idx = self.strings.len() as u32;
                self.strings.push(s.clone());
                existing_map.insert(s.clone(), new_idx);
                index_map.insert(incoming_idx as u32, new_idx);
            }
        }
        index_map
    }
}

pub fn decode_pool_string(raw: &[u8], is_utf8: bool) -> Option<String> {
    if is_utf8 {
        if raw.is_empty() {
            return Some(String::new());
        }
        let mut p = if (raw[0] & 0x80) != 0 { 2 } else { 1 };
        if p >= raw.len() {
            return None;
        }
        let byte_len = if (raw[p] & 0x80) != 0 {
            if p + 1 >= raw.len() {
                return None;
            }
            let len = (((raw[p] & 0x7F) as usize) << 8) | (raw[p + 1] as usize);
            p += 2;
            len
        } else {
            let len = raw[p] as usize;
            p += 1;
            len
        };
        if p + byte_len > raw.len() {
            return None;
        }
        Some(String::from_utf8_lossy(&raw[p..p + byte_len]).into_owned())
    } else {
        if raw.len() < 2 {
            return Some(String::new());
        }
        let first = read_u16(raw, 0);
        let (start, char_len) = if (first & 0x8000) != 0 {
            if raw.len() < 4 {
                return None;
            }
            let second = read_u16(raw, 2);
            (4, (((first & 0x7FFF) as usize) << 16) | (second as usize))
        } else {
            (2, first as usize)
        };
        if start + char_len * 2 > raw.len() {
            return None;
        }
        let units: Vec<u16> = (0..char_len)
            .map(|i| read_u16(raw, start + i * 2))
            .collect();
        Some(String::from_utf16_lossy(&units))
    }
}

pub fn encode_pool_string(s: &str, is_utf8: bool) -> Vec<u8> {
    if is_utf8 {
        let char_len = s.chars().count();
        let bytes = s.as_bytes();
        let mut out = Vec::with_capacity(bytes.len() + 5);
        if char_len >= 0x80 {
            out.push(((char_len >> 8) as u8) | 0x80);
            out.push((char_len & 0xFF) as u8);
        } else {
            out.push(char_len as u8);
        }
        if bytes.len() >= 0x80 {
            out.push(((bytes.len() >> 8) as u8) | 0x80);
            out.push((bytes.len() & 0xFF) as u8);
        } else {
            out.push(bytes.len() as u8);
        }
        out.extend_from_slice(bytes);
        out.push(0x00);
        out
    } else {
        let units: Vec<u16> = s.encode_utf16().collect();
        let mut out = Vec::with_capacity(units.len() * 2 + 6);
        if units.len() >= 0x8000 {
            out.extend_from_slice(&(((units.len() >> 16) as u16) | 0x8000).to_le_bytes());
            out.extend_from_slice(&((units.len() & 0xFFFF) as u16).to_le_bytes());
        } else {
            out.extend_from_slice(&(units.len() as u16).to_le_bytes());
        }
        for u in units {
            out.extend_from_slice(&u.to_le_bytes());
        }
        out.extend_from_slice(&0u16.to_le_bytes());
        out
    }
}

fn is_placeholder_type_name(s: &str) -> bool {
    s.is_empty() || s.starts_with('?')
}

/// Merges split type string pool into base type string pool.
/// Replaces placeholder entries (empty or `?N`) with real type names from splits
/// and extends the pool if the split defines higher type IDs.
pub fn merge_type_string_pool(base: &mut RawStringPool, split: &RawStringPool) {
    let base_utf8 = (base.flags & FLAG_UTF8) != 0;
    let split_utf8 = (split.flags & FLAG_UTF8) != 0;

    for (i, split_raw) in split.strings.iter().enumerate() {
        let split_name = decode_pool_string(split_raw, split_utf8).unwrap_or_default();
        if i < base.strings.len() {
            let base_name = decode_pool_string(&base.strings[i], base_utf8).unwrap_or_default();
            if is_placeholder_type_name(&base_name) && !is_placeholder_type_name(&split_name) {
                base.strings[i] = if base_utf8 == split_utf8 {
                    split_raw.clone()
                } else {
                    encode_pool_string(&split_name, base_utf8)
                };
            }
        } else {
            let entry = if base_utf8 == split_utf8 {
                split_raw.clone()
            } else {
                encode_pool_string(&split_name, base_utf8)
            };
            base.strings.push(entry);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_merge_type_string_pool_replaces_placeholders_and_extends() {
        let mut base = RawStringPool {
            flags: FLAG_UTF8,
            strings: vec![
                encode_pool_string("?1", true),
                encode_pool_string("string", true),
            ],
            styles: vec![],
        };
        let split = RawStringPool {
            flags: FLAG_UTF8,
            strings: vec![
                encode_pool_string("drawable", true),
                encode_pool_string("?2", true),
                encode_pool_string("raw", true),
            ],
            styles: vec![],
        };

        merge_type_string_pool(&mut base, &split);
        assert_eq!(base.strings.len(), 3);
        assert_eq!(decode_pool_string(&base.strings[0], true).as_deref(), Some("drawable"));
        assert_eq!(decode_pool_string(&base.strings[1], true).as_deref(), Some("string"));
        assert_eq!(decode_pool_string(&base.strings[2], true).as_deref(), Some("raw"));
    }
}
