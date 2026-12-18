[CmdletBinding()]
param(
  [Parameter(Mandatory)][string]$Root,
  [Parameter(Mandatory)][string]$Archive,
  [Parameter(Mandatory)][ValidatePattern('^[A-Fa-f0-9]{64}$')][string]$ArchiveSha256,
  [Parameter(Mandatory)][string]$PriorArchive,
  [Parameter(Mandatory)][ValidatePattern('^[A-Fa-f0-9]{64}$')][string]$PriorSha256,
  [ValidateRange(1024,65535)][int]$Port=8082
)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
function FileHash([string]$Path) { (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash }
function PlainPath([string]$Path) {
  $cursor=[IO.Path]::GetFullPath($Path)
  while($cursor) {
    if(Test-Path -LiteralPath $cursor) {
      $item=Get-Item -LiteralPath $cursor -Force
      if($item.Attributes -band [IO.FileAttributes]::ReparsePoint){throw "Reparse points are not allowed: $cursor"}
    }
    $up=[IO.Path]::GetDirectoryName($cursor)
    if(!$up -or $up -eq $cursor){break}
    $cursor=$up
  }
}
function Inside([string]$Base,[string]$Relative) {
  if([IO.Path]::IsPathRooted($Relative)){throw "Unexpected absolute update member."}
  $result=[IO.Path]::GetFullPath([IO.Path]::Combine($Base,$Relative))
  if(!$result.StartsWith($Base.TrimEnd('\')+'\',[StringComparison]::OrdinalIgnoreCase)){throw "Path escaped its update folder."}
  PlainPath $result
  return $result
}
function CreateParent([string]$Path) {
  $dir=[IO.Path]::GetDirectoryName($Path)
  if(!(Test-Path -LiteralPath $dir)){New-Item -ItemType Directory -Path $dir -Force | Out-Null}
}
function MoveSafe([string]$FromBase,[string]$FromRelative,[string]$ToBase,[string]$ToRelative) {
  $from=Inside $FromBase $FromRelative
  $to=Inside $ToBase $ToRelative
  if(!(Test-Path -LiteralPath $from) -or (Test-Path -LiteralPath $to)){throw "Unexpected move state: $FromRelative"}
  CreateParent $to
  Move-Item -LiteralPath $from -Destination $to
}
function StartOrbit([string]$HealthLogStem,[bool]$Previous) {
  $run=Inside $Root 'run'
  $java=(Get-Command java -ErrorAction Stop).Source
  $args=@('-jar','gymdesk.jar','--server.address=127.0.0.1',"--server.port=$Port",'--spring.web.resources.static-locations=file:./web/')
  if(!$Previous){
    $args+=@('--spring.config.additional-location=optional:file:./installation.properties','--gym.payment.allow-simulation=false','--gym.member.demo-sms=false')
  }else{
    $args+=@('--gym.demo=true','--gym.member.demo-sms=true')
  }
  Start-Process -FilePath $java -ArgumentList $args -WorkingDirectory $run -WindowStyle Hidden -RedirectStandardOutput (Join-Path $run ($HealthLogStem+'.log')) -RedirectStandardError (Join-Path $run ($HealthLogStem+'-error.log')) -PassThru
}
$Root=(Resolve-Path -LiteralPath $Root).ProviderPath.TrimEnd('\')
PlainPath $Root
$parent=[IO.Path]::GetDirectoryName($Root)
if([IO.Path]::GetFileName($Root) -notin @('NadiOrbit-RC','NadiOrbit')){throw 'Select the exact existing NadiOrbit installation.'}
$oldJar=Inside $Root 'run\gymdesk.jar'
$oldIndex=Inside $Root 'run\web\index.html'
if(!(Test-Path -LiteralPath $oldJar) -or !(Test-Path -LiteralPath $oldIndex)){throw 'Existing installation not found.'}
PlainPath $Archive
PlainPath $PriorArchive
if((FileHash $Archive) -ne $ArchiveSha256 -or (FileHash $PriorArchive) -ne $PriorSha256){throw 'Archive checksum verification failed. Nothing was changed.'}
$stamp=(Get-Date -Format 'yyyyMMdd-HHmmss')+'-'+([guid]::NewGuid().ToString('N').Substring(0,6))
$work=Inside $parent ('.nadiorbit-update-'+$stamp)
$backup=Inside $parent ('NadiOrbit-backup-'+$stamp)
New-Item -ItemType Directory -Path $work,$backup | Out-Null
$stage=Inside $work 'next'
$prior=Inside $work 'prior'
Expand-Archive -LiteralPath $Archive -DestinationPath $stage
Expand-Archive -LiteralPath $PriorArchive -DestinationPath $prior
if((FileHash (Inside $prior 'run\gymdesk.jar')) -ne (FileHash $oldJar)){throw 'Installed JAR differs from the known previous release; no overwrite.'}
$manifest=Get-Content -LiteralPath (Inside $stage 'run\web\release.json') -Raw | ConvertFrom-Json
if($manifest.version -ne '1.2.0'){throw 'Unexpected candidate version.'}

# Check that every release-managed source file being replaced still matches its supplied baseline.
$overlays=@()
foreach($f in Get-ChildItem -LiteralPath $stage -Force -Recurse -File) {
  $rel=[IO.Path]::GetRelativePath($stage,$f.FullName)
  if($rel -match '^run\\'){continue}
  $d=Inside $Root $rel
  $before=Inside $prior $rel
  if(Test-Path -LiteralPath $d){
    if((FileHash $f.FullName) -eq (FileHash $d)){continue}
    if(!(Test-Path -LiteralPath $before) -or (FileHash $before) -ne (FileHash $d)){throw "Locally edited file: $rel. No app files were overwritten."}
  }
  $overlays+=@([pscustomobject]@{Rel=$rel;From=$f.FullName;To=$d;Existed=(Test-Path -LiteralPath $d)})
}
$checkedWeb=Inside $Root 'run\web'
foreach($f in Get-ChildItem -LiteralPath $checkedWeb -Force -Recurse -File){
  $rel=[IO.Path]::GetRelativePath($Root,$f.FullName)
  $d=Inside $prior $rel
  if(!(Test-Path -LiteralPath $d) -or (FileHash $d) -ne (FileHash $f.FullName)){throw "Local web file differs from release: $rel. No app files were overwritten."}
}
$oldPid=$null
$listen=@(Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object -ExpandProperty OwningProcess -Unique)
if($listen.Count -gt 1){throw 'More than one service appears to own the update port.'}
if($listen.Count -eq 0){
  $tcp=[Net.Sockets.TcpClient]::new()
  try { $tcp.Connect('127.0.0.1',$Port) } catch [Net.Sockets.SocketException] {}
  $reachable=$tcp.Connected
  $tcp.Dispose()
  if($reachable){throw 'The port responds but its owner cannot be verified. No files were touched.'}
}
if($listen.Count -eq 1){
  $oldPid=[int]$listen[0]
  $proc=Get-CimInstance Win32_Process -Filter "ProcessId=$oldPid"
  if(!$proc -or $proc.Name -ne 'java.exe' -or $proc.CommandLine -notmatch '\bgymdesk\.jar\b'){throw 'Refusing to stop a process not known to be NadiOrbit.'}
  $oldPage=Invoke-WebRequest -Uri "http://127.0.0.1:$Port/" -TimeoutSec 4
  $oldHtml=Get-Content -LiteralPath $oldIndex -Raw
  if($oldPage.Content.Trim() -ne $oldHtml.Trim()){throw 'The running page does not match this installation. No process was stopped.'}
  Stop-Process -Id $oldPid -ErrorAction Stop
  Wait-Process -Id $oldPid -Timeout 10 -ErrorAction SilentlyContinue
  if(Get-Process -Id $oldPid -ErrorAction SilentlyContinue){throw 'The previous process did not stop.'}
}

$data=Inside $Root 'run\data'
$hadData=Test-Path -LiteralPath $data
$backupData=Inside $backup 'data-cold'
$changed=@()
$oldWebMoved=$false
$oldJarMoved=$false
$localConfigCreated=$false
$new=$null
$installation=Inside $Root 'run\installation.properties'
try {
  if($hadData){
    foreach($f in Get-ChildItem -LiteralPath $data -Force -Recurse){PlainPath $f.FullName}
    Copy-Item -LiteralPath $data -Destination $backupData -Recurse
    foreach($f in Get-ChildItem -LiteralPath $data -Force -Recurse -File){
      $copy=Inside $backupData ([IO.Path]::GetRelativePath($data,$f.FullName))
      if((FileHash $copy) -ne (FileHash $f.FullName)){throw 'Cold database backup checksum mismatch.'}
    }
  }
  foreach($o in $overlays) {
    if($o.Existed){
      $save=Inside $backup ('source\'+$o.Rel);CreateParent $save
      Copy-Item -LiteralPath $o.To -Destination $save
    }
    $changed+=@($o)
    CreateParent $o.To
    Copy-Item -LiteralPath $o.From -Destination $o.To -Force
  }
  MoveSafe $Root 'run\gymdesk.jar' $backup 'runtime\gymdesk.jar'
  $oldJarMoved=$true
  MoveSafe $Root 'run\web' $backup 'runtime\web'
  $oldWebMoved=$true
  MoveSafe $stage 'run\gymdesk.jar' $Root 'run\gymdesk.jar'
  MoveSafe $stage 'run\web' $Root 'run\web'
  if(!(Test-Path -LiteralPath $installation)) {
    # Preserve the already installed loopback accounts. Checkout and SMS simulation remain OFF.
    Set-Content -LiteralPath $installation -Value @('gym.demo=true','gym.payment.allow-simulation=false','gym.member.demo-sms=false') -Encoding utf8
    $localConfigCreated=$true
  }
  $new=StartOrbit ('nadiorbit-'+$stamp) $false
  $ready=$false
  for($i=0;$i -lt 35;$i++){
    Start-Sleep -Seconds 1
    if($new.HasExited){break}
    try{
      $v=Invoke-RestMethod -Uri "http://127.0.0.1:$Port/release.json" -TimeoutSec 3
      $methods=Invoke-RestMethod -Uri "http://127.0.0.1:$Port/api/platform/payment-options" -TimeoutSec 3
      if($v.version -eq '1.2.0' -and !$methods.demo -and @($methods.methods).Count -eq 0){$ready=$true;break}
    } catch {}
  }
  if(!$ready){throw 'New service did not pass the version/offline checkout verification.'}
  Write-Output "Verified NadiOrbit $($v.version) on port $Port, PID $($new.Id). Database directory kept in place."
  Write-Output "Cold rollback backup: $backup"
} catch {
  $why=$_.Exception.Message
  if($new -and !$new.HasExited) {Stop-Process -Id $new.Id -ErrorAction SilentlyContinue;Wait-Process -Id $new.Id -Timeout 10 -ErrorAction SilentlyContinue}
  if($oldWebMoved){
    if(Test-Path -LiteralPath (Inside $Root 'run\web')){MoveSafe $Root 'run\web' $backup 'failed\web'}
    MoveSafe $backup 'runtime\web' $Root 'run\web'
  }
  if($oldJarMoved){
    if(Test-Path -LiteralPath (Inside $Root 'run\gymdesk.jar')){MoveSafe $Root 'run\gymdesk.jar' $backup 'failed\gymdesk.jar'}
    MoveSafe $backup 'runtime\gymdesk.jar' $Root 'run\gymdesk.jar'
  }
  if($new){
    if(Test-Path -LiteralPath $data){MoveSafe $Root 'run\data' $backup 'failed\data'}
    if($hadData){Copy-Item -LiteralPath $backupData -Destination $data -Recurse}
  }
  if($localConfigCreated -and (Test-Path -LiteralPath $installation)){MoveSafe $Root 'run\installation.properties' $backup 'failed\installation.properties'}
  foreach($o in $changed){
    if($o.Existed){Copy-Item -LiteralPath (Inside $backup ('source\'+$o.Rel)) -Destination $o.To -Force}
    elseif(Test-Path -LiteralPath $o.To){MoveSafe $Root $o.Rel $backup ('failed\source\'+$o.Rel)}
  }
  if($oldPid){StartOrbit ('nadiorbit-rollback-'+$stamp) $true | Out-Null}
  throw "Upgrade did not verify; previous release restored. Cause: $why"
}
