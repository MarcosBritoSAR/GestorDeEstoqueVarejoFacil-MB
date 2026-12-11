// Recuperação de emergência: confere (ou reconstrói) os totais a partir do DIÁRIO
// (dados/diario/contagens-*.jsonl), a 2ª cópia independente gravada a cada contagem.
// Uso: node src/reconstruir-do-diario.mjs <id do inventário>   -> gera CSV com os totais
import fs from 'node:fs';
import path from 'node:path';
import { carregarConfig } from './config.mjs';

const inventarioId = Number(process.argv[2]);
if (!inventarioId) { console.error('Uso: node src/reconstruir-do-diario.mjs <id do inventário>'); process.exit(1); }
const config = carregarConfig();
const vistos = new Set();
const totais = new Map();
for (const arq of fs.readdirSync(config.pastaDiario).filter((f) => f.endsWith('.jsonl')).sort()) {
  for (const linha of fs.readFileSync(path.join(config.pastaDiario, arq), 'utf8').split('\n')) {
    if (!linha.trim()) continue;
    let r; try { r = JSON.parse(linha); } catch { continue; }
    if (r.inventarioId !== inventarioId || vistos.has(r.uuid)) continue;
    vistos.add(r.uuid);
    totais.set(r.produtoId, Math.round(((totais.get(r.produtoId) || 0) + r.quantidade) * 10000) / 10000);
  }
}
const saida = path.join(config.pastaDados, `totais-do-diario-inv${inventarioId}.csv`);
fs.writeFileSync(saida, 'produto_id;quantidade\r\n' + [...totais].map(([p, q]) => `${p};${String(q).replace('.', ',')}`).join('\r\n'));
console.log(`${vistos.size} registros lidos, ${totais.size} produtos. Totais em ${saida}`);
