//! What Windows calls when it loads this library.
use crate::{ids, show, source};
use std::ffi::c_void;
use std::sync::atomic::{AtomicIsize, Ordering::*};
use windows::core::{implement, IUnknown, Interface, Ref, Result, BOOL, GUID, HRESULT};
use windows::Win32::Foundation::{CLASS_E_CLASSNOTAVAILABLE, CLASS_E_NOAGGREGATION, E_POINTER, S_FALSE, S_OK};
use windows::Win32::System::Com::{IClassFactory, IClassFactory_Impl};

/// How many of our objects are in use. While there are any, the library has to stay loaded.
static ALIVE: AtomicIsize = AtomicIsize::new(0);

pub struct Alive;

impl Alive {
    pub fn new() -> Alive {
        ALIVE.fetch_add(1, SeqCst);
        Alive
    }
}

impl Drop for Alive {
    fn drop(&mut self) {
        ALIVE.fetch_sub(1, SeqCst);
    }
}

#[implement(IClassFactory)]
struct Factory {
    class: GUID,
    _alive: Alive,
}

impl IClassFactory_Impl for Factory_Impl {
    fn CreateInstance(&self, outer: Ref<IUnknown>, iid: *const GUID, out: *mut *mut c_void) -> Result<()> {
        if out.is_null() {
            return Err(E_POINTER.into());
        }
        unsafe { *out = std::ptr::null_mut() };
        if outer.is_some() {
            return Err(CLASS_E_NOAGGREGATION.into());
        }
        let made: IUnknown = if self.class == ids::SHOW { show::camera() } else { source::activator()? };
        unsafe { made.query(iid, out).ok() }
    }

    fn LockServer(&self, lock: BOOL) -> Result<()> {
        ALIVE.fetch_add(if lock.as_bool() { 1 } else { -1 }, SeqCst);
        Ok(())
    }
}

/// # Safety
/// Called by Windows with valid pointers.
#[no_mangle]
unsafe extern "system" fn DllGetClassObject(class: *const GUID, iid: *const GUID, out: *mut *mut c_void) -> HRESULT {
    if class.is_null() || iid.is_null() || out.is_null() {
        return E_POINTER;
    }
    *out = std::ptr::null_mut();
    if *class != ids::SHOW && *class != ids::SOURCE {
        return CLASS_E_CLASSNOTAVAILABLE;
    }
    let factory: IClassFactory = Factory { class: *class, _alive: Alive::new() }.into();
    factory.query(iid, out)
}

#[no_mangle]
extern "system" fn DllCanUnloadNow() -> HRESULT {
    if ALIVE.load(SeqCst) == 0 {
        S_OK
    } else {
        S_FALSE
    }
}
