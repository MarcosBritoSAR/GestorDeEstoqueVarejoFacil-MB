# Gestão de Estoque – Varejo Fácil

App Android com quatro módulos (Ajuste manual, Avarias/Almoxarifado/Trocas, Inventário e **Recebimento de Mercadorias**) e um servidor central (inventário com vários celulares e conferência de notas fiscais).

- `android/`: código do app. O APK mais novo está em `entrega/GestaoEstoque-1.1.0.apk` (versão 1.1.0, versionCode 7).
- `servidor/`: servidor central do inventário e do recebimento (Node.js).
- `docs/PLANEJAMENTO.md`: análise, arquitetura, limitações e decisões.
- `docs/LAYOUT-COLETOR.md`: arquivo do coletor, com as evidências e o teste de importação.

## 1. Servidor do inventário (computador da loja)

1. Instale o **Node.js 22.13 ou mais novo** (nodejs.org, versão LTS).
2. Copie a pasta `servidor` para o computador e dê dois cliques em `iniciar-servidor.bat`. Na primeira vez ele cria o `.env`.
3. No `.env`, em `ADMIN_VAREJO_USUARIO_IDS`, coloque os IDs de usuário do Varejo Fácil dos administradores, separados por vírgula (`4` = Brito). O ID aparece no app, em Configurações.
4. Libere a **porta 3010** no Firewall do Windows (rede privada). Abra `http://localhost:3010` no computador: a página mostra o endereço para configurar nos celulares.
5. Os dados ficam em `servidor/dados` (banco, backups, diário e arquivos gerados). Não apague essa pasta.

**Recuperação:** `node src/restaurar.mjs dados/backups/<arquivo>.db` (com o servidor parado) ou `node src/reconstruir-do-diario.mjs <id do inventário>`.

## 2. App

1. Instale o APK nos celulares (permita "instalar apps desconhecidos").
2. Entre com o usuário do Varejo Fácil.
3. Em Configurações, informe o endereço do servidor (ex.: `192.168.0.10`) e o nome do celular, e toque em "Salvar e testar conexão".

## 3. Primeiros testes acompanhados (gravam no Varejo Fácil)

- **Ajuste**: entrada de 1 unidade num produto e depois a saída de 1. Confira no VF.
- **Requisição**: 1 item para AVARIAS. Confira o número mostrado no VF.
- **Inventário**:
    1. O administrador cria um inventário.
    2. Dois celulares participam e contam o mesmo produto (ex.: 10 e 5). O painel deve mostrar 15.
    3. Encerre e gere o arquivo.
    4. Faça o teste de importação de `docs/LAYOUT-COLETOR.md` num inventário de teste do VF.

## 4. Recebimento de Mercadorias (novo na 1.1.0)

**Antes de usar:** atualize o servidor (copie a pasta `servidor/src` nova para o computador da loja e reinicie o `iniciar-servidor.bat`). O banco é atualizado sozinho na primeira abertura (nada do inventário é perdido). A página `http://localhost:3010` passa a mostrar as conferências em andamento.

