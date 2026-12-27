# App Store — публикация DateBook

Состояние на 27.12.2026.

## Что уже сделано

- В App Store Connect есть приложение **DateBook Календарь** (`ru.palmdate.app`, id `6823162694`), черновик версии **1.0** в состоянии `PREPARE_FOR_SUBMISSION`.
- `iosApp/project.yml` поднят до версии 1.0; сборка TestFlight №61 (версия 1.0) запускается workflow `iOS TestFlight` (файл `.github/testflight-trigger.txt`).
- Заполнены тексты карточки на русском (`ru`) и английском (`en-US`): название, подзаголовок, описание, ключевые слова, промо-текст, ссылки поддержки/маркетинга/политики; категории «Продуктивность» и «Бизнес»; возрастной рейтинг (все пункты «нет»); копирайт `2026 Alfanomy`.
- Страницы политики конфиденциальности и поддержки лежат в `site/`: `privacy.html`, `support.html`, `en/privacy.html`, `en/support.html`. Адреса в карточке — `https://031168-sudo.github.io/Palm-calendar/...` (нужно один раз включить GitHub Pages).
- Workflow `iOS store screenshots` снимает сырые экраны на симуляторах iPhone (6.3") и iPad 13" на русском и английском в ветку `store-screens` (`ru/iphone/*.png`, `en/ipad/*.png`).
- `docs/appstore/make_store_images.py` собирает из сырых снимков готовые картинки с подписями в духе промо-страницы (фон, заголовок, рамка).
- `docs/appstore/metadata.json` — тексты и адреса карточки.
- Workflow `ASC store` (`mode=metadata|screenshots|build|all`) заполняет карточку и загружает скриншоты через App Store Connect API.

## Что нужно сделать руками в App Store Connect

1. **GitHub Pages** (один раз): репозиторий → Settings → Pages → Build and deployment → Source: **GitHub Actions**. После этого перезапустить workflow `Pages (промо-страница)` (`gh workflow run pages.yml`) и проверить:
   - `https://031168-sudo.github.io/Palm-calendar/privacy.html`
   - `https://031168-sudo.github.io/Palm-calendar/support.html`
   - `https://031168-sudo.github.io/Palm-calendar/en/privacy.html`
   - `https://031168-sudo.github.io/Palm-calendar/en/support.html`
2. **Конфиденциальность приложения** (App Privacy): в карточке приложения указать **Data Not Collected** (данные не собираются). Приложение не использует сервер, аналитику, рекламу и сторонние SDK; календарь и контакты читаются на устройстве.
3. **Бизнес**: проверить, что подписаны соглашения (Agreements, Tax, Banking) и указана цена (бесплатно). При необходимости заполнить статус торговца для ЕС (DSA trader).
4. **Информация для проверки** (App Review Information): имя, фамилия, телефон и email контактного лица; демо-аккаунт не нужен.
5. После этого привязать свежую сборку (`mode=build`), загрузить скриншоты (`mode=screenshots`) и отправить версию на проверку.

## Полезные команды

```bash
gh workflow run asc-store.yml --ref main -f mode=metadata
gh workflow run asc-store.yml --ref main -f mode=screenshots
gh workflow run asc-store.yml --ref main -f mode=build
gh workflow run ios-store-shots.yml --ref main
```
