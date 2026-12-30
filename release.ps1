# Випуск нової версії: збирає APK, готує iOS-скрипт і викладає все в GitHub Releases.
# Застосунки на телефонах самі підхоплять оновлення.
#   powershell -ExecutionPolicy Bypass -File release.ps1 -Notes "Що нового"
param(
    [string]$Notes = "Виправлення та покращення",
    [string]$RepoName = "svitlo-widget",
    [switch]$SkipTests
)
# Не 'Stop': у Windows PowerShell 5.1 будь-який stderr від gh/gradle інакше стає винятком. Коди виходу перевіряємо самі.
$ErrorActionPreference = 'Continue'
$src = Split-Path -Parent $MyInvocation.MyCommand.Path
$build = 'C:\Android\build\SvitloWidget'
$gh = 'C:\Program Files\GitHub CLI\gh.exe'
$env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-17.0.21.103-hotspot'
$env:ANDROID_HOME = 'C:\Android\sdk'

# --- версії
$gradle = Get-Content "$src\app\build.gradle.kts" -Raw
$code = [int]([regex]::Match($gradle, 'versionCode\s*=\s*(\d+)').Groups[1].Value)
$name = [regex]::Match($gradle, 'versionName\s*=\s*"([^"]+)"').Groups[1].Value
$js = [IO.File]::ReadAllText("$src\ios\svitlo.js", [Text.Encoding]::UTF8)
$ios = [int]([regex]::Match($js, 'const VERSION = (\d+)').Groups[1].Value)

# --- репозиторій
$login = (& $gh api user --jq .login)
if ($LASTEXITCODE -ne 0 -or -not $login) { throw "Не увійшов у GitHub (gh auth login)" }
$login = $login.Trim()
$repo = "$login/$RepoName"
Write-Output "Реліз Android $name ($code), iOS $ios → $repo"

& $gh repo view $repo *> $null
if ($LASTEXITCODE -ne 0) {
    & $gh repo create $repo --public --description "⚡ Віджет відключень світла для Android та iPhone (СвітлоБот, Yasno, ДТЕК, ЛОЕ)"
    if ($LASTEXITCODE -ne 0) { throw "Не вдалося створити репозиторій" }
    $readme = [IO.File]::ReadAllText("$src\README.md", [Text.Encoding]::UTF8).Replace('__REPO__', $repo)
    $b64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($readme))
    & $gh api -X PUT "repos/$repo/contents/README.md" -f message="README" -f content=$b64 | Out-Null
}

# --- збірка
robocopy $src $build /MIR /XD build .gradle dist preview ios /XF local.properties /NFL /NDL /NJH /NJS | Out-Null
if (-not (Test-Path "$build\local.properties")) { [IO.File]::WriteAllText("$build\local.properties", "sdk.dir=C\:\\Android\\sdk`n") }
Push-Location $build
try {
    $tasks = if ($SkipTests) { @('assembleRelease', 'assembleBridge') } else { @('testDebugUnitTest', 'assembleRelease', 'assembleBridge') }
    & cmd /c "C:\Android\gradle-8.9\bin\gradle.bat --no-daemon -q $($tasks -join ' ') -PupdateRepo=$repo 2>&1"
    if ($LASTEXITCODE -ne 0) { throw "Збірка не вдалася" }
} finally { Pop-Location }

# --- файли релізу
$out = "$src\dist\release"
if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force $out | Out-Null
Copy-Item "$build\app\build\outputs\apk\release\app-release.apk" "$out\Svitlo.apk"
# Перехідна збірка під старим ім'ям пакета: версії до 10.3 качають саме SvitloWidget.apk, тож вона потрібна в кожному релізі
Copy-Item "$build\app\build\outputs\apk\bridge\app-bridge.apk" "$out\SvitloWidget.apk"
foreach ($f in 'Svitlo.apk', 'SvitloWidget.apk') { if (-not (Test-Path "$out\$f")) { throw "Немає $f" } }
Copy-Item "$out\Svitlo.apk" "$src\dist\Svitlo.apk" -Force
# готові тексти для групи / друзів (генерує unit-тест)
if (Test-Path "$build\app\build\share") {
    New-Item -ItemType Directory -Force "$src\dist\share" | Out-Null
    Copy-Item "$build\app\build\share\*.txt" "$src\dist\share" -Force
}
[IO.File]::WriteAllText("$out\svitlo.js", $js.Replace('__UPDATE_REPO__', $repo), (New-Object Text.UTF8Encoding $false))
$ver = [ordered]@{ versionCode = $code; versionName = $name; ios = $ios; notes = $Notes } | ConvertTo-Json -Compress
[IO.File]::WriteAllText("$out\version.json", $ver, (New-Object Text.UTF8Encoding $false))

# --- публікація
$tag = "v$code-ios$ios"
& $gh release view $tag --repo $repo *> $null
if ($LASTEXITCODE -eq 0) {
    & $gh release upload $tag "$out\Svitlo.apk" "$out\SvitloWidget.apk" "$out\svitlo.js" "$out\version.json" --repo $repo --clobber
} else {
    & $gh release create $tag "$out\Svitlo.apk" "$out\SvitloWidget.apk" "$out\svitlo.js" "$out\version.json" --repo $repo --title "Світло $name" --notes $Notes --latest
}
if ($LASTEXITCODE -ne 0) { throw "Публікація не вдалася" }

# README з інструкцією — завжди свіжий
$readme = [IO.File]::ReadAllText("$src\README.md", [Text.Encoding]::UTF8).Replace('__REPO__', $repo)
$sha = & $gh api "repos/$repo/contents/README.md" --jq .sha
$b64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($readme))
& $gh api -X PUT "repos/$repo/contents/README.md" -f message="README $name" -f content=$b64 -f sha=$sha | Out-Null
Write-Output "Готово: https://github.com/$repo/releases/latest"