Fluxo no celular (Início > **Recebimento de Mercadorias**):
1. **Notas fiscais**: lista as notas de entrada dos últimos 30 dias. Busque pelo número, pelo nome do fornecedor, pelo CNPJ ou toque em **Ler DANFE** e leia o código de barras da chave de acesso. Notas já conferidas ficam escondidas (marque "Mostrar notas já conferidas" para vê-las).
2. Toque na nota: aparecem fornecedor, CNPJ, emissão, entrada, situação no VF e os itens. Toque em **INICIAR CONFERÊNCIA**.
3. **Conferência**: abas Pendentes / Conferidos / Todos. Leia o código de barras (câmera ou leitor físico), digite o código ou toque no item. A janela mostra **previsto, já conferido e restante**; digite a quantidade e toque em **CONFIRMAR QUANTIDADE** (nada é confirmado sozinho). Cores: verde = confere, laranja = pendente, vermelho = falta/excesso. "Corrigir o total" substitui o valor quando alguém errou.
4. Itens **não cadastrados** no VF chegam da API sem descrição nem EAN: use o menu ⋮ > **Importar XML da NF-e** (arquivo do e-mail/WhatsApp/portal) para ver a descrição e o EAN do fornecedor. Produto lido que não está na nota pode ser registrado como **fora da nota** (excesso).
5. **RESUMO E FINALIZAR**: envia tudo ao servidor, mostra faltante/excedente e pede confirmação explícita se houver divergência. Depois de finalizada, a conferência não muda (só **Reabrir**, com motivo, por um administrador ou por quem finalizou).
6. **COMPARTILHAR RELATÓRIO (PDF)**: gera o PDF (CDB SUPERMERCADO, dados da nota, resumo, tabela colorida, assinaturas) e abre o compartilhamento (WhatsApp, e-mail, Drive).
7. Aba **Histórico**: pesquisa por nota/fornecedor, filtra em andamento/finalizadas, mostra itens e divergências e gera o PDF de novo.

Importante: a conferência **não lança a nota e não movimenta estoque no Varejo Fácil** (o app só faz leituras GET nas notas). O lançamento continua sendo feito no VF, como hoje.

**Teste sugerido (com o Brito):**
1. Escolha uma nota "Aguardando entrega" pequena. Inicie a conferência no celular A.
2. No celular B, abra a mesma nota: deve aparecer "Nota em conferência por …" (não deixa conferir em dobro). Não assuma.
3. No celular A, leia 2 itens, confirme a quantidade certa em um e 1 a menos no outro. Desligue o Wi-Fi, confirme outro item (a faixa fica amarela "guardada no celular"), feche o app, abra de novo e religue o Wi-Fi: a faixa volta a verde.
4. Toque em RESUMO E FINALIZAR: deve avisar a divergência (falta 1 e itens pendentes). Finalize, gere e compartilhe o PDF.
5. Na lista de notas, a nota sumiu (só aparece marcando "Mostrar notas já conferidas"); no Histórico ela aparece em vermelho.

## 5. Desenvolvimento e compilação

- Servidor: `cd servidor && npm test` (17 testes, 5 deles do recebimento).
- App no **Android Studio**:
    1. File > Open > pasta `android`. Espere o Gradle sincronizar (o Android Studio cria o `local.properties` sozinho).
    2. Se a sincronização falhar com um número de versão do Java (ex.: "25.0.4.1"): Settings > Build, Execution, Deployment > Build Tools > Gradle > **Gradle JDK = jbr-21** (ou JDK 17). O Gradle 8.11 do projeto não roda no Java 25.
    3. **Build > Build App Bundle(s) / APK(s) > Build APK(s)** gera o APK de depuração (`app/build/outputs/apk/debug/`).
    4. Para o mesmo APK que vai para os celulares (release, já assinado com a chave de depuração): no Terminal do Android Studio, `gradlew assembleRelease` → `android/app/build/outputs/apk/release/app-release.apk`. Ou Build > Select Build Variant > **release** e depois Build APK(s).
- Linha de comando: `cd android && gradlew assembleRelease`; testes de unidade: `gradlew testReleaseUnitTest` (11 testes).

## 6. Servidor num Mac (opcional)

O servidor roda igual no macOS (é só Node.js).

1. Instale o Node.js LTS (nodejs.org) no Mac e copie a pasta `servidor`.
2. No Terminal, uma vez: `chmod +x iniciar-servidor.command`. Depois é só dar dois cliques nele.
3. Na primeira vez, o macOS pergunta se o "node" pode aceitar conexões de entrada: clique em **Permitir**.
4. Deixe o Mac na tomada. O script impede que ele durma enquanto estiver aberto, mas com a tampa fechada ele dorme (a não ser que esteja com monitor externo).
5. O endereço do Mac aparece em `http://localhost:3010` no próprio Mac. Use esse endereço no app.
