# DikiDiSMSSender

Android-клиент SMS-шлюза **NiNail** (DIKIDI Sync). Приложение забирает SMS из очереди на сервере, отправляет их через SIM-карту телефона и сообщает результат обратно на сервер. Работает в фоне как foreground-сервис, не требует Google Play.

Минимальная версия: **Android 10 (API 29)**. Пакет: `ru.magixnvrsk.dikidismssender`.

## Возможности

- Настройка подключения: адрес сервера, токен `X-Gateway-Token`, имя устройства, интервал опроса.
- Шифрованное хранение настроек и состояния: Android Keystore (AES/GCM), `allowBackup=false`.
- Постоянный foreground-сервис с уведомлением, `START_STICKY`, `PARTIAL_WAKE_LOCK`.
- Автозапуск после перезагрузки (`BOOT_COMPLETED`) и обновления приложения, если служба была включена.
- Периодический опрос сервера: настройки и статус (`/gateway/ping`), список очереди (`/gateway/tasks`), получение задачи (`/gateway/sms/next`), отчёт о результате (`/gateway/sms/result`).
- Отправка SMS через `SmsManager`, включая длинные SMS (multipart), ожидание системного отчёта об отправке.
- Повторная отправка отчёта о результате, если сеть пропала после отправки SMS.
- Экран задач планировщика и история последних выполнений.
- Кнопки «Синхронизировать» и «Выполнить сейчас».
- Кнопка запроса отключения оптимизации батареи и переход в настройки приложения.
- Учёт серверного `next_poll_after` (интервал не меньше указанного сервером) и окна SMS на сервере.

## Серверный API NiNail

Заголовки для всех запросов:

```text
X-Gateway-Token: <GATEWAY_TOKEN из /opt/dikidi-sync/.env>
X-Device-Name: <имя устройства>
Content-Type: application/json
```

Эндпоинты:

- `GET /gateway/ping` — статус шлюза, окно SMS, очередь, `gateway_enabled`.
- `GET /gateway/tasks?limit=50` — список активных задач очереди (`pending`, `taken`) и сводка.
- `POST /gateway/sms/next` — получить следующую задачу:
  ```json
  {"device": "android-phone"}
  ```
  Ответ: `{"ok": true, "sms": {"id": 1, "phone": "...", "text": "...", "attempt": 1}, "next_poll_after": 300}` либо `sms: null`.
- `POST /gateway/sms/result` — сообщить результат:
  ```json
  {"id": 1, "status": "sent", "error": "", "device": "android-phone"}
  ```
  `status`: `sent` или `failed`.

Серверный код шлюза и его заметки: `/opt/dikidi-sync/app/gateway.py`, `/opt/dikidi-sync/AGENTS.md`.

## Сборка

Требования: JDK 17, Android SDK Platform 35, Build-Tools 35.0.0. Gradle Wrapper уже в репозитории.

```powershell
# local.properties (не коммитится):
# sdk.dir=C:/Users/Magix/AppData/Local/Android/Sdk

.\gradlew.bat --no-daemon assembleDebug
```

APK: `app\build\outputs\apk\debug\app-debug.apk`.

Установка на телефон (включена отладка по USB):

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Проверенная локальная сборка: Gradle 8.13, AGP 8.11.2, Kotlin 2.2.10, `BUILD SUCCESSFUL`.

### Сборка на GitHub Actions

В репозитории настроен workflow `.github/workflows/build-apk.yml`: при push в `main`, pull request или ручном запуске он собирает debug-APK на JDK 17 + Android SDK 35 и загружает его в артефакты Actions (`DikiDiSMSSender-debug`). При push тега вида `v*` APK также прикрепляется к GitHub Release. APK имеет debug-подпись, поэтому для перехода на release-подпись потребуется отдельная настройка ключа.

## Первый запуск на телефоне

1. Установите APK и откройте «NiNail SMS Sender».
2. Укажите адрес сервера, например `http://195.209.219.29:8088`, токен шлюза из `.env` и имя устройства.
3. Нажмите «Сохранить и проверить связь» и при запросах разрешите SMS и уведомления.
4. Отключите оптимизацию батареи кнопкой в приложении; при необходимости разрешите автозапуск в настройках прошивки (Xiaomi/Huawei/Samsung и др.).
5. Нажмите «▶ Запустить службу». Появится постоянное уведомление «NiNail SMS-шлюз».
6. «🔄 Синхронизировать» обновляет статус и список задач. «▶ Выполнить сейчас» сразу берёт следующую SMS из очереди, отправляет и сообщает результат.

## Безопасность и ограничения

- Токен и настройки хранятся зашифрованными через Android Keystore (AES/GCM).
- Резервное копирование данных приложения отключено (`allowBackup=false`).
- Токен и тексты SMS не пишутся в системный лог.
- Текущий шлюз NiNail работает по HTTP на порту 8088, поэтому приложение разрешает cleartext HTTP; для продакшена рекомендуется закрыть шлюз HTTPS-прокси и использовать `https://`.
- Используется SIM по умолчанию; выбор SIM для двухсимочных аппаратов пока не реализован (в ROADMAP).
- Статус «sent» означает, что система приняла SMS к отправке (отчёт `SmsManager`); отчёт о фактической доставке оператором пока не запрашивается.
- Google Play не используется: приложение ставится напрямую APK.
