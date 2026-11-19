param([int]$Port = 8899)

# Possi 本地源仓库模拟服务：验证 TVBox 配置 / 苹果CMS / 直播 m3u / WebDAV 解析
$ErrorActionPreference = 'Stop'
$root = Join-Path $PSScriptRoot 'mock-data'
$root = [System.IO.Path]::GetFullPath($root)

$listener = New-Object System.Net.HttpListener
$listener.Prefixes.Add("http://127.0.0.1:$Port/")
$listener.Start()
Write-Output "mock source server on http://127.0.0.1:$Port/ (TVBox + CMS + m3u + WebDAV /dav/)"

function Send-Bytes($ctx, [string]$type, [byte[]]$data, [int]$code = 200) {
    $ctx.Response.StatusCode = $code
    $ctx.Response.ContentType = $type
    $ctx.Response.ContentLength64 = $data.Length
    $ctx.Response.OutputStream.Write($data, 0, $data.Length)
    $ctx.Response.OutputStream.Close()
}

function Send-File($ctx, [string]$name, [string]$type) {
    $p = Join-Path $root $name
    if (Test-Path $p) {
        Send-Bytes $ctx $type ([System.IO.File]::ReadAllBytes($p))
    } else {
        $ctx.Response.StatusCode = 404
        $ctx.Response.OutputStream.Close()
    }
}

# ---------------- WebDAV 模拟目录 ----------------
# 结构：/dav/ -> 电影/ 剧集/ 音乐/ 说明.txt ；/dav/音乐/ -> 两首歌
$davTree = @{}
$davTree[''] = @(
    @{ n = '电影'; d = $true; s = 0; t = '' },
    @{ n = '剧集'; d = $true; s = 0; t = '' },
    @{ n = '音乐'; d = $true; s = 0; t = '' },
    @{ n = '说明.txt'; d = $false; s = 1024; t = 'text/plain' }
)
$davTree['电影'] = @(
    @{ n = '预告片.mp4'; d = $false; s = 52428800; t = 'video/mp4' }
)
$davTree['剧集'] = @(
    @{ n = '第01集.mkv'; d = $false; s = 104857600; t = 'video/x-matroska' }
)
$davTree['音乐'] = @(
    @{ n = '夜航.flac'; d = $false; s = 31457280; t = 'audio/flac' },
    @{ n = '城市之光.mp3'; d = $false; s = 8388608; t = 'audio/mpeg' }
)

function Esc([string]$s) {
    return $s.Replace('&', '&amp;').Replace('<', '&lt;').Replace('>', '&gt;').Replace('"', '&quot;')
}

function Dav-Href([string]$rel) {
    $x = '/dav/'
    if ($rel) { $x += $rel + '/' }
    return ($x -replace ' ', '%20')
}

function Dav-Respond($ctx, [string]$rel) {
    $rel = $rel.Trim('/')
    $items = $davTree[$rel]
    if ($null -eq $items) {
        $ctx.Response.StatusCode = 404
        $ctx.Response.OutputStream.Close()
        return
    }
    $sb = New-Object System.Text.StringBuilder
    [void]$sb.Append('<?xml version="1.0" encoding="utf-8"?>')
    [void]$sb.Append('<d:multistatus xmlns:d="DAV:">')
    # 自身
    $selfName = if ($rel) { $rel.Split('/')[-1] } else { 'dav' }
    [void]$sb.Append('<d:response><d:href>' + (Dav-Href $rel) + '</d:href><d:propstat><d:prop>')
    [void]$sb.Append('<d:displayname>' + (Esc $selfName) + '</d:displayname>')
    [void]$sb.Append('<d:resourcetype><d:collection/></d:resourcetype>')
    [void]$sb.Append('</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>')
    # 子项
    foreach ($it in $items) {
        $childRel = if ($rel) { $rel + '/' + $it.n } else { $it.n }
        $href = if ($it.d) { Dav-Href $childRel } else { ('/dav/' + ($childRel -replace ' ', '%20')) }
        [void]$sb.Append('<d:response><d:href>' + $href + '</d:href><d:propstat><d:prop>')
        [void]$sb.Append('<d:displayname>' + (Esc $it.n) + '</d:displayname>')
        if ($it.d) {
            [void]$sb.Append('<d:resourcetype><d:collection/></d:resourcetype>')
        } else {
            [void]$sb.Append('<d:resourcetype/>')
            [void]$sb.Append('<d:getcontentlength>' + $it.s + '</d:getcontentlength>')
            [void]$sb.Append('<d:getcontenttype>' + $it.t + '</d:getcontenttype>')
        }
        [void]$sb.Append('</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>')
    }
    [void]$sb.Append('</d:multistatus>')
    $data = [System.Text.Encoding]::UTF8.GetBytes($sb.ToString())
    $ctx.Response.StatusCode = 207
    $ctx.Response.ContentType = 'application/xml; charset=utf-8'
    $ctx.Response.Headers.Add('DAV', '1, 2')
    $ctx.Response.ContentLength64 = $data.Length
    $ctx.Response.OutputStream.Write($data, 0, $data.Length)
    $ctx.Response.OutputStream.Close()
    Write-Output ("PROPFIND " + $ctx.Request.RawUrl + " -> 207 " + $data.Length + " bytes")
}

while ($listener.IsListening) {
    try {
        $ctx = $listener.GetContext()
        $path = $ctx.Request.Url.AbsolutePath.ToLower()
        $method = $ctx.Request.HttpMethod.ToUpper()
        if ($path.StartsWith('/dav')) {
            $raw = [System.Uri]::UnescapeDataString($ctx.Request.Url.AbsolutePath)
            $rel = $raw.Substring(4).Trim('/')
            if ($method -eq 'PROPFIND') {
                Dav-Respond $ctx $rel
            } elseif ($method -eq 'OPTIONS') {
                $ctx.Response.StatusCode = 200
                $ctx.Response.Headers.Add('DAV', '1, 2')
                $ctx.Response.Headers.Add('Allow', 'OPTIONS, PROPFIND, GET')
                $ctx.Response.OutputStream.Close()
            } else {
                $ctx.Response.StatusCode = 404
                $ctx.Response.OutputStream.Close()
            }
            continue
        }
        if ($path -eq '/tvbox.json') {
            Send-File $ctx 'tvbox.json' 'application/json; charset=utf-8'
        } elseif ($path -eq '/vod/' -or $path -eq '/vod' -or $path -eq '/api.php') {
            Send-File $ctx 'vod.json' 'application/json; charset=utf-8'
        } elseif ($path -eq '/live.m3u') {
            Send-File $ctx 'live.m3u' 'audio/x-mpegurl; charset=utf-8'
        } elseif ($path -eq '/poster.png') {
            Send-File $ctx 'poster.png' 'image/png'
        } else {
            $ctx.Response.StatusCode = 404
            $ctx.Response.OutputStream.Close()
        }
    } catch {
        try { $ctx.Response.OutputStream.Close() } catch { }
    }
}
