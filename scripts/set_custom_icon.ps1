<#
.SYNOPSIS
    Generates a local-only (gitignored) custom Android & Android Auto launcher icon.

.EXAMPLE
    .\scripts\set_custom_icon.ps1 -ImagePath "C:\path\to\my_icon.png"
.EXAMPLE
    .\scripts\set_custom_icon.ps1 -ImagePath "C:\path\to\portrait.jpg" -CropX 122 -CropY 18 -CropSize 408 -BackgroundColor "#FFFFFF"
.EXAMPLE
    .\scripts\set_custom_icon.ps1 -Reset
#>
param(
    [string]$ImagePath,
    [int]$CropX = -1,
    [int]$CropY = -1,
    [int]$CropSize = -1,
    [string]$BackgroundColor = "#151922",
    [switch]$Reset
)

$ErrorActionPreference = "Stop"
$repoRoot = Split-Path -Parent $PSScriptRoot
$localRes = Join-Path $repoRoot "android\app\src\localRes"

if ($Reset) {
    if (Test-Path $localRes) {
        Remove-Item $localRes -Recurse -Force
        Write-Host "Removed local custom icon ($localRes). Next build will use the default exhaust icon."
    } else {
        Write-Host "No local custom icon is currently configured."
    }
    exit 0
}

if ([string]::IsNullOrWhiteSpace($ImagePath) -or !(Test-Path $ImagePath)) {
    throw "Please provide a valid -ImagePath (PNG/JPG) or use -Reset."
}

Add-Type -AssemblyName System.Drawing
$src = [System.Drawing.Image]::FromFile((Resolve-Path $ImagePath).Path)

try {
    $minDim = [Math]::Min($src.Width, $src.Height)
    if ($CropSize -le 0) { $CropSize = $minDim }
    if ($CropX -lt 0) { $CropX = [int](($src.Width - $CropSize) / 2) }
    if ($CropY -lt 0) { $CropY = [int](($src.Height - $CropSize) / 2) }

    $bgColor = [System.Drawing.ColorTranslator]::FromHtml($BackgroundColor)

    function Save-CroppedPng($dstPath, $outSize, $cx, $cy, $csize, $circleMask) {
        $dir = Split-Path $dstPath -Parent
        New-Item -ItemType Directory -Force -Path $dir | Out-Null
        $bmp = New-Object System.Drawing.Bitmap($outSize, $outSize)
        $g = [System.Drawing.Graphics]::FromImage($bmp)
        $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
        $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
        $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
        if ($circleMask) {
            $g.Clear([System.Drawing.Color]::Transparent)
            $path = New-Object System.Drawing.Drawing2D.GraphicsPath
            $path.AddEllipse(0, 0, $outSize, $outSize)
            $g.SetClip($path)
        } else {
            $g.Clear($bgColor)
        }
        $g.DrawImage(
            $src,
            (New-Object System.Drawing.Rectangle(0, 0, $outSize, $outSize)),
            (New-Object System.Drawing.Rectangle($cx, $cy, $csize, $csize)),
            [System.Drawing.GraphicsUnit]::Pixel
        )
        $g.Dispose()
        $bmp.Save($dstPath, [System.Drawing.Imaging.ImageFormat]::Png)
        $bmp.Dispose()
    }

    # Adaptive icon foregrounds (108dp canvas)
    $fgSizes = @{
        "mipmap-mdpi"    = 108
        "mipmap-hdpi"    = 162
        "mipmap-xhdpi"   = 216
        "mipmap-xxhdpi"  = 324
        "mipmap-xxxhdpi" = 432
    }
    foreach ($kv in $fgSizes.GetEnumerator()) {
        Save-CroppedPng "$localRes\$($kv.Key)\ic_launcher_custom_foreground.png" $kv.Value $CropX $CropY $CropSize $false
    }

    # Legacy & round icons (inner 66.7% safe zone matching adaptive icon mask)
    $innerSize = [int]($CropSize * 2 / 3)
    $innerOffset = [int](($CropSize - $innerSize) / 2)
    $legacySizes = @{
        "mipmap-mdpi"    = 48
        "mipmap-hdpi"    = 72
        "mipmap-xhdpi"   = 96
        "mipmap-xxhdpi"  = 144
        "mipmap-xxxhdpi" = 192
    }
    foreach ($kv in $legacySizes.GetEnumerator()) {
        Save-CroppedPng "$localRes\$($kv.Key)\ic_launcher_custom.png" $kv.Value ($CropX + $innerOffset) ($CropY + $innerOffset) $innerSize $false
        Save-CroppedPng "$localRes\$($kv.Key)\ic_launcher_custom_round.png" $kv.Value ($CropX + $innerOffset) ($CropY + $innerOffset) $innerSize $true
    }

    $anydpiDir = Join-Path $localRes "mipmap-anydpi-v26"
    $valuesDir = Join-Path $localRes "values"
    New-Item -ItemType Directory -Force -Path $anydpiDir, $valuesDir | Out-Null

    $adaptiveXml = @"
<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_custom_background" />
    <foreground android:drawable="@mipmap/ic_launcher_custom_foreground" />
</adaptive-icon>
"@
    Set-Content -Path "$anydpiDir\ic_launcher_custom.xml" -Value $adaptiveXml -Encoding UTF8
    Set-Content -Path "$anydpiDir\ic_launcher_custom_round.xml" -Value $adaptiveXml -Encoding UTF8

    $colorsXml = @"
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ic_launcher_custom_background">$BackgroundColor</color>
</resources>
"@
    Set-Content -Path "$valuesDir\custom_icon_colors.xml" -Value $colorsXml -Encoding UTF8

    Write-Host "Custom local icon generated in $localRes (gitignored)."
    Write-Host "Rebuild with: cd android && .\gradlew.bat assembleDebug"
}
finally {
    $src.Dispose()
}
