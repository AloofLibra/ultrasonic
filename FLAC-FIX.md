# FLAC на Android 5.1 — исправление 0.1.1-alpha

Дата: 14.10.2026. Новый [подписанный APK](artifacts/mywave-player-0.1.1-alpha.apk),
[SHA256SUMS](artifacts/SHA256SUMS-0.1.1).

Release SHA256: `d0fbc0facd77061deca4b874c159defa7b4873fdfd7b2a8ddc87f168263362e0`.
Debug SHA256: `65fda41fc91a5bf461ee9cd98ca8740f822342a3131dfa348450f9f63c45662b`.
Версия: 0.1.1-alpha / code131, minSdk21, targetSdk33. Подпись v1/v2 проверена,
ключ тот же, что у 0.1.0. APK содержит `libflacJNI.so` для armeabi-v7a, arm64-v8a,
x86 и x86_64, а также Apache/BSD лицензии декодера.

## Причина

В API22 google image имеется FLAC encoder, но нет FLAC **decoder** в MediaCodec.
Media3 1.1.1 из предыдущей сборки разбирала FLAC и двигала позицию, но не могла
создать аудиорендерер для него. Поэтому state=3 и бегущий ползунок были ложным
доказательством звучания. Предыдущая проверка FLAC была недостаточной.

До исправления измеритель Windows WASAPI сессии конкретного QEMU-процесса,
из которого выводит звук этот эмулятор, показал:

| Трек | Ненулевых отсчётов / 100 | Максимальный peak | Android AudioFlinger |
|---|---:|---:|---|
| MP3 «А жизнь театр» / Гуженко | 100 | 0.4452589 | AudioTrack приложения активен |
| Исправный FLAC «Touch in the Night» / Battle Beast | 0 | 0 | AudioTrack приложения отсутствует, HAL standby |

При этом у FLAC были state=3, speed=1 и возрастающая позиция без ошибки. Оригиналы
«Touch in the Night» и «Within My Heart» полностью декодируются строгим FFmpeg
без ошибок: 16-bit/stereo/44100. Два повреждённых файла из
[предыдущей диагностики](PLAYBACK-DIAGNOSTICS.md) — отдельная проблема; они не
объясняют отсутствие звука у остальных FLAC.

## Изменение

Добавлен [официальный модуль decoder_flac Media3 1.1.1](core/flac-decoder/README.md)
с исходниками JNI/libFLAC 1.3.4 и закреплённым NDK r21e. Включены extension renderers,
сохранены отражаемые классы и вызываемые из JNI конструкторы при R8. Нативная
FLAC extractor декодирует поток в PCM; наличие системного FLAC MediaCodec больше
не требуется. Сервер и музыкальные файлы не изменялись; lossy-транскодирование
для обхода проблемы не используется.

## Автоматическая проверка

- Все 57 ultrasonic unit-тестов, debug/release APK и lintRelease прошли.
- Native build выполнен для всех четырёх ABIs. Проверены упаковка JNI и лицензий,
  версия/minSdk и подпись финального release.
- `FlacNativeDecoderTest` прошёл на API22/x86 и API33/x86_64: библиотека загружается,
  JNI metadata callbacks работают, весь bear.flac декодируется в 526272 байта PCM
  (131568 stereo 16-bit samples, 48000 Hz), данные содержат ненулевые сэмплы.

## Реальный аудиовыход после обновления

Подписанная 0.1.1 установлена на API22 с сохранением сервера/очереди. Для того же
«Touch in the Night» получены 100/100 ненулевых WASAPI отсчётов, max peak
0.14077264 (до обновления — 0). AudioFlinger показывает активный AudioTrack
приложения: stereo PCM16, 44100 Hz, HAL не в standby.

Пауза даёт 0/60 ненулевых отсчётов; resume — 60/60 с max peak 0.2834254.
После реальной перемотки ползунком к ~129 с — 60/60 с max peak 0.37979937,
позиция 132072 мс и state=3. Другой исправный FLAC, «Within My Heart» / Dead by
April, даёт 100/100 и max peak 0.39842996. Это проверка самого сигнала, а не
только состояния MediaSession.

Дополнительно проверены реальные варианты библиотеки:

| Трек / исходный формат | Ненулевых отсчётов / 100 | Max peak | Выход AudioTrack |
|---|---:|---:|---|
| «Bismarck» / RADIO TAPOK, 24-bit/44100 | 100 | 0.37911743 | PCM16/stereo/44100 |
| «YAMA» / DYSTINCT, 16-bit/48000 | 100 | 0.41644344 | PCM16/stereo/48000 |

PCM16 — формат выхода этого API22 устройства; исходные 24-битные файлы не менялись.
Плеер оставлен на играющем FLAC «Bismarck»:
[снимок](artifacts/audio-after-flac-playing.png). В post-fix logcat не обнаружены
Playback error, FATAL, UnsatisfiedLinkError, AudioSink или FlacDecoderException.

Команда сборки:

```powershell
.\gradlew.bat :ultrasonic:testDebugUnitTest :ultrasonic:assembleDebug :ultrasonic:assembleRelease :ultrasonic:lintRelease :core:flac-decoder:assembleDebugAndroidTest --console=plain
```

Тестовый APK: `core/flac-decoder/build/outputs/apk/androidTest/debug/flac-decoder-debug-androidTest.apk`.
После установки на конкретный эмулятор:

```powershell
adb -s emulator-5554 shell am instrument -w androidx.media3.decoder.flac.test/android.test.InstrumentationTestRunner
adb -s emulator-5556 shell am instrument -w androidx.media3.decoder.flac.test/android.test.InstrumentationTestRunner
```

До/после: [audio-output-diagnostics.md](artifacts/audio-output-diagnostics.md),
измерения и AudioFlinger/media-session snapshots в `artifacts/audio-*`.
Измеритель использует peak конкретной аудиосессии QEMU, не записывает микрофон
или полный системный звук.

Реальные ARM-устройства и длительный прогон не проверялись. API33 запущен с
`-no-audio`, поэтому его тест доказывает PCM-декодирование JNI, а не вывод звука
на колонки; реальный аудиовыход проверяется в видимом API22 эмуляторе.
