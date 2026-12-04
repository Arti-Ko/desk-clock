<div align="center">

# DeskClock

**Настольные часы из старого Android-телефона — и второй экран для Мака или Windows.**

Время, погода, встреча, музыка с компьютера, будильник с рассветом, голосовые заметки
и статус Claude Code с кнопками «Да / Нет» — на телефоне, который стоит рядом с монитором.

[![build](https://github.com/Arti-Ko/desk-clock/actions/workflows/build.yml/badge.svg)](https://github.com/Arti-Ko/desk-clock/actions/workflows/build.yml)
[![release](https://img.shields.io/github/v/release/Arti-Ko/desk-clock?label=релиз)](https://github.com/Arti-Ko/desk-clock/releases/latest)
![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)
![macOS 26](https://img.shields.io/badge/macOS-26-000000?logo=apple&logoColor=white)
![Windows 10/11](https://img.shields.io/badge/Windows-10%20%2F%2011-0078D4?logo=windows&logoColor=white)
[![MIT](https://img.shields.io/badge/лицензия-MIT-blue)](LICENSE)

<img src="docs/screens/clock.png" alt="Часы на телефоне: время, погода, Claude Code, музыка и будильник" width="820">

</div>

## Что умеет

| | Мак | Windows |
|---|:---:|:---:|
| Время, дата, погода (Open-Meteo) | ✓ | ✓ |
| Музыка с компьютера: что играет, пауза, треки | ✓ `media-control` | ✓ системные медиа-сессии |
| Голосовая заметка с телефона → папка на компьютере | ✓ звук + текст | ✓ звук |
| Гифка с компьютера на часах | ✓ | ✓ |
| Будильник с рассветом (экран разгорается за 15 минут) | ✓ | ✓ |
| Пинг VPN-сервера | ✓ | ✓ если задан `vpnHost` |
| Claude Code: статус и ответы «Да / Нет» с часов (через Nod) | ✓ | — |
| Ближайшая встреча и напоминания | ✓ | — |
| Непрочитанное в Telegram | ✓ | — |

Будильник, погода и время работают на самом телефоне и без компьютера.

## Быстрый старт

1. **Компьютер.** Скачай из [релиза](https://github.com/Arti-Ko/desk-clock/releases/latest)
   `DeskClock.exe` (Windows) или собери DeskClock для Мака (ниже). Значок часов появится в трее
   или в строке меню, а при первом запуске — подсказка, как подключить телефон.
2. **Телефон.** Поставь `DeskClock.apk` из того же релиза и открой «Часы». Сначала — короткое обучение:
   подсвечивается кнопка или карточка, жест пробуешь прямо на ней.
3. **Пара.** Телефон и компьютер в одной Wi-Fi. На телефоне выбери компьютер из списка —
   на компьютере всплывёт окно с тем же четырёхзначным кодом. Сверь и нажми «Подключить».

<img src="docs/screens/tour.png" alt="Обучение: подсвечен микрофон, рядом подсказка" width="49%"> <img src="docs/screens/pair.png" alt="Экран «Подключить компьютер» со списком компьютеров" width="49%">

## Жесты на часах

| Жест | Что делает |
|---|---|
| Долгое нажатие на время | меню: подключить компьютер, домашний экран, обучение, настройки телефона, закрыть |
| Нажать микрофон | запись; ещё раз — заметка уходит на компьютер (лежит на телефоне, пока компьютер не подтвердит) |
| Смахнуть карточку Claude | гифка с компьютера |
| Смахнуть будильник | время (±5 мин, долгое нажатие ±1 ч), дни, рассвет, мелодия |
| «Назад» | закрыть часы (если они не домашний экран) |

На зарядке экран не гаснет.

## Установка

### Windows

Запусти `DeskClock.exe` — значок в трее, автозапуск при входе включится сам. На вопрос
брандмауэра разреши доступ **в частных сетях**, иначе телефон компьютер не увидит.

- Настройки: `%APPDATA%\DeskClock\config.json` — порт, `vpnHost`/`vpnPort`/`vpnName` для пинга, папка заметок.
- Журнал: `%APPDATA%\DeskClock\deskclock.log`.
- Заметки: `Документы\Голосовые заметки`.

Из исходников: `cd windows && pip install -e . && python -m deskclock_win`.

### Мак

```bash
brew install media-control                   # что играет — в любом приложении и во вкладке браузера
cd mac && Scripts/build.sh --install         # DeskClock в /Applications
```

DeskClock спросит доступ к Календарю и Напоминаниям, при первой голосовой заметке — к распознаванию
речи. Если значка в строке меню не видно, разреши DeskClock в «Системные настройки → Строка меню»;
повторный запуск открывает меню под курсором. Claude Code на часах — через Nod (отдельное приложение
с хуками Claude Code), без него карточка Claude показывает «Nod не запущен».

Настройки — `~/Library/Application Support/DeskClock/config.json`. Пинг VPN идёт мимо туннеля,
через Wi-Fi или Ethernet, — иначе TUN-клиент отвечает сам за 2 мс.

### Телефон

Обычно хватает APK из релиза и пары по Wi-Fi. Сборки CI подписаны своим отладочным ключом:
поверх APK, собранного локально, не встанут — сначала удали старое приложение.

**Выделенные часы** (по желанию): включить отладку по USB, подключить к Маку и запустить

```bash
scripts/phone-setup.sh --build      # домашний экран, микрофон, без экономии батареи и блокировки, пара по кабелю
scripts/phone-setup.sh --owner      # полный киоск: без шторки и выхода (на телефоне не должно быть аккаунтов)
scripts/phone-setup.sh --release    # вернуть обычный телефон
```

## Как это устроено

```mermaid
flowchart LR
    subgraph Компьютер
        F[Календарь · музыка · Telegram · VPN] --> D[DeskClock<br/>строка меню / трей]
        N[Nod ← хуки Claude Code] -. только Мак .-> D
    end
    D <-- "WebSocket :47800<br/>Bonjour _deskclock._tcp" --> P[Часы на Android]
    P -. "голосовые заметки,<br/>ответы Claude, музыка" .-> D
```

- Телефон ищет свой компьютер по очереди: кабель (`adb reverse`), Bonjour в Wi-Fi (по `id` в TXT-записи),
  адрес из пары, последний удачный адрес. После обрыва — сразу новая попытка, дальше паузы до 30 с.
- Пара: телефон шлёт четыре случайные цифры, компьютер показывает их в окне подтверждения и отдаёт ключ.
  «Отвязать все телефоны» в меню компьютера меняет ключ.
- Протокол целиком — [docs/protocol.md](docs/protocol.md).

| Папка | Что внутри |
|---|---|
| [`android/`](android) | «Часы»: Kotlin, Jetpack Compose, OkHttp |
| [`mac/`](mac) | DeskClock для Мака: Swift, AppKit, Network.framework |
| [`windows/`](windows) | DeskClock для Windows: Python, websockets, zeroconf, pystray; собирается в `.exe` |
| [`scripts/`](scripts) | `phone-setup.sh` — телефон как выделенные часы |
| [`root/`](root) | модуль Magisk: лимит заряда 50–60 % для телефона, который всегда на зарядке |

## Разработка

```bash
cd android && ./gradlew testDebugUnitTest assembleDebug   # протокол, будильник, тексты, погода, адреса
cd mac && swift test                                      # протокол, Nod, музыка, Telegram, гифка, заметки
cd windows && pip install -e ".[dev]" && pytest           # протокол, сервер и пара, гифка, заметки
```

CI ([`.github/workflows/build.yml`](.github/workflows/build.yml)) гоняет тесты, собирает `DeskClock.exe`
и проверяет, что он запускается на Windows (`DeskClock.exe --check`), собирает APK. Тег `v*` — релиз
с обоими файлами. История изменений — [CHANGELOG.md](CHANGELOG.md).

## Ограничения

- **Батарея.** Телефон круглые сутки на зарядке; ограничить заряд без рута нельзя. Модуль Magisk —
  в `root/charge-limit` (ставится в `/data/adb/modules/deskclock-charge-limit`).
- **Сеть.** Всё идёт открытым текстом по локальной сети; ключ пары защищает от чужих телефонов,
  а не от прослушки Wi-Fi.
- Вопросы Claude с вариантами ответа отвечаются только на Маке; с часов — разрешения «да / нет».

## Лицензия

[MIT](LICENSE). Шрифты Onest и JetBrains Mono — SIL Open Font License 1.1. Значки — Lucide (ISC).
