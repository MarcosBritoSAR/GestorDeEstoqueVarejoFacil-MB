// Backup automático do banco: cópia consistente (VACUUM INTO) a cada N minutos,
// no encerramento e na geração do arquivo. Mantém as últimas BACKUPS_MANTER cópias.
import fs from 'node:fs';
import path from 'node:path';

export function fazerBackup(db, config, motivo = 'automatico') {
  fs.mkdirSync(config.pastaBackups, { recursive: true });
  const carimbo = new Date().toISOString().replace(/[-:]/g, '').replace('T', '-').slice(0, 15);
  const destino = path.join(config.pastaBackups, `estoque-${carimbo}-${motivo}.db`);
  if (fs.existsSync(destino)) return destino;
  db.exec(`VACUUM INTO '${destino.replace(/'/g, "''")}'`);
  limparAntigos(config);
  return destino;
}

function limparAntigos(config) {
  const arquivos = fs.readdirSync(config.pastaBackups).filter((f) => /^estoque-.*\.db$/.test(f)).sort();
  const excedentes = arquivos.length - config.backupsManter;
  for (let i = 0; i < excedentes; i++) {
    try { fs.unlinkSync(path.join(config.pastaBackups, arquivos[i])); } catch { /* ignora */ }
  }
}

export function agendarBackups(db, config, log = console) {
  if (!(config.backupMinutos > 0)) return null;
  let ultimaContagem = -1;
  const timer = setInterval(() => {
    try {
      // Só copia se houve movimento desde o último backup.
      const n = db.prepare('SELECT (SELECT COUNT(*) FROM contagens) + (SELECT COUNT(*) FROM auditoria) + (SELECT COUNT(*) FROM conferencia_eventos) + (SELECT COUNT(*) FROM conferencia_log) n').get().n;
      if (n === ultimaContagem) return;
      ultimaContagem = n;
      const arq = fazerBackup(db, config);
      log.info?.(`Backup gravado: ${arq}`);
    } catch (e) {
      log.error?.(`Falha no backup automático: ${e.message}`);
    }
  }, config.backupMinutos * 60_000);
  timer.unref();
  return timer;
}
