param(
    [string]$BaseUrl = "http://localhost:8080/api/v1"
)

$ErrorActionPreference = "Stop"

function Invoke-Api {
    param(
        [Parameter(Mandatory = $true)][string]$Method,
        [Parameter(Mandatory = $true)][string]$Url,
        [hashtable]$Headers = @{},
        [string]$Body = $null
    )

    $params = @{
        Method          = $Method
        Uri             = $Url
        Headers         = $Headers
        UseBasicParsing = $true
    }
    if ($PSVersionTable.PSVersion.Major -ge 7) {
        $params["SkipHttpErrorCheck"] = $true
    }
    if (-not [string]::IsNullOrEmpty($Body)) {
        $params["ContentType"] = "application/json"
        $params["Body"] = $Body
    }

    try {
        $resp = Invoke-WebRequest @params
        $content = if ($resp.Content -is [byte[]]) {
            [System.Text.Encoding]::UTF8.GetString($resp.Content)
        } else {
            [string]$resp.Content
        }
        $etag = $null
        if ($resp.Headers["ETag"]) {
            $etag = [string]($resp.Headers["ETag"] | Select-Object -First 1)
        }
        $json = $null
        if (-not [string]::IsNullOrWhiteSpace($content)) {
            try {
                $json = $content | ConvertFrom-Json
            }
            catch {
                $json = $null
            }
        }
        return [pscustomobject]@{
            StatusCode = [int]$resp.StatusCode
            ETag       = $etag
            Body       = $content
            Json       = $json
        }
    }
    catch [System.Net.WebException] {
        $webResp = $_.Exception.Response
        if ($null -eq $webResp) {
            throw
        }
        $status = [int]$webResp.StatusCode
        $etag = if ($webResp.Headers["ETag"]) { [string]($webResp.Headers["ETag"] | Select-Object -First 1) } else { $null }
        $reader = New-Object System.IO.StreamReader($webResp.GetResponseStream())
        $content = $reader.ReadToEnd()
        $reader.Close()
        $json = $null
        if (-not [string]::IsNullOrWhiteSpace($content)) {
            try {
                $json = $content | ConvertFrom-Json
            }
            catch {
                $json = $null
            }
        }
        return [pscustomobject]@{
            StatusCode = $status
            ETag       = $etag
            Body       = $content
            Json       = $json
        }
    }
    catch {
        if ($null -ne $_.Exception.Response) {
            $httpResp = $_.Exception.Response
            $status = [int]$httpResp.StatusCode
            $etag = $null
            $content = if ($_.ErrorDetails -and $_.ErrorDetails.Message) {
                [string]$_.ErrorDetails.Message
            } elseif ($httpResp.Content) {
                $httpResp.Content.ReadAsStringAsync().GetAwaiter().GetResult()
            } else {
                ""
            }
            $json = $null
            if (-not [string]::IsNullOrWhiteSpace($content)) {
                try {
                    $json = $content | ConvertFrom-Json
                }
                catch {
                    $json = $null
                }
            }
            return [pscustomobject]@{
                StatusCode = $status
                ETag       = $etag
                Body       = $content
                Json       = $json
            }
        }
        throw
    }
}

function Assert-Status {
    param(
        [Parameter(Mandatory = $true)]$Response,
        [Parameter(Mandatory = $true)][int]$Expected,
        [Parameter(Mandatory = $true)][string]$Step
    )
    if ($Response.StatusCode -ne $Expected) {
        throw "[$Step] Expected HTTP $Expected, got HTTP $($Response.StatusCode). Body: $($Response.Body)"
    }
}

function Get-NextWeekday {
    $date = (Get-Date).Date.AddDays(1)
    while ($date.DayOfWeek -eq [DayOfWeek]::Saturday -or $date.DayOfWeek -eq [DayOfWeek]::Sunday) {
        $date = $date.AddDays(1)
    }
    return $date.ToString("yyyy-MM-dd")
}

$runSuffix = Get-Date -Format "HHmmss"
$base = $BaseUrl.TrimEnd("/")

Write-Host "=== Unified Service Scheduler Demo Harness ($base) ===" -ForegroundColor Cyan

