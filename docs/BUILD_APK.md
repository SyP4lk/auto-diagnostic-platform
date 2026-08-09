# Сборка APK AutoDiag 0.4.0-alpha1

## Важно

Не копируйте файлы этой версии поверх старой 0.3.x.

Распакуйте архив в отдельную папку, например:

```text
C:\AndroidProjects\AutoDiagnostic-0.4.0-alpha1
```

Путь проекта лучше держать полностью на латинице.

## Требования

- Android Studio
- Android SDK 35
- JBR/JDK 21 для запуска Gradle wrapper в этой поставке

В Android Studio:

`File → Settings → Build, Execution, Deployment → Build Tools → Gradle → Gradle JDK`

выберите установленный JBR 21.

Если собираете из PowerShell:

```powershell
$env:JAVA_HOME="$env:USERPROFILE\.jdks\jbr-21.0.11"
$env:Path="$env:JAVA_HOME\bin;$env:Path"
java -version
```

Версия должна быть 21.x.

## Android SDK

После открытия проекта Android Studio обычно сама создаёт `local.properties`.

Если нет, файл должен содержать путь вида:

```text
sdk.dir=C:/Users/USER/AppData/Local/Android/Sdk
```

## Сборка

Через Android Studio:

`Build → Generate App Bundles or APKs → Build APK(s)`

или из терминала проекта:

```powershell
.\gradlew.bat assembleDebug
```

APK:

```text
app\build\outputs\apk\debug\app-debug.apk
```
