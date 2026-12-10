# Builds the dApp Store listing screenshots in publishing/media/ from docs/screenshots/.
#
# The store wants every preview in the first one's aspect, portrait 9:16 or landscape 16:9, at
# least 1080 px on both sides, at most 3 MB. The app screenshots are 1080x2400 (9:20), so each is
# scaled to 1920 px high and centred on a 1080x1920 canvas filled with its own edge colour (the
# app background), never cropped.
#
# Windows PowerShell 5.1 or PowerShell 7 on Windows (System.Drawing). No other dependencies.
#   powershell -ExecutionPolicy Bypass -File publishing/make-media.ps1

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$root = Split-Path -Parent $PSScriptRoot
$src = Join-Path $root 'docs/screenshots'
$out = Join-Path $PSScriptRoot 'media'
New-Item -ItemType Directory -Force -Path $out | Out-Null

# Listing order: the first one is the store's lead image.
$shots = @(
    'notification-heads-up.png',   # Danger alert over the app, live demo underneath
    'sheet-danger-actions.png',    # verdict sheet: red flags, Warn your chat, Vote scam
    'vote-sign.png',               # the wallet shows the vote message to sign (MWA)
    'token-verdict-first.png',     # token screen, verdict first
    'search-lookalike.png',        # search ranks the real token first, flags look-alikes
    'live-demo.png',               # try it without crypto chats
    'watchlist.png'                # background re-checks
)

$canvasW = 1080
$canvasH = 1920

$i = 0
foreach ($name in $shots) {
    $i++
    $inPath = Join-Path $src $name
    $img = [System.Drawing.Bitmap]::FromFile($inPath)
    try {
        # [double]: 1080/1080 is an Int32 in PowerShell, and Min(int, double) would round 0.8 up to 1.
        $scale = [Math]::Min([double]$canvasW / $img.Width, [double]$canvasH / $img.Height)
        $w = [int][Math]::Round($img.Width * $scale)
        $h = [int][Math]::Round($img.Height * $scale)
        $fill = $img.GetPixel(2, [int]($img.Height / 2))

        $canvas = New-Object System.Drawing.Bitmap $canvasW, $canvasH, ([System.Drawing.Imaging.PixelFormat]::Format24bppRgb)
        $g = [System.Drawing.Graphics]::FromImage($canvas)
        try {
            $g.Clear($fill)
            $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
            $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
            $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
            $g.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
            $g.DrawImage($img, [int](($canvasW - $w) / 2), [int](($canvasH - $h) / 2), $w, $h)
        } finally {
            $g.Dispose()
        }
        $outPath = Join-Path $out ('screenshot-{0}-{1}' -f $i, $name)
        $canvas.Save($outPath, [System.Drawing.Imaging.ImageFormat]::Png)
        $canvas.Dispose()
        $kb = [int]((Get-Item $outPath).Length / 1024)
        Write-Output ('{0}  {1}x{2}  {3} KB' -f (Split-Path -Leaf $outPath), $canvasW, $canvasH, $kb)
    } finally {
        $img.Dispose()
    }
}
