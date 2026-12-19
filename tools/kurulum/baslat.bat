@echo off
chcp 65001 >nul
cd /d "%~dp0"
call ayarlar.bat
if "%DERLI_DB_PASSWORD%"=="BURAYA-SIFRE-YAZIN" (
  echo ayarlar.bat dosyasini acip DERLI_DB_PASSWORD satirina bir sifre yazin, sonra yeniden calistirin.
  pause
  exit /b 1
)
where java >nul 2>nul || (echo Java bulunamadi. Java 21 kurun: https://adoptium.net & pause & exit /b 1)
where docker >nul 2>nul || (echo Docker bulunamadi. Docker Desktop kurup calistirin. & pause & exit /b 1)
echo Veritabani baslatiliyor...
docker compose up -d --wait || (echo Veritabani baslatilamadi. Docker Desktop acik mi? & pause & exit /b 1)
echo Derli baslatiliyor. Bu pencere acik kaldigi surece program calisir.
echo Tarayicida acin: http://localhost:%DERLI_PORT%
echo Ilk calistirmada yonetici sifresi derli.log dosyasina yazilir ("Ilk yonetici olusturuldu" satiri).
java -jar derli.jar >> derli.log 2>&1
echo Derli durdu. Ayrinti icin derli.log dosyasina bakin.
pause
