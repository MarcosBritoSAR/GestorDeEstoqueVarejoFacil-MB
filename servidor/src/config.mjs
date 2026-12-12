// Configuração do servidor central. Lida do arquivo ".env" (ao lado da pasta src)
// e de variáveis de ambiente. Nenhuma senha fica no código-fonte.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const RAIZ = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

function lerEnv(arquivo) {
  const valores = {};
  if (!fs.existsSync(arquivo)) return valores;
  for (const linha of fs.readFileSync(arquivo, 'utf8').split(/\r?\n/)) {
    const limpa = linha.trim();
    if (!limpa || limpa.startsWith('#')) continue;
    const i = limpa.indexOf('=');
    if (i < 0) continue;
    const chave = limpa.slice(0, i).trim();
    let valor = limpa.slice(i + 1).trim();
    if ((valor.startsWith('"') && valor.endsWith('"')) || (valor.startsWith("'") && valor.endsWith("'"))) {
      valor = valor.slice(1, -1);
    }
    valores[chave] = valor;
  }
  return valores;
}

export function carregarConfig(sobrescrever = {}) {
  const env = { ...lerEnv(path.join(RAIZ, '.env')), ...process.env, ...sobrescrever };
  const numero = (v, padrao) => (v === undefined || v === '' ? padrao : Number(v));
  const pastaDados = path.resolve(RAIZ, env.PASTA_DADOS || 'dados');
  const lista = (v) => String(v || '').split(',').map((s) => s.trim()).filter(Boolean);
  return {
    raiz: RAIZ,
    porta: numero(env.PORTA, 3010),
    host: env.HOST || '0.0.0.0',
    // Endereço da API do Varejo Fácil usado para CONFERIR a identidade de quem entra.
    // O servidor nunca aceita um endereço vindo do celular.
    varejoApiUrl: String(env.VAREJO_API_URL || 'https://supermercadocarnaubais.varejofacil.com/api').replace(/\/+$/, ''),
    lojaId: numero(env.LOJA_ID, 1),
    // IDs de USUÁRIO do Varejo Fácil que administram o inventário (lista estática).
    adminIds: lista(env.ADMIN_VAREJO_USUARIO_IDS).map(Number).filter((n) => Number.isFinite(n)),
    pastaDados,
    arquivoBanco: path.join(pastaDados, 'estoque.db'),
    pastaBackups: path.join(pastaDados, 'backups'),
    pastaDiario: path.join(pastaDados, 'diario'),
    pastaExportacoes: path.join(pastaDados, 'exportacoes'),
    backupMinutos: numero(env.BACKUP_MINUTOS, 10),
    backupsManter: numero(env.BACKUPS_MANTER, 200),
    sessaoHoras: numero(env.SESSAO_HORAS, 14),
    // Recebimento: a trava de uma nota em conferência expira sozinha após N minutos sem uso.
    travaConferenciaMinutos: numero(env.TRAVA_CONFERENCIA_MINUTOS, 20),
    // Só para testes automatizados: aceita "TESTE:<id>:<nome>" no lugar do token do Varejo Fácil.
    modoTeste: env.MODO_TESTE === '1',
  };
}
