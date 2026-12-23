# AGENTS.md — DikiDiSMSSender

> **Важно:** перед работой с репозиторием прочитай этот файл и `ROADMAP.md`. После изменений кода, сборки или API **обнови AGENTS.md и ROADMAP.md** (что сделано, что осталось, как проверить).

Обновлено: 2026-12-23.

## Назначение

Android-приложение для существующего SMS-шлюза **NiNail** (`@id231504890045_1_bot` / `/opt/dikidi-sync`): телефон забирает SMS из очереди сервера, отправляет через SIM и сообщает результат. Минимальная версия Android 10 (API 29), Google Play не используется, установка APK напрямую.

## Стек и конфигурация

- Язык: Kotlin (без AndroidX и внешних runtime-зависимостей; только Android SDK + Kotlin stdlib).
- Gradle 8.13 (wrapper в `gradle/wrapper/`), AGP 8.11.2, Kotlin 2.2.10.
- `compileSdk 35`, `targetSdk 34`, `minSdk 29`, JDK 17.
- Package/namespace: `ru.magixnvrsk.dikidismssender`.
- Сборка: `.\gradlew.bat --no-daemon assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`.
- GitHub Actions: `.github/workflows/build-apk.yml` — сборка debug-APK на `ubuntu-latest` (JDK 17, Android SDK 35), загрузка в артефакт `DikiDiSMSSender-debug`; при теге `v*` — публикация в GitHub Release.
- `local.properties` не коммитится (лежит в `.gitignore`).

## Структура

- `app/src/main/java/ru/magixnvrsk/dikidismssender/MainActivity.kt` — простой программный UI: настройки подключения, статус, кнопки службы, синхронизация, выполнение сейчас, список задач и история.
- `SecureStore.kt` — шифрованное хранилище настроек/состояния: Android Keystore AES/GCM, `SharedPreferences("secure_settings")`.
- `GatewayApi.kt` — HTTP-клиент (`HttpURLConnection`, `org.json`): `/gateway/ping`, `/gateway/tasks`, `/gateway/sms/next`, `/gateway/sms/result`; заголовки `X-Gateway-Token`, `X-Device-Name`.
- `GatewayState.kt` — сохранение статуса сервера, списка задач, истории выполнений и недоставленного результата.
- `SmsSender.kt` — отправка SMS через `SmsManager` (multipart) с ожиданием `sent PendingIntent`.
- `GatewayService.kt` — foreground-сервис (`FOREGROUND_SERVICE_TYPE_DATA_SYNC`), `START_STICKY`, HandlerThread-цикл, WakeLock, действия START/STOP/SYNC_NOW/EXECUTE_NEXT, повторная отправка отчёта, обновление уведомления.
- `BootReceiver.kt` — автозапуск после `BOOT_COMPLETED`/`MY_PACKAGE_REPLACED`, если служба была включена.
- `res/` — манифест-иконки, тема Material Light, `network_security_config.xml`.

## Протокол NiNail

Заголовки: `X-Gateway-Token`, `X-Device-Name`.
- `GET /gateway/ping` → `ok`, `time`, `window_open`, `window.from/to`, `pending`, `outbox`, `gateway_enabled`.
- `GET /gateway/tasks?limit=50` → то же + `tasks: [{id, phone, text, status, device, attempts, created_at, taken_at, sent_at, error, expires_at}]` (статусы `pending`/`taken`). Если сервер вернёт 404/405, приложение показывает fallback «список задач недоступен».
- `POST /gateway/sms/next` `{"device": "..."}` → `{"ok": true, "sms": {"id", "phone", "text", "attempt"} | null, "window_closed": bool, "next_poll_after": 300}`.
- `POST /gateway/sms/result` `{"id", "status": "sent"|"failed", "error", "device"}` → `{"ok": true}`.

Серверная часть и её AGENTS.md: `/opt/dikidi-sync/app/gateway.py`, `/opt/dikidi-sync/AGENTS.md`. В серверном `gateway.py` добавлен `GET /gateway/tasks`, в `db.py` — `list_sms_outbox(limit)` (2026-12-23).

## Правила и ограничения

- Не коммитить токены, `local.properties`, `*.apk`, `*.jks`; не логировать токен и тексты SMS.
- Токен и настройки только через `SecureStore` (Keystore AES/GCM), `allowBackup=false`.
- HTTP разрешён для текущего шлюза `http://195.209.219.29:8088`; в UI и документации предупреждать о переходе на HTTPS.
- Не менять протокол NiNail без синхронного обновления серверного шлюза и этого файла.
- Для фоновой работы обязательны foreground-уведомление, разрешения SMS/уведомлений, отключение оптимизации батареи; на OEM-прошивках нужен автозапуск.
- `next_poll_after` сервера учитывается как минимум интервала опроса.
- Выбор SIM и отчёт о фактической доставке оператором пока не реализованы (см. `ROADMAP.md`).

## Проверка

- Сборка: `.\gradlew.bat --no-daemon assembleDebug` (проверено 2026-12-23: `BUILD SUCCESSFUL`).
- GitHub Actions: workflow `.github/workflows/build-apk.yml`; APK доступен в артефактах запуска, а для тега `v*` — в GitHub Release. Для публикации workflow требуется scope `workflow` у GitHub-токена.
- Ручная проверка на устройстве: разрешения → «Сохранить и проверить связь» → «Запустить службу» → тестовая SMS в `sms_outbox` → «Выполнить сейчас»/автоопрос → статус `sent` в приложении и на сервере.
- На сервере проверить `GET /gateway/ping` и `GET /gateway/tasks` с токеном (без вывода токена в чат).

## Текущий статус

MVP-версия 1.0.0 реализована и собирается. Исходники в `https://github.com/MagixNvrsk/DikiDiSMSSender` (ветка `main`). Следующие шаги — в `ROADMAP.md`.
