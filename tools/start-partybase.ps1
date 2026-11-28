# Starts RuneLite with this Partybase test build. Put this file in the same folder as partybase-*-all.jar,
# then right-click it and choose "Run with PowerShell".
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

$jar = Get-ChildItem -Path . -Filter "partybase-*-all.jar" | Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $jar) {
	Write-Host "Can't find partybase-...-all.jar next to this script." -ForegroundColor Red
	Read-Host "Press Enter to close"
	exit 1
}

# Java 11 from Eclipse Temurin (tested); 17 also works for RuneLite.
$java = Get-ChildItem "C:\Program Files\Eclipse Adoptium\jdk-11*\bin\java.exe", "C:\Program Files\Eclipse Adoptium\jdk-17*\bin\java.exe" -ErrorAction SilentlyContinue |
	Select-Object -First 1
if (-not $java) {
	Write-Host "Java 11 isn't installed. Install it with:" -ForegroundColor Yellow
	Write-Host "    winget install EclipseAdoptium.Temurin.11.JDK"
	Write-Host "then run this script again."
	Read-Host "Press Enter to close"
	exit 1
}

Write-Host "Starting $($jar.Name) with $($java.FullName)"
# -ea and --developer-mode: what RuneLite needs to run a plugin build; developer mode also shows the Jagex account button
& $java.FullName -ea -jar $jar.FullName --developer-mode
