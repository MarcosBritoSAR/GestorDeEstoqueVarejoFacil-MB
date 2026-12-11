# Gestão de Estoque – Varejo Fácil: análise, planejamento e decisões

Documento técnico do app. Escrito em 10/12/2026, durante o desenvolvimento.
As decisões foram tomadas sem consulta, conforme combinado; cada uma está registrada aqui.

## 1. Análise

- **App de referência** (`app-android-consulta-produtos`, só leitura): Kotlin + Jetpack Compose, OkHttp e kotlinx.serialization.
  - Login no `/auth` do VF, com renovação do token.
  - Sessão guardada criptografada.
  - Leitor de código de barras com CameraX + ML Kit, que funciona sem internet.
- **Aproveitado**: o cliente da API (login/refresh) e os padrões de tema, leitor e login, adaptados ao novo pacote `br.com.cdb.gestaoestoque`.
- **Escrito do zero**: os três módulos, a fila offline, o servidor central e a geração do arquivo.
- **Swagger** (`docs/varejofacil-swagger.yaml` do app de referência) mais as chamadas feitas pelo próprio sistema web do VF.
  Todos os endpoints abaixo foram conferidos na conta da loja, só com leituras. Nenhum lançamento de estoque foi feito nos testes.

## 2. Endpoints usados por módulo

| Módulo | Endpoint | Observação |
|---|---|---|
| Login | `POST /auth`, refresh | igual ao app de referência |
| Usuário | `GET /v1/eumesmo` | fora do Swagger, mas é a chamada que o VF web usa: id, nome, permissões |
| Usuário | `GET /v1/pessoa/usuarios/{id}` | traz o `funcionarioId` (emissor/solicitante) automaticamente |
| Produto | `GET /v1/produto/codigos-auxiliares`, `/produtos/{id}`, `/produtos/{id}/codigos-auxiliares`, `/produtos/consulta/{ean}` | código de barras, código interno e fator da embalagem |
| Estoque | `GET /v1/estoque/saldos` | saldo atual por local |
| Ajuste | `GET /v1/estoque/locais`, `GET /v1/estoque/tipos-ajuste`, `GET/POST /v1/estoque/ajustes` | tipo 1 = POSITIVO (entrada), 2 = NEGATIVO (saída) |
| Requisição | `GET /v1/estoque/motivos-requisicao` | fora do Swagger, usado pela tela do VF |
| Requisição | `GET/POST /v1/estoque/requisicoes-mercadorias` | DIRETA, TRANSFERENCIA, origem 1 GERAL |
| Inventário | servidor próprio (seção 5) | o VF não tem contagem multiusuário acumulativa |

## 3. Limitações da API e alternativas

1. **Requisição sem `idExterno`.** A API não oferece um identificador nosso para a requisição, então uma falha de rede poderia levar a gravar duas vezes. Solução:
   - cada requisição leva na observação um marcador único `[APP-REQ XXXXXXXX]`;
   - o app anota o último número de requisição antes de enviar;
   - numa nova tentativa, ou depois de uma falha sem resposta, ele procura uma requisição com o marcador (ou com o mesmo conteúdo) antes de reenviar.
2. **O Swagger marca `id` como obrigatório em RequisicaoMercadoria.** O app não envia `id`, porque ele é gerado pelo VF. **A primeira requisição real deve ser feita acompanhada** (seção 8).
3. **Motivos de requisição** não estão no Swagger. O app usa o endpoint que o VF web usa. Se ele falhar, o app usa uma lista padrão e grava o motivo no texto da observação, sem `motivoRequisicaoId`.
4. **Permissões**: o app não tem permissões próprias para ajuste e requisição. Quem recusa é o VF (HTTP 403), e o app mostra a mensagem. Para o inventário, o "administrador" é uma lista de IDs de usuário do VF no servidor (seção 5.4), como foi pedido.
5. **Inventário com vários celulares**: o VF faz "nova contagem substitui" (campo `digitacao`), e o pedido exige soma. Por isso existe o servidor central.
6. **Importação direta no inventário do VF**: existe na API, mas não foi implementada (veja `LAYOUT-COLETOR.md`).

## 4. Arquitetura

```
Celulares (app Android) ──https──> Varejo Fácil (produtos, saldos, ajustes, requisições)
        │
        └──http (Wi-Fi da loja)──> Servidor do inventário (PC da loja, Node.js + SQLite)
                                        └─ confere a identidade no VF (GET /v1/eumesmo)
```

- **App**: Kotlin, Compose, Material 3, minSdk 26.
  - `data/`: VF e os repositórios de ajuste, requisição e conta.
  - `inventario/`: fila local, cliente do servidor e coletor.
  - `ui/`: as telas.
- **Servidor**: Node.js 22.13 ou mais novo, **sem dependências npm**; usa o `node:sqlite` embutido.

## 5. Inventário

### 5.1 Banco (servidor, `dados/estoque.db`, SQLite WAL, synchronous=FULL)
- `inventarios`: só um ABERTO por vez, garantido por índice único.
- `contagens`: cada leitura, com `uuid` UNIQUE, tipo CONTAGEM ou ESTORNO, usuário, celular, fator e horários. **Nunca é apagada nem alterada.**
- `totais`: soma por produto, atualizada na mesma transação da contagem.
- `participantes`, `contagens_recusadas`, `exportacoes`, `sessoes` (token só em hash) e `auditoria`.

