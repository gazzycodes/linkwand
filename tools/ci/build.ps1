# Builds the Windows app into "out": LinkWand.exe is what people install, lab.exe the same with a door for tests.
# A short run (SHORT) builds only lab.exe, unless its commit asks for the test that comes from Sidekick.
$ErrorActionPreference = 'Continue'
function Must { if ($LASTEXITCODE) { exit 1 } }
function Build($name, [string[]]$more) {
  cargo build --release --manifest-path pc/Cargo.toml -p linkwand @more
  Must
  Copy-Item pc/target/release/linkwand.exe "out/$name"
}

node tools/scripts-together.mjs
Must
./tools/webcam/lenses.ps1
Must
$short = $env:SHORT -and (git log -1 --format=%B) -notcontains 'only: before'
if (!$short) { Build LinkWand.exe @() }
Build lab.exe @('--features', 'lab')
if (!$short) {
  cargo test --release --manifest-path pc/Cargo.toml --workspace --exclude linkwand-cam --exclude linkwand-studio
  Must
}
Get-ChildItem out | Format-Table Name, Length
