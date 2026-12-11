@echo off
REM Libera a porta 3010 (servidor do inventario) para os celulares da rede da loja.
REM Clique com o botao direito > Executar como administrador.
netsh advfirewall firewall add rule name="Gestao de Estoque - Inventario (3010)" dir=in action=allow protocol=TCP localport=3010 profile=private,domain
echo.
echo Pronto. Se apareceu "Ok.", a porta 3010 esta liberada.
pause
