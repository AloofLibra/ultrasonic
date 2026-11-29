param(
    [string]$Serial = 'emulator-5556',
    [string]$Package = 'org.mywave.player.debug'
)
$ErrorActionPreference = 'Stop'
if ($Serial -notmatch '^emulator-\d+$') { throw 'This fixture only controls an emulator.' }
$adb = 'C:\Android\platform-tools\adb.exe'
if ($Package -notin @('org.mywave.player', 'org.mywave.player.debug')) {
    throw 'This fixture only controls MyWave test installations.'
}
$package = $Package
$uiFile = Join-Path $PSScriptRoot "../artifacts/ui/setup-$Serial-$Package.xml"
function Read-Ui {
    & $adb -s $Serial shell uiautomator dump /data/local/tmp/setup-window.xml | Out-Null
    $ErrorActionPreference = 'Continue'
    & $adb -s $Serial pull /data/local/tmp/setup-window.xml $uiFile 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Could not read emulator UI.' }
    [xml](Get-Content -LiteralPath $uiFile -Raw)
}
function Tap-Node($Node) {
    if (!$Node) { throw 'UI target missing' }
    $bounds = [regex]::Matches($Node.bounds, '\d+') | ForEach-Object { [int]$_.Value }
    & $adb -s $Serial shell input tap (($bounds[0]+$bounds[2])/2) (($bounds[1]+$bounds[3])/2)
    Start-Sleep -Milliseconds 350
}
function Tap-Id([string]$Id) {
    $ui = Read-Ui
    Tap-Node $ui.SelectSingleNode("//node[@resource-id='$package" + ":id/$Id']")
}
function Set-Field([string]$Id, [string]$Value) {
    $ui = Read-Ui
    $container = $ui.SelectSingleNode("//node[@resource-id='$package" + ":id/$Id']")
    Tap-Node $container.SelectSingleNode(".//node[@class='android.widget.EditText']")
    & $adb -s $Serial shell input keyevent 123
    $backspaces = 1..48 | ForEach-Object { '67' }
    & $adb -s $Serial shell input keyevent @backspaces
    & $adb -s $Serial shell input text $Value
    & $adb -s $Serial shell input keyevent 4
    Start-Sleep -Milliseconds 350
}
Tap-Id 'server_add_fab'
Set-Field 'edit_server_name' 'MyWaveMock'
Set-Field 'edit_server_address' 'http://10.0.2.2:8765'
Set-Field 'edit_server_username' 'test'
Set-Field 'edit_server_password' 'test'
for ($attempt = 0; $attempt -lt 4; $attempt++) {
    $ui = Read-Ui
    $save = $ui.SelectSingleNode("//node[@resource-id='$package" + ":id/edit_save']")
    if ($save) { Tap-Node $save; break }
    $root = $ui.SelectSingleNode('//node')
    $width = ([regex]::Matches($root.bounds, '\d+') | ForEach-Object { [int]$_.Value })[2]
    $height = ([regex]::Matches($root.bounds, '\d+') | ForEach-Object { [int]$_.Value })[3]
    & $adb -s $Serial shell input swipe ([int]($width * .8)) ([int]($height * .8)) ([int]($width * .8)) ([int]($height * .3)) 400
}
$ui = Read-Ui
$server = $ui.SelectSingleNode("//node[@text='MyWaveMock']")
if (!$server) { throw 'Mock server was not saved.' }
Tap-Node $server
Tap-Id 'nav_home'
Write-Output "Configured disposable mock on $Serial"
