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

## 10. Módulo 4: Recebimento e conferência de notas fiscais (versão 1.1.0, 12/12/2026)

### 10.1 O que a API do Varejo Fácil oferece (testado na loja, só leituras GET)
- `GET /v1/compra/notas-fiscais` (no Swagger): lista as notas de compra **já com os itens**. Filtros FIQL que funcionam:
    - `numeroNota==*804826*` (contém), `chaveDaNfe==<44 dígitos>`, `documentoDaPessoa==<CNPJ>`, `fornecedorId==24`;
    - `descricaoDaPessoa==*atacad*` (contém, sem diferenciar maiúsculas). **Curinga no meio não funciona** (`*ATACADAO*S.A*` volta 0): uma condição por palavra (`descricaoDaPessoa==*distribuidora*;descricaoDaPessoa==*medeiros*`) funciona;
    - `dataEmissao=ge=2026-11-12`, `situacao==INCONSISTENTE`, `situacao=in=(...)`, `tipoDeOperacao==ENTRADA`;
    - `sort=-dataEmissao` funciona; `sort=-id` dá 422. Cerca de 12 KB por nota: o app pede 20 por página.
- `GET /v1/compra/notas-fiscais/{id}`: a mesma nota, com itens.
- Cabeçalho: `numeroNota`, `serie`, `chaveDaNfe`, `descricaoDaPessoa` (fornecedor), `documentoDaPessoa` (CNPJ), `fornecedorId`, `dataEmissao`, `dataOperacao` (entrada), `situacao`, `valorDoDocumento`.
- Itens: `sequencial`, `produtoId`, `produtoDescricao`, `unidadeDeMedida`, `quantidade` (embalagens), `quantidadeDeItensNaUnidade` (itens por embalagem), `valorDaEmbalagem`, `ncm`. **Não há EAN no item**: o app busca os códigos dos produtos em lote com `GET /v1/produto/codigos-auxiliares?q=produtoId=in=(...)`. Código interno = código do produto (ID), como a loja já usa.
- **Itens não cadastrados** (nota INCONSISTENTE): vêm **sem `produtoId`, sem descrição, sem EAN e sem unidade** (só sequencial, quantidade, valor e NCM). Ex.: nota 69189526 (JANIO…) tem 8 de 17 itens assim.
    - A descrição/EAN do XML só existe nas telas antigas do VF (`/notaFiscalCompra/inconformidades/valida`), que exigem a sessão do navegador (`/j_spring_security_check`), não o token da API. Não usei.
    - Solução: na conferência, **Importar XML da NF-e** (arquivo do celular). O app lê `det/prod` (`cProd`, `cEAN`, `xProd`, `uCom`, `qCom`, `cEANTrib`…), confere a chave de acesso e completa descrição, EAN e referência do fornecedor pelo número do item (`nItem` = `sequencial`). Sem XML, o item aparece como "Item N não cadastrado • NCM …" e é conferido tocando nele.
- **Movimentação de estoque**: as situações vistas foram PENDENTE_ENTREGA (36 nas últimas semanas), INCONSISTENTE (10), EFETIVADA (53), CANCELADA. Notas ainda não lançadas não têm `dataOperacao`; o estoque só entra quando a nota é efetivada no VF (`atualizaEstoque=true`). Ou seja: se a nota já está EFETIVADA, o ERP **já** deu entrada; o app avisa isso na tela da nota.
- Existem `/v1/compra/conferencias` e `/v1/compra/controle-portarias` (conferência/portaria do próprio VF), mas são de escrita (POST) e ligadas ao fluxo fiscal. **Não foram usadas**: o pedido é que a conferência fique separada do lançamento. O app não faz nenhum POST/PUT/DELETE no VF neste módulo.

### 10.2 Arquitetura
```
App (Recebimento) ──GET──> Varejo Fácil: notas, itens, códigos de barras
      │  banco local recebimento_local.db (fotografia + quantidades pendentes)
      └──http──> Servidor central /api/conferencias (SQLite, mesma base do inventário)
```
- App: `recebimento/` (modelos, `RegrasRecebimento` puras e testadas, `NotaRepository` só GET, `RecebimentoLocal`, `RecebimentoRepository` com envio em segundo plano, `RelatorioPdf`) e `ui/recebimento/` (lista/histórico, nota, conferência, resumo, relatório).
- Servidor: `src/conferencia.mjs` + migração v2 em `src/db.mjs`.

### 10.3 Banco do servidor (migração v2, automática)
- `conferencias`: uma por nota do VF (`nota_id` UNIQUE), status ABERTA/FINALIZADA, `versao`, trava (usuário, celular, validade), quem iniciou/finalizou, reaberturas.
- `conferencia_itens`: itens com previsto em unidades (embalagens × itens por embalagem), EANs, dados do XML e **total conferido** (atualizado na mesma transação do evento). Itens "fora da nota" têm sequencial ≥ 1000.
- `conferencia_eventos`: cada quantidade confirmada, `uuid` **UNIQUE** (reenvio não soma de novo), tipo SOMA ou DEFINIR (correção do total), quem, celular, horário. **Imutável** (trigger impede UPDATE/DELETE).
- `conferencia_eventos_recusados`: quantidades que chegaram com a conferência já finalizada (guardadas, não somadas).
- `conferencia_finalizacoes`: fotografia **imutável** de cada finalização (resumo + itens), base do relatório e do histórico.
- `conferencia_log`: início, continuação, transferência de trava, itens atualizados, XML importado, finalização, reabertura.

