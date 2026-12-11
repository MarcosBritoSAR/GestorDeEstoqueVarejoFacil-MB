// Restaura um backup: node src/restaurar.mjs dados/backups/estoque-AAAAMMDD-HHMMSS-xxx.db
// (pare o servidor antes). O banco atual é guardado como estoque.db.antes-da-restauracao-<data>.
import fs from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { carregarConfig } from './config.mjs';

const origem = process.argv[2];
if (!origem || !fs.existsSync(origem)) {
  console.error('Uso: node src/restaurar.mjs <arquivo de backup .db>');
  process.exit(1);
}
const teste = new DatabaseSync(origem, { readOnly: true });
const ok = teste.prepare('PRAGMA integrity_check').get();
const n = teste.prepare('SELECT COUNT(*) n FROM contagens').get().n;
teste.close();
if (Object.values(ok)[0] !== 'ok') { console.error('Backup corrompido, restauração cancelada.'); process.exit(1); }
const config = carregarConfig();
const carimbo = new Date().toISOString().replace(/[-:]/g, '').slice(0, 15);
for (const suf of ['', '-wal', '-shm']) {
  if (fs.existsSync(config.arquivoBanco + suf)) fs.renameSync(config.arquivoBanco + suf, `${config.arquivoBanco}.antes-da-restauracao-${carimbo}${suf}`);
}
fs.copyFileSync(origem, config.arquivoBanco);
console.log(`Restaurado de ${origem} (${n} contagens). Banco anterior guardado com sufixo .antes-da-restauracao-${carimbo}.`);
