# Run with JDK 17 test JAR already listening on 127.0.0.1:8081 and local FE proxy on 19528.
param([Parameter(Mandatory)][ValidateSet('A','B1','B2','B3')] [string]$Phase,
      [ValidateSet('round','v23','v32','v38','v38r')] [string]$Snapshot='round', [switch]$ExtendedOnly)
$ErrorActionPreference = 'Stop'
$lab = Join-Path $env:LOCALAPPDATA 'tb-63ff61a'
$port = if ($Phase -eq 'A') { '56431' } else { '56432' }
$database = @{A='tb_round_a';B1='tb_round_b1';B2='tb_round_b2';B3='tb_round_b2'}[$Phase].Replace('tb_round_', "tb_${Snapshot}_")
if ($env:PGHOST -ne '127.0.0.1' -or $env:PGPORT -ne $port -or $env:PGDATABASE -ne $database -or
    $env:E2E_BASE_URL -ne 'http://127.0.0.1:19528' -or $env:E2E_MST -ne '9900000001' -or !$env:PURCHASE_TEST_PASSWORD) {
    throw 'Expected local synthetic fixture'
}
$actual = psql -XAtw -c "select inet_server_addr(),inet_server_port(),current_database(),current_setting('data_directory')"
if ($actual -ne "127.0.0.1|$port|$database|$($lab.Replace('\','/'))/$port") { throw 'Wrong server' }
$listener = Get-NetTCPConnection -State Listen -LocalPort 8081
if ($listener.OwningProcess -ne (Get-Content "$lab/java.pid") -or $listener.LocalAddress -notin '127.0.0.1','::ffff:127.0.0.1') {
    throw 'Unexpected listener'
}
$source = psql -XAtw -c "select count(*),md5(string_agg(pg_get_functiondef(p.oid),'|' order by proname)) from pg_proc p where p.prokind='p' and p.pronamespace='public'::regnamespace"
# Full replay includes the baseline SEC SP-1 cleanup in product-v5.sql.
$expectedSource = if ($Snapshot -in 'v32','v38','v38r' -and $Phase -ne 'A') {
    '12|857202e8b9c8cdd9c4c36bf8b360a0eb'
} else { '16|e4ceceb783c0557b51e643ec2637b195' }
if ($source -ne $expectedSource) { throw 'Unexpected legacy procedure definitions' }
$ready = psql -XAtw -c "select exists(select from pg_stat_activity where datname=current_database() and usename='tb_app') and (select count(*) from pg_proc where prokind='p')=$(if ($Phase -eq 'A'){16}elseif ($Snapshot -eq 'v23'){135}elseif ($Snapshot -eq 'v32'){275}elseif ($Snapshot -in 'v38','v38r'){395}else{65})"
if ($ready -ne 't') { throw 'Missing application connection or unexpected schema' }
function Invoke-NodeTest([string]$Script, [string]$Option) {
    if ($Option) { node $Script $Option } else { node $Script }
    if ($LASTEXITCODE) { throw "Failure in $Script $Option" }
}
$env:NODE_PATH = "$lab/fe/node_modules"
if ($ExtendedOnly) {
    if ($Snapshot -notin 'v38','v38r') { throw 'Extended checks require the v38 fixture' }
    $count = psql -XAtw -c "select count(*) from purchase.receipt"
    if ([int]$count -lt 1) { throw 'Complete the purchase matrix before extended checks' }
    psql -Xw -v ON_ERROR_STOP=1 -f src/test/extended-fixture.sql
    if ($LASTEXITCODE) { throw 'Extended fixture failed' }
    foreach ($option in '--extended','--service','--portal-baseline') {
        Invoke-NodeTest src/test/purchase-browser.cjs $option
    }
    return
}
if ($Phase -eq 'B3') {
    $env:E2E_USERNAME = 'nguoiduyet'
    Invoke-NodeTest src/test/period-contract.mjs
    Invoke-NodeTest src/test/portal-contract.mjs
    Invoke-NodeTest src/test/purchase-contract.mjs --resume
    Invoke-NodeTest "$lab/fe/tests/e2e/account-lookup.cjs"
    Invoke-NodeTest src/test/purchase-browser.cjs --trace
    Invoke-NodeTest src/test/purchase-browser.cjs
} else {
    $count = psql -XAtw -c "select (select count(*) from purchase.receipt)+(select count(*) from portal_v2.unit_access)"
    if ($count -ne '0') { throw 'Start from a new clone of tb_template' }
    $env:E2E_USERNAME = 'nguoilap'
    Invoke-NodeTest src/test/purchase-workflow.mjs
    Invoke-NodeTest "$lab/fe/tests/e2e/account-lookup.cjs"
    Invoke-NodeTest src/test/purchase-browser.cjs
    Invoke-NodeTest src/test/purchase-browser.cjs --trace
    Invoke-NodeTest src/test/purchase-contract.mjs
    psql -Xw -v ON_ERROR_STOP=1 -c "insert into portal_v2.unit_access values ('9900000001','pilot-2','manager',true),('9900000001','pilot-1','accountant',false)"
    if ($LASTEXITCODE) { throw 'Role setup failed' }
    $env:TEST_NEW_MST='9900007001'
    $env:TEST_REVIEW_ID='da1afefd-dcaa-474d-850d-bbfa1889f041'
    foreach ($test in 'period-contract','portal-contract','portal-actions','workspace-contract','invoice-contract','unit-contract',
            'user-contract','notices-contract','onboarding-contract','catalog-contract','review-contract') {
        Invoke-NodeTest "src/test/$test.mjs"
    }
    $env:TEST_REVIEW_ID='da1afefd-dcaa-474d-850d-bbfa1889f042'
    Invoke-NodeTest src/test/core-contract.mjs
    Invoke-NodeTest src/test/period-contract.mjs
    Invoke-NodeTest src/test/portal-contract.mjs
}
psql -XAtw -v ON_ERROR_STOP=1 -f src/test/purchase-reconcile.sql
if ($LASTEXITCODE) { throw 'Reconciliation failed' }
