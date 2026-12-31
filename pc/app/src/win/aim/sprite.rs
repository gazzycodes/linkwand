//! A small picture that floats above everything and lets every click through: the four markers.
use super::*;

/// Windows that are only a picture: always on top, clicks go through, never in front of the keyboard.
pub struct Sprite {
    pub h: HWND,
}

impl Sprite {
    pub fn new(x: i32, y: i32, w: i32, h: i32) -> Result<Sprite> {
        unsafe {
            let i = GetModuleHandleW(None)?;
            let c = w!("LinkWandLight");
            extern "system" fn proc(h: HWND, m: u32, a: WPARAM, b: LPARAM) -> LRESULT {
                unsafe { DefWindowProcW(h, m, a, b) }
            }
            RegisterClassW(&WNDCLASSW {
                lpfnWndProc: Some(proc),
                hInstance: i.into(),
                lpszClassName: c,
                ..Default::default()
            });
            Ok(Sprite {
                h: CreateWindowExW(
                    WS_EX_LAYERED | WS_EX_TRANSPARENT | WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE,
                    c,
                    w!(""),
                    WS_POPUP,
                    x,
                    y,
                    w,
                    h,
                    None,
                    None,
                    Some(i.into()),
                    None,
                )?,
            })
        }
    }

    /// `px` holds blue, green, red, alpha for each pixel, colours already multiplied by alpha.
    pub fn draw(&self, x: i32, y: i32, w: i32, h: i32, px: &[u8]) -> Result<()> {
        unsafe {
            let s = GetDC(None);
            let dc = CreateCompatibleDC(Some(s));
            let bi = BITMAPINFO {
                bmiHeader: BITMAPINFOHEADER {
                    biSize: 40,
                    biWidth: w,
                    biHeight: -h,
                    biPlanes: 1,
                    biBitCount: 32,
                    ..Default::default()
                },
                ..Default::default()
            };
            let mut p = std::ptr::null_mut();
            let b = CreateDIBSection(Some(s), &bi, DIB_RGB_COLORS, &mut p, None, 0);
            if b.is_err() || p.is_null() {
                let _ = DeleteDC(dc);
                ReleaseDC(None, s);
                bail!("no picture possible")
            }
            let b = b?;
            std::ptr::copy_nonoverlapping(px.as_ptr(), p as *mut u8, (w * h * 4) as usize);
            let old = SelectObject(dc, b.into());
            let f = BLENDFUNCTION {
                BlendOp: AC_SRC_OVER as u8,
                BlendFlags: 0,
                SourceConstantAlpha: 255,
                AlphaFormat: AC_SRC_ALPHA as u8,
            };
            let r = UpdateLayeredWindow(
                self.h,
                Some(s),
                Some(&POINT { x, y }),
                Some(&SIZE { cx: w, cy: h }),
                Some(dc),
                Some(&POINT::default()),
                COLORREF(0),
                Some(&f),
                ULW_ALPHA,
            );
            SelectObject(dc, old);
            let _ = DeleteObject(b.into());
            let _ = DeleteDC(dc);
            ReleaseDC(None, s);
            r?;
            Ok(())
        }
    }

    pub fn show(&self) {
        unsafe {
            let _ = SetWindowPos(
                self.h,
                Some(HWND_TOPMOST),
                0,
                0,
                0,
                0,
                SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_SHOWWINDOW,
            );
        }
    }
}

impl Drop for Sprite {
    fn drop(&mut self) {
        unsafe {
            let _ = DestroyWindow(self.h);
        }
    }
}

/// Dark parts are deep blue and light parts a cool white: strong contrast for a camera, still easy on the eye.
pub(super) fn picture(id: usize, unit: i32) -> Vec<u8> {
    let s = unit * 8;
    let r = unit as f32 * 0.9;
    let mut v = vec![0u8; (s * s * 4) as usize];
    for y in 0..s {
        for x in 0..s {
            let c = if marks::light(id, (x / unit) as usize, (y / unit) as usize) {
                [255u8, 248, 226]
            } else {
                [38, 14, 6]
            };
            // Rounded outer corners.
            let (fx, fy) = (x as f32 + 0.5, y as f32 + 0.5);
            let e = s as f32;
            let (dx, dy) = ((r - fx).max(fx - (e - r)).max(0.0), (r - fy).max(fy - (e - r)).max(0.0));
            let a = (r - (dx * dx + dy * dy).sqrt() + 0.5).clamp(0.0, 1.0);
            let i = ((y * s + x) * 4) as usize;
            for k in 0..3 {
                v[i + k] = (c[k] as f32 * a) as u8
            }
            v[i + 3] = (255.0 * a) as u8;
        }
    }
    v
}
