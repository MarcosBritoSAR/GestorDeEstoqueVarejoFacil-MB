#!/bin/bash
# Servidor do inventario no Mac: de dois cliques neste arquivo (ou rode no Terminal).
# "caffeinate" impede o Mac de dormir enquanto o servidor estiver aberto.
cd "$(dirname "$0")"
[ -f .env ] || cp .env.exemplo .env
while true; do
  caffeinate -i node --disable-warning=ExperimentalWarning src/servidor.mjs
  echo "O servidor parou. Reiniciando em 5 segundos (feche esta janela para sair)..."
  sleep 5
done
