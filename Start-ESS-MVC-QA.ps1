[CmdletBinding()]
param([switch]$PrepareOnly,[switch]$LegacyPolicy,[switch]$LowMemory,[switch]$ScaleQA)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath $PSScriptRoot).Path
if ((Split-Path -Leaf $root) -ne 'ESS_MVC' -or -not (Test-Path -LiteralPath (Join-Path $root 'MVC-HANDOFF\BASELINE-MANIFEST.json'))) { throw 'Incorrect ESS_MVC root' }
$runtime = Join-Path $root 'mvc-runtime'
$db = Join-Path $runtime 'db'
$secret = Join-Path $runtime 'secrets.json'
$mysqlBin = 'C:\xampp\mysql\bin'
$serverPort=33382
$appPort=15267
$scaleRuntime=Join-Path $runtime 'scale-qa'
$schema=if($ScaleQA){'ess_mvc_scale_qa'}else{'ess_mvc_test'}
$dbUser=if($ScaleQA){'ess_mvc_scale_qa'}else{'ess_mvc'}
function RandomHex([int]$bytes) {
    $b = New-Object byte[] $bytes
    $rng=[System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($b) } finally { $rng.Dispose() }
    return ([BitConverter]::ToString($b)).Replace('-','').ToLowerInvariant()
}
function PortBusy([int]$port) {
    $listener = [System.Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners()
    return [bool]($listener | Where-Object Port -eq $port)
}
function AssertMemory([int]$MinimumMiB) {
    $free = [int](Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory / 1024
    if ($free -lt $MinimumMiB) { throw "RAM free below QA guard: $free MiB / $MinimumMiB MiB; do not close user apps automatically." }
}
foreach ($name in 'mysql_install_db.exe','mysqld.exe','mysql.exe','mysqldump.exe') {
    if (-not (Test-Path -LiteralPath (Join-Path $mysqlBin $name))) { throw "Missing local MariaDB tool: $name" }
}
# Low-memory demo budgets 256 MiB less Java heap and 32 MiB less
# InnoDB buffer (288 MiB total), so lower initial free-RAM guard by
# only 250 MiB; retain the 1800 MiB post-DB guard and no user-app shutdown.
$heapMiB=if($LowMemory){512}else{768}
$bufferMiB=if($LowMemory){96}else{128}
$initialGuardMiB=if($LowMemory){2350}else{2600}
AssertMemory $initialGuardMiB
if (PortBusy $appPort) { throw "Application port $appPort already in use; do not stop an unknown process" }
if (PortBusy 33383) { throw 'SMTP sink port occupied; abort to avoid unintended email' }
if (PortBusy $serverPort) { throw "MariaDB port $serverPort already in use; stop only confirmed ESS_MVC instance first" }
if (-not (Test-Path -LiteralPath $runtime)) { New-Item -ItemType Directory -Path $runtime | Out-Null }
$tmp=Join-Path $runtime 'tmp'; if (-not (Test-Path -LiteralPath $tmp)) { New-Item -ItemType Directory -Path $tmp | Out-Null }
if ($ScaleQA -and -not (Test-Path -LiteralPath $scaleRuntime)) { New-Item -ItemType Directory -Path $scaleRuntime | Out-Null }
if ((Test-Path -LiteralPath $db) -ne (Test-Path -LiteralPath $secret)) { throw 'Partial initialization detected; inspect without overwriting' }
if (-not (Test-Path -LiteralPath $db)) {
    $credentials=[ordered]@{RootPassword=(RandomHex 24); DbPassword=(RandomHex 24); JwtSecret=(RandomHex 48)}
    $credentials | ConvertTo-Json | Set-Content -LiteralPath $secret -Encoding utf8
    & (Join-Path $mysqlBin 'mysql_install_db.exe') "--datadir=$db" "--port=$serverPort" "--password=$($credentials.RootPassword)" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Isolated MariaDB initialization failed; preserve files' }
} else { $credentials=Get-Content -LiteralPath $secret -Raw | ConvertFrom-Json }
$log=Join-Path $runtime 'mariadb.log'
$pidFile=Join-Path $runtime 'mariadb.pid'
$args=@('--no-defaults','--console',"--basedir=C:\xampp\mysql", "--datadir=`"$db`"","--bind-address=127.0.0.1","--port=$serverPort","--pid-file=`"$pidFile`"","--log-error=`"$log`"","--tmpdir=`"$tmp`"","--innodb-buffer-pool-size=${bufferMiB}M",'--max-connections=25','--key-buffer-size=8M','--table-open-cache=128','--performance-schema=OFF')
$p=Start-Process -FilePath (Join-Path $mysqlBin 'mysqld.exe') -ArgumentList $args -WorkingDirectory $runtime -WindowStyle Hidden -PassThru
$p.Id | Set-Content -LiteralPath (Join-Path $runtime 'ess-mvc-db-process-id.txt')
try {
    $env:MYSQL_PWD=$credentials.RootPassword
    $mysql=Join-Path $mysqlBin 'mysql.exe'
    $conn=@('--no-defaults','--protocol=TCP','--host=127.0.0.1',"--port=$serverPort",'--user=root','--batch','--skip-column-names')
    $ready=$false
    for ($i=0; $i -lt 45; $i++) {
        if ($p.HasExited) { throw 'Isolated MariaDB exited; inspect mariadb.log' }
        $check=& $mysql @conn -e "SELECT @@port,@@datadir" 2>$null
        if ($LASTEXITCODE -eq 0 -and $check) { $ready=$true; break }; Start-Sleep -Seconds 1
    }
    if (-not $ready) { throw 'Isolated MariaDB did not become ready' }
    $parts=("$check" -split "`t")
    $actualDbPath=[System.IO.Path]::GetFullPath($parts[1].Trim().Replace('/','\')).TrimEnd('\')
    if ($parts[0] -ne "$serverPort" -or $actualDbPath -ne [System.IO.Path]::GetFullPath($db).TrimEnd('\')) { throw 'MariaDB target identity mismatch: refusing DDL' }
    $dbPassword=$credentials.DbPassword
    $jwtSecret=$credentials.JwtSecret
    if ($ScaleQA) {
        $scaleSecret=Join-Path $scaleRuntime 'secrets.json'
        if (-not (Test-Path -LiteralPath $scaleSecret)) {
            @{DbPassword=(RandomHex 24);JwtSecret=(RandomHex 48)} | ConvertTo-Json | Set-Content -LiteralPath $scaleSecret -Encoding utf8
        }
        $scaleCredentials=Get-Content -LiteralPath $scaleSecret -Raw | ConvertFrom-Json
        $dbPassword=$scaleCredentials.DbPassword; $jwtSecret=$scaleCredentials.JwtSecret
    }
    if ($dbPassword -notmatch '^[0-9a-f]{48}$' -or $jwtSecret -notmatch '^[0-9a-f]{96}$') { throw 'Unexpected isolated credentials format' }
    $sql="CREATE DATABASE IF NOT EXISTS $schema CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci; CREATE USER IF NOT EXISTS '$dbUser'@'localhost' IDENTIFIED BY '$dbPassword'; CREATE USER IF NOT EXISTS '$dbUser'@'127.0.0.1' IDENTIFIED BY '$dbPassword'; GRANT ALL PRIVILEGES ON $schema.* TO '$dbUser'@'localhost'; GRANT ALL PRIVILEGES ON $schema.* TO '$dbUser'@'127.0.0.1';"
    & $mysql @conn -e $sql
    if ($LASTEXITCODE -ne 0) { throw 'Database/user bootstrap failed' }
    $env:MYSQL_PWD=$dbPassword
    $appcheck=& $mysql --no-defaults --protocol=TCP --host=127.0.0.1 "--port=$serverPort" "--user=$dbUser" "--database=$schema" --batch --skip-column-names -e "SELECT @@port,DATABASE(),COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()"
    if ($LASTEXITCODE -ne 0 -or -not "$appcheck".StartsWith("$serverPort`t$schema`t")) { throw 'Application database identity check failed' }
    Write-Host "MariaDB rieng da xac minh: $appcheck"
    if ($PrepareOnly) { return }
    AssertMemory 1800
    $env:ESS_MVC_DB_PASSWORD=$dbPassword
    $env:ESS_MVC_JWT_SECRET=$jwtSecret
    $env:ESS_MVC_PORT="$appPort"
    $env:ESS_MVC_SECTION_ENABLED=if($LegacyPolicy){"false"}else{"true"}
    $env:ESS_MVC_SECTION_MUTATION_READY=$env:ESS_MVC_SECTION_ENABLED
    $env:JAVA_HOME='C:\Program Files\Java\jdk-25'
    $env:Path=(Join-Path $env:JAVA_HOME 'bin')+';'+$env:Path
    $jar=Join-Path $root 'backend\target\ess-mvc-1.0.0-SNAPSHOT.jar'
    if (-not (Test-Path -LiteralPath $jar)) { throw 'Build ESS_MVC backend jar first' }
    $working=if($ScaleQA){$scaleRuntime}else{$root}
    $logRoot=if($ScaleQA){$scaleRuntime}else{$runtime}
    $stdout=Join-Path $logRoot 'app.out.log'; $stderr=Join-Path $logRoot 'app.err.log'
    $javaArgs=@('-Xms128m',"-Xmx${heapMiB}m",'-Dfile.encoding=UTF-8',"-Djava.io.tmpdir=`"$tmp`"",'-jar',"`"$jar`"")
    if ($ScaleQA) {
        $scaleUrl='jdbc:mysql://127.0.0.1:33382/ess_mvc_scale_qa?useSSL=false&serverTimezone=Asia/Ho_Chi_Minh&allowPublicKeyRetrieval=true&characterEncoding=UTF-8'
        $javaArgs+=@('--app.mvc.scale-qa=true',"`"--spring.datasource.url=$scaleUrl`"",'--spring.datasource.username=ess_mvc_scale_qa','--app.backup.db-name=ess_mvc_scale_qa','--app.file.upload-dir=./uploads')
    }
    $app=Start-Process -FilePath (Join-Path $env:JAVA_HOME 'bin\java.exe') -ArgumentList $javaArgs -WorkingDirectory $working -RedirectStandardOutput $stdout -RedirectStandardError $stderr -WindowStyle Hidden -PassThru
    $app.Id | Set-Content -LiteralPath (Join-Path $runtime 'ess-mvc-app-process-id.txt')
    Write-Host "ESS_MVC PID $($app.Id); check http://127.0.0.1:15267/api/v1/mvc/login"
} finally {
    Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue
    Remove-Item Env:ESS_MVC_DB_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:ESS_MVC_JWT_SECRET -ErrorAction SilentlyContinue
}