# Step 1: List dealerships
Write-Host "`n[Step 1] GET /dealerships" -ForegroundColor Yellow
$dealershipsResp = Invoke-Api -Method "GET" -Url "$base/dealerships"
Write-Host "HTTP $($dealershipsResp.StatusCode)"
Assert-Status -Response $dealershipsResp -Expected 200 -Step "Step 1"
$manNorth = $dealershipsResp.Json | Where-Object { $_.code -eq "MAN-NORTH" } | Select-Object -First 1
if ($null -eq $manNorth) {
    throw "[Step 1] Dealership MAN-NORTH not found."
}
Write-Host "Selected dealership: $($manNorth.code) (id=$($manNorth.id), tz=$($manNorth.timezone), hours=$($manNorth.openTime)-$($manNorth.closeTime))"

# Step 2: List service types
Write-Host "`n[Step 2] GET /service-types" -ForegroundColor Yellow
$servicesResp = Invoke-Api -Method "GET" -Url "$base/service-types"
Write-Host "HTTP $($servicesResp.StatusCode)"
Assert-Status -Response $servicesResp -Expected 200 -Step "Step 2"
$evDiag = $servicesResp.Json | Where-Object { $_.code -eq "EV_BATTERY_DIAG" } | Select-Object -First 1
if ($null -eq $evDiag) {
    throw "[Step 2] Service type EV_BATTERY_DIAG not found."
}
Write-Host "Selected service type: $($evDiag.code) (id=$($evDiag.id), duration=$($evDiag.durationMinutes)m, bay=$($evDiag.requiredBayType), skill=$($evDiag.requiredQualification))"

# Step 3: Check availability for tomorrow (next weekday)
$targetDate = Get-NextWeekday
Write-Host "`n[Step 3] GET /dealerships/$($manNorth.id)/availability?serviceTypeId=$($evDiag.id)&date=$targetDate" -ForegroundColor Yellow
$availResp = Invoke-Api -Method "GET" -Url "$base/dealerships/$($manNorth.id)/availability?serviceTypeId=$($evDiag.id)&date=$targetDate"
Write-Host "HTTP $($availResp.StatusCode)"
Assert-Status -Response $availResp -Expected 200 -Step "Step 3"
$slot = $availResp.Json.slots | Where-Object { $_.bookable -eq $true } | Select-Object -First 1
if ($null -eq $slot) {
    throw "[Step 3] No bookable slot available for MAN-NORTH EV_BATTERY_DIAG on $targetDate."
}
Write-Host "Selected slot: startTime=$($slot.startTime), endTime=$($slot.endTime), freeBays=$($slot.availableBayCount), freeTechs=$($slot.availableTechnicianCount)"

# Step 4: Book EV diagnostics appointment at MAN-NORTH with Idempotency-Key
$idempotencyKey1 = "demo-ev-1-$runSuffix"
$vin1 = "1HGCM82633A$runSuffix"
$payload1 = @{
    dealershipId  = $manNorth.id
    serviceTypeId = $evDiag.id
    startTime     = $slot.startTime
    customer      = @{
        fullName = "Demo Driver One"
        email    = "demo.one.$runSuffix@example.com"
        phone    = "+442079460901"
    }
    vehicle       = @{
        vin       = $vin1
        make      = "Polestar"
        model     = "2"
        modelYear = 2025
    }
} | ConvertTo-Json -Depth 4

Write-Host "`n[Step 4] POST /appointments (Idempotency-Key: $idempotencyKey1)" -ForegroundColor Yellow
$book1Resp = Invoke-Api -Method "POST" -Url "$base/appointments" -Headers @{ "Idempotency-Key" = $idempotencyKey1; "X-Request-ID" = "demo-step-4-$runSuffix" } -Body $payload1
Write-Host "HTTP $($book1Resp.StatusCode) | ETag: $($book1Resp.ETag)"
Assert-Status -Response $book1Resp -Expected 201 -Step "Step 4"
$appointmentId = $book1Resp.Json.id
$etag = $book1Resp.ETag
if ([string]::IsNullOrWhiteSpace($etag)) {
    throw "[Step 4] Missing ETag header on created appointment."
}
Write-Host "Booked appointment id=$appointmentId, status=$($book1Resp.Json.status), bay=$($book1Resp.Json.bayNumber), tech=$($book1Resp.Json.technicianName)"

