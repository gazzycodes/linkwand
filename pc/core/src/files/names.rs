//! Names of files that come from outside, made safe before anything is written with them.
use super::*;

/// Makes a name from the other device safe to create here: one plain file name, never a path, never a Windows device.
pub fn clean(name: &str) -> String {
    let last = name.rsplit(['/', '\\']).next().unwrap_or("");
    let mut s: String = last
        .chars()
        .map(|c| {
            if c.is_control()
                || "<>:\"|?*".contains(c)
                || ('\u{202a}'..='\u{202e}').contains(&c)
                || ('\u{2066}'..='\u{2069}').contains(&c)
            {
                '_'
            } else {
                c
            }
        })
        .collect();
    s = s.trim_end_matches(['.', ' ']).trim_start().to_string();
    let stem = s.split('.').next().unwrap_or("").trim_end().to_uppercase();
    let device = matches!(stem.as_str(), "CON" | "PRN" | "AUX" | "NUL" | "CONIN$" | "CONOUT$")
        || (stem.chars().count() == 4
            && (stem.starts_with("COM") || stem.starts_with("LPT"))
            && stem.chars().nth(3).is_some_and(|c| c.is_ascii_digit() || "¹²³".contains(c)));
    if s.is_empty() || device {
        s = format!("_{s}")
    }
    // Keep the ending when shortening: 200 characters leaves room for the folder.
    if s.chars().count() > 200 {
        let ext: String =
            s.rsplit_once('.').map(|(_, e)| e).filter(|e| e.len() < 12).map(|e| format!(".{e}")).unwrap_or_default();
        s = s.chars().take(200 - ext.chars().count()).collect::<String>() + &ext;
    }
    s
}

/// A path relative to the batch: folders are kept, every piece is cleaned, and it can't climb out.
pub fn clean_path(name: &str) -> PathBuf {
    name.split(['/', '\\'])
        .filter(|p| !p.is_empty() && *p != "." && *p != "..")
        .map(clean)
        .take(40)
        .collect::<PathBuf>()
}

/// `photo.jpg`, then `photo (2).jpg`: nothing is ever overwritten.
pub fn free_name(p: &Path) -> PathBuf {
    if !p.exists() {
        return p.into();
    }
    let stem = p.file_stem().unwrap_or_default().to_string_lossy().into_owned();
    let ext = p.extension().map(|e| format!(".{}", e.to_string_lossy())).unwrap_or_default();
    (2..).map(|n| p.with_file_name(format!("{stem} ({n}){ext}"))).find(|q| !q.exists()).unwrap()
}

pub const PART: &str = ".linkwand-part";

pub(super) const RUNS: [&str; 43] = [
    "exe",
    "msi",
    "msix",
    "appx",
    "msixbundle",
    "appinstaller",
    "bat",
    "cmd",
    "com",
    "scr",
    "pif",
    "cpl",
    "ps1",
    "psm1",
    "vbs",
    "vbe",
    "js",
    "jse",
    "wsf",
    "wsh",
    "hta",
    "lnk",
    "url",
    "reg",
    "inf",
    "jar",
    "chm",
    "iso",
    "img",
    "vhd",
    "vhdx",
    "docm",
    "dotm",
    "xlsm",
    "xltm",
    "xlam",
    "xll",
    "pptm",
    "ppsm",
    "ppam",
    "zip",
    "7z",
    "rar",
];

/// Programs, scripts and documents that can run something get the mark Windows puts on downloads, so it asks before it
/// starts one.
pub fn runs(n: &str) -> bool {
    let e = n.rsplit_once('.').map(|x| x.1.to_ascii_lowercase()).unwrap_or_default();
    RUNS.contains(&e.as_str())
}
