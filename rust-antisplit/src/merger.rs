use std::collections::HashSet;
use std::fs::File;
use std::io::{self, BufReader, BufWriter, Read};
use std::path::Path;
use zip::ZipArchive;

use crate::manifest;
use crate::zip_writer::AlignedZipWriter;

#[derive(thiserror::Error, Debug)]
pub enum MergeError {
    #[error("I/O error: {0}")]
    Io(#[from] io::Error),
    #[error("Zip error: {0}")]
    Zip(#[from] zip::result::ZipError),
    #[error("Base APK not found: {0}")]
    BaseNotFound(String),
}

pub struct MergeOptions {
    pub align_16kb: bool,
    pub compression_level: u32,
}

impl Default for MergeOptions {
    fn default() -> Self {
        Self {
            align_16kb: true,
            compression_level: 6,
        }
    }
}

pub fn merge_apks<P: AsRef<Path>, S: AsRef<Path>>(
    base_apk_path: P,
    split_apk_paths: &[S],
    output_path: P,
    options: &MergeOptions,
) -> Result<(), MergeError> {
    let base_file = File::open(&base_apk_path)
        .map_err(|_| MergeError::BaseNotFound(base_apk_path.as_ref().to_string_lossy().to_string()))?;
    let mut base_zip = ZipArchive::new(BufReader::new(base_file))?;

    let out_file = File::create(&output_path)?;
    let mut writer = AlignedZipWriter::with_alignment(
        BufWriter::with_capacity(512 * 1024, out_file),
        options.align_16kb,
    );

    let mut existing_entries = HashSet::new();
    let mut max_dex = 1;
    let mut base_arsc_data: Option<Vec<u8>> = None;
    let mut split_arsc_list: Vec<Vec<u8>> = Vec::new();

    // Step 1: Process base.apk
    for i in 0..base_zip.len() {
        let name = {
            let raw = base_zip.by_index_raw(i)?;
            raw.name().to_string()
        };

        if is_signature_file(&name) {
            continue;
        }

        if name == "AndroidManifest.xml" {
            let mut entry = base_zip.by_index(i)?;
            let mut data = Vec::with_capacity(entry.size() as usize);
            entry.read_to_end(&mut data)?;
            let sanitized = manifest::sanitize_axml(&data);
            let crc = crc32fast::hash(&sanitized);
            writer.write_entry(&name, &sanitized, crc, false, options.compression_level)?;
            existing_entries.insert(name);
            continue;
        }

        if name == "resources.arsc" {
            let mut entry = base_zip.by_index(i)?;
            let mut data = Vec::with_capacity(entry.size() as usize);
            entry.read_to_end(&mut data)?;
            base_arsc_data = Some(data);
            continue;
        }

        if let Some(dex_num) = parse_dex_index(&name) {
            if dex_num > max_dex {
                max_dex = dex_num;
            }
        }

        copy_entry_from_archive(&mut base_zip, i, &name, &mut writer, options)?;
        existing_entries.insert(name);
    }

    // Step 2: Merge each split APK
    let mut next_dex = max_dex;
    for split_path in split_apk_paths {
        if !split_path.as_ref().exists() {
            continue;
        }

        let split_file = match File::open(split_path) {
            Ok(f) => f,
            Err(_) => continue,
        };
        let mut split_zip = match ZipArchive::new(BufReader::new(split_file)) {
            Ok(z) => z,
            Err(_) => continue,
        };

        for i in 0..split_zip.len() {
            let name = match split_zip.by_index_raw(i) {
                Ok(raw) => raw.name().to_string(),
                Err(_) => continue,
            };

            if is_signature_file(&name) || name == "AndroidManifest.xml" {
                continue;
            }

            if name == "resources.arsc" {
                if let Ok(mut entry) = split_zip.by_index(i) {
                    let mut data = Vec::with_capacity(entry.size() as usize);
                    if entry.read_to_end(&mut data).is_ok() {
                        split_arsc_list.push(data);
                    }
                }
                continue;
            }

            if parse_dex_index(&name).is_some() {
                next_dex += 1;
                let renumbered_name = format!("classes{}.dex", next_dex);
                if copy_entry_from_archive(&mut split_zip, i, &renumbered_name, &mut writer, options).is_ok() {
                    existing_entries.insert(renumbered_name);
                }
                continue;
            }

            if !existing_entries.contains(&name) {
                if copy_entry_from_archive(&mut split_zip, i, &name, &mut writer, options).is_ok() {
                    existing_entries.insert(name);
                }
            }
        }
    }

    // Step 3: Merge and write resources.arsc
    if let Some(base_arsc) = base_arsc_data {
        let final_arsc = if !split_arsc_list.is_empty() {
            crate::arsc::merge_arsc(&base_arsc, &split_arsc_list).unwrap_or_else(|e| {
                log::warn!("Rust ARSC merge error: {e}, falling back to base ARSC");
                base_arsc
            })
        } else {
            base_arsc
        };
        let crc = crc32fast::hash(&final_arsc);
        writer.write_stored_entry("resources.arsc", &final_arsc, crc)?;
        existing_entries.insert("resources.arsc".to_string());
    }

    writer.finish()?;
    Ok(())
}

fn copy_entry_from_archive<R: Read + io::Seek, W: io::Write + io::Seek>(
    archive: &mut ZipArchive<R>,
    index: usize,
    output_name: &str,
    writer: &mut AlignedZipWriter<W>,
    options: &MergeOptions,
) -> Result<(), MergeError> {
    let is_native_lib = output_name.starts_with("lib/") && output_name.ends_with(".so");
    if options.compression_level == 6 {
        let mut raw = archive.by_index_raw(index)?;
        let method = raw.compression();
        let crc = raw.crc32();
        let uncompressed_size = raw.size() as u32;

        if method == zip::CompressionMethod::Deflated && !is_native_lib {
            let mut raw_bytes = Vec::with_capacity(raw.compressed_size() as usize);
            raw.read_to_end(&mut raw_bytes)?;
            writer.write_raw_entry(output_name, &raw_bytes, crc, uncompressed_size, 8, 0)?;
            return Ok(());
        }
        if method == zip::CompressionMethod::Stored {
            let mut raw_bytes = Vec::with_capacity(raw.size() as usize);
            raw.read_to_end(&mut raw_bytes)?;
            writer.write_stored_entry(output_name, &raw_bytes, crc)?;
            return Ok(());
        }
    }

    let mut entry = archive.by_index(index)?;
    let orig_stored = entry.compression() == zip::CompressionMethod::Stored;
    let crc = entry.crc32();
    let mut data = Vec::with_capacity(entry.size() as usize);
    entry.read_to_end(&mut data)?;
    writer.write_entry(output_name, &data, crc, orig_stored, options.compression_level)?;
    Ok(())
}

fn is_signature_file(name: &str) -> bool {
    if !name.starts_with("META-INF/") {
        return false;
    }
    let upper = name.to_ascii_uppercase();
    upper.ends_with(".SF")
        || upper.ends_with(".RSA")
        || upper.ends_with(".DSA")
        || upper.ends_with(".EC")
        || upper == "META-INF/MANIFEST.MF"
}

fn parse_dex_index(name: &str) -> Option<u32> {
    if name == "classes.dex" {
        return Some(1);
    }
    if name.starts_with("classes") && name.ends_with(".dex") {
        let num_part = &name[7..name.len() - 4];
        return num_part.parse::<u32>().ok();
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_dex_parsing() {
        assert_eq!(parse_dex_index("classes.dex"), Some(1));
        assert_eq!(parse_dex_index("classes2.dex"), Some(2));
        assert_eq!(parse_dex_index("classes15.dex"), Some(15));
        assert_eq!(parse_dex_index("not_a_dex.dex"), None);
    }

    #[test]
    fn test_signature_detection() {
        assert!(is_signature_file("META-INF/CERT.RSA"));
        assert!(is_signature_file("META-INF/CERT.SF"));
        assert!(is_signature_file("META-INF/MANIFEST.MF"));
        assert!(!is_signature_file("assets/META-INF/fake.RSA"));
        assert!(!is_signature_file("AndroidManifest.xml"));
    }

    #[test]
    fn test_merge_real_files() {
        let base = "../scratch/lienquan/base.apk";
        if !std::path::Path::new(base).exists() {
            return;
        }
        let splits = vec![
            "../scratch/lienquan/split_config.arm64_v8a.apk".to_string(),
            "../scratch/lienquan/split_assetpack.apk".to_string(),
        ];
        let out = "../scratch/rust_merged_test.apk";
        let options = MergeOptions::default();
        let start = std::time::Instant::now();
        let res = merge_apks(base, &splits, out, &options);
        println!("Rust merge took: {:?}", start.elapsed());
        assert!(res.is_ok());
    }
}