# Step 5: Replay the same Idempotency-Key
Write-Host "`n[Step 5] POST /appointments replay (Idempotency-Key: $idempotencyKey1)" -ForegroundColor Yellow
$replayResp = Invoke-Api -Method "POST" -Url "$base/appointments" -Headers @{ "Idempotency-Key" = $idempotencyKey1; "X-Request-ID" = "demo-step-5-$runSuffix" } -Body $payload1
Write-Host "HTTP $($replayResp.StatusCode) | ETag: $($replayResp.ETag)"
if ($replayResp.StatusCode -ne 201 -and $replayResp.StatusCode -ne 200) {
    throw "[Step 5] Expected HTTP 201 (or 200), got HTTP $($replayResp.StatusCode). Body: $($replayResp.Body)"
}
if ($replayResp.Json.id -ne $appointmentId) {
    throw "[Step 5] Idempotent replay returned different id: expected $appointmentId, got $($replayResp.Json.id)"
}
Write-Host "Verified idempotent replay returned identical appointment id=$($replayResp.Json.id)"

# Step 6: Attempt booking a second distinct vehicle at the same slot (expect 409 Conflict)
$idempotencyKey2 = "demo-ev-2-$runSuffix"
$vin2 = "2HGFA16586H$runSuffix"
$payload2 = @{
    dealershipId  = $manNorth.id
    serviceTypeId = $evDiag.id
    startTime     = $slot.startTime
    customer      = @{
        fullName = "Demo Driver Two"
        email    = "demo.two.$runSuffix@example.com"
        phone    = "+442079460902"
    }
    vehicle       = @{
        vin       = $vin2
        make      = "Tesla"
        model     = "Model Y"
        modelYear = 2025
    }
} | ConvertTo-Json -Depth 4

Write-Host "`n[Step 6] POST /appointments second vehicle same slot (expect 409 Conflict)" -ForegroundColor Yellow
$conflictResp = Invoke-Api -Method "POST" -Url "$base/appointments" -Headers @{ "Idempotency-Key" = $idempotencyKey2; "X-Request-ID" = "demo-step-6-$runSuffix" } -Body $payload2
Write-Host "HTTP $($conflictResp.StatusCode)"
Assert-Status -Response $conflictResp -Expected 409 -Step "Step 6"
Write-Host "RFC 9457 ProblemDetail: title='$($conflictResp.Json.title)', errorCode='$($conflictResp.Json.errorCode)', detail='$($conflictResp.Json.detail)'"

# Step 7: Cancel using If-Match ETag
Write-Host "`n[Step 7] POST /appointments/$appointmentId/cancel (If-Match: $etag)" -ForegroundColor Yellow
$cancelResp = Invoke-Api -Method "POST" -Url "$base/appointments/$appointmentId/cancel" -Headers @{ "If-Match" = $etag; "X-Request-ID" = "demo-step-7-$runSuffix" }
Write-Host "HTTP $($cancelResp.StatusCode) | ETag: $($cancelResp.ETag)"
Assert-Status -Response $cancelResp -Expected 200 -Step "Step 7"
Write-Host "Cancelled appointment id=$($cancelResp.Json.id), status=$($cancelResp.Json.status), version=$($cancelResp.Json.version)"

# Step 8: Re-book the freed slot
$idempotencyKey3 = "demo-ev-3-$runSuffix"
Write-Host "`n[Step 8] POST /appointments re-book freed slot (Idempotency-Key: $idempotencyKey3)" -ForegroundColor Yellow
$rebookResp = Invoke-Api -Method "POST" -Url "$base/appointments" -Headers @{ "Idempotency-Key" = $idempotencyKey3; "X-Request-ID" = "demo-step-8-$runSuffix" } -Body $payload2
Write-Host "HTTP $($rebookResp.StatusCode) | ETag: $($rebookResp.ETag)"
Assert-Status -Response $rebookResp -Expected 201 -Step "Step 8"
Write-Host "Re-booked freed slot: appointment id=$($rebookResp.Json.id), status=$($rebookResp.Json.status), bay=$($rebookResp.Json.bayNumber), tech=$($rebookResp.Json.technicianName)"

Write-Host "`n=== All 8 demo steps completed successfully! ===" -ForegroundColor Green
