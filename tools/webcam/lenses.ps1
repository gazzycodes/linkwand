# Builds the camera part for the three kinds of programs Windows runs, and puts it into "out". With -Probes also a
# small program for each kind that looks at cameras.
param([switch]$Probes)
$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Force out | Out-Null
foreach ($kind in @(@('x86_64', 'x64'), @('i686', 'x86'), @('aarch64', 'arm64'))) {
  $target = "$($kind[0])-pc-windows-msvc"
  $made = "pc/target/$target/release"
  rustup target add $target
  [string[]]$what = if ($Probes) { '--lib', '--examples' } else { '--lib' }
  cargo build --release --manifest-path pc/Cargo.toml -p linkwand-lens @what --target $target
  if ($LASTEXITCODE) { exit 1 }
  Copy-Item "$made/linkwand_lens.dll" "out/lens-$($kind[1]).dll"
  if ($Probes) { Copy-Item "$made/examples/probe.exe" "out/probe-$($kind[1]).exe" }
}
Get-ChildItem out | Format-Table Name, Length
