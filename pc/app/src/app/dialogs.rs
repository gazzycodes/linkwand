//! What Windows shows for the app: a box with words, a window to choose files, a notification.
use crate::win::pops;
use anyhow::Result;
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
    use windows::{core::HSTRING, Data::Xml::Dom::XmlDocument, UI::Notifications::*};
    let _ = (|| -> Result<()> {
        pops::write(&format!("Software\\Classes\\AppUserModelId\\{}", pops::ID), Some("DisplayName"), "LinkWand")?;
        let uri = open
            .map(|p| {
                format!(
                    " activationType=\"protocol\" launch=\"file:///{}\"",
                    pops::esc(
                        &p.replace('\\', "/")
                            .bytes()
                            .map(|b| if b.is_ascii_alphanumeric() || b"/:-_.~".contains(&b) {
                                (b as char).to_string()
                            } else {
                                format!("%{b:02X}")
                            })
                            .collect::<String>()
                    )
                )
            })
            .unwrap_or_default();
        let x = XmlDocument::new()?;
        x.LoadXml(&HSTRING::from(format!(
            "<toast{uri}><visual><binding template=\"ToastGeneric\"><text>{}</text>{}</binding></visual><audio silent=\"true\"/></toast>",
            pops::esc(title),
            if text.is_empty() { String::new() } else { format!("<text>{}</text>", pops::esc(text)) }
        )))?;
        ToastNotificationManager::CreateToastNotifierWithId(&HSTRING::from(pops::ID))?
            .Show(&ToastNotification::CreateToastNotification(&x)?)?;
        Ok(())
    })();
}
