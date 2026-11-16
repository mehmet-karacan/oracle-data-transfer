<#
.SYNOPSIS
Oracle Data Transfer için Java dahil yeni Windows x64 geliştirme paketi üretir.
.DESCRIPTION
Doğrulanmış Temurin arşivini yeni geçici araç klasörüne açar. Birim testlerini, runtime bağımlılık kopyasını ve SBOM üretimini çalıştırır.
Jlink ile çalışma zamanı oluşturur, lisansları korur, proje belgelerini kopyalar, dosya manifesti ve ZIP özeti yazar. Mevcut çıktıyı değiştirmez veya silmez.
Bu betik canlı Oracle kabulünün ya da sürüm adayı onayının yerine geçmez. Başarısız kısmi çıktı inceleme için kalır.
.NOTES
Author: Mehmet KARACAN
Date: 2026-11-14
#>
#requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$RuntimeArchive,
    [Parameter(Mandatory)][string]$Destination
)
$ErrorActionPreference='Stop'
$repository=Split-Path -Parent $PSScriptRoot
$destinationPath=[IO.Path]::GetFullPath($Destination)
$archivePath=(Resolve-Path -LiteralPath $RuntimeArchive).Path
$descriptor=Get-Content -LiteralPath (Join-Path $repository 'distribution/runtime-windows-x64.json') -Raw | ConvertFrom-Json
if(-not $IsWindows){throw 'Bu paketleme betiği Windows x64 gerektirir.'}
if((Get-FileHash -LiteralPath $archivePath -Algorithm SHA256).Hash.ToLowerInvariant() -ne $descriptor.archiveSha256){throw 'Java arşiv özeti doğrulanamadı.'}
foreach($path in @($destinationPath,($destinationPath+'.zip'),($destinationPath+'.zip.sha256'))){if(Test-Path -LiteralPath $path){throw 'Hedef çıktı zaten var. Yeni bir çıktı yolu seçin.'}}
$parent=Get-Item -LiteralPath ([IO.Path]::GetDirectoryName($destinationPath))
while($null -ne $parent){if($parent.Attributes -band [IO.FileAttributes]::ReparsePoint){throw 'Bağlantılı çıktı yolu kullanılamaz.'};$parent=$parent.Parent}
$targetRoot=Join-Path $repository 'target'
if(-not (Test-Path -LiteralPath $targetRoot)){$null=New-Item -ItemType Directory -Path $targetRoot}
if((Get-Item -LiteralPath $targetRoot).Attributes -band [IO.FileAttributes]::ReparsePoint){throw 'Bağlantılı derleme klasörü kullanılamaz.'}
$toolRoot=Join-Path $targetRoot ('portable-tools-'+[guid]::NewGuid().ToString())
$buildRoot=Join-Path $targetRoot ('portable-build-'+[guid]::NewGuid().ToString())
$null=New-Item -ItemType Directory -Path $toolRoot
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip=[IO.Compression.ZipFile]::OpenRead($archivePath)
try {
    foreach($entry in $zip.Entries){
        $path=[IO.Path]::GetFullPath((Join-Path $toolRoot $entry.FullName))
        if(-not $path.StartsWith($toolRoot+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)){throw 'Java arşivinde geçersiz yol.'}
    }
}finally{$zip.Dispose()}
[IO.Compression.ZipFile]::ExtractToDirectory($archivePath,$toolRoot)
$roots=@(Get-ChildItem -LiteralPath $toolRoot -Directory)
if($roots.Count -ne 1){throw 'Java arşiv kökü doğrulanamadı.'}
$jdkPath=$roots[0].FullName
$release=ConvertFrom-StringData (Get-Content -LiteralPath (Join-Path $jdkPath 'release') -Raw)
if($release.JAVA_RUNTIME_VERSION.Trim('"') -ne $descriptor.runtimeVersion -or $release.IMPLEMENTOR.Trim('"') -ne $descriptor.vendor -or $release.OS_ARCH.Trim('"') -ne 'x86_64'){throw 'Java sürümü veya mimarisi uyuşmuyor.'}
$previousJava=$env:JAVA_HOME
$previousLocation=Get-Location
try {
    Set-Location -LiteralPath $repository
    $env:JAVA_HOME=$jdkPath
    $null=New-Item -ItemType Directory -Path $destinationPath
    & (Join-Path $repository 'mvnw.cmd') -B -Pportable-package "-Dportable.output=$destinationPath" "-Dodt.build.directory=$buildRoot" package
    if($LASTEXITCODE -ne 0){throw 'Maven paketleme veya birim testleri başarısız.'}
    [xml]$project=Get-Content -LiteralPath (Join-Path $repository 'pom.xml') -Raw
    $jarName=$project.project.artifactId+'-'+$project.project.version+'.jar'
    Copy-Item -LiteralPath (Join-Path $buildRoot $jarName) -Destination (Join-Path $destinationPath 'lib/oracle-data-transfer.jar')
    & (Join-Path $jdkPath 'bin/jlink.exe') --add-modules ALL-MODULE-PATH --strip-debug --no-header-files --no-man-pages --output (Join-Path $destinationPath 'runtime')
    if($LASTEXITCODE -ne 0){throw 'Java çalışma zamanı oluşturulamadı.'}
    Copy-Item -LiteralPath (Join-Path $jdkPath 'NOTICE') -Destination (Join-Path $destinationPath 'runtime/NOTICE')
    Copy-Item -LiteralPath (Join-Path $repository 'distribution/odt.cmd') -Destination $destinationPath
    Copy-Item -LiteralPath (Join-Path $repository 'distribution/README.md') -Destination $destinationPath
    Copy-Item -LiteralPath (Join-Path $repository 'distribution/runtime-windows-x64.json') -Destination (Join-Path $destinationPath 'metadata/runtime-source.json')
    Copy-Item -LiteralPath (Join-Path $repository 'docs') -Destination (Join-Path $destinationPath 'docs') -Recurse
    Copy-Item -LiteralPath (Join-Path $repository 'examples') -Destination (Join-Path $destinationPath 'examples') -Recurse
    $gitHead=(& git rev-parse HEAD).Trim()
    if($LASTEXITCODE -ne 0){throw 'Kaynak Git kimliği okunamadı.'}
    $dirty=@(& git status --porcelain).Count -gt 0
    $sourceInventory=@(& git ls-files --cached --others --exclude-standard | Sort-Object -Unique | ForEach-Object {
        $sourcePath=Join-Path $repository $_
        if(Test-Path -LiteralPath $sourcePath -PathType Leaf){[ordered]@{path=$_;sha256=(Get-FileHash -LiteralPath $sourcePath -Algorithm SHA256).Hash.ToLowerInvariant()}}
    })
    $sourceBytes=[Text.Encoding]::UTF8.GetBytes(($sourceInventory | ConvertTo-Json -Compress -Depth 4))
    $sourceHash=[Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($sourceBytes)).ToLowerInvariant()
    $files=@(Get-ChildItem -LiteralPath $destinationPath -File -Recurse | Sort-Object FullName | ForEach-Object {
        if($_.Attributes -band [IO.FileAttributes]::ReparsePoint){throw 'Paket içinde bağlantılı dosya olamaz.'}
        [ordered]@{path=[IO.Path]::GetRelativePath($destinationPath,$_.FullName).Replace('\','/');bytes=$_.Length;sha256=(Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant()}
    })
    $manifest=[ordered]@{formatVersion=1;product='Oracle Data Transfer';version=$project.project.version;platform=$descriptor.platform;runtimeVersion=$descriptor.runtimeVersion;runtimeArchiveSha256=$descriptor.archiveSha256;gitHead=$gitHead;dirty=$dirty;sourceTreeSha256=$sourceHash;createdAt=[DateTime]::UtcNow.ToString('o');releaseCandidate=$false;files=$files}
    [IO.File]::WriteAllText((Join-Path $destinationPath 'manifest.json'),($manifest | ConvertTo-Json -Depth 8),[Text.UTF8Encoding]::new($false))
    [IO.Compression.ZipFile]::CreateFromDirectory($destinationPath,($destinationPath+'.zip'))
    $zipHash=(Get-FileHash -LiteralPath ($destinationPath+'.zip') -Algorithm SHA256).Hash.ToLowerInvariant()
    [IO.File]::WriteAllText(($destinationPath+'.zip.sha256'),($zipHash+'  '+[IO.Path]::GetFileName($destinationPath)+'.zip'+[Environment]::NewLine),[Text.UTF8Encoding]::new($false))
    [ordered]@{directory=$destinationPath;archive=$destinationPath+'.zip';sha256=$zipHash;releaseCandidate=$false} | ConvertTo-Json
}finally{$env:JAVA_HOME=$previousJava;Set-Location -LiteralPath $previousLocation}
