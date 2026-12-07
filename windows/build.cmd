@echo off
rem Builds Orbit.exe with the C# compiler that ships with Windows (.NET Framework 4.x). No SDK needed.
cd /d "%~dp0"
set FW=%WINDIR%\Microsoft.NET\Framework64\v4.0.30319
"%FW%\csc.exe" /nologo /target:winexe /codepage:65001 /optimize+ /out:Orbit.exe /win32manifest:src\app.manifest ^
  /win32icon:src\orbit.ico /resource:src\Ui.xaml,Ui.xaml /resource:src\orbit.ico,orbit.ico ^
  /r:"%FW%\WPF\PresentationFramework.dll" /r:"%FW%\WPF\PresentationCore.dll" /r:"%FW%\WPF\WindowsBase.dll" ^
  /r:System.Xaml.dll /r:System.Windows.Forms.dll /r:System.Drawing.dll ^
  src\Orbit.cs
