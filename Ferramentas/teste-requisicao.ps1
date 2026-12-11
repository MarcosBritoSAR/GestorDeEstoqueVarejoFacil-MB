# Teste da requisição de mercadoria na API do Varejo Fácil (mesmo envio que o app faz).
# Como usar: clique com o botão direito no arquivo > "Executar com o PowerShell"
#   (ou no terminal do VS Code:  powershell -ExecutionPolicy Bypass -File .\teste-requisicao.ps1 )
# A senha é pedida na hora e NÃO é gravada. O resultado vai para resultado-teste-requisicao.txt
# (sem senha e sem token), na mesma pasta deste script.

$ErrorActionPreference = 'Stop'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$Base = 'https://supermercadocarnaubais.varejofacil.com/api'
$Loja = 1; $Origem = 1; $Destino = 3; $Motivo = 1   # 3 = AVARIAS ; motivo 1 = AVARIAS
$Saida = Join-Path $PSScriptRoot 'resultado-teste-requisicao.txt'
$log = New-Object System.Collections.Generic.List[string]
function Anotar($t) { Write-Host $t; $log.Add($t) }

function Chamar($metodo, $caminho, $token, $corpo) {
    $req = [System.Net.HttpWebRequest]::Create("$Base$caminho")
    $req.Method = $metodo; $req.Accept = 'application/json'
    if ($token) { $req.Headers.Add('Authorization', $token) }
    if ($corpo) {
        $bytes = [Text.Encoding]::UTF8.GetBytes($corpo)
        $req.ContentType = 'application/json; charset=utf-8'
        $s = $req.GetRequestStream(); $s.Write($bytes, 0, $bytes.Length); $s.Close()
    }
    try { $resp = $req.GetResponse() } catch [System.Net.WebException] { $resp = $_.Exception.Response; if (-not $resp) { throw } }
    $leitor = New-Object IO.StreamReader($resp.GetResponseStream(), [Text.Encoding]::UTF8)
    $texto = $leitor.ReadToEnd(); $leitor.Close()
    $r = [pscustomobject]@{ Status = [int]$resp.StatusCode; Corpo = $texto; Auth = $resp.Headers['Authorization'] }
    $resp.Close(); return $r
}

$usuario = Read-Host 'Usuário do Varejo Fácil'
$senhaSegura = Read-Host 'Senha' -AsSecureString
$senha = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($senhaSegura))
$login = Chamar 'POST' '/auth' $null (@{ username = $usuario; password = $senha } | ConvertTo-Json -Compress)
$senha = $null
if ($login.Status -ne 200) { Anotar "Login recusado: HTTP $($login.Status)"; exit 1 }
$token = $login.Auth
if (-not $token) { $j = $login.Corpo | ConvertFrom-Json; $token = @($j.accessToken, $j.acessToken, $j.token) | Where-Object { $_ } | Select-Object -First 1 }
if (-not $token) { Anotar 'Login aceito, mas sem token na resposta.'; exit 1 }
Anotar 'Login OK.'

$eu = (Chamar 'GET' '/v1/eumesmo' $token $null).Corpo | ConvertFrom-Json
$pessoa = (Chamar 'GET' "/v1/pessoa/usuarios/$($eu.id)" $token $null).Corpo | ConvertFrom-Json
Anotar "Usuário $($eu.id) $($eu.nome) | funcionarioId $($pessoa.funcionarioId)"

$ult = (Chamar 'GET' '/v1/estoque/requisicoes-mercadorias?sort=-id&start=0&count=3' $token $null)
Anotar "`n=== ÚLTIMAS REQUISIÇÕES (lista) HTTP $($ult.Status) ==="; Anotar $ult.Corpo
$ultimoId = (($ult.Corpo | ConvertFrom-Json).items | Select-Object -First 1).id
if ($ultimoId) {
    $ref = Chamar 'GET' "/v1/estoque/requisicoes-mercadorias/$ultimoId" $token $null
    Anotar "`n=== REQUISIÇÃO DE REFERÊNCIA $ultimoId HTTP $($ref.Status) ==="; Anotar $ref.Corpo
}

