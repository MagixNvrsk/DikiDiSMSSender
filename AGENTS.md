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
- `GET /gateway/ping` и `GET /gateway/tasks` → полное состояние: `ok`, `time`, `window_open`, `window.from/to`, `gateway_enabled`, `pending`, `outbox`, `next_poll_after`, `tasks` (активные `sms_outbox` на несколько дней вперёд, статусы `pending`/`taken`; поля `id`, `notification_id`, `appointment_id`, `phone`, `text`, `status`, `scheduled_at`, `kind`, `expires_at`) и `reminders` (все незавершённые напоминания, включая `scheduled` на будущее; поля `notification_id`, `appointment_id`, `kind`, `status`, `scheduled_at`, `outbox_id`, `phone`, `text`). Без `limit` возвращаются все задачи; при 404/405 — fallback.
- `POST /gateway/sms/next` `{"device": "...", "id": 1?}` → `{"ok": true, "sms": {"id", "phone", "text", "attempt"} | null, "window_closed": bool, "task_unavailable": bool, "next_poll_after": 300, ...}`. Запрос по конкретному `id` сервер окно не проверяет (время и окно отслеживает телефон); старый режим без `id` по-прежнему проверяет окно и `scheduled_at`. Сервер проверяет активность записи и отменяет задачу, если запись отменена/удалена/время прошло.
- `POST /gateway/sms/result` `{"id", "status": "sent"|"failed", "error", "device"}` → `{"ok": true}`; идемпотентно обновляет очередь и уведомление, пишет лог.

Поведение приложения (2026-12-23): сервер заранее ставит SMS для телефона в очередь (с `scheduled_at`), `GatewayApi.fetchState()` получает `/gateway/tasks` при каждой синхронизации и сохраняет задачи и настройки окна в `GatewayState` вместе с вычисленным смещением серверного времени (`KEY_SERVER_OFFSET`); `GatewayService` сам следит за временем отправки: задача готова, если `scheduled_at` пустой или `<=` серверного «сейчас», окно `window.from–window.to` открыто локально; перед отправкой состояние снова запрашивается с сервера (отменённая запись/задача не отправляется), задача берётся по `id` в `/gateway/sms/next`; после каждой SMS результат отправляется в `/gateway/sms/result`, при сбое сохраняется в очередь недоставленных отчётов (`KEY_PENDING_RESULT`, JSON-массив) и повторяется в начале каждого цикла; `GatewayState.saveState()` сохраняет объединённый список активных задач и запланированных напоминаний для отображения в MainActivity; ближайшее время задачи/открытия окна учитывается при расчёте паузы опроса.

Серверная часть и её AGENTS.md: `/opt/dikidi-sync/app/gateway.py`, `/opt/dikidi-sync/AGENTS.md`. Серверный API полного состояния, `reminders`, `take_next_sms(id)`, `prepare_phone_outbox()` (предварительная очередь SMS телефону на дни вперёд) и идемпотентный `sms_result` развёрнуты 2026-12-23.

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
