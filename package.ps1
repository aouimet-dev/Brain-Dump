# ==============================================================================
# Agenda Copilot : application Windows autonome (jpackage, runtime Java embarqué).
#   .\package.ps1            -> dist\Agenda Copilot\Agenda Copilot.exe (+ zip)
#   .\package.ps1 -Installer -> + installateur .exe (nécessite WiX 3 ou WiX 4+ dans le PATH)
# Prérequis : JDK 25 (JAVA_HOME), Node 18+.
# ==============================================================================
param([switch]$Installer)
# Pas de 'Stop' : PowerShell 5.1 traite le stderr des outils natifs (npm, mvn) comme une erreur.
function Assert-Ok($Step) { if ($LASTEXITCODE -ne 0) { throw "$Step en échec" } }
$Root = $PSScriptRoot
$Name = 'Agenda Copilot'
$Version = '1.0.0'
$Jpackage = Join-Path $env:JAVA_HOME 'bin\jpackage.exe'
if (-not (Test-Path $Jpackage)) { throw "jpackage introuvable : JAVA_HOME doit pointer vers un JDK 25." }

Write-Host '[1/3] Interface (Vite)'
Push-Location "$Root\frontend"
npm ci --no-audit --no-fund 2>$null; Assert-Ok 'npm ci'
npm run build; Assert-Ok 'Build frontend'
Pop-Location

Write-Host '[2/3] Backend (tests + jar)'
Push-Location "$Root\backend"
.\mvnw.cmd -B -q package; Assert-Ok 'Build backend'
Pop-Location

Write-Host '[3/3] jpackage'
$Dist = "$Root\dist"
$InputDir = "$Root\backend\target\jpackage-input"
Remove-Item -Recurse -Force $Dist, $InputDir -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $InputDir | Out-Null
Copy-Item "$Root\backend\target\agenda-copilot.jar" $InputDir

$Common = @(
  '--name', $Name, '--app-version', $Version, '--vendor', 'Agenda Copilot',
  '--input', $InputDir, '--main-jar', 'agenda-copilot.jar',
  '--icon', "$Root\packaging\icons\agenda.ico",
  '--java-options', '-Dspring.profiles.active=desktop',
  '--java-options', '-Xmx512m',
  '--dest', $Dist
)
& $Jpackage --type app-image @Common
Assert-Ok 'jpackage'
Compress-Archive -Path "$Dist\$Name" -DestinationPath "$Dist\AgendaCopilot-$Version-windows.zip"

if ($Installer) {
  & $Jpackage --type exe --name $Name --app-version $Version --app-image "$Dist\$Name" --dest $Dist `
      --win-menu --win-shortcut --win-per-user-install --win-dir-chooser
  Assert-Ok 'Installateur (WiX installé ?)'
}
Write-Host "OK : $Dist\$Name\$Name.exe"
