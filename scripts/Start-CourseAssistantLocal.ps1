[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$assistantCredentialDirectory = Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'CampusResourcePlatform'
$assistantCredentialPath = Join-Path $assistantCredentialDirectory 'deepseek-key.clixml'
# 优先使用当前 Windows 用户的加密凭据；其他演示环境可临时输入。
$assistantKey = if (Test-Path -LiteralPath $assistantCredentialPath -PathType Leaf) {
    Import-Clixml -LiteralPath $assistantCredentialPath
} else {
    Read-Host -AsSecureString 'DeepSeek API Key'
}
if ($assistantKey -isnot [System.Security.SecureString] -or $assistantKey.Length -eq 0) {
    throw 'DeepSeek API Key 缺失或本机凭据格式无效。'
}

# 显式绑定官方端点、模型与当前密钥，启动结束后恢复调用方环境。
$assistantEnvironment = @{
    ASSISTANT_ENDPOINT = 'https://api.deepseek.com/chat/completions'
    ASSISTANT_MODEL = 'deepseek-flash'
    ASSISTANT_API_KEY = [System.Net.NetworkCredential]::new('', $assistantKey).Password
}
$assistantPreviousEnvironment = @{}
$assistantExitCode = 1
Push-Location -LiteralPath (Join-Path (Split-Path -Parent $PSScriptRoot) 'campus-resource-platform')
try {
    foreach ($name in $assistantEnvironment.Keys) {
        $assistantPreviousEnvironment[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
        [Environment]::SetEnvironmentVariable($name, $assistantEnvironment[$name], 'Process')
    }
    & .\mvnw.cmd spring-boot:run
    $assistantExitCode = $LASTEXITCODE
} finally {
    foreach ($name in $assistantPreviousEnvironment.Keys) {
        if ($null -eq $assistantPreviousEnvironment[$name]) {
            Remove-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue
        } else {
            [Environment]::SetEnvironmentVariable($name, $assistantPreviousEnvironment[$name], 'Process')
        }
    }
    Pop-Location
}
exit $assistantExitCode
