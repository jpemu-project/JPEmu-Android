# JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
# Windows 版と同じアイコン（JPEmu-Renamer/tools/make-icon.ps1 の描き方）で、Android の mipmap の画像を作る。
# 使い方: powershell -File tools/make-icon.ps1 -Src <JPEmu-Renamer の tools/make-icon.ps1> -Res app/src/main/res
param([string]$Src, [string]$Res)
$lines = Get-Content -Encoding UTF8 $Src
$end = ($lines | Select-String -Pattern '^\$sizes\s*=' | Select-Object -First 1).LineNumber - 1
$code = ($lines[0..($end-1)] | Where-Object { $_ -notmatch '^\s*param\(' -and $_ -notmatch '^\s*\[string\] \$' -and $_ -notmatch '^\s*\)\s*$' }) -join "`n"
Invoke-Expression $code
$map = @{ 'mipmap-mdpi'=48; 'mipmap-hdpi'=72; 'mipmap-xhdpi'=96; 'mipmap-xxhdpi'=144; 'mipmap-xxxhdpi'=192 }
foreach ($k in $map.Keys) {
  $dir = Join-Path $Res $k; New-Item -ItemType Directory -Force $dir | Out-Null
  $b = [JpemuIcon]::Render($map[$k]); $b.Save((Join-Path $dir 'ic_launcher_art.png'), [System.Drawing.Imaging.ImageFormat]::Png); $b.Dispose()
  "$k $($map[$k])"
}
