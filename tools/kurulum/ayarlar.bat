@echo off
rem ---- Derli kurulum ayarlari. Bu dosyayi bir kez duzenleyin, sonra baslat.bat ile calistirin. ----

rem Veritabani sifresi: kendiniz belirleyin, bosluk ve ozel isaret kullanmayin, en az 12 harf/rakam.
rem Ilk calistirmadan SONRA degistirmeyin (veritabani ilk sifreyle kurulur).
set DERLI_DB_PASSWORD=BURAYA-SIFRE-YAZIN

rem Programin acilacagi kapi. Tarayicida http://localhost:8095 olarak acilir.
set DERLI_PORT=8095

rem Musteriyle anlasilan moduller. Fotokopi ve teknik servis firmasi icin:
set DERLI_MODULES=servis,stok,satis,personel

rem Asagidakilere dokunmayin.
set DERLI_DB_URL=jdbc:postgresql://localhost:5462/derli
set DERLI_DB_USER=derli
set DERLI_FILES_DIR=%~dp0veri\dosyalar
set DERLI_BASE_URL=http://localhost:%DERLI_PORT%
