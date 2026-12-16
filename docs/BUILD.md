# Сборка из исходников

Для этих команд нужен отдельный архив проекта Android Studio. Ветка `call-recorder-pro` содержит подписанный APK и документацию. Команда **Code → Download ZIP** скачает только содержимое этой ветки.

## Локальная сборка

Откройте папку с `settings.gradle.kts` в Android Studio Ladybug 2024.2.1 или совместимой более новой версии. Установите JDK 21, Android SDK Platform 35, Build Tools 34.0.0 и Platform Tools. Используются Gradle Wrapper 8.10.2 с проверкой SHA-256, AGP 8.7.3, Kotlin и Compose plugin 2.0.21, KSP, Room 2.6.1. Если Android Studio не определила SDK, задайте ANDROID_HOME или локальный `local.properties` с `sdk.dir`. Для первой загрузки зависимостей требуется сеть на компьютере.

```sh
chmod +x gradlew
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

В Windows используйте `gradlew.bat` вместо `./gradlew`. Debug APK автоматически подписывается локальным отладочным ключом. Для своего выпуска откройте Build → Generate Signed Bundle / APK → APK, создайте и сохраните личный ключ вне репозитория, выберите release. Команда `./gradlew :app:assembleRelease` без настройки подписи создаёт неподписанный APK. Его можно подписать через apksigner из Build Tools. Для обновлений храните один ключ и увеличивайте versionCode.

В архив с исходниками включён `.github/workflows/android.yml`. В собственном репозитории запустите Actions → Android APK → Run workflow. При успешной проверке появятся архив с debug APK и отчёты. Ключ этой release-сборки туда не передаётся. Результаты этого выпуска получены при локальной сборке. Облачный workflow не проверялся.

## Устройство проекта

- UI на Jetpack Compose и Material 3, четыре раздела, состояние и плеер в RecorderViewModel.
- RecorderService ведёт пользовательскую сессию как microphone foreground service. RecordTask работает с ограниченными буферами в Dispatchers.IO. AudioRecord используется для WAV, MediaRecorder для AAC в M4A.
- Repository и Room хранят метаданные. FileProvider выдаёт доступ на чтение к одному URI. Системный выбор файла используется для экспорта.
- В `app/src/test` собраны JVM-тесты, проверки Robolectric и Compose. Результаты находятся в [отчёте](TESTS.md).

---

[К описанию приложения и скачиванию APK](../README.md)