### 10.4 Sincronização e concorrência
- Toda quantidade é gravada **primeiro no celular** (SQLite, synchronous FULL) com um uuid, e enviada em lotes de 100 a cada 5 s enquanto houver pendências (e ao abrir o app). A tela mostra "guardada no celular" / "tudo salvo no servidor". O progresso sobrevive a fechar o app e à falta de rede; a tela abre com a última fotografia + o que ainda não foi enviado.
- **Trava por nota**: quem inicia trava a nota (20 min, renovada a cada envio e a cada 2 min com a tela aberta; `TRAVA_CONFERENCIA_MINUTOS` no `.env`). Outra pessoa (ou a mesma em outro celular) recebe "Nota em conferência por …" e só entra se tocar em **Assumir** (fica no log). Se o celular de quem perdeu a trava estava sem rede, as quantidades dele **ainda são aceitas** (são contagens reais; ficam no log como "fora da trava"), então nada se perde.
- Finalizar exige: nada pendente no celular, ser o dono da trava, a mesma `versao` que o usuário revisou (se chegou leitura nova, pede nova revisão) e, havendo divergência, `confirmarDivergencias=true` depois do aviso. Finalizada, não aceita mais quantidades. **Reabrir** só de forma explícita, com motivo, por administrador ou por quem finalizou; a finalização anterior continua no histórico.
- A lista de notas consulta `/api/conferencias/situacao` e esconde as já conferidas (opção para mostrar).

### 10.5 Regras da tela
- Quantidade sempre confirmada pelo usuário (botão CONFIRMAR QUANTIDADE). Atalhos "Restante" e "+1 emb." só preenchem o campo.
- Status: verde CONFERE, laranja PENDENTE (nada ou parte), vermelho EXCESSO/FORA DA NOTA. Na finalização e no relatório, pendente vira FALTA (vermelho).
- Leitura: EAN com ou sem zero à esquerda, DUN-14 da caixa cadastrado no produto, código do produto, EAN/referência do XML. Código que não está na nota: o app identifica no VF e oferece "Registrar fora da nota".
- Responsável: o usuário do VF (via servidor, que confere o token em `/v1/eumesmo`). O relatório lista também todos que participaram.
- PDF (`PdfDocument`, A4): cabeçalho CDB SUPERMERCADO, dados da nota, faixa CONFERE/COM DIVERGÊNCIA, quadro de resumo (itens, conferem, pendentes, excesso, faltante, excedente, valores estimados), tabela colorida com divergências primeiro, observação e assinaturas. Compartilhado por FileProvider.

### 10.6 Testes e resultados (12/12/2026)
- Servidor `npm test`: **17 testes passando** (12 antigos + 5 novos): regras de status/resumo; fluxo completo (trava, soma 200+150+50, reenvio duplicado, correção, validações, fora da nota, XML com chave errada recusado, divergência, versão, finalização imutável, evento tardio recusado, reabertura com permissão, 2ª finalização, histórico, log); trava (assumir, expiração, eventos de quem perdeu a trava, itens atualizados sem perder o conferido); concorrência (10 celulares × 20 eventos enviados 2 vezes em paralelo = 200 exatos); migração de um banco 1.0.
- Migração testada numa **cópia** de um backup real do banco (`dados/backups/...`): v1 → v2 sem perder as contagens.
- App: `gradlew testReleaseUnitTest assembleRelease` compilou; **11 testes de unidade passando** (4 antigos + 7 do recebimento: busca FIQL, previsto em unidades, item não cadastrado, status/resumo, código lido → item, leitura do XML, formatação).
- **Leitura real** (12/12/2026, só GET) + servidor local de teste: NF 2670494 (TT DISTRIBUIDOR, PENDENTE_ENTREGA, 28 itens, todos com EAN) e NF 69189526 (JANIO…, INCONSISTENTE, 17 itens, 8 não cadastrados): leitura em < 1 s, conferência iniciada, 28/17 quantidades gravadas, divergência detectada (falta 1 / excesso 1) e finalização confirmada.

### 10.7 Pendências
- Testar no celular (não deu para testar aqui sem um aparelho logado): telas, câmera lendo o DANFE, importação de XML pelo seletor de arquivos e o PDF compartilhado no WhatsApp.
- Atualizar o servidor da loja (copiar `servidor/src` e reiniciar). Sem isso o app mostra "Servidor central indisponível" no recebimento.
- Itens não cadastrados dependem do XML para descrição/EAN. Se quiser, dá para estudar ler isso das telas antigas do VF (exige a sessão do navegador, não o token da API).
- O DUN-14 (código da caixa) só é reconhecido se estiver cadastrado no produto; a quantidade é sempre informada em unidades (o atalho "+1 emb." soma uma embalagem da nota).
