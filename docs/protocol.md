# Протокол DeskClock: телефон ↔ Мак

Мак держит сервер, телефон подключается к нему и не отключается.

- **Транспорт:** WebSocket поверх TCP, порт `47800`.
- **Как телефон находит Мак** (по порядку):
  1. `127.0.0.1:47800` — когда телефон воткнут в Мак кабелем (`adb reverse tcp:47800 tcp:47800`);
  2. Bonjour `_deskclock._tcp` в той же Wi-Fi;
  3. последний адрес, на котором получилось.
- **Переподключение:** 1 → 2 → 4 → 8 → 15 → 30 с; сразу же — при смене сети и при находке по Bonjour.
- **Живость:** телефон шлёт WebSocket-ping каждые 15 с, у Мака включён TCP keepalive.
- **Ключ пары:** 32 символа base64url. Лежит в `~/Library/Application Support/DeskClock/config.json`,
  на телефон попадает через `scripts/phone-setup.sh` (adb). Без верного ключа Мак отвечает `denied`
  и закрывает соединение.

Текстовые кадры — JSON с полем `t`. Двоичный кадр всегда идёт сразу после текстового,
который его объявил (`note`, `gif`): размер в объявлении должен совпасть.
Время везде — миллисекунды Unix (`Int64`).

## Телефон → Мак

| `t` | Поля | Что значит |
|---|---|---|
| `hello` | `token`, `device`, `app`, `gif` (sha или `null`) | первое сообщение; без него ничего не принимается |
| `claude` | `id`, `choice`: `allow` \| `deny` | ответ на запрос Claude Code |
| `media` | `cmd`: `toggle` \| `next` \| `prev` | управление музыкой на Маке |
| `note` | `id` (uuid), `created`, `seconds`, `size` | голосовая заметка; следом двоичный кадр AAC (`.m4a`) |

## Мак → телефон

| `t` | Поля | Что значит |
|---|---|---|
| `welcome` | `mac`, `server` | ключ верный, дальше придёт `state` |
| `denied` | — | ключ неверный, соединение закроется |
| `state` | см. ниже | полный снимок; приходит при каждом изменении |
| `gif` | `sha`, `name`, `size` или `sha: null` | гифка; при `sha` следом двоичный кадр |
| `noteSaved` | `id`, `text` (расшифровка или `null`) | заметка на Маке, телефон может её удалить |
| `result` | `id`, `ok` | ответ Claude дошёл (`ok: false` — запрос уже решён) |

### `state`

```json
{
  "t": "state",
  "at": 1792588473000,
  "claude": {
    "state": "offline | idle | working | waiting | done",
    "project": "desk-clock",
    "since": 1792588400000,
    "message": "Сборка прошла",
    "request": {
      "id": "9F1C…", "kind": "permission | question", "tool": "Edit",
      "title": "Изменить файл?", "detail": "app/Main.kt", "canAnswer": true
    }
  },
  "music": {
    "title": "…", "artist": "…", "app": "Dia", "playing": true,
    "elapsed": 83.2, "duration": 214.0, "at": 1792588470000
  },
  "event": { "title": "Созвон по проекту", "start": 1792591200000, "end": 1792594800000 },
  "reminders": 2,
  "vpn": { "name": "NL", "ms": 38 },
  "telegram": 35,
  "gif": { "sha": "…", "name": "rain.gif" }
}
```

- `claude.state = offline` — Nod не запущен, отвечать неоткуда.
- `music.elapsed` измерено в момент `music.at`; если `playing`, телефон досчитывает сам.
- `vpn.ms = null` — сервер не ответил за 5 с.
- `null` у `music`, `event`, `reminders`, `telegram` — данных нет (ничего не играет, нет доступа
  к календарю, Telegram не запущен). Телефон показывает прочерк.
