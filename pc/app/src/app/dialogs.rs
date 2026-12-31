//! What Windows shows for the app: a box with words, a window to choose files, a notification.
use crate::win;
use linkwand_core::engine::Engine;
use std::path::PathBuf;

/// A box with words and an OK, for before the app's own window is there.
pub fn message(text: &str) {
    use windows::{
        core::{w, HSTRING},
        Win32::UI::WindowsAndMessaging::*,
    };
    unsafe {
        MessageBoxW(None, &HSTRING::from(text), w!("LinkWand"), MB_OK | MB_ICONINFORMATION);
    }
}

/// Windows' own window for choosing files or a folder.
pub fn pick(folder: bool) -> Vec<PathBuf> {
    use windows::Win32::{System::Com::*, UI::Shell::*};
    unsafe {
        let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
        let r = (|| -> windows::core::Result<Vec<PathBuf>> {
            let d: IFileOpenDialog = CoCreateInstance(&FileOpenDialog, None, CLSCTX_ALL)?;
            d.SetOptions(
                d.GetOptions()? | FOS_FORCEFILESYSTEM | if folder { FOS_PICKFOLDERS } else { FOS_ALLOWMULTISELECT },
            )?;
            d.Show(Some(windows::Win32::UI::WindowsAndMessaging::GetForegroundWindow()))?;
            let l = d.GetResults()?;
            let mut o = vec![];
            for i in 0..l.GetCount()? {
                let p = l.GetItemAt(i)?.GetDisplayName(SIGDN_FILESYSPATH)?;
                o.push(PathBuf::from(p.to_string().unwrap_or_default()));
                CoTaskMemFree(Some(p.0 as _))
            }
            Ok(o)
        })();
        CoUninitialize();
        r.unwrap_or_default()
    }
}

/// A Windows notification. Clicking it opens the file, if there is one.
pub fn toast(e: &Engine, title: &str, text: &str, open: Option<&str>) {
    if !e.settings().notes {
        return;
    }
    use windows::{
        core::{w, HSTRING},
        Data::Xml::Dom::XmlDocument,
        Win32::System::Registry::*,
        UI::Notifications::*,
    };
    const ID: &str = "com.urujlabs.linkwand";
    let esc = |s: &str| {
        s.replace('&', "&amp;")
            .replace('<', "&lt;")
            .replace('>', "&gt;")
            .replace('"', "&quot;")
            .chars()
            .filter(|c| !c.is_control())
            .collect::<String>()
    };
    let _ = (|| -> windows::core::Result<()> {
        unsafe {
            let mut k = HKEY::default();
            RegCreateKeyExW(
                HKEY_CURRENT_USER,
                w!("Software\\Classes\\AppUserModelId\\com.urujlabs.linkwand"),
                None,
                None,
                REG_OPTION_NON_VOLATILE,
                KEY_WRITE,
                None,
                &mut k,
                None,
            )
            .ok()?;
            let n: Vec<u8> = win::front::wide("LinkWand").iter().flat_map(|u| u.to_le_bytes()).collect();
            let _ = RegSetValueExW(k, w!("DisplayName"), None, REG_SZ, Some(&n));
            let _ = RegCloseKey(k);
        }
        let uri = open
            .map(|p| {
                format!(
                    " activationType=\"protocol\" launch=\"file:///{}\"",
                    esc(&p
                        .replace('\\', "/")
                        .bytes()
                        .map(|b| if b.is_ascii_alphanumeric() || b"/:-_.~".contains(&b) {
                            (b as char).to_string()
                        } else {
                            format!("%{b:02X}")
                        })
                        .collect::<String>())
                )
            })
            .unwrap_or_default();
        let x = XmlDocument::new()?;
        x.LoadXml(&HSTRING::from(format!(
            "<toast{uri}><visual><binding template=\"ToastGeneric\"><text>{}</text>{}</binding></visual><audio silent=\"true\"/></toast>",
            esc(title),
            if text.is_empty() { String::new() } else { format!("<text>{}</text>", esc(text)) }
        )))?;
        ToastNotificationManager::CreateToastNotifierWithId(&HSTRING::from(ID))?
            .Show(&ToastNotification::CreateToastNotification(&x)?)
    })();
}