### 5.2 Soma e idempotência
- Cada contagem nasce no celular com um UUID. O servidor grava `INSERT … uuid UNIQUE` e soma no total **na mesma transação**.
- Um reenvio do mesmo UUID volta como "duplicada" e **não soma de novo**. Exemplo: 10 + 5 + 20 = 35, em qualquer ordem e com qualquer número de reenvios.
- A quantidade final é calculada no servidor: quantidade lida × fator da embalagem.
- "Desfazer" uma contagem já enviada cria um **ESTORNO** (negativo, uma única vez). O histórico fica completo.

### 5.3 Fila offline no celular
- SQLite local (WAL, FULL). A contagem é gravada **antes** de qualquer envio.
- Estados: A identificar, Pendente, Enviada, Erro, Recusada.
- Lida sem internet: se o produto já foi lido antes, sai do cache; se não, vai para "A identificar" e é identificado quando a conexão volta.
- Envio automático em lotes de 50, a cada 5 s enquanto houver pendências, e ao abrir o app (recupera depois de um travamento).

### 5.4 Administradores e segurança
- O celular manda ao servidor o token do VF do usuário logado. O servidor pergunta ao VF quem é (`/v1/eumesmo`) e só então cria a sessão.
- Administradores: `ADMIN_VAREJO_USUARIO_IDS` no `.env` do servidor (ex.: `4` = Brito). **Falta informar o ID do segundo administrador.**
- Não há senha no código. Só administradores criam, encerram, cancelam e geram arquivos.

### 5.5 Encerramento
1. O celular do administrador envia a própria fila.
2. O servidor confere os celulares que informaram pendências. Se houver, mostra quem e quantas, e pede confirmação para encerrar mesmo assim.
3. Os totais são reconciliados com o histórico.
4. O status vira ENCERRADO. Contagens que chegarem depois são **recusadas e guardadas**, sem somar.
5. Nada é apagado. Cancelar exige motivo e também mantém os dados.

### 5.6 Backup e recuperação (servidor)
- Backup automático (`VACUUM INTO`) a cada 10 min com atividade, e também na abertura, no encerramento, no cancelamento, na geração de arquivo e ao desligar. São mantidas 200 cópias.
- **Diário** JSONL com fsync: uma segunda cópia independente de cada contagem. `node src/reconstruir-do-diario.mjs <id>` recalcula os totais a partir dele.
- `node src/restaurar.mjs <backup.db>` restaura uma cópia, guardando o banco atual antes.

## 6. Ajuste manual: fluxo
1. Ler o código (câmera, leitor físico ou digitação).
2. Ver descrição, códigos e estoque atual.
3. Informar quantidade e escolher entrada ou saída. O app mostra o estoque estimado.
4. **Confere o saldo de novo** e mostra a confirmação (avisa se o saldo mudou).
5. POST com `idExterno` único (`APPAJ-…`), conferido antes e depois. Uma nova tentativa não duplica.
6. Mostra o número do ajuste e o estoque atualizado.

## 7. Requisição (Avarias, Almoxarifado, Trocas)
- Loja da configuração, DIRETA, TRANSFERENCIA, origem 1 GERAL.
- Destino e motivo vêm do VF. A observação é livre.
- Vários itens: adicionar, alterar quantidade (toque no item) e remover. Mesmo produto lido duas vezes soma.
- Resumo antes do envio. O resultado mostra o número da requisição.

## 8. Testes
- Servidor: **12 testes automáticos passando** (`npm test`). Cobrem:
  - fluxo completo;
  - 20 celulares × 150 contagens com reenvios duplicados;
  - queda de conexão no meio do lote;
  - reinício do servidor e reconstrução pelo diário;
  - sessões e administrador;
  - layouts de arquivo, com leitura de volta.
- App: compila (APK debug e release). Os 4 testes de unidade passam (quantidade com vírgula, variações de EAN, EAN de unidade com fator e endereço do servidor).
- **Ainda não testado em produção** (de propósito, porque grava estoque de verdade):
  - Ajuste: faça um ajuste de 1 unidade em um produto de teste e depois o ajuste inverso. Confira em Estoque > Ajuste.
  - Requisição: crie uma requisição de 1 item para AVARIAS e confira no VF (número, status, motivo, observação). Se o VF recusar por causa do `id`, me avise.
  - Arquivo: teste de importação descrito em `LAYOUT-COLETOR.md`.

## 9. Decisões tomadas sem consulta
- Servidor em Node.js sem dependências, rodando num PC da loja na rede Wi-Fi. É simples de instalar e não depende de nuvem.
- Celulares consultam o servidor periodicamente (painel a cada 3 s), em vez de conexão permanente. É mais robusto em Wi-Fi instável.
- Layout padrão Cypher Tipo 01 (aceita kg fracionado).
- Contagem pelo código da caixa: o operador informa quantas **embalagens** e o servidor converte em unidades.
- Local do ajuste padrão: 1 GERAL, alterável em Configurações.
- O APK release é assinado com a chave de depuração, para instalar direto nos celulares. Para publicar na Play Store seria preciso uma chave própria.
