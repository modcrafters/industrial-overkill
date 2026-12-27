# One character per pixel. The press sits inside the resource casing's 16px display.
Add-Type -AssemblyName System.Drawing
$textures = Join-Path (Split-Path -Parent $PSScriptRoot) 'src/main/resources/assets/industrial_overkill/textures'
$palette = @{
    D = '#223939'; B = '#37605D'; T = '#619D8A'; M = '#96D9B6'
    L = '#C8F6CF'; H = '#F7FFF0'; G = '#347348'; V = '#6EB951'
    K = '#251F26'; S = '#534857'; A = '#918391'; W = '#DCCFCC'
    O = '#B05B2D'; Y = '#FFAB38'; F = '#FFF39D'
}

function Write-PolymerizerSprite([string]$path, [int]$size, [string[]]$rows) {
    $sprite = [System.Drawing.Bitmap]::new($size, $size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    try {
        $inset = ($size - 16) / 2
        if ($rows.Count -ne 16) { throw "Expected 16 rows in $path" }
        for ($y = 0; $y -lt 16; $y++) {
            if ($rows[$y].Length -ne 16) { throw "Expected 16 columns in $path row $y" }
            for ($x = 0; $x -lt 16; $x++) {
                $key = [string]$rows[$y][$x]
                if ($key -eq '.') { continue }
                if (!$palette.ContainsKey($key)) { throw "Unknown color $key in $path" }
                $sprite.SetPixel($x + $inset, $y + $inset, [System.Drawing.ColorTranslator]::FromHtml($palette[$key]))
            }
        }
        $file = Join-Path $textures $path
        [System.IO.Directory]::CreateDirectory((Split-Path -Parent $file)) | Out-Null
        $sprite.Save($file, [System.Drawing.Imaging.ImageFormat]::Png)
    } finally { $sprite.Dispose() }
}

Write-PolymerizerSprite 'item/biodegradable_plastic_sheet.png' 16 @(
    '................',
    '.........DD.....',
    '.......DDHHDD...',
    '.....DDHHLLLHDD.',
    '...DDHHLLMMMMMHD',
    '.DDHHLLMMGGGGLMD',
    'DHHLLMMGGVVGMLTD',
    'DHLLMMGVVGGMLTBD',
    'DTMLMMGGGMLLTD..',
    'DBTMLGGMMLLTBD..',
    '..DTMLMLLTBD....',
    '...DBTMLTBD.....',
    '.....DTBD.......',
    '......DD........',
    '................',
    '................'
)

Write-PolymerizerSprite 'block/resource/polymerizer/front.png' 32 @(
    '......KKKK......',
    '.....KOFFYK.....',
    '.....KOYYOK.....',
    '..KKKKKSSKKKKK..',
    '.KAWWWWWWWWWWAK.',
    'KASKAAAAAAAAKSAK',
    'KYOKSSSSSSSSKOYK',
    'KFSKKKKKKKKKKSFK',
    'KYOKTHLLLLMTKOYK',
    'KASKHMMLGGMTKSAK',
    '.KKDHMLVVGMTDKK.',
    '...DHMGGGMLTD...',
    '..DHLGMMMLMTD...',
    '..DHHLLLLMMTD...',
    '..DTTTTTTTTBD...',
    '...DDDDDDDDD....'
)
