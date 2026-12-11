@echo off
title Gestao de Estoque - Servidor do Inventario
cd /d "%~dp0"
if not exist ".env" copy ".env.exemplo" ".env" >nul
:inicio
node --disable-warning=ExperimentalWarning src\servidor.mjs
echo.
echo O servidor parou. Reiniciando em 5 segundos (feche esta janela para sair)...
timeout /t 5 >nul
goto inicio
