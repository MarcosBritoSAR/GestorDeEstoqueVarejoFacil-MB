# Arquivo do coletor: layout e evidências

## De onde vieram os layouts (nada foi inventado)

Os layouts foram lidos em 10/12/2026 na configuração de coletores da conta da loja no Varejo Fácil:
**Estoque > Configuração de coletor**, endereço `/configuracaoColetor/edita/{código}`, grade **Importação**.
A lista de coletores também aparece na API em `GET /v1/estoque/coletores`
(1 Cypher T1, 2 Cypher T2, 3 Compex PT-20, 4 Padrão Programado).

| Código VF | Coletor | Separador | Colunas (importação) | Nome sugerido pelo VF |
|---|---|---|---|---|
| 1 | COLETOR CYPHER TIPO 01 | `;` | EAN (14, completa com `0` à esquerda) ; QUANTIDADE (4 decimais, ponto) | InvCypherT1 |
| 2 | COLETOR CYPHER TIPO 02 | `;` | igual ao Tipo 01 | InvCypherT2 |
| 3 | COLETOR COMPEX PT-20 | `\|` | `C` (avulso) \| EAN (14, zeros à esq.) \| QUANTIDADE (3 decimais, ponto) | Coletor |
| 4 | PADRÃO - PROGRAMADO | `;` | EAN (14, zeros à esq.) ; QUANTIDADE (0 decimais) ; (avulso vazio) | Produto |

## Escolha: COLETOR CYPHER TIPO 01

- É o layout mais simples (2 colunas) e aceita **quantidade fracionada** (4 casas), necessária para produtos pesados (kg).
- O Padrão Programado não aceita decimais. O Compex aceita só 3 casas e exige a coluna fixa `C`.
- Os quatro estão implementados no servidor. O administrador escolhe o formato na hora de gerar o arquivo.
- Na importação do Varejo Fácil, use **o mesmo coletor** e o tipo de importação **SUBSTITUIR**.

Exemplo (Cypher T1, linhas terminadas em CRLF, texto ASCII):

```
07891000100103;2.0000
07894900011517;1.5000
```

O arquivo [exemplos/teste-importacao-CypherT1.txt](exemplos/teste-importacao-CypherT1.txt) é este exemplo, pronto para o teste abaixo.

## Regras de geração (servidor, `servidor/src/coletor.mjs`)

- Cada produto aparece **uma única vez**, com o **total somado** de todas as contagens do inventário.
- O EAN exportado é o código de barras **de unidade (fator 1)** do produto. Uma contagem feita pelo código da caixa é convertida no servidor: quantidade × fator.
- Um produto sem EAN numérico de unidade, com EAN acima de 14 dígitos ou com mais casas decimais que o layout permite **não vai para o arquivo**. Ele é listado como "não exportado", com o motivo, para ser digitado no Varejo Fácil. O sistema nunca arredonda em silêncio.
- Depois de gravar, o servidor **lê o arquivo de volta** e confere linha a linha com os totais. Também grava um `_conferencia.csv` ao lado e o SHA-256, que o celular confere ao baixar.
- Nome do arquivo: `<NomeBaseDoVF>_INV<id>_<nome>_<aaaammdd-hhmmss>.txt`.

## O que ainda falta confirmar (1 teste de 2 minutos)

A configuração do VF diz "4 decimais, sinal PONTO", mas não diz se o ponto vem **escrito** no arquivo (`2.0000`)
ou se é implícito (`20000`). A interpretação usada é a explícita, que é a mais comum nesses layouts.
O teste no Varejo Fácil não foi feito por mim de forma automática, porque exige enviar um arquivo pela tela de importação.

**Teste sugerido**, num inventário de teste (ex.: o 1189 "TESTE"):
1. Troque os dois EANs do arquivo de exemplo por dois produtos reais do local do inventário.
2. No Varejo Fácil, abra o inventário de teste e use Importar coletor, com o coletor **COLETOR CYPHER TIPO 01** e o tipo **SUBSTITUIR**.
3. Confira a quantidade dos dois produtos:
   - 2 e 1,5: o layout está confirmado.
   - 20000 e 15000: avise para trocar para decimal implícito (mudança de uma linha no servidor).

## Alternativa: importação direta pela API (documentada, não implementada)

A API do VF tem endpoints de inventário: `/v1/estoque/inventarios`, `POST /inventarios/{id}/itens` (campo `digitacao`), `itens/lote` e `uploadImportacao`.
Com eles daria para lançar as contagens direto no inventário do VF, sem arquivo.
**Não implementei** porque:
- o pedido foi gerar o arquivo para importação;
- gravar direto no inventário do VF é um passo sem volta, que exige um teste acompanhado.

Fica como evolução: um botão "Enviar ao Varejo Fácil" que usaria `itens/lote` com os mesmos totais do arquivo.