$produto = Read-Host "`nCódigo do produto para o teste (1 unidade de GERAL para AVARIAS)"
function Saldos() {
    $r = Chamar 'GET' "/v1/estoque/saldos?q=produtoId==$produto;lojaId==$Loja&start=0&count=50" $token $null
    $itens = ($r.Corpo | ConvertFrom-Json).items
    return ($itens | Where-Object { $_.localId -in @($Origem, $Destino) } | ForEach-Object { "local $($_.localId): $($_.saldo)" }) -join ' | '
}
function TotalRequisicoes() { return ((Chamar 'GET' '/v1/estoque/requisicoes-mercadorias?start=0&count=1' $token $null).Corpo | ConvertFrom-Json).total }
$hoje = (Get-Date -Format 'yyyy-MM-dd')
$base = [ordered]@{
    dataTransferencia = $hoje; tipo = 'TRANSFERENCIA'; modelo = 'DIRETA'
    lojaId = $Loja; localOrigemId = $Origem; localDestinoId = $Destino
    solicitanteId = [long]$pessoa.funcionarioId; motivoRequisicaoId = $Motivo
    observacaoGeral = 'TESTE app Gestao de Estoque - pode estornar'
    itens = @(@{ produtoId = [long]$produto; quantidadeTransferida = 1.0 })
}
# Variações, uma de cada vez, só se a anterior der HTTP 500 (erro do servidor = nada gravado).
$variacoes = @(
    @{ nome = 'A: com status RECEBIDA (como todas as DIRETA do histórico)'; extra = @{ status = 'RECEBIDA' } },
    @{ nome = 'B: status RECEBIDA + datas de registro e recebimento'; extra = @{ status = 'RECEBIDA'; dataRegistro = $hoje; dataRecebimento = $hoje } },
    @{ nome = 'C: status PENDENTE'; extra = @{ status = 'PENDENTE' } }
)
Anotar "`nSaldos ANTES: $(Saldos)"
$totalAntes = TotalRequisicoes
Anotar "Total de requisições antes: $totalAntes"
if ((Read-Host 'Testar as variações A, B e C (para na primeira que gravar)? (S/N)') -notmatch '^[sS]') { Anotar 'Cancelado.'; $log | Set-Content $Saida -Encoding UTF8; exit 0 }
foreach ($v in $variacoes) {
    $corpo = [ordered]@{}; $base.GetEnumerator() | ForEach-Object { $corpo[$_.Key] = $_.Value }
    $v.extra.GetEnumerator() | ForEach-Object { $corpo[$_.Key] = $_.Value }
    $json = $corpo | ConvertTo-Json -Depth 5 -Compress
    Anotar "`n=== VARIAÇÃO $($v.nome) ==="; Anotar "ENVIADO: $json"
    $res = Chamar 'POST' '/v1/estoque/requisicoes-mercadorias' $token $json
    Anotar "RESPOSTA HTTP $($res.Status): $($res.Corpo)"
    $totalDepois = TotalRequisicoes
    Anotar "Total de requisições agora: $totalDepois"
    if ($res.Status -ne 500 -or $totalDepois -ne $totalAntes) {
        Start-Sleep -Seconds 2
        $ult = ((Chamar 'GET' '/v1/estoque/requisicoes-mercadorias?sort=-id&start=0&count=1' $token $null).Corpo | ConvertFrom-Json).items | Select-Object -First 1
        Anotar "Requisição mais recente: $($ult | ConvertTo-Json -Depth 5 -Compress)"
        Anotar "Saldos DEPOIS: $(Saldos)"
        break
    }
}
$log | Set-Content $Saida -Encoding UTF8
Write-Host "`nResultado salvo em $Saida"
Read-Host 'Enter para fechar'
