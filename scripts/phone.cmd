@echo off
chcp 65001 >nul
title Пульт - Подключение телефона
echo   ПУЛЬТ
echo.
echo   На телефоне нажмите "Подключить телефон".
echo   Введите адрес и одноразовый код из двух строк ниже.
echo.
ssh -o ConnectTimeout=10 vps "~/.local/bin/pult endpoint && ~/.local/bin/pult pair phone"
if errorlevel 1 goto failed
echo.
echo   Код действует 10 минут. Не пересылайте его.
echo   Для нового кода снова откройте это окно.
pause
exit /b
:failed
echo   Не удалось подключиться к VPS. Проверьте ssh vps.
pause
