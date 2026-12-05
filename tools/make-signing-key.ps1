# Makes the app's release signing key and gives it to GitHub, once, ever.
#
# Run it in PowerShell from the project folder:
#   cd C:\Projects\x-plane
#   powershell -ExecutionPolicy Bypass -File tools\make-signing-key.ps1
#
# What it does:
#   1. Asks you to choose a password (typed twice, never shown or saved by this script).
#   2. Makes the key in your Documents folder, NOT in this project folder: the repository
#      is public, and a key pushed to it can never be taken back.
#   3. Stores the key and password as the repository's four signing secrets with the GitHub
#      CLI (gh), which you are already logged in to.
#
# Afterwards: back up the .p12 file and its password somewhere safe outside this folder
# (a password manager). If they are lost, no installed copy of the app can ever be updated:
# it would have to be uninstalled, losing its saved settings.

param(
    [string]$Repo = "Blueangelman36/full-envelope",
    [string]$Alias = "jetsim"
)

$ErrorActionPreference = "Stop"
$keyPath = Join-Path ([Environment]::GetFolderPath("MyDocuments")) "$Alias-release.p12"

if (Test-Path $keyPath) {
    Write-Host "A key already exists at $keyPath." -ForegroundColor Yellow
    Write-Host "Not making a new one: a new key would stop updates installing over the old app."
    Write-Host "To re-send this key to GitHub, delete nothing; ask for help instead."
    exit 1
}

# keytool ships with any Java: Android Studio's, a JDK, or the Java 8 runtime.
$candidates = @(
    (Get-Command keytool -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source),
    "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe"
) + (Get-ChildItem "C:\Program Files\Java", "C:\Program Files (x86)\Java", "C:\Program Files\Eclipse Adoptium" `
        -Recurse -Filter keytool.exe -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName)
$keytool = $candidates | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
if (-not $keytool) {
    Write-Host "No keytool found. Install Java with:  winget install EclipseAdoptium.Temurin.21.JDK" -ForegroundColor Red
    exit 1
}
if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
    Write-Host "The GitHub CLI (gh) isn't installed:  winget install GitHub.cli  then  gh auth login" -ForegroundColor Red
    exit 1
}

function Read-Password([string]$prompt) {
    $secure = Read-Host $prompt -AsSecureString
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}

$pw = Read-Password "Choose a password for the signing key (8+ characters)"
if ($pw.Length -lt 8) { Write-Host "Too short." -ForegroundColor Red; exit 1 }
$pw2 = Read-Password "Type it again"
if ($pw -ne $pw2) { Write-Host "The two didn't match. Nothing was made." -ForegroundColor Red; exit 1 }

# Passed through an environment variable so it never appears on a command line.
$env:JETSIM_KEY_PW = $pw
try {
    & $keytool -genkeypair -keystore $keyPath -storetype PKCS12 -alias $Alias `
        -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Full Envelope" `
        -storepass:env JETSIM_KEY_PW -keypass:env JETSIM_KEY_PW
    if ($LASTEXITCODE -ne 0) { throw "keytool failed (exit $LASTEXITCODE)" }
} finally {
    Remove-Item Env:\JETSIM_KEY_PW -ErrorAction SilentlyContinue
}

$b64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($keyPath))
gh secret set SIGNING_KEYSTORE_BASE64 -R $Repo --body $b64
gh secret set SIGNING_STORE_PASSWORD -R $Repo --body $pw
gh secret set SIGNING_KEY_PASSWORD -R $Repo --body $pw
gh secret set SIGNING_KEY_ALIAS -R $Repo --body $Alias
$pw = $null; $pw2 = $null

Write-Host ""
Write-Host "Done. The key is at $keyPath" -ForegroundColor Green
Write-Host "Back it up with its password somewhere safe (not in this folder)."
Write-Host "Next: on GitHub, Actions -> Build APK -> Run workflow, or push any change."
