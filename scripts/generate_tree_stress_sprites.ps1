# Each stage exposes more of the same pale ridges and dark splits.
Add-Type -AssemblyName System.Drawing
$directory = Join-Path (Split-Path -Parent $PSScriptRoot) 'src/main/resources/assets/industrial_overkill/textures/block'
$colors = @{
    H = '#DAC6A5'; L = '#BAA88E'; M = '#998D7D'; G = '#766F66'; S = '#534A42'; K = '#342C29'
    V = '#69351D'; A = '#A35020'; O = '#D87524'; Y = '#ECA83D'; B = '#FFD678'
    R = '#FF181D'; P = '#FF5544'; W = '#FFDAC0'; D = '#BA061B'
}

function Write-TreeSprite([string]$name, [string[]]$rows, [string]$keys) {
    $size = $rows.Count
    # Keep every sprite on the block atlas compatible with four mip levels.
    $scale = 16 / $size
    $sprite = [System.Drawing.Bitmap]::new(16, 16, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    try {
        for ($y = 0; $y -lt $size; $y++) {
            if ($rows[$y].Length -ne $size) { throw "Invalid width for $name row $y" }
            for ($x = 0; $x -lt $size; $x++) {
                $key = [string]$rows[$y][$x]
                if ($key -eq '.' -or !$keys.Contains($key)) { continue }
                $color = [System.Drawing.ColorTranslator]::FromHtml($colors[$key])
                for ($v = 0; $v -lt $scale; $v++) {
                    for ($u = 0; $u -lt $scale; $u++) {
                        $sprite.SetPixel($x * $scale + $u, $y * $scale + $v, $color)
                    }
                }
            }
        }
        $sprite.Save((Join-Path $directory "$name.png"), [System.Drawing.Imaging.ImageFormat]::Png)
    } finally { $sprite.Dispose() }
}

$bark = @(
    'G.MSL.M..GL..KM.',
    'M..SL.MG.L..GKL.',
    '..GKH.GG..H.KS.M',
    'MLGKH..G.M.GK..M',
    'M.KL.M...L.SK.G.',
    '..KL.M.S.L..KL..',
    'G.SK..SKH.M.S..G',
    'M..KHG.KL.G..LMG',
    'M.G.SL.KL..H.GM.',
    '..M.L.GSK.M..G..',
    'L.M...L.KH.MS.L.',
    'L..H.GM.SK.GKH..',
    '..GSLGM..K..KL.M',
    'M..SL.M..S.SK..M',
    'G..KH...L..GSK.M',
    'G.GSL..M.GM..KL.'
)
Write-TreeSprite 'bark_faded' $bark 'HL'
Write-TreeSprite 'bark_cracked' $bark 'HLSK'
Write-TreeSprite 'bark_dry' $bark 'HLSKMG'
Write-TreeSprite 'dry_leaf' @(
    '.....YY.',
    '...YYBO.',
    '..YYBOOA',
    '.OYBOOA.',
    '.OBYAAA.',
    '.YAAAV..',
    '.V......',
    'V.......'
) 'VAOYB'
Write-TreeSprite 'tap_warning' @(
    'DDRRRRDD',
    'DRPPPPPD',
    'RPWWWPRR',
    'RPWWPRRR',
    'RPPPRRRR',
    'RRRRRRRR',
    'DRRRRRRD',
    'DDRRRRDD'
) 'DRPW'
