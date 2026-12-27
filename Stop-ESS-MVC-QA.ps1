$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath $PSScriptRoot).Path
if ((Split-Path -Leaf $root) -ne 'ESS_MVC') { throw 'Incorrect ESS_MVC root' }
$runtime=Join-Path $root 'mvc-runtime'
function Stop-Owned([string]$file,[string]$expectedName,[string]$identity) {
    $path=Join-Path $runtime $file
    if (-not (Test-Path -LiteralPath $path)) { return }
    $pidNumber=[int](Get-Content -LiteralPath $path -Raw)
    $proc=Get-CimInstance Win32_Process -Filter "ProcessId=$pidNumber" -ErrorAction SilentlyContinue
    if (-not $proc) { return }
    if ($proc.Name -ne $expectedName -or -not $proc.CommandLine -or $proc.CommandLine.IndexOf($identity,[StringComparison]::OrdinalIgnoreCase) -lt 0) { throw "PID identity mismatch: $pidNumber; refusing stop" }
    if ($expectedName -eq 'mysqld.exe') {
        $credentials=Get-Content -LiteralPath (Join-Path $runtime 'secrets.json') -Raw | ConvertFrom-Json
        try { $env:MYSQL_PWD=$credentials.RootPassword
            & 'C:\xampp\mysql\bin\mysqladmin.exe' --no-defaults --protocol=TCP --host=127.0.0.1 --port=33382 --user=root shutdown
            if ($LASTEXITCODE -ne 0) { throw 'MariaDB graceful shutdown failed; no force kill' }
        } finally { Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue }
    } else { Stop-Process -Id $pidNumber }
}
Stop-Owned 'ess-mvc-app-process-id.txt' 'java.exe' (Join-Path $root 'backend\target\ess-mvc-1.0.0-SNAPSHOT.jar')
Stop-Owned 'ess-mvc-db-process-id.txt' 'mysqld.exe' (Join-Path $runtime 'db')
Write-Host 'Stopped only verified ESS_MVC processes.'
