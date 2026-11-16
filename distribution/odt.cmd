@echo off
rem Oracle Data Transfer uygulamasini paketteki Java ile baslatir.
rem Konsol kod sayfasini calisma suresince UTF-8 yapar ve normal cikista geri yukler.
rem Sistem Java ayarlarini degistirmez. Uygulamanin cikis kodunu korur.
rem Author: Mehmet KARACAN
rem Date: 2026-11-14
setlocal DisableDelayedExpansion
set "JAVA_HOME=%~dp0runtime"
set "JAVA_TOOL_OPTIONS="
set "_JAVA_OPTIONS="
set "JDK_JAVA_OPTIONS="
set "JAVA_OPTS="
set "ODT_PREVIOUS_CODEPAGE="
for /f "tokens=2 delims=:" %%C in ('"%SystemRoot%\System32\chcp.com" 2^>nul') do for %%P in (%%C) do set "ODT_PREVIOUS_CODEPAGE=%%P"
if defined ODT_PREVIOUS_CODEPAGE (
    "%SystemRoot%\System32\chcp.com" 65001 >nul 2>&1
    if errorlevel 1 (
        >&2 echo CONSOLE_ENCODING_FAILED: UTF-8 konsol ayarlanamadi.
        exit /b 3
    )
)
"%JAVA_HOME%\bin\java.exe" -Dfile.encoding=UTF-8 -cp "%~dp0lib\*" datatransfer.cli.Main %*
set "ODT_EXIT_CODE=%errorlevel%"
if defined ODT_PREVIOUS_CODEPAGE (
    "%SystemRoot%\System32\chcp.com" %ODT_PREVIOUS_CODEPAGE% >nul 2>&1
    if errorlevel 1 >&2 echo CONSOLE_RESTORE_FAILED: Konsol kod sayfasi geri yuklenemedi. Uygulama sonucu korunuyor.
)
exit /b %ODT_EXIT_CODE%
