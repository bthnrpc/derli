@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist yedek mkdir yedek
for /f %%i in ('powershell -NoProfile -Command "Get-Date -Format yyyy-MM-dd_HHmm"') do set ZAMAN=%%i
echo Veritabani yedekleniyor...
docker compose exec -T db pg_dump -U derli -d derli -Fc > "yedek\derli_%ZAMAN%.dump" || (echo Yedek alinamadi. & pause & exit /b 1)
echo Yuklenen dosyalar kopyalaniyor...
if exist veri\dosyalar xcopy /e /i /q /y veri\dosyalar "yedek\dosyalar_%ZAMAN%" >nul
echo Bitti: yedek\derli_%ZAMAN%.dump
echo Bu klasoru baska bir diske ya da buluta da kopyalayin.
pause
