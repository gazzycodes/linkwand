/// The webcam's libraries are built first, each for another processor. A build without them works, only without a
/// camera for other programs.
fn lenses() {
    println!("cargo:rerun-if-env-changed=LINKWAND_LENSES");
    let from = std::env::var_os("LINKWAND_LENSES").map(std::path::PathBuf::from);
    let out = std::path::PathBuf::from(std::env::var_os("OUT_DIR").expect("cargo sets it"));
    for name in ["lens-x64.dll", "lens-x86.dll", "lens-arm64.dll"] {
        let file = from.as_ref().map(|f| f.join(name));
        if let Some(f) = &file {
            println!("cargo:rerun-if-changed={}", f.display())
        }
        let bytes = file.map(|f| std::fs::read(&f).unwrap_or_else(|e| panic!("{}: {e}", f.display())));
        std::fs::write(out.join(name), bytes.unwrap_or_default()).expect("a place to write")
    }
}

fn main() {
    lenses();
    println!("cargo:rerun-if-changed=art/linkwand.ico");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() != Ok("windows") {
        return;
    }
    let mut r = winresource::WindowsResource::new();
    r.set_icon("art/linkwand.ico")
        .set("ProductName", "LinkWand")
        .set("CompanyName", "URUJ Labs")
        .set("FileDescription", "LinkWand")
        .set("OriginalFilename", "LinkWand.exe")
        .set("LegalCopyright", "");
    // Sharp on every monitor, no administrator rights, and the modern look.
    r.set_manifest(r#"<assembly xmlns="urn:schemas-microsoft-com:asm.v1" manifestVersion="1.0"><trustInfo xmlns="urn:schemas-microsoft-com:asm.v3"><security><requestedPrivileges><requestedExecutionLevel level="asInvoker" uiAccess="false"/></requestedPrivileges></security></trustInfo><compatibility xmlns="urn:schemas-microsoft-com:compatibility.v1"><application><supportedOS Id="{8e0f7a12-bfb3-4fe8-b9a5-48fd50a15a9a}"/></application></compatibility><application xmlns="urn:schemas-microsoft-com:asm.v3"><windowsSettings><dpiAwareness xmlns="http://schemas.microsoft.com/SMI/2016/WindowsSettings">PerMonitorV2</dpiAwareness><longPathAware xmlns="http://schemas.microsoft.com/SMI/2016/WindowsSettings">true</longPathAware><activeCodePage xmlns="http://schemas.microsoft.com/SMI/2019/WindowsSettings">UTF-8</activeCodePage></windowsSettings></application><dependency><dependentAssembly><assemblyIdentity type="win32" name="Microsoft.Windows.Common-Controls" version="6.0.0.0" processorArchitecture="*" publicKeyToken="6595b64144ccf1df" language="*"/></dependentAssembly></dependency></assembly>"#);
    r.compile().expect("resources");
}
